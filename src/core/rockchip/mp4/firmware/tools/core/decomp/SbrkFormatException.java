package rockchip.mp4.firmware.tools.core.decomp;

import java.util.ArrayList;
import java.util.List;

/**
 * 格式闸门异常。三层信息：稳定的错误码 + 面向用户的一句话（本地化）+ 内存诊断行。
 *
 * <p>按任务书 v4 §6：不把堆栈直接抛给用户；诊断行只进内存缓冲，由界面「查看详情」按需展示。</p>
 */
public class SbrkFormatException extends Exception {

    private static final long serialVersionUID = 1L;

    public final String code;
    public final List<String> detail = new ArrayList<String>();

    public SbrkFormatException(String code) {
        this(code, ErrorCode.text(code));
    }

    public SbrkFormatException(String code, String message) {
        super(message);
        this.code = code;
    }

    public SbrkFormatException(String code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    /** 追加一行诊断（不进用户可见文案）。 */
    public SbrkFormatException diag(String line) {
        if (line != null && !line.isEmpty()) detail.add(line);
        return this;
    }

    /** 供「查看详情」使用：码 + 文案 + 逐行诊断。 */
    public String report() {
        StringBuilder sb = new StringBuilder();
        sb.append('[').append(code).append("] ").append(getMessage());
        for (String d : detail) sb.append('\n').append("  ").append(d);
        return sb.toString();
    }
}
