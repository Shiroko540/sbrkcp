package rockchip.mp4.firmware.tools.core.image;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import rockchip.mp4.firmware.tools.api.BlockJob;
import rockchip.mp4.firmware.tools.api.ImageHost;
import rockchip.mp4.firmware.tools.api.ProgressListener;

/**
 * core 内置图像宿主：RGB565 / 8bpp 索引 / 1bpp 字模解码 + PNG 落盘。
 * 图片模块（fuckbmp0）存在时它只是兜底；被删掉时容器模块仍能出图。
 */
public class DefaultImageHost implements ImageHost {

    /** 单块最多导出的帧数，防止误判成帧序列时写出上万张。 */
    protected int maxFrames = 400;

    /**
     * 抖动像素修复开关：默认关闭，显式 -Dfuckrfw.dither.fix=true 才启用。
     *
     * <p>2026-11-08 出图崩坏事故整改项：DitherFix.fix 内部也用同一键做闸门，两处必须同语义。
     * 此前这里默认 true、DitherFix 默认 false，导致 isDitherFix() 报"已启用"而实际一帧都没修，
     * 统计值与真实行为脱节。</p>
     */
    private static boolean ditherFix = Boolean.getBoolean("fuckrfw.dither.fix");

    /** 本次运行被判定为抖动并做了纠错的帧数。 */
    private static int ditherFixedCount;

    public static boolean isDitherFix() {
        return ditherFix;
    }

    public static void setDitherFix(boolean on) {
        ditherFix = on;
    }

    public static int ditherFixedCount() {
        return ditherFixedCount;
    }

    public static void resetDitherFixedCount() {
        ditherFixedCount = 0;
    }

    /** 抖动帧纠错（局部生效，非抖动帧原样返回）。 */
    protected int[] applyDitherFix(int[] px, int w, int h) {
        if (!ditherFix || px == null) return px;
        // 旧逻辑先判 2x2 高频强度，导致低频色阶断层（strength 仅 1.94）被直接放过；
        // 现由 DitherFix.fix 内部用 3x3 极差保护 + 条件均值处理，不再设高频门槛。
        int[] fixed = DitherFix.fix(px, w, h);
        if (fixed != px) ditherFixedCount++;
        return fixed;
    }

    @Override
    public String id() {
        return "core";
    }

    @Override
    public int importBlocks(List<BlockJob> jobs, File outDir, ProgressListener pl) throws Exception {
        int pngs = 0;
        if (jobs == null) return 0;
        for (int i = 0; i < jobs.size(); i++) {
            BlockJob j = jobs.get(i);
            if (j == null || j.data == null) continue;
            if (pl != null && pl.isCancelled()) break;
            pngs += importOne(j, outDir, pl);
            if (pl != null) pl.progress(Math.min(99, 50 + (i + 1) * 45 / Math.max(1, jobs.size())), Lang.t("word.images") + " " + (i + 1) + "/" + jobs.size());
        }
        return pngs;
    }

    protected int importOne(BlockJob j, File outDir, ProgressListener pl) throws Exception {
        if (j.kind == BlockJob.Kind.RAW) {
            File d = new File(outDir, "raw");
            mkdirs(d);
            writeBytes(new File(d, j.name + ".bin"), j.data);
            return 0;
        }
        if (j.kind == BlockJob.Kind.FONT) {
            // 字库只留原始字节（供文案 / 字模二次处理），不导图集，避免误判时产生脏图
            File d = new File(outDir, "raw");
            mkdirs(d);
            writeBytes(new File(d, j.name + ".bin"), j.data);
            return 0;
        }
        if (j.kind == BlockJob.Kind.BITMAP) {
            File d = new File(outDir, "images");
            mkdirs(d);
            int[] px = pixels(j, 0);
            if (px == null || j.width <= 0 || j.height <= 0) return 0;
            px = applyDitherFix(px, j.width, j.height);
            BufferedImage img = toImage(px, j.width, j.height);
            ImageIO.write(img, "png", new File(d, j.name + "_" + j.width + "x" + j.height + ".png"));
            return 1;
        }
        // FRAME：每块一个子目录，便于「打开首帧 + 目录」
        File d = new File(new File(outDir, "frames"), j.name);
        mkdirs(d);
        int fb = j.frameBytes();
        if (fb <= 0) return 0;
        int n = Math.min(j.count, j.data.length / fb);
        n = Math.min(n, maxFrames);
        int wrote = 0;
        for (int f = 0; f < n; f++) {
            if (pl != null && pl.isCancelled()) break;
            int[] px = pixels(j, f * fb);
            if (px == null) continue;
            px = applyDitherFix(px, j.width, j.height);
            BufferedImage img = toImage(px, j.width, j.height);
            ImageIO.write(img, "png", new File(d, String.format("%s_f%03d_%dx%d.png", j.name, f, j.width, j.height)));
            wrote++;
        }
        return wrote;
    }

