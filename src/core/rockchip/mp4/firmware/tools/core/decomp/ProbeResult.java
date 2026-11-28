package rockchip.mp4.firmware.tools.core.decomp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import rockchip.mp4.firmware.tools.core.i18n.Lang;

/**
 * 格式闸门的探测结论。整个对象是纯内存态：{@link FormatProbe#probe} 只读源文件，
 * 不创建目录、不写任何字节。
 *
 * <p>字段口径见任务书 v4 §5.2。{@code kind == REJECTED} 时 {@link #errorCode} /
 * {@link #reason} 必有值，其余坐标字段无意义。</p>
 */
public final class ProbeResult {

    /** 容器类型。REJECTED 表示闸门拒绝，后续不得进入任何解析。 */
    public enum Kind {
        RFW_RK26, RFW_RK27, RKW, IMG_MULTI, RKRS, ISRES, BARE_CODE, REJECTED
    }

    /** 容器内的一段（IMG 多段 / RKW 单段）。 */
    public static final class Segment {
        public final int index;
        /** 段头在文件中的偏移。 */
        public final long headerOff;
        /** 段头长度（0x80 / 0x2C）。 */
        public final int headerBytes;
        public final long loadBase;
        public final long loadEnd;
        public final long dataLen;
        /** 该段代码区文件偏移；未定位时为 -1。 */
        public long codeStart = -1L;
        public long codeEnd = -1L;

        public Segment(int index, long headerOff, int headerBytes, long loadBase, long loadEnd, long dataLen) {
            this.index = index;
            this.headerOff = headerOff;
            this.headerBytes = headerBytes;
            this.loadBase = loadBase;
            this.loadEnd = loadEnd;
            this.dataLen = dataLen;
        }

        public long dataOff() {
            return headerOff + headerBytes;
        }

        public long dataEnd() {
            return dataOff() + dataLen;
        }

        public long codeLength() {
            return codeStart < 0 || codeEnd < codeStart ? 0L : codeEnd - codeStart;
        }

        /** 文件偏移 → 虚拟地址；越界返回 -1。数据区起点对齐段基址。 */
        public long vaOf(long fileOff) {
            if (codeStart < 0) return -1L;
            if (fileOff < codeStart || fileOff > codeEnd) return -1L;
            return loadBase + (fileOff - dataOff());
        }

        public String summary() {
            return "#" + index + " hdr=0x" + Long.toHexString(headerOff)
                    + " base=0x" + Long.toHexString(loadBase)
                    + " end=0x" + Long.toHexString(loadEnd)
                    + " data=" + dataLen
                    + " code=[0x" + Long.toHexString(codeStart) + ",0x" + Long.toHexString(codeEnd) + ")";
        }
    }

    public Kind kind = Kind.REJECTED;
    /** 闸门停在的级别：L0 / L1 / L2 / L3 / OK。 */
    public String gateLevel = "L0";
    public long fileSize;
    public long loadBase;
    public long loadEnd;
    /** 主段（RKW=唯一段；IMG=第 0 段；RFW 无代码区时 -1）。 */
    public long codeStart = -1L;
    public long codeEnd = -1L;
    public int segmentCount;
    /** L3 合法指令率，百万分比。 */
    public int decodeRatePpm;
    /** L3 bl 目标落在映射区内的比例，百万分比；无 bl 时 -1。 */
    public int blInMapPpm = -1;
    public String errorCode = "";
    /** 面向用户的中文原因。 */
    public String reason = "";
    /** 误命中 / 跳过项，必须打印。 */
    public final Map<String, String> notes = new LinkedHashMap<String, String>();
    public final List<Segment> segments = new ArrayList<Segment>();

    public boolean ok() {
        return kind != Kind.REJECTED;
    }

    /** 是否包含可反编译的 ARM 代码区。 */
    public boolean hasCode() {
        return ok() && codeStart >= 0 && codeEnd > codeStart;
    }

    public long codeLength() {
        return hasCode() ? codeEnd - codeStart : 0L;
    }

    public Segment primary() {
        return segments.isEmpty() ? null : segments.get(0);
    }

    /**
     * 代码起点的 VA。反编译切分把「代码起点」当作地址锚点，故此处按
     * {@code loadBase + (codeStart - dataOff)} 换算，而不是直接用 loadBase。
     */
    public long codeVaBase() {
        Segment s = primary();
        long off = s == null ? 0L : s.dataOff();
        return loadBase + (codeStart - off);
    }

    public void note(String key, String value) {
        notes.put(key, value);
    }

    public String kindName() {
        return Lang.t("decomp.kind." + kind.name().toLowerCase());
    }

    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append(kindName()).append(" [").append(gateLevel).append(']');
        if (ok()) {
            sb.append(" size=").append(fileSize);
            if (segmentCount > 0) sb.append(" segments=").append(segmentCount);
            if (hasCode()) {
                sb.append(" code=0x").append(Long.toHexString(codeStart))
                        .append("-0x").append(Long.toHexString(codeEnd))
                        .append(" (").append(codeLength()).append("B)");
            }
            if (decodeRatePpm > 0) sb.append(" decode=").append(String.format("%.2f%%", decodeRatePpm / 10000.0));
        }
        return sb.toString();
    }
}
