# -*- coding: utf-8 -*-
"""把 GDOU 企业微信网关适配器打进拾光课程表官方 APK（无需重新编译整个工程）。

流程：解码 school_index.pb → 追加 GDOU_WECOM 适配器 → 只保留广海学校条目
     → 更新 offline_schools.zip → 改写 resources.arsc 应用名（广海拾光）
     → 改写 classes.dex 的 JS_INTERCEPT_POST（文档创建时提前白屏字符页）
     → 重打包 APK（跳过旧签名）→ zipalign → apksigner 签名
"""
import io, os, shutil, struct, zipfile, subprocess, hashlib, zlib

WORK = r"C:/Users/Lenovo/gdou-adapter/work"
SRC_APK = r"D:/DestTop/拾光课程表/拾光课程表-新手机用(arm64).apk"
OUT_APK = r"D:/DestTop/拾光课程表/拾光课程表-广海增强版(arm64).apk"
ZIP_ENTRY = "assets/composeResources/shiguangschedule.shared.generated.resources/files/offline_schools.zip"
BT = r"C:/Users/Lenovo/android-sdk/build-tools/34.0.0"
BT36 = r"C:/Users/Lenovo/android-sdk/build-tools/36.0.0"  # zipalign 需 -P 16（安卓15+ 16KB页对齐）
KS = r"C:/Users/Lenovo/shiguang-build-src/build/debug.jks"

# ---------- protobuf 手工编解码 ----------

def read_varint(b, i):
    v = 0; s = 0
    while True:
        x = b[i]; i += 1
        v |= (x & 0x7F) << s
        if not (x & 0x80): return v, i
        s += 7

def parse_fields(b):
    out = []
    i = 0
    while i < len(b):
        tag, i = read_varint(b, i)
        fn, wt = tag >> 3, tag & 7
        if wt == 0:
            v, i = read_varint(b, i)
        elif wt == 2:
            l, i = read_varint(b, i)
            v = b[i:i+l]; i += l
        elif wt == 5: v = b[i:i+4]; i += 4
        elif wt == 1: v = b[i:i+8]; i += 8
        else: raise ValueError(f"wire type {wt}")
        out.append((fn, wt, v))
    return out

def tag_bytes(fn, wt):
    return bytes([ (fn << 3) | wt ])

def enc_varint(v):
    out = bytearray()
    while True:
        b7 = v & 0x7F
        v >>= 7
        if v: out.append(b7 | 0x80)
        else:
            out.append(b7); break
    return bytes(out)

def enc_str(fn, s):
    d = s.encode("utf-8")
    return tag_bytes(fn, 2) + enc_varint(len(d)) + d

def enc_msg(fn, payload):
    return tag_bytes(fn, 2) + enc_varint(len(payload)) + payload

def enc_varint_field(fn, v):
    return tag_bytes(fn, 0) + enc_varint(v)

def reemit(fields, extra=None):
    """按原始顺序重新编码字段；extra: {fn: [(wt, value_bytes), ...]} 追加到末尾"""
    out = bytearray()
    for fn, wt, v in fields:
        if wt == 0:
            out += enc_varint_field(fn, v)
        elif wt == 2:
            out += enc_msg(fn, v)
        elif wt == 5: out += tag_bytes(fn, 5) + v
        elif wt == 1: out += tag_bytes(fn, 1) + v
    if extra:
        for fn, payload in extra:
            out += enc_msg(fn, payload)
    return bytes(out)

# ---------- 1. 构造 Adapter 消息 ----------

IMPORT_URL = ("https://wfw.gdou.edu.cn/https://jw.gdou.edu.cn/xkcx/xkmdcx_cxXkmdcxIndex.html"
              "?doType=query&gnmkdm=N255010&xnm=&xqm=&kzlx=ck"
              "&queryModel.showCount=1000&queryModel.sortName=xnmc")

PROBE_URL_JW = "https://wfw.gdou.edu.cn/https://jw.gdou.edu.cn/"
# 说明：校外直连 jw.gdou.edu.cn 不通，必须走 wfw.gdou.edu.cn 网关；
# 选课记录页数据已采集过，教务探测起点改为 jw 主页（登录后应有功能菜单，
# 可切换到考试查询/成绩查询/创新分页面后再点执行导入）。
PROBE_URL_XG = "https://xg.gdou.edu.cn/xsfw/sys/grzxapp/*default/index.do#/grzx"

