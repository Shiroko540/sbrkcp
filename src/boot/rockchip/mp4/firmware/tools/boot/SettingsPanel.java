package rockchip.mp4.firmware.tools.boot;


import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.File;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import rockchip.mp4.firmware.tools.core.settings.SettingsStorage;

/**
 * 设置主界面（设置模块的「界面」半边）：三组设置卡片，供 {@link SettingsWindow} 放进右侧卡片区。
 * 只做界面与交互，所有取值/落盘一律走 {@link SettingsStorage}。
 */
public final class SettingsPanel {

    private SettingsPanel() {
    }

    /** 通用说明块：浅色底、自动换行、不可编辑。 */
    private static JTextArea hint(String text) {
        JTextArea a = new JTextArea(text);
        a.setEditable(false);
        a.setOpaque(false);
        a.setLineWrap(true);
        a.setWrapStyleWord(true);
        a.setBorder(BorderFactory.createEmptyBorder(0, 0, 6, 0));
        return a;
    }

    private static String withSep(File dir) {
        String p = dir.getAbsolutePath();
        return p.endsWith(File.separator) ? p : p + File.separator;
    }

    // ================================================================ 记忆设置

    /**
     * 记忆设置：只有一个开关 —— 保存每个模块的导出位置。
     * 开启后每个模块各自记住自己的导出根目录，切回该模块时自动填回；
     * 关闭则不记忆，一律按「通用保存设置 + 保存分类设置」重新推导。
     */
    public static JPanel remember(final SettingsStorage s, final Map<String, String> moduleNames,
                                  final Runnable onChanged) {
        JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));

        final JCheckBox cb = new JCheckBox(Lang.t("settings.memory.enable"), s.isRememberModuleOutput());
        cb.setFont(cb.getFont().deriveFont(Font.BOLD));
        JPanel head = new JPanel(new BorderLayout(0, 4));
        head.add(cb, BorderLayout.NORTH);
        head.add(hint(Lang.t("settings.memory.hint")), BorderLayout.CENTER);
        root.add(head, BorderLayout.NORTH);

        final DefaultListModel<String> model = new DefaultListModel<String>();
        final JList<String> list = new JList<String>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setVisibleRowCount(8);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createTitledBorder(Lang.t("settings.memory.border")));

        final JButton clearOne = new JButton(Lang.t("settings.memory.clearOne"));
        final JButton clearAll = new JButton(Lang.t("settings.memory.clearAll"));
        JPanel acts = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        acts.add(clearOne);
        acts.add(clearAll);
        JPanel listBox = new JPanel(new BorderLayout(0, 6));
        listBox.add(scroll, BorderLayout.CENTER);
        listBox.add(acts, BorderLayout.SOUTH);
        root.add(listBox, BorderLayout.CENTER);

        final JLabel state = new JLabel();
        state.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
        root.add(state, BorderLayout.SOUTH);

        final String[] ids = new String[]{null};

        Runnable reload = new Runnable() {
            @Override
            public void run() {
                model.clear();
                List<String> remembered = s.rememberedModuleIds();
                for (String id : remembered) {
                    File d = s.moduleOutputDir(id);
                    String name = moduleNames == null ? null : moduleNames.get(id);
                    model.addElement((name == null ? id : Lang.t("settings.memory.item", name, id))
                            + "  →  " + (d == null ? "?" : d.getAbsolutePath()));
                }
                boolean on = s.isRememberModuleOutput();
                state.setText(on
                        ? Lang.t("settings.memory.on", remembered.size())
                        : Lang.t("settings.memory.off"));
                clearOne.setEnabled(on && !remembered.isEmpty());
                clearAll.setEnabled(!remembered.isEmpty());
                ids[0] = null;
            }
        };
        reload.run();

        cb.addActionListener(e -> {
            s.setRememberModuleOutput(cb.isSelected());
            reload.run();
            onChanged.run();
        });

        list.addListSelectionListener(e -> {
            int i = list.getSelectedIndex();
            List<String> remembered = s.rememberedModuleIds();
            ids[0] = (i < 0 || i >= remembered.size()) ? null : remembered.get(i);
            clearOne.setEnabled(s.isRememberModuleOutput() && ids[0] != null);
        });

        clearOne.addActionListener(e -> {
            if (ids[0] == null) return;
            s.clearModuleOutputDir(ids[0]);
            reload.run();
            onChanged.run();
        });
        clearAll.addActionListener(e -> {
            s.clearAllModuleOutputs();
            reload.run();
            onChanged.run();
        });

        return root;
    }

    // ================================================================ 通用保存设置

    /**
     * 通用保存设置：指定总保存目录，之后每次导出都落到这个目录（未指定时用内置 unpacked）。
     */
    public static JPanel general(final SettingsStorage s, final File fallbackRoot, final Runnable onChanged) {
        final JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));

        JPanel head = new JPanel(new BorderLayout(0, 4));
        JLabel title = new JLabel(Lang.t("settings.general.title"));
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        head.add(title, BorderLayout.NORTH);
        head.add(hint(Lang.t("settings.general.hint", withSep(fallbackRoot))), BorderLayout.CENTER);
        root.add(head, BorderLayout.NORTH);

        final JTextField field = new JTextField(36);
        final JLabel effective = new JLabel();
        final JButton browse = new JButton(Lang.t("panel.btn.browse"));
        final JButton useDefault = new JButton(Lang.t("settings.general.useDefault"));

        File cur = s.getRootDir();
        field.setText(cur == null ? "" : cur.getAbsolutePath());
        field.setEditable(false);

        JPanel row = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 4, 4, 4);
        c.anchor = GridBagConstraints.WEST;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.gridx = 0; c.gridy = 0; c.weightx = 0;
        row.add(new JLabel(Lang.t("settings.general.label")), c);
        c.gridx = 1; c.weightx = 1;
        row.add(field, c);
        c.gridx = 2; c.weightx = 0;
        row.add(browse, c);
        c.gridx = 1; c.gridy = 1; c.weightx = 0;
        row.add(useDefault, c);
        root.add(row, BorderLayout.CENTER);

        effective.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
        root.add(effective, BorderLayout.SOUTH);

        final Runnable refresh = new Runnable() {
            @Override
            public void run() {
                File cur2 = s.getRootDir();
                effective.setText(Lang.t("settings.general.effective", withSep(s.rootOr(fallbackRoot)))
                        + (cur2 == null ? Lang.t("settings.general.builtinDefault") : ""));
            }
        };
        refresh.run();

        browse.addActionListener(e -> {
            File start = s.getRootDir() != null ? s.getRootDir() : fallbackRoot;
            JFileChooser fc = new JFileChooser(start);
            fc.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            fc.setDialogTitle(Lang.t("settings.general.pickDir"));
            if (fc.showOpenDialog(root) == JFileChooser.APPROVE_OPTION) {
                File d = fc.getSelectedFile();
                s.setRootDir(d);
                field.setText(d.getAbsolutePath());
                refresh.run();
                onChanged.run();
            }
        });
        useDefault.addActionListener(e -> {
            s.setRootDir(null);
            field.setText("");
            refresh.run();
            onChanged.run();
        });

        return root;
    }

    // ================================================================ 保存分类设置

    /**
     * 保存分类设置：在总保存目录下按类型再分层。
     * 固件包 → firmware\&lt;固件名&gt;；图片资源 → images\&lt;文件名&gt;；文字包 → TXTFile\&lt;文件名&gt;。
     */
    public static JPanel classify(final SettingsStorage s, final File fallbackRoot, final Runnable onChanged) {
        final JPanel root = new JPanel(new BorderLayout(0, 10));
        root.setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));

        JPanel head = new JPanel(new BorderLayout(0, 4));
        JLabel title = new JLabel(Lang.t("settings.bucket.title"));
        title.setFont(title.getFont().deriveFont(Font.BOLD));
        head.add(title, BorderLayout.NORTH);
        head.add(hint(Lang.t("settings.bucket.hint", SettingsStorage.BUCKET_FIRMWARE, SettingsStorage.BUCKET_IMAGES, SettingsStorage.BUCKET_TEXT)), BorderLayout.CENTER);
        root.add(head, BorderLayout.NORTH);

        final JCheckBox fw = new JCheckBox(Lang.t("settings.bucket.fw.check", SettingsStorage.BUCKET_FIRMWARE));
        final JCheckBox img = new JCheckBox(Lang.t("settings.bucket.img.check", SettingsStorage.BUCKET_IMAGES));
        final JCheckBox txt = new JCheckBox(Lang.t("settings.bucket.txt.check", SettingsStorage.BUCKET_TEXT));
        fw.setSelected(s.isClassify(SettingsStorage.BUCKET_FIRMWARE));
        img.setSelected(s.isClassify(SettingsStorage.BUCKET_IMAGES));
        txt.setSelected(s.isClassify(SettingsStorage.BUCKET_TEXT));

        JPanel boxes = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 4, 3, 4);
        c.anchor = GridBagConstraints.WEST;
        c.gridx = 0; c.gridy = 0;
        boxes.add(fw, c);
        c.gridy = 1;
        boxes.add(img, c);
        c.gridy = 2;
        boxes.add(txt, c);
        root.add(boxes, BorderLayout.CENTER);

        final JTextArea preview = new JTextArea(7, 60);
        preview.setEditable(false);
        preview.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JPanel pv = new JPanel(new BorderLayout(0, 4));
        pv.setBorder(BorderFactory.createTitledBorder(Lang.t("settings.bucket.previewBorder")));
        pv.add(new JScrollPane(preview), BorderLayout.CENTER);
        pv.setPreferredSize(new Dimension(520, 170));

        final JLabel effective = new JLabel();
        JPanel south = new JPanel(new BorderLayout(0, 6));
        south.add(effective, BorderLayout.NORTH);
        south.add(pv, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);

        final Runnable refresh = new Runnable() {
            @Override
            public void run() {
                File r = s.rootOr(fallbackRoot);
                StringBuilder sb = new StringBuilder();
                sb.append(Lang.t("settings.bucket.root")).append(withSep(r)).append('\n');
                sb.append("  ").append(Lang.t("settings.bucket.fw2")).append(s.previewOutputDir(SettingsStorage.BUCKET_FIRMWARE, "OPPOS9", fallbackRoot).getAbsolutePath()).append('\n');
                sb.append("  ").append(Lang.t("settings.bucket.img2")).append(s.previewOutputDir(SettingsStorage.BUCKET_IMAGES, "BMP0", fallbackRoot).getAbsolutePath()).append('\n');
                sb.append("  ").append(Lang.t("settings.bucket.txt2")).append(s.previewOutputDir(SettingsStorage.BUCKET_TEXT, "OPPOS9", fallbackRoot).getAbsolutePath()).append('\n');
                sb.append("  ").append(Lang.t("settings.bucket.other")).append(s.previewOutputDir(null, "OPPOS9", fallbackRoot).getAbsolutePath());
                preview.setText(sb.toString());
                effective.setText(s.isRememberModuleOutput()
                        ? Lang.t("settings.bucket.tipOn")
                        : Lang.t("settings.bucket.tipOff"));
            }
        };

        fw.addActionListener(e -> {
            s.setClassify(SettingsStorage.BUCKET_FIRMWARE, fw.isSelected());
            refresh.run();
            onChanged.run();
        });
        img.addActionListener(e -> {
            s.setClassify(SettingsStorage.BUCKET_IMAGES, img.isSelected());
            refresh.run();
            onChanged.run();
        });
        txt.addActionListener(e -> {
            s.setClassify(SettingsStorage.BUCKET_TEXT, txt.isSelected());
            refresh.run();
            onChanged.run();
        });

        root.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentShown(java.awt.event.ComponentEvent e) {
                refresh.run();
            }
        });
        refresh.run();

        return root;
    }

}
