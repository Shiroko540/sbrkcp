package rockchip.mp4.firmware.tools.core.i18n;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 语言系统（i18n）唯一入口。
 *
 * <p>语言文件放在 {@code src/launages/<locale>.txt}，格式：</p>
 * <pre>
 * [head]
 * info=chinese
 * writer=澪晓洛
 * version=0.0.6
 * date=2026/11/22
 * [laun]
 * common.cancel=取消
 * </pre>
 *
 * <p>查找顺序：运行目录下 {@code launages/}（便于用户不改 jar 直接换文案）→
 * 项目 {@code src/launages/}（开发期）→ boot.jar 内 {@code launages/}（打包后兜底）。</p>
 *
 * <p>取不到当前语言时回落 {@code chinese}；再取不到直接返回 key 本身，
 * 任何情况下都不抛异常，避免因缺词条影响启动。</p>
 */
public final class Lang {

    /** 兜底语言（也是缺省语言）。 */
    public static final String FALLBACK = "chinese";

    /** 语言文件目录名（相对 classpath 根 / 运行目录 / src）。 */
    private static final String DIR = "launages";

    private static final Map<String, Map<String, String>> CACHE =
            new LinkedHashMap<String, Map<String, String>>();

    private static String locale = FALLBACK;

    /** 运行目录（dist 或安装目录），由 BootMain 注入；可为 null。 */
    private static String baseDir;

    private Lang() {
    }

    /**
     * 注入资源定位基准目录（通常是 boot.jar 所在目录）。
     *
     * <p>同时支持系统属性 {@code -Dfwt.locale=<locale>} 临时指定界面语言，
     * 便于命令行与自动化测试在不改用户设置的前提下切语言。</p>
     */
    public static void setBaseDir(String dir) {
        baseDir = dir;
        String p = System.getProperty("fwt.locale");
        if (p != null && !p.trim().isEmpty()) setLocale(p.trim());
    }

    /** 当前语言标识（即语言文件名去扩展名）。 */
    public static String locale() {
        return locale;
    }

    /**
     * 切换语言。文件不存在或无内容时保持原语言不变。
     *
     * @return 实际生效的语言标识
     */
    public static synchronized String setLocale(String name) {
        if (name == null) return locale;
        String n = name.trim();
        if (n.isEmpty()) return locale;
        Map<String, String> m = table(n);
        if (m.isEmpty()) return locale;
        locale = n;
        return locale;
    }

    /** 取文案；缺词条时回落中文，再缺返回 key 本身。 */
    public static String t(String key) {
        if (key == null) return "";
        Map<String, String> cur = curTable();
        String v = cur.get(key);
        if (v == null && !FALLBACK.equals(locale)) v = table(FALLBACK).get(key);
        return v == null ? key : v;
    }

    /** 取带占位符的文案，占位符写作 {0} / {1} …；多余参数忽略。 */
    public static String t(String key, Object... args) {
        String s = t(key);
        if (args == null || args.length == 0) return s;
        for (int i = 0; i < args.length; i++) {
            String v = args[i] == null ? "" : String.valueOf(args[i]);
            s = s.replace("{" + i + "}", v);
        }
        return s;
    }

    /** 取 {2} 这类高位占位符也能识别的格式化（用于未知个数参数）。 */
    public static String fmt(String pattern, Object... args) {
        String s = pattern == null ? "" : pattern;
        if (args == null) return s;
        for (int i = 0; i < args.length; i++) {
            String v = args[i] == null ? "" : String.valueOf(args[i]);
            s = s.replace("{" + i + "}", v);
        }
        return s;
    }

    /** 取语言文件头部元信息（[head] 段的键，如 info / writer / version / date）。 */
    public static String head(String key) {
        return t("head." + key);
    }

    /** 语言显示名（语言文件里的 lang.display），缺省用标识本身。 */
    public static String displayName(String id) {
        String v = table(id).get("lang.display");
        return v == null || v.isEmpty() ? id : v;
    }

