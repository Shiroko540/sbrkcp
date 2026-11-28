package rockchip.mp4.firmware.tools.boot;


import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.ListSelectionModel;
import rockchip.mp4.firmware.tools.core.settings.SettingsStorage;

/**
 * 设置窗口（独立窗口，左右窗布局）：左栏为设置分组导航，右栏为对应设置卡片。
 * 全部改动即时写入 {@link SettingsStorage}，并通过 {@code onChanged} 通知主窗重算自动填充的导出路径。
 */
public final class SettingsWindow extends JFrame {

    private static final String[] KEYS = {"remember", "general", "classify"};
    private final String[] labels = {
        Lang.t("settings.tab.memory"), Lang.t("settings.tab.general"), Lang.t("settings.tab.bucket")};
    private final String[] shorts = {
        Lang.t("settings.nav.memory"), Lang.t("settings.nav.general"), Lang.t("settings.nav.bucket")};

    private final transient SettingsStorage settings;
    private final transient File fallbackRoot;
    private final transient Runnable onChanged;

    private final CardLayout cards = new CardLayout();
    private final JPanel cardHost = new JPanel(cards);
    private final DefaultListModel<String> navModel = new DefaultListModel<String>();
    private final JList<String> nav = new JList<String>(navModel);

    public SettingsWindow(JFrame owner, SettingsStorage settings, File fallbackRoot,
                          Map<String, String> moduleNames, Runnable onChanged) {
        super(Lang.t("settings.window.title", Version.title()));
        this.settings = settings;
        this.fallbackRoot = fallbackRoot;
        this.onChanged = onChanged == null ? new Runnable() {
            @Override
            public void run() {
            }
        } : onChanged;

        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setSize(940, 620);
        setMinimumSize(new Dimension(820, 520));
        setLocationRelativeTo(owner);
        buildUi(moduleNames);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent e) {
                onChanged.run();
            }
        });
    }

    private void buildUi(Map<String, String> moduleNames) {
        getContentPane().removeAll();
        navModel.clear();
        cardHost.removeAll();
        JPanel top = new JPanel(new BorderLayout());
        top.setBorder(BorderFactory.createEmptyBorder(10, 14, 6, 14));
        JLabel t = new JLabel(Lang.t("settings.title"));
        t.setFont(t.getFont().deriveFont(Font.BOLD, 16f));
        JLabel sub = new JLabel(Lang.t("settings.subtitle"));
        sub.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
        top.add(t, BorderLayout.NORTH);
        top.add(sub, BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);

        for (String s : labels) navModel.addElement(s);
        nav.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        nav.setFixedCellHeight(34);
        nav.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        nav.addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            int i = nav.getSelectedIndex();
            if (i >= 0 && i < KEYS.length) cards.show(cardHost, KEYS[i]);
        });

        JScrollPane navScroll = new JScrollPane(nav);
        navScroll.setBorder(BorderFactory.createTitledBorder(Lang.t("settings.border.items")));
        navScroll.setPreferredSize(new Dimension(210, 460));

        cardHost.setBorder(BorderFactory.createEmptyBorder(0, 8, 0, 0));
        cardHost.add(SettingsPanel.remember(settings, moduleNames, onChanged), KEYS[0]);
        cardHost.add(SettingsPanel.general(settings, fallbackRoot, onChanged), KEYS[1]);
        cardHost.add(SettingsPanel.classify(settings, fallbackRoot, onChanged), KEYS[2]);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, navScroll, cardHost);
        split.setDividerLocation(220);
        split.setResizeWeight(0.0);
        add(split, BorderLayout.CENTER);

        JButton reset = new JButton(Lang.t("settings.btn.reset"));
        JButton close = new JButton(Lang.t("settings.btn.close"));
        JLabel tip = new JLabel("  " + shorts[0] + "　|　" + shorts[1] + "　|　" + shorts[2]);
        tip.setForeground(new java.awt.Color(0x66, 0x66, 0x66));

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 6));
        right.add(reset);
        right.add(close);
        JPanel langRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        langRow.add(new JLabel(Lang.t("settings.language") + ":"));
        final java.util.List<String> langIds = Lang.available();
        javax.swing.JComboBox<String> langBox = new javax.swing.JComboBox<String>();
        for (String id : langIds) langBox.addItem(Lang.displayName(id));
        int cur = langIds.indexOf(Lang.locale());
        langBox.setSelectedIndex(cur < 0 ? 0 : cur);
        langBox.setToolTipText(Lang.t("settings.language.hint"));
        langRow.add(langBox);
        JLabel langHint = new JLabel(Lang.t("settings.language.hint"));
        langHint.setForeground(new java.awt.Color(0x88, 0x88, 0x88));
        langRow.add(langHint);
        langBox.addActionListener(e -> {
            int idx = langBox.getSelectedIndex();
            if (idx < 0 || idx >= langIds.size()) return;
            String id = langIds.get(idx);
            if (id.equals(Lang.locale())) return;
            Lang.setLocale(id);
            settings.setLocale(id);
            buildUi(moduleNames);
            onChanged.run();
        });

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setBorder(BorderFactory.createEmptyBorder(2, 12, 8, 12));
        JPanel leftCol = new JPanel(new java.awt.GridLayout(2, 1, 0, 2));
        leftCol.add(langRow);
        leftCol.add(tip);
        bottom.add(leftCol, BorderLayout.WEST);
        bottom.add(right, BorderLayout.EAST);
        add(bottom, BorderLayout.SOUTH);

        reset.addActionListener(e -> {
            int pick = JOptionPane.showConfirmDialog(this,
                    Lang.t("settings.confirm.reset"),
                    Lang.t("settings.btn.reset"), JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
            if (pick != JOptionPane.OK_OPTION) return;
            settings.resetToDefaults();
            rebuildCards(moduleNames);
            onChanged.run();
        });
        close.addActionListener(e -> dispose());

        nav.setSelectedIndex(0);
        revalidate();
        repaint();
    }

    /** 恢复默认后重建三张卡片，让控件状态与存储一致。 */
    private void rebuildCards(Map<String, String> moduleNames) {
        cardHost.removeAll();
        cardHost.add(SettingsPanel.remember(settings, moduleNames, onChanged), KEYS[0]);
        cardHost.add(SettingsPanel.general(settings, fallbackRoot, onChanged), KEYS[1]);
        cardHost.add(SettingsPanel.classify(settings, fallbackRoot, onChanged), KEYS[2]);
        cardHost.revalidate();
        cardHost.repaint();
        nav.setSelectedIndex(0);
        cards.show(cardHost, KEYS[0]);
    }
}
