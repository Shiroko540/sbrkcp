package rockchip.mp4.firmware.tools.modules.rfw;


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
import rockchip.mp4.firmware.tools.modules.rfw.rk26.Rk26Block;
import rockchip.mp4.firmware.tools.modules.rfw.rk26.Rk26Extract;
import rockchip.mp4.firmware.tools.modules.rfw.rk26.Rk26Format;
import rockchip.mp4.firmware.tools.modules.rfw.rk26.Rk26LayoutDetector;
import rockchip.mp4.firmware.tools.modules.rfw.rk26.Rk26Targets;

/**
 * .RFW 整机固件：先判外壳类型——RK26 索引表走 rk26 子包（文案 / 图片双通道），
 * 其余仍按 WFKR 分区表逐分区落盘（老路径，产物不变）。
 */
public final class RfwModule implements FirmwareModule {

    private static final ModuleInfo INFO = new ModuleInfo(
            "fuckrfw", Lang.t("module.rfw.name"), "0.0.5", 2,
            Lang.t("module.rfw.category"), new String[]{"rfw"}, 20,
            Lang.t("module.rfw.desc"));

    @Override
    public ModuleInfo info() {
        return INFO;
    }

    @Override
    public UnpackResult unpack(File input, File outDir, ProgressListener progress, UnpackOptions options)
            throws Exception {
        ProgressListener pl = progress == null ? ProgressListener.NONE : progress;
        UnpackOptions opt = options == null ? UnpackOptions.defaults() : options;

        Rk26LayoutDetector.Detect det = Rk26LayoutDetector.detect(input);
        if (det.isRk26()) {
            pl.log(Lang.t("rfw.log.rk26Index", det.level, det.blockCount, det.tailGap));
            byte[] head = Rk26Block.read(input, 0, Math.min(input.length(), 65536));
            Rk26Format.Layout lay = Rk26Format.parse(head, input.length());
            if (!lay.blocks.isEmpty()) {
                Rk26Targets t;
                try {
                    t = Rk26Extract.resolve(opt);
                } catch (IllegalArgumentException e) {
                    UnpackResult bad = new UnpackResult();
                    bad.moduleId = INFO.id;
                    bad.input = input;
                    bad.outDir = outDir;
                    bad.exitCode = 2;
                    bad.note(e.getMessage());
                    return bad;
                }
                UnpackResult r = new UnpackResult();
                r = Rk26Extract.run(input, lay, t, outDir, pl, opt, r);
                if (!opt.listOnly && r.exitCode == 0 && !r.cancelled) {
                    Engine.writeReport(r, outDir);
                }
                return r;
            }
            pl.log(Lang.t("rfw.log.rk26Fallback"));
        }

        UnpackResult r = Engine.runRfw(input, outDir, pl, opt);
        r.moduleId = INFO.id;
        if (!opt.listOnly) {
            Engine.writeReport(r, outDir);
        }
        pl.progress(100, Lang.t("common.progress.done"));
        return r;
    }

    @Override
    public JComponent createPanel(ModuleContext ctx) {
        return new RfwPanel(this, ctx);
    }
}
