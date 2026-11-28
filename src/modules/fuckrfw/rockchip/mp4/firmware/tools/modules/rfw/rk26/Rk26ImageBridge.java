package rockchip.mp4.firmware.tools.modules.rfw.rk26;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import rockchip.mp4.firmware.tools.api.BlockJob;
import rockchip.mp4.firmware.tools.api.HostRegistry;
import rockchip.mp4.firmware.tools.api.ImageHost;
import rockchip.mp4.firmware.tools.api.ProgressListener;

/**
 * 图片交接：fuckrfw 只负责"切块 + 解密 + 分类"，像素解码交给 {@link ImageHost}。
 *
 * <p>主路径走图片模块（fuckbmp0 实现 ImageHost 并注册）；图片模块不在时
 * {@link HostRegistry} 自动回落到 core 内置实现，所以删掉 other/fuckbmp0.jar 仍能出图。</p>
 */
public final class Rk26ImageBridge {

    private Rk26ImageBridge() {
    }

    /** 资源表一行（表格数据源）。 */
    public static final class Row {
        public String block;
        /** 显示名（随语言变化）。 */
        public String type;
        /** 内部标识：frame / bitmap / font / raw，用于逻辑判断。 */
        public String typeKey;
        public int width;
        public int height;
        public int frames;
        public long offset;
        public long bytes;
        public String format;
        public String path;
        public String note = "";
    }

    /** 提取结果。 */
    public static final class Shot {
        public final List<Row> rows = new ArrayList<Row>();
        public int pngCount;
        public String hostId = "-";
        /** 整机屏参 [w, h]；null 表示未探到。 */
        public int[] screen;
        public final List<String> warnings = new ArrayList<String>();
    }

    /**
     * 分类 + 出图。
     *
     * @param blocks 已解密载入的块
     */
    public static Shot extract(List<Rk26Block> blocks, File outDir, ProgressListener pl) throws Exception {
        Shot shot = new Shot();
        if (blocks == null || blocks.isEmpty()) return shot;

        int[] screen = classifyOnly(blocks);
        shot.screen = screen;

        List<BlockJob> jobs = new ArrayList<BlockJob>();
        for (Rk26Block b : blocks) {
            if (b.data == null || b.data.length == 0) continue;
            jobs.add(b.toJob());
        }
        ImageHost host = HostRegistry.imageHost();
        if (host == null) {
            shot.warnings.add(Lang.t("rk26.noHost"));
            return shot;
        }
        shot.hostId = host.id();
        if (pl != null) pl.progress(55, Lang.t("rk26.imagesOut") + jobs.size() + Lang.t("rk26.blocksOpen") + host.id() + Lang.t("rock.ev.closeParen"));
        shot.pngCount = host.importBlocks(jobs, outDir, pl);

        for (Rk26Block b : blocks) {
            Row r = new Row();
            r.block = b.name();
            r.type = typeName(b.type);
            r.typeKey = b.type;
            r.width = b.width;
            r.height = b.height;
            r.frames = "frame".equals(b.type) ? b.count : 0;
            r.offset = b.offset;
            r.bytes = b.size;
            r.format = b.format;
            r.path = b.relPath();
            r.note = b.note;
            shot.rows.add(r);
            if ("raw".equals(b.type) && b.size >= 4096) {
                shot.warnings.add(b.name() + Lang.t("rk26.unrecognized") + b.size + Lang.t("rk26.savedRaw"));
            }
            if (("bitmap".equals(b.type) || "frame".equals(b.type)) && b.width <= 0) {
                b.type = "raw";
                shot.warnings.add(b.name() + Lang.t("rk26.noScreen"));
            }
        }
        return shot;
    }

    /**
     * 只做分类（探屏参 + 逐块定类型），不落任何文件。
     *
     * <p>只勾「提取文案」时也要先分类：否则帧/字库块会被当成 raw 参与文案扫描，
     * 扫出几万条像素噪声（实测 3.8 万条 vs 正确 3.8 千条）。</p>
     */
    public static int[] classifyOnly(List<Rk26Block> blocks) {
        if (blocks == null || blocks.isEmpty()) return null;
        int[] screen = detectScreen(blocks);
        for (Rk26Block b : blocks) classify(b, screen);
        return screen;
    }

    /** 类型中文名（表格列）。 */
    public static String typeName(String type) {
        if ("frame".equals(type)) return Lang.t("rk26.frameSeq");
        if ("bitmap".equals(type)) return Lang.t("rk26.bitmap");
        if ("font".equals(type)) return Lang.t("rk26.fontLib");
        return "raw";
    }

    /** 已知屏参白名单（任务书 §5.3：220×176 / 320×240 / 176×132 等常见整屏）。 */
    static final int[][] KNOWN_SCREENS = {
        {220, 176}, {320, 240}, {176, 132}, {240, 320}, {176, 220}
    };

    /** 帧序列相似度阈值（实测真屏参 0.83~0.91，错屏参 <0.25）。 */
    static final double FRAME_SIM = 0.75;

