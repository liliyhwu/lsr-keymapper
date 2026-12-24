#!/usr/bin/env python3
"""生成 LSR 的自适应图标（矢量）。

原来只有一张 512 的圆角方图当 icon：桌面把它整体缩进安全区，圆形/方圆遮罩下就变成
中间一小块、四周一圈留白。现在按 Android 自适应图标的规范拆成三层：
  background 108dp 满幅深色径向渐变，跟着遮罩铺满，没有自己的圆角
  foreground 只有 LSR 字形和青色弧线，宽占 72%，落在安全区里
  monochrome Android 13 主题图标的 alpha 遮罩
字形用 Liberation Sans Bold（Arial 同度量）转成矢量路径，和原图的手感一致，
但任何尺寸都不糊；几何全部按原图 512 上量出来的位置换算。
"""
import os
from fontTools.ttLib import TTFont
from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.misc.transform import Transform
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import numpy as np

APP = 'android-app'
SRC = f'{APP}/res/drawable-nodpi/icon_lsr.png'
FONT = '/usr/share/fonts/truetype/liberation2/LiberationSans-Bold.ttf'

# ---- 原图（512）上量出来的几何 ----
CONTENT = (105, 175, 409, 403)          # 字形 + 弧线的外框
CX, CY = (CONTENT[0] + CONTENT[2]) / 2, (CONTENT[1] + CONTENT[3]) / 2
R_SAFE = 33.0                           # 可见区半径 36dp，留 3dp 余量给圆形遮罩
def _fit(width):
    """给内容宽度，算出圆形遮罩下最外面那个角离中心的距离。"""
    sc = width / (CONTENT[2] - CONTENT[0])
    def m(x, y): return (54 + (x - CX) * sc - 18, 54 + (y - CY) * sc - 18)   # 换到「可见区 72dp」坐标
    pts = [m(105, 175), m(409, 175), m(105, 299), m(409, 299), m(117, 349), m(396, 349), m(257, 403)]
    return max(((x - 36) ** 2 + (y - 36) ** 2) ** .5 for x, y in pts)

CONTENT_W = max(w for w in range(40, 71) if _fit(w) <= R_SAFE)   # 取圆形遮罩下不切到字的做大宽度
S = CONTENT_W / (CONTENT[2] - CONTENT[0])           # 原图 px → dp
def px(x, y): return (54 + (x - CX) * S, 54 + (y - CY) * S)

CAP_TOP, BASELINE = px(0, CONTENT[1])[1], px(0, 299)[1]
INK_W = (CONTENT[2] - CONTENT[0]) * S
INK_LEFT = px(CONTENT[0], 0)[0]

# ---- 弧线：原图里从 (117,349) 到 (396,349)，中间下到 (257,400) ----
ARC = [px(117, 349), px(257, 451), px(396, 349)]      # 二次贝塞尔，控制点由中点反推
ARC_W = 5.5 * S

# ---- 颜色（原图取样）----
SILVER = ['#FFFFFF', '#E7EBF2', '#C0C9D4', '#EFF1F5', '#FFFFFF']
BG_IN, BG_OUT = '#0E0F1A', '#07070A'
cyan = '#35F0FA'

f = TTFont(FONT)
upem = f['head'].unitsPerEm
cap = f['OS/2'].sCapHeight
k = (BASELINE - CAP_TOP) / cap                  # 字体单位 → dp
gs, cmap = f.getGlyphSet(), f.getBestCmap()

def draw_letters_at(tracking_dp, dx):
    out, xs = [], []
    x = 0.0
    for ch in 'LSR':
        name = cmap[ord(ch)]
        sp = SVGPathPen(gs, ntos=lambda v: f'{v:.2f}'.rstrip('0').rstrip('.'))
        gs[name].draw(TransformPen(sp, Transform(k, 0, 0, -k, x + dx, BASELINE)))
        out.append(sp.getCommands())
        bp = BoundsPen(gs)
        gs[name].draw(TransformPen(bp, Transform(k, 0, 0, -k, x + dx, BASELINE)))
        xs += [bp.bounds[0], bp.bounds[2]]
        x += f['hmtx'][name][0] * k + tracking_dp
    return out, (min(xs), max(xs))

# 先量 0 字距的墨迹宽，再解字距（宽度随字距线性变化，两个间隙）
_, (l0, r0) = draw_letters_at(0, 0)
tracking = (INK_W - (r0 - l0)) / 2
_, (la, _ra) = draw_letters_at(tracking, 0)
shift = INK_LEFT - la                                  # 让墨迹左端落在 15.12dp
paths, (l, r) = draw_letters_at(tracking, shift)
assert abs((r - l) - INK_W) < 1.0 and abs(l - INK_LEFT) < 1.0, (l, r)

def arc_path(a):
    (x0, y0), (cx, cy), (x1, y1) = a
    return (f'M{x0:.2f},{y0:.2f}Q{cx:.2f},{cy:.2f} {x1:.2f},{y1:.2f}')