# 调试适配器集合（幂等清理时一并移除）
EXTRA_ADAPTER_IDS = ("GDOU_WECOM", "GDOU_OVERVIEW", "GDOU_PROBE_JW", "GDOU_PROBE_XG")

def build_adapter(aid, name, script, url, desc):
    return b"".join([
        enc_str(1, aid),
        enc_str(2, name),
        enc_varint_field(3, 2),  # BACHELOR_AND_ASSOCIATE
        enc_str(4, script),
        enc_str(5, url),
        enc_str(6, desc),
        enc_str(7, "GDou Student"),
    ])

adapter = build_adapter(
    "GDOU_WECOM", "广海·企业微信网关同步", "gdou_wecom.js", IMPORT_URL,
    "经 WebVPN 网关读取选课记录接口（sksj 格式），可选学期导入；"
    "导入前展示学业概览（学分统计/毕业缺口/绩点/考试安排）。"
    "需先完成统一认证登录（支持企业微信扫码）。与官方教务适配互补。")
overview = build_adapter(
    "GDOU_OVERVIEW", "学业概览·广海（免导入）", "gdou_overview.js", IMPORT_URL,
    "只查询不导入：展示总学分/各学期学分/公选模块明细/限选/创新类学分、"
    "毕业缺口（要求166·已获得）、加权绩点、考试安排。需先登录网关。")
probe_jw = build_adapter(
    "GDOU_PROBE_JW", "学业探测·教务（调试）", "gdou_probe.js", PROBE_URL_JW,
    "调试工具：登录教务系统后，切到课表/考试/成绩/创新分所在页面点「执行导入」，"
    "会把页面原始文本与接口线索分页弹出，逐页截图反馈即可。不保存任何数据。")
probe_xg = build_adapter(
    "GDOU_PROBE_XG", "学业探测·学工（调试）", "gdou_probe.js", PROBE_URL_XG,
    "调试工具：登录学工个人中心（综合测评页）后点「执行导入」，"
    "抓取综测总分与专业排名的页面原始数据供校准。不保存任何数据。")
EXTRA_ADAPTERS = [adapter, overview, probe_jw, probe_xg]

# ---------- 2. 修改 school_index.pb ----------

pb_path = os.path.join(WORK, "repo", "index", "school_index.pb")
data = open(pb_path, "rb").read()

# 幂等：若已包含我们追加的适配器则先移除
def strip_extra(fields):
    schools_out = []
    for fn, wt, v in fields:
        if fn == 3:
            sf = parse_fields(v)
            sid = next((x[2].decode() for x in sf if x[0] == 1), "")
            if sid == "GDOU":
                sf = [x for x in sf
                      if not (x[0] == 5 and any(
                          eid.encode() in x[2] for eid in EXTRA_ADAPTER_IDS))]
                v = reemit(sf)
        schools_out.append((fn, wt, v))
    return schools_out

top = strip_extra(parse_fields(data))

# 只保留广东海洋大学条目（其他学校的入口全部隐藏）
kept = []
hidden = 0
for fn, wt, v in top:
    if fn == 3 and isinstance(v, bytes):
        sid = next((x[2].decode() for x in parse_fields(v) if x[0] == 1), "")
        if sid == "GDOU":
            kept.append((fn, wt, v))
        else:
            hidden += 1
    else:
        kept.append((fn, wt, v))
top = kept
print(f"      学校索引: 隐藏 {hidden} 所其他学校，仅保留 GDOU")

found = False
new_top = []
for fn, wt, v in top:
    if fn == 3 and isinstance(v, bytes):
        school_fields = parse_fields(v)
        sid = None
        for f2, w2, v2 in school_fields:
            if f2 == 1: sid = v2.decode("utf-8")
        if sid == "GDOU":
            found = True
            v = reemit(school_fields, extra=[(5, a) for a in EXTRA_ADAPTERS])
        new_top.append((fn, wt, v))
    else:
        new_top.append((fn, wt, v))
