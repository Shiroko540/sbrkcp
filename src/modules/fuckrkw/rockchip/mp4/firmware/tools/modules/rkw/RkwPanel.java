package rockchip.mp4.firmware.tools.modules.rkw;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import javax.swing.JCheckBox;
import javax.swing.JPanel;
import rockchip.mp4.firmware.tools.api.AbstractModulePanel;
import rockchip.mp4.firmware.tools.api.ModuleContext;
import rockchip.mp4.firmware.tools.api.FirmwareModule;
import rockchip.mp4.firmware.tools.api.UnpackOptions;

/** RKW 面板：仅额外提供"只列清单"与"垂直翻转"。本模块不提供任何内嵌资源递归开关。 */
public final class RkwPanel extends AbstractModulePanel {

    private final JCheckBox listOnly = new JCheckBox(Lang.t("rkw.opt.listOnly"));
    private final JCheckBox flip = new JCheckBox(Lang.t("common.opt.flip"));

    public RkwPanel(FirmwareModule module, ModuleContext ctx) {
        super(module, ctx);
        JPanel extra = new JPanel();
        extra.add(listOnly);
        extra.add(flip);
        add(extra, java.awt.BorderLayout.SOUTH);
        appendLog(module.info().description);
        appendLog(Lang.t("rkw.log.hint"));
    }

    @Override
    protected UnpackOptions collectOptions() {
        UnpackOptions o = UnpackOptions.defaults();
        o.listOnly = listOnly.isSelected();
        o.flip = flip.isSelected();
        return o;
    }
}
