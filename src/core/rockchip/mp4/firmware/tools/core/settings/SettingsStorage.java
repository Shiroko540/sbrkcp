package rockchip.mp4.firmware.tools.core.settings;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.prefs.BackingStoreException;
import java.util.prefs.Preferences;

/**
 * 设置存储（设置模块的「存储」半边）：唯一负责设置项的读写与导出路径推导。
 * <p>
 * 不含任何 UI 代码；主窗 {@code ModuleContext}、各模块面板、设置窗口都通过它读写同一份配置。
 * 落地位置是 {@link Preferences}（Windows 下为注册表 HKCU\Software\JavaSoft\Prefs\rockchip\mp4\firmware\tools\settings），
 * 与主窗既有的窗口尺寸、最近输入目录共用一个用户级配置域，卸载无需额外清理。
 *
 * <p>三类设置：
 * <ul>
 *   <li>记忆设置：{@link #isRememberModuleOutput()} —— 记住每个模块各自的导出位置；</li>
 *   <li>通用保存设置：{@link #getRootDir()} —— 所有导出的总根目录；</li>
 *   <li>保存分类设置：{@link #isClassify(String)} —— 在总根目录下再分 firmware / images / TXTFile 三层。</li>
 * </ul>
 *
 * <p>导出路径推导见 {@link #resolveOutputDir(String, String, File, File)}。
 */
public final class SettingsStorage {

    /** 分类桶名 == 目录名，与用户约定的三个分类一一对应。 */
    public static final String BUCKET_FIRMWARE = "firmware";
    public static final String BUCKET_IMAGES = "images";
    public static final String BUCKET_TEXT = "TXTFile";

    private static final String NODE = "rockchip/mp4/firmware/tools/settings";

    private static final String KEY_REMEMBER = "remember.moduleOutput";
    private static final String KEY_ROOT = "general.rootDir";
    private static final String KEY_CLASSIFY = "classify.";
    private static final String KEY_MODULE = "module.out.";
    private static final String KEY_LOCALE = "general.locale";

    /** 记忆开关默认开：保持"切回某模块时仍停在上次位置"的原有体验，只是从全局改成按模块。 */
    private static final boolean DEFAULT_REMEMBER = true;
    /** 分类开关默认开：导出目录自带 firmware / images / TXTFile 分层，结构自解释。 */
    private static final boolean DEFAULT_CLASSIFY = true;

    private final Preferences prefs;

    public SettingsStorage() {
        this(Preferences.userRoot().node(NODE));
    }

    /** 供测试注入独立的偏好节点。 */
    public SettingsStorage(Preferences prefs) {
        this.prefs = prefs;
    }

    // ------------------------------------------------------------------ 记忆设置

    public boolean isRememberModuleOutput() {
        return prefs.getBoolean(KEY_REMEMBER, DEFAULT_REMEMBER);
    }

    public void setRememberModuleOutput(boolean on) {
        prefs.putBoolean(KEY_REMEMBER, on);
        flush();
    }

    /** 某模块记住的导出根目录；没记录或记忆开关关闭时返回 null。 */
    public File moduleOutputDir(String moduleId) {
        if (moduleId == null || moduleId.isEmpty()) return null;
        String p = prefs.get(KEY_MODULE + moduleId, null);
        return p == null || p.trim().isEmpty() ? null : new File(p);
    }

    /** 记住某模块的导出根目录；记忆开关关闭时不写盘（关掉开关就是真的不记）。 */
    public void rememberModuleOutputDir(String moduleId, File dir) {
        if (moduleId == null || moduleId.isEmpty() || dir == null) return;
        if (!isRememberModuleOutput()) return;
        prefs.put(KEY_MODULE + moduleId, dir.getAbsolutePath());
        flush();
    }

    public void clearModuleOutputDir(String moduleId) {
        if (moduleId == null || moduleId.isEmpty()) return;
        prefs.remove(KEY_MODULE + moduleId);
        flush();
    }

    public void clearAllModuleOutputs() {
        removeKeysWithPrefix(KEY_MODULE);
    }

    /** 已被记住导出位置的模块 id，按字母序。 */
    public List<String> rememberedModuleIds() {
        List<String> ids = new ArrayList<String>();
        try {
            for (String k : prefs.keys()) {
                if (k.startsWith(KEY_MODULE)) ids.add(k.substring(KEY_MODULE.length()));
            }
        } catch (BackingStoreException ignored) {
            // 读不到就当作没有记忆项
        }
        Collections.sort(ids);
        return ids;
    }

    // ------------------------------------------------------------------ 界面语言

    /** 界面语言 id（chinese / english / japanese 等，对应 launages 下的文件名）；空串表示用内置默认。 */
    public String getLocale() {
        String v = prefs.get(KEY_LOCALE, "");
        return v == null ? "" : v.trim();
    }

