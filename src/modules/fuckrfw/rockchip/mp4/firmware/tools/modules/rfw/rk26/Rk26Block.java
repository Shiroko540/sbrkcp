package rockchip.mp4.firmware.tools.modules.rfw.rk26;

import java.io.File;
import java.io.RandomAccessFile;
import rockchip.mp4.firmware.tools.api.BlockJob;

/**
 * 一个 RK26 资源块：在 {@link Rk26Format.Slot} 之上补"已解密的裸数据 + 分类结论"。
 *
 * <p>解密只做零率判定，不硬编码块号：先看原文零率，再比 XOR 后零率，取高者。
 * {@code blk16/17/18/61/62/64} 在实测样本里恒为明文，作为强制明文兜底（只在零率打平时生效）。</p>
 */
public final class Rk26Block {

    /** 实测恒为明文的块号（零率判定失效时的兜底，不参与常规判定）。 */
    private static final int[] ALWAYS_PLAIN = {16, 17, 18, 61, 62, 64};

    public final int idx;
    public final long flag;
    public final long offset;
    public final long size;
    public final long attr;

    /** 解密后数据。 */
    public byte[] data = new byte[0];
    /** 是否按明文处理。 */
    public boolean plain = true;
    public double zeroRaw;
    public double zeroOut;

    /** 分类：frame / bitmap / font / raw。 */
    public String type = "raw";
    public int width;
    public int height;
    public int count = 1;
    public int bpp = 16;
    public String format = "raw";
    public String note = "";

    public Rk26Block(Rk26Format.Slot s) {
        this.idx = s.index;
        this.flag = s.flag;
        this.offset = s.offset;
        this.size = s.size;
        this.attr = s.attr;
    }

    public String name() {
        return String.format("blk%02d", idx);
    }

    public long end() {
        return offset + size;
    }

    /** 读原始字节（越界时截断）。 */
    public static byte[] read(File f, long off, long len) throws Exception {
        if (len <= 0) return new byte[0];
        int n = (int) Math.min(len, Integer.MAX_VALUE - 8);
        byte[] b = new byte[n];
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            raf.seek(off);
            int got = 0;
            while (got < n) {
                int r = raf.read(b, got, n - got);
                if (r < 0) break;
                got += r;
            }
            if (got < n) {
                byte[] cut = new byte[got];
                System.arraycopy(b, 0, cut, 0, got);
                return cut;
            }
        }
        return b;
    }

    /** 读入并解密（默认按 VER5 混合判定）。 */
    public Rk26Block load(File f) throws Exception {
        return load(f, true);
    }

    /**
     * 读入并解密。
     *
     * @param mixedCipher VER5 才做逐块零率判定；VER1 / VER2 整版明文，一块都不 XOR
     */
    public Rk26Block load(File f, boolean mixedCipher) throws Exception {
        byte[] raw = read(f, offset, size);
        zeroRaw = Rk26Crypto.zeroRate(raw);
        if (!mixedCipher) {
            data = raw;
            plain = true;
            zeroOut = zeroRaw;
            return this;
        }
        if (isAlwaysPlain(idx)) {
            data = raw;
            plain = true;
            zeroOut = zeroRaw;
            return this;
        }
        byte[] dec = Rk26Crypto.xor(raw);
        double zDec = Rk26Crypto.zeroRate(dec);
        boolean wantPlain = zeroRaw >= Rk26Crypto.PLAIN_ZERO_RATE;
        if (wantPlain) {
            data = raw;
            plain = true;
            zeroOut = zeroRaw;
        } else if (zDec > zeroRaw) {
            data = dec;
            plain = false;
            zeroOut = zDec;
        } else {
            data = raw;
            plain = true;
            zeroOut = zeroRaw;
        }
        return this;
    }

    private static boolean isAlwaysPlain(int idx) {
        for (int v : ALWAYS_PLAIN) if (v == idx) return true;
        return false;
    }

    /** 转成下游图像任务。未分类时给 RAW。 */
    public BlockJob toJob() {
        BlockJob j = new BlockJob(name(), BlockJob.Kind.RAW, width, height, count, bpp, data);
        j.note = format + (note.isEmpty() ? "" : " " + note);
        if ("frame".equals(type)) j.kind = BlockJob.Kind.FRAME;
        else if ("bitmap".equals(type)) j.kind = BlockJob.Kind.BITMAP;
        else if ("font".equals(type)) j.kind = BlockJob.Kind.FONT;
        return j;
    }

    /** 相对输出根的路径（清单用）。 */
    public String relPath() {
        if ("frame".equals(type)) return "frames/" + name();
        if ("bitmap".equals(type)) return "images/" + name();
        if ("font".equals(type)) return "glyphs/" + name() + "_sheet.png";
        return "raw/" + name() + ".bin";
    }

    @Override
    public String toString() {
        return name() + " off=0x" + Long.toHexString(offset) + " size=" + size
                + " " + type + (width > 0 ? " " + width + "x" + height : "") + (count > 1 ? " n=" + count : "");
    }
}
