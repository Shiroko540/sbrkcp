package rockchip.mp4.firmware.tools.modules.rfw;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import rockchip.mp4.firmware.tools.api.AbstractModulePanel;
import rockchip.mp4.firmware.tools.api.ModuleContext;
import rockchip.mp4.firmware.tools.api.FirmwareModule;
import rockchip.mp4.firmware.tools.api.UnpackOptions;

/** RFW 面板：分区原像是主产物，图片是附加产物。 */
public final class RfwPanel extends AbstractModulePanel {

    private final JCheckBox listOnly = new JCheckBox(Lang.t("rfw.opt.listOnly"));
    private final JCheckBox flip = new JCheckBox(Lang.t("common.opt.flip"));

    public RfwPanel(FirmwareModule module, ModuleContext ctx) {
        super(module, ctx);
        JPanel extra = new JPanel();
        extra.add(new JLabel(Lang.t("rfw.label.part")));
        extra.add(listOnly);
        extra.add(flip);
        add(extra, java.awt.BorderLayout.SOUTH);
        appendLog(module.info().description);
    }

    @Override
    protected UnpackOptions collectOptions() {
        UnpackOptions o = UnpackOptions.defaults();
        o.listOnly = listOnly.isSelected();
        o.flip = flip.isSelected();
        return o;
    }
}
