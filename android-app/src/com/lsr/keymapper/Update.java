package com.lsr.keymapper;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;

/**
 * APP 更新：从自己的服务器读签过名的清单 update.signed（{@link Signed}，用 tools/app_release.py 发布），比现在新就下载 APK
 * （{@link Fetch}，可以续传），核对大小、SHA-256、套件和签名后交给系统安装。
 *
 *   {"seq": 12, "quark": "https://pan.quark.cn/s/…", "quarkCode": "…",
 *    "android": {"code": 48, "version": "2.9.7", "min": 48, "rollout": 100, "sdk": 26, "path": "android/….apk", "size": …, "sha256": "…", "notes": "…"},
 *    "firmware": {"b": {"build": 2026121508, "sha256": "…", "app": 47}, "p4": {…}}}
 *
 * - 现在的版本比 min 旧 = 一定要更新（MainActivity 用更新页盖住整个 APP）。
 * - rollout：只推给百分之几的手机。每支手机自己抽一个 0..99 的数字记著，不上传；一定要更新的和自己按检查的不受影响。
 * - seq 每次发布加一，比看过的旧就不理，别人不能拿以前的清单来挡更新。
 * - firmware：固件库里最新的板子固件，app = 这份固件至少要哪一版 APP 才认得。
 *
 * 验过的清单原样存起来，每次打开都重新验；之后断网也还记得。从来没读到过清单（一直没有网络）就照常能用。
 * APP 内下载失败时，更新页让人改用夸克网盘。只下载文件，不上传任何数据。
 */
final class Update {
    // LSR 自己的更新通道：GitHub Releases。发布时把 APK 与 update.signed 作为同一个 Release 的附件，
    // latest/download 固定指向最新正式版（不能发草稿/预发布，否则这个地址拿不到）。
    // 发布脚本 tools/lsr_release.py 与 README-LSR.md「应用内更新」有完整步骤。
    static final String GH_REPO = "liliyhwu/lsr-keymapper";   // GitHub「用户名/仓库名」，改这里就换托管位置
    static final String BASE = "https://github.com/" + GH_REPO + "/releases/latest/download/";
    private static final String LIST = "update.signed";
    static final String NOTICE = "本软件为闲鱼（七九之间）独家修改使用，基于 GPL-3.0 原始码。";

    /** 清单的签名公钥：平常用的、备用的。私钥在发布电脑的 .tools/release-key/（tools/update_sign.py）。
     *  2026-12-24 起换成 LSR 自己的密钥：测试38 及以前内置的是原作者公钥，收不到本通道，需手动装一次换钥版。 */
    private static final String[] KEYS = {
        "6cda3536ea9b68c7b3bfad9370b25259f387f533babab52fe023515fec395e42d38f98c56135c25d3c34334ba27d1cc494526f1e484a6d1a5218921dab15704b",
        "65a079efd5bab63d8e01e8f02002f6ff7658b3c225f85874b9d95cee171d2c877c8bf6960dce5a7131c580d6ac2fe35e730db3204a881b872cadaebf7ed402b0"};

    /** 这版 APP 的功能需要的板子固件（touch-side/main/version.h 的 FW_BUILD）。用到新的固件功能时一起改。
     *  P4 是 0：固件库的 P4 还是没有版本号的旧版，先不提示；等 P4 固件更新上线再改。 */
    static final int NEED_B = 2026121402, NEED_P4 = 0;

    static final int IDLE = 0, LOADING = 1, READY = 2, FAILED = 3;
    private static final long AGAIN = 10 * 60_000;          // 打开 APP 时最多每 10 分钟问一次服务器

    private static Update instance;
    private final Context ctx;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    final int mine;
    final String mineName;

