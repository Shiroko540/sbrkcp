package rockchip.mp4.firmware.tools.modules.rfw.rk26;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * RK26 资源表解析。
 *
 * <p>布局：文件头 0x40 / 0x280 起是 65 个槽，每槽 16 字节，小端
 * {@code u32 flag | u32 offset | u32 size | u32 attr}。跳过的槽：flag==0、size==0、
 * 越界、(offset,size) 重复（后者记别名）。剩余槽按顺序必须首尾相接，
 * 末项末端落在文件尾部 16 字节内即为闭合。</p>
 *
 * <p>检测分四级：L0 头部版本串、L1 槽表基址、L2 槽合法性、L3 闭合校验；
 * L0/L1 都对不上但 L2/L3 成立时仍按 RK26 处理（头部魔数被改坏的兜底）。</p>
 */
public final class Rk26Format {

    /** 槽位数（表容量，不代表有效块数）。 */
    public static final int SLOTS = 65;
    /** 单槽字节数。 */
    public static final int SLOT_BYTES = 16;
    /** VER1 / VER2 的表基址。 */
    public static final int TABLE_OLD = 0x40;
    /** VER5 的表基址。 */
    public static final int TABLE_VER5 = 0x280;
    /** 尾部允许的空隙上限（闭合判定容差）。 */
    public static final int TAIL_TOLERANCE = 16;

    private Rk26Format() {
    }

    /** 一个资源槽。 */
    public static final class Slot {
        public final int index;
        public final long flag;
        public final long offset;
        public final long size;
        public final long attr;
        /** 与前面某槽 (offset,size) 相同。 */
        public boolean alias;
        public int aliasOf = -1;

        Slot(int index, long flag, long offset, long size, long attr) {
            this.index = index;
            this.flag = flag;
            this.offset = offset;
            this.size = size;
            this.attr = attr;
        }

        public long end() {
            return offset + size;
        }

        @Override
        public String toString() {
            return "blk" + index + "[off=0x" + Long.toHexString(offset) + " size=" + size + " attr=0x"
                    + Long.toHexString(attr) + "]";
        }
    }

    /** 解析结果。 */
    public static final class Layout {
        public String version = "VER?";
        public String magic = "";
        public int tableBase;
        public long fileSize;
        /** 表内非空槽（含别名）。 */
        public final List<Slot> raw = new ArrayList<Slot>();
        /** 过滤后真正要解的块（别名已剔除）。 */
        public final List<Slot> blocks = new ArrayList<Slot>();
        /** 首尾相接是否成立。 */
        public boolean closure = true;
        /** 断开位置（槽序号），-1 表示未断。 */
        public int breakAt = -1;
        /** 末项末端到文件尾的空隙。 */
        public long tailGap;
        /** 检测级别：L0 头部 + L1 基址 + L2 槽 + L3 闭合 / L0F 头部兜底。 */
        public String level = "L0";

        public Slot block(int idx) {
            for (Slot s : blocks) if (s.index == idx) return s;
            return null;
        }

        public String summary() {
            return "RK26 " + version + Lang.t("rk26.tableBase") + Integer.toHexString(tableBase)
                    + Lang.t("rk26.validSlots") + blocks.size() + Lang.t("rk26.alias") + raw.size() + Lang.t("rock.ev.closeParen")
                    + (closure ? Lang.t("rk26.closed") : Lang.t("rk26.broken") + breakAt) + Lang.t("rk26.tailGap") + tailGap + Lang.t("rk26.level") + level;
        }
    }

    /** 头部是否自称 RK26（L0）。 */
    public static boolean claimsRk26(byte[] data) {
        return magicOf(data).indexOf("ROCK26") >= 0;
    }

