package rockchip.mp4.firmware.tools.modules.decomp;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.File;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import rockchip.mp4.firmware.tools.api.ModuleContext;
import rockchip.mp4.firmware.tools.api.ProgressListener;
import rockchip.mp4.firmware.tools.core.decomp.Decompiler;
import rockchip.mp4.firmware.tools.core.decomp.FormatProbe;
import rockchip.mp4.firmware.tools.core.decomp.SbrkFormatException;
import rockchip.mp4.firmware.tools.core.i18n.Lang;

/**
 * 反编译面板：选文件 → 闸门探测 → 生成伪 C / 汇编。
 *
 * <p>所有 IO 都在 SwingWorker 里跑，进度与日志通过 {@link ProgressListener} 回到 EDT；
 * 目录与平台信息一律经 {@link ModuleContext} 取得，面板不自己猜路径。</p>
 */
final class DecompPanel extends JPanel {

    private static final long serialVersionUID = 1L;

    private final ModuleContext ctx;
    private final JTextField inField = new JTextField(38);
    private final JTextField outField = new JTextField(38);
    private final JTextArea logArea = new JTextArea(14, 60);
    private final JProgressBar bar = new JProgressBar(0, 100);
    private final JButton probeBtn = new JButton(Lang.t("decomp.panel.probe"));
    private final JButton dryBtn = new JButton(Lang.t("decomp.panel.dryRun"));
    private final JButton runBtn = new JButton(Lang.t("decomp.panel.run"));

    DecompPanel(ModuleContext ctx) {
        super(new BorderLayout(6, 6));
        this.ctx = ctx;
        setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
        add(buildForm(), BorderLayout.NORTH);
        add(buildCenter(), BorderLayout.CENTER);
        add(buildSouth(), BorderLayout.SOUTH);
        File in = ctx == null ? null : ctx.lastInputDir();
        if (in != null) outField.setText(new File(in.getParentFile() == null ? in : in.getParentFile(),
                "decomp").getAbsolutePath());
        if (ctx != null && ctx.defaultOutputDir() != null) {
            outField.setText(new File(ctx.defaultOutputDir(), "decomp").getAbsolutePath());
        }
        logArea.setEditable(false);
        logArea.setLineWrap(true);
    }

    private JComponent buildForm() {
        JPanel p = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(2, 2, 2, 2);
        c.anchor = GridBagConstraints.WEST;

        c.gridx = 0; c.gridy = 0;
        p.add(new JLabel(Lang.t("decomp.panel.input")), c);
        c.gridx = 1; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL;
        p.add(inField, c);
        c.gridx = 2; c.weightx = 0; c.fill = GridBagConstraints.NONE;
        JButton b1 = new JButton("...");
        b1.addActionListener(e -> chooseFile());
        p.add(b1, c);

        c.gridx = 0; c.gridy = 1; c.weightx = 0;
        p.add(new JLabel(Lang.t("decomp.panel.output")), c);
        c.gridx = 1; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL;
        p.add(outField, c);
        c.gridx = 2; c.weightx = 0; c.fill = GridBagConstraints.NONE;
        JButton b2 = new JButton("...");
        b2.addActionListener(e -> chooseDir());
        p.add(b2, c);
        return p;
    }

    private JComponent buildCenter() {
        JPanel p = new JPanel(new BorderLayout(4, 4));
        p.add(new JScrollPane(logArea), BorderLayout.CENTER);
        bar.setStringPainted(true);
        p.add(bar, BorderLayout.SOUTH);
        p.setPreferredSize(new Dimension(640, 320));
        return p;
    }

