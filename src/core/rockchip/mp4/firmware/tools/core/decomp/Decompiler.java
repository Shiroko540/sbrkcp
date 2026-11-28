package rockchip.mp4.firmware.tools.core.decomp;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.RandomAccessFile;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import rockchip.mp4.firmware.tools.api.ProgressListener;

/**
 * 编排：闸门 → 切分 → 落盘。
 *
 * <p>落盘策略是「先把整棵树写进同级临时目录、失败整体丢弃、成功再并进目标目录」，
 * 这样闸门或解码中途失败不会留下半个 reconstructed/（任务书 §2.5 的零落盘要求）。</p>
 */
public final class Decompiler {

    /** 单函数字节上限：超过视为「无入口的孤立代码段」，按此粒度切合成合成函数。 */
    public static final int MAX_FN_BYTES = 0x40000;
    public static final String RECON_DIR = "reconstructed";
    public static final String REPORT_NAME = "decomp_report.md";
    public static final String TMP_NAME = ".decomp-tmp";

    private Decompiler() {
    }

    /** 一次反编译的产物与结论。 */
    public static final class Outcome {
        public ProbeResult probe;
        public FunctionSplitter.Result graph;
        public DecompExporter.Stats stats;
        public File outDir;
        public File reconDir;
        public File report;
        public final List<String> files = new ArrayList<String>();
        public boolean dryRun;
        public boolean skipped;
        public String skipReason = "";
        public long elapsedMs;
        public long bytes;

        public int funcCount() {
            return graph == null ? 0 : graph.size();
        }
    }

    /** 只探测不写盘（对应 CLI 的 --dry-run / --list）。 */
    public static Outcome probeOnly(File input) throws IOException, SbrkFormatException {
        long t0 = System.currentTimeMillis();
        Outcome out = new Outcome();
        out.dryRun = true;
        out.probe = FormatProbe.probe(input);
        FormatProbe.require(out.probe);
        RandomAccessFile raf = new RandomAccessFile(input, "r");
        try {
            CodeLocator.WordReader wr = new CodeLocator.WordReader(raf, raf.length());
            if (out.probe.hasCode()) {
                out.graph = FunctionSplitter.split(wr, out.probe.codeStart, out.probe.codeEnd,
                        out.probe.codeVaBase(), MAX_FN_BYTES);
            }
        } finally {
            raf.close();
        }
        out.elapsedMs = System.currentTimeMillis() - t0;
        return out;
    }

    /**
     * 完整反编译。
     *
     * @param outDir   产物根目录（不存在会被创建）
     * @param dryRun   true 时只探测+切分，不建目录、不写盘
     */
    public static Outcome decompile(File input, File outDir, boolean dryRun, boolean emitC, boolean emitAsm,
                                    ProgressListener progress) throws IOException, SbrkFormatException {
        long t0 = System.currentTimeMillis();
        ProgressListener pl = progress == null ? ProgressListener.NONE : progress;
        Outcome out = new Outcome();
        out.dryRun = dryRun;
        out.outDir = outDir;

        pl.progress(2, "probe");
        out.probe = FormatProbe.probe(input);
        pl.progress(4, "gate");
        FormatProbe.require(out.probe);
        pl.log(FormatProbe.describe(out.probe));

        RandomAccessFile raf = new RandomAccessFile(input, "r");
        File tmp = null;
        try {
            CodeLocator.WordReader wr = new CodeLocator.WordReader(raf, raf.length());
            if (!out.probe.hasCode()) {
                out.skipped = true;
                out.skipReason = "容器类型 " + out.probe.kindName() + " 不含可定位代码区，跳过反编译（请走对应解包模块）";
                pl.log(out.skipReason);
                if (!dryRun) {
                    tmp = staging(outDir);
                    writeReport(new File(tmp, REPORT_NAME), input, out);
                    commit(tmp, outDir, out);
                    out.report = new File(outDir, REPORT_NAME);
                }
                out.elapsedMs = System.currentTimeMillis() - t0;
                return out;
            }

            pl.progress(6, "split");
            out.graph = FunctionSplitter.split(wr, out.probe.codeStart, out.probe.codeEnd,
                    out.probe.codeVaBase(), MAX_FN_BYTES);
            pl.log("切分完成：函数 " + out.graph.size() + " 个，序言 " + out.graph.prologueCount
                    + " 处，bl 目标新增 " + out.graph.callTargetCount + " 个");

            if (dryRun) {
                out.elapsedMs = System.currentTimeMillis() - t0;
                return out;
            }

            tmp = staging(outDir);
            File reconTmp = new File(tmp, RECON_DIR);
            pl.progress(10, "export");
            out.stats = DecompExporter.export(String.valueOf(input.getName()), out.graph, wr, reconTmp, pl,
                    emitC, emitAsm);
            out.files.addAll(out.stats.files);
            pl.progress(85, "report");
            writeReport(new File(tmp, REPORT_NAME), input, out);
            out.files.add(REPORT_NAME);

            pl.progress(92, "commit");
            commit(tmp, outDir, out);
            out.reconDir = new File(outDir, RECON_DIR);
            out.report = new File(outDir, REPORT_NAME);
            out.bytes = sizeOf(out.reconDir) + (out.report.isFile() ? out.report.length() : 0L);
            pl.progress(100, "done");
            out.elapsedMs = System.currentTimeMillis() - t0;
            return out;
        } finally {
            raf.close();
            if (tmp != null && tmp.isDirectory()) {
                deleteTree(tmp);
            }
        }
    }

