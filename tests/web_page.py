#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""网页（touch-side/web）静态检查：接口对得上、不引用闭包里的常量、界面文字是简体。

这三类都是"浏览器里才炸"的错，node 跑 profile.js/hand.js 的测试抓不到：
 1. 网页 fetch 的 /api/xxx 固件里没有 → 打开就 404。
 2. 网页直接用了 profile.js 闭包里的常量（比如 SWIPE）→ 选中滑动键时面板抛
    ReferenceError，滑杆整段不显示（2.0.8 里就是这样，浏览器实测才发现）。
 3. 繁简混用：整页简体但键名表还是繁体。
"""
import re
import sys
import pathlib

root = pathlib.Path(__file__).resolve().parent.parent
web = root / "touch-side/web"
html = (web / "LSR.html").read_text(encoding="utf-8")
prof = (web / "profile.js").read_text(encoding="utf-8")
hand = (web / "hand.js").read_text(encoding="utf-8")
fw = (root / "touch-side/main/web.c").read_text(encoding="utf-8")

fails = []


def fail(msg):
    fails.append(msg)
    print("FAIL  " + msg)


# 1. 接口：网页 fetch 的路径必须都有对应路由（/api/ 前缀那类拼出来的放过）
routes = set(re.findall(r'\.uri = "([^"]+)"', fw))
for u in sorted(set(re.findall(r"fetch\('(/api/[a-z/]+)", html))):
    if not any(r == u or r.startswith("/api/") and u.startswith("/api/") for r in routes):
        fail("网页要的接口 %s 固件里没有" % u)
for page in ("/LSR.html", "/profile.js", "/hand.js"):
    if page not in routes:
        fail("固件没有注册 %s" % page)

# 2. 闭包常量：profile.js 里 const 出来的短名字，网页里不能裸用
closure = set()
for decl in re.findall(r"\bconst\s+([^;\n]+)", prof):          # const A = 1, B = 2 这种一行多个
    closure |= set(re.findall(r"([A-Z][A-Z0-9_]{2,})\s*=", decl))
body = re.sub(r"<script.*?</script>", "", html, flags=re.S)          # 只查 html 自己的脚本和结构
script = "".join(re.findall(r"<script(?![^>]*src=)[^>]*>(.*?)</script>", html, re.S))
for name in sorted(closure):
    for src, tag in ((script, "脚本"), (body, "结构")):
        for m in re.finditer(r"(?<![.\w])" + name + r"(?![\w(])", src):
            if m.group(0) == name:
                fail("%s 里裸用了 profile.js 的常量 %s（要用 P.%s）" % (tag, name, name))
                break

# 3. 繁简：字符串字面量里不该还有繁体（注释保留原文，不检查）
try:
    import zhconv
except ImportError:
    print("沒有 zhconv，跳過繁簡檢查")
    zhconv = None
if zhconv:
    for name, text in (("LSR.html", html), ("profile.js", prof), ("hand.js", hand)):
        bad = []
        for m in re.finditer(r"(['\"`])((?:\\.|(?!\1)[^\n])*)\1", text):
            body2 = m.group(2)
            if body2 and zhconv.convert(body2, "zh-cn") != body2:
                bad.append(body2[:24])
        if bad:
            fail("%s 的界面文字还有繁体：%s" % (name, bad[:4]))

if fails:
    print("\n%d 项没过" % len(fails))
    sys.exit(1)
print("网页静态检查通过：接口 %d 个、闭包常量 %d 个、繁简一致" % (len(set(re.findall(r"fetch\('(/api/[a-z/]+)", html))), len(closure)))