    // 都在主执行绪读写
    int state = IDLE;
    float fraction;
    String error;                                            // 下载失败的原因
    boolean checking;
    String checkError;                                       // 最近一次检查没成功的原因，null = 成功或还没检查
    Runnable changed;                                        // 画面开著时由 MainActivity 设定
    private JSONObject all = new JSONObject(), info = new JSONObject();
    private final int bucket;                                // 这支手机抽到的 0..99，见 rollout
    private boolean asked;                                   // 自己按了检查更新：不看 rollout
    private long checkedAt = -AGAIN;

    static synchronized Update get(Context c) {
        if (instance == null) instance = new Update(c.getApplicationContext());
        return instance;
    }

    private Update(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences("update", 0);
        int code = Integer.MAX_VALUE;                        // 读不到自己的版本就当作最新，不要把人锁在外面
        String name = "?";
        try {
            PackageInfo p = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            code = p.versionCode;
            name = p.versionName;
        } catch (Exception e) { /* 用上面的默认值 */ }
        mine = code;
        mineName = name;
        if (!prefs.contains("bucket")) prefs.edit().putInt("bucket", new java.util.Random().nextInt(100)).remove("json").remove("fwB").remove("fwP4").apply();   // 后三个是 2.9.6 以前没有签名的清单
        bucket = prefs.getInt("bucket", 0);
        try {
            use(parse(android.util.Base64.decode(prefs.getString("signed", ""), 0)));
            if (!newer()) clean();
            else recall();
        } catch (IOException | IllegalArgumentException e) { /* 当作没读过 */ }
    }

    private static JSONObject parse(byte[] d) throws IOException {
        try { return new JSONObject(Signed.open(d, KEYS)); }
        catch (JSONException e) { throw new IOException("更新数据的格式不对"); }
    }

    private void use(JSONObject j) {
        all = j;
        JSONObject a = j.optJSONObject("android");
        info = a == null ? new JSONObject() : a;
    }

    /** 有这支手机装得了的新版。系统太旧的不提醒，免得卡在装不了的更新页。 */
    private boolean newer() { return info.optInt("code") > mine && !info.optString("path").isEmpty() && android.os.Build.VERSION.SDK_INT >= info.optInt("sdk"); }
    boolean forced() { return newer() && mine < info.optInt("min"); }
    boolean available() { return newer() && (asked || forced() || bucket < info.optInt("rollout", 100)); }
    /** 这一版还没提醒过：自动打开一次，之后只在「关于」看得到。一定要更新的不看这个。 */
    boolean fresh() { return available() && prefs.getInt("offered", 0) != info.optInt("code"); }
    void offered() { prefs.edit().putInt("offered", info.optInt("code")).apply(); }
    String version() { return info.optString("version"); }
    String notes() { return info.optString("notes"); }
    /** 给浏览器用的地址：上次成功的那一个源优先。 */
    String url() { return Mirror.urls(BASE, info.optString("path"), prefs.getInt("src", 0))[0]; }

    /** 夸克网盘的数据夹（APP 内下载不了时用），没有就是 null。 */
    String quark() { String q = all.optString("quark"); return q.startsWith("https://pan.quark.cn/") ? q : null; }
    String quarkCode() { return all.optString("quarkCode"); }

    private JSONObject board(boolean p4) {
        JSONObject f = all.optJSONObject("firmware"), b = f == null ? null : f.optJSONObject(p4 ? "p4" : "b");
        return b == null ? new JSONObject() : b;
    }
    /**板子应该有的固件版本：这版 APP 需要的、服务器上最新的，取新的那个。 */
    int wantFw(boolean p4) { return Math.max(p4 ? NEED_P4 : NEED_B, board(p4).optInt("build")); }
    /** 这份固件要更新的 APP 才认得：烧了现在这版 APP 就连不上。 */
    boolean tooNew(Firmware f) { JSONObject b = board(false); return f.sha256.equals(b.optString("sha256")) && b.optInt("app") > mine; }
    /** 2026121402 → 「2026-12-14 第 2 版」 */
    static String fwName(int v) {
        return v <= 0 ? "没有版本号的旧版" : String.format("%d-%02d-%02d 第 %d 版", v / 1000000, v / 10000 % 100, v / 100 % 100, v % 100);
    }

