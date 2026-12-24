package com.lsr.keymapper;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.Inflater;

/**
 * EspRom.write 的主机端测试：用一个假 ROM（走同一套 SLIP 协议、同样的错误码）验证
 *  1. 正常压缩写入 + MD5 核对；
 *  2. 某个块「其实写进去了、却回报 0x05（invalid message）」后，重试同一块会一直 0x05，
 *     这时整段重新擦除再写能恢复；
 *  3. 压缩通道被板子整段拒收时，自动退回明文写入（FLASH_BEGIN／FLASH_DATA）；
 *  4. 写完 MD5 不对时会重烧。
 */
public final class EspRomCheck {
    static final int SYNC = 0x08, FLASH_BEGIN = 0x02, FLASH_DATA = 0x03, DEFL_BEGIN = 0x10, DEFL_DATA = 0x11, MD5CMD = 0x13;

    /** 假的 ESP32-S3 ROM：解析 SLIP 命令、模拟擦除/压缩写入/明文写入/MD5，并可以按需注入故障。 */
    static final class FakeRom implements EspRom.Port {
        final byte[] flash = new byte[0x200000];
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final ByteArrayOutputStream frame = new ByteArrayOutputStream();
        private boolean in, esc;

        int deflBegins, plainBegins, deflData, plainData;
        boolean rejectDefl;                 // 所有 DEFL_DATA 都回报 0x05
        int faultSeq = -1;                  // 对这个 seq 的 DEFL_DATA：数据照收，但回报 0x05
        boolean faultArmed;
        int badMd5;                         // 接下来几次 MD5 回报错误的值

        private int deflOff, deflBlocks, deflSeq, deflBlockSize, deflErase;
        private ByteArrayOutputStream comp;
        private int plainOff, plainSeq, plainBlocks;

        FakeRom() { Arrays.fill(flash, (byte) 0xFF); }

        @Override public void write(byte[] b) {
            for (byte x : b) {
                int v = x & 0xFF;
                if (v == 0xC0) {
                    if (frame.size() > 0) { handle(frame.toByteArray()); frame.reset(); }
                    in = true; esc = false;
                } else if (in) {
                    if (esc) { frame.write(v == 0xDC ? 0xC0 : v == 0xDD ? 0xDB : v); esc = false; }
                    else if (v == 0xDB) esc = true;
                    else frame.write(v);
                }
            }
        }

        @Override public int read(byte[] b, int timeoutMs) {
            byte[] all = out.toByteArray();
            int n = Math.min(b.length, all.length);
            System.arraycopy(all, 0, b, 0, n);
            out.reset();
            out.write(all, n, all.length - n);
            return n;
        }

        @Override public void lines(boolean dtr, boolean rts) { }

        private void put(int v) { out.write(v & 0xFF); }
        private void slipPut(int v) {
            if ((v & 0xFF) == 0xC0) { put(0xDB); put(0xDC); }
            else if ((v & 0xFF) == 0xDB) { put(0xDB); put(0xDD); }
            else put(v);
        }

        /** 回一个 S3 ROM 格式的响应：dir=1、op、len、val=0、data、status[4]。 */
        private void reply(int op, int status, int err, byte[] data) {
            put(0xC0);
            int len = 4 + data.length + 4;
            slipPut(1); slipPut(op); slipPut(len); slipPut(len >> 8);
            slipPut(0); slipPut(0); slipPut(0); slipPut(0);
            for (byte d : data) slipPut(d);
            slipPut(status); slipPut(err); slipPut(0); slipPut(0);
            put(0xC0);
        }
        private void ok(int op) { reply(op, 0, 0, new byte[0]); }
        private void err(int op, int code) { reply(op, 1, code, new byte[0]); }

        private static int u32(byte[] b, int at) { return (b[at] & 0xFF) | (b[at + 1] & 0xFF) << 8 | (b[at + 2] & 0xFF) << 16 | (b[at + 3] & 0xFF) << 24; }

