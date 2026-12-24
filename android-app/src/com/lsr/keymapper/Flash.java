package com.lsr.keymapper;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * APP 烧录：从服务器拿固件，经 USB 写进板子。整个 APP 只有一份（转屏幕、重建页面时工作照跑）。
 *
 *  板子：手机平常就接著板子的 USB 口 → 送厂商请求让它重开进 ROM 下载模式（USB-Serial-JTAG，303A:1001）→ 同一条线烧
 *  电脑：手机接电脑的 COM 口（CH343，CDC 串口）→ DTR／RTS 自动进下载模式 → 115200 烧（电脑的 USB 口会对外输出 5V，不能接手机）
 *   已经在下载模式的板子（按住 BOOT 开机）也直接烧
 */
final class Flash {
    static final int IDLE = 0, RUNNING = 1, DONE = 2, FAILED = 3;
    static final String[] STEPS = {"下载", "连接", "擦除", "写入", "校验", "重开"};
    static final int S_DOWNLOAD = 0, S_CONNECT = 1, S_ERASE = 2, S_WRITE = 3, S_VERIFY = 4, S_RESET = 5;
    private static final float[] WEIGHT = {.10f, .05f, .12f, .63f, .08f, .02f};
    private static final String PERMISSION = "com.lsr.keymapper.FLASH_PERMISSION";
    private static final String PREFS = "flash";

    interface Listener { void changed(); }

    private static Flash instance;
    private final Context ctx;
    private final UsbManager usb;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.CopyOnWriteArrayList<Listener> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    // 给画面读（主执行绪）
    volatile int state = IDLE, step;
    volatile float fraction;                            // 目前这一步完成多少（0..1）
    volatile boolean indeterminate;                     // 不知道进度（ROM 擦除时）
    volatile String title = "", detail = "";
    volatile boolean targetB = true;
    volatile int mode = EspRom.AUTO;                    // 自动／更新／全量
    List<Firmware> firmwares;
    String listError;
    private boolean loading;
    private long lastPost;

    static synchronized Flash get(Context c) {
        if (instance == null) instance = new Flash(c.getApplicationContext());
        return instance;
    }

    private Flash(Context c) {
        ctx = c;
        usb = (UsbManager) c.getSystemService(Context.USB_SERVICE);
    }

    void add(Listener l) { listeners.add(l); }
    void remove(Listener l) { listeners.remove(l); }

    private void post(boolean force) {
        long now = SystemClock.uptimeMillis();
        if (!force && now - lastPost < 33) return;      // 进度最多每秒 30 次
        lastPost = now;
        main.post(() -> { for (Listener l : listeners) l.changed(); });
    }

    /** 整体进度 0..1（各步骤按预估时间加权）。 */
    float overall() {
        if (state == DONE) return 1;
        float t = 0;
        for (int i = 0; i < step && i < WEIGHT.length; i++) t += WEIGHT[i];
        return t + WEIGHT[Math.min(step, WEIGHT.length - 1)] * Math.max(0, Math.min(1, fraction));
    }

    private Firmware test;                               // 内建的 LSR 固件（正式版L）
    private boolean testRead;
    volatile int source = 0;                             // 烧哪一份：0 = 正式版L（内建），1 = 正式版C（服务器源头）

    /** 这版 APK 里有没有内建 LSR 固件；没有就只在正式版C 和「读不到」之间切换。 */
    boolean hasTest() { if (!testRead) { testRead = true; test = Firmware.bundled(ctx); } return test != null; }

    Firmware firmware(boolean b) {
        if (!testRead) { testRead = true; test = Firmware.bundled(ctx); }
        if (b && test != null && source == 0) return test;
        if (firmwares != null) for (Firmware f : firmwares) if (f.forBoard(b)) return f;
        return b && test != null ? test : null;          // 正式版C 还没读到时，先给出正式版L，别让滑条卡住
    }

    /** 读服务器的固件清单（已经有就不再读，除非 force）。 */
    void loadList(boolean force) {
        if (loading || (firmwares != null && !force)) return;
        loading = true;
        listError = null;
        new Thread(() -> {
            try { List<Firmware> l = Firmware.list(); main.post(() -> { firmwares = l; loading = false; post(true); }); }
            catch (IOException e) { String m = e.getMessage(); main.post(() -> { listError = m; loading = false; post(true); }); }
        }, "fw-list").start();
    }

