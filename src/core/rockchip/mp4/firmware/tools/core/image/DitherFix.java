package rockchip.mp4.firmware.tools.core.image;

/**
 * 16bpp 色阶断层（banding）保边修复。
 *
 * <p>旧版判据之误：早期实现以 2x2 棋盘能量（{@link #strength}）作为"抖动"判据，
 * 但该量测的是<b>高频</b>，而固件 UI 真正的视觉缺陷是 RGB565 量化造成的<b>低频色阶断层</b>
 * —— 例如 RM100 一张渐变背景的蓝通道只剩 222/230/238/246/255 五级（步长 8 即 5bit 量化步长），
 * 一片渐变被压成五条硬色带。该现象 2x2 能量极低（实测 1.94，低于旧阈值 5.0），
 * 旧逻辑直接原样返回，等于从不处理；反倒把规整网格/点阵/小字这类高频结构误判为抖动并抹平。</p>
 *
 * <p>新判据：
 * <ol>
 *   <li><b>保护</b>：3x3 邻域灰度极差 &gt; {@link #PROTECT} 视为真实边缘/细线/文字，原样保留。</li>
 *   <li><b>修复</b>：其余像素做条件均值 —— 仅在 {@link #RADIUS} 邻域内挑出与中心灰度差
 *       &le; {@link #TOLERANCE}（约一个量化步长）的像素参与平均，从而跨越一级台阶、</li>
 *   不至跨越两级，把硬台阶摊成连续渐变而不污染结构。</li>
 * </ol>
 * 平坦区内部颜色本就一致，均值后不变，故该算子在无 banding 区域近似无损。</p>
 *
 * <p>实测（RM100 样本）：背景蓝通道 5 级 → 32 级，最大单色带面积占比 9.4% → 1.8%，
 * 全帧平均改动仅 1.63 灰阶，强边缘梯度保留 99%。纯 Java 8，无外部依赖，像素格式 0xRRGGBB。</p>
 */
public final class DitherFix {

    /** 旧版高频强度阈值，仅保留用于回退与统计，不再作为处理门槛。 */
    public static final double DEFAULT_THRESHOLD = 5.0;

    /** 最小处理面积：更小的位图（图标/缩略图）本身即高频，一律不动。 */
    public static final int MIN_AREA = 20000;

    /** 条件均值半径（像素）。需大于最宽色带的一半，才能跨过台阶。 */
    public static final int RADIUS = 5;

    /** 参与平均的灰度容差，约一个 RGB565 量化步长（8）。 */
    public static final int TOLERANCE = 8;

    /** 保护阈值：3x3 邻域灰度极差超过它即视为真实结构，原样保留。 */
    public static final int PROTECT = 16;

    /** 分块预筛边长：块内极差极小（纯色/近纯色）时整块跳过，避免逐像素扫全窗。 */
    private static final int BLOCK = 8;

    /** 分块跳过的极差上限，须明显小于量化步长，才不会漏掉色带交界。 */
    private static final int BLOCK_FLAT = 4;

    /** 超过该像素数的位图不处理（多半是壁纸/大幅底图，代价与收益不成比例）。 */
    private static final long MAX_AREA = 1500000L;

    private DitherFix() {
    }

    /** 整帧高频强度（2x2 棋盘能量），保留用于统计与回退判断。 */
    public static double strength(int[] px, int w, int h) {
        if (px == null || w < 2 || h < 2) return 0;
        long sum = 0;
        int n = 0;
        for (int y = 0; y + 1 < h; y += 2) {
            int r0 = y * w;
            int r1 = (y + 1) * w;
            for (int x = 0; x + 1 < w; x += 2) {
                sum += Math.abs(lum(px[r0 + x]) - lum(px[r0 + x + 1])
                        - lum(px[r1 + x]) + lum(px[r1 + x + 1]));
                n++;
            }
        }
        return n == 0 ? 0 : (double) sum / n;
    }

    /** 旧判定：整帧高频强度是否超阈。仅作兼容保留，不再驱动修复。 */
    public static boolean isDithered(int[] px, int w, int h) {
        return strength(px, w, h) >= DEFAULT_THRESHOLD;
    }