    private void post() { if (changed != null) changed.run(); }

    /** now = 使用者自己按的：马上问，而且不看 rollout。 */
    static final boolean SELF_UPDATE = true;   // LSR：启用自己的 GitHub Releases 更新通道（地址与公钥见上）

    void check(boolean now) {
        if (!SELF_UPDATE) return;
        long t = SystemClock.elapsedRealtime();
        asked |= now;
        if (checking || state == LOADING || !now && t - checkedAt < AGAIN) return;
        checking = true;
        checkedAt = t;
        post();
        new Thread(() -> {
            byte[] raw = null;
            JSONObject got = null;
            String err = null;
            int src = -1;
            for (String u : Mirror.urls(BASE, LIST, prefs.getInt("src", 0))) {
                try {                                     // 直连不通就换镜像，清单验签在 parse 里，镜像伪造不了
                    raw = Firmware.get(u, null, 0, 8000, 10000);
                    got = parse(raw);
                    src = Mirror.source(u);
                    break;
                } catch (IOException e) {                  // 换下一个地址；都不行就用上次读到的清单
                    err = offline(e) ? "连不上更新服务器" : raw != null ? e.getMessage() : "服务器上没有更新数据";
                }
            }
            JSONObject j = got;
            byte[] d = raw;
            String why = err;
            int used = src;
            main.post(() -> {
                checking = false;
                boolean old = j != null && j.optInt("seq") < all.optInt("seq");
                checkError = old ? "服务器上的更新数据是旧的" : why;
                if (j == null || old) checkedAt = SystemClock.elapsedRealtime() - AGAIN + 30_000;   // 30 秒后再打开就重试
                else {
                    String was = info.optString("sha256");
                    use(j);
                    if (!info.optString("sha256").equals(was) && state != LOADING) { state = IDLE; recall(); }
                    prefs.edit().putString("signed", android.util.Base64.encodeToString(d, android.util.Base64.NO_WRAP)).putInt("src", used).apply();
                }
                post();
            });
        }, "update-check").start();
    }

    /** 网络问题（不是服务器有回应但内容不对） */
    private static boolean offline(Exception e) {
        return e instanceof java.net.UnknownHostException || e instanceof java.net.SocketException || e instanceof java.net.SocketTimeoutException
                || e instanceof javax.net.ssl.SSLException;
    }

    static File file(Context c) { return new File(c.getCacheDir(), "update.apk"); }
    private static File part(Context c, String sha) { return new File(c.getCacheDir(), "update-" + sha.substring(0, Math.min(16, sha.length())) + ".part"); }

    /** 已经是最新版：留下来的安装档没用了。 */
    private void clean() {
        File[] l = ctx.getCacheDir().listFiles((d, n) -> n.equals("update.apk") || n.startsWith("update-") && n.endsWith(".part"));
        if (l != null) for (File f : l) f.delete();
    }

    /** 上次已经下载好（还没安装就关掉了 APP）：直接可以装。 */
    private void recall() {
        File f = file(ctx);
        String sha = sha();
        int code = info.optInt("code");
        if (!newer() || f.length() != info.optInt("size")) return;
        new Thread(() -> {
            boolean ok;
            try { ok = Fetch.sha(f).equals(sha); if (ok) refuse(f, code); } catch (IOException e) { ok = false; }
            boolean good = ok;
            main.post(() -> { if (good && state == IDLE && sha.equals(sha())) { state = READY; fraction = 1; post(); } });
        }, "update-recall").start();
    }

    private String sha() { return info.optString("sha256").toLowerCase(); }

