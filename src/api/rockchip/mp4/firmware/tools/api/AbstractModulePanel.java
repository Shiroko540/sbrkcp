package rockchip.mp4.firmware.tools.api;


import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.File;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

/**
 * 所有模块共用的面板：输入选择 + 输出目录 + 开始/取消 + 日志 + 进度条。
 * 模块 createPanel() 直接返回它即可，模块 jar 里不需要再写一套 UI。
 */
public abstract class AbstractModulePanel extends JPanel implements InputPanel {

    protected final FirmwareModule module;
    protected final ModuleContext ctx;

    /** 上一次由程序自动填写的输出路径；用户手动改过后不再覆盖。 */
    private String autoOut;

    protected final JTextField inField = new JTextField(28);
    protected final JTextField outField = new JTextField(28);
    protected final JTextArea logArea = new JTextArea(12, 60);
    protected final JProgressBar bar = new JProgressBar(0, 100);
    protected final JButton startBtn = new JButton(Lang.t("panel.btn.start"));
    protected final JButton cancelBtn = new JButton(Lang.t("panel.btn.cancel"));
    protected final JButton inBrowse = new JButton(Lang.t("panel.btn.browse"));
    protected final JButton outBrowse = new JButton(Lang.t("panel.btn.browse"));

    private volatile boolean cancelled;
    private volatile Thread worker;

    protected AbstractModulePanel(FirmwareModule module, ModuleContext ctx) {
        super(new BorderLayout(8, 8));
        this.module = module;
        this.ctx = ctx;
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        buildUi();
        wire();
    }

    private void buildUi() {
        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;

        c.gridx = 0; c.gridy = 0; c.weightx = 0;
        form.add(new JLabel(Lang.t("panel.label.input")), c);
        c.gridx = 1; c.weightx = 1;
        form.add(inField, c);
        c.gridx = 2; c.weightx = 0;
        form.add(inBrowse, c);

        c.gridx = 0; c.gridy = 1;
        form.add(new JLabel(Lang.t("panel.label.output")), c);
        c.gridx = 1; c.weightx = 1;
        form.add(outField, c);
        c.gridx = 2; c.weightx = 0;
        form.add(outBrowse, c);

        JPanel actions = new JPanel();
        actions.add(startBtn);
        actions.add(cancelBtn);
        c.gridx = 1; c.gridy = 2; c.weightx = 0;
        form.add(actions, c);

        add(form, BorderLayout.NORTH);

        logArea.setEditable(false);
        logArea.setLineWrap(false);
        bar.setStringPainted(true);
        bar.setString(Lang.t("common.ready"));

        JPanel center = new JPanel(new BorderLayout(4, 4));
        center.add(bar, BorderLayout.NORTH);
        center.add(new JScrollPane(logArea), BorderLayout.CENTER);
        center.setPreferredSize(new Dimension(800, 380));
        add(center, BorderLayout.CENTER);

        autoOut = suggestOutputFor(null).getAbsolutePath();
        outField.setText(autoOut);
        if (ctx != null && ctx.lastInputDir() != null) {
            inField.setText("");
            inField.setToolTipText(Lang.t("panel.tip.lastDir", ctx.lastInputDir()));
        }
        cancelBtn.setEnabled(false);
    }

    /** 输出根目录：优先上次用过的目录，其次 default/unpacked。 */
    private File rememberedOutDir() {
        if (ctx == null) return new File("unpacked");
        File last = ctx.lastOutputDir();
        if (last != null && last.isDirectory()) return last;
        return ctx.defaultOutputDir();
    }

    /** 选定输入后建议的输出目录：先问宿主（记忆位置 / 总保存目录 + 分类），再回落旧逻辑。 */
    private File suggestOutputFor(File in) {
        if (ctx != null) {
            File d = ctx.preferredOutputDir(module.info().id, module.info().category, in);
            if (d != null) return d;
        }
        File root = rememberedOutDir();
        if (root == null) root = new File(".");
        if (in == null) return root;
        String base = in.getName();
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        return new File(root, base);
    }