    boolean loading() { return loading; }

    // ------------------------------------------------------------ 手机上接著什么

    static final int NONE = 0, BOARD_B = 1, BOARD_B_IOS = 2, ROM = 3, SERIAL = 4;

    /** 目前接著的装置（烧录页的状态卡片用）。 */
    int attached() {
        int best = NONE;
        for (UsbDevice d : usb.getDeviceList().values()) {
            if (UsbSerial.isEspRom(d)) return ROM;
            if (UsbLink.candidate(d) == 0) best = BOARD_B;
            else if (UsbLink.candidate(d) == 1 && best != BOARD_B) best = BOARD_B_IOS;
            else if (best == NONE && UsbSerial.isSerial(d)) best = SERIAL;
        }
        return best;
    }

    private UsbDevice find(int kind) {
        for (UsbDevice d : usb.getDeviceList().values()) {
            boolean rom = UsbSerial.isEspRom(d);
            if (kind == ROM && rom) return d;
            if (kind == SERIAL && !rom && UsbLink.candidate(d) < 0 && d.getVendorId() != UsbLink.VID && UsbSerial.isSerial(d)) return d;
            if (kind == BOARD_B && UsbLink.candidate(d) >= 0) return d;
        }
        return null;
    }

    /** 记住的板子（APP 连过的板子的 MAC），用来认出接在 COM 口上的是哪块板。 */
    static void rememberB(Context c, String mac) {
        if (BoardId.of(mac) == null) return;               // 不是 MAC：序号设成每次更换的板子，见 rememberId
        android.content.SharedPreferences p = c.getSharedPreferences(PREFS, 0);
        java.util.Set<String> s = new java.util.HashSet<>(p.getStringSet("b", java.util.Collections.emptySet()));
        if (s.add(mac.toUpperCase())) p.edit().putStringSet("b", s).apply();
    }

    /** 序号每次插电都换的板子：记板号（{@link BoardId}）。同一块只有一笔，不会越积越多。 */
    static void rememberId(Context c, String id) {
        if (id == null) return;
        android.content.SharedPreferences p = c.getSharedPreferences(PREFS, 0);
        java.util.Set<String> s = new java.util.HashSet<>(p.getStringSet("bid", java.util.Collections.emptySet()));
        if (s.add(id)) p.edit().putStringSet("bid", s).apply();
    }

    private boolean knownB(String mac) {
        android.content.SharedPreferences p = ctx.getSharedPreferences(PREFS, 0);
        return p.getStringSet("b", java.util.Collections.emptySet()).contains(mac) || p.getStringSet("bid", java.util.Collections.emptySet()).contains(String.valueOf(BoardId.of(mac)));
    }

    // ------------------------------------------------------------ 烧录

    void reset() {
        if (state == RUNNING) return;
        state = IDLE;
        post(true);
    }

    void start(Firmware fw, boolean b, int how) {
        if (state == RUNNING) return;
        targetB = b;
        mode = how;
        state = RUNNING;
        set(S_DOWNLOAD, 0, "正在下载固件", fw.name + " · " + fw.version);
        new Thread(() -> run(fw), "flash").start();
    }

    private void set(int s, float f, String t, String d) {
        step = s;
        fraction = f;
        indeterminate = false;
        if (t != null) title = t;
        if (d != null) detail = d;
        post(true);
    }

    private void progress(float f, String d) {
        fraction = f;
        if (d != null) detail = d;
        post(false);
    }

    private static String kb(long n) { return n >= 1 << 20 ? String.format("%.1f MB", n / 1048576f) : (n / 1024) + " KB"; }