    // ------------------------------------------------------------------ 落盘

    private static File staging(File outDir) throws IOException {
        if (outDir == null) throw new IOException("outDir=null");
        if (!outDir.isDirectory() && !outDir.mkdirs() && !outDir.isDirectory()) {
            throw new IOException("cannot create outDir: " + outDir.getAbsolutePath());
        }
        File tmp = new File(outDir, TMP_NAME);
        if (tmp.exists()) deleteTree(tmp);
        if (!tmp.mkdirs() && !tmp.isDirectory()) {
            throw new IOException("cannot create staging: " + tmp.getAbsolutePath());
        }
        return tmp;
    }

    /** 把 staging 下的内容并入 outDir（同名覆盖本项目自己上一轮的产物）。 */
    private static void commit(File tmp, File outDir, Outcome out) throws IOException {
        File[] items = tmp.listFiles();
        if (items == null) return;
        for (File item : items) {
            File dst = new File(outDir, item.getName());
            moveInto(item, dst);
        }
    }

    private static void moveInto(File src, File dst) throws IOException {
        if (src.isDirectory()) {
            if (!dst.isDirectory() && !dst.mkdirs() && !dst.isDirectory()) {
                throw new IOException("cannot create " + dst.getAbsolutePath());
            }
            File[] kids = src.listFiles();
            if (kids != null) {
                for (File k : kids) moveInto(k, new File(dst, k.getName()));
            }
            src.delete();
            return;
        }
        if (dst.isFile() && !dst.delete()) {
            throw new IOException("cannot replace " + dst.getAbsolutePath());
        }
        if (!src.renameTo(dst)) {
            // 跨卷或占用时退化为流复制
            copy(src, dst);
            src.delete();
        }
    }

    private static void copy(File src, File dst) throws IOException {
        java.io.InputStream in = new java.io.FileInputStream(src);
        try {
            java.io.OutputStream os = new java.io.FileOutputStream(dst);
            try {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            } finally {
                os.close();
            }
        } finally {
            in.close();
        }
    }

