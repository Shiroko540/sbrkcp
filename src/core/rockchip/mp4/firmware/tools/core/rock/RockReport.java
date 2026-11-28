package rockchip.mp4.firmware.tools.core.rock;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

/** 目录表、分区地图、探测凭证、点阵 / 像素预览的落盘。 */
public final class RockReport {

    private RockReport() {
    }

    /** 输出目录表 CSV。 */
    public static void writeTable(File out, RockTable t, RockAnalyzer.Ctx c) throws IOException {
        PrintWriter w = writer(new File(out, "rock_table.csv"));
        try {
            w.println("index,rec_offset,type,data_offset,size,end,flag,entropy,zero_ratio,printable,repeat512,category,evidence");
            for (RockTable.Entry e : t.entries) {
                w.println(e.index + "," + RockTable.hex(e.recOffset)
                        + "," + e.type + "," + RockTable.hex(e.offset)
                        + "," + e.size + "," + RockTable.hex(e.offset + e.size)
                        + "," + RockTable.hex(e.flag)
                        + "," + RockAnalyzer.fmt(e.entropy)
                        + "," + RockAnalyzer.fmt(e.zeroRatio)
                        + "," + RockAnalyzer.fmt(e.printable)
                        + "," + RockAnalyzer.fmt(e.repeat512)
                        + "," + q(e.category) + "," + q(e.evidence));
            }
        } finally {
            w.close();
        }
    }

    /** 分区地图 Markdown。 */
    public static void writeMap(File out, File src, RockTable t, RockAnalyzer.Ctx c) throws IOException {
        PrintWriter w = writer(new File(out, "rock_partition.md"));
        try {
            w.println(Lang.t("report.map.title", src.getName()));
            w.println();
            w.println(Lang.t("report.tbl.item"));
            w.println("| --- | --- |");
            w.println(Lang.t("report.tbl.filesize", t.fileLen, RockTable.hex(t.fileLen)));
            w.println(Lang.t("report.tbl.sign", t.signature));
            w.println(Lang.t("report.tbl.version", t.version));
            w.println(Lang.t("report.tbl.tablestart", RockTable.hex(t.tableOffset)));
            w.println(Lang.t("report.tbl.entries", t.entryCount));
            int filled = 0;
            for (RockTable.Entry e : t.entries) {
                if (!e.isEmpty()) {
                    filled++;
                }
            }
            w.println(Lang.t("report.tbl.valid", filled));
            w.println();
            w.println(Lang.t("report.tbl.head"));
            w.println("| --- | --- | --- | --- | --- | --- | --- |");
            for (RockTable.Entry e : t.entries) {
                if (e.isEmpty()) {
                    continue;
                }
                w.println("| " + e.index + " | " + RockTable.hex(e.offset) + " | " + e.size
                        + " | " + RockTable.hex(e.offset + e.size)
                        + " | " + RockAnalyzer.fmt(e.entropy)
                        + " | " + Lang.t("cat." + e.category) + " | " + e.evidence.replace("|", "/") + " |");
            }
        } finally {
            w.close();
        }
    }

