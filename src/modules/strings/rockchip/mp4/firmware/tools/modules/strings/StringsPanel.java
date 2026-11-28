package rockchip.mp4.firmware.tools.modules.strings;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.RowFilter;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;
import rockchip.mp4.firmware.tools.api.InputPanel;
import rockchip.mp4.firmware.tools.api.ModuleContext;
import rockchip.mp4.firmware.tools.core.text.StringsEntry;
import rockchip.mp4.firmware.tools.core.text.StringsRunner;
import rockchip.mp4.firmware.tools.core.text.StringsProbe;

/**
 * 「界面文案」面板：源文件 + 探测摘要 + 策略台账 + 文案表（结构化/裸扫分栏）+ 搜索 + 导出。
 * 提取与导出全部走 StringsRunner，与 CLI 同一实现。
 */
public final class StringsPanel extends JPanel implements InputPanel {

    /** 本面板对应的模块 id / 分类文本，用于向宿主索取按设置推导的导出目录。 */
    private static final String MODULE_ID = "strings";
    private static final String MODULE_CATEGORY = Lang.t("module.strings.category");

    private final ModuleContext ctx;
    /** 上一次由程序自动填写的输出路径；用户手动改过后不再覆盖。 */
    private String autoOut;

    private final JTextField inField = new JTextField(30);
    private final JTextField outField = new JTextField(26);
    private final JTextField search = new JTextField(16);
    private final JComboBox<String> formatBox = new JComboBox<String>(
            new String[]{"csv", "txt", "json", "md", "csv,txt,json,md"});
    private final JComboBox<String> langBox = new JComboBox<String>(new String[]{"both", "cn", "en"});
    private final JButton browseIn = new JButton(Lang.t("common.browse"));
    private final JButton browseOut = new JButton(Lang.t("common.browse"));
    private final JButton startBtn = new JButton(Lang.t("strings.btn.start"));
    private final JButton exportBtn = new JButton(Lang.t("strings.btn.export"));
    private final JButton mergeBtn = new JButton(Lang.t("strings.btn.merge"));
    private final JProgressBar bar = new JProgressBar(0, 100);

    private final DefaultTableModel stepModel = new DefaultTableModel(
            new Object[]{Lang.t("strings.col.strategy"), Lang.t("strings.col.status"), Lang.t("strings.col.hits"), Lang.t("strings.col.cost"), Lang.t("strings.col.note")}, 0) {
        @Override
        public boolean isCellEditable(int r, int c) {
            return false;
        }
    };
    private final DefaultTableModel structModel = model();
    private final DefaultTableModel bareModel = model();
    private final DefaultTableModel mergedModel = model();

    private final JTable stepTable = new JTable(stepModel);
    private final JTable structTable = new JTable(structModel);
    private final JTable bareTable = new JTable(bareModel);
    private final JTable mergedTable = new JTable(mergedModel);
    private final JTabbedPane tabs = new JTabbedPane();

    /** 其它模块投来的资源清单页签（惰性创建，未投递时不存在）。 */
    private final DefaultTableModel resModel = model();
    private final JTable resTable = new JTable(resModel);
    private JScrollPane resTab;

    private final JLabel summary = new JLabel(Lang.t("common.ready"));

    private StringsProbe.Report last;
    private volatile boolean running;

    public StringsPanel(ModuleContext ctx) {
        super(new BorderLayout(8, 8));
        this.ctx = ctx;
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        buildUi();
        wire();
    }

