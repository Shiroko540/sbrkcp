package rockchip.mp4.firmware.tools.modules.rkw;


import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.io.File;
import javax.swing.JComponent;
import rockchip.mp4.firmware.tools.api.ModuleContext;
import rockchip.mp4.firmware.tools.api.ModuleInfo;
import rockchip.mp4.firmware.tools.api.ProgressListener;
import rockchip.mp4.firmware.tools.api.FirmwareModule;
import rockchip.mp4.firmware.tools.api.UnpackOptions;
import rockchip.mp4.firmware.tools.api.UnpackResult;
import rockchip.mp4.firmware.tools.core.Engine;

/** OPPO S9 一类的 .RKW 资源包（RKDL 头 + 文件表）。只解外壳，不解释内嵌的其它格式。 */
public final class RkwModule implements FirmwareModule {

    private static final ModuleInfo INFO = new ModuleInfo(
            "fuckrkw", Lang.t("module.rkw.name"), "0.0.4", 2,
            Lang.t("module.rkw.category"), new String[]{"rkw"}, 10,
            Lang.t("module.rkw.desc"));

    @Override
    public ModuleInfo info() {
        return INFO;
    }

    @Override
    public UnpackResult unpack(File input, File outDir, ProgressListener progress, UnpackOptions options)
            throws Exception {
        ProgressListener pl = progress == null ? ProgressListener.NONE : progress;
        UnpackOptions opt = options == null ? UnpackOptions.defaults() : options;
        UnpackResult r = Engine.runRkw(input, outDir, pl, opt);
        if (!opt.listOnly) {
            Engine.writeReport(r, outDir);
        }
        pl.progress(100, Lang.t("common.progress.done"));
        return r;
    }

    @Override
    public JComponent createPanel(ModuleContext ctx) {
        return new RkwPanel(this, ctx);
    }
}
