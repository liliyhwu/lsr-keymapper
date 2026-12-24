package com.lsr.keymapper;

import android.graphics.*;
import android.view.View;

/**
 * 轨迹页和采样页的底图：石墨黑底、几团柔光（主色霓虹绿）、以轮盘为中心往外扩的同心圆和点阵。
 * 玻璃要有东西可以折射才看得出是玻璃，同心圆穿过玻璃边缘时会弯。整张是静止的，
 * 放在硬件图层里只画一次；{@link GlassView.Glass} 认得它，位置没变就不重录。
 */
final class HandSky extends View {
    private final float dp;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float cx = .5f, cy = .5f, from;               // 同心圆的中心（画面比例）、轮盘半径（px，圈内不画）
    private float[] dots = {};
    int version;                                         // 内容变过几次；玻璃靠它知道要重录

    HandSky(Ui ui) {
        super(ui.c);
        dp = ui.dp;
        setLayerType(LAYER_TYPE_HARDWARE, null);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    HandSky center(float x, float y, float r) {
        if (x != cx || y != cy || r != from) { cx = x; cy = y; from = r; version++; invalidate(); }
        return this;
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        version++;
        float g = 26 * dp;
        int nx = (int) Math.ceil(w / g), ny = (int) Math.ceil(h / g), i = 0;
        dots = new float[nx * ny * 2];
        for (int x = 0; x < nx; x++) for (int y = 0; y < ny; y++) { dots[i++] = (x + .5f) * g; dots[i++] = (y + .5f) * g; }
    }

    private void glow(Canvas c, float x, float y, float r, int color) {
        p.setShader(new RadialGradient(x, y, r, color, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, getWidth(), getHeight(), p);
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), big = Math.max(w, h), x = cx * w, y = cy * h;
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, 0, w * .4f, h, Skin.BG0, Skin.BG1, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        glow(c, x, y, big * .42f, Skin.alpha(Skin.ACCENT, .30f));       // 轮盘底下：霓虹绿的主光
        glow(c, w * .78f, h * .08f, big * .40f, Skin.alpha(Skin.ACCENT2, .26f));
        glow(c, w * .98f, h * .95f, big * .42f, Skin.alpha(Skin.OK, .22f));
        p.setShader(null);
        p.setColor(0x2EFFFFFF);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(2 * dp);
        c.drawPoints(dots, p);                           // 一次画完，不是一点一个指令
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.2f * dp);
        float step = 46 * dp, far = (float) Math.hypot(Math.max(x, w - x), Math.max(y, h - y));
        for (float r = from + step; r < far; r += step) {
            p.setColor(Color.argb(Math.round(54 - 30 * r / far), 163, 255, 18));   // 同心圆：主色淡掉
            c.drawCircle(x, y, r, p);
        }
        p.setStyle(Paint.Style.FILL);
    }
}