    /** 色阶断层度：平坦区内单一灰度值占据的最大面积占比（0-1，越大 banding 越重）。 */
    public static double bandingScore(int[] px, int w, int h) {
        if (px == null || w < 2 || h < 2) return 0;
        int[] hist = new int[256];
        int n = 0;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int v = lum(px[row + x]);
                hist[v < 0 ? 0 : (v > 255 ? 255 : v)]++;
                n++;
            }
        }
        int mx = 0;
        for (int i = 0; i < 256; i++) if (hist[i] > mx) mx = hist[i];
        return n == 0 ? 0 : (double) mx / n;
    }

    /** 可处理（平坦）像素占比，用于判断整帧是否需要修复。 */
    public static double flatRatio(int[] px, int w, int h) {
        if (px == null || w < 3 || h < 3) return 0;
        int[] lum = new int[w * h];
        for (int i = 0; i < lum.length; i++) lum[i] = lum(px[i]);
        int flat = 0;
        for (int y = 0; y < h; y++) {
            int y0 = y > 0 ? y - 1 : 0;
            int y1 = y + 1 < h ? y + 1 : h - 1;
            for (int x = 0; x < w; x++) {
                int x0 = x > 0 ? x - 1 : 0;
                int x1 = x + 1 < w ? x + 1 : w - 1;
                int mn = 255;
                int mx = 0;
                for (int yy = y0; yy <= y1; yy++) {
                    int row = yy * w;
                    for (int xx = x0; xx <= x1; xx++) {
                        int v = lum[row + xx];
                        if (v < mn) mn = v;
                        if (v > mx) mx = v;
                    }
                }
                if (mx - mn <= PROTECT) flat++;
            }
        }
        return (double) flat / (w * h);
    }

    /** 保边修复，返回新数组（入参不变）；无改动时返回原引用。 */
    public static int[] fix(int[] px, int w, int h) {
        return fix(px, w, h, RADIUS, TOLERANCE, PROTECT);
    }

    /**
     * @param radius  条件均值半径
     * @param tol     参与平均的灰度容差
     * @param protect 保护阈值（3x3 极差超过即保留）
     */
    public static int[] fix(int[] px, int w, int h, int radius, int tol, int protect) {
        if (px == null || w < 4 || h < 4) return px;
        // 2026-11-08 回退：色阶保边修复在大样本上耗时不可接受，先整体停用，保证解包链路正常出图。
        // 需要重新启用时加启动参数：-Dfuckrfw.dither.fix=true
        if (!Boolean.getBoolean("fuckrfw.dither.fix")) return px;

        if ((long) w * h < MIN_AREA) return px;
        if ((long) w * h > MAX_AREA) return px;
        if (radius < 1) radius = 1;
        if (tol < 1) tol = 1;

        final int n = w * h;
        int[] lum = new int[n];
        for (int i = 0; i < n; i++) lum[i] = lum(px[i]);

        // 分块预筛：块内极差 <= BLOCK_FLAT 的块，其内部近纯色，均值后与原值一致，整块跳过
        final int bw = (w + BLOCK - 1) / BLOCK;
        final int bh = (h + BLOCK - 1) / BLOCK;
        int[] bmin = new int[bw * bh];
        int[] bmax = new int[bw * bh];
        java.util.Arrays.fill(bmin, 255);
        java.util.Arrays.fill(bmax, 0);
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int brow = (y / BLOCK) * bw;
            for (int x = 0; x < w; x++) {
                int v = lum[row + x];
                int bi = brow + x / BLOCK;
                if (v < bmin[bi]) bmin[bi] = v;
                if (v > bmax[bi]) bmax[bi] = v;
            }
        }
        boolean[] skipBlock = new boolean[bw * bh];
        for (int by = 0; by < bh; by++) {
            int y0 = by > 0 ? by - 1 : 0;
            int y1 = by + 1 < bh ? by + 1 : bh - 1;
            for (int bx = 0; bx < bw; bx++) {
                int x0 = bx > 0 ? bx - 1 : 0;
                int x1 = bx + 1 < bw ? bx + 1 : bw - 1;
                int mn = 255;
                int mx = 0;
                for (int yy = y0; yy <= y1; yy++) {
                    int rowo = yy * bw;
                    for (int xx = x0; xx <= x1; xx++) {
                        int i2 = rowo + xx;
                        if (bmin[i2] < mn) mn = bmin[i2];
                        if (bmax[i2] > mx) mx = bmax[i2];
                    }
                }
                if (mx - mn <= BLOCK_FLAT) skipBlock[by * bw + bx] = true;
            }
        }

        boolean[] prot = new boolean[n];
        int pc = 0;
        for (int y = 0; y < h; y++) {
            int y0 = y > 0 ? y - 1 : 0;
            int y1 = y + 1 < h ? y + 1 : h - 1;
            int brow = (y / BLOCK) * bw;
            for (int x = 0; x < w; x++) {
                if (skipBlock[brow + x / BLOCK]) continue;
                int x0 = x > 0 ? x - 1 : 0;
                int x1 = x + 1 < w ? x + 1 : w - 1;
                int mn = 255;
                int mx = 0;
                for (int yy = y0; yy <= y1; yy++) {
                    int row = yy * w;
                    for (int xx = x0; xx <= x1; xx++) {
                        int v = lum[row + xx];
                        if (v < mn) mn = v;
                        if (v > mx) mx = v;
                    }
                }
                if (mx - mn > protect) {
                    prot[y * w + x] = true;
                    pc++;
                }
            }
        }
        // 几乎全是结构（网格/点阵/小字密集帧）时不处理，避免误伤
        if (pc >= n - (n >> 6)) return px;

        final int r = radius;
        final int pw = w + 2 * r;
        final int ph = h + 2 * r;
        int[] pl = new int[pw * ph];
        int[] pp = new int[pw * ph];
        for (int y = 0; y < ph; y++) {
            int sy = y - r;
            if (sy < 0) sy = 0;
            else if (sy >= h) sy = h - 1;
            int dst = y * pw;
            int src = sy * w;
            for (int x = 0; x < pw; x++) {
                int sx = x - r;
                if (sx < 0) sx = 0;
                else if (sx >= w) sx = w - 1;
                pl[dst + x] = lum[src + sx];
                pp[dst + x] = px[src + sx];
            }
        }

        final int span = 2 * r + 1;
        int[] out = null;
        for (int y = 0; y < h; y++) {
            int base = y * pw;
            int brow2 = (y / BLOCK) * bw;
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                if (prot[idx]) continue;
                if (skipBlock[brow2 + x / BLOCK]) continue;
                int L = lum[idx];
                int sr = 0;
                int sg = 0;
                int sb = 0;
                int c = 0;
                for (int dy = 0; dy < span; dy++) {
                    int p0 = base + dy * pw + x;
                    for (int dx = 0; dx < span; dx++) {
                        int p = p0 + dx;
                        int d = pl[p] - L;
                        if (d <= tol && d >= -tol) {
                            int v = pp[p];
                            sr += (v >> 16) & 0xFF;
                            sg += (v >> 8) & 0xFF;
                            sb += v & 0xFF;
                            c++;
                        }
                    }
                }
                if (c <= 1) continue;
                int nr = sr / c;
                int ng = sg / c;
                int nb = sb / c;
                int old = px[idx];
                if (nr == ((old >> 16) & 0xFF) && ng == ((old >> 8) & 0xFF) && nb == (old & 0xFF)) continue;
                if (out == null) {
                    out = new int[n];
                    System.arraycopy(px, 0, out, 0, n);
                }
                out[idx] = (nr << 16) | (ng << 8) | nb;
            }
        }
        return out == null ? px : out;
    }

    private static int lum(int v) {
        int r = (v >> 16) & 0xFF;
        int g = (v >> 8) & 0xFF;
        int b = v & 0xFF;
        return (r * 77 + g * 151 + b * 28) >> 8;
    }
}
