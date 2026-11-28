package rockchip.mp4.firmware.tools.boot;


import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.prefs.Preferences;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.UIManager;
import rockchip.mp4.firmware.tools.api.AbstractModulePanel;
import rockchip.mp4.firmware.tools.api.ModuleContext;
import rockchip.mp4.firmware.tools.api.FirmwareModule;
import rockchip.mp4.firmware.tools.core.settings.SettingsStorage;

/** 主窗口：模块列表 + CardLayout 面板 + 日志 + 状态栏 + 拖放。 */
public final class MainFrame extends JFrame {

    private final List<ModuleLoader.Entry> entries;
    private final File baseDir;
    private final LogBus bus;

    private final CardLayout cards = new CardLayout();
    private final JPanel cardHost = new JPanel(cards);
    private final Map<String, FirmwareModule> byId = new LinkedHashMap<>();
    private final Map<String, javax.swing.JComponent> panels = new LinkedHashMap<>();
    private final DefaultListModel<String> listModel = new DefaultListModel<>();
    private final JList<String> moduleList = new JList<>(listModel);
    private final JTextArea logArea = new JTextArea(8, 80);
    private final JLabel status = new JLabel(Lang.t("app.status.starting"));
    private final Preferences prefs = Preferences.userNodeForPackage(MainFrame.class);
    /** 通信自检进度条：只在 bootstrap 期间出现，装配完模块即隐藏。 */
    private final javax.swing.JProgressBar bootProgress = new javax.swing.JProgressBar(0, 100);
    /** bootstrap 完成信号，供 --smoke 等自动化路径等待。 */
    private final java.util.concurrent.CountDownLatch bootLatch = new java.util.concurrent.CountDownLatch(1);
    /** 最近一次通信自检的汇总文本。 */
    private volatile String commsReport = null;
    /** 设置存储（唯一读写入口）与设置窗口（独立窗口，单例复用）。 */
    private final SettingsStorage settings = new SettingsStorage();
    private SettingsWindow settingsWindow;
    private ModuleContext ctx;
    private final Map<String, String> moduleNames = new LinkedHashMap<>();

    public MainFrame(List<ModuleLoader.Entry> entries, File baseDir, LogBus bus) {
        super(Version.title() + "  —  " + Lang.t("app.title.suffix"));
        this.entries = new ArrayList<>(entries);
        this.baseDir = baseDir;
        this.bus = bus;
        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setSize(1100, 720);
        setMinimumSize(new Dimension(900, 560));
        applyWindowIcon();
        buildUi();
        restorePrefs();
        // 面板装配不再放在构造器里：窗口先弹出，再由 bootstrap() 先做模块间通信自检，
        // 自检通过后才 buildModules() 装配各模块面板（见 bootstrap）。
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                savePrefs();
            }

