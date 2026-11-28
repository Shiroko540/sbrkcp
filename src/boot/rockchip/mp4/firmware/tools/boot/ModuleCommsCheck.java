package rockchip.mp4.firmware.tools.boot;

import java.util.ArrayList;
import java.util.List;
import rockchip.mp4.firmware.tools.core.i18n.Lang;
import rockchip.mp4.firmware.tools.api.FirmwareModule;
import rockchip.mp4.firmware.tools.api.HostRegistry;
import rockchip.mp4.firmware.tools.api.ImageHost;
import rockchip.mp4.firmware.tools.api.ModuleInfo;
import rockchip.mp4.firmware.tools.api.ResourceSink;

/**
 * 启动期「模块间通信」自检。
 * <p>
 * 位置：主界面窗口已经弹出、模块面板尚未装配（buildModules）之前执行，
 * 相当于「先确认各模块能互相说话，再去自检/装配各自的面板」。
 * <p>
 * 检测范围（全部为只读握手，不读固件样本、不写盘、不建面板）：
 * <ol>
 *   <li>模块元数据握手：逐个调用 info()，确认 id / name / version 可用；</li>
 *   <li>契约一致性：ServiceLoader 拿到的实例 id 与 info().id 是否一致、apiVersion 是否与本 boot 匹配；</li>
 *   <li>跨模块能力链路 · 图片宿主：HostRegistry.imageHost() 是否可解析（模块提供或 core 兜底），id() 是否可调用；</li>
 *   <li>跨模块能力链路 · 资源投递口：HostRegistry.resourceSink() 是否存在且 id() 可调用（strings 模块装载是否生效）；</li>
 *   <li>汇总：PASS / WARN / FAIL 计数。</li>
 * </ol>
 * 全部结果以中文逐行写入主窗口日志区，进度由 sink 逐步上报。
 */
public final class ModuleCommsCheck {

    /** 自检进度与日志回调；可为 null（此时静默执行）。 */
    public interface Sink {
        void step(int done, int total, String message);

        void log(String line);
    }

    private ModuleCommsCheck() {
    }

    /**
     * @param entries 已由 ModuleLoader 加载的条目（含失败项）
     * @param sink    进度/日志回调
     * @return 单行汇总文本（同时已逐行写入 sink）
     */
    public static String run(List<ModuleLoader.Entry> entries, Sink sink) {
        final Sink out = sink == null ? new SilentSink() : sink;
        List<ModuleLoader.Entry> list = entries == null ? new ArrayList<ModuleLoader.Entry>() : entries;

        int okCount = 0;
        for (ModuleLoader.Entry e : list) {
            if (e.ok()) okCount++;
        }
        // 每个模块 2 项 + 图片宿主 + 资源投递口 + 汇总
        final int total = okCount * 2 + 3;

        int pass = 0;
        int warn = 0;
        int fail = 0;
        int done = 0;

        out.log(Lang.t("comms.begin", okCount, list.size() - okCount));

        // ---- 1. 元数据握手 ----
        for (ModuleLoader.Entry e : list) {
            if (!e.ok()) continue;
            done++;
            String who = moduleLabel(e);
            String label = Lang.t("comms.step.meta", who);
            String problem = metaProblem(e);
            if (problem == null) {
                pass++;
                out.log(Lang.t("comms.pass", done, total, label));
            } else {
                fail++;
                out.log(Lang.t("comms.fail", done, total, label, problem));
            }
            out.step(done, total, Lang.t("comms.step.metaRun", who));
        }

        // ---- 2. 契约一致性 ----
        for (ModuleLoader.Entry e : list) {
            if (!e.ok()) continue;
            done++;
            String who = moduleLabel(e);
            String label = Lang.t("comms.step.contract", who);
            String problem = contractProblem(e);
            if (problem == null) {
                pass++;
                out.log(Lang.t("comms.pass", done, total, label));
            } else {
                fail++;
                out.log(Lang.t("comms.fail", done, total, label, problem));
            }
            out.step(done, total, Lang.t("comms.step.contractRun", who));
        }

        // ---- 3. 图片宿主链路（fuckbmp0 → HostRegistry → 容器模块） ----
        done++;
        {
            String label = Lang.t("comms.label.imageHost");
            String problem = null;
            String who = Lang.t("common.none");
            try {
                ImageHost host = HostRegistry.imageHost();
                if (host == null) {
                    problem = Lang.t("comms.imageHostNull");
                } else {
                    who = String.valueOf(host.id());
                    if (who == null || who.isEmpty() || "null".equals(who)) problem = Lang.t("comms.imageHostEmptyId");
                }
            } catch (Throwable t) {
                problem = Lang.t("comms.imageHostError", t);
            }
            if (problem == null) {
                pass++;
                if ("core".equals(who)) {
                    out.log(Lang.t("comms.passCore", done, total, label));
                } else {
                    out.log(Lang.t("comms.passBy", done, total, label, who));
                }
                if ("core".equals(who)) warn++;
            } else {
                fail++;
                out.log(Lang.t("comms.fail", done, total, label, problem));
            }
            out.step(done, total, Lang.t("comms.step.imageHostRun"));
        }

        // ---- 4. 资源投递口链路（容器模块 → ResourceSink → strings 面板） ----
        done++;
        {
            String label = Lang.t("comms.label.sink");
            String problem = null;
            String who = null;
            try {
                ResourceSink sinkS = HostRegistry.resourceSink();
                if (sinkS == null) {
                    if (hasModule(list, "strings")) problem = Lang.t("comms.sinkMissing");
                    else problem = Lang.t("comms.sinkNoModule");
                } else {
                    who = sinkS.id();
                    if (who == null || who.isEmpty()) problem = Lang.t("comms.sinkEmptyId");
                }
            } catch (Throwable t) {
                problem = Lang.t("comms.sinkError", t);
            }
            if (problem == null) {
                pass++;
                out.log(Lang.t("comms.passBy", done, total, label, who));
            } else if (hasModule(list, "strings")) {
                fail++;
                out.log(Lang.t("comms.fail", done, total, label, problem));
            } else {
                warn++;
                out.log(Lang.t("comms.warn", done, total, label, problem));
            }
            out.step(done, total, Lang.t("comms.step.sinkRun"));
        }

        // ---- 5. 汇总 ----
        done++;
        String summary = Lang.t("comms.summary", pass, warn, fail, okCount);
        out.log(Lang.t("comms.summaryLog", done, total, summary));
        out.step(done, total, Lang.t("comms.step.done"));
        return summary;
    }

