package com.lsr.keymapper;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/**
 * 崩溃日志落在文件里：一份一份存，最多留最近 10 份，可以从「设定 → 诊断」一次分享出去。
 * 以前只存一行在 SharedPreferences，超过 6000 字被截断，还只能靠手抄或截图。
 */
final class Crash {
    private static final int KEEP = 10, MAX_BYTES = 200 * 1024;

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "crash");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** 写一份日志并按数量裁旧。这里任何异常都吞掉：写日志本身崩了，原始错误就永远看不到了。 */
    static void write(Context c, String text) {
        try {
            File f = new File(dir(c), "crash-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date()) + ".txt");
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(text.getBytes("UTF-8")); }
            File[] all = list(c);
            for (int i = KEEP; i < all.length; i++) all[i].delete();
        } catch (Exception ignored) { }
    }

    /** 新的在前。 */
    static File[] list(Context c) {
        File[] all = dir(c).listFiles((d, n) -> n.endsWith(".txt"));
        if (all == null) return new File[0];
        Arrays.sort(all, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return all;
    }

    static int count(Context c) { return list(c).length; }

    static String read(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(f.length(), MAX_BYTES)];
            int n = 0;
            for (int r; n < b.length && (r = in.read(b, n, b.length - n)) > 0; ) n += r;
            return new String(b, 0, n, "UTF-8");
        } catch (Exception e) { return ""; }
    }

    /** 全部日志接成一段，分享时一份消息就能带完。 */
    static String all(Context c) {
        StringBuilder s = new StringBuilder();
        for (File f : list(c)) s.append("===== ").append(f.getName()).append(" =====\n").append(read(f)).append("\n\n");
        return s.toString();
    }

    static void clear(Context c) {
        for (File f : list(c)) f.delete();
    }
}