def vector(paths_data, silver):
    """拼一份 vector drawable。silver=True 用银色渐变，False 全白（单色层）。"""
    if silver:
        fill = ('<aapt:attr name="android:fillColor"><gradient android:type="linear" '
                f'android:startX="0" android:startY="{CAP_TOP:.2f}" android:endX="0" android:endY="{BASELINE:.2f}">'
                + ''.join(f'<item android:color="{c}" android:offset="{i / (len(SILVER) - 1):.2f}"/>'
                          for i, c in enumerate(SILVER))
                + '</gradient></aapt:attr>')
        glyph = ''.join(f'<path android:pathData="{p}">{fill}</path>' for p in paths_data)
        stroke = cyan
        glow = (f'<path android:pathData="{arc_path(ARC)}" android:strokeColor="#2222D3EE" '
                f'android:strokeWidth="{ARC_W * 4:.2f}" android:strokeLineCap="round"/>'
                f'<path android:pathData="{arc_path(ARC)}" android:strokeColor="#5522D3EE" '
                f'android:strokeWidth="{ARC_W * 2.2:.2f}" android:strokeLineCap="round"/>')
        dot = '#CC35F0FA'
    else:
        glyph = ''.join(f'<path android:pathData="{p}" android:fillColor="#FFFFFFFF"/>' for p in paths_data)
        stroke = '#FFFFFFFF'
        glow = ''
        dot = '#FFFFFFFF'
    body = (glyph + glow +
            f'<path android:pathData="{arc_path(ARC)}" android:strokeColor="{stroke}" '
            f'android:strokeWidth="{ARC_W:.2f}" android:strokeLineCap="round"/>')
    (ax, ay), _, (bx, by) = ARC
    for (cx_, cy_), rad in (((ax, ay), ARC_W * 2.1), ((bx, by), ARC_W * 1.5)):
        rr = rad / 2
        body += (f'<path android:pathData="M{cx_:.2f},{cy_ - rr:.2f}a{rr:.2f},{rr:.2f} 0 1,0 0,{rad:.2f}'
                 f'a{rr:.2f},{rr:.2f} 0 1,0 0,-{rad:.2f}" android:fillColor="{dot}"/>')
    return ('<vector xmlns:android="http://schemas.android.com/apk/res/android" '
            'xmlns:aapt="http://schemas.android.com/aapt" '
            'android:width="108dp" android:height="108dp" '
            'android:viewportWidth="108" android:viewportHeight="108">' + body + '</vector>')

os.makedirs(f'{APP}/res/drawable', exist_ok=True)
open(f'{APP}/res/drawable/ic_launcher_foreground.xml', 'w', encoding='utf-8').write(vector(paths, True))
open(f'{APP}/res/drawable/ic_launcher_monochrome.xml', 'w', encoding='utf-8').write(vector(paths, False))

BG = f'''<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <gradient android:type="radial" android:centerX="0.5" android:centerY="0.5"
        android:gradientRadius="76%" android:startColor="{BG_IN}" android:endColor="{BG_OUT}"/>
</shape>
'''
open(f'{APP}/res/drawable/ic_launcher_background.xml', 'w', encoding='utf-8').write(BG)

os.makedirs(f'{APP}/res/mipmap-anydpi-v26', exist_ok=True)
ADAPTIVE = '''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background"/>
    <foreground android:drawable="@drawable/ic_launcher_foreground"/>
    <monochrome android:drawable="@drawable/ic_launcher_monochrome"/>
</adaptive-icon>
'''
open(f'{APP}/res/mipmap-anydpi-v26/ic_launcher.xml', 'w', encoding='utf-8').write(ADAPTIVE)
open(f'{APP}/res/mipmap-anydpi-v26/ic_launcher_round.xml', 'w', encoding='utf-8').write(ADAPTIVE)

# ---- 旧系统（<26）的方形图标：沿用原图 ----
DENS = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
for d, s in DENS.items():
    os.makedirs(f'{APP}/res/mipmap-{d}', exist_ok=True)
    im = Image.open(SRC).convert('RGB').resize((s, s), Image.LANCZOS)
    im.save(f'{APP}/res/mipmap-{d}/ic_launcher.png')
    im.save(f'{APP}/res/mipmap-{d}/ic_launcher_round.png')

# ---------------- 预览：按同样的几何画一遍 ----------------
DP = 6                                  # 每 dp 6 像素，画完再缩，线条才干净
VISIBLE = 72                            # 自适应图标可见区是中间 72dp（外面 18dp 留给视差）