    /** 探测凭证 report.txt。 */
    public static void writeReport(File out, File src, RockTable t, RockAnalyzer.Ctx c,
                                   List<String> warnings, long elapsedMs) throws IOException {
        PrintWriter w = writer(new File(out, "rock_report.txt"));
        try {
            w.println(Lang.t("report.title"));
            w.println("file      : " + src.getAbsolutePath());
            w.println("size      : " + t.fileLen + " B (" + RockTable.hex(t.fileLen) + ")");
            w.println("signature : " + (t.signature.isEmpty() ? Lang.t("report.miss") : t.signature));
            w.println("version   : " + t.version);
            w.println(Lang.t("report.table.line", RockTable.hex(t.tableOffset), t.entryCount));
            w.println("elapsed   : " + elapsedMs + " ms");
            w.println();
            w.println(Lang.t("report.sec.tableBasis"));
            w.println(Lang.t("report.basis.l1"));
            w.println(Lang.t("report.basis.l2", RockTable.hex(t.tableOffset),
                    RockTable.hex(t.tableOffset + (long) t.entryCount * 16)));
            for (String n : t.notes) {
                w.println("  · " + n);
            }
            w.println();
            w.println(Lang.t("report.sec.boundary"));
            if (warnings.isEmpty()) {
                w.println(Lang.t("report.boundary.ok"));
            } else {
                for (String s : warnings) {
                    w.println("  ! " + s);
                }
            }
            w.println();
            Map<String, Integer> cat = new LinkedHashMap<String, Integer>();
            for (RockTable.Entry e : t.entries) {
                if (e.isEmpty()) {
                    continue;
                }
                Integer v = cat.get(e.category);
                cat.put(e.category, Integer.valueOf(v == null ? 1 : v.intValue() + 1));
            }
            w.println(Lang.t("report.sec.cat"));
            for (Map.Entry<String, Integer> en : cat.entrySet()) {
                w.println("  " + Lang.t("cat." + en.getKey()) + " : " + en.getValue());
            }
            w.println();
            w.println(Lang.t("report.sec.font"));
            if (c.fonts.isEmpty()) {
                w.println("  " + Lang.t("report.miss"));
            } else {
                for (RockAnalyzer.FontHit h : c.fonts) {
                    w.println(Lang.t("report.font.line", h.entryIndex, RockTable.hex(h.offset),
                            h.glyphBytes, h.glyphCount, h.glyphW, h.glyphH,
                            RockAnalyzer.fmt(h.density), RockAnalyzer.fmt(h.hamming)));
                }
            }
            w.println();
            w.println(Lang.t("report.sec.pixel"));
            if (c.pixels.isEmpty()) {
                w.println("  " + Lang.t("report.miss"));
            } else {
                for (RockAnalyzer.PixelHit h : c.pixels) {
                    w.println(Lang.t("report.pixel.line", h.entryIndex, RockTable.hex(h.offset),
                            h.rowBytes, h.width, h.layout, RockAnalyzer.fmt(h.rowDiff))
                            + (h.tilePeriod > 0 ? Lang.t("report.pixel.tile", h.tilePeriod)
                                    : Lang.t("report.pixel.mid", RockAnalyzer.fmt(h.globalDiff))));
                }
            }
            w.println();
            w.println(Lang.t("report.sec.index"));
            if (c.indexes.isEmpty()) {
                w.println("  " + Lang.t("report.miss"));
            } else {
                for (RockAnalyzer.IndexHit h : c.indexes) {
                    w.println(Lang.t("report.index.line", h.entryIndex, RockTable.hex(h.offset),
                            h.step, h.count, h.first, h.last));
                }
            }
            w.println();
            w.println(Lang.t("report.sec.cluster"));
            if (c.clusters.isEmpty()) {
                w.println("  " + Lang.t("report.miss"));
            } else {
                for (RockAnalyzer.BlockCluster b : c.clusters) {
                    w.println(Lang.t("report.cluster.line", b.entryIndex, b.blockCount, b.blockSize,
                            b.template, RockAnalyzer.fmt(b.stableRatio)));
                }
            }
            w.println();
            w.println(Lang.t("report.sec.trial"));
            int hits = 0;
            int keys = 0;
            Map<String, Integer> algCount = new LinkedHashMap<String, Integer>();
            for (RockAnalyzer.TrialLog tl : c.trials) {
                Integer v = algCount.get(tl.algorithm);
                algCount.put(tl.algorithm, Integer.valueOf(v == null ? 1 : v.intValue() + 1));
                if (tl.hit) {
                    hits++;
                }
            }
            if (!c.trials.isEmpty()) {
                keys = c.trials.size() / Math.max(1, algCount.size());
            }
            w.println(Lang.t("report.trial.sum", c.trials.size(), algCount.size(), keys, hits));
            for (Map.Entry<String, Integer> en : algCount.entrySet()) {
                w.println("    · " + en.getKey() + " × " + en.getValue());
            }
            if (hits == 0) {
                w.println(Lang.t("report.trial.concl1"));
                w.println(Lang.t("report.trial.concl2"));
            }
            w.println();
            w.println(Lang.t("report.sec.texts"));
            w.println(Lang.t("report.texts.sum", c.texts.size()));
            w.println();
            w.println(Lang.t("report.sec.artifacts"));
            w.println(Lang.t("report.art.table"));
            w.println(Lang.t("report.art.map"));
            w.println(Lang.t("report.art.blocks"));
            w.println(Lang.t("report.art.texts"));
            w.println(Lang.t("report.art.prev"));
        } finally {
            w.close();
        }
    }

    /** 块头聚类 CSV。 */
    public static void writeBlocks(File out, RockAnalyzer.Ctx c) throws IOException {
        PrintWriter w = writer(new File(out, "rock_blocks.csv"));
        try {
            w.println("entry,block_size,block_count,template,stable_ratio");
            for (RockAnalyzer.BlockCluster b : c.clusters) {
                w.println(b.entryIndex + "," + b.blockSize + "," + b.blockCount + ","
                        + q(b.template) + "," + RockAnalyzer.fmt(b.stableRatio));
            }
        } finally {
            w.close();
        }
    }

