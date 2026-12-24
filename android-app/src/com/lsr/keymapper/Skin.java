package com.lsr.keymapper;

/**
 * 「电竞风」皮肤：石墨黑底 + 霓虹绿主色（深色画面共用一份令牌）。
 * 悬浮窗、轨迹页、采样页、主画面深色模式都从这里取色；浅色模式还是系统素色，不动。
 *
 * 规则：霓虹绿太亮，上面只能放深色字（{@link #ON_ACCENT}），放白字会看不清；
 * 青（{@link #ACCENT2}）留给转向、次要状态，避免和主色抢。
 */
final class Skin {
    private Skin() {}

    static final int BG0 = 0xFF121316;                    // 背景渐变：石墨（上）
    static final int BG1 = 0xFF050607;                    // 背景渐变：近黑（下）
    static final int CARD = 0xFF14161A;                   // 卡片／分组底
    static final int CELL = 0xFF1C1F24;                   // 二层底（分段轨道、键帽）
    static final int FIELD = 0xFF23272D;                  // 输入框
    static final int TEXT = 0xFFEFF1F3;
    static final int SUB = 0xFF8B9095;
    static final int TER = 0xFF565B60;                    // 三级文字、箭头
    static final int LINE = 0x1FFFFFFF;
    static final int ROW_PRESS = 0xFF2B2F34;
    static final int TRACK = 0x3DFFFFFF;

    static final int ACCENT = 0xFFA3FF12;                 // 主色：霓虹绿
    static final int ACCENT2 = 0xFF00E5FF;                // 辅色：青（转向）
    static final int ON_ACCENT = 0xFF0B0D08;              // 主色底上的字／图示（只能深色）
    static final int OK = 0xFF34D399;                     // 成功：薄荷绿，和主色的黄绿分得开
    static final int WARN = 0xFFFFD400;
    static final int BAD = 0xFFFF4D4D;

    static final int GLASS = 0x000E100A;                  // 卡片清玻璃（几乎全透明，只带一点绿）
    static final int GLASS_TOP = 0x0A101208;              // 最上层玻璃：约 4% 烟熏
    static final int SOLID = 0xFF16181B;                  // 做不出玻璃时的不透明底

    /** 主色带透明度（0–1），做染色的玻璃。 */
    static int tint(float a) { return Math.round(Math.max(0, Math.min(1, a)) * 255) << 24 | ACCENT & 0xFFFFFF; }

    /** 某个颜色带透明度。 */
    static int alpha(int rgb, float a) { return Math.round(Math.max(0, Math.min(1, a)) * 255) << 24 | rgb & 0xFFFFFF; }
}
