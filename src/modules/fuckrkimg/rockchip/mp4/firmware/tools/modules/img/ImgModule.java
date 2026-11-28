package rockchip.mp4.firmware.tools.modules.img;


import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.io.File;
import javax.swing.JComponent;
import rockchip.mp4.firmware.tools.api.ModuleContext;
import rockchip.mp4.firmware.tools.api.ModuleInfo;
import rockchip.mp4.firmware.tools.api.ProgressListener;
import rockchip.mp4.firmware.tools.api.FirmwareModule;
import rockchip.mp4.firmware.tools.api.UnpackOptions;
import rockchip.mp4.firmware.tools.api.UnpackResult;
import rockchip.mp4.firmware.tools.core.BigFile;
import rockchip.mp4.firmware.tools.core.Engine;
import rockchip.mp4.firmware.tools.core.Firmware;

/** 裸镜像：FAT16/FAT32 解出文件；加密或无结构镜像给出判定结论并以 exit 0 结束。 */
public final class ImgModule implements FirmwareModule {

    private static final ModuleInfo INFO = new ModuleInfo(
            "fuckrkimg", Lang.t("module.img.name"), "0.0.4", 2,
            Lang.t("module.img.category"), new String[]{"img"}, 30,
            Lang.t("module.img.desc"));

    @Override
    public ModuleInfo info() {
        return INFO;
    }

    @Override
    public UnpackResult unpack(File input, File outDir, ProgressListener progress, UnpackOptions options)
            throws Exception {
        ProgressListener pl = progress == null ? ProgressListener.NONE : progress;
        UnpackOptions opt = options == null ? UnpackOptions.defaults() : options;
        UnpackResult r = new UnpackResult();
        r.moduleId = INFO.id;
        r.input = input;
        r.outDir = outDir;
        try (BigFile f = new BigFile(input)) {
            Firmware.Detection d = Firmware.detect(f);
            r.kind = d.kind.name();
            pl.log(d.detail == null ? Lang.t("img.log.verdict", d.kind) : Lang.t("img.log.verdictDetail", d.kind, d.detail));
            if (d.kind == Firmware.Kind.FAT16 || d.kind == Firmware.Kind.FAT32) {
                r = Engine.runFat(input, outDir, pl, opt);
                r.moduleId = INFO.id;
            } else {
                // U6.BIN / Image.code.bin 这类：不硬解，只给判定结论
                Engine.analyseUnknown(f, r);
                if (r.encrypted) r.kind = "ENCRYPTED";
                r.exitCode = 0;
            }
        }
        if (!opt.listOnly) {
            Engine.writeReport(r, outDir);
        }
        pl.progress(100, Lang.t("common.progress.done"));
        return r;
    }

    @Override
    public JComponent createPanel(ModuleContext ctx) {
        return new ImgPanel(this, ctx);
    }
}