    /** 已可用的语言标识列表（按文件名排序，chinese 恒在首位）。 */
    public static synchronized List<String> available() {
        List<String> names = new ArrayList<String>();
        for (File d : candidateDirs()) {
            File[] fs = d.listFiles();
            if (fs == null) continue;
            for (File f : fs) {
                String n = f.getName();
                if (!f.isFile() || !n.toLowerCase().endsWith(".txt")) continue;
                String id = n.substring(0, n.length() - 4);
                if (!names.contains(id)) names.add(id);
            }
        }
        // classpath 侧（打包后 jar 内）只能按已知名单探测，避免枚举 jar 条目失败
        for (String known : new String[]{"chinese", "english", "japanese"}) {
            if (!names.contains(known) && openStream(known) != null && !names.contains(known)) {
                names.add(known);
            }
        }
        names.remove(FALLBACK);
        List<String> out = new ArrayList<String>();
        out.add(FALLBACK);
        java.util.Collections.sort(names);
        out.addAll(names);
        return out;
    }

    // ================================================================ 内部

    private static Map<String, String> curTable() {
        Map<String, String> m = table(locale);
        return m.isEmpty() ? table(FALLBACK) : m;
    }

    private static synchronized Map<String, String> table(String name) {
        Map<String, String> cached = CACHE.get(name);
        if (cached != null) return cached;
        Map<String, String> m = parse(openStream(name));
        CACHE.put(name, m);
        return m;
    }

    /** 命中后可用 {@link #reload()} 让改动立即生效（开发期热改语言文件）。 */
    public static synchronized void reload() {
        CACHE.clear();
    }

    private static List<File> candidateDirs() {
        List<File> dirs = new ArrayList<File>();
        if (baseDir != null && !baseDir.isEmpty()) {
            dirs.add(new File(baseDir, DIR));
            File parent = new File(baseDir).getParentFile();
            if (parent != null) dirs.add(new File(new File(parent, "src"), DIR));
        }
        dirs.add(new File(DIR));
        dirs.add(new File(new File("src"), DIR));
        return dirs;
    }

    private static InputStream openStream(String name) {
        String file = name + ".txt";
        for (File d : candidateDirs()) {
            File f = new File(d, file);
            if (f.isFile()) {
                try {
                    return new FileInputStream(f);
                } catch (Exception ignored) {
                    // 换下一个候选
                }
            }
        }
        InputStream in = Lang.class.getClassLoader().getResourceAsStream(DIR + "/" + file);
        if (in != null) return in;
        return Lang.class.getResourceAsStream("/" + DIR + "/" + file);
    }

    private static Map<String, String> parse(InputStream in) {
        Map<String, String> m = new LinkedHashMap<String, String>();
        if (in == null) return m;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            String line;
            boolean headSection = false;
            while ((line = r.readLine()) != null) {
                String s = line.trim();
                if (s.isEmpty()) continue;
                if (s.startsWith("#") || s.startsWith(";")) continue;
                if (s.startsWith("[")) {
                    headSection = s.toLowerCase().startsWith("[head]");
                    continue;
                }
                int eq = s.indexOf('=');
                if (eq <= 0) continue;
                String k = s.substring(0, eq).trim();
                String v = unescape(s.substring(eq + 1));
                if (k.isEmpty()) continue;
                m.put(headSection ? "head." + k : k, v);
            }
        } catch (Exception ignored) {
            // 单个语言文件损坏不影响启动，按已读到的条目使用
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (Exception ignored) {
                }
            }
        }
        return m;
    }

    /** 支持 \n \t \\ 三种转义，其余原样保留。 */
    private static String unescape(String v) {
        if (v.indexOf('\\') < 0) return v;
        StringBuilder sb = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '\\' && i + 1 < v.length()) {
                char n = v.charAt(++i);
                if (n == 'n') sb.append('\n');
                else if (n == 't') sb.append('\t');
                else if (n == '\\') sb.append('\\');
                else sb.append('\\').append(n);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