    private void run(Firmware fw) {
        UsbSerial port = null;
        boolean native_ = false;
        try {
            byte[] img = fw.fetch(ctx, (d, t) -> progress(t > 0 ? (float) d / t : 0, kb(d) + (t > 0 ? " / " + kb(t) : "")));
            if (fw.offset == 0 && (img.length < 16 || (img[0] & 0xFF) != 0xE9 || img[12] != EspRom.CHIP_S3))
                throw new IOException("这个固件不是给 ESP32-S3 的");

            set(S_CONNECT, 0, "正在连接板子", "");
            int targets = 0;
            for (UsbDevice d : usb.getDeviceList().values())
                if (UsbSerial.isEspRom(d) || UsbLink.candidate(d) >= 0) targets++;
            if (targets > 1) throw new IOException("同时接了多个目标，只留要烧的那块板子再试一次");
            UsbDevice dev = find(ROM);
            boolean viaRequest = false;
            String want = null;                              // 送进下载模式的那块板的板号，等下核对连到的是不是它
            if (dev == null && find(BOARD_B) != null) {
                UsbDevice b = find(BOARD_B);
                progress(.2f, "让板子重新开机进入下载模式");
                if (!permit(b)) throw new IOException("没有得到 USB 权限");
                want = UsbLink.get(ctx).boardId(b);
                if (want == null) throw new IOException("无法核对 B 板，请检查连接或使用 COM 口");
                int r = UsbLink.get(ctx).requestDownload(b, want);
                if (r == 0) throw new IOException("未能确认原来的 B 板，已停止更新");
                if (r < 0) throw new IOException("这块板子的固件太旧，还不能从 APP 进入烧录。这次请改用 COM 口：手机接板子的 COM 口再烧一次，之后就能直接用 USB 口烧。");
                dev = waitFor(ROM, 8000);
                if (dev == null) throw new IOException("板子没有进入下载模式。拔掉重插后再试一次");
                viaRequest = true;
            }
            if (dev == null) dev = find(SERIAL);
            if (dev == null) throw new IOException("没有找到板子。手机接板子平常接手机的 USB 口，或接板子的 COM 口");
            native_ = UsbSerial.isEspRom(dev);
            progress(.4f, native_ ? "USB 下载模式" : "COM 口，正在进入下载模式");
            if (!permit(dev)) throw new IOException("没有得到 USB 权限");
            UsbLink.get(ctx).releaseForFlash();       // 先关掉板上模式的旧会话，释放它占用的 USB 界面
            EspRom rom = null;
            boolean synced = false;
            IOException lastErr = null;
            for (int attempt = 1; attempt <= 3 && !synced; attempt++) {
                UsbDevice fresh = find(native_ ? ROM : SERIAL);   // 重新取一次：waitFor 拿到的可能是过期物件
                if (fresh != null) dev = fresh;
                try {
                    port = UsbSerial.open(usb, dev);
                    rom = new EspRom(port);
                    if (native_) {
                        synced = rom.sync(20);
                    } else {
                        port.baud(115200);
                        for (int i = 0; i < 4 && !synced; i++) {
                            rom.resetIntoBootloader();
                            EspRom.sleep(150);
                            synced = rom.sync(6);
                        }
                    }
                } catch (IOException e) {
                    lastErr = e;
                }
                if (!synced) {
                    // 这一轮没握上手：先把这一轮的界面释放掉，下一轮才能重新 claim
                    if (port != null) try { port.close(); } catch (RuntimeException ignored) { }
                    port = null;
                    rom = null;
                    if (attempt < 3) {
                        EspRom.sleep(400);
                        progress(.4f, "连接不稳，正在重试 " + attempt + "/3");
                    }
                }
            }
            if (!synced) {
                String devInfo = String.format("（USB %04X:%04X，%d 个界面）", dev.getVendorId(), dev.getProductId(), dev.getInterfaceCount());
                String base = native_ ? "板子没有回应" : "板子没有进入下载模式";
                if (lastErr != null) base += "：" + lastErr.getMessage();
                throw new IOException(base + devInfo + "。拔掉重插，或按住 BOOT 再按一下 RST（或 EN）后再试一次");
            }
            progress(.7f, "已连上");
            int chip = rom.chipId();
            if (chip >= 0 && chip != EspRom.CHIP_S3) throw new IOException("这块板子不是 ESP32-S3");
            String mac = rom.mac();
            if (want != null && !want.equals(BoardId.of(mac))) {
                reboot(rom, native_);
                throw new IOException("连到的不是刚才那块板子，板子没有被改动。只接一块板子再试一次");
            }
            boolean isB = viaRequest || knownB(mac);
            if (viaRequest) rememberB(ctx, mac);
            if (native_) rom.disableWatchdogs();
            rom.attachFlash(16 << 20);
            progress(1, (isB ? "板子· " : "") + pretty(mac));

            progress(.85f, "检查板上的固件");
            int app = EspRom.appOffset(img);
            if (mode != EspRom.FULL && app > 0 && fw.offset == 0 && rom.boardIs(app, "input_side")) {   // 板上还是旧的键鼠板固件
                reboot(rom, native_);
                throw new IOException("这块板上烧的是旧的键鼠板固件，和触控板不一样。把「方式」选成「全量」再烧一次就会换成触控板。");
            }
            EspRom.Plan plan = rom.plan(img, fw.offset, mode, fw.test);
            if (plan.same) {
                set(S_RESET, 0, "正在重新开机", plan.why);
                reboot(rom, native_);
                finish(DONE, "已经是最新版本", "板上已经是 " + fw.version + "，没有改动");
                return;
            }
            String how = plan.full ? "（全量）" : "（更新）";
            progress(1, plan.why);
            List<EspRom.Region> regions = plan.regions;
            long total = 0, done = 0;
            for (EspRom.Region r : regions) total += r.data.length;
            final long all = total;
            for (EspRom.Region r : regions) {
                long before = done;
                rom.write(r, before, all, (stage, d, t) -> {
                    if (stage == EspRom.STAGE_ERASE) {
                        if (step != S_ERASE) set(S_ERASE, 0, "正在擦除" + how, plan.why);
                        indeterminate = true;
                        post(true);
                    } else {
                        if (step != S_WRITE) set(S_WRITE, 0, "正在写入" + how, null);
                        progress((float) d / t, kb(d) + " / " + kb(t));
                    }
                });
                done += r.data.length;
            }
            set(S_VERIFY, 0, "正在校验", "核对板上内容和固件一致");
            for (int i = 0; i < regions.size(); i++) {
                rom.verify(regions.get(i));
                progress((i + 1f) / regions.size(), null);
            }
            set(S_RESET, 0, "正在重新开机", "");
            reboot(rom, native_);
            String note = plan.full ? (plan.fresh && mode != EspRom.FULL ? "第一次烧录，全量写入" : "全量写入，键位和设定已清空")
                    : "只更新了程式（" + kb(total) + "），键位和设定保留";
            if (rom.note != null && !rom.note.isEmpty()) note += " · " + rom.note;
            finish(DONE, "烧录完成", fw.version + " · " + note);
        } catch (IOException | RuntimeException e) {
            String m = e.getMessage();
            finish(FAILED, "烧录没有完成", m == null ? e.toString() : m);
        } finally {
            if (port != null) port.close();
        }
    }

