package rockchip.mp4.firmware.tools.modules.bmp0;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import rockchip.mp4.firmware.tools.api.AbstractModulePanel;
import rockchip.mp4.firmware.tools.api.ModuleContext;
import rockchip.mp4.firmware.tools.api.FirmwareModule;
import rockchip.mp4.firmware.tools.api.UnpackOptions;

/** BMP0 面板：透明度由品红色键自动处理；其他功能只留翻转、列清单与对拍/诊断开关。 */
public final class Bmp0Panel extends AbstractModulePanel {

    private final JCheckBox listOnly = new JCheckBox(Lang.t("bmp0.opt.listOnly"));
    private final JCheckBox flip = new JCheckBox(Lang.t("common.opt.flip"));
    private final JCheckBox manifest = new JCheckBox(Lang.t("common.opt.manifest"));
    private final JCheckBox diag = new JCheckBox(Lang.t("bmp0.opt.diag"));

    public Bmp0Panel(FirmwareModule module, ModuleContext ctx) {
        super(module, ctx);

        JPanel extra = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        extra.setBorder(BorderFactory.createTitledBorder(Lang.t("common.border.extra")));
        extra.add(new JLabel(Lang.t("bmp0.opt.magenta")));
        extra.add(listOnly);
        extra.add(flip);
        extra.add(manifest);
        extra.add(diag);
        add(extra, BorderLayout.SOUTH);

        manifest.setToolTipText(Lang.t("bmp0.manifestHint"));
        diag.setToolTipText(Lang.t("bmp0.tip.diag"));
        appendLog(module.info().description);
    }

    @Override
    protected UnpackOptions collectOptions() {
        UnpackOptions o = UnpackOptions.defaults();
        o.listOnly = listOnly.isSelected();
        o.flip = flip.isSelected();
        o.bmp0Manifest = manifest.isSelected();
        o.bmp0Diag = diag.isSelected();
        return o;
    }
}