assert found, "未找到 GDOU 学校条目"
new_pb = reemit(new_top)
open(pb_path, "wb").write(new_pb)
print(f"[1/4] school_index.pb 已更新: {len(data)} -> {len(new_pb)} 字节")

# 验证：重新解析确认 GDOU 适配器数量
schools = []
for fn, wt, v in parse_fields(new_pb):
    if fn == 3:
        f = parse_fields(v)
        sid = next((x[2].decode() for x in f if x[0] == 1), None)
        if sid == "GDOU":
            adapters = [x for x in f if x[0] == 5]
            print(f"      GDOU 适配器数: {len(adapters)}")
            for a in adapters:
                af = parse_fields(a[2])
                name = next((x[2].decode() for x in af if x[0] == 2), "?")
                print(f"      - {name}")
            assert len(adapters) == 7, f"适配器数量异常: {len(adapters)}"

# ---------- 3. 重打包 offline_schools.zip（保留原条目结构） ----------

zip_path = os.path.join(WORK, "offline_schools_new.zip")
src_zip_path = os.path.join(WORK, "offline_schools.zip")
with zipfile.ZipFile(src_zip_path) as zin, \
     zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as zout:
    js_name = "schools/resources/GDOU/gdou_wecom.js"
    probe_js_name = "schools/resources/GDOU/gdou_probe.js"
    ov_js_name = "schools/resources/GDOU/gdou_overview.js"
    pb_name = "index/school_index.pb"
    js_data = open(os.path.join(WORK, "repo", "schools", "resources", "GDOU", "gdou_wecom.js"), "rb").read()
    probe_js_data = open(os.path.join(WORK, "repo", "schools", "resources", "GDOU", "gdou_probe.js"), "rb").read()
    ov_js_data = open(os.path.join(WORK, "repo", "schools", "resources", "GDOU", "gdou_overview.js"), "rb").read()
    for item in zin.infolist():
        if item.filename == pb_name:
            zout.writestr(pb_name, new_pb)          # 替换为新版
        elif item.filename in (js_name, probe_js_name, ov_js_name):
            continue                                 # 不应存在，防重复
        else:
            zout.writestr(item.filename, zin.read(item.filename))
    zout.writestr(js_name, js_data)                  # 网关适配脚本
    zout.writestr(ov_js_name, ov_js_data)            # 学业概览脚本（免导入）
    zout.writestr(probe_js_name, probe_js_data)      # 学业探测脚本
print("[2/4] offline_schools.zip 已重打包")

# ---------- 3.5 改写 resources.arsc 应用名（广海拾光） ----------

APP_LABELS = [
    ("拾光课程表", "广海拾光"),
    ("拾光課程表", "廣海拾光"),
    ("Shiguang Schedule", "GDou ShiGuang"),
]

def patch_arsc(arsc: bytes) -> bytes:
    """在 UTF-8 字符串池中就地替换应用名（保持条目总长不变，用 0 填充）。"""
    def u16(b, o): return struct.unpack_from("<H", b, o)[0]
    def u32(b, o): return struct.unpack_from("<I", b, o)[0]
    buf = bytearray(arsc)
    patched = []

    pos = 0
    while pos < len(buf):
        ctype = u16(buf, pos)
        if ctype == 0x0001:  # StringPool
            hdr_sz = u16(buf, pos+2)
            str_count = u32(buf, pos+8)
            flags = u32(buf, pos+16)
            str_start = u32(buf, pos+20)
            if flags & 0x100:  # UTF-8
                base = pos + str_start
                for i in range(str_count):
                    off = u32(buf, pos+28+i*4)
                    p = base + off
                    # 字符数（1-2 字节变体）
                    n1 = buf[p]; q = p + 1
                    if n1 & 0x80: n1 = ((n1 & 0x7F) << 8) | buf[q]; q += 1
                    n2 = buf[q]; q += 1
                    if n2 & 0x80: n2 = ((n2 & 0x7F) << 8) | buf[q]; q += 1
                    s = bytes(buf[q:q+n2]).decode("utf-8", "replace")
                    for old, new in APP_LABELS:
                        if s == old:
                            new_b = new.encode("utf-8")
                            assert len(new_b) <= n2, f"新字符串过长: {new}"
                            # 旧条目总长 = 前缀起点到数据+null 结束
                            old_total = (q - p) + n2 + 1
                            # 重写：新前缀 + 新数据 + null + 填充
                            out = bytearray()
                            out.append(len(new))            # 字符数
                            out.append(len(new_b))          # 字节数
                            out += new_b
                            out.append(0)                   # null 结束
                            out += b"\x00" * (old_total - len(out))
                            buf[p:p+old_total] = out
                            patched.append((old, new))
                            break
            break
        elif ctype == 0x0002:  # Table：容器，下钻进子 chunk
            pos += u16(buf, pos+2)
        else:                   # 其他顶层 chunk 按块跳过
            pos += u32(buf, pos+4)
    return bytes(buf), patched

