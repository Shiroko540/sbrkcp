package rockchip.mp4.firmware.tools.modules.rfw.rk26;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import rockchip.mp4.firmware.tools.api.ProgressListener;

/**
 * 文案提取：RK26 的界面文案是 UTF-16 文本池，与资源块混存在同一批槽里。
 *
 * <p>判据不认块号（各固件块号不同）：块内 UTF-16 双字节对齐的可打印率 ≥ 0.35 且能连续
 * 切出 ≥4 条像样的串，才当文案块处理；否则跳过，不往 text/ 里塞噪声。</p>
 *
 * <p>编码按实测取，不写死：同族固件里大小端都出现过，逐块比可打印率取高者。
 * 切分粒度 VER1 约 32B/条、VER5 变长（会出现"资源管理器"→"器"跨条断裂），
 * 断裂无法修复时原样输出并在 blocks.csv 标 {@code split_warning}。</p>
 */
public final class Rk26TextExtractor {

    /** 文案块判定的可打印率门限。 */
    private static final double MIN_RATIO = 0.35;
    /** 非零可打印字符（汉字/字母/标点）的最低占比，用来排除纯零填充块。 */
    private static final double MIN_REAL = 0.03;
    /** 文案块至少切出的串数。 */
    private static final int MIN_STRINGS = 4;
    /** 单串最短长度。 */
    private static final int MIN_LEN = 4;

    private Rk26TextExtractor() {
    }

    /** 提取结果统计。 */
    public static final class Result {
        public int textBlocks;
        public int strings;
        public final List<String> warnings = new ArrayList<String>();
    }

    private static boolean okChar(int c) {
        return (c >= 0x20 && c <= 0x7E)
                || (c >= 0x3000 && c <= 0x303F)      // CJK 标点
                || (c >= 0x4E00 && c <= 0x9FFF)      // 汉字
                || (c >= 0xFF01 && c <= 0xFF65)      // 全角
                || c == 0x00B7 || c == 0x2018 || c == 0x2019 || c == 0x201C || c == 0x201D
                || c == 0x2026 || c == 0x2014 || c == 0x00A9 || c == 0x00AE;
    }

