package rockchip.mp4.firmware.tools.core.decomp;

import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * 代码区自动定位 + L3 解码率统计。
 *
 * <p>起点判据（任务书 v4 §2.4）：从数据区 +0x80 起逐 4 字节找「push/stmdb sp!,{…,lr}」，
 * 且该点前 0x400 字节内非法指令少于 2 条 —— 固件的向量表与字符串常量常被误当指令，
 * 这一条把「数据区开头的假序言」排除掉。</p>
 *
 * <p>终点判据：以 0x20000 为窗口统计序言密度，连续两个窗口都低于 0.5% 即认定进入数据区，
 * 边界取第一个低密度窗口的起点。**起点所在窗口不参与终止判定** —— 该窗口以 codeStart
 * 起算而非以窗口边界起算，天然被截短，序言数必然偏低，若参与判定会把整段代码区压缩成
 * 0 长度（OPPOS9 的 0.000% 解码率即此因）。</p>
 *
 * <p>VA 口径：段数据区起点 {@code dataOff} 对齐段基址 {@code loadBase}，
 * 即 {@code VA = loadBase + (fileOff - dataOff)}。bl 落点按整份镜像的段映射区间判定，
 * 而不是按当前段自己的数据区，避免跨段调用被计成落点失败。</p>
 */
public final class CodeLocator {

    /** 相对数据区起点的扫描起点。 */
    public static final int SCAN_START = 0x80;
    /** 序言前视窗口。 */
    public static final int PRE_CHECK = 0x400;
    /** 密度统计窗口。 */
    public static final int WINDOW = 0x20000;
    /** 序言密度阈值（%）。 */
    public static final double PROLOGUE_MIN_RATIO = 0.005;
    /** L3 起判窗口。 */
    public static final int SAMPLE_BYTES = 0x4000;
    /** 代码区最短长度：不足时至少保留这么长，保证 L3 采样有完整样本。 */
    public static final long MIN_CODE_BYTES = SAMPLE_BYTES;

    private CodeLocator() {
    }

    /** 定位结果。 */
    public static final class Region {
        public long codeStart = -1L;
        public long codeEnd = -1L;
        /** 代码起点的 VA（= loadBase + codeStart - dataOff）。 */
        public long codeVa;
        public long windowCount;
        public long prologueCount;
        public int decodeRatePpm;
        public int blInMapPpm = -1;
        public long sampleInsn;
        public long sampleIllegal;
        public long blTotal;
        public long blInMap;
        public String reason = "";

        public long length() {
            return codeStart < 0 || codeEnd <= codeStart ? 0L : codeEnd - codeStart;
        }

        public long insnCount() {
            return length() / 4L;
        }
    }

    /** 小端 4 字节读取器，带 1 MiB 缓冲，避免整段装入内存。 */
    public static final class WordReader {
        private final RandomAccessFile raf;
        private final long size;
        private final byte[] buf = new byte[1 << 20];
        private long bufStart = -1L;
        private int bufLen;

        public WordReader(RandomAccessFile raf, long size) {
            this.raf = raf;
            this.size = size;
        }

        public long size() {
            return size;
        }

        public boolean has(long off) {
            return off >= 0 && off + 4L <= size;
        }

        /** 读一个 4 字节小端字；越界返回 Integer.MIN_VALUE。 */
        public int word(long off) {
            if (!has(off)) return Integer.MIN_VALUE;
            if (bufStart < 0 || off < bufStart || off + 4 > bufStart + bufLen) {
                fill(off);
            }
            int p = (int) (off - bufStart);
            return (buf[p] & 0xFF) | ((buf[p + 1] & 0xFF) << 8)
                    | ((buf[p + 2] & 0xFF) << 16) | ((buf[p + 3] & 0xFF) << 24);
        }

        public int u8(long off) {
            if (off < 0 || off >= size) return -1;
            if (bufStart < 0 || off < bufStart || off >= bufStart + bufLen) fill(off);
            return buf[(int) (off - bufStart)] & 0xFF;
        }

        public long u32(long off) {
            int w = word(off);
            return w == Integer.MIN_VALUE ? -1L : (w & 0xFFFFFFFFL);
        }

        public byte[] bytes(long off, int len) {
            if (len <= 0 || off < 0 || off + len > size) return new byte[0];
            byte[] out = new byte[len];
            try {
                raf.seek(off);
                int read = 0;
                while (read < len) {
                    int n = raf.read(out, read, len - read);
                    if (n < 0) break;
                    read += n;
                }
                return out;
            } catch (IOException e) {
                return new byte[0];
            }
        }

        private void fill(long off) {
            try {
                long start = Math.max(0L, off - 4096L);
                start = start & ~0xFFFL;                 // 1 MiB 缓冲按 4 KiB 对齐，便于复用
                raf.seek(start);
                int want = (int) Math.min(buf.length, size - start);
                int read = 0;
                while (read < want) {
                    int n = raf.read(buf, read, want - read);
                    if (n < 0) break;
                    read += n;
                }
                bufStart = start;
                bufLen = Math.max(read, 0);
            } catch (IOException e) {
                bufStart = -1L;
                bufLen = 0;
            }
        }
    }

