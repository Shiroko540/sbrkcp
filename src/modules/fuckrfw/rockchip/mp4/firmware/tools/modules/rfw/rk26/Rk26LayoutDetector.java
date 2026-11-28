package rockchip.mp4.firmware.tools.modules.rfw.rk26;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.util.Arrays;

/**
 * 布局判型：只读文件头 + 槽表区（一次读前 0x690 字节），不解密、不渲染、不建临时文件。
 *
 * <pre>
 * L0 头部含 ROCK26                      → RK26_INDEX
 * L1 前 4KB 含 KRDL / IsResV4 / WFKR / RKRS / BMP0 → WITH_PATHS
 * L2 0x1FE == 0x55AA                    → WITH_PATHS
 * L3 以 0x40 / 0x280 为表位试 65 槽，合法且首尾相接 → RK26_INDEX（魔数被改坏的兜底）
 * L4 全不中                              → UNKNOWN（走原逻辑）
 * </pre>
 */
public final class Rk26LayoutDetector {

    public enum Layout { RK26_INDEX, WITH_PATHS, UNKNOWN }

    /** 判型结果。 */
    public static final class Detect {
        public Layout layout = Layout.UNKNOWN;
        public int tableBase;
        public String version = "VER?";
        public String magic = "";
        public String reason = "";
        public double confidence;
        public long fileSize;
        public boolean closure;
        public int blockCount;
        public int aliasCount;
        public long tailGap;
        public String level = "-";

        public boolean isRk26() {
            return layout == Layout.RK26_INDEX;
        }

        @Override
        public String toString() {
            return layout + "{base=0x" + Integer.toHexString(tableBase) + ", ver=" + version
                    + ", blocks=" + blockCount + ", conf=" + confidence + ", " + reason + "}";
        }
    }

    private static final Charset ASCII = Charset.forName("ISO-8859-1");
    private static final byte[][] WITH_PATHS_TAGS = {
        b("KRDL"), b("IsResV4"), b("WFKR"), b("RKRS"), b("BMP0"),
    };
    private static final int[] KNOWN_BASES = {Rk26Format.TABLE_OLD, Rk26Format.TABLE_VER5};

    private Rk26LayoutDetector() {
    }

    private static byte[] b(String s) {
        return s.getBytes(ASCII);
    }

    private static boolean contains(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0; i + needle.length <= hay.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) continue outer;
            }
            return true;
        }
        return false;
    }

    public static Detect detect(File f) {
        Detect d = new Detect();
        if (f == null || !f.isFile()) {
            d.reason = Lang.t("rk26.fileMissing");
            return d;
        }
        d.fileSize = f.length();
        byte[] head;
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            int n = (int) Math.min(0x690L, d.fileSize);
            head = new byte[Math.max(n, 0)];
            int off = 0;
            while (off < head.length) {
                int r = raf.read(head, off, head.length - off);
                if (r < 0) break;
                off += r;
            }
            if (off < head.length) head = Arrays.copyOf(head, off);
        } catch (Exception e) {
            d.reason = Lang.t("word.readFailColon") + e.getMessage();
            return d;
        }
        if (head.length == 0) {
            d.reason = Lang.t("word.emptyFile");
            return d;
        }

        // L0 头部魔数
        if (Rk26Format.claimsRk26(head)) {
            Rk26Format.Layout lay = Rk26Format.parse(head, d.fileSize);
            d.layout = Layout.RK26_INDEX;
            fill(d, lay);
            d.reason = Lang.t("rk26.l0Magic") + d.magic.trim() + (lay.closure ? "" : Lang.t("rk26.l0NoClose"));
            d.confidence = lay.closure ? 1.0 : 0.8;
            return d;
        }

        // L1 路径表标签
        byte[] first4k = head.length > 4096 ? Arrays.copyOf(head, 4096) : head;
        for (byte[] tag : WITH_PATHS_TAGS) {
            if (contains(first4k, tag)) {
                d.layout = Layout.WITH_PATHS;
                d.reason = Lang.t("rk26.l1Hit") + new String(tag, ASCII);
                d.confidence = 0.95;
                return d;
            }
        }

        // L2 FAT 引导标志
        if (head.length >= 512 && (head[0x1FE] & 0xFF) == 0x55 && (head[0x1FF] & 0xFF) == 0xAA) {
            d.layout = Layout.WITH_PATHS;
            d.reason = Lang.t("rk26.l2Hit");
            d.confidence = 0.85;
            return d;
        }

        // L3 槽表兜底：只认 0x40 / 0x280 两个已知表位，避免把普通固件认成 RK26
        Rk26Format.Layout lay = Rk26Format.parse(head, d.fileSize);
        boolean knownBase = false;
        for (int kb : KNOWN_BASES) if (kb == lay.tableBase) knownBase = true;
        if (knownBase && lay.closure && lay.blocks.size() >= 5) {
            d.layout = Layout.RK26_INDEX;
            fill(d, lay);
            d.reason = Lang.t("rk26.l3Close") + lay.blocks.size() + Lang.t("rk26.l3Fallback");
            d.confidence = 0.6;
            return d;
        }

        d.layout = Layout.UNKNOWN;
        d.reason = Lang.t("rk26.l0l3Miss");
        d.confidence = 0;
        return d;
    }

    private static void fill(Detect d, Rk26Format.Layout lay) {
        d.tableBase = lay.tableBase;
        d.version = lay.version;
        d.magic = lay.magic;
        d.closure = lay.closure;
        d.blockCount = lay.blocks.size();
        d.aliasCount = lay.raw.size() - lay.blocks.size();
        d.tailGap = lay.tailGap;
        d.level = lay.level;
    }
}