    public static String magicOf(byte[] data) {
        int n = Math.min(data == null ? 0 : data.length, 0x40);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            int c = data[i] & 0xFF;
            sb.append(c >= 0x20 && c < 0x7F ? (char) c : '.');
        }
        return sb.toString();
    }

    /** 从头部版本串取 VERx；取不到返回 VER?。 */
    public static String versionOf(byte[] data) {
        String m = magicOf(data);
        int p = m.indexOf("VER");
        if (p < 0) return "VER?";
        StringBuilder sb = new StringBuilder();
        for (int i = p; i < m.length(); i++) {
            char c = m.charAt(i);
            if ((c >= '0' && c <= '9') || c == '.') sb.append(c);
            else break;
        }
        String v = sb.toString();
        int dot = v.indexOf('.');
        if (dot > 0) v = v.substring(0, dot);
        return v.isEmpty() ? "VER?" : "VER" + v;
    }

    /**
     * 解析整份固件。
     *
     * @param data     固件字节（可只给头 + 表区，但闭合与尾隙需要完整长度，故传全量）
     * @param fileSize 逻辑文件长度
     */
    public static Layout parse(byte[] data, long fileSize) {
        Layout l = new Layout();
        l.fileSize = fileSize;
        l.magic = magicOf(data);
        l.version = versionOf(data);
        int base = "VER5".equals(l.version) ? TABLE_VER5 : TABLE_OLD;
        l.level = claimsRk26(data) ? "L0" : "L0F";

        Layout best = tryBase(data, fileSize, base, l);
        if (!best.closure) {
            // 头部魔数被改坏 / 版本串缺失时的兜底：在两个已知基址里挑闭合更好的；
            // 仍不闭合则扫描 0x40..0x800，取"有效槽最多且闭合"的基址。
            int other = base == TABLE_OLD ? TABLE_VER5 : TABLE_OLD;
            Layout alt = tryBase(data, fileSize, other, l);
            if (alt.closure && !best.closure) {
                best = alt;
                best.level = "L1";
            } else if (!alt.closure) {
                Layout scanned = scanBase(data, fileSize, l);
                if (scanned != null && scanned.closure) scanned.level = "L3";
                if (scanned != null && (scanned.closure || scanned.blocks.size() > best.blocks.size())) best = scanned;
            }
        }
        // 头部版本串取不到时按表基址反推：0x280 → VER5，0x40 → VER1（VER1/VER2 处理路径一致）
        if ("VER?".equals(best.version)) {
            best.version = best.tableBase == TABLE_VER5 ? "VER5" : "VER1";
        }
        return best;
    }

    private static Layout scanBase(byte[] data, long fileSize, Layout proto) {
        Layout best = null;
        for (int b = 0x40; b <= 0x800; b += 4) {
            Layout l = tryBase(data, fileSize, b, proto);
            if (!l.closure || l.blocks.isEmpty()) continue;
            if (best == null || l.blocks.size() > best.blocks.size()) best = l;
        }
        return best;
    }

    private static Layout tryBase(byte[] data, long fileSize, int base, Layout proto) {
        Layout l = new Layout();
        l.fileSize = fileSize;
        l.magic = proto.magic;
        l.version = proto.version;
        l.level = proto.level;
        l.tableBase = base;
        int need = base + SLOTS * SLOT_BYTES;
        if (data == null || data.length < need) {
            l.closure = false;
            return l;
        }
        Set<String> seen = new LinkedHashSet<String>();
        for (int i = 0; i < SLOTS; i++) {
            int p = base + i * SLOT_BYTES;
            long flag = u32(data, p);
            long off = u32(data, p + 4);
            long size = u32(data, p + 8);
            long attr = u32(data, p + 12);
            if (flag == 0 || size == 0) continue;
            if (off <= 0 || off + size > fileSize) continue;
            Slot s = new Slot(i, flag, off, size, attr);
            String key = off + ":" + size;
            if (!seen.add(key)) {
                s.alias = true;
                for (Slot o : l.raw) {
                    if (o.offset == off && o.size == size) {
                        s.aliasOf = o.index;
                        break;
                    }
                }
            }
            l.raw.add(s);
            if (!s.alias) l.blocks.add(s);
        }
        // 闭合校验：真正的块（去别名后）必须首尾相接
        for (int i = 0; i + 1 < l.blocks.size(); i++) {
            Slot a = l.blocks.get(i);
            Slot b = l.blocks.get(i + 1);
            if (a.end() != b.offset) {
                l.closure = false;
                l.breakAt = a.index;
                break;
            }
        }
        if (!l.blocks.isEmpty()) {
            Slot last = l.blocks.get(l.blocks.size() - 1);
            l.tailGap = fileSize - last.end();
            if (l.tailGap < 0 || l.tailGap > TAIL_TOLERANCE) {
                l.closure = false;
                if (l.breakAt < 0) l.breakAt = last.index;
            }
        }
        return l;
    }

    public static long u32(byte[] d, int p) {
        return (d[p] & 0xFFL) | ((d[p + 1] & 0xFFL) << 8) | ((d[p + 2] & 0xFFL) << 16) | ((d[p + 3] & 0xFFL) << 24);
    }
}
