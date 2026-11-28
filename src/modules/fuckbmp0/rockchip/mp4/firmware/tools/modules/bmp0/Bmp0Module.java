package rockchip.mp4.firmware.tools.modules.bmp0;


import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.io.File;
import java.util.List;
import javax.swing.JComponent;
import rockchip.mp4.firmware.tools.api.BlockJob;
import rockchip.mp4.firmware.tools.api.ImageHost;
import rockchip.mp4.firmware.tools.api.ModuleContext;
import rockchip.mp4.firmware.tools.api.ModuleInfo;
import rockchip.mp4.firmware.tools.api.ProgressListener;
import rockchip.mp4.firmware.tools.api.FirmwareModule;
import rockchip.mp4.firmware.tools.api.UnpackOptions;
import rockchip.mp4.firmware.tools.api.UnpackResult;
import rockchip.mp4.firmware.tools.core.Engine;
import rockchip.mp4.firmware.tools.core.image.DefaultImageHost;

/**
 * BMP0.BIN 等 RKRS 资源归档：索引表定界 + 8 字节块头 + BGR32/RLE 解码。
 * 同时作为 {@link ImageHost} 供容器模块（如 RK26）委托解码像素。
 */
public final class Bmp0Module implements FirmwareModule, ImageHost {

    /** 像素解码本体在 core，这里只做能力登记。 */
    private final DefaultImageHost host = new DefaultImageHost();

    private static final ModuleInfo INFO = new ModuleInfo(
            "fuckbmp0", Lang.t("module.bmp0.name"), "0.0.4", 2,
            Lang.t("module.bmp0.category"), new String[]{"rkz", "rkrs", "bmp0"}, 40,
            Lang.t("module.bmp0.desc"));

    @Override
    public ModuleInfo info() {
        return INFO;
    }

    @Override
    public UnpackResult unpack(File input, File outDir, ProgressListener progress, UnpackOptions options)
            throws Exception {
        ProgressListener pl = progress == null ? ProgressListener.NONE : progress;
        UnpackOptions opt = options == null ? UnpackOptions.defaults() : options;
        UnpackResult r = Engine.runRkrs(input, outDir, pl, opt);
        r.moduleId = INFO.id;
        if (!opt.listOnly) {
            Engine.writeReport(r, outDir);
        }
        pl.progress(100, Lang.t("common.progress.done"));
        return r;
    }

    @Override
    public JComponent createPanel(ModuleContext ctx) {
        return new Bmp0Panel(this, ctx);
    }

    // ---- ImageHost ----

    @Override
    public String id() {
        return "bmp0";
    }

    @Override
    public int importBlocks(List<BlockJob> jobs, File outDir, ProgressListener pl) throws Exception {
        return host.importBlocks(jobs, outDir, pl);
    }
}
