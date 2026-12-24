package com.lsr.keymapper;

/** 分享码编解码的单元测试：直接在电脑上跑，不需要 Android。 */
public class CodecCheck {
    private static int pass, fail;

    private static void check(String name, boolean ok, String detail) {
        if (ok) { pass++; System.out.println("PASS  " + name + (detail.isEmpty() ? "" : "  " + detail)); }
        else { fail++; System.out.println("FAIL  " + name + "  " + detail); }
    }

    private static String expectFail(String text) {
        try {
            KeyCodec.decode(text);
            return null;
        } catch (Exception e) {
            return e.getMessage();
        }
    }

    public static void main(String[] args) throws Exception {
        // 1. 基本往返：中文、换行、引号
        String json = "{\"app\":\"LSR\",\"games\":[{\"name\":\"我的游戏·和平精英\",\"nodes\":[{\"x\":0.123456,\"y\":0.987654}]}]}";
        String code = KeyCodec.encode(json);
        check("往返一致", json.equals(KeyCodec.decode(code)), "码长 " + code.length());

        // 2. 前缀与字符集
        boolean prefix = code.startsWith("LSR1.");
        boolean charset = code.substring(5).matches("[A-Za-z0-9_-]+");
        check("前缀 LSR1.", prefix, "");
        check("URL 安全字符集、无填充", charset && !code.endsWith("="), "");

        // 3. 用户把码夹在聊天文字里、被换行截断
        String wrapped = "给你这个键位~\n" + code.substring(0, 20) + "\n" + code.substring(20) + "\n—— 李楚勇";
        check("夹带文字和换行仍能解出", json.equals(KeyCodec.decode(wrapped)), "");

        // 4. 异常输入不能崩，要给出说明
        String e1 = expectFail(null);
        String e2 = expectFail("随便一段没有前缀的话");
        String e3 = expectFail("LSR1.");
        String e4 = expectFail("LSR1.!!!!");
        check("空输入报错", e1 != null, String.valueOf(e1));
        check("无前缀报错", e2 != null, String.valueOf(e2));
        check("只有前缀报错", e3 != null, String.valueOf(e3));
        check("非法字符报错", e4 != null, String.valueOf(e4));

        // 5. 截断的码（复制少了一半）也要报错而不是给出半份数据
        String cut = code.substring(0, Math.max(6, code.length() / 2));
        String e5 = expectFail(cut);
        check("半截码报错", e5 != null, String.valueOf(e5));

        // 6. 大负载：60 套键位（接近上限）往返与体积
        StringBuilder big = new StringBuilder("{\"app\":\"LSR\",\"games\":[");
        for (int g = 0; g < 60; g++) {
            if (g > 0) big.append(',');
            big.append("{\"name\":\"游戏").append(g).append("\",\"nodes\":[");
            for (int i = 0; i < 40; i++) {
                if (i > 0) big.append(',');
                big.append("{\"type\":1,\"code\":").append(65 + i % 26).append(",\"x\":0.")
                        .append(100000 + i).append(",\"y\":0.").append(200000 + i).append(",\"radius\":5}");
            }
            big.append("]}");
        }
        big.append("]}");
        long t0 = System.nanoTime();
        String bigCode = KeyCodec.encode(big.toString());
        long enc = System.nanoTime() - t0;
        t0 = System.nanoTime();
        boolean same = big.toString().equals(KeyCodec.decode(bigCode));
        long dec = System.nanoTime() - t0;
        check("60 套 × 40 键往返一致", same, "原 " + big.length() + " 字节 → 码 " + bigCode.length() + " 字符");
        check("压缩比合理（< 35%）", bigCode.length() < big.length() * 0.35, (100.0 * bigCode.length() / big.length()) + "%");
        check("编解码速度（主线程可用）", enc + dec < 200_000_000L, "编码 " + (enc / 1000000) + " ms，解码 " + (dec / 1000000) + " ms");

                // 7. 解压炸弹：几百字节的码能膨胀成几十兆，不能把 APP 内存撑爆
        StringBuilder bomb = new StringBuilder(8 << 20);
        for (int i = 0; i < (8 << 20); i++) bomb.append(' ');
        String bombCode = KeyCodec.encode(bomb.toString());
        String eBomb = expectFail(bombCode);
        check("解压炸弹被拦住", eBomb != null, "码长 " + bombCode.length() + "，报错：" + eBomb);

System.out.println("\n通过 " + pass + " 项，失败 " + fail + " 项");
        if (fail > 0) throw new AssertionError("有 " + fail + " 项没过");
    }
}
