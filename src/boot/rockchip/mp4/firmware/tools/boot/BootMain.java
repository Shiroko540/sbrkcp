package rockchip.mp4.firmware.tools.boot;


import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.io.File;
import java.util.List;
import javax.swing.SwingUtilities;
import rockchip.mp4.firmware.tools.api.ProgressListener;
import rockchip.mp4.firmware.tools.api.FirmwareModule;
import rockchip.mp4.firmware.tools.api.UnpackOptions;
import rockchip.mp4.firmware.tools.api.UnpackResult;
import rockchip.mp4.firmware.tools.core.settings.SettingsStorage;
import rockchip.mp4.firmware.tools.core.text.StringsRunner;

/** 唯一入口。无参 → GUI；带参 → headless CLI。 */
public final class BootMain {

    public static void main(String[] args) {
        File baseDir = baseDir();
        // 界面语言：先在 baseDir/launages 与 jar 内 launages 中定位词表，再套用上次保存的语言。
        Lang.setBaseDir(baseDir.getAbsolutePath());
        // -Dfwt.locale 优先（测试/临时切换），否则用上次保存的语言。
        String prop = System.getProperty("fwt.locale");
        String savedLang = (prop != null && !prop.trim().isEmpty())
                ? prop.trim() : new SettingsStorage().getLocale();
        if (!savedLang.isEmpty()) Lang.setLocale(savedLang);
        LogBus bus = new LogBus();
        bus.addSink(System.out::println);

        String moduleId = null;
        String input = null;
        String output = null;
        boolean headless = false;
        boolean listOnly = false;
        boolean flip = false;
        boolean listModules = false;
        boolean selftest = false;
        boolean smoke = false;
        boolean showVersion = false;
        boolean stringsMode = false;
        boolean rockMode = false;
        boolean dedup = false;
        boolean strip = false;
        boolean quiet = false;
        int minLen = 0;
        int bareLimit = 0;
        // headless 单样本硬超时秒数：到点即中止并 dump 线程栈（事故整改 R6）
        int timeoutSec = 120;
        String stringsIn = null;
        String rockIn = null;
        String format = "csv";
        String lang = "both";
        String strategies = "";
        String samples = null;
        String guiFile = null;
        String rk26Targets = null;
        int splashMs = BootSplash.DEFAULT_MS;
        String err = null;

        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "--headless":
                    headless = true;
                    // 关键：CLI 的 --headless 必须同步成 AWT 的 headless 属性，
                    // 否则模块里基于 GraphicsEnvironment.isHeadless() 的判断会失效，
                    // 进而在无事件线程的环境里 invokeAndWait 弹窗 -> 永久阻塞。
                    System.setProperty("java.awt.headless", "true");
                    break;
                case "--list":
                    listOnly = true;
                    break;
                case "--flip":
                    flip = true;
                    break;
                case "--list-modules":
                    listModules = true;
                    break;
                case "--selftest":
                    selftest = true;
                    break;
                case "--smoke":
                    smoke = true;
                    break;
                case "--version":
                    showVersion = true;
                    break;
                case "--module":
                    if (i + 1 < args.length) moduleId = args[++i];
                    else err = Lang.t("cli.err.missingArg", "module");
                    break;
                case "--in":
                    if (i + 1 < args.length) input = args[++i];
                    else err = Lang.t("cli.err.missingArg", "in");
                    break;
                case "--out":
                    if (i + 1 < args.length) output = args[++i];
                    else err = Lang.t("cli.err.missingArg", "out");
                    break;
                case "--samples":
                    if (i + 1 < args.length) samples = args[++i];
                    else err = Lang.t("cli.err.missingArg", "samples");
                    break;
                case "--format":
                    if (i + 1 < args.length) format = args[++i];
                    else err = Lang.t("cli.err.missingArg", "format");
                    break;
                case "--lang":
                    if (i + 1 < args.length) lang = args[++i];
                    else err = Lang.t("cli.err.missingArg", "lang");
                    break;
                case "--strategies":
                    if (i + 1 < args.length) strategies = args[++i];
                    else err = Lang.t("cli.err.missingArg", "strategies");
                    break;
                case "--min-len":
                    if (i + 1 < args.length) {
                        try {
                            minLen = Integer.parseInt(args[++i].trim());
                        } catch (NumberFormatException nfe) {
                            err = Lang.t("cli.err.needInt", "min-len");
                        }
                    } else {
                        err = Lang.t("cli.err.missingArg", "min-len");
                    }
                    break;
                case "--bare-limit":
                    if (i + 1 < args.length) {
                        try {
                            bareLimit = Integer.parseInt(args[++i].trim());
                        } catch (NumberFormatException nfe) {
                            err = Lang.t("cli.err.needInt", "bare-limit");
                        }
                    } else {
                        err = Lang.t("cli.err.missingArg", "bare-limit");
                    }
                    break;
                case "--dedup":
                    dedup = true;
                    break;
                case "--no-dedup":
                    dedup = false;
                    break;
                case "--strip":
                    strip = true;
                    break;
                case "--rk26-targets":
                    if (i + 1 < args.length) rk26Targets = args[++i];
                    else err = Lang.t("cli.err.missingArg", "rk26-targets");
                    break;
                case "--quiet":
                    quiet = true;
                    break;
                case "--no-splash":
                    splashMs = 0;
                    break;
                case "--splash-ms":
                    if (i + 1 < args.length) {
                        try {
                            splashMs = Integer.parseInt(args[++i].trim());
                            if (splashMs < 0) splashMs = 0;
                        } catch (NumberFormatException nfe) {
                            err = Lang.t("cli.err.needMs");
                        }
                    } else {
                        err = Lang.t("cli.err.missingArg", "splash-ms");
                    }
                    break;
                case "--timeout":
                    if (i + 1 < args.length) {
                        try {
                            timeoutSec = Integer.parseInt(args[++i].trim());
                            if (timeoutSec < 5) timeoutSec = 5;
                        } catch (NumberFormatException nfe) {
                            err = Lang.t("cli.err.needSec");
                        }
                    } else {
                        err = Lang.t("cli.err.missingArg", "timeout");
                    }
                    break;
                default:
                    if (a.startsWith("--")) err = Lang.t("cli.err.unknown", a);
                    else if ("strings".equalsIgnoreCase(a)) stringsMode = true;
                else if ("rock".equalsIgnoreCase(a)) rockMode = true;
                else if (rockMode && rockIn == null) rockIn = a;
                    else if (stringsMode) stringsIn = a;
                    else guiFile = a;
            }
            if (err != null) break;
        }

        if (err != null) {
            System.err.println(err);
            usage();
            System.exit(2);
        }
        if (!headless && !listModules && !selftest && input == null && (moduleId != null || output != null)) {
            System.err.println(Lang.t("cli.err.headless"));
            usage();
            System.exit(2);
        }

        if (showVersion) {
            System.out.println(Version.title() + "  channel=" + Version.CHANNEL
                    + "  api=" + ModuleLoader.API_VERSION
                    + "  java=" + System.getProperty("java.version"));
            System.exit(0);
        }

        if (rockMode) {
            RockCli.Options ro = new RockCli.Options();
            ro.input = rockIn == null ? null : new File(rockIn);
            ro.out = output == null ? null : new File(output);
            ro.quiet = quiet;
            int rcode = RockCli.run(ro);
            if (!headless) { }
            System.exit(rcode);
        }
        if (stringsMode) {
            List<ModuleLoader.Entry> all = ModuleLoader.load(baseDir);
            StringsRunner.Options so = new StringsRunner.Options();
            so.input = stringsIn == null ? null : new File(stringsIn);
            so.outDir = output == null ? null : new File(output);
            so.module = moduleId == null ? "" : moduleId;
            for (ModuleLoader.Entry e : all) {
                if (e.module != null && e.id != null && e.id.equalsIgnoreCase(so.module)) {
                    so.moduleImpl = e.module;
                    break;
                }
            }
            if (!so.module.isEmpty() && so.moduleImpl == null) {
                System.err.println(Lang.t("cli.err.moduleMissing", so.module));
                System.exit(3);
            }
            so.formats = format;
            so.lang = lang;
            so.dedup = dedup;
            so.strip = strip;
            so.strategies = strategies;
            so.minLen = minLen;
            so.bareLimit = bareLimit;
            so.quiet = quiet;
            int code = StringsRunner.run(so, new StringsRunner.Log() {
                @Override
                public void line(String s) {
                    System.out.println(s);
                }
            });
            System.exit(code);
        }

        List<ModuleLoader.Entry> entries = ModuleLoader.load(baseDir);

        if (listModules) {
            System.out.println(Version.title() + "  (api " + ModuleLoader.API_VERSION + ")");
            System.out.println("baseDir = " + baseDir.getAbsolutePath());
            for (ModuleLoader.Entry e : entries) {
                if (e.ok()) {
                    System.out.printf("  OK   %-12s %-10s api=%d  %s%n",
                            e.module.info().id, e.module.info().version,
                            e.module.info().apiVersion, e.jar.getName());
                } else {
                    System.out.printf("  FAIL %-12s %s  (%s)%n", "-", e.jar.getName(), e.error);
                }
            }
            System.out.println(ModuleLoader.summary(entries));
            System.exit(0);
        }

        if (selftest) {
            File dir = samples == null ? new File(baseDir, "samples") : new File(samples);
            int code = SelfTest.run(entries, dir);
            System.exit(code);
        }

        if (headless) {
            System.exit(runHeadless(entries, baseDir, moduleId, input, output, listOnly, flip, rk26Targets, bus, timeoutSec));
        }

        if (smoke) {
            try {
                final String sample = smokeSample(baseDir, input);
                MainFrame.applyLookAndFeel();
                MainFrame[] ref = new MainFrame[1];
                final long[] vis = new long[1];
                SwingUtilities.invokeAndWait(() -> {
                    long t0 = System.currentTimeMillis();
                    MainFrame f = new MainFrame(entries, baseDir, bus);
                    f.setVisible(true);
                    vis[0] = f.isShowing() ? System.currentTimeMillis() - t0 : -1L;
                    ref[0] = f;
                });
                // 冒烟不显示启动画面（省时间），但要走同一套 bootstrap：
                // 通信自检 → 装配模块面板，否则左栏为空、切换与「开始解包」都无从触发。
                ref[0].bootstrap(null);
                ref[0].awaitBootstrap(15000L);
                SwingUtilities.invokeAndWait(() -> ref[0].smokeAndDispose(20, 900, sample));
                long t0 = System.currentTimeMillis();
                while (ref[0] != null && ref[0].isDisplayable()
                        && System.currentTimeMillis() - t0 < 20000) {
                    Thread.sleep(150);
                }
                Thread.sleep(300);
                int live = 0;
                StringBuilder leak = new StringBuilder();
                for (Thread th : Thread.getAllStackTraces().keySet()) {
                    if (th.isAlive() && !th.isDaemon() && th != Thread.currentThread()
                            && !isFrameworkThread(th.getName())) {
                        live++;
                        leak.append(live == 1 ? "" : ",").append(th.getName());
                    }
                }
                System.out.println(Lang.t("cli.smoke.done", ModuleLoader.summary(entries), vis[0],
                sample == null ? Lang.t("common.none") : new File(sample).getName(),
                live + (live == 0 ? "" : " [" + leak + "]")));
                System.out.println(Lang.t("cli.comms.line", ref[0].commsReport()));
                System.exit(live == 0 ? 0 : 4);
            } catch (Throwable t) {
                System.err.println(Lang.t("cli.smoke.fail", t));
                System.exit(4);
            }
        }

        final String pre = guiFile;
        final int splash = splashMs;
        SwingUtilities.invokeLater(() -> {
            MainFrame.applyLookAndFeel();
            // 1) 开屏：boot.png 铺满无边框启动窗口，底部状态带外显自检进度
            final BootSplash sp = splash > 0 ? BootSplash.show(baseDir) : null;
            if (sp != null) sp.status(Lang.t("splash.preparing"), 0, 0);
            // 2) 开屏期间后台跑「模块间通信」自检，逐项把文字外显到启动画面上
            Thread worker = new Thread(() -> {
                final long t0 = System.currentTimeMillis();
                final java.util.List<String> lines =
                        java.util.Collections.synchronizedList(new java.util.ArrayList<String>());
                String report;
                try {
                    if (sp != null) {
                        Thread.sleep(260L); // 先让开屏图完整画出来
                    }
                    report = ModuleCommsCheck.run(entries, new ModuleCommsCheck.Sink() {
                        @Override
                        public void step(int done, int total, String message) {
                            if (sp != null) {
                                sp.status(message, done, total);
                                // 节流：每项自检文字在开屏上停留到可读
                                try {
                                    Thread.sleep(120L);
                                } catch (InterruptedException ignored) {
                                    Thread.currentThread().interrupt();
                                }
                            }
                        }

                        @Override
                        public void log(String line) {
                            lines.add(line);
                        }
                    });
                } catch (Throwable ex) {
                    report = Lang.t("cli.comms.bad", ex);
                    lines.add(Lang.t("cli.comms.tag", report));
                }
                // 3) 开屏至少停留 splashMs（自检更快就等满，自检更慢就以自检为准）
                long rest = splash - (System.currentTimeMillis() - t0);
                if (sp != null && rest > 0) {
                    try {
                        Thread.sleep(rest);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
                final String rep = report;
                SwingUtilities.invokeLater(() -> {
                    if (sp != null) sp.close();
                    // 4) 开屏结束，弹出主界面
                    MainFrame f = new MainFrame(entries, baseDir, bus);
                    f.setLocationRelativeTo(null);
                    f.setVisible(true);
                    // 5) 主界面弹出后装配模块面板，并把开屏阶段的自检明细落到日志区
                    f.assemble(lines, () -> {
                        if (pre != null) f.openFileByExt(new File(pre), true);
                    });
                    if (rep != null) System.out.println(Lang.t("cli.comms.tag", rep));
                });
            }, "startup-splash");
            worker.setDaemon(true);
            worker.start();
        });
    }

    private static void usage() {
        System.out.println(Lang.t("usage.header"));
        System.out.println(Lang.t("usage.l1"));
        System.out.println(Lang.t("usage.l2"));
        System.out.println(Lang.t("usage.l3"));
        System.out.println(Lang.t("usage.l4"));
        System.out.println(Lang.t("usage.l5"));
        System.out.println(Lang.t("usage.l6"));
        System.out.println(Lang.t("usage.l7"));
        System.out.println(Lang.t("usage.l8"));
        System.out.println(Lang.t("usage.l9"));
        System.out.println("        [--lang cn|en|both] [--dedup|--no-dedup] [--strip] [--strategies S1,S4] [--min-len N] [--bare-limit N] [--quiet]");
        System.out.println(Lang.t("usage.l10"));
        System.out.println(Lang.t("usage.l11"));
        System.out.println(Lang.t("usage.l12"));
        System.out.println(Lang.t("usage.l13"));
        System.out.println(Lang.t("usage.exit"));
    }

    /** 超时现场取证：全线程状态 + 栈，等价于一把 jstack，免得再去手工抓。 */
    private static void dumpThreads() {
        for (java.util.Map.Entry<Thread, StackTraceElement[]> e
                : Thread.getAllStackTraces().entrySet()) {
            Thread th = e.getKey();
            System.err.println("  \"" + th.getName() + "\" daemon=" + th.isDaemon()
                    + " state=" + th.getState());
            for (StackTraceElement s : e.getValue()) {
                System.err.println("      at " + s);
            }
        }
    }

    /** JVM / AWT 自带的非守护线程不算应用泄漏，只盯我们自己起的线程。 */
    private static boolean isFrameworkThread(String name) {
        if (name == null) return true;
        String[] prefixes = {"AWT-", "Java2D", "TimerQueue", "Image Fetcher", "DestroyJavaVM",
            "Reference Handler", "Finalizer", "Signal Dispatcher", "Common-Cleaner",
            "Notification Thread", "AppKit", "process reaper"};
        for (String p : prefixes) {
            if (name.startsWith(p)) return true;
        }
        return false;
    }

    /** 冒烟用样本：优先 --in，其次 dist 同级的 samples/OPPOS9.RKW。 */
    private static String smokeSample(File baseDir, String input) {
        if (input != null && !input.isEmpty()) return input;
        File root = baseDir == null ? null : baseDir.getParentFile();
        if (root != null) {
            File cand = new File(new File(root, "samples"), "OPPOS9.RKW");
            if (cand.isFile()) return cand.getAbsolutePath();
        }
        return null;
    }

    private static int runHeadless(List<ModuleLoader.Entry> entries, File baseDir, String moduleId,
                                   String input, String output, boolean listOnly, boolean flip,
                                   String rk26Targets, LogBus bus, int timeoutSec) {
        if (moduleId == null || input == null || output == null) {
            System.err.println(Lang.t("cli.err.headlessSimple"));
            usage();
            return 2;
        }
        FirmwareModule m = ModuleLoader.find(entries, moduleId);
        if (m == null) {
            System.err.println(Lang.t("cli.err.moduleMissing", moduleId));
            for (ModuleLoader.Entry e : entries) {
                if (!e.ok()) System.err.println("  " + e.jar.getName() + " -> " + e.error);
            }
            return 3;
        }
        File in = new File(input);
        File out = new File(output);
        if (!in.isFile()) {
            System.err.println(Lang.t("cli.err.inMissing", in));
            return 2;
        }
        // 输出目录由模块自己创建（RK26 取消时不得建目录这一条依赖它），这里不再预建。

        UnpackOptions opt = new UnpackOptions();
        opt.listOnly = listOnly;
        opt.flip = flip;
        opt.rk26Targets = rk26Targets;

        ProgressListener p = new ProgressListener() {
            @Override
            public void log(String line) {
                bus.log(line);
            }

            @Override
            public void progress(int percent, String message) {
                if (message != null && percent % 10 == 0) bus.log("[" + percent + "%] " + message);
            }

            @Override
            public boolean isCancelled() {
                return false;
            }
        };

        // 硬超时护栏（事故整改 R6）：模块一旦再次阻塞，到点自己退出并留下线程栈，
        // 不再用"把超时调大"换掉故障（上次 120 s → 600 s 就是这么被拖住的）。
        final UnpackResult[] ref = new UnpackResult[1];
        final Throwable[] failure = new Throwable[1];
        Thread worker = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    ref[0] = m.unpack(in, out, p, opt);
                } catch (Throwable t) {
                    failure[0] = t;
                }
            }
        }, "unpack-worker");
        worker.setDaemon(true);
        long t0 = System.currentTimeMillis();
        worker.start();
        try {
            worker.join(timeoutSec * 1000L);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
        if (worker.isAlive()) {
            System.err.println(Lang.t("cli.err.timeout", moduleId, (System.currentTimeMillis() - t0)));
            dumpThreads();
            System.err.println(Lang.t("cli.err.timeoutHint"));
            return 8;
        }
        if (failure[0] != null) {
            System.err.println(Lang.t("cli.err.unpackFail", failure[0]));
            failure[0].printStackTrace();
            return 4;
        }
        UnpackResult r = ref[0];
        if (r == null) {
            System.err.println(Lang.t("cli.err.nullResult"));
            return 4;
        }
        if (!listOnly) {
            File rep = new File(out, "unpack_report.txt");
            if (rep.isFile()) bus.log(Lang.t("cli.log.report", rep.getAbsolutePath()));
        }
        bus.log(Lang.t("cli.log.resultHead"));
        bus.log(Lang.t("cli.log.result", r.moduleId, r.kind, r.pngCount, r.fileCount, r.encrypted, r.cancelled));
        for (String n : r.notes) bus.log("  · " + n);
        return r.exitCode;
    }

    /** boot.jar 所在目录；开发期可用 -Dfwt.base 覆盖。 */
    private static File baseDir() {
        String override = System.getProperty("fwt.base");
        if (override != null && !override.isEmpty()) return new File(override);
        try {
            File loc = new File(BootMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            File d = loc.isFile() ? loc.getParentFile() : loc;
            File probe = d;
            for (int i = 0; i < 4 && probe != null; i++) {
                if (new File(probe, "main").isDirectory() || new File(probe, "other").isDirectory()) return probe;
                probe = probe.getParentFile();
            }
            return d;
        } catch (Exception e) {
            return new File(".");
        }
    }
}
