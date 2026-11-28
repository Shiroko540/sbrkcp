package rockchip.mp4.firmware.tools.core.decomp;

import rockchip.mp4.firmware.tools.core.i18n.Lang;

/**
 * 统一错误码。文案走 i18n（key {@code decomp.err.<code>}），保证三种语言都能出中文/英文/日文，
 * 且错误码字符串本身稳定，方便脚本断言与回归。
 */
public final class ErrorCode {

    /** L1 失败：魔数不符。 */
    public static final String FORMAT_MAGIC = "E_FORMAT_MAGIC";
    /** L2 失败：头字段不自洽。 */
    public static final String FORMAT_HEADER = "E_FORMAT_HEADER";
    /** L2 失败：段表 / 槽表不连续或越界。 */
    public static final String FORMAT_TABLE = "E_FORMAT_TABLE";
    /** L3 失败：容器合法但代码区不可解码。 */
    public static final String FORMAT_CODEDEC = "E_FORMAT_CODEDEC";
    /** L0 失败：长度不足或段越界。 */
    public static final String TRUNCATED = "E_TRUNCATED";
    /** L0 失败：读不到文件。 */
    public static final String IO = "E_IO";
    /** 反编译阶段被违反的前置条件（kind == REJECTED 却调用了 decompile）。 */
    public static final String GATE_NOT_PASSED = "E_GATE_NOT_PASSED";

    private ErrorCode() {
    }

    /** 取本地化文案；未知码回落通用文案。 */
    public static String text(String code) {
        if (code == null || code.isEmpty()) return Lang.t("decomp.err.unknown");
        String v = Lang.t("decomp.err." + code);
        return v == null || v.startsWith("decomp.err.") ? Lang.t("decomp.err.unknown") : v;
    }

    public static String text(String code, String detail) {
        String base = text(code);
        return detail == null || detail.isEmpty() ? base : base + " " + detail;
    }
}