    /** 下载完成后呼叫 done（主执行绪）。 */
    void download(Runnable done) {
        if (state == LOADING) return;
        state = LOADING;
        fraction = 0;
        error = null;
        post();
        String sha = sha();
        int size = info.optInt("size"), code = info.optInt("code");
        String[] urls = Mirror.urls(BASE, info.optString("path"), prefs.getInt("src", 0));
        if (size <= 0 || sha.isEmpty()) {                   // 清单缺字段就别开始下载，免得下到一半才说不对
            state = FAILED;
            error = "服务器上的更新数据不完整，请稍后再试";
            post();
            return;
        }
        new Thread(() -> {
            String err = null;
            File part = part(ctx, sha), f = file(ctx);
            try {
                long[] last = {0};
                String[] order = urls;
                int used;
                for (int pass = 0; ; pass++) {               // 镜像给的是坏档就换一条线路重来，最多两轮
                    used = Fetch.fileAny(order, part, size, (n, total) -> {
                        long t = SystemClock.uptimeMillis();
                        if (t - last[0] < 50) return;
                        last[0] = t;
                        float x = total > 0 ? n / (float) total : 0;
                        main.post(() -> { if (state == LOADING) { fraction = x; post(); } });
                    });
                    if (Fetch.sha(part).equals(sha)) break;
                    part.delete();
                    if (pass > 0) throw new IOException("下载的文件校验不符，请再试一次");
                    prefs.edit().remove("src").apply();         // 刚才那条线路给的不是这份档，下一轮从直连重新来
                    order = Mirror.urls(BASE, info.optString("path"), 0);
                }
                prefs.edit().putInt("src", Mirror.source(order[used])).apply();   // 记住这次是哪条线路通，下次先试它
                f.delete();
                if (!part.renameTo(f)) throw new IOException("手机存不下更新档，请清出一点空间再试");
                refuse(f, code);
            } catch (IOException e) {
                err = offline(e) ? "连不上更新服务器，请检查网络后再试" : e.getMessage() == null ? "下载失败" : e.getMessage();
            }
            String x = err;
            main.post(() -> {
                boolean changed = !sha.equals(sha());         // 下载途中清单换成更新的版本了
                state = changed ? IDLE : x == null ? READY : FAILED;
                fraction = x == null ? 1 : 0;
                error = x;
                post();
                if (x == null && !changed) done.run();
            });
        }, "update-download").start();
    }

    /** 装不上的文件先讲清楚原因，不要让人看到系统那句「应用程式未安装」。 */
    private void refuse(File f, int code) throws IOException {
        PackageManager pm = ctx.getPackageManager();
        PackageInfo p = pm.getPackageArchiveInfo(f.getPath(), PackageManager.GET_SIGNATURES);
        if (p == null || !ctx.getPackageName().equals(p.packageName) || p.versionCode != code) { f.delete(); throw new IOException("服务器上的安装档不对，请稍后再试"); }
        try {
            Signature[] a = p.signatures, b = pm.getPackageInfo(ctx.getPackageName(), PackageManager.GET_SIGNATURES).signatures;
            if (a != null && a.length > 0 && b != null && b.length > 0 && !a[0].equals(b[0]))   // 文件对得上签过名的清单，所以是现在装著的这个不是官方版
                throw new IOException("这支手机装的不是官方版本，系统不让新版盖过去。请先卸载，再从夸克网盘下载安装");
        } catch (PackageManager.NameNotFoundException e) { /* 读不到就交给系统检查 */ }
    }

    /** 打开系统的安装画面（第一次会先请使用者允许这个 APP 安装软件）。安装档被系统清掉或坏了就重新下载。 */
    void install(android.app.Activity a) {
        boolean ok;
        try { ok = Fetch.sha(file(ctx)).equals(sha()); } catch (IOException e) { ok = false; }
        if (!ok) { state = IDLE; download(() -> install(a)); return; }
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://" + ApkProvider.AUTHORITY + "/update.apk"), ApkProvider.TYPE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (android.content.ActivityNotFoundException e) {
            state = FAILED;
            error = "这台手机打不开安装画面";
            post();
        }
    }
}