    private JComponent buildSouth() {
        JPanel p = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 4));
        probeBtn.addActionListener(e -> start(true, true));
        dryBtn.addActionListener(e -> start(true, false));
        runBtn.addActionListener(e -> start(false, false));
        p.add(probeBtn);
        p.add(dryBtn);
        p.add(runBtn);
        return p;
    }

    private void chooseFile() {
        JFileChooser fc = new JFileChooser();
        if (ctx != null) {
            File dir = ctx.lastInputDir();
            if (dir != null) fc.setCurrentDirectory(dir);
        }
        fc.setDialogTitle(Lang.t("decomp.panel.input"));
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File f = fc.getSelectedFile();
            inField.setText(f.getAbsolutePath());
            if (ctx != null) {
                ctx.rememberInputDir(f.getParentFile());
            }
            if (outField.getText().trim().isEmpty()) {
                outField.setText(new File(f.getParentFile(), "decomp").getAbsolutePath());
            }
        }
    }

    private void chooseDir() {
        JFileChooser fc = new JFileChooser();
        fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        String cur = outField.getText().trim();
        if (!cur.isEmpty()) fc.setCurrentDirectory(new File(cur));
        fc.setDialogTitle(Lang.t("decomp.panel.output"));
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            outField.setText(fc.getSelectedFile().getAbsolutePath());
        }
    }

    private void start(final boolean probeOrDry, final boolean probeOnly) {
        final File in = new File(inField.getText().trim());
        final File outDir = new File(outField.getText().trim());
        if (!in.isFile()) {
            log(Lang.t("decomp.panel.badInput"));
            return;
        }
        if (!probeOnly && outField.getText().trim().isEmpty()) {
            log(Lang.t("decomp.panel.badOutput"));
            return;
        }
        setBusy(true);
        bar.setValue(0);
        logArea.setText("");
        new SwingWorker<Void, String>() {
            @Override
            protected Void doInBackground() {
                ProgressListener pl = new ProgressListener() {
                    @Override public void log(String line) { publish(line); }
                    @Override public void progress(final int percent, final String stage) {
                        SwingUtilities.invokeLater(new Runnable() {
                            @Override public void run() {
                                bar.setValue(Math.max(0, Math.min(100, percent)));
                                bar.setString(stage + " " + percent + "%");
                            }
                        });
                    }
                    @Override public boolean isCancelled() { return false; }
                };
                try {
                    if (probeOnly) {
                        publish(FormatProbe.describe(FormatProbe.probe(in)));
                        if (!probeOrDry) {
                            publish(Lang.t("decomp.panel.onlyProbeHint"));
                        }
                        finishBar(true);
                        return null;
                    }
                    Decompiler.Outcome o = Decompiler.decompile(in, outDir, probeOrDry, true, true, pl);
                    publish(Lang.t("decomp.panel.done", String.valueOf(o.funcCount())));
                    if (o.report != null) publish(o.report.getAbsolutePath());
                    finishBar(true);
                } catch (SbrkFormatException e) {
                    publish(Lang.t("decomp.note.rejected", e.code, e.getMessage()));
                    for (String d : e.detail) publish("  " + d);
                    finishBar(false);
                } catch (Throwable t) {
                    publish(Lang.t("decomp.note.fail", String.valueOf(t)));
                    finishBar(false);
                }
                return null;
            }

            @Override
            protected void process(java.util.List<String> chunks) {
                for (String s : chunks) log(s);
            }

            @Override
            protected void done() {
                setBusy(false);
            }
        }.execute();
    }

    /** 收尾进度条：成功/失败都把进度推到 100%，避免按钮恢复但进度停在 2% 的假死观感。 */
    private void finishBar(final boolean ok) {
        SwingUtilities.invokeLater(new Runnable() {
            @Override public void run() {
                bar.setIndeterminate(false);
                bar.setValue(100);
                bar.setString(Lang.t(ok ? "decomp.panel.barDone" : "decomp.panel.barAborted"));
            }
        });
    }

    private void setBusy(boolean busy) {
        probeBtn.setEnabled(!busy);
        dryBtn.setEnabled(!busy);
        runBtn.setEnabled(!busy);
        bar.setIndeterminate(false);
    }

    private void log(String line) {
        logArea.append(line + "\n");
        logArea.setCaretPosition(logArea.getDocument().getLength());
        if (ctx != null) ctx.log(line);
    }
}
