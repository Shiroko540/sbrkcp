package rockchip.mp4.firmware.tools.modules.rfw.rk26;

/**
 * 结构探测：从一块裸数据里反推"这是不是一屏帧序列、屏参多少"。
 *
 * <p>RK26 的帧块是整屏 RGB565 大端连续帧，块内帧数 = 块大小 / (宽*高*2)。
 * 判据不依赖块号，只依赖数据结构：帧周期整除、帧数在合理区间、相邻帧高度相似
 * （U 盘式 UI 动画逐帧变化很小）。同样用于判断"这块到底是不是被加密了"——</p>
 */
public final class Rk26Probe {

    /** 最少帧数：少于 3 帧不足以判定周期性。 */
    private static final int MIN_FRAMES = 3;
    /** 最多帧数：防止把大块误判成上千帧。 */
    private static final int MAX_FRAMES = 400;
    /** 相邻帧相似度阈值。 */
    private static final double SIM_THRESHOLD = 0.72;
    /** 单边范围。 */
    private static final int MIN_SIDE = 32;
    private static final int MAX_W = 480;
    private static final int MAX_H = 360;

    private Rk26Probe() {
    }

    /** 帧序列猜测结果。 */
    public static final class Guess {
        public int width;
        public int height;
        public int frameBytes;
        public int count;
        public double similarity;

        @Override
        public String toString() {
            return width + "x" + height + " n=" + count + " sim=" + String.format("%.3f", similarity);
        }
    }

    /**
     * 猜测帧序列；不像帧序列返回 null。
     *
     * <p><b>勿接回主链路</b>：内部按 w 32..480 × h 32..360 步长 2 全量二维扫屏参，
     * 约 3.7 万组候选 × 每组 3 次相似度比较 = 千万级运算；一旦对每块调用，
     * 单块就会跑到分钟级。当前没有任何调用点，主链路只用 KNOWN_SCREENS 白名单。</p>
     *
     * @param d     候选数据（明文）
     * @param limit 参与检测的最大字节数（大块只取其前缀采样，避免拖慢）
     */
    public static Guess frames(byte[] d, int limit) {
        if (d == null) return null;
        int len = Math.min(d.length, limit);
        Guess best = null;
        for (int w = MIN_SIDE; w <= MAX_W; w += 2) {
            for (int h = MIN_SIDE; h <= MAX_H; h += 2) {
                int fb = w * h * 2;
                if (fb <= 0 || fb > len / MIN_FRAMES) continue;
                int n = len / fb;
                if (n < MIN_FRAMES || n > MAX_FRAMES) continue;
                double sim = similarity(d, w, h, n);
                if (sim < SIM_THRESHOLD) continue;
                if (best == null || sim > best.similarity) {
                    best = new Guess();
                    best.width = w;
                    best.height = h;
                    best.frameBytes = fb;
                    best.count = n;
                    best.similarity = sim;
                }
            }
        }
        return best;
    }

    /** 相邻帧抽样比对：返回 0..1。 */
    public static double similarity(byte[] d, int w, int h, int n) {
        int fb = w * h * 2;
        if (fb <= 0 || n < 2) return 0;
        int pairs = Math.min(3, n - 1);
        int samples = 256;
        int step = Math.max(2, fb / samples / 2 * 2);
        int same = 0;
        int total = 0;
        for (int p = 0; p < pairs; p++) {
            int a = p * fb;
            int b = (p + 1) * fb;
            if (b + fb > d.length) break;
            for (int o = 0; o + 1 < fb; o += step) {
                int va = ((d[a + o] & 0xFF) << 8) | (d[a + o + 1] & 0xFF);
                int vb = ((d[b + o] & 0xFF) << 8) | (d[b + o + 1] & 0xFF);
                if (Math.abs(((va >> 11) & 0x1F) - ((vb >> 11) & 0x1F)) <= 1
                        && Math.abs(((va >> 5) & 0x3F) - ((vb >> 5) & 0x3F)) <= 1
                        && Math.abs((va & 0x1F) - (vb & 0x1F)) <= 1) {
                    same++;
                }
                total++;
            }
        }
        return total == 0 ? 0 : (double) same / total;
    }

    /**
     * 在两种假设（明文 / 解密后）里挑更像帧序列的一种。
     *
     * <p><b>勿接回主链路</b>：会连调两次 {@link #frames}，即两次千万级全扫。当前无调用点。</p>
     *
     * @return 明文更像返回原数据；解密更像返回解密结果；都不像返回 null（调用方按零率规则定）
     */
    public static byte[] pickFrameData(byte[] raw) {
        if (raw == null || raw.length < 4096) return null;
        int limit = Math.min(raw.length, 4 * 1024 * 1024);
        Guess plain = frames(raw, limit);
        byte[] dec = Rk26Crypto.xor(raw);
        Guess xored = frames(dec, Math.min(dec.length, 4 * 1024 * 1024));
        if (plain == null && xored == null) return null;
        if (xored == null) return raw;
        if (plain == null) return dec;
        return plain.similarity >= xored.similarity ? raw : dec;
    }
}
