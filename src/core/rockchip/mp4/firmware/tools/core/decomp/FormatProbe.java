package rockchip.mp4.firmware.tools.core.decomp;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import rockchip.mp4.firmware.tools.core.i18n.Lang;

/**
 * 格式闸门：L0–L3 四级判定，只有全过才允许进入反编译。
 *
 * <pre>
 * L0  可读、非目录、size >= 0x200，且声明的段不越过文件尾
 * L1  魔数命中：KRDL / RKRS / ROCK / RK26 / IsResV4 / WFKR
 * L2  头字段自洽 + 段表（槽表）连续 + 末项末端落到文件尾容差内
 * L3  代码区可解码：合法指令率 >= 0.95，bl 目标落在映射区比例 >= 0.90
 * </pre>
 *
 * <p>任一级失败都返回 {@link ProbeResult.Kind#REJECTED} 并带错误码；本类**不创建目录、
 * 不写盘**，只在内存里读。调用方若拿 REJECTED 去调用 {@link #require} 会拿到
 * {@link SbrkFormatException}。</p>
 */
public final class FormatProbe {

    public static final int MIN_SIZE = 0x200;
    /** RKW 段基址区间。 */
    public static final long BASE_MIN = 0x60000000L;
    public static final long BASE_MAX = 0x61FFFFFFL;
    /** 单段声明字节上限（任务书 §2.1：S9 最大 5.2 MB）。 */
    public static final long MAX_DECLARED_BYTES = 0x6000000L;
    /** 允许的段数上限（再多即认为不是本工具的容器）。 */
    public static final int MAX_SEGMENTS = 16;
    /** 段头表的两种头长。 */
    public static final int HEADER_BYTES_LARGE = 0x80;
    public static final int HEADER_BYTES_SMALL = 0x2C;
    /** 序号 / 长度容差。 */
    public static final int TAIL_TOLERANCE = 0x10;

    /** 裸代码段（无容器头）的 VA 基准：RK27/RK28 常规 load base。 */
    public static final long BARE_BASE = 0x60000000L;

    /** 裸代码段允许的代码起点上限：超过即认为不是「从头就是代码」的裸段。 */
    public static final long MAX_BARE_START = 0x20000L;
    /** L3 解码率下限（ppm）。 */
    public static final int MIN_DECODE_PPM = 950000;
    /** L3 bl 目标落点下限（ppm）。 */
    public static final int MIN_BL_IN_MAP_PPM = 900000;

    private static final Charset ASCII = Charset.forName("ISO-8859-1");
    private static final byte[] TAG_KRDL = ascii("KRDL");
    private static final byte[] TAG_RKRS = ascii("RKRS");
    private static final byte[] TAG_WFKR = ascii("WFKR");
    private static final byte[] TAG_ROCK26 = ascii("ROCK26");
    private static final byte[] TAG_ISRES = ascii("IsResV4");
    private static final byte[] TAG_BMP0 = ascii("BMP0");

    private FormatProbe() {
    }

    private static byte[] ascii(String s) {
        return s.getBytes(ASCII);
    }

