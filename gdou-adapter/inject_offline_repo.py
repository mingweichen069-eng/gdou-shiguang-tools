# -*- coding: utf-8 -*-
"""把真实离线适配仓库（含 GDOU 适配器）注入拾光课程表源码仓库的资产目录。

源码仓库 shared/assets/offline_repo/ 只是占位（测试大学），真实仓库数据在
gdou-adapter/work/repo/（克隆自官方 shiguang_warehouse 且已打过 GDOU 补丁）。
gradle 的 packSchoolsZip Task 会把该目录打成 composeResources 内的
offline_schools.zip，随 APK 分发。
"""
import os, shutil

SRC = r"C:/Users/Lenovo/gdou-adapter/work/repo"
REPO = r"C:/Users/Lenovo/shiguang-src/shared/assets/offline_repo"

# 1. 清空占位目录并整库复制
if os.path.exists(REPO):
    shutil.rmtree(REPO)
shutil.copytree(SRC, REPO)
print("已整库复制 work/repo -> offline_repo")

# 2. 校验 pb
def read_varint(b, i):
    v = 0; s = 0
    while True:
        x = b[i]; i += 1
        v |= (x & 0x7F) << s
        if not x & 0x80: return v, i
        s += 7

def parse_fields(b):
    out = []; i = 0
    while i < len(b):
        tag, i = read_varint(b, i)
        fn, wt = tag >> 3, tag & 7
        if wt == 0: v, i = read_varint(b, i)
        elif wt == 2:
            l, i = read_varint(b, i); v = b[i:i+l]; i += l
        else: raise ValueError(wt)
        out.append((fn, wt, v))
    return out

pb = open(os.path.join(REPO, "index", "school_index.pb"), "rb").read()
schools = []
for fn, wt, v in parse_fields(pb):
    if fn == 3:
        sf = parse_fields(v)
        sid = next((x[2].decode() for x in sf if x[0] == 1), "?")
        names = [next((x[2].decode() for x in parse_fields(a[2]) if x[0] == 2), "?")
                 for a in sf if a[0] == 5]
        schools.append((sid, names))

assert len(schools) == 1 and schools[0][0] == "GDOU", schools
print("学校:", schools[0][0], "| 适配器", len(schools[0][1]), "个:")
for n in schools[0][1]:
    print("  -", n)

js = os.listdir(os.path.join(REPO, "schools", "resources", "GDOU"))
print("GDOU 脚本:", js)
assert all(f in js for f in
           ("gdou_wecom.js", "gdou_overview.js", "gdou_probe.js"))
print("OK: 源码 offline_repo 注入完成")