    private static DefaultTableModel model() {
        return new DefaultTableModel(new Object[]{Lang.t("strings.col.id"), Lang.t("strings.col.cn"), "English", Lang.t("strings.col.offset"), Lang.t("strings.col.source"), Lang.t("strings.col.encoding"), Lang.t("strings.col.conf")}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
    }

    private void buildUi() {
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 4, 3, 4);
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;

        c.gridx = 0; c.gridy = 0; c.weightx = 0;
        form.add(new JLabel(Lang.t("strings.label.input")), c);
        c.gridx = 1; c.weightx = 1;
        form.add(inField, c);
        c.gridx = 2; c.weightx = 0;
        form.add(browseIn, c);

        c.gridx = 0; c.gridy = 1;
        form.add(new JLabel(Lang.t("strings.label.output")), c);
        c.gridx = 1; c.weightx = 1;
        form.add(outField, c);
        c.gridx = 2; c.weightx = 0;
        form.add(browseOut, c);

        JPanel opts = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        opts.add(new JLabel(Lang.t("strings.label.format")));
        opts.add(formatBox);
        opts.add(new JLabel(Lang.t("strings.label.lang")));
        opts.add(langBox);
        opts.add(startBtn);
        opts.add(exportBtn);
        opts.add(mergeBtn);
        opts.add(new JLabel(Lang.t("strings.label.scan")));
        opts.add(search);
        c.gridx = 1; c.gridy = 2; c.weightx = 1;
        form.add(opts, c);

        add(form, BorderLayout.NORTH);

        bar.setStringPainted(true);
        bar.setString(Lang.t("common.ready"));

        stepTable.setAutoCreateRowSorter(true);
        structTable.setAutoCreateRowSorter(true);
        bareTable.setAutoCreateRowSorter(true);
        mergedTable.setAutoCreateRowSorter(true);
        stepTable.setRowHeight(22);

        JScrollPane spSteps = new JScrollPane(stepTable);
        spSteps.setBorder(BorderFactory.createTitledBorder(Lang.t("strings.steps.border")));
        spSteps.setPreferredSize(new Dimension(900, 170));

        tabs.addTab(Lang.t("strings.tab.structured"), new JScrollPane(structTable));
        tabs.addTab(Lang.t("strings.tab.bare"), new JScrollPane(bareTable));
        tabs.addTab(Lang.t("strings.tab.merged"), new JScrollPane(mergedTable));

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, spSteps, tabs);
        split.setDividerLocation(180);
        split.setResizeWeight(0.35);
        add(split, BorderLayout.CENTER);

        JPanel south = new JPanel(new BorderLayout());
        south.add(bar, BorderLayout.NORTH);
        south.add(summary, BorderLayout.SOUTH);
        add(south, BorderLayout.SOUTH);