    /**
     * 从全部块里挑"帧数最多且相似度达标"的整屏帧序列块，作为整机屏参。
     * 返回 null 表示探不到。
     */
    static int[] detectScreen(List<Rk26Block> blocks) {
        int[] best = null;
        double bestScore = -1;
        for (Rk26Block b : blocks) {
            byte[] d = b.data;
            if (d == null || d.length < 3 * KNOWN_SCREENS[0][0] * KNOWN_SCREENS[0][1]) continue;
            for (int[] s : KNOWN_SCREENS) {
                int fb = s[0] * s[1] * 2;
                int n = d.length / fb;
                if (n < 3 || n > 400) continue;
                if (d.length - n * fb > fb * 8L / 10L) continue;
                double sim = Rk26Probe.similarity(d, s[0], s[1], n);
                if (sim < FRAME_SIM) continue;
                double score = n * sim;   // 帧数优先，避免被小块偶然命中抢走
                if (score > bestScore) {
                    bestScore = score;
                    best = s;
                }
            }
        }
        return best;
    }

    private static void classify(Rk26Block b, int[] screen) {
        byte[] d = b.data;
        if (d == null || d.length < 1024) {
            b.type = "raw";
            b.format = "raw";
            return;
        }
        // 字库优先：16×16 字模 32B/字形，空字形多、墨迹占比低（帧数据零率恒为 0，不会撞上）
        int fontOff = fontOffset(d);
        if (fontOff >= 0) {
            b.type = "font";
            b.width = 16;
            b.height = 16;
            b.count = (d.length - fontOff) / 32;
            b.bpp = 1;
            b.format = "1bpp";
            b.note = fontOff > 0 ? (Lang.t("rk26.header") + fontOff + "B") : "";
            return;
        }
        // 空白 / 文本类块（全零或近零）不宜当图像，直接落 raw，避免出错乱 PNG
        if (b.zeroOut >= 0.30) {
            b.type = "raw";
            b.format = "raw";
            return;
        }
        // 帧序列：用整机屏参 + 余量 ≤ 0.8 帧长（尾隙 46634/77440 = 0.60）
        if (screen != null) {
            int fb = screen[0] * screen[1] * 2;
            int n = d.length / fb;
            int rest = d.length - n * fb;
            if (n >= 3 && rest <= fb * 8L / 10L) {
                double sim = Rk26Probe.similarity(d, screen[0], screen[1], n);
                if (sim >= FRAME_SIM) {
                    b.type = "frame";
                    b.width = screen[0];
                    b.height = screen[1];
                    b.count = n;
                    b.bpp = 16;
                    b.format = "RGB565-BE";
                    b.note = String.format("sim=%.3f", sim);
                    return;
                }
            }
        }
        if (screen != null && d.length == screen[0] * screen[1] * 2) {
            b.type = "bitmap";
            b.width = screen[0];
            b.height = screen[1];
            b.count = 1;
            b.bpp = 16;
            b.format = "RGB565-BE";
            return;
        }
        int[] fit = fitSingle(d.length);
        if (fit != null) {
            b.type = "bitmap";
            b.width = fit[0];
            b.height = fit[1];
            b.count = 1;
            b.bpp = 16;
            b.format = "RGB565-BE";
            return;
        }
        b.type = "raw";
        b.format = "raw";
    }

    /**
     * 单帧位图：只认白名单屏参的严格整屏（len == w*h*2）。
     * 宁可落 raw，也不按猜测尺寸出错乱 PNG。
     */
    static int[] fitSingle(long len) {
        for (int[] s : KNOWN_SCREENS) {
            if ((long) s[0] * s[1] * 2 == len) return new int[]{s[0], s[1]};
        }
        return null;
    }

    /**
     * 字库启发式：16×16 字模 = 32B/字形，笔画稀疏 → 空字形多、高墨迹单元极少。
     * 实测字库块空单元 78%~89%、高墨迹 ≤13%；整屏帧数据空单元 0%、高墨迹 ≥67%。
     */
    static boolean looksFont(byte[] d, long size) {
        if (size % 32 != 0 || size < 131072 || size > 32L * 70000) return false;
        int units = (int) (size / 32);
        int sample = Math.min(units, 512);
        int zero = 0;
        int high = 0;
        int inkSum = 0;
        for (int i = 0; i < sample; i++) {
            int ink = 0;
            int base = i * 32;
            for (int k = 0; k < 32; k++) ink += Integer.bitCount(d[base + k] & 0xFF);
            inkSum += ink;
            if (ink == 0) zero++;
            if (ink > 120) high++;
        }
        if (sample == 0) return false;
        return zero * 100 / sample >= 25 && high * 100 / sample <= 30 && inkSum / sample <= 40;
    }

    /**
     * 找字库定长头：偏移 0..32 内任意一处让剩余字节能被 32 整除且符合字模特征即返回该偏移。
     * VER5 的 blk61 带 18 字节头，VER1/VER2 无头。
     */
    static int fontOffset(byte[] d) {
        int len = d.length;
        if (len < 131072) return -1;
        for (int off = 0; off <= 32; off++) {
            long body = len - off;
            if (body < 131072 || body % 32 != 0) continue;
            if (looksFont(sliceFrom(d, off), body)) return off;
        }
        return -1;
    }

    private static byte[] sliceFrom(byte[] d, int off) {
        if (off == 0) return d;
        byte[] r = new byte[d.length - off];
        System.arraycopy(d, off, r, 0, r.length);
        return r;
    }
}
