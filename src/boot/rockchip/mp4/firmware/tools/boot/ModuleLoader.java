package rockchip.mp4.firmware.tools.boot;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.ServiceLoader;
import rockchip.mp4.firmware.tools.api.FirmwareModule;
import rockchip.mp4.firmware.tools.api.HostRegistry;
import rockchip.mp4.firmware.tools.api.ImageHost;
import rockchip.mp4.firmware.tools.api.ResourceSink;

/**
 * 模块扫描与加载。每个 jar 一个独立 URLClassLoader，父委托到 boot 的加载器，
 * 这样一个坏 jar 不会拖垮同批次其他模块。
 */
public final class ModuleLoader {

    /** API 主版本：只在接口不兼容变更时 +1。 */
    public static final int API_VERSION = 2;

    public static final class Entry {
        public final File jar;
        public FirmwareModule module;   // null = 加载失败
        public String id = "-";
        public String name;
        public String error;

        Entry(File jar) {
            this.jar = jar;
            this.name = jar.getName();
        }

        public boolean ok() {
            return module != null;
        }
    }

    private ModuleLoader() {
    }

    public static List<Entry> load(File baseDir) {
        List<Entry> out = new ArrayList<>();
        // 整批共享：同一 provider 类只登记一次，跨 jar 生效
        Set<String> claimed = new HashSet<>();
        for (String sub : new String[]{"main", "other"}) {
            File dir = new File(baseDir, sub);
            File[] jars = dir.listFiles(f -> f.isFile() && !f.isHidden()
                    && f.getName().toLowerCase().endsWith(".jar"));
            if (jars == null) continue;
            Arrays.sort(jars);   // 稳定顺序，不依赖文件系统返回序
            for (File jar : jars) out.addAll(loadOne(jar, claimed));
        }
        // 重复 id：后加载的标冲突
        Set<String> ids = new HashSet<>();
        for (Entry e : out) {
            if (!e.ok()) continue;
            String id = e.module.info().id;
            if (!ids.add(id)) {
                e.error = Lang.t("loader.err.idDup", e.jar.getName(), id);
                e.module = null;
            }
        }

        // 跨模块能力登记：图片宿主（fuckbmp0）/ 资源表投递口（strings）。
        // 容器模块只认 api 接口，注册在这里完成，模块 jar 之间零编译依赖。
        HostRegistry.clear();
        for (Entry e : out) {
            if (!e.ok()) continue;
            if (e.module instanceof ImageHost) {
                HostRegistry.registerImageHost((ImageHost) e.module);
            }
            if (e.module instanceof ResourceSink) {
                HostRegistry.registerResourceSink((ResourceSink) e.module);
            }
        }
        return out;
    }

    /**
     * 只按 jar 自身 META-INF/services 声明的类名逐个实例化，不交给 ServiceLoader。
     * <p>
     * 原因：打成 EXE 时 jpackage 会把 app 目录下所有模块 jar 都塞进 app.classpath，
     * ServiceLoader.load(FirmwareModule.class, cl) 会先经 parent 扫到<em>全部</em>模块，
     * 于是每个 jar 循环里都登记了所有模块 —— jar 列全显示成第一个 jar 名，
     * 后几轮又被状态判定为「id 冲突」刷出一串（失败）行。
     * 直接读该 jar 的服务声明，一个 jar 只登记它自己声明的实现。
     */
    private static List<Entry> loadOne(File jar, Set<String> claimed) {
        Entry e = new Entry(jar);
        try {
            List<String> providerNames = providerNames(jar);
            if (providerNames.isEmpty()) {
                e.error = Lang.t("loader.err.noServices");
                return java.util.Collections.singletonList(e);
            }
            ClassLoader cl = new URLClassLoader(
                    new URL[]{jar.toURI().toURL()},
                    FirmwareModule.class.getClassLoader());
            List<Entry> many = new ArrayList<>();
            for (String cn : providerNames) {
                if (!claimed.add(cn)) continue;   // 已由前一个 jar 登记，跳过
                Entry x = new Entry(jar);
                Object o;
                try {
                    o = Class.forName(cn, true, cl).getDeclaredConstructor().newInstance();
                } catch (Throwable t) {
                    x.error = Lang.t("loader.err.instantiate", cn, t);
                    many.add(x);
                    continue;
                }
                if (!(o instanceof FirmwareModule)) {
                    x.error = Lang.t("loader.err.notModule", cn);
                    many.add(x);
                    continue;
                }
                FirmwareModule m = (FirmwareModule) o;
                x.module = m;
                x.id = m.info().id;
                x.name = m.info().name;
                if (m.info().apiVersion != API_VERSION) {
                    x.error = Lang.t("comms.apiTooNew", m.info().apiVersion, API_VERSION);
                    x.module = null;
                }
                many.add(x);
            }
            if (many.isEmpty()) {
                e.error = Lang.t("loader.err.dupProvider");
                return java.util.Collections.singletonList(e);
            }
            return many;
        } catch (Throwable t) {   // ServiceConfigurationError 是 Error，必须 catch Throwable
            e.error = Lang.t("loader.err.loadFail", t);
            e.module = null;
            return java.util.Collections.singletonList(e);
        }
    }

    /** 解析 jar 内 META-INF/services/&lt;FirmwareModule&gt; 里的实现类名（已去注释与空行）。 */
    private static List<String> providerNames(File jar) throws java.io.IOException {
        List<String> out = new ArrayList<>();
        String res = "META-INF/services/" + FirmwareModule.class.getName();
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(jar)) {
            java.util.zip.ZipEntry ze = zf.getEntry(res);
            if (ze == null) return out;
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(zf.getInputStream(ze), "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) {
                    int hash = line.indexOf('#');
                    if (hash >= 0) line = line.substring(0, hash);
                    line = line.trim();
                    if (!line.isEmpty() && !out.contains(line)) out.add(line);
                }
            }
        } catch (java.util.zip.ZipException ze) {
            throw new java.io.IOException(Lang.t("loader.err.badJar", jar.getName()), ze);
        }
        return out;
    }

    public static FirmwareModule find(List<Entry> entries, String id) {
        for (Entry e : entries) {
            if (e.ok() && e.module.info().id.equalsIgnoreCase(id)) return e.module;
        }
        return null;
    }

    public static String summary(List<Entry> entries) {
        int ok = 0;
        int bad = 0;
        for (Entry e : entries) {
            if (e.ok()) ok++;
            else bad++;
        }
        return Lang.t("loader.summary", ok, bad);
    }
}
