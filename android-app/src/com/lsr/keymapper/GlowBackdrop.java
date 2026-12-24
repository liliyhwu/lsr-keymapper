package com.lsr.keymapper;

import android.graphics.*;
import android.view.View;

/**
 * 主画面的「电竞风」底：石墨渐变 + 几团霓虹绿／青柔光 + 一层很淡的点阵。
 * 只画一次（硬件图层），滚动时不重画；页面里的卡片是不透明的，所以底图再亮也不影响读字。
 * 这里的图也是 {@link GlassView} 的取样来源（stage 的子层），标签列和面板的玻璃才有东西可以折射。
 */
final class GlowBackdrop extends View {
    private final float dp;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] glowCol = {Skin.ACCENT, Skin.ACCENT2, Skin.ACCENT};
    private final float[] glowX = {.92f, .04f, .88f};
    private final float[] glowY = {-.04f, .46f, 1.02f};
    private final float[] glowR = {.62f, .50f, .58f};      // 相对长边的半径
    private final float[] glowA = {.22f, .12f, .12f};
    private float[] dots = {};
    int version;                                          // 大小变过就加一；玻璃靠它知道要重录

    GlowBackdrop(Ui ui) {
        super(ui.c);
        dp = ui.dp;
        setLayerType(LAYER_TYPE_HARDWARE, null);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        version++;
        float g = 24 * dp;
        int nx = (int) Math.ceil(w / g), ny = (int) Math.ceil(h / g), i = 0;
        dots = new float[nx * ny * 2];
        for (int x = 0; x < nx; x++) for (int y = 0; y < ny; y++) { dots[i++] = (x + .5f) * g; dots[i++] = (y + .5f) * g; }
    }

    private void glow(Canvas c, float x, float y, float r, int color, float a) {
        p.setShader(new RadialGradient(x, y, r, Skin.alpha(color, a), Skin.alpha(color, 0), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, getWidth(), getHeight(), p);
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), big = Math.max(w, h);
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, 0, w * .55f, h, Skin.BG0, Skin.BG1, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        for (int i = 0; i < glowCol.length; i++) glow(c, glowX[i] * w, glowY[i] * h, big * glowR[i], glowCol[i], glowA[i]);
        p.setShader(null);
        p.setColor(0x0DFFFFFF);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(2 * dp);
        c.drawPoints(dots, p);                            // 一次画完，不是一点一个指令
    }
}