    /**
     * 定位代码区。
     *
     * @param dataOff  数据区在文件中的起点
     * @param dataLen  数据区长度（调用方已按段容量裁剪）
     * @param loadBase 段基址 —— 与 {@code dataOff} 对齐的 VA
     */
    public static Region locate(WordReader r, long dataOff, long dataLen, long loadBase) {
        return locate(r, dataOff, dataLen, loadBase, null);
    }

    /**
     * 定位代码区（带整份镜像的段映射区间）。
     *
     * @param mapRanges bl 落点判定用的 VA 区间，扁平数组 {@code {lo, hi, lo, hi, ...}}；
     *                  为 null 时退化为「本段 [loadBase, loadBase + dataLen)」
     */
    public static Region locate(WordReader r, long dataOff, long dataLen, long loadBase, long[] mapRanges) {
        Region reg = new Region();
        if (dataLen < 0x1000) {
            reg.reason = "segment too small";
            return reg;
        }
        long dataEnd = dataOff + dataLen;
        long start = dataOff + SCAN_START;
        if ((start & 3L) != 0) start += 4 - (start & 3L);

        long codeStart = -1L;
        int candidates = 0;
        for (long p = start; p + 4L <= dataEnd; p += 4L) {
            int w = r.word(p);
            if (w == Integer.MIN_VALUE) break;
            if (!ArmDecoder.isPrologueWord(w)) continue;
            candidates++;
            int bad = 0;
            long from = Math.max(dataOff, p - PRE_CHECK);
            for (long q = from; q < p && bad < 2; q += 4L) {
                int wq = r.word(q);
                if (wq == Integer.MIN_VALUE || !ArmDecoder.isLegalWord(wq)) bad++;
            }
            if (bad < 2) {
                codeStart = p;
                break;
            }
        }
        if (codeStart < 0) {
            reg.reason = "no prologue with clean prefix (candidates=" + candidates + ")";
            return reg;
        }

        long codeEnd = dataEnd;
        long lowFrom = -1L;
        int lowStreak = 0;
        int windows = 0;
        int prologues = 0;
        int perWindow = WINDOW / 4;
        double minPerWindow = perWindow * PROLOGUE_MIN_RATIO;
        for (long w = codeStart; w + WINDOW <= dataEnd; w += WINDOW) {
            int cnt = 0;
            for (long p = w; p < w + WINDOW; p += 4L) {
                if (ArmDecoder.isPrologueWord(r.word(p))) cnt++;
            }
            windows++;
            prologues += cnt;
            // 起点窗以 codeStart 起算而非窗口边界，天然被截短，不参与终止判定
            if (w == codeStart) continue;
            if (cnt < minPerWindow) {
                lowStreak++;
                if (lowStreak == 1) lowFrom = w;
                if (lowStreak >= 2) {                   // 连续两窗 → 上一定位即边界
                    codeEnd = lowFrom;
                    break;
                }
            } else {
                lowStreak = 0;
                lowFrom = -1L;
            }
        }
        // 兜底：低密度判定不得把代码区压到无样本可采
        long minEnd = Math.min(dataEnd, codeStart + MIN_CODE_BYTES);
        if (codeEnd < minEnd) codeEnd = minEnd;

        reg.codeStart = codeStart;
        reg.codeEnd = codeEnd;
        reg.codeVa = loadBase + (codeStart - dataOff);
        reg.windowCount = windows;
        reg.prologueCount = prologues;

        // ---- L3 采样：解码率 + bl 落点
        long sampleLen = Math.min(SAMPLE_BYTES, codeEnd - codeStart);
        long sample = sampleLen & ~3L;
        long illegal = 0;
        long total = 0;
        long blTotal = 0;
        long blIn = 0;
        for (long p = codeStart; p < codeStart + sample; p += 4L) {
            int w = r.word(p);
            total++;
            if (w == Integer.MIN_VALUE || !ArmDecoder.isLegalWord(w)) {
                illegal++;
                continue;
            }
            long va = loadBase + (p - dataOff);
            ArmInsn in = ArmDecoder.decode(w, va);
            if (in.op == ArmInsn.Op.BL || in.op == ArmInsn.Op.B) {
                blTotal++;
                if (inMap(in.target, loadBase, dataEnd, mapRanges)) blIn++;
            }
        }
        reg.sampleInsn = total;
        reg.sampleIllegal = illegal;
        reg.decodeRatePpm = total == 0 ? 0 : (int) ((total - illegal) * 1000000L / total);
        reg.blTotal = blTotal;
        reg.blInMap = blIn;
        reg.blInMapPpm = blTotal == 0 ? -1 : (int) (blIn * 1000000L / blTotal);
        return reg;
    }

    /** bl 目标是否落在映射区：优先用镜像段映射，未提供时退回本段数据区。 */
    private static boolean inMap(long target, long loadBase, long dataEnd, long[] mapRanges) {
        if (mapRanges != null && mapRanges.length >= 2) {
            for (int i = 0; i + 1 < mapRanges.length; i += 2) {
                if (target >= mapRanges[i] && target < mapRanges[i + 1]) return true;
            }
            return false;
        }
        return target >= loadBase && target < dataEnd;
    }
}