        private void handle(byte[] f) {
            if (f.length < 8) return;
            int op = f[1] & 0xFF, len = (f[2] & 0xFF) | (f[3] & 0xFF) << 8;
            int chk = u32(f, 4);
            byte[] data = Arrays.copyOfRange(f, 8, 8 + len);
            switch (op) {
                case DEFL_BEGIN: {
                    if (data.length < 16) { err(op, 0x05); return; }
                    int erase = u32(data, 0), blocks = u32(data, 4), bs = u32(data, 8), off = u32(data, 12);
                    deflBegins++;
                    Arrays.fill(flash, off, off + erase, (byte) 0xFF);
                    deflOff = off; deflBlocks = blocks; deflBlockSize = bs; deflErase = erase; deflSeq = 0; comp = new ByteArrayOutputStream();
                    ok(op);
                    return;
                }
                case DEFL_DATA: {
                    deflData++;
                    int n = u32(data, 0), seq = u32(data, 4);
                    int c = 0xEF; for (int k = 16; k < data.length; k++) c ^= data[k] & 0xFF;
                    if (rejectDefl || data.length - 16 != n || n > deflBlockSize || seq != deflSeq || c != chk) { err(op, 0x05); return; }
                    comp.write(data, 16, n);
                    deflSeq++;
                    if (deflSeq == deflBlocks) {
                        byte[] z = comp.toByteArray(), plain = new byte[deflErase];
                        Inflater inf = new Inflater(); inf.setInput(z);
                        try { int got = inf.inflate(plain); System.arraycopy(plain, 0, flash, deflOff, got); }
                        catch (Exception e) { throw new RuntimeException(e); }
                        inf.end();
                    }
                    boolean fault = faultArmed && seq == faultSeq;
                    if (fault) faultArmed = false;
                    if (fault) err(op, 0x05); else ok(op);
                    return;
                }
                case FLASH_BEGIN: {
                    if (data.length < 16) { err(op, 0x05); return; }
                    int erase = u32(data, 0), blocks = u32(data, 4), off = u32(data, 12);
                    plainBegins++;
                    Arrays.fill(flash, off, off + erase, (byte) 0xFF);
                    plainOff = off; plainBlocks = blocks; plainSeq = 0;
                    ok(op);
                    return;
                }
                case FLASH_DATA: {
                    plainData++;
                    int n = u32(data, 0), seq = u32(data, 4);
                    int c = 0xEF; for (int k = 16; k < data.length; k++) c ^= data[k] & 0xFF;
                    if (data.length - 16 != n || seq != plainSeq || c != chk) { err(op, 0x05); return; }
                    System.arraycopy(data, 16, flash, plainOff + seq * n, n);
                    plainSeq++;
                    ok(op);
                    return;
                }
                case MD5CMD: {
                    int off = u32(data, 0), size = u32(data, 4);
                    String s = EspRom.md5(flash, off, size);
                    if (badMd5 > 0) { badMd5--; s = (s.charAt(0) == '0' ? '1' : '0') + s.substring(1); }
                    reply(op, 0, 0, s.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                    return;
                }
                default:
                    err(op, 0x05);
            }
        }
    }

    static byte[] sample(int len, long seed) {
        Random r = new Random(seed);
        byte[] d = new byte[len];
        for (int i = 0; i < len; i++) d[i] = (byte) r.nextInt(256);            // 大部分随机（不好压）
        int a = len / 3, b = Math.min(len, a + Math.min(14000, len / 3));
        for (int i = a; i < b; i++) d[i] = i >= b - 5000 ? 0 : (byte) (i % 8 * 3 + 1);   // 中段重复表 + 全 0：膨胀比大的压缩块
        return d;
    }

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError("失败：" + what); }

    static void normal() throws Exception {
        FakeRom rom = new FakeRom();
        byte[] d = sample(40000, 1);
        EspRom r = new EspRom(rom);
        r.write(new EspRom.Region(0x10000, d), 0, d.length, (st, dn, tt) -> { });
        check(Arrays.equals(Arrays.copyOfRange(rom.flash, 0x10000, 0x10000 + d.length), d), "正常压缩写入内容");
        check(rom.deflBegins == 1 && rom.plainBegins == 0, "正常路径应只走一次压缩写入");
        check(r.note.isEmpty(), "正常路径不应有恢复说明");
        System.out.println("  normal ok（" + rom.deflBlocks + " 块压缩数据）");
    }