    private void wire() {
        inBrowse.addActionListener(e -> {
            JFileChooser fc = new JFileChooser(ctx == null ? null : ctx.lastInputDir());
            fc.setDialogTitle(Lang.t("panel.dlg.pickFirmware"));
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
        outBrowse.addActionListener(e -> {
            File start = new File(outField.getText().trim());
            JFileChooser fc = new JFileChooser(start.isDirectory() ? start : rememberedOutDir());
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            fc.setDialogTitle(Lang.t("panel.dlg.pickOutDir"));
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                File d = fc.getSelectedFile();
                outField.setText(d.getAbsolutePath());
                if (ctx != null) ctx.rememberModuleOutputDir(module.info().id, d.getParentFile());
            }
        });
        startBtn.addActionListener(e -> start());
        cancelBtn.addActionListener(e -> {
            cancelled = true;
            appendLog(Lang.t("panel.log.userCancel"));
        });
    }

    /** 子类可覆盖以追加勾选项。 */
    protected UnpackOptions collectOptions() {
        return UnpackOptions.defaults();
    }

    private void start() {
        File in = new File(inField.getText().trim());
        if (!in.isFile()) {
            appendLog(Lang.t("panel.log.inMissing", in));
            return;
        }
        File out = new File(outField.getText().trim());
        if (ctx != null) {
            ctx.rememberInputDir(in.getParentFile());
            if (out.getParentFile() != null) ctx.rememberModuleOutputDir(module.info().id, out.getParentFile());
        }
        cancelled = false;
        startBtn.setEnabled(false);
        cancelBtn.setEnabled(true);
        logArea.setText("");
        bar.setValue(0);

        ProgressListener pl = new ProgressListener() {
            @Override public void log(String line) {
                SwingUtilities.invokeLater(() -> appendLog(line));
            }
            @Override public void progress(int percent, String stage) {
                SwingUtilities.invokeLater(() -> {
                    bar.setValue(Math.max(0, Math.min(100, percent)));
                    bar.setString(stage + "  " + percent + "%");
                });
            }
            @Override public boolean isCancelled() {
                return cancelled;
            }
        };

        UnpackOptions opt = collectOptions();
        worker = new Thread(() -> {
            try {
                UnpackResult r = module.unpack(in, out, pl, opt);
                SwingUtilities.invokeLater(() -> {
                    appendLog(Lang.t("panel.log.done", r.pngCount, r.fileCount));
                    for (String n : r.notes) appendLog("  · " + n);
                });
            } catch (Throwable t) {
                SwingUtilities.invokeLater(() -> appendLog(Lang.t("panel.log.fail", t)));
            } finally {
                SwingUtilities.invokeLater(() -> {
                    startBtn.setEnabled(true);
                    cancelBtn.setEnabled(false);
                    bar.setString(cancelled ? Lang.t("common.cancelled") : Lang.t("common.ready"));
                });
            }
        }, "unpack-" + module.info().id);
        worker.setDaemon(true);
        worker.start();
    }

    protected void appendLog(String line) {
        logArea.append(line + "\n");
        logArea.setCaretPosition(logArea.getDocument().getLength());
        if (ctx != null) ctx.log("[" + module.info().id + "] " + line);
    }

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

    /**
     * 拖入/命令行预选后立即开跑。
     * 输出目录已存在且非空时不自动开跑，避免覆盖既有产物，交回用户点确认。
     */
    @Override
    public boolean runNow() {
        if (!startBtn.isEnabled()) {
            appendLog(Lang.t("panel.log.busyFill"));
            return false;
        }
        File out = new File(outField.getText().trim());
        File[] existing = out.isDirectory() ? out.listFiles() : null;
        if (existing != null && existing.length > 0) {
            appendLog(Lang.t("panel.log.outNotEmpty", out));
            return false;
        }
        start();
        return true;
    }
}
