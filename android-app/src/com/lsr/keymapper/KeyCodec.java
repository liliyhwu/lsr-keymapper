package com.lsr.keymapper;

import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * 分享码：JSON → Deflate 压缩 → URL 安全 Base64（无填充），前面加 LSR1. 标记。
 * 纯 Java（java.util.Base64 从 API 26 开始有，minSdk 也是 26），电脑上可以直接测，见 tests/java 的 CodecCheck。
 */
final class KeyCodec {
    static final String PREFIX = "LSR1.";
    /** 解出来的 JSON 最多这么大：正常存档十几 KB，1 兆够用了，再大当恶意码处理。 */
    private static final int MAX_OUT = 1 << 20;
    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

    private KeyCodec() {}

    static String encode(String json) throws Exception {
        byte[] raw = json.getBytes("UTF-8");
        Deflater d = new Deflater(9);
        d.setInput(raw);
        d.finish();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        try {
            while (!d.finished()) b.write(buf, 0, d.deflate(buf));
        } finally {
            d.end();
        }
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(b.toByteArray());
    }

    /** 允许前后夹着说明文字和换行：去掉空白后从 LSR1. 开始取合法的码字符。 */
    static String decode(String text) throws Exception {
        if (text == null) throw new IllegalArgumentException("分享码是空的");
        String s = text.replaceAll("\\s+", "");
        int i = s.indexOf(PREFIX);
        if (i < 0) throw new IllegalArgumentException("找不到 LSR1. 开头的分享码");
        s = s.substring(i + PREFIX.length());
        int end = 0;
        while (end < s.length() && ALPHABET.indexOf(s.charAt(end)) >= 0) end++;
        if (end == 0) throw new IllegalArgumentException("分享码内容不完整");
        byte[] enc = Base64.getUrlDecoder().decode(s.substring(0, end));
        Inflater f = new Inflater();
        f.setInput(enc);
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        try {
            while (!f.finished()) {
                int n = f.inflate(buf);
                if (n == 0) break;                       // 输入用完了还没结束 = 码被截断
                if (b.size() + n > MAX_OUT) throw new IllegalArgumentException("分享码解出来的内容太大，不是键位存档");
                b.write(buf, 0, n);
            }
            if (!f.finished()) throw new IllegalArgumentException("分享码不完整，可能少复制了一段");
        } finally {
            f.end();
        }
        return new String(b.toByteArray(), "UTF-8");
    }
}
