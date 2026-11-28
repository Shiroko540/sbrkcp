package rockchip.mp4.firmware.tools.modules.rfw.rk26;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.awt.event.ItemEvent;
import java.awt.event.ItemListener;
import java.awt.event.KeyEvent;
import java.lang.reflect.InvocationTargetException;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.KeyStroke;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * RK26 提取目标弹窗：只有「提取文案」「图片资源」两项，外加一个记忆开关。
 *
 * <p>约定：两项都不勾也能点「开始」，但等同于取消（不建输出目录、不写盘）。
 * 首次使用不预勾选（记忆为空即全不勾），勾了「记住」才写 Preferences。</p>
 */
public final class Rk26TargetDialog {

    private Rk26TargetDialog() {
    }

    /**
     * 在 EDT 上弹窗并阻塞等待结果。
     *
     * @param preset 预勾选（来自记忆，可为 null）
     * @return 用户选择；取消/关闭返回 null
     */
    public static Rk26Targets resolve(final Rk26Targets preset) {
        if (Rk26Extract.isHeadless() || java.awt.GraphicsEnvironment.isHeadless()) {
            return Rk26Targets.imagesOnly();
        }
        final Rk26Targets[] out = new Rk26Targets[1];
        Runnable task = new Runnable() {
            @Override
            public void run() {
                out[0] = show(preset);
            }
        };
        if (SwingUtilities.isEventDispatchThread()) {
            task.run();
            return out[0];
        }
        try {
            SwingUtilities.invokeAndWait(task);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            // 事故整改：这里返回 null 会被上层当成「用户取消」——退出码 0、不建目录、不报错，
            // 表现就是"不出图却一切正常"。异常必须留痕，并按默认策略继续出图。
            System.err.println(Lang.t("rk26.dlg.warnInterrupted"));
            return Rk26Targets.imagesOnly();
        } catch (InvocationTargetException e) {
            System.err.println(Lang.t("rk26.dlg.warnError", e.getCause()));
            if (e.getCause() != null) e.getCause().printStackTrace();
            return Rk26Targets.imagesOnly();
        } catch (Throwable e) {
            // AWT 未就绪时抛的是 Error（AWTError / HeadlessException），不是 Exception
            System.err.println(Lang.t("rk26.dlg.warnNoAwt", e));
            return Rk26Targets.imagesOnly();
        }
        return out[0];
    }

    private static Rk26Targets show(Rk26Targets preset) {
        final JDialog dlg = new JDialog();
        dlg.setTitle(Lang.t("rk26.dlg.title"));
        dlg.setModalityType(Dialog.ModalityType.APPLICATION_MODAL);
        dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JPanel body = new JPanel(new BorderLayout(8, 8));
        body.setBorder(BorderFactory.createEmptyBorder(12, 14, 10, 14));
        body.add(new JLabel(Lang.t("rk26.dlg.body")), BorderLayout.NORTH);

        final JCheckBox text = new JCheckBox(Lang.t("rk26.dlg.pickText"));
        final JCheckBox image = new JCheckBox(Lang.t("rk26.dlg.pickImage"));
        final JCheckBox remember = new JCheckBox(Lang.t("rk26.dlg.remember"));
        if (preset != null) {
            text.setSelected(preset.text);
            image.setSelected(preset.image);
        }
        JPanel boxes = new JPanel(new GridLayout(3, 1, 2, 2));
        boxes.add(text);
        boxes.add(image);
        boxes.add(remember);
        body.add(boxes, BorderLayout.CENTER);

        final JButton ok = new JButton(Lang.t("common.btn.ok"));
        JButton cancel = new JButton(Lang.t("common.btn.cancel"));
        JPanel south = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 6));
        south.add(cancel);
        south.add(ok);
        // 两项都不勾 = 确定置灰（规格 §1.1）
        ItemListener gate = new ItemListener() {
            @Override
            public void itemStateChanged(ItemEvent e) {
                ok.setEnabled(text.isSelected() || image.isSelected());
            }
        };
        text.addItemListener(gate);
        image.addItemListener(gate);
        ok.setEnabled(text.isSelected() || image.isSelected());
        body.add(south, BorderLayout.SOUTH);

        final Rk26Targets result = new Rk26Targets();
        final boolean[] cancelled = {true};
        ok.addActionListener(e -> {
            result.text = text.isSelected();
            result.image = image.isSelected();
            if (remember.isSelected()) Rk26Prefs.save(result);
            cancelled[0] = false;
            dlg.dispose();
        });
        cancel.addActionListener(e -> dlg.dispose());
        // ESC 与取消同义
        dlg.getRootPane().registerKeyboardAction(e -> dlg.dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        dlg.setContentPane(body);
        dlg.pack();
        dlg.setResizable(false);
        dlg.setLocationRelativeTo(null);
        dlg.setVisible(true);
        return cancelled[0] ? null : result;
    }
}
