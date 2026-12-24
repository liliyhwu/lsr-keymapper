package com.lsr.keymapper;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * 下载更新档：断了从断掉的地方接著下，自动重试；下到一半关掉 APP，下次也接著下。内容对不对由呼叫的人核对 SHA-256。
 * 不用 Android 的类别，tests/update_test.py 在电脑上测它。
 */
final class Fetch {
    interface Progress { void set(long done, long total); }

    static int pause = 1000;                             // 第一次重试前等多久，之后加倍
    private static final int TRIES = 4;                  // 连续几次一点都没下到就放弃

    private Fetch() {}

    /** 下载到 part，下满 size 才算完成。服务器给的比 size 多就中止，不会一直写。 */
    static void file(String url, File part, long size, Progress p) throws IOException {
        for (int fails = 0; ; ) {
            long had = part.length();
            if (had > size) { part.delete(); had = 0; }
            if (had == size) return;
            IOException why;
            try {
                once(url, part, had, size, p);
                if (part.length() == size) return;
                why = new IOException("下载中断");
            } catch (Refused e) { throw e; }
            catch (IOException e) { why = e; }
            fails = part.length() > had ? 0 : fails + 1;
            if (fails >= TRIES) throw why;
            try { Thread.sleep((long) pause << Math.max(0, fails - 1)); } catch (InterruptedException e) { throw why; }
        }
    }

    /** 再试也没用的错误。perSource = true 表示只是「这个源没有」，换一个地址可能就有（404 之类）。 */
    private static final class Refused extends IOException {
        final boolean perSource;
        Refused(String s, boolean perSource) { super(s); this.perSource = perSource; }
    }

    /** 依序试每一个地址：网络不通、这个源没有（404）就换下一个；安装档本身有问题（大小不对、手机没空间）就不再换。
     *  回传用的是第几个地址（-1 = 都不行）。part 是同一个档，换源时接着上次断掉的地方续传。 */
    static int fileAny(String[] urls, File part, long size, Progress p) throws IOException {
        IOException why = null;
        for (int i = 0; i < urls.length; i++) {
            try { file(urls[i], part, size, p); return i; }
            catch (Refused e) { if (!e.perSource) throw e; why = e; }
            catch (IOException e) { why = e; }
        }
        throw why == null ? new IOException("没有可用的更新地址") : why;
    }

    static HttpURLConnection open(String url, int connectMs, int readMs) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(connectMs);
        h.setReadTimeout(readMs);
        h.setUseCaches(false);
        h.setRequestProperty("User-Agent", "CHY-keymapper");   // 默认会带手机型号
        h.setRequestProperty("Accept-Encoding", "identity");
        return h;
    }

    private static void once(String url, File part, long had, long size, Progress p) throws IOException {
        HttpURLConnection h = open(url, 10000, 15000);
        if (had > 0) h.setRequestProperty("Range", "bytes=" + had + "-");
        try {
            int code = h.getResponseCode();
            String range = h.getHeaderField("Content-Range");
            if (code == 206 && (range == null || !range.startsWith("bytes " + had + "-")) || code == 416) { part.delete(); throw new IOException("下载中断"); }
            if (code >= 400 && code < 500 && code != 408 && code != 429) throw new Refused("服务器上找不到更新档（" + code + "）", true);
            if (code != 200 && code != 206) throw new IOException("服务器回应 " + code);
            long n = code == 206 ? had : 0;                // 不支持续传的服务器会从头给
            try (InputStream in = h.getInputStream(); FileOutputStream o = new FileOutputStream(part, code == 206)) {
                byte[] buf = new byte[16384];
                for (int k; (k = in.read(buf)) > 0; ) {
                    if ((n += k) > size) { o.close(); part.delete(); throw new Refused("更新档的大小不对，请稍后再试", true); }
                    o.write(buf, 0, k);
                    if (p != null) p.set(n, size);
                }
            }
        } catch (FileNotFoundException e) {              // 开不了文件（空间不足、数据夹被清掉）
            throw new Refused("手机存不下更新档，请清出一点空间再试", false);
        } finally {
            h.disconnect();
        }
    }

    static String sha(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            MessageDigest m = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16384];
            for (int k; (k = in.read(buf)) > 0; ) m.update(buf, 0, k);
            StringBuilder s = new StringBuilder();
            for (byte b : m.digest()) s.append(String.format("%02x", b & 0xFF));
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
