package rockchip.mp4.firmware.tools.modules.rfw.rk26;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import rockchip.mp4.firmware.tools.api.HostRegistry;
import rockchip.mp4.firmware.tools.api.ProgressListener;
import rockchip.mp4.firmware.tools.api.ResourceSink;
import rockchip.mp4.firmware.tools.api.UnpackOptions;
import rockchip.mp4.firmware.tools.api.UnpackResult;

/**
 * RK26 一体化提取：槽表 → 逐块解密 → 文案 / 图片双通道 → manifest.json。
 *
 * <p>只做编排，不做像素解码（交 {@code ImageHost}），也不碰 WFKR 路径——
 * 调用方（{@code RfwModule}）先用 {@link Rk26LayoutDetector} 判类型再进来。</p>
 */
public final class Rk26Extract {

    /** 资源表列名（与 StringsTab 的表格对齐）。 */
    private static final String[] COLS = {Lang.t("rk26.csv.block"), Lang.t("rk26.csv.type"), Lang.t("rk26.csv.size"), Lang.t("rk26.csv.frames"), Lang.t("rk26.csv.offset"), Lang.t("rk26.csv.bytes"), Lang.t("rk26.csv.format"), Lang.t("rk26.csv.path")};

    private Rk26Extract() {
    }

    /**
     * 决定本次提取目标：命令行 &gt; 无界面 &gt; 弹窗（带记忆预勾选）。
     *
     * @return null 表示用户取消（调用方不得建输出目录）
     * @throws IllegalArgumentException 命令行取值非法（CLI 转退出码 2）
     */
    public static Rk26Targets resolve(UnpackOptions opt) {
        String cli = opt == null ? null : opt.rk26Targets;
        if (cli != null && !cli.trim().isEmpty()) return Rk26Targets.parse(cli);
        if (isHeadless()) return Rk26Targets.imagesOnly();
        return Rk26TargetDialog.resolve(Rk26Prefs.load());
    }