    /** 元数据握手：info() 可调用且关键字段非空。返回 null 表示通过。 */
    private static String metaProblem(ModuleLoader.Entry e) {
        try {
            ModuleInfo mi = e.module.info();
            if (mi == null) return Lang.t("comms.infoNull");
            if (mi.id == null || mi.id.trim().isEmpty()) return Lang.t("comms.infoIdEmpty");
            if (mi.name == null || mi.name.trim().isEmpty()) return Lang.t("comms.infoNameEmpty");
            if (mi.version == null || mi.version.trim().isEmpty()) return Lang.t("comms.infoVersionEmpty");
            return null;
        } catch (Throwable t) {
            return Lang.t("comms.infoError", t);
        }
    }

    /** 契约一致性：ServiceLoader 实例 id 与 info().id 一致，apiVersion 与 boot 匹配。返回 null 表示通过。 */
    private static String contractProblem(ModuleLoader.Entry e) {
        try {
            ModuleInfo mi = e.module.info();
            if (mi == null) return Lang.t("comms.infoNull");
            if (e.id != null && !e.id.equals("-") && !e.id.equals(mi.id)) {
                return Lang.t("comms.idMismatch", e.id, mi.id);
            }
            if (mi.apiVersion != ModuleLoader.API_VERSION) {
                return "apiVersion=" + mi.apiVersion + "，boot=" + ModuleLoader.API_VERSION;
            }
            return null;
        } catch (Throwable t) {
            return Lang.t("comms.infoError", t);
        }
    }

    private static boolean hasModule(List<ModuleLoader.Entry> list, String id) {
        for (ModuleLoader.Entry e : list) {
            if (!e.ok()) continue;
            try {
                FirmwareModule m = e.module;
                if (m != null && id.equalsIgnoreCase(m.info().id)) return true;
            } catch (Throwable ignored) {
                // 单个模块 info() 异常不影响整体判定
            }
        }
        return false;
    }

    /** 展示用模块名：优先 info().name（如「BMP0 / RKRS 图片解包」），退化到 jar 名。 */
    private static String moduleLabel(ModuleLoader.Entry e) {
        try {
            ModuleInfo mi = e.module.info();
            if (mi != null && mi.name != null && !mi.name.trim().isEmpty()) return mi.name.trim();
        } catch (Throwable ignored) {
            // info() 异常时退回 jar 名，由契约检查负责报错
        }
        String jar = safeJar(e);
        return jar.endsWith(".jar") ? jar.substring(0, jar.length() - 4) : jar;
    }

    private static String safeJar(ModuleLoader.Entry e) {
        return e.jar == null ? "-" : e.jar.getName();
    }

    private static final class SilentSink implements Sink {
        @Override
        public void step(int done, int total, String message) {
        }

        @Override
        public void log(String line) {
        }
    }
}
