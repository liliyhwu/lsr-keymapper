#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""键位 JSON 的字段完整性检查（不用跑 Android 也能查）。

背景：APP 的存档/分享码走 Store.toJson ↔ Store.fromJson，而板子走 Profile.toBytes。
两边字段必须一样，否则「存一次再读回来」就悄悄丢设置——2.0.3 的「滑动时长/弯曲」
就是这么丢的（Node 有字段，toJson 没写、fromJson 没读）。这里直接读源码做静态比对：
Profile.Node 的每个字段，都必须在 toJson 里 `.put("字段", ...)`、在 fromJson 里被读回来。
"""
import re
import sys
import pathlib

root = pathlib.Path(__file__).resolve().parent.parent
prof = (root / "android-app/src/com/lsr/keymapper/Profile.java").read_text(encoding="utf-8")
store = (root / "android-app/src/com/lsr/keymapper/Store.java").read_text(encoding="utf-8")

fails = []


def fail(msg):
    fails.append(msg)
    print("FAIL  " + msg)


# 1. Node 的字段清单
m = re.search(r"static final class Node\s*\{(.*?)\n    \}", prof, re.S)
if not m:
    fail("找不到 Profile.Node 定义")
    sys.exit(1)
fields = []
for line in m.group(1).splitlines():
    line = line.split("//")[0]
    if "(" in line:          # 字段都写在最前面，碰到方法就停
        break
    mm = re.match(r"\s*(?:int|float|boolean)\s+(.+?);", line)
    if not mm:
        continue
    for part in mm.group(1).split(","):
        name = part.split("=")[0].strip()
        if re.match(r"^[a-z][A-Za-z0-9]*$", name):
            fields.append(name)
if len(fields) < 15:
    fail("Node 字段只认出 %d 个，正则可能失效：%s" % (len(fields), fields))

# 2. toJson 里节点那段、fromJson 里节点那段
tj = re.search(r"for \(Profile\.Node n : p\.nodes\)(.*?)return o\.put\(\"nodes\"", store, re.S)
fj = re.search(r"for \(int i = 0; i < Math\.min\(ns\.length\(\), Profile\.MAX_NODES\)(.*?)\n        return p;", store, re.S)
if not tj:
    fail("找不到 toJson 的节点写入段")
if not fj:
    fail("找不到 fromJson 的节点读取段")
if tj and fj:
    tseg, fseg = tj.group(1), fj.group(1)
    for f in fields:
        if '"%s"' % f not in tseg:
            fail("导出 toJson 少了节点字段 %s" % f)
        if '"%s"' % f not in fseg:
            fail("导入 fromJson 少了节点字段 %s" % f)

if fails:
    print("\n%d 项没过" % len(fails))
    sys.exit(1)
print("键位 JSON 字段完整：%d 个节点字段，导出/导入都在" % len(fields))