def render(dp_px=DP):
    size = int(108 * dp_px)
    # 背景径向渐变
    img = Image.new('RGB', (size, size), BG_OUT)
    p_ = img.load()
    c = size / 2
    ci = tuple(int(BG_IN[i:i + 2], 16) for i in (1, 3, 5))
    co = tuple(int(BG_OUT[i:i + 2], 16) for i in (1, 3, 5))
    for y in range(size):
        for x in range(size):
            t = min(1.0, ((x - c) ** 2 + (y - c) ** 2) ** .5 / (size * .76))
            p_[x, y] = tuple(int(ci[i] + (co[i] - ci[i]) * t) for i in range(3))
    img = img.convert('RGBA')

    # 字：同一支字体，套竖向银色渐变
    cap_px = (BASELINE - CAP_TOP) * dp_px
    fnt = ImageFont.truetype(FONT, int(round(cap_px / (cap / upem))))
    mask = Image.new('L', (size, size), 0)
    d = ImageDraw.Draw(mask)
    x = 0.0
    for ch in 'LSR':
        d.text(((x + shift) * dp_px, BASELINE * dp_px), ch, font=fnt, fill=255, anchor='ls')
        x += f['hmtx'][cmap[ord(ch)]][0] * k + tracking
    stops = [tuple(int(cc[i:i + 2], 16) for i in (1, 3, 5)) for cc in SILVER]
    grad = Image.new('RGB', (size, size))
    gp = grad.load()
    y0, y1 = CAP_TOP * dp_px, BASELINE * dp_px
    for y in range(size):
        t = min(1.0, max(0.0, (y - y0) / max(1.0, y1 - y0)))
        seg = t * (len(stops) - 1)
        i = min(len(stops) - 2, int(seg))
        fr = seg - i
        col = tuple(int(stops[i][j] + (stops[i + 1][j] - stops[i][j]) * fr) for j in range(3))
        for xx in range(size):
            gp[xx, y] = col
    img.paste(grad, (0, 0), mask)

    # 弧线：三层描边，和矢量里一样由宽到窄
    (x0, y0a), (cxq, cyq), (x1, y1a) = ARC
    pts = []
    for i in range(161):
        t = i / 160
        pts.append((((1 - t) ** 2 * x0 + 2 * (1 - t) * t * cxq + t ** 2 * x1) * dp_px,
                    ((1 - t) ** 2 * y0a + 2 * (1 - t) * t * cyq + t ** 2 * y1a) * dp_px))
    glow = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    dg = ImageDraw.Draw(glow)
    dg.line(pts, fill=(34, 211, 238, 70), width=max(1, int(ARC_W * dp_px * 6)), joint='curve')
    glow = glow.filter(ImageFilter.GaussianBlur(ARC_W * dp_px * 1.8))
    img.alpha_composite(glow)
    core = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    dc = ImageDraw.Draw(core)
    dc.line(pts, fill=(53, 240, 250, 150), width=max(2, int(ARC_W * dp_px * 2.4)), joint='curve')
    core = core.filter(ImageFilter.GaussianBlur(ARC_W * dp_px * .45))
    img.alpha_composite(core)
    core = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    dc = ImageDraw.Draw(core)
    dc.line(pts, fill=(90, 250, 255, 255), width=max(1, int(ARC_W * dp_px)), joint='curve')
    for (dx_, dy_), r_ in (((x0, y0a), ARC_W * 2.1), ((x1, y1a), ARC_W * 1.5)):
        dc.ellipse([dx_ * dp_px - r_ * dp_px / 2, dy_ * dp_px - r_ * dp_px / 2,
                    dx_ * dp_px + r_ * dp_px / 2, dy_ * dp_px + r_ * dp_px / 2],
                   fill=(120, 252, 255, 255))
    img.alpha_composite(core.filter(ImageFilter.GaussianBlur(max(0.5, ARC_W * dp_px * .12))))
    # 只留中间可见区
    pad = (size - VISIBLE * dp_px) // 2
    return img.crop((pad, pad, size - pad, size - pad))

def masked(shape, size=320):
    im = render().resize((size, size), Image.LANCZOS)
    m = Image.new('L', (size * 4, size * 4), 0)
    d = ImageDraw.Draw(m)
    if shape == 'circle':
        d.ellipse([0, 0, size * 4, size * 4], fill=255)
    else:
        d.rounded_rectangle([0, 0, size * 4, size * 4], radius=int(size * 4 * (.32 if shape == 'squircle' else .18)), fill=255)
    m = m.resize((size, size), Image.LANCZOS)
    out = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    out.paste(im, (0, 0), m)
    return out

canvas = Image.new('RGB', (3 * 340 + 20, 360), (24, 24, 26))
for i, sh in enumerate(['circle', 'squircle', 'round']):
    t = masked(sh)
    canvas.paste(t, (20 + i * 340, 20), t)
canvas.save('../图标预览.png')
print('已写出矢量前景/单色/背景 + anydpi-v26，预览：../图标预览.png')
print(f'字距 {tracking:.2f}dp，墨迹宽 {r - l:.2f}dp，左端 {l:.2f}dp，基线 {BASELINE:.2f}dp')