    private static boolean contains(byte[] hay, byte[] needle, int from, int to) {
        int end = Math.min(to, hay.length) - needle.length;
        outer:
        for (int i = Math.max(0, from); i <= end; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) continue outer;
            }
            return true;
        }
        return false;
    }

    private static long findAscii(CodeLocator.WordReader wr, byte[] pat, long from) {
        long size = wr.size();
        long off = Math.max(0L, from);
        final int chunk = 1 << 20;
        while (off + pat.length <= size) {
            int n = (int) Math.min((long) chunk + pat.length, size - off);
            byte[] b = wr.bytes(off, n);
            if (b.length < pat.length) return -1L;
            outer:
            for (int i = 0; i + pat.length <= b.length; i++) {
                for (int j = 0; j < pat.length; j++) {
                    if (b[i + j] != pat[j]) continue outer;
                }
                return off + i;
            }
            off += chunk;
        }
        return -1L;
    }

    // ------------------------------------------------------------------ 入口

    /** 只读探测。永不抛异常；结论全在返回值里。 */
    public static ProbeResult probe(File f) {
        ProbeResult r = new ProbeResult();
        if (f == null) {
            return reject(r, ErrorCode.IO, "path=null");
        }
        r.fileSize = f.length();
        // ---------------- L0
        if (!f.exists() || f.isDirectory()) {
            return reject(r, ErrorCode.IO, "path=" + f.getAbsolutePath());
        }
        if (!f.isFile() || !f.canRead()) {
            return reject(r, ErrorCode.IO, "not-a-readable-file");
        }
        if (r.fileSize < MIN_SIZE) {
            return reject(r, ErrorCode.TRUNCATED, "size=" + r.fileSize + " < " + MIN_SIZE);
        }
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(f, "r");
            CodeLocator.WordReader wr = new CodeLocator.WordReader(raf, r.fileSize);
            byte[] head = wr.bytes(0, (int) Math.min(r.fileSize, 0x1000));
            r.gateLevel = "L1";
            if (head.length < 16) {
                return reject(r, ErrorCode.TRUNCATED, "head<16");
            }
            String m4 = new String(head, 0, 4, ASCII);
            String m8 = new String(head, 0, Math.min(8, head.length), ASCII);

            if ("KRDL".equals(m4)) {
                probeKrdl(wr, r);
            } else if ("WFKR".equals(m4)) {
                probeRfw27(wr, r);
            } else if (contains(head, TAG_ROCK26, 0, 0x40)) {
                probeRfw26(wr, r, true);
            } else if (contains(head, TAG_ISRES, 0, head.length)) {
                probeIsres(wr, r, head);
            } else if (m8.startsWith("RKRS") || (wr.u32(0) == 0x28L && contains(head, TAG_RKRS, 0, 16))
                    || m4.startsWith("BMP0") || contains(head, TAG_BMP0, 0, 16)) {
                probeRkrs(wr, r, head);
            } else if (probeBareCode(wr, r)) {
                // 无容器头的裸 ARM 代码段，已按 L3 放行
            } else {
                // 兜底：无头魔数但槽表成立（头部被改坏的 RK26）
                probeRfw26(wr, r, false);
            }
            return r;
        } catch (IOException e) {
            return reject(r, ErrorCode.IO, String.valueOf(e.getMessage()));
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /** 闸门放行断言：REJECTED 一律抛异常（调用方据此保证不建目录、不写盘）。 */
    public static void require(ProbeResult r) throws SbrkFormatException {
        if (r == null) {
            throw new SbrkFormatException(ErrorCode.IO, ErrorCode.text(ErrorCode.IO));
        }
        if (r.ok()) return;
        SbrkFormatException e = new SbrkFormatException(
                r.errorCode.isEmpty() ? ErrorCode.FORMAT_MAGIC : r.errorCode,
                r.reason.isEmpty() ? ErrorCode.text(r.errorCode) : r.reason);
        e.diag("gate=" + r.gateLevel + " size=" + r.fileSize);
        for (String k : r.notes.keySet()) e.diag(k + "=" + r.notes.get(k));
        throw e;
    }

    private static ProbeResult reject(ProbeResult r, String code, String detail) {
        r.kind = ProbeResult.Kind.REJECTED;
        r.errorCode = code;
        r.reason = ErrorCode.text(code, detail);
        r.segments.clear();
        return r;
    }

    // ------------------------------------------------------------------ 裸代码段

    /**
     * 裸 ARM 代码段：整份文件就是代码区（典型如 SYSTEM\BASE.RKW 单独解出的 1.1 MB 代码）。
     *
     * <p>无容器头可依，故直接套 L3 判据（解码率 ≥95%、bl 落点 ≥90%）放行；
     * VA 基准按 RK27 常规 0x60000000 假定，并在 notes 里明确标注。</p>
     */
    private static boolean probeBareCode(CodeLocator.WordReader wr, ProbeResult r) {
        long size = wr.size();
        CodeLocator.Region reg = CodeLocator.locate(wr, 0L, size, BARE_BASE);
        if (reg.codeStart < 0 || reg.codeStart > MAX_BARE_START) return false;
        if (reg.decodeRatePpm < MIN_DECODE_PPM) return false;
        if (reg.blInMapPpm >= 0 && reg.blInMapPpm < MIN_BL_IN_MAP_PPM) return false;
        long codeLen = reg.codeEnd - reg.codeStart;
        if (codeLen < 0x1000L) return false;
        ProbeResult.Segment s = new ProbeResult.Segment(0, 0L, 0, BARE_BASE, BARE_BASE + codeLen, size);
        s.codeStart = reg.codeStart;
        s.codeEnd = reg.codeEnd;
        r.segments.clear();
        r.segments.add(s);
        r.kind = ProbeResult.Kind.BARE_CODE;
        r.segmentCount = 1;
        r.loadBase = BARE_BASE;
        r.loadEnd = BARE_BASE + codeLen;
        r.codeStart = reg.codeStart;
        r.codeEnd = reg.codeEnd;
        r.decodeRatePpm = reg.decodeRatePpm;
        r.blInMapPpm = reg.blInMapPpm;
        r.gateLevel = "OK";
        r.note("bare.code", "无容器头，按裸 ARM 代码段放行：code=[0x"
                + Long.toHexString(reg.codeStart) + ",0x" + Long.toHexString(reg.codeEnd)
                + ") 解码率=" + String.format("%.3f%%", reg.decodeRatePpm / 10000.0)
                + (reg.blInMapPpm >= 0 ? " bl落点=" + String.format("%.3f%%", reg.blInMapPpm / 10000.0) : ""));
        r.note("bare.base", "VA 基准按 0x60000000 假定（裸段无头可查）");
        return true;
    }

    // ------------------------------------------------------------------ KRDL / IMG

    private static void probeKrdl(CodeLocator.WordReader wr, ProbeResult r) {
        r.gateLevel = "L2";
        List<Long> hits = new ArrayList<Long>();
        List<Long> declLens = new ArrayList<Long>();
        long scan = 0L;
        long size = wr.size();
        while (hits.size() <= MAX_SEGMENTS) {
            long h = findAscii(wr, TAG_KRDL, scan);
            if (h < 0) break;
            scan = h + 4L;
            if (h + HEADER_BYTES_SMALL > size) break;
            long[] lenBox = new long[]{-1L};
            String verdict = headerCheck(wr, h, lenBox);
            if (verdict == null) {
                hits.add(h);
                declLens.add(lenBox[0]);
            } else {
                r.note("kr25.skip@0x" + Long.toHexString(h), verdict);
            }
        }
        if (hits.isEmpty()) {
            reject(r, ErrorCode.FORMAT_HEADER, "0x0 KRDL 头字段不自洽");
            return;
        }
        if (hits.size() > MAX_SEGMENTS) {
            reject(r, ErrorCode.FORMAT_TABLE, "KRDL 真头超过 " + MAX_SEGMENTS + " 个");
            return;
        }
        long prevEnd = -1L;
        for (int i = 0; i < hits.size(); i++) {
            long h = hits.get(i);
            int hb = (int) wr.u32(h + 4);
            long base = wr.u32(h + 8);
            long end = wr.u32(h + 0x10);
            long dataLen = declLens.get(i);
            long dataOff = h + hb;
            if (dataLen < 0) {
                // 0x2C 版头（OPPOS9 / SETUP 等）0x14 不是数据长度，按下一段真头或文件尾推导
                long limit = (i + 1 < hits.size()) ? hits.get(i + 1) : size;
                dataLen = Math.max(0L, limit - dataOff);
                r.note("kr25.len@0x" + Long.toHexString(h),
                        "0x14 不可用作长度，按" + (i + 1 < hits.size() ? "下一段头" : "文件尾") + "推导=" + dataLen);
            }
            if (dataLen <= 0) {
                reject(r, ErrorCode.TRUNCATED, "段#" + i + " 推导长度<=0（hdr=0x" + Long.toHexString(h) + "）");
                return;
            }
            if (dataOff + dataLen > size) {
                reject(r, ErrorCode.TRUNCATED, "段#" + i + " dataOff+len=0x"
                        + Long.toHexString(dataOff + dataLen) + " > size");
                return;
            }
            if (prevEnd > h) {
                // 落到上一段数据内部：视为假头
                r.note("kr25.alias@0x" + Long.toHexString(h), "在段#" + (i - 1) + " 数据区内，忽略");
                continue;
            }
            ProbeResult.Segment seg = new ProbeResult.Segment(i, h, hb, base, end, dataLen);
            seg.codeStart = -1L;
            seg.codeEnd = -1L;
            r.segments.add(seg);
            prevEnd = dataOff + dataLen;
            if (i == 0) {
                r.loadBase = base;
                r.loadEnd = end;
            }
        }
        if (r.segments.isEmpty()) {
            reject(r, ErrorCode.FORMAT_TABLE, "无可用的段");
            return;
        }
        r.segmentCount = r.segments.size();
        r.kind = r.segmentCount > 1 ? ProbeResult.Kind.IMG_MULTI : ProbeResult.Kind.RKW;

        // 整份镜像的 VA 映射区间：bl 目标落在任一段内即算命中（跨段调用常见）
        long[] mapRanges = new long[r.segments.size() * 2];
        for (int i = 0; i < r.segments.size(); i++) {
            ProbeResult.Segment s = r.segments.get(i);
            long cap = segmentCap(s);
            mapRanges[i * 2] = s.loadBase;
            mapRanges[i * 2 + 1] = s.loadBase + cap;
        }

        // L3：主段代码区
        ProbeResult.Segment p0 = r.segments.get(0);
        r.gateLevel = "L3";
        long cap0 = segmentCap(p0);
        if (cap0 < p0.dataLen) {
            r.note("kr25.cap@0x" + Long.toHexString(p0.headerOff),
                    "段容量 end-base=" + cap0 + " < dataLen=" + p0.dataLen + "，代码区扫描按容量裁剪");
        }
        CodeLocator.Region reg = CodeLocator.locate(wr, p0.dataOff(), cap0, p0.loadBase, mapRanges);
        p0.codeStart = reg.codeStart;
        p0.codeEnd = reg.codeEnd;
        r.codeStart = reg.codeStart;
        r.codeEnd = reg.codeEnd;
        r.decodeRatePpm = reg.decodeRatePpm;
        r.blInMapPpm = reg.blInMapPpm;
        if (reg.codeStart < 0) {
            reject(r, ErrorCode.FORMAT_CODEDEC, "代码区未定位：" + reg.reason);
            return;
        }
        r.note("code.window", "windows=" + reg.windowCount + " prologues=" + reg.prologueCount);
        r.note("code.va", "codeVa=0x" + Long.toHexString(reg.codeVa)
                + "（base=0x" + Long.toHexString(p0.loadBase) + " dataOff=0x" + Long.toHexString(p0.dataOff()) + "）");
        r.note("code.sample", "insn=" + reg.sampleInsn + " illegal=" + reg.sampleIllegal
                + " decode=" + String.format("%.3f%%", reg.decodeRatePpm / 10000.0));
        if (reg.blInMapPpm >= 0) {
            r.note("code.bl", "total=" + reg.blTotal + " inMap=" + reg.blInMap
                    + " ratio=" + String.format("%.3f%%", reg.blInMapPpm / 10000.0));
        }
        if (reg.decodeRatePpm < MIN_DECODE_PPM) {
            reject(r, ErrorCode.FORMAT_CODEDEC, "解码率 " + String.format("%.3f%%", reg.decodeRatePpm / 10000.0)
                    + " < 95%");
            return;
        }
        if (reg.blInMapPpm >= 0 && reg.blInMapPpm < MIN_BL_IN_MAP_PPM) {
            reject(r, ErrorCode.FORMAT_CODEDEC, "bl 落点 " + String.format("%.3f%%", reg.blInMapPpm / 10000.0)
                    + " < 90%");
            return;
        }
        // 其它段的代码区也定位（不参与闸门，供反编译分段输出）
        for (int i = 1; i < r.segments.size(); i++) {
            ProbeResult.Segment s = r.segments.get(i);
            CodeLocator.Region g = CodeLocator.locate(wr, s.dataOff(), segmentCap(s), s.loadBase, mapRanges);
            s.codeStart = g.codeStart;
            s.codeEnd = g.codeEnd;
        }
        r.gateLevel = "OK";
    }

    /**
     * 段的可用数据长度。
     *
     * <p>0x2C 版头的 0x14 不是数据长度，段长由「下一段头 / 文件尾」推导，会把紧随其后的
     * 资源区一并算进来（OPPOS9 段#0 推导出 20 MB，而头里 end-base 只有 0x105EC）。
     * 头声明的 {@code loadEnd - loadBase} 是段容量，可作为扫描上界；只有容量明显不小于
     * 数据区的下限时（≥0x4000 且 < dataLen）才裁剪，避免误伤 end 字段不精确的段。</p>
     */
    private static long segmentCap(ProbeResult.Segment s) {
        long cap = s.loadEnd - s.loadBase;
        if (cap >= 0x4000L && cap < s.dataLen) return cap;
        return s.dataLen;
    }

    /**
     * 段头自洽性检查；返回 null 表示通过，否则是拒绝原因。
     *
     * <p>{@code lenOut[0]} 回填 0x14 处声明的数据长度；回填 -1 表示该字段在 0x2C 版头里
     * 并非长度（OPPOS9 / SETUP 等），长度需由调用方按「下一段真头 / 文件尾」推导。</p>
     */
    private static String headerCheck(CodeLocator.WordReader wr, long h, long[] lenOut) {
        long size = wr.size();
        if (h + HEADER_BYTES_SMALL > size) return "头越界";
        long flag = wr.u32(h + 4);
        if (flag != HEADER_BYTES_SMALL && flag != HEADER_BYTES_LARGE) {
            return "0x04=0x" + Long.toHexString(flag) + " 不是 0x2C/0x80";
        }
        long base = wr.u32(h + 8);
        if (base < BASE_MIN || base > BASE_MAX) {
            return "base=0x" + Long.toHexString(base) + " 不在 0x60000000-0x61FFFFFF";
        }
        long end = wr.u32(h + 0x10);
        if (end <= base || end - base > MAX_DECLARED_BYTES) {
            return "loadEnd=0x" + Long.toHexString(end) + " 与 base 不合";
        }
        long dataOff = h + flag;
        if (dataOff + HEADER_BYTES_SMALL > size) return "数据区起点越界";
        long dataLen = wr.u32(h + 0x14);
        if (dataLen > 0 && dataLen <= MAX_DECLARED_BYTES && dataOff + dataLen <= size) {
            if (lenOut != null) lenOut[0] = dataLen;
            return null;
        }
        if (lenOut != null) lenOut[0] = -1L;
        return null;
    }

    // ------------------------------------------------------------------ WFKR (RK27)

    private static void probeRfw27(CodeLocator.WordReader wr, ProbeResult r) {
        r.gateLevel = "L2";
        long n = wr.u32(0x08);
        if (n < 1 || n > 64) {
            reject(r, ErrorCode.FORMAT_TABLE, "WFKR 段数=" + n + " 不合理");
            return;
        }
        long off = 0x200L;
        Set<Long> seen = new HashSet<Long>();
        for (int i = 0; i < (int) n; i++) {
            long len = wr.u32(0x0CL + i * 4L);
            if (len < 0 || len > MAX_DECLARED_BYTES) {
                reject(r, ErrorCode.FORMAT_TABLE, "WFKR 段#" + i + " 长度=" + len + " 越界");
                return;
            }
            if (off + len > wr.size()) {
                reject(r, ErrorCode.TRUNCATED, "WFKR 段#" + i + " 越界");
                return;
            }
            seen.add(off);
            off += len;
        }
        r.kind = ProbeResult.Kind.RFW_RK27;
        r.segmentCount = (int) n;
        r.gateLevel = "L3";
        // 整机固件内部通常是 RK26 子镜像 + 若干裸图段，本工具只做容器确认，不进入代码反编译
        r.note("rfw27.parts", "count=" + n + " tailGap=" + (wr.size() - off));
        r.gateLevel = "OK";
    }

    // ------------------------------------------------------------------ RK26 槽表

    /** @param claimed 头部是否自称 ROCK26（false 时属兜底判定） */
    private static void probeRfw26(CodeLocator.WordReader wr, ProbeResult r, boolean claimed) {
        r.gateLevel = "L2";
        int[] bases = {0x40, 0x280};
        long bestGap = Long.MAX_VALUE;
        int bestBase = -1;
        int bestCount = 0;
        String lastWhy = "";
        for (int bi = 0; bi < bases.length; bi++) {
            int base = bases[bi];
            long size = wr.size();
            if (base + 65L * 16 + 16 > size) {
                lastWhy = "表基址 0x" + Integer.toHexString(base) + " 越界";
                continue;
            }
            Set<String> seen = new HashSet<String>();
            long expect = -1L;
            int valid = 0;
            boolean breakNow = false;
            long lastEnd = -1L;
            for (int i = 0; i < 65; i++) {
                long off = base + i * 16L;
                long flag = wr.u32(off);
                long o = wr.u32(off + 4);
                long len = wr.u32(off + 8);
                if (flag == 0 || len == 0) continue;
                if (o < 0 || len < 0 || o + len > size) {
                    lastWhy = "槽#" + i + " 越界";
                    breakNow = true;
                    break;
                }
                if (expect >= 0 && o != expect && o > expect + TAIL_TOLERANCE) {
                    lastWhy = "槽#" + i + " 与上一槽断开（期望 0x" + Long.toHexString(expect)
                            + " 实际 0x" + Long.toHexString(o) + "）";
                    breakNow = true;
                    break;
                }
                String key = o + ":" + len;
                if (!seen.add(key)) {
                    continue;                    // 别名：同区间重复引用
                }
                valid++;
                expect = o + len;
                lastEnd = o + len;
            }
            if (breakNow || valid < 3 || lastEnd < 0) {
                if (lastWhy.isEmpty()) lastWhy = "有效槽=" + valid;
                continue;
            }
            long gap = size - lastEnd;
            if (gap < 0 || gap > TAIL_TOLERANCE + 0x100) {
                lastWhy = "末槽距文件尾 gap=" + gap;
                continue;
            }
            if (gap < bestGap) {
                bestGap = gap;
                bestBase = base;
                bestCount = valid;
            }
        }
        if (bestBase < 0) {
            reject(r, claimed ? ErrorCode.FORMAT_TABLE : ErrorCode.FORMAT_MAGIC,
                    claimed ? ("ROCK26 槽表不闭合：" + lastWhy) : ("魔数不识别；槽表兜底亦不成立：" + lastWhy));
            return;
        }
        r.kind = claimed ? ProbeResult.Kind.RFW_RK26 : ProbeResult.Kind.RFW_RK26;
        r.segmentCount = bestCount;
        r.loadBase = 0L;
        r.note("rk26.tableBase", "0x" + Integer.toHexString(bestBase) + " blocks=" + bestCount
                + " tailGap=" + bestGap);
        if (!claimed) r.note("rk26.fallback", "头部无 ROCK26，靠槽表兜底认定");
        r.gateLevel = "OK";
    }

    // ------------------------------------------------------------------ RKRS / BMP0

    private static void probeRkrs(CodeLocator.WordReader wr, ProbeResult r, byte[] head) {
        r.gateLevel = "L2";
        boolean tagged = head.length >= 8 && new String(head, 4, 4, ASCII).equals("RKRS");
        boolean bmp0 = head.length >= 4 && new String(head, 0, 4, ASCII).equals("BMP0");
        if (!tagged && !bmp0) {
            reject(r, ErrorCode.FORMAT_HEADER, "RKRS/BMP0 头标记缺失");
            return;
        }
        r.kind = ProbeResult.Kind.RKRS;
        r.segmentCount = 0;
        r.note("rkrs.tag", tagged ? "RKRS" : "BMP0");
        r.note("rkrs.size", String.valueOf(wr.size()));
        r.gateLevel = "OK";
    }

    private static void probeIsres(CodeLocator.WordReader wr, ProbeResult r, byte[] head) {
        r.gateLevel = "L2";
        if (!contains(head, TAG_ISRES, 0, head.length)) {
            reject(r, ErrorCode.FORMAT_HEADER, "IsResV4 标记缺失");
            return;
        }
        r.kind = ProbeResult.Kind.ISRES;
        r.note("isres.size", String.valueOf(wr.size()));
        r.gateLevel = "OK";
    }

    // ------------------------------------------------------------------ 自检辅助

    /** 供面板显示的一行人话。 */
    public static String describe(ProbeResult r) {
        if (r == null) return Lang.t("decomp.probe.none");
        return r.summary();
    }
}
