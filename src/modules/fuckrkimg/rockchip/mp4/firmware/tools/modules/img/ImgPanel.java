package rockchip.mp4.firmware.tools.modules.img;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.awt.GridLayout;
import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import rockchip.mp4.firmware.tools.api.AbstractModulePanel;
import rockchip.mp4.firmware.tools.api.ModuleContext;
import rockchip.mp4.firmware.tools.api.FirmwareModule;
import rockchip.mp4.firmware.tools.api.UnpackOptions;

/** 镜像面板：L1 解包主体 + “其他功能”勾选项（清单、文本转码）。 */
public final class ImgPanel extends AbstractModulePanel {

    private final JCheckBox manifest = new JCheckBox(Lang.t("img.opt.manifest"));
    private final JCheckBox transcode = new JCheckBox(Lang.t("img.opt.transcode"));

    public ImgPanel(FirmwareModule module, ModuleContext ctx) {
        super(module, ctx);
        JPanel extra = new JPanel(new GridLayout(0, 1));
        extra.setBorder(BorderFactory.createTitledBorder(Lang.t("common.border.extra")));
        extra.add(new JLabel(Lang.t("img.label.body")));
        extra.add(manifest);
        extra.add(transcode);
        add(extra, java.awt.BorderLayout.SOUTH);
        appendLog(module.info().description);
    }

    @Override
    protected UnpackOptions collectOptions() {
        UnpackOptions o = UnpackOptions.defaults();
        o.fatManifest = manifest.isSelected();
        o.fatTranscodeText = transcode.isSelected();
        return o;
    }
}
