package rockchip.mp4.firmware.tools.modules.rfw.rk26;

import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

/** RK26 勾选记忆，键带模块前缀，避免与其它模块撞。 */
public final class Rk26Prefs {

    private static final String NODE = "rockchip/mp4/firmware/tools/rk26";
    private static final String KEY_TARGETS = "rk26.targets";

    private Rk26Prefs() {
    }

    private static Preferences node() {
        return Preferences.userRoot().node(NODE);
    }

    /** 读记忆值；无记忆或解析失败返回 null（调用方据此"两项都不勾"）。 */
    public static Rk26Targets load() {
        try {
            String v = node().get(KEY_TARGETS, null);
            if (v == null || v.isEmpty()) return null;
            Rk26Targets t = Rk26Targets.parse(v);
            return t.any() ? t : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** 用户主动勾「记住」或 CLI 显式指定时才写。 */
    public static void save(Rk26Targets t) {
        try {
            if (t == null || !t.any()) node().remove(KEY_TARGETS);
            else node().put(KEY_TARGETS, t.toString());
            node().flush();
        } catch (BackingStoreException | RuntimeException e) {
            // 记忆失败不影响主流程
        }
    }
}