    /** 字模导出：整块拼一张图集（每行 sheetCols 个），避免几百个小文件。 */
    protected int exportFont(BlockJob j, File dir, ProgressListener pl) throws Exception {
        mkdirs(dir);
        int gw = j.width > 0 ? j.width : 16;
        int gh = j.height > 0 ? j.height : 16;
        int per = (j.rowBytes() * 8 / gw) * gh;   // 单个字模字节数
        if (per <= 0) return 0;
        int n = Math.min(j.count, j.data.length / per);
        if (n <= 0) return 0;
        int cols = 16;
        int rows = (n + cols - 1) / cols;
        int scale = 2;
        BufferedImage sheet = new BufferedImage(cols * gw * scale, rows * gh * scale, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = sheet.createGraphics();
        g.setColor(java.awt.Color.BLACK);
        g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
        g.setColor(java.awt.Color.WHITE);
        List<String> lines = new ArrayList<String>();
        lines.add("# font sheet " + j.name + " glyphs=" + n + " cell=" + gw + "x" + gh);
        for (int i = 0; i < n; i++) {
            int base = i * per;
            for (int y = 0; y < gh; y++) {
                for (int x = 0; x < gw; x++) {
                    int bit = (j.data[base + y * j.rowBytes() + (x >> 3)] >> (7 - (x & 7))) & 1;
                    if (bit == 0) continue;
                    int ox = (i % cols) * gw * scale + x * scale;
                    int oy = (i / cols) * gh * scale + y * scale;
                    g.fillRect(ox, oy, scale, scale);
                }
            }
        }
        g.dispose();
        ImageIO.write(sheet, "png", new File(dir, j.name + "_sheet.png"));
        writeBytes(new File(dir, j.name + "_sheet.txt"), join(lines).getBytes("UTF-8"));
        return 1;
    }

    /** 按 bpp 解出一帧像素（0xRRGGBB 数组）。 */
    protected int[] pixels(BlockJob j, int off) {
        int w = j.width;
        int h = j.height;
        if (w <= 0 || h <= 0) return null;
        int rowB = j.rowBytes();
        if (off + rowB * h > j.data.length) return null;
        int[] out = new int[w * h];
        if (j.bpp == 16) {
            for (int y = 0; y < h; y++) {
                int p = off + y * rowB;
                for (int x = 0; x < w; x++) {
                    int v = ((j.data[p] & 0xFF) << 8) | (j.data[p + 1] & 0xFF);   // 大端 RGB565
                    p += 2;
                    int r = ((v >> 11) & 0x1F) * 255 / 31;
                    int gg = ((v >> 5) & 0x3F) * 255 / 63;
                    int b = (v & 0x1F) * 255 / 31;
                    out[y * w + x] = (r << 16) | (gg << 8) | b;
                }
            }
        } else if (j.bpp == 24) {
            for (int y = 0; y < h; y++) {
                int p = off + y * rowB;
                for (int x = 0; x < w; x++) {
                    out[y * w + x] = ((j.data[p] & 0xFF) << 16) | ((j.data[p + 1] & 0xFF) << 8) | (j.data[p + 2] & 0xFF);
                    p += 3;
                }
            }
        } else {   // 8bpp / 1bpp 按索引或灰度
            for (int y = 0; y < h; y++) {
                int p = off + y * rowB;
                for (int x = 0; x < w; x++) {
                    int v;
                    if (j.bpp == 8) {
                        v = j.data[p + x] & 0xFF;
                        out[y * w + x] = (j.palette != null && v < j.palette.length) ? j.palette[v]
                                : ((v << 16) | (v << 8) | v);
                    } else {
                        v = (j.data[p + (x >> 3)] >> (7 - (x & 7))) & 1;
                        out[y * w + x] = v != 0 ? 0xFFFFFF : 0;
                    }
                }
            }
        }
        return out;
    }

    protected BufferedImage toImage(int[] px, int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, w, h, px, 0, w);
        return img;
    }

    protected static void mkdirs(File d) {
        if (!d.isDirectory()) d.mkdirs();
    }

    protected static void writeBytes(File f, byte[] b) throws Exception {
        java.io.FileOutputStream o = new java.io.FileOutputStream(f);
        try {
            o.write(b);
        } finally {
            o.close();
        }
    }

    protected static String join(List<String> ls) {
        StringBuilder sb = new StringBuilder();
        for (String s : ls) sb.append(s).append('\n');
        return sb.toString();
    }
}
