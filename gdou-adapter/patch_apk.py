# -*- coding: utf-8 -*-
"""把 GDOU 企业微信网关适配器打进拾光课程表官方 APK（无需重新编译整个工程）。

流程：解码 school_index.pb → 追加 GDOU_WECOM 适配器 → 只保留广海学校条目
     → 更新 offline_schools.zip → 改写 resources.arsc 应用名（广海拾光）
     → 重打包 APK（跳过旧签名）→ zipalign → apksigner 签名
"""
import io, os, shutil, struct, zipfile, subprocess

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

# ---------- 1. 构造新 Adapter 消息 ----------

IMPORT_URL = ("https://wfw.gdou.edu.cn/https://jw.gdou.edu.cn/xkcx/xkmdcx_cxXkmdcxIndex.html"
              "?doType=query&gnmkdm=N255010&xnm=&xqm=&kzlx=ck"
              "&queryModel.showCount=1000&queryModel.sortName=xnmc")

adapter = b"".join([
    enc_str(1, "GDOU_WECOM"),
    enc_str(2, "广海·企业微信网关同步"),
    enc_varint_field(3, 2),  # BACHELOR_AND_ASSOCIATE
    enc_str(4, "gdou_wecom.js"),
    enc_str(5, IMPORT_URL),
    enc_str(6, "经 WebVPN 网关读取选课记录接口（sksj 格式），可选学期导入；"
               "需先完成统一认证登录（支持企业微信扫码）。与官方教务适配互补。"),
    enc_str(7, "GDou Student"),
])

# ---------- 2. 修改 school_index.pb ----------

pb_path = os.path.join(WORK, "repo", "index", "school_index.pb")
data = open(pb_path, "rb").read()

# 幂等：若已包含 GDOU_WECOM 则先移除旧的追加项
def strip_wecom(fields):
    schools_out = []
    for fn, wt, v in fields:
        if fn == 3:
            sf = parse_fields(v)
            sid = next((x[2].decode() for x in sf if x[0] == 1), "")
            if sid == "GDOU":
                sf = [x for x in sf
                      if not (x[0] == 5 and b"GDOU_WECOM" in x[2])]
                v = reemit(sf)
        schools_out.append((fn, wt, v))
    return schools_out

top = strip_wecom(parse_fields(data))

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
            v = reemit(school_fields, extra=[(5, adapter)])
        new_top.append((fn, wt, v))
    else:
        new_top.append((fn, wt, v))
assert found, "未找到 GDOU 学校条目"
new_pb = reemit(new_top)
open(pb_path, "wb").write(new_pb)
print(f"[1/4] school_index.pb 已更新: {len(data)} -> {len(new_pb)} 字节")

# 验证：重新解析确认 GDOU 现在有 2 个适配器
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
            assert len(adapters) == 4, f"适配器数量异常: {len(adapters)}"

# ---------- 3. 重打包 offline_schools.zip（保留原条目结构） ----------

zip_path = os.path.join(WORK, "offline_schools_new.zip")
src_zip_path = os.path.join(WORK, "offline_schools.zip")
with zipfile.ZipFile(src_zip_path) as zin, \
     zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as zout:
    js_name = "schools/resources/GDOU/gdou_wecom.js"
    pb_name = "index/school_index.pb"
    js_data = open(os.path.join(WORK, "repo", "schools", "resources", "GDOU", "gdou_wecom.js"), "rb").read()
    for item in zin.infolist():
        if item.filename == pb_name:
            zout.writestr(pb_name, new_pb)          # 替换为新版
        elif item.filename == js_name:
            continue                                 # 不应存在，防重复
        else:
            zout.writestr(item.filename, zin.read(item.filename))
    zout.writestr(js_name, js_data)                  # 新增适配脚本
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
        zout.writestr(zipfile.ZipInfo(name, date_time=item.date_time),
                      payload, compress_type=item.compress_type)
print("[3/4] APK 已重打包（跳过旧签名）")

# ---------- 5. zipalign + 签名 ----------

aligned = os.path.join(WORK, "aligned.apk")
subprocess.run([f"{BT36}/zipalign.exe", "-f", "-P", "16", "4", tmp_apk, aligned], check=True)
if os.path.exists(OUT_APK):
    os.remove(OUT_APK)
r = subprocess.run([f"{BT}/apksigner.bat", "sign",
                    "--ks", KS, "--ks-pass", "pass:123456",
                    "--ks-key-alias", "shiguang",
                    "--out", OUT_APK, aligned],
                   capture_output=True, text=True)
assert r.returncode == 0, r.stderr
print("[4/4] 已签名:", OUT_APK)

# 校验
v = subprocess.run([f"{BT}/apksigner.bat", "verify", "--print-certs", OUT_APK],
                   capture_output=True, text=True)
print(v.stdout[:300] or v.stderr[:300])
sz = os.path.getsize(OUT_APK)
print(f"完成，大小 {sz/1024/1024:.1f} MB")