    private static boolean hasWord(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= 0x4E00 && c <= 0x9FFF)) return true;
        }
        return false;
    }

    /** 双字节对齐可打印率。 */
    static double ratio(byte[] d, boolean be) {
        int n = d.length / 2;
        if (n == 0) return 0;
        int good = 0;
        for (int i = 0; i < n; i++) {
            int c = be ? ((d[i * 2] & 0xFF) << 8 | (d[i * 2 + 1] & 0xFF))
                    : ((d[i * 2 + 1] & 0xFF) << 8 | (d[i * 2] & 0xFF));
            // RK26 文案池是"定长记录 + 零填充"：0x0000 属正常分隔，计入可打印
            if (c == 0 || okChar(c)) good++;
        }
        return (double) good / n;
    }

    /** 真正可见字符的占比（不含 0x0000）。 */
    static double realRatio(byte[] d, boolean be) {
        int n = d.length / 2;
        if (n == 0) return 0;
        int good = 0;
        for (int i = 0; i < n; i++) {
            int c = be ? ((d[i * 2] & 0xFF) << 8 | (d[i * 2 + 1] & 0xFF))
                    : ((d[i * 2 + 1] & 0xFF) << 8 | (d[i * 2] & 0xFF));
            if (okChar(c)) good++;
        }
        return (double) good / n;
    }

    /** 按 0x0000 / 非法字符断串。 */
    static List<String> scan(byte[] d, boolean be) {
        List<String> out = new ArrayList<String>();
        StringBuilder sb = new StringBuilder();
        int n = d.length / 2;
        for (int i = 0; i < n; i++) {
            int c = be ? ((d[i * 2] & 0xFF) << 8 | (d[i * 2 + 1] & 0xFF))
                    : ((d[i * 2 + 1] & 0xFF) << 8 | (d[i * 2] & 0xFF));
            if (c == 0 || !okChar(c)) {
                flush(sb, out);
            } else {
                sb.append((char) c);
            }
        }
        flush(sb, out);
        return out;
    }

    private static void flush(StringBuilder sb, List<String> out) {
        if (sb.length() == 0) return;
        String s = sb.toString().trim();
        sb.setLength(0);
        if (s.length() < MIN_LEN || !hasWord(s)) return;
        out.add(s);
    }

    /**
     * 逐块探测并导出文案。
     *
     * @param blocks 已解密载入的块（顺序即槽序号）
     */
    public static Result extract(List<Rk26Block> blocks, File outDir, ProgressListener pl) throws Exception {
        Result res = new Result();
        if (blocks == null || blocks.isEmpty()) return res;
        File tdir = new File(outDir, "text");
        StringBuilder all = new StringBuilder();
        StringBuilder menu = new StringBuilder();
        StringBuilder csv = new StringBuilder();
        csv.append("idx,offset,size,plain,encoding,step,strings,split_warning\n");

        for (int bi = 0; bi < blocks.size(); bi++) {
            Rk26Block b = blocks.get(bi);
            if (pl != null && pl.isCancelled()) break;
            if (b.data == null || b.data.length < 512) continue;
            if (!"raw".equals(b.type)) continue;   // 帧 / 位图 / 字库不参与文案扫描
            double rl = ratio(b.data, false);
            double rb = ratio(b.data, true);
            boolean be = rb > rl;
            double r = Math.max(rl, rb);
            double real = Math.max(realRatio(b.data, false), realRatio(b.data, true));
            if (r < MIN_RATIO || real < MIN_REAL) continue;
            List<String> ss = scan(b.data, be);
            if (ss.size() < MIN_STRINGS) continue;

            // 定长记录推断：多数串都很短且数量大 → 记录步长 16 字节（8 个 UTF-16 字符）
            int shortCnt = 0;
            for (String s : ss) if (s.length() <= 8) shortCnt++;
            boolean fixed = ss.size() >= 20 && shortCnt * 100 / ss.size() >= 70;
            int step = fixed ? 16 : 0;
            boolean splitWarn = !fixed && ss.size() < MIN_STRINGS * 2;

            res.textBlocks++;
            res.strings += ss.size();
            all.append("# ").append(b.name()).append(" off=0x").append(Long.toHexString(b.offset))
                    .append(" size=").append(b.size).append(" enc=").append(be ? "UTF-16BE" : "UTF-16LE")
                    .append(fixed ? " step=16" : "").append('\n');
            menu.append("[").append(b.name()).append("] ").append(ss.size()).append(Lang.t("rk26.entriesNl"));
            for (String s : ss) {
                all.append(s).append('\n');
                menu.append("  ").append(s).append('\n');
            }
            csv.append(b.idx).append(',').append(b.offset).append(',').append(b.size).append(',')
                    .append(b.plain).append(',').append(be ? "UTF-16BE" : "UTF-16LE").append(',')
                    .append(step).append(',').append(ss.size()).append(',')
                    .append(splitWarn ? "split_warning" : "").append('\n');
            if (splitWarn) res.warnings.add(b.name() + Lang.t("rk26.varlenRisk"));
            if (pl != null) pl.progress(60, Lang.t("rk26.textCol") + b.name());
        }

        if (res.strings == 0) return res;
        if (!tdir.isDirectory()) tdir.mkdirs();
        write(new File(tdir, "strings.txt"), all.toString());
        write(new File(tdir, "blocks.csv"), csv.toString());
        write(new File(tdir, "menu_tree.txt"), menu.toString());
        return res;
    }

    private static void write(File f, String s) throws Exception {
        Writer w = new OutputStreamWriter(new FileOutputStream(f), "UTF-8");
        try {
            w.write(s);
        } finally {
            w.close();
        }
    }
}