    public void setLocale(String id) {
        if (id == null || id.trim().isEmpty()) prefs.remove(KEY_LOCALE);
        else prefs.put(KEY_LOCALE, id.trim());
        flush();
    }

    // ------------------------------------------------------------------ 通用保存设置

    /** 总保存根目录；未指定时返回 null（调用方用内置 unpacked 兜底）。 */
    public File getRootDir() {
        String p = prefs.get(KEY_ROOT, null);
        return p == null || p.trim().isEmpty() ? null : new File(p);
    }

    public void setRootDir(File dir) {
        if (dir == null) prefs.remove(KEY_ROOT);
        else prefs.put(KEY_ROOT, dir.getAbsolutePath());
        flush();
    }

    /** 实际生效的总根目录：用户指定的优先，否则用调用方给的内置目录。 */
    public File rootOr(File fallbackRoot) {
        File r = getRootDir();
        if (r != null) return r;
        return fallbackRoot == null ? new File("unpacked") : fallbackRoot;
    }

    // ------------------------------------------------------------------ 保存分类设置

    public boolean isClassify(String bucket) {
        if (bucket == null) return false;
        return prefs.getBoolean(KEY_CLASSIFY + bucket, DEFAULT_CLASSIFY);
    }

    public void setClassify(String bucket, boolean on) {
        if (bucket == null) return;
        prefs.putBoolean(KEY_CLASSIFY + bucket, on);
        flush();
    }

    // ------------------------------------------------------------------ 路径推导

    /**
     * 推导某模块对某输入文件的导出目录。
     *
     * <p>优先级：记忆设置开启且该模块有记忆 → 记忆目录 / 文件名主干；
     * 否则 总根目录（必要时再拼分类桶）/ 文件名主干。
     * {@code input == null} 时只返回容器目录，不拼文件名主干（用于"还没选文件"时的默认值）。
     *
     * @param moduleId     模块 id，用于按模块记忆
     * @param moduleCategory 模块分类文本（{@code ModuleInfo.category}），用于决定落哪个分类桶
     * @param input        输入文件/目录，可为 null
     * @param fallbackRoot 未指定总保存目录时的兜底根目录
     */
    public File resolveOutputDir(String moduleId, String moduleCategory, File input, File fallbackRoot) {
        String base = baseName(input);
        if (isRememberModuleOutput()) {
            File mem = moduleOutputDir(moduleId);
            if (mem != null) return base == null ? mem : new File(mem, base);
        }
        return previewOutputDir(bucketOf(moduleId, moduleCategory), base, fallbackRoot);
    }

    /**
     * 预览/兜底路径：不走记忆，只按"总根目录 + 分类开关 + 文件名主干"拼。
     * {@code sampleBase == null} 返回容器目录本身。
     */
    public File previewOutputDir(String bucket, String sampleBase, File fallbackRoot) {
        File dir = rootOr(fallbackRoot);
        if (bucket != null && isClassify(bucket)) dir = new File(dir, bucket);
        return sampleBase == null ? dir : new File(dir, sampleBase);
    }

    /**
     * 模块 → 分类桶。认不出就返回 null（该模块的导出直接落在总根目录下，不硬塞进三类里）。
     *
     * <p>先按模块 id 认（id 稳定、不受文案改动影响），再退到分类文本关键字。
     */
    public static String bucketOf(String moduleId, String moduleCategory) {
        String id = moduleId == null ? "" : moduleId.toLowerCase();
        String c = moduleCategory == null ? "" : moduleCategory;

        if (id.contains("strings") || c.contains(Lang.t("word.copy")) || c.contains(Lang.t("word.text"))) return BUCKET_TEXT;
        if (c.contains(Lang.t("word.firmware")) || c.contains(Lang.t("word.resourcePack"))) return BUCKET_FIRMWARE;
        if (id.contains("bmp") || id.contains("rkrs")) return BUCKET_IMAGES;
        if (c.contains(Lang.t("word.picture")) || c.contains(Lang.t("word.image"))) return BUCKET_IMAGES;
        return null;
    }

    /** 输入文件/目录的主干名（去扩展名）；null 或无名返回 null。 */
    public static String baseName(File input) {
        if (input == null) return null;
        String n = input.getName();
        if (n == null || n.isEmpty()) return null;
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        return n.isEmpty() ? null : n;
    }

    /** 恢复默认：清空全部设置项与模块记忆。 */
    public void resetToDefaults() {
        removeKeysWithPrefix("");
        flush();
    }

    private void removeKeysWithPrefix(String prefix) {
        try {
            List<String> hit = new ArrayList<String>();
            for (String k : prefs.keys()) {
                if (k.startsWith(prefix)) hit.add(k);
            }
            for (String k : hit) prefs.remove(k);
        } catch (BackingStoreException ignored) {
            // 节点不可读时无需处理
        }
    }

    private void flush() {
        try {
            prefs.flush();
        } catch (BackingStoreException ignored) {
            // 写盘失败不阻断交互，下次操作再试
        }
    }
}