    static boolean isHeadless() {
        if ("true".equalsIgnoreCase(System.getProperty("java.awt.headless"))) return true;
        try {
            return java.awt.GraphicsEnvironment.isHeadless();
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * 执行提取。
     *
     * @param lay 已解析的槽表
     * @param t   目标；{@code null} 或两项都不勾时视为取消
     */
    public static UnpackResult run(File input, Rk26Format.Layout lay, Rk26Targets t,
                                   File outDir, ProgressListener pl, UnpackOptions opt, UnpackResult r)
            throws Exception {
        ProgressListener p = pl == null ? ProgressListener.NONE : pl;
        UnpackOptions o = opt == null ? UnpackOptions.defaults() : opt;
        r.moduleId = "fuckrfw";
        r.input = input;
        r.outDir = outDir;
        r.kind = "RK26";

        if (t == null || !t.any()) {
            r.cancelled = true;
            r.exitCode = 0;
            r.note(Lang.t("rk26.canceled"));
            return r;
        }
        if ((o.rk26Targets == null || o.rk26Targets.trim().isEmpty()) && isHeadless()) {
            r.note(Lang.t("rk26.headlessDefault"));
        }
        if (lay == null || lay.blocks.isEmpty()) {
            r.unknown = true;
            r.exitCode = 3;
            r.note(Lang.t("rk26.emptySlots"));
            return r;
        }

        if (!o.listOnly && !outDir.isDirectory() && !outDir.mkdirs()) {
            r.exitCode = 4;
            r.note(Lang.t("rk26.mkdirFail") + outDir);
            return r;
        }

        p.progress(5, Lang.t("rk26.loading") + lay.blocks.size() + Lang.t("rk26.blocksUnit"));
        List<Rk26Block> blocks = new ArrayList<Rk26Block>();
        int plainCnt = 0;
        boolean mixed = "VER5".equals(lay.version);
        for (int i = 0; i < lay.blocks.size(); i++) {
            Rk26Format.Slot s = lay.blocks.get(i);
            Rk26Block b = new Rk26Block(s).load(input, mixed);
            blocks.add(b);
            if (b.plain) plainCnt++;
            if (p.isCancelled()) {
                r.cancelled = true;
                r.note(Lang.t("rk26.aborted"));
                return r;
            }
            p.progress(5 + (i + 1) * 45 / Math.max(1, lay.blocks.size()), Lang.t("rk26.decrypting") + b.name());
        }
        r.encrypted = plainCnt < blocks.size();
        r.note(Lang.t("rk26.slotTable") + lay.raw.size() + Lang.t("rk26.dedup") + blocks.size() + Lang.t("rk26.plainLen") + plainCnt + Lang.t("rk26.blocksUnit"));

        if (o.listOnly) {
            Rk26ImageBridge.Shot dry = new Rk26ImageBridge.Shot();
            for (Rk26Block b : blocks) dry.rows.add(rowOf(b));
            fillEntries(r, dry, outDir);
            for (int i = 0; i < Math.min(24, blocks.size()); i++) r.note("  " + blocks.get(i));
            r.note(Lang.t("rk26.infoOnly"));
            p.progress(100, Lang.t("common.progress.done"));
            return r;
        }

        Rk26ImageBridge.Shot shot = null;
        int[] screen = null;
        if (t.image) {
            shot = Rk26ImageBridge.extract(blocks, outDir, p);
            r.pngCount = shot.pngCount;
            screen = shot.screen;
            r.note(Lang.t("rk26.imagesLabel") + shot.pngCount + Lang.t("rk26.pngHost") + shot.hostId + Lang.t("rock.ev.closeParen"));
            for (Rk26ImageBridge.Row row : shot.rows) {
                if (!"raw".equals(row.type) && row.width > 0) {
                    r.note("  " + row.block + " → " + row.type + " " + row.width + "x" + row.height
                            + (row.frames > 1 ? " n=" + row.frames : ""));
                }
            }
            for (String w : shot.warnings) r.note(w);
        }

        if (!t.image) screen = Rk26ImageBridge.classifyOnly(blocks);

        Rk26TextExtractor.Result txt = null;
        if (t.text) {
            txt = Rk26TextExtractor.extract(blocks, outDir, p);
            r.note(Lang.t("rk26.textLabel") + txt.textBlocks + Lang.t("rk26.blocksSlash") + txt.strings + Lang.t("rk26.textEntries"));
            for (String w : txt.warnings) r.note(w);
        }

        File manifest = new File(outDir, "manifest.json");
        writeManifest(manifest, input, lay, t, shot, screen, txt, blocks, r);
        r.fileCount = count(outDir);
        r.note(Lang.t("rk26.manifestLine"));

        if (shot != null) {
            fillEntries(r, shot, outDir);
            pushResourceTable(input, shot);
        }

        p.progress(100, Lang.t("common.progress.done"));
        return r;
    }

    private static Rk26ImageBridge.Row rowOf(Rk26Block b) {
        Rk26ImageBridge.Row row = new Rk26ImageBridge.Row();
        row.block = b.name();
        row.type = Rk26ImageBridge.typeName(b.type);
        row.typeKey = b.type;
        row.width = b.width;
        row.height = b.height;
        row.frames = "frame".equals(b.type) ? b.count : 0;
        row.offset = b.offset;
        row.bytes = b.size;
        row.format = b.format;
        row.path = b.relPath();
        return row;
    }

    private static void fillEntries(UnpackResult r, Rk26ImageBridge.Shot shot, File outDir) {
        for (Rk26ImageBridge.Row row : shot.rows) {
            if (row.width <= 0) continue;
            if ("frame".equals(row.typeKey)) {
                r.entries.add(new UnpackResult.Entry(row.block, row.path + "/", row.width, row.height, 16, -1,
                        row.bytes));
            } else if ("bitmap".equals(row.typeKey)) {
                r.entries.add(new UnpackResult.Entry(row.block, row.path, row.width, row.height, 16, -1,
                        new File(outDir, row.path).length()));
            } else if ("font".equals(row.typeKey)) {
                r.entries.add(new UnpackResult.Entry(row.block, row.path, row.width, row.height, 1, -1,
                        new File(outDir, row.path).length()));
            }
        }
    }

    private static void pushResourceTable(File input, Rk26ImageBridge.Shot shot) {
        ResourceSink sink = HostRegistry.resourceSink();
        if (sink == null) return;
        List<Object[]> rows = new ArrayList<Object[]>();
        for (Rk26ImageBridge.Row row : shot.rows) {
            rows.add(new Object[]{
                    row.block, row.type,
                    row.width > 0 ? row.width + "x" + row.height : "-",
                    row.frames > 1 ? row.frames : ("bitmap".equals(row.typeKey) ? 1 : "-"),
                    "0x" + Long.toHexString(row.offset),
                    String.valueOf(row.bytes),
                    row.format, row.path
            });
        }
        try {
            sink.attachResourceTable(Lang.t("rk26.manifestTitle") + input.getName(), COLS, rows);
        } catch (RuntimeException e) {
            // 面板未就绪时不影响导出
        }
    }

    private static int count(File dir) {
        int n = 0;
        File[] fs = dir.listFiles();
        if (fs == null) return 0;
        for (File f : fs) n += f.isDirectory() ? count(f) : 1;
        return n;
    }

    private static void writeManifest(File f, File input, Rk26Format.Layout lay, Rk26Targets t,
                                      Rk26ImageBridge.Shot shot, int[] screen, Rk26TextExtractor.Result txt,
                                      List<Rk26Block> blocks, UnpackResult r) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"tool\": \"sbrkcp/rk26\",\n");
        sb.append("  \"version\": \"0.0.5\",\n");
        sb.append("  \"input\": \"").append(esc(input.getAbsolutePath())).append("\",\n");
        sb.append("  \"file_size\": ").append(lay.fileSize).append(",\n");
        sb.append("  \"targets\": {\"text\": ").append(t.text).append(", \"image\": ").append(t.image).append("},\n");
        sb.append("  \"rk26_version\": \"").append(esc(lay.version)).append("\",\n");
        if (screen != null) {
            sb.append("  \"screen\": [").append(screen[0]).append(", ").append(screen[1])
                    .append("], \"frame_bytes\": ").append(screen[0] * screen[1] * 2).append(",\n");
        } else {
            sb.append("  \"screen\": null,\n");
        }
        sb.append("  \"layout\": {\"level\": \"").append(lay.level).append("\", \"magic\": \"")
                .append(esc(lay.magic)).append("\", \"table_base\": ").append(lay.tableBase)
                .append(", \"slots\": ").append(lay.blocks.size())
                .append(", \"tail_gap\": ").append(lay.tailGap)
                .append(", \"closure\": ").append(lay.closure).append("},\n");
        sb.append("  \"cipher\": {\"kind\": \"xor512\", \"period\": ").append(Rk26Crypto.PERIOD)
                .append(", \"plain_zero_rate\": ").append(Rk26Crypto.PLAIN_ZERO_RATE).append("},\n");
        sb.append("  \"blocks\": [\n");
        for (int i = 0; i < blocks.size(); i++) {
            Rk26Block b = blocks.get(i);
            sb.append("    {\"idx\": ").append(b.idx)
                    .append(", \"offset\": ").append(b.offset)
                    .append(", \"size\": ").append(b.size)
                    .append(", \"plain\": ").append(b.plain)
                    .append(", \"zero_raw\": ").append(fmt(b.zeroRaw))
                    .append(", \"zero_out\": ").append(fmt(b.zeroOut))
                    .append(", \"type\": \"").append(b.type).append("\"")
                    .append(", \"w\": ").append(b.width).append(", \"h\": ").append(b.height)
                    .append(", \"frames\": ").append(b.count)
                    .append(", \"format\": \"").append(esc(b.format)).append("\"")
                    .append(", \"path\": \"").append(esc(b.relPath())).append("\"}");
            sb.append(i + 1 < blocks.size() ? ",\n" : "\n");
        }
        sb.append("  ],\n");
        sb.append("  \"text\": ");
        if (txt == null) sb.append("null,\n");
        else sb.append("{\"blocks\": ").append(txt.textBlocks).append(", \"strings\": ").append(txt.strings)
                .append(", \"dir\": \"text\"},\n");
        sb.append("  \"images\": ");
        if (shot == null) sb.append("null\n");
        else sb.append("{\"host\": \"").append(esc(shot.hostId)).append("\", \"png\": ")
                .append(shot.pngCount).append("}\n");
        sb.append("}\n");
        Writer w = new OutputStreamWriter(new FileOutputStream(f), "UTF-8");
        try {
            w.write(sb.toString());
        } finally {
            w.close();
        }
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.US, "%.4f", v);
    }

    private static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c == '\n') b.append("\\n");
            else if (c == '\r') b.append("\\r");
            else if (c == '\t') b.append("\\t");
            else b.append(c);
        }
        return b.toString();
    }
}