    static void faultThenRewrite() throws Exception {
        FakeRom rom = new FakeRom();
        byte[] d = sample(40000, 2);
        // 先算出压缩后第 12 块会落在哪个 seq，然后让板子对这块「收了但回报 0x05」
        byte[] z = EspRom.deflate(d);
        int blocks = (z.length + EspRom.BLOCK - 1) / EspRom.BLOCK;
        check(blocks > 15, "样本压缩块数应 > 15");
        rom.faultSeq = 11; rom.faultArmed = true;
        EspRom r = new EspRom(rom);
        r.write(new EspRom.Region(0x10000, d), 0, d.length, (st, dn, tt) -> { });
        check(Arrays.equals(Arrays.copyOfRange(rom.flash, 0x10000, 0x10000 + d.length), d), "故障后重写内容");
        check(rom.deflBegins == 2 && rom.plainBegins == 0, "应整段重擦重写一次，不该退到明文（begins=" + rom.deflBegins + "）");
        check(!r.note.isEmpty(), "应有恢复说明");
        System.out.println("  fault → 整段重写 ok（" + r.note + "）");
    }

    static void deflRejectedFallbackPlain() throws Exception {
        FakeRom rom = new FakeRom();
        rom.rejectDefl = true;
        byte[] d = sample(21000, 3);                       // 不是 1024 的整数倍：最后一块要填 0xFF
        EspRom r = new EspRom(rom);
        r.write(new EspRom.Region(0x10000, d), 0, d.length, (st, dn, tt) -> { });
        check(Arrays.equals(Arrays.copyOfRange(rom.flash, 0x10000, 0x10000 + d.length), d), "明文写入内容");
        check(rom.deflBegins == 3, "压缩应重试 3 轮（实际 " + rom.deflBegins + "）");
        check(rom.plainBegins == 1, "应退回一次明文写入");
        int blocks = (d.length + 1023) / 1024;
        check(Arrays.equals(Arrays.copyOfRange(rom.flash, 0x10000 + d.length, 0x10000 + blocks * 1024), allFF(d.length)), "最后一块 0xFF 填充");
        check(!r.note.isEmpty(), "应有回退说明");
        System.out.println("  deflate 被拒 → 明文写入 ok（" + r.note + "）");
    }

    static byte[] allFF(int len) {
        // 0x10000 + 向上取整后的结尾处，明文写入把最后一块补齐到 1024
        int pad = (1024 - len % 1024) % 1024;
        byte[] b = new byte[pad]; Arrays.fill(b, (byte) 0xFF); return b;
    }

    static void md5MismatchRepeats() throws Exception {
        FakeRom rom = new FakeRom();
        byte[] d = sample(18000, 4);
        rom.badMd5 = 1;
        EspRom r = new EspRom(rom);
        r.write(new EspRom.Region(0x10000, d), 0, d.length, (st, dn, tt) -> { });
        check(Arrays.equals(Arrays.copyOfRange(rom.flash, 0x10000, 0x10000 + d.length), d), "重烧后内容");
        check(rom.deflBegins == 2 && rom.plainBegins == 0, "MD5 不符应重烧一次（begins=" + rom.deflBegins + "）");
        System.out.println("  MD5 不符 → 自动重烧 ok（" + r.note + "）");
    }

    static void large() throws Exception {
        FakeRom rom = new FakeRom();
        byte[] d = sample(262144, 9);                     // ~256 KB，模拟真实固件大小的写入
        EspRom r = new EspRom(rom);
        r.write(new EspRom.Region(0x20000, d), 0, d.length, (st, dn, tt) -> { });
        check(Arrays.equals(Arrays.copyOfRange(rom.flash, 0x20000, 0x20000 + d.length), d), "大段写入内容");
        check(rom.deflBegins == 1 && rom.plainBegins == 0, "大段应一次压缩写入完成");
        System.out.println("  large ok（" + rom.deflData + " 块）");
    }

    public static void main(String[] args) throws Exception {
        normal();
        large();
        faultThenRewrite();
        deflRejectedFallbackPlain();
        md5MismatchRepeats();
        System.out.println("EspRomCheck OK");
    }
}