        exportBtn.setEnabled(false);
    }

    private void wire() {
        autoOut = defaultOut().getAbsolutePath();
        outField.setText(autoOut);

        browseIn.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(ctx == null ? null : ctx.lastInputDir());
            fc.setDialogTitle(Lang.t("strings.dlg.pickFirmware"));
            fc.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                File f = fc.getSelectedFile();
                inField.setText(f.getAbsolutePath());
                if (ctx != null) ctx.rememberInputDir(f.getParentFile());
                if (outField.getText().trim().isEmpty() || outField.getText().equals(autoOut)) {
                    autoOut = suggestOutputFor(f).getAbsolutePath();
                    outField.setText(autoOut);
                }
            }
        });
        browseOut.addActionListener(e -> {
            File start = new File(outField.getText().trim());
            JFileChooser fc = new JFileChooser(start.isDirectory() ? start : outRoot());
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            fc.setDialogTitle(Lang.t("strings.dlg.pickOutDir"));
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                File d = fc.getSelectedFile();
                outField.setText(d.getAbsolutePath());
                if (ctx != null) ctx.rememberModuleOutputDir(MODULE_ID, d.getParentFile());
            }
        });
        startBtn.addActionListener(e -> start());
        exportBtn.addActionListener(e -> doExport());
        mergeBtn.addActionListener(e -> fillMerged());
        search.addActionListener(e -> applyFilter());
        search.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            @Override
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                applyFilter();
            }
        });
    }

    private void start() {
        if (running) return;
        File in = new File(inField.getText().trim());
        if (!in.exists()) {
            log(Lang.t("strings.log.inMissing", in));
            return;
        }
        final File outDir = new File(outField.getText().trim());
        if (ctx != null) {
            ctx.rememberInputDir(in.getParentFile());
            if (outDir.getParentFile() != null) ctx.rememberModuleOutputDir(MODULE_ID, outDir.getParentFile());
        }
        running = true;
        startBtn.setEnabled(false);
        exportBtn.setEnabled(false);
        stepModel.setRowCount(0);
        structModel.setRowCount(0);
        bareModel.setRowCount(0);
        mergedModel.setRowCount(0);
        bar.setIndeterminate(true);
        bar.setString(Lang.t("strings.status.extracting"));
        summary.setText(Lang.t("strings.status.extractingFile", in.getAbsolutePath()));

        final StringsRunner.Options o = new StringsRunner.Options();
        o.input = in;
        o.outDir = outDir;
        o.formats = String.valueOf(formatBox.getSelectedItem());
        o.lang = String.valueOf(langBox.getSelectedItem());

        Thread t = new Thread(() -> {
            StringsProbe.Report r;
            try {
                r = StringsRunner.probe(o, s -> SwingUtilities.invokeLater(() -> log(s)));
            } catch (Throwable ex) {
                SwingUtilities.invokeLater(() -> {
                    log(Lang.t("strings.log.extractFail", ex));
                    finish();
                });
                return;
            }
            final StringsProbe.Report rep = r;
            SwingUtilities.invokeLater(() -> {
                last = rep;
                show(rep);
                finish();
                exportBtn.setEnabled(true);
            });
        }, "strings-probe");
        t.setDaemon(true);
        t.start();
    }

    private void finish() {
        running = false;
        startBtn.setEnabled(true);
        bar.setIndeterminate(false);
        bar.setValue(100);
        bar.setString(Lang.t("common.ready"));
    }

    private void show(StringsProbe.Report r) {
        stepModel.setRowCount(0);
        for (StringsProbe.Step s : r.steps) {
            stepModel.addRow(new Object[]{s.id + " " + s.name, s.status, s.hits, s.ms + "ms", s.note});
        }
        fill(structModel, r.structured);
        fill(bareModel, r.bare);
        mergedModel.setRowCount(0);
        String base = "";
        for (StringsProbe.Step s : r.steps) {
            if ("S1".equals(s.id) && s.note != null && s.note.contains("base=")) {
                int i = s.note.indexOf("base=");
                int j = s.note.indexOf(' ', i);
                base = s.note.substring(i, j < 0 ? s.note.length() : j);
                break;
            }
        }
        summary.setText(Lang.t("strings.sum.result", r.name, r.size, r.structured.size(), r.bare.size(), r.total())
                + (base.isEmpty() ? "" : "  " + base)
                + (r.diag == null ? "" : "  " + r.diag.summary));
        tabs.setTitleAt(0, Lang.t("strings.tab.structured") + " " + r.structured.size());
        tabs.setTitleAt(1, Lang.t("strings.tab.bare") + " " + r.bare.size());
        tabs.setTitleAt(2, Lang.t("strings.tab.merged"));
        log(Lang.t("strings.log.done", r.structured.size(), r.bare.size()));
        if (r.empty()) log(Lang.t("strings.log.empty"));
        for (String n : r.notes) log("  · " + n);
    }

    private void fill(DefaultTableModel m, List<StringsEntry> list) {
        m.setRowCount(0);
        for (StringsEntry e : list) {
            m.addRow(new Object[]{
                e.id < 0 ? "" : String.valueOf(e.id),
                e.displayCn(),
                e.displayEn(),
                "0x" + Long.toHexString(e.offset),
                e.source + (e.mergedFrom.isEmpty() ? "" : "(" + e.mergedFrom + ")"),
                e.encoding,
                e.lowConfidence ? Lang.t("strings.conf.low", e.noiseReason) : Lang.t("strings.conf.high")});
        }
    }

    /** 合并视图：结构化优先，裸扫去重后追加，保留来源标记。 */
    private void fillMerged() {
        if (last == null) return;
        StringsProbe.Report copy = new StringsProbe.Report();
        copy.name = last.name;
        copy.size = last.size;
        copy.diag = last.diag;
        copy.structured.addAll(last.structured);
        copy.bare.addAll(last.bare);
        StringsProbe.dedup(copy);
        fill(mergedModel, copy.all());
        tabs.setSelectedIndex(2);
        summary.setText(Lang.t("strings.sum.merged", copy.total(), copy.structured.size(), copy.bare.size()));
        log(Lang.t("strings.log.mergedDone", copy.total()));
    }

    private void doExport() {
        if (last == null) {
            log(Lang.t("strings.log.nothing"));
            return;
        }
        final StringsRunner.Options o = new StringsRunner.Options();
        o.input = new File(inField.getText().trim());
        o.outDir = new File(outField.getText().trim());
        o.formats = String.valueOf(formatBox.getSelectedItem());
        o.lang = String.valueOf(langBox.getSelectedItem());
        try {
            List<File> files = StringsRunner.export(last, o, s -> SwingUtilities.invokeLater(() -> log(s)));
            for (File f : files) log(Lang.t("strings.note.output", f.getAbsolutePath()));
            summary.setText(Lang.t("strings.sum.exported", files.size(), o.outDir.getAbsolutePath()));
        } catch (Throwable t) {
            log(Lang.t("strings.note.exportFail", t));
        }
    }

    private void applyFilter() {
        String q = search.getText();
        RowFilter<Object, Object> f = q == null || q.trim().isEmpty()
                ? null : RowFilter.regexFilter("(?i)" + java.util.regex.Pattern.quote(q.trim()));
        for (JTable t : new JTable[]{structTable, bareTable, mergedTable}) {
            @SuppressWarnings("unchecked")
            TableRowSorter<DefaultTableModel> sorter = (TableRowSorter<DefaultTableModel>) t.getRowSorter();
            if (sorter == null) {
                sorter = new TableRowSorter<DefaultTableModel>((DefaultTableModel) t.getModel());
                t.setRowSorter(sorter);
            }
            sorter.setRowFilter(f);
        }
    }

    private void log(String line) {
        if (ctx != null) ctx.log("[strings] " + line);
        else System.out.println(line);
    }

    /**
     * 接收其它模块（如 fuckrfw 的 RK26 分支）投来的资源清单，直接开一个页签展示。
     * 同一标题重复投递时原地覆盖，不叠页签。
     */
    public void attachResourceTable(final String title, final String[] columns, final java.util.List<Object[]> rows) {
        Runnable task = new Runnable() {
            @Override
            public void run() {
                resModel.setColumnIdentifiers(columns);
                resModel.setRowCount(0);
                if (rows != null) {
                    for (Object[] r : rows) resModel.addRow(r);
                }
                if (resTab == null || resTab.getParent() == null) {
                    resTab = new JScrollPane(resTable);
                    tabs.addTab(title == null ? Lang.t("strings.tab.res") : title, resTab);
                } else {
                    int i = tabs.indexOfComponent(resTab);
                    if (i >= 0) tabs.setTitleAt(i, title == null ? Lang.t("strings.tab.res") : title);
                }
                tabs.setSelectedComponent(resTab);
                summary.setText(Lang.t("strings.sum.res", title == null ? Lang.t("strings.tab.res") : title, resModel.getRowCount()));
            }
        };
        if (javax.swing.SwingUtilities.isEventDispatchThread()) task.run();
        else javax.swing.SwingUtilities.invokeLater(task);
    }

    /** 供 MainFrame 预置输入。 */
    @Override
    public void setInputFile(File f) {
        if (f == null) return;
        inField.setText(f.getAbsolutePath());
        if (ctx != null) ctx.rememberInputDir(f.getParentFile());
        if (outField.getText().trim().isEmpty() || outField.getText().equals(autoOut)) {
            autoOut = suggestOutputFor(f).getAbsolutePath();
            outField.setText(autoOut);
        }
    }

    /** 设置变更后重算自动填充的导出路径；用户手动改过的路径不覆盖。 */
    @Override
    public void refreshAutoOutput() {
        String cur = outField.getText().trim();
        if (!cur.isEmpty() && !cur.equals(autoOut)) return;
        String in = inField.getText().trim();
        autoOut = suggestOutputFor(in.isEmpty() ? null : new File(in)).getAbsolutePath();
        outField.setText(autoOut);
    }

    /** 拖入/命令行预选后立即开跑；输出目录非空时交回用户确认。 */
    @Override
    public boolean runNow() {
        if (running) {
            log(Lang.t("panel.log.busy"));
            return false;
        }
        File out = new File(outField.getText().trim());
        File[] existing = out.isDirectory() ? out.listFiles() : null;
        if (existing != null && existing.length > 0) {
            log(Lang.t("strings.log.outNotEmpty", out));
            return false;
        }
        start();
        return true;
    }

    /** 记忆的输出根目录：优先上次用过的目录。 */
    private File outRoot() {
        if (ctx == null) return new File("unpacked");
        File last = ctx.lastOutputDir();
        if (last != null && last.isDirectory()) return last;
        File d = ctx.defaultOutputDir();
        return d == null ? new File("unpacked") : d;
    }

    private File defaultOut() {
        if (ctx != null) {
            File d = ctx.preferredOutputDir(MODULE_ID, MODULE_CATEGORY, null);
            if (d != null) return d;
        }
        return new File(outRoot(), "strings");
    }

    /** 选定输入后的建议输出目录：先问宿主（记忆位置 / 总保存目录 + 分类），再回落旧逻辑。 */
    private File suggestOutputFor(File in) {
        if (ctx != null) {
            File d = ctx.preferredOutputDir(MODULE_ID, MODULE_CATEGORY, in);
            if (d != null) return d;
        }
        if (in == null) return defaultOut();
        String base = in.getName();
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        return new File(outRoot(), base);
    }

    /** 供冒烟测试触发。 */
    public boolean hasResult() {
        return last != null;
    }

    /** 无界面时的空实现占位，避免外部误用。 */
    public List<File> exported() {
        return new ArrayList<File>();
    }

    public JTextArea logAreaHint() {
        return null;
    }
}