zf = zipfile.ZipFile(SRC_APK)
arsc_patched, names = patch_arsc(zf.read("resources.arsc"))
zf.close()
print(f"[3.5/4] resources.arsc 应用名改写: {names}")
assert len(names) == 3, "应用名替换数量异常"

# ---------- 3.6 改写 classes.dex：JS_INTERCEPT_POST 提前白屏 ----------

# 背景：适配脚本只在点击「执行导入」后才注入，导致白屏晚于字符页出现。
# 但 App 会把 JS_INTERCEPT_POST 通过 addDocumentStartJavaScript 注入到
# 每个页面的文档创建阶段。把它等长替换为「原拦截逻辑压缩版 + 广海数据页
# 提前白屏」，登录跳转到字符页的瞬间即为白屏，用户看不到原始 JSON 字符。
# 为不破坏 dex 字符串表的字典序（二分查找依赖），保留原字符串前 64 字节。

INTERCEPT_MARKER = b"Unified X-Requested-With interceptor active"
INTERCEPT_HEAD_KEEP = 64  # 原样保留的前缀长度，保证字符串表排序不变

def uleb_read(b, i):
    v = 0; s = 0
    while True:
        x = b[i]; i += 1
        v |= (x & 0x7F) << s
        if not (x & 0x80): return v, i
        s += 7

def uleb_write(v):
    return enc_varint(v)

def patch_dex_string(dex: bytes) -> bytes:
    """在 dex 中定位 JS_INTERCEPT_POST 字符串并等长替换。"""
    cnt = dex.count(INTERCEPT_MARKER)
    if cnt == 0:
        return dex  # 已换过或结构变化，跳过
    assert cnt == 1, f"标记出现 {cnt} 次"
    m = dex.find(INTERCEPT_MARKER)
    s0 = dex.rfind(b"(function() {", 0, m)
    assert s0 != -1
    e = dex.find(b"\x00", m, m + 64)
    assert e != -1
    old_len = e - s0                       # MUTF-8 字节长（不含 null）
    # 从更近的位置逐个尝试，确保前缀值与字符串实际 UTF-16 数一致
    ok = False
    pstart = None
    for k in (1, 2, 3):
        try:
            v, p2 = uleb_read(dex, s0 - k)
        except Exception:
            continue
        text = dex[s0:e].decode("utf-8", "replace")
        if v == len(text) and p2 == s0:
            old_units, pstart = v, s0 - k
            ok = True
            break
    assert ok, "未定位到合法的长度前缀"
    print(f"      dex 字符串: 起点 {s0}，字节长 {old_len}，UTF-16 数 {old_units}")

    replacement = open(REPLACEMENT_JS, "rb").read().decode("utf-8")
    # 拼接：保留前缀（截断在 'if (!b' 处）→ 续接守卫 → 压缩主体 + 白屏钩子
    assert replacement.startswith("(function(){var b=window.WebPostService;")
    body_from_H = replacement[replacement.index("var H="):]
    new_js = dex[s0:s0 + INTERCEPT_HEAD_KEEP].decode("utf-8") \
        + "ridge || window._postInterceptInjected)return;" \
        + "window._postInterceptInjected=true;" \
        + body_from_H
    new_b = new_js.encode("ascii")
    assert len(new_b) <= old_len, f"替换脚本过长: {len(new_b)} > {old_len}"
    padded = new_b + b" " * (old_len - len(new_b))  # 全 ASCII → 字节数==UTF-16 数
    new_units = old_len
    old_pref = dex[pstart:s0]
    new_pref = uleb_write(new_units)
    assert len(new_pref) == len(old_pref), \
        f"长度前缀字节数变化: {len(old_pref)} -> {len(new_pref)}"
    out = bytearray(dex)
    out[pstart:s0] = new_pref
    out[s0:e] = padded
    # 重算 dex 头部 SHA-1 签名（offset 12-31，对 offset 32 起全部字节）
    # 与 Adler32 校验和（offset 8-11，对 offset 12 起全部字节）。
    # 不重算的话系统 dex 校验不过，App 启动即闪退。
    out[12:32] = hashlib.sha1(bytes(out[32:])).digest()
    struct.pack_into("<I", out, 8, zlib.adler32(bytes(out[12:])) & 0xFFFFFFFF)
    print(f"      JS_INTERCEPT_POST 已替换: 新脚本 {len(new_b)} 字节 + {old_len - len(new_b)} 空格填充（dex 头校验已重算）")
    return bytes(out)

