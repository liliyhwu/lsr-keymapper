package com.lsr.keymapper;

/** 給 tests/run.sh 叫：鏡像地址的排序與記憶要對，不然國內每次都要先等 GitHub 逾時。 */
public class MirrorCheck {
    static void eq(Object a, Object b) { if (!a.equals(b)) throw new AssertionError(a + " != " + b); }

    public static void main(String[] x) {
        String base = "https://github.com/u/r/releases/latest/download/", p = "update.signed";
        String[] a = Mirror.urls(base, p, 0);
        eq(a.length, Mirror.PREFIX.length);
        eq(a[0], base + p);                                        // 直連排第一
        for (int i = 1; i < a.length; i++) eq(a[i], Mirror.PREFIX[i] + base + p);

        String[] b = Mirror.urls(base, p, 2);                     // 上次成功的是第三個源
        eq(b[0], Mirror.PREFIX[2] + base + p);
        eq(b[1], base + p);                                       // 其餘照序在後
        eq(Mirror.urls(base, p, -1)[0], base + p);                 // 記錄壞了就當直連
        eq(Mirror.urls(base, p, 99)[0], base + p);
        eq(Mirror.urls(base, "https://other.example/a.apk", 2).length, 1);   // 清單給絕對位址就只試它

        eq(Mirror.source(base + p), 0);
        for (int i = 1; i < Mirror.PREFIX.length; i++) eq(Mirror.source(Mirror.PREFIX[i] + base + p), i);
        System.out.println("鏡像排序 OK");
    }
}