    private void reboot(EspRom rom, boolean native_) {
        if (native_) rom.watchdogReset();
        else try { rom.rtsReset(); } catch (IOException ignored) { }
    }

    private void finish(int s, String t, String d) {
        main.post(() -> {
            state = s;
            if (s == DONE) { step = S_RESET; fraction = 1; }
            indeterminate = false;
            title = t;
            detail = d;
            post(true);
        });
    }

    private static String pretty(String mac) { return mac.replaceAll("(..)(?!$)", "$1:").toLowerCase(); }

    private UsbDevice waitFor(int kind, long ms) {
        long end = SystemClock.uptimeMillis() + ms;
        while (SystemClock.uptimeMillis() < end) {
            UsbDevice d = find(kind);
            if (d != null) return d;
            EspRom.sleep(150);
        }
        return null;
    }

    /** 要 USB 权限并等使用者回应（最多一分钟）。 */
    private boolean permit(UsbDevice d) {
        if (usb.hasPermission(d)) return true;
        String old = detail;
        progress(fraction, "请在弹出的视窗按「允许」");
        CountDownLatch done = new CountDownLatch(1);
        boolean[] ok = {false};
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                ok[0] = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                done.countDown();
            }
        };
        ctx.registerReceiver(r, new IntentFilter(PERMISSION));
        try {
            int fl = android.os.Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            usb.requestPermission(d, PendingIntent.getBroadcast(ctx, 1, new Intent(PERMISSION).setPackage(ctx.getPackageName()), fl));
            done.await(60, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        } finally {
            ctx.unregisterReceiver(r);
        }
        progress(fraction, old);
        return ok[0] || usb.hasPermission(d);
    }
}