REPLACEMENT_JS = os.path.join(WORK, "js_intercept_replacement.js")
zf = zipfile.ZipFile(SRC_APK)
dex_patched_map = {}
patched_dex = 0
for name in zf.namelist():
    if name.endswith(".dex"):
        nd = patch_dex_string(zf.read(name))
        if nd != zf.read(name):
            dex_patched_map[name] = nd
            patched_dex += 1
zf.close()
assert patched_dex == 1, f"应恰好替换 1 个 dex，实际 {patched_dex}"
print(f"[3.6/4] classes.dex 提前白屏钩子已注入: {list(dex_patched_map)}")

# ---------- 4. 重打包 APK ----------

tmp_apk = os.path.join(WORK, "patched.apk")
with zipfile.ZipFile(SRC_APK) as zin, \
     zipfile.ZipFile(tmp_apk, "w") as zout:
    for item in zin.infolist():
        name = item.filename
        # 跳过旧签名文件
        base = name.upper()
        if name.startswith("META-INF/") and (
                base.endswith(".SF") or base.endswith(".RSA") or
                base.endswith(".EC") or base.endswith(".DSA") or
                name.upper() == "META-INF/MANIFEST.MF"):
            continue
        payload = zin.read(name)
        if name == ZIP_ENTRY:
            payload = open(zip_path, "rb").read()
        elif name == "resources.arsc":
            payload = arsc_patched
        elif name in dex_patched_map:
            payload = dex_patched_map[name]
        zout.writestr(zipfile.ZipInfo(name, date_time=item.date_time),
                      payload, compress_type=item.compress_type)
print("[3/4] APK 已重打包（跳过旧签名）")

# ---------- 5. zipalign + 签名 ----------

SIGN_ENV = dict(os.environ, JAVA_HOME=r"C:/Program Files/Microsoft/jdk-17.0.21.102-hotspot")

aligned = os.path.join(WORK, "aligned.apk")
subprocess.run([f"{BT36}/zipalign.exe", "-f", "-P", "16", "4", tmp_apk, aligned], check=True)
if os.path.exists(OUT_APK):
    os.remove(OUT_APK)
r = subprocess.run([f"{BT}/apksigner.bat", "sign",
                    "--ks", KS, "--ks-pass", "pass:123456",
                    "--ks-key-alias", "shiguang",
                    "--out", OUT_APK, aligned],
                   capture_output=True, text=True, env=SIGN_ENV)
assert r.returncode == 0, r.stderr
print("[4/4] 已签名:", OUT_APK)

# 校验
v = subprocess.run([f"{BT}/apksigner.bat", "verify", "--print-certs", OUT_APK],
                   capture_output=True, text=True, env=SIGN_ENV)
print(v.stdout[:300] or v.stderr[:300])
sz = os.path.getsize(OUT_APK)
print(f"完成，大小 {sz/1024/1024:.1f} MB")
