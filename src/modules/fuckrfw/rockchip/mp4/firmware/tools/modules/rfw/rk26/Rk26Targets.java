package rockchip.mp4.firmware.tools.modules.rfw.rk26;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
/**
 * RK26 提取目标：两个勾选项互不排斥。
 */
public final class Rk26Targets {

    public boolean text;
    public boolean image;

    public Rk26Targets() {
    }

    public Rk26Targets(boolean text, boolean image) {
        this.text = text;
        this.image = image;
    }

    public boolean any() {
        return text || image;
    }

    public static Rk26Targets both() {
        return new Rk26Targets(true, true);
    }

    public static Rk26Targets imagesOnly() {
        return new Rk26Targets(false, true);
    }

    /**
     * 解析 {@code text,image} 形式。
     *
     * @throws IllegalArgumentException 出现未知值
     */
    public static Rk26Targets parse(String s) {
        Rk26Targets t = new Rk26Targets();
        if (s == null || s.trim().isEmpty()) return t;
        for (String p : s.split(",")) {
            String v = p.trim().toLowerCase();
            if (v.isEmpty()) continue;
            if ("text".equals(v)) t.text = true;
            else if ("image".equals(v) || "images".equals(v)) t.image = true;
            else if ("none".equals(v)) {
                // 显式空目标
            } else throw new IllegalArgumentException(Lang.t("rk26.targetsUnknown") + p.trim() + Lang.t("rk26.targetsValid"));
        }
        return t;
    }

    @Override
    public String toString() {
        if (!any()) return "none";
        StringBuilder sb = new StringBuilder();
        if (text) sb.append("text");
        if (image) {
            if (sb.length() > 0) sb.append(',');
            sb.append("image");
        }
        return sb.toString();
    }
}
