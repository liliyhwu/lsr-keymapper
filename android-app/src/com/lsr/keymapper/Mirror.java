package com.lsr.keymapper;

/**
 * 更新文件从哪里拿：GitHub 直连优先，连不上再走镜像。
 *
 * 镜像只是转发：清单有 ECDSA 签名（{@link Signed}）、安装包有 SHA-256，镜像改不了内容，
 * 最多是取不到。每支手机记住上次成功的那一个，下次先试它——国内就不用每次先等 GitHub 超时。
 * 换托管位置时改 {@link Update#BASE}；某个镜像挂了就改这里的 {@link #PREFIX}，不用动别的代码。
 */
final class Mirror {
    /** 转发前缀，第一个是空字串 = 直连。顺序就是试的顺序（上次成功过的那一个会被排到最前面）。 */
    static final String[] PREFIX = {"", "https://gh-proxy.com/", "https://ghproxy.net/"};

    /** 完整地址：path 是绝对地址（换托管时用）就只有它一个；否则按 last 排序，其余照序在后。 */
    static String[] urls(String base, String path, int last) {
        if (path.startsWith("http://") || path.startsWith("https://")) return new String[]{path};
        int first = last >= 0 && last < PREFIX.length ? last : 0;
        String[] out = new String[PREFIX.length];
        for (int i = 0; i < PREFIX.length; i++) {
            int k = (first + i) % PREFIX.length;
            out[i] = PREFIX[k].isEmpty() ? base + path : PREFIX[k] + base + path;
        }
        return out;
    }

    /** 这个地址是第几个源（{@link #urls} 回传的第几个也通用）；认不出来就当直连。 */
    static int source(String url) {
        for (int i = PREFIX.length - 1; i > 0; i--) if (url.startsWith(PREFIX[i])) return i;
        return 0;
    }

    private Mirror() {}
}