    static void deleteTree(File f) {
        if (f == null) return;
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) deleteTree(k);
        }
        f.delete();
    }

    private static long sizeOf(File d) {
        if (d == null || !d.exists()) return 0L;
        if (d.isFile()) return d.length();
        long n = 0L;
        File[] kids = d.listFiles();
        if (kids != null) {
            for (File k : kids) n += sizeOf(k);
        }
        return n;
    }

    // ------------------------------------------------------------------ 报告

    private static void writeReport(File out, File input, Outcome out2) throws IOException {
        Writer w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(out), "UTF-8"), 1 << 15);
        try {
            ProbeResult p = out2.probe;
            w.write("# 反编译报告：" + (input == null ? "-" : input.getName()) + "\n\n");
            w.write("- 输入：" + (input == null ? "-" : input.getAbsolutePath()) + "\n");
            w.write("- 大小：" + p.fileSize + " 字节\n");
            w.write("- 闸门：**" + (p.ok() ? "PASS" : "REJECT") + "** / 最高通过级别 " + p.gateLevel + "\n");
            w.write("- 归属：" + p.kindName() + "\n\n");

            w.write("## 1 闸门逐级结论\n\n");
            w.write("| 级别 | 判据 | 结论 |\n|---|---|---|\n");
            w.write("| L0 | 可读、非目录、size >= 0x200 | " + (p.fileSize >= FormatProbe.MIN_SIZE ? "PASS" : "FAIL") + " |\n");
            w.write("| L1 | 魔数 / 头标记 | " + p.kindName() + " |\n");
            w.write("| L2 | 头字段自洽 + 段表闭合 | " + (p.segmentCount > 0 ? "PASS（" + p.segmentCount + " 段）" : "n/a") + " |\n");
            w.write("| L3 | 代码区可解码 | "
                    + (p.hasCode() ? String.format("decode=%.3f%% bl_in_map=%s", p.decodeRatePpm / 10000.0,
                    p.blInMapPpm < 0 ? "n/a" : String.format("%.3f%%", p.blInMapPpm / 10000.0)) : "n/a") + " |\n\n");

            w.write("## 2 代码区\n\n");
            if (p.hasCode()) {
                w.write("- 文件内区间：0x" + Long.toHexString(p.codeStart) + " – 0x"
                        + Long.toHexString(p.codeEnd) + "（" + (p.codeEnd - p.codeStart) + " 字节）\n");
                w.write("- 虚拟地址：0x" + String.format("%08x", p.codeVaBase()) + " – 0x"
                        + String.format("%08x", p.codeVaBase() + (p.codeEnd - p.codeStart)) + "\n");
                w.write("- 段基址/end：0x" + String.format("%08x", p.loadBase) + " / 0x"
                        + String.format("%08x", p.loadEnd) + "\n");
            } else {
                w.write("- " + (out2.skipReason.isEmpty() ? "无可定位代码区" : out2.skipReason) + "\n");
            }
            w.write('\n');

            if (out2.graph != null) {
                FunctionSplitter.Result g = out2.graph;
                w.write("## 3 函数与调用图\n\n");
                w.write("- 函数数：" + g.size() + "\n");
                w.write("- 序言点：" + g.prologueCount + "；bl 目标新增入口：" + g.callTargetCount
                        + "；合成切片：" + g.syntheticCount + "\n");
                w.write("- 调用边：" + g.edges.size() + "；未解析 bl：" + g.unresolvedBl + "\n");
                long insn = 0L;
                int big = 0;
                for (FunctionSplitter.Fn f : g.fns) {
                    insn += f.insn;
                    if (f.insn > 5000) big++;
                }
                w.write("- 指令总数：" + insn + "（平均 " + (g.size() == 0 ? 0 : insn / g.size())
                        + " 条/函数；>5000 条的超大函数 " + big + " 个）\n\n");
            }

            if (out2.stats != null) {
                DecompExporter.Stats s = out2.stats;
                w.write("## 4 产物清单\n\n");
                w.write("| 类别 | 数量 |\n|---|---|\n");
                w.write("| 伪 C 分片 | " + count(s.files, "src/") + " |\n");
                w.write("| 汇编分片 | " + count(s.files, "asm_gnu/") + " |\n");
                w.write("| 函数 metadata | " + s.funcCount + " 行 |\n");
                w.write("| 非法指令（导出为 .word） | " + s.illegalCount + " |\n");
                w.write("| MMIO 常量引用 | " + s.mmioRefs + "（去重 " + s.mmioUnique + " 个地址） |\n\n");
                w.write("目录：`reconstructed/src`、`reconstructed/asm_gnu`、`reconstructed/meta`、"
                        + "`reconstructed/linker/s9.ld`\n\n");
                w.write("## 5 MMIO 热点（前 10）\n\n");
                List<java.util.Map.Entry<Long, Integer>> hot =
                        new ArrayList<java.util.Map.Entry<Long, Integer>>(s.mmio.entrySet());
                java.util.Collections.sort(hot, new java.util.Comparator<java.util.Map.Entry<Long, Integer>>() {
                    @Override
                    public int compare(java.util.Map.Entry<Long, Integer> a, java.util.Map.Entry<Long, Integer> b) {
                        int c = b.getValue() - a.getValue();
                        return c != 0 ? c : a.getKey().compareTo(b.getKey());
                    }
                });
                w.write("| 地址 | 命中 |\n|---|---|\n");
                int n = 0;
                for (java.util.Map.Entry<Long, Integer> e : hot) {
                    if (n++ >= 10) break;
                    w.write(String.format("| 0x%08x | %d |%n", e.getKey(), e.getValue()));
                }
                w.write('\n');
            }

            w.write("## 6 复现\n\n```\njava -jar boot.jar --module fuckdecomp --in <固件> --out <目录>\n```\n\n");
            w.write("> 伪 C 为「逐指令等价翻译」，保留地址与标签用于对照，不保证 recompile 后行为等价；"
                    + "汇编分片按 .arm/.global/.type 组织，可被 GNU as 直接汇编。\n");
        } finally {
            w.close();
        }
    }

    private static int count(List<String> files, String needle) {
        int n = 0;
        for (String f : files) {
            if (f.contains(needle)) n++;
        }
        return n;
    }
}