            @Override
            public void windowClosed(WindowEvent e) {
                // 关窗后进程完全退出：模块面板线程均为守护线程，无需额外处理
            }
        });
    }

    /** 窗口与任务栏/标题栏图标：优先 boot.jar 内 icon.png，其次项目 src\icon.png。 */
    private void applyWindowIcon() {
        java.awt.Image icon = BootAssets.iconImage("icon.png", baseDir);
        if (icon != null) {
            setIconImage(icon);
        } else {
            System.err.println(Lang.t("icon.missing"));
        }
    }

    /**
     * 主界面已弹出后的启动流程：先在后台线程做「模块间通信」自检（进度写状态栏进度条 +
     * 日志区逐行输出），自检结束后再回到 EDT 装配各模块面板，最后执行 whenReady。
     * <p>
     * 顺序是刻意的：窗口 → 通信自检 → 模块面板（各模块自身的初始化/自检）。
     */
    public void bootstrap(final Runnable whenReady) {
        Thread t = new Thread(() -> {
            try {
                SwingUtilities.invokeLater(() -> {
                    bootProgress.setValue(0);
                    bootProgress.setVisible(true);
                    status.setText(Lang.t("app.status.comms"));
                    appendLog(Lang.t("main.log.commsIntro"));
                });
                commsReport = ModuleCommsCheck.run(entries, new ModuleCommsCheck.Sink() {
                    @Override
                    public void step(final int done, final int total, final String message) {
                        SwingUtilities.invokeLater(() -> {
                            bootProgress.setMaximum(total);
                            bootProgress.setValue(done);
                            bootProgress.setString(done + "/" + total);
                            status.setText(Lang.t("main.status.comms", done, total, message));
                        });
                    }

                    @Override
                    public void log(final String line) {
                        SwingUtilities.invokeLater(() -> appendLog(line));
                    }
                });
            } catch (Throwable ex) {
                commsReport = Lang.t("main.log.commsError", ex);
                final String msg = commsReport;
                SwingUtilities.invokeLater(() -> appendLog(Lang.t("main.log.commsLine", msg)));
            } finally {
                try {
                    SwingUtilities.invokeAndWait(() -> {
                        bootProgress.setVisible(false);
                        status.setText(Lang.t("app.status.assembling"));
                        buildModules();
                        if (quitting()) return;
                        if (whenReady != null) whenReady.run();
                    });
                } catch (Throwable ignored) {
                    // 窗口已关闭时 invokeAndWait 会抛，属正常退出
                }
                bootLatch.countDown();
            }
        }, "module-comms-check");
        t.setDaemon(true);
        t.start();
    }

    /**
     * 主界面已弹出后装配模块面板（须在 EDT 调用）。
     * 供「开屏阶段已跑完通信自检」的 GUI 路径使用：把开屏期间收集的自检明细写进日志区，
     * 再 buildModules() 建各模块面板，最后执行 whenReady。
     *
     * @param commsLines 开屏阶段 ModuleCommsCheck 产生的日志行，可为 null
     */
    public void assemble(java.util.List<String> commsLines, Runnable whenReady) {
        if (quitting()) return;
        bootProgress.setVisible(false);
        status.setText(Lang.t("app.status.assembling"));
        if (commsLines != null) {
            synchronized (commsLines) {
                for (String line : commsLines) appendLog(line);
                if (!commsLines.isEmpty()) commsReport = commsLines.get(commsLines.size() - 1);
            }
        }
        buildModules();
        if (quitting()) return;
        if (whenReady != null) whenReady.run();
    }

    /** 自动化路径（--smoke）用：等 bootstrap 走完，最多 ms 毫秒。 */
    public boolean awaitBootstrap(long ms) {
        try {
            return bootLatch.await(ms, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** 最近一次通信自检汇总。 */
    public String commsReport() {
        return commsReport;
    }

    private boolean quitting() {
        return !isDisplayable();
    }

    private void buildUi() {
        ModuleContext ctx = new ModuleContext() {
            @Override
            public File defaultOutputDir() {
                return new File(baseDir, "unpacked");
            }

            @Override
            public File lastInputDir() {
                String p = prefs.get("lastInDir", null);
                return p == null ? null : new File(p);
            }

            @Override
            public void log(String line) {
                SwingUtilities.invokeLater(() -> appendLog(line));
            }

            @Override
            public String hostName() {
                return System.getProperty("os.name") + " / Java " + System.getProperty("java.version");
            }

            @Override
            public File lastOutputDir() {
                String p = prefs.get("lastOutDir", null);
                return p == null || p.isEmpty() ? null : new File(p);
            }

            @Override
            public void rememberInputDir(File dir) {
                if (dir != null) prefs.put("lastInDir", dir.getAbsolutePath());
            }

            @Override
            public void rememberOutputDir(File dir) {
                if (dir != null) prefs.put("lastOutDir", dir.getAbsolutePath());
            }

            @Override
            public File preferredOutputDir(String moduleId, String moduleCategory, File input) {
                return settings.resolveOutputDir(moduleId, moduleCategory, input, defaultOutputDir());
            }

            @Override
            public void rememberModuleOutputDir(String moduleId, File dir) {
                if (dir != null) prefs.put("lastOutDir", dir.getAbsolutePath());
                settings.rememberModuleOutputDir(moduleId, dir);
            }
        };
        this.ctx = ctx;

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        JButton openBtn = new JButton(Lang.t("main.btn.open"));
        JButton settingsBtn = new JButton(Lang.t("settings.title"));
        JButton aboutBtn = new JButton(Lang.t("main.btn.about"));
        top.add(openBtn);
        top.add(settingsBtn);
        top.add(aboutBtn);
        top.add(new JLabel("  " + Version.title() + "  "));
        add(top, BorderLayout.NORTH);

        moduleList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        moduleList.addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            int i = moduleList.getSelectedIndex();
            if (i < 0) return;
            String key = keyAt(i);
            if (key != null && panels.containsKey(key)) {
                cards.show(cardHost, key);
                status.setText(Lang.t("main.status.current", String.valueOf(moduleList.getSelectedValue())));
            } else {
                ModuleLoader.Entry en = entryAt(i);
                if (en != null && en.error != null) appendLog("[" + en.jar.getName() + "] " + en.error);
            }
        });

        JScrollPane listScroll = new JScrollPane(moduleList);
        listScroll.setBorder(BorderFactory.createTitledBorder(Lang.t("main.border.modules")));
        listScroll.setPreferredSize(new Dimension(220, 400));

        cardHost.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, listScroll, cardHost);
        split.setDividerLocation(230);
        add(split, BorderLayout.CENTER);

        logArea.setEditable(false);
        JScrollPane logScroll = new JScrollPane(logArea);
        logScroll.setBorder(BorderFactory.createTitledBorder(Lang.t("main.border.log")));
        logScroll.setPreferredSize(new Dimension(900, 150));

        JPanel statusBar = new JPanel(new BorderLayout());
        statusBar.add(status, BorderLayout.WEST);
        // 通信自检进度：状态栏右端，平时隐藏
        bootProgress.setPreferredSize(new Dimension(160, 14));
        bootProgress.setStringPainted(true);
        bootProgress.setVisible(false);
        JPanel progressWrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        progressWrap.setOpaque(false);
        progressWrap.add(bootProgress);
        statusBar.add(progressWrap, BorderLayout.EAST);
        statusBar.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));

        JPanel south = new JPanel(new BorderLayout());
        south.add(logScroll, BorderLayout.CENTER);
        south.add(statusBar, BorderLayout.SOUTH);
        add(south, BorderLayout.SOUTH);

        openBtn.addActionListener(e -> chooseAndOpen());
        settingsBtn.addActionListener(e -> openSettings());
        aboutBtn.addActionListener(e -> JOptionPane.showMessageDialog(this,
                Version.title() + Lang.t("main.about.body", System.getProperty("java.version"), ModuleLoader.API_VERSION),
                Lang.t("main.btn.about"), JOptionPane.INFORMATION_MESSAGE));

        // 全窗统一拖放处理器：窗口自身 + 所有子组件（面板内的输入/输出框自带 TransferHandler，
        // 会先接住事件并拒绝文件，必须逐个覆盖，见 buildModules 末尾的 installDropEverywhere）
        setTransferHandler(dropHandler());
        cardHost.setTransferHandler(dropHandler());
        logArea.setTransferHandler(dropHandler());
    }

    private TransferHandler sharedDropHandler;

    private TransferHandler dropHandler() {
        if (sharedDropHandler != null) return sharedDropHandler;
        sharedDropHandler = new TransferHandler(Lang.t("main.dnd")) {
            @Override
            public boolean canImport(TransferSupport support) {
                return support.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            }

            @Override
            @SuppressWarnings("unchecked")
            public boolean importData(TransferSupport support) {
                try {
                    List<File> files = (List<File>) support.getTransferable()
                            .getTransferData(DataFlavor.javaFileListFlavor);
                    if (files != null && !files.isEmpty()) {
                        if (files.size() > 1) appendLog(Lang.t("main.log.multiFile", files.get(0).getName()));
                        appendLog(Lang.t("main.log.dropReceived", files.get(0).getAbsolutePath()));
                        openFile(files.get(0), true);
                        return true;
                    }
                } catch (Exception ex) {
                    appendLog(Lang.t("main.log.dropFailed", ex));
                }
                return false;
            }
        };
        return sharedDropHandler;
    }

    /** 打开设置窗口（独立窗口，重复点击只前置已开的那个）。 */
    private void openSettings() {
        if (settingsWindow != null && settingsWindow.isDisplayable()) {
            settingsWindow.setExtendedState(settingsWindow.getExtendedState() & ~JFrame.ICONIFIED);
            settingsWindow.toFront();
            settingsWindow.requestFocus();
            return;
        }
        settingsWindow = new SettingsWindow(this, settings, new File(baseDir, "unpacked"),
                java.util.Collections.unmodifiableMap(moduleNames), this::refreshAutoOutputs);
        settingsWindow.setVisible(true);
    }

    /** 设置变更后，让所有模块面板重算自动填充的导出路径（用户手改过的不动）。 */
    private void refreshAutoOutputs() {
        for (javax.swing.JComponent c : panels.values()) {
            if (c instanceof rockchip.mp4.firmware.tools.api.InputPanel) {
                ((rockchip.mp4.firmware.tools.api.InputPanel) c).refreshAutoOutput();
            }
        }
        status.setText(Lang.t("app.status.settingsUpdated"));
    }

    /** 递归把统一拖放处理器挂到每个子组件上，避免输入框/列表等自带处理器吞掉文件拖放。 */
    private void installDropEverywhere(java.awt.Component c) {
        if (c instanceof javax.swing.JComponent) {
            javax.swing.JComponent jc = (javax.swing.JComponent) c;
            if (jc.getTransferHandler() != sharedDropHandler) jc.setTransferHandler(sharedDropHandler);
        }
        if (c instanceof java.awt.Container) {
            for (java.awt.Component child : ((java.awt.Container) c).getComponents()) {
                installDropEverywhere(child);
            }
        }
    }

    /**
     * 全局快捷键 Ctrl+Shift+R「重新提取…」：对当前固件再跑一次。
     *
     * <p>RK26 布局在 {@code fuckrfw} 里每次 unpack 都会重新弹勾选窗，
     * 所以"再跑一次"即等价于规格里的"重新提取"，可只补跑缺的那一项。</p>
     */
    private void registerReExtractKey() {
        javax.swing.JRootPane rp = getRootPane();
        if (rp == null) return;
        rp.registerKeyboardAction(e -> {
            javax.swing.JComponent p = currentPanel();
            javax.swing.JButton start = p == null ? null : findButton(p, Lang.t("panel.btn.start"));
            if (start != null && start.isEnabled()) {
                appendLog(Lang.t("main.log.reExtract"));
                start.doClick();
            } else {
                appendLog(Lang.t("main.log.reExtractBusy"));
            }
        }, javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_R,
                java.awt.Toolkit.getDefaultToolkit().getMenuShortcutKeyMask()
                        | java.awt.event.InputEvent.SHIFT_DOWN_MASK),
                javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    private void buildModules() {
        registerReExtractKey();
        int row = 0;
        for (ModuleLoader.Entry e : entries) {
            row++;
            if (e.ok()) {
                FirmwareModule m = e.module;
                byId.put(m.info().id, m);
                moduleNames.put(m.info().id, m.info().name);
                listModel.addElement("● " + m.info().name);
                javax.swing.JComponent p;
                try {
                    p = m.createPanel(ctx);
                } catch (Throwable t) {
                    appendLog(Lang.t("main.log.panelCreateFail", m.info().id, t));
                    p = new JLabel(Lang.t("main.dlg.panelFail", t));
                }
                panels.put(m.info().id, p);
                cardHost.add(p, m.info().id);
            } else {
                listModel.addElement(Lang.t("main.list.failed", e.jar.getName()));
            }
        }
        status.setText(Version.title() + "   ·   " + ModuleLoader.summary(entries));
        if (listModel.getSize() > 0) moduleList.setSelectedIndex(0);
        for (ModuleLoader.Entry e : entries) {
            if (!e.ok() && e.error != null) appendLog(Lang.t("main.log.skipped", e.jar.getName(), e.error));
        }
        // 面板已全部创建，补齐所有子组件的拖放处理器
        installDropEverywhere(getContentPane());
    }

    private String keyAt(int row) {
        int seen = 0;
        for (ModuleLoader.Entry e : entries) {
            if (!e.ok()) continue;
            if (seen == row) return e.module.info().id;
            seen++;
        }
        return null;
    }

    private ModuleLoader.Entry entryAt(int row) {
        int seen = 0;
        for (ModuleLoader.Entry e : entries) {
            if (row == seen) return e;
            seen++;
        }
        return null;
    }

    private void chooseAndOpen() {
        JFileChooser fc = new JFileChooser(prefs.get("lastInDir", null));
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            openFile(fc.getSelectedFile());
        }
    }

    /** 按扩展名切到匹配模块；无匹配时提示支持列表。 */
    public void openFile(File f) {
        openFile(f, false);
    }

    /** 拖放 / 打开按钮：一律交给「当前选中的模块」，不按扩展名或文件头擅自切模块。
     *  同为 .bin，BMP0 图片归档与界面文案/加密镜像互不相干，用哪个模块由用户在左栏自己定。 */
    public void openFile(File f, boolean autoStart) {
        prefs.put("lastInDir", f.getParent() == null ? "" : f.getParent());
        javax.swing.JComponent p = currentPanel();
        String cur = moduleList.getSelectedValue();
        if (p == null) {
            appendLog(Lang.t("main.log.noModuleFor", f.getName()));
            JOptionPane.showMessageDialog(this, Lang.t("main.log.noModule"), Lang.t("main.dlg.noModule"), JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (!(p instanceof rockchip.mp4.firmware.tools.api.InputPanel)) {
            appendLog(Lang.t("main.log.panelNoAutoFill", cur));
            return;
        }
        rockchip.mp4.firmware.tools.api.InputPanel ip = (rockchip.mp4.firmware.tools.api.InputPanel) p;
        appendLog(Lang.t("main.log.inputToCurrent", f.getAbsolutePath(), cur));
        ip.setInputFile(f);
        if (autoStart && ip.runNow()) {
            appendLog(Lang.t("main.log.dropStart", cur));
        }
    }

    /** 仅命令行启动参数（以及 --smoke 自动投喂）使用：按扩展名与文件头挑模块。 */
    public void openFileByExt(File f, boolean autoStart) {
        prefs.put("lastInDir", f.getParent() == null ? "" : f.getParent());
        String ext = ext(f.getName());
        List<FirmwareModule> hits = new ArrayList<>();
        for (FirmwareModule m : byId.values()) {
            if (m.info().supports(ext)) hits.add(m);
        }
        String guess = sniff(f);
        FirmwareModule target;
        if (hits.size() == 1) {
            target = hits.get(0);
        } else {
            // 扩展名不唯一或完全认不出：不凭文件名自动决定，列出全部模块由用户选定，内容嗅探只作建议
            List<FirmwareModule> pool = new ArrayList<>();
            FirmwareModule guessed = guess == null ? null : byId.get(guess);
            if (guessed != null) pool.add(guessed);
            for (FirmwareModule m : hits) if (!pool.contains(m)) pool.add(m);
            for (FirmwareModule m : byId.values()) if (!pool.contains(m)) pool.add(m);
            if (pool.isEmpty()) {
                appendLog(Lang.t("main.log.noModule"));
                JOptionPane.showMessageDialog(this, Lang.t("main.log.noModule"), Lang.t("main.dlg.noModule"), JOptionPane.WARNING_MESSAGE);
                return;
            }
            String[] opts = new String[pool.size()];
            for (int i = 0; i < pool.size(); i++) {
                rockchip.mp4.firmware.tools.api.ModuleInfo mi = pool.get(i).info();
                StringBuilder sb = new StringBuilder(mi.name).append("  (").append(mi.id).append(")");
                if (i == 0 && guessed != null) sb.append(Lang.t("main.txt.headMatch"));
                if (!hits.contains(pool.get(i))) sb.append(Lang.t("main.txt.extMismatch"));
                opts[i] = sb.toString();
            }
            String head = Lang.t("main.txt.fileLine", f.getName(), ext)
                    + (hits.isEmpty() ? Lang.t("main.txt.hitNone") : Lang.t("main.txt.hitCount", hits.size()))
                    + (guessed != null ? Lang.t("main.txt.headFeature", guessed.info().name) : Lang.t("main.txt.headFeatureNone"));
            int pick = JOptionPane.showOptionDialog(this, head + Lang.t("main.dlg.pickModuleBody"),
                    Lang.t("main.dlg.pickModule"), JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, opts, opts[0]);
            if (pick < 0) {
                appendLog(Lang.t("main.log.cancelledPick", f.getAbsolutePath()));
                return;
            }
            target = pool.get(pick);
        }
        selectModule(target.info().id);
        javax.swing.JComponent p = panels.get(target.info().id);
        appendLog(Lang.t("main.log.selected", f.getAbsolutePath(), target.info().name));
        if (!(p instanceof rockchip.mp4.firmware.tools.api.InputPanel)) {
            appendLog(Lang.t("main.log.panelNoFill"));
            return;
        }
        rockchip.mp4.firmware.tools.api.InputPanel ip = (rockchip.mp4.firmware.tools.api.InputPanel) p;
        ip.setInputFile(f);
        if (autoStart && ip.runNow()) {
            appendLog(Lang.t("main.log.dropStart", target.info().name));
        }
    }

    private void selectModule(String id) {
        int row = 0;
        for (ModuleLoader.Entry e : entries) {
            if (e.ok()) {
                if (e.module.info().id.equals(id)) {
                    moduleList.setSelectedIndex(row);
                    return;
                }
                row++;
            }
        }
    }

    private static String ext(String name) {
        int i = name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase();
    }

    /** 按文件头特征猜测模块，仅作对话框里的建议，绝不据此静默路由。 */
    private static String sniff(File f) {
        if (f == null || !f.isFile() || f.length() < 4) return null;
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
            byte[] b = new byte[0x60];
            int n = raf.read(b);
            if (n >= 4 && b[0] == 'W' && b[1] == 'F' && b[2] == 'K' && b[3] == 'R') return "fuckrfw";
            if (n >= 0x2C && b[0x28] == 'R' && b[0x29] == 'K' && b[0x2A] == 'R' && b[0x2B] == 'S') return "fuckbmp0";
            if (n >= 4 && b[0] == 'R' && b[1] == 'K' && b[2] == 'D' && b[3] == 'L') return "fuckrkw";
            if (n >= 0x39 && b[0x36] == 'F' && b[0x37] == 'A' && b[0x38] == 'T') return "fuckrkimg";
            if (n >= 0x55 && b[0x52] == 'F' && b[0x53] == 'A' && b[0x54] == 'T') return "fuckrkimg";
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private void appendLog(String line) {
        logArea.append(line + "\n");
        logArea.setCaretPosition(logArea.getDocument().getLength());
    }

    private void restorePrefs() {
        int w = prefs.getInt("winW", 1100);
        int h = prefs.getInt("winH", 720);
        setSize(w, h);
    }

    private void savePrefs() {
        prefs.putInt("winW", getWidth());
        prefs.putInt("winH", getHeight());
    }

    /** GUI 冒烟：切换模块 switchTimes 次；给出样本时模拟拖入并触发一次"开始 → 取消"。 */
    public void smokeAndDispose(final int switchTimes, final int delayMs, final String samplePath) {
        new javax.swing.Timer(delayMs, ev -> {
            ((javax.swing.Timer) ev.getSource()).stop();
            try {
                int n = moduleList.getModel().getSize();
                for (int k = 0; k < switchTimes && n > 0; k++) {
                    moduleList.setSelectedIndex(k % n);
                }
            } catch (Throwable t) {
                appendLog(Lang.t("main.log.smokeSwitchErr", t));
            }
            if (samplePath == null || samplePath.isEmpty()) {
                dispose();
                return;
            }
            try {
                File f = new File(samplePath);
                if (f.isFile()) openFileByExt(f, false);
            } catch (Throwable t) {
                appendLog(Lang.t("main.log.smokeDropErr", t));
            }
            JButton start = findButton(currentPanel(), Lang.t("panel.btn.start"));
            if (start != null && start.isEnabled()) {
                start.doClick();
                appendLog(Lang.t("main.log.smokeStarted"));
            }
            new javax.swing.Timer(400, ev2 -> {
                ((javax.swing.Timer) ev2.getSource()).stop();
                JButton cancel = findButton(currentPanel(), Lang.t("panel.btn.cancel"));
                if (cancel != null && cancel.isEnabled()) {
                    cancel.doClick();
                    appendLog(Lang.t("main.log.smokeCancelled"));
                }
                new javax.swing.Timer(800, ev3 -> {
                    ((javax.swing.Timer) ev3.getSource()).stop();
                    dispose();
                }).start();
            }).start();
        }).start();
    }

    private javax.swing.JComponent currentPanel() {
        int row = moduleList.getSelectedIndex();
        int i = 0;
        for (ModuleLoader.Entry e : entries) {
            if (!e.ok()) continue;
            if (i == row) return panels.get(e.module.info().id);
            i++;
        }
        return null;
    }

    private static JButton findButton(java.awt.Component root, String text) {
        if (root == null) return null;
        if (root instanceof JButton) {
            JButton b = (JButton) root;
            if (b.getText() != null && b.getText().contains(text)) return b;
        }
        if (root instanceof java.awt.Container) {
            for (java.awt.Component c : ((java.awt.Container) root).getComponents()) {
                JButton r = findButton(c, text);
                if (r != null) return r;
            }
        }
        return null;
    }

    public static void applyLookAndFeel() {
        try {
            for (UIManager.LookAndFeelInfo info : UIManager.getInstalledLookAndFeels()) {
                if ("Nimbus".equals(info.getName())) {
                    UIManager.setLookAndFeel(info.getClassName());
                    return;
                }
            }
        } catch (Exception ignored) {
        }
    }
}