    /** 明文串 CSV。 */
    public static void writeTexts(File out, RockAnalyzer.Ctx c) throws IOException {
        PrintWriter w = writer(new File(out, "rock_texts.csv"));
        try {
            w.println("entry,offset,encoding,text");
            for (RockAnalyzer.TextHit h : c.texts) {
                w.println(h.entryIndex + "," + RockTable.hex(h.offset) + "," + h.encoding + "," + q(h.text));
            }
        } finally {
            w.close();
        }
    }

    /** 字库切片 PNG。 */
    public static List<File> writeFontPng(File out, byte[] d, RockAnalyzer.Ctx c) throws IOException {
        List<File> files = new ArrayList<File>();
        int seq = 0;
        for (RockAnalyzer.FontHit h : c.fonts) {
            int gb = h.glyphBytes;
            int bits = gb * 8;
            int wpx = (int) Math.round(Math.sqrt(bits));
            wpx = Math.max(8, (wpx / 8) * 8);
            int hpx = bits / wpx;
            int cols = 16;
            int rows = (int) Math.ceil(Math.min(h.glyphCount, 256) / (double) cols);
            int scale = 2;
            int cw = (wpx + 1) * scale;
            int ch = (hpx + 1) * scale;
            BufferedImage img = new BufferedImage(cols * cw + 1, rows * ch + 1, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < img.getHeight(); y++) {
                for (int x = 0; x < img.getWidth(); x++) {
                    img.setRGB(x, y, 0x202020);
                }
            }
            int show = Math.min(h.glyphCount, 256);
            for (int g = 0; g < show; g++) {
                int cx = (g % cols) * cw + 1;
                int cy = (g / cols) * ch + 1;
                long base = h.offset + (long) g * gb;
                for (int y = 0; y < hpx; y++) {
                    for (int x = 0; x < wpx; x++) {
                        int bitIndex = y * wpx + x;
                        int byteIndex = bitIndex / 8;
                        int bit = 7 - (bitIndex % 8);
                        if (base + byteIndex >= d.length) {
                            continue;
                        }
                        boolean on = ((d[(int) base + byteIndex] >> bit) & 1) != 0;
                        int rgb = on ? 0xF0F0F0 : 0x101010;
                        for (int dy = 0; dy < scale; dy++) {
                            for (int dx = 0; dx < scale; dx++) {
                                int px = cx + x * scale + dx;
                                int py = cy + y * scale + dy;
                                if (px < img.getWidth() && py < img.getHeight()) {
                                    img.setRGB(px, py, rgb);
                                }
                            }
                        }
                    }
                }
            }
            File f = new File(out, "rock_font_" + seq + "_" + wpx + "x" + hpx + ".png");
            ImageIO.write(img, "png", f);
            files.add(f);
            seq++;
        }
        return files;
    }

    /** 像素区预览 PNG（RGB565LE）。 */
    public static List<File> writePixelPng(File out, byte[] d, RockAnalyzer.Ctx c) throws IOException {
        List<File> files = new ArrayList<File>();
        int seq = 0;
        for (RockAnalyzer.PixelHit h : c.pixels) {
            int w = h.width;
            int rowBytes = h.rowBytes;
            if (w <= 0 || rowBytes <= 0) {
                continue;
            }
            int maxRows = 512;
            int rows = (int) Math.min(h.size / rowBytes, maxRows);
            if (rows <= 0) {
                continue;
            }
            BufferedImage img = new BufferedImage(w, rows, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < rows; y++) {
                for (int x = 0; x < w; x++) {
                    long p = h.offset + (long) y * rowBytes + x * 2L;
                    if (p + 1 >= d.length) {
                        continue;
                    }
                    int v = (d[(int) p] & 0xff) | ((d[(int) p + 1] & 0xff) << 8);
                    int r = (v >> 11) & 0x1f;
                    int g = (v >> 5) & 0x3f;
                    int b = v & 0x1f;
                    int rgb = ((r * 255 / 31) << 16) | ((g * 255 / 63) << 8) | (b * 255 / 31);
                    img.setRGB(x, y, rgb);
                }
            }
            File f = new File(out, "rock_pixel_" + seq + "_" + w + "x" + rows + ".png");
            ImageIO.write(img, "png", f);
            files.add(f);
            seq++;
        }
        return files;
    }

    private static PrintWriter writer(File f) throws IOException {
        return new PrintWriter(new OutputStreamWriter(new FileOutputStream(f), "UTF-8"));
    }

    private static String q(String s) {
        if (s == null) {
            return "";
        }
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
}
