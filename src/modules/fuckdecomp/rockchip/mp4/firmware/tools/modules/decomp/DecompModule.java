package rockchip.mp4.firmware.tools.modules.decomp;

import java.io.File;
import javax.swing.JComponent;
import rockchip.mp4.firmware.tools.api.FirmwareModule;
import rockchip.mp4.firmware.tools.api.ModuleContext;
import rockchip.mp4.firmware.tools.api.ModuleInfo;
import rockchip.mp4.firmware.tools.api.ProgressListener;
import rockchip.mp4.firmware.tools.api.UnpackOptions;
import rockchip.mp4.firmware.tools.api.UnpackResult;
import rockchip.mp4.firmware.tools.core.decomp.Decompiler;
import rockchip.mp4.firmware.tools.core.decomp.FormatProbe;
import rockchip.mp4.firmware.tools.core.decomp.SbrkFormatException;
import rockchip.mp4.firmware.tools.core.i18n.Lang;

/**
 * 固件格式闸门与静态反编译模块（dist/main/fuckdecomp.jar）。
 *
 * <p>只依赖 {@code com.sbrk.core}：闸门 {@link FormatProbe}、编排 {@link Decompiler}。
 * 不 import fuckrkw / fuckrfw / fuckbmp0 的任何类 —— 容器解包与代码反编译是两条独立链路，
 * 反编译只认「闸门放行的 ARM 代码区」。</p>
 */
public final class DecompModule implements FirmwareModule {

    public static final String ID = "fuckdecomp";
    public static final String VERSION = "0.1.0";

    private static final ModuleInfo INFO = new ModuleInfo(
            ID, Lang.t("module.decomp.name"), VERSION, 2,
            Lang.t("module.decomp.category"), new String[]{"rkw", "img", "rfw", "bin"}, 60,
            Lang.t("module.decomp.desc"));

    @Override
    public ModuleInfo info() {
        return INFO;
    }

    @Override
    public UnpackResult unpack(File input, File outDir, ProgressListener progress, UnpackOptions options) {
        UnpackResult r = new UnpackResult();
        r.moduleId = ID;
        r.input = input;
        r.outDir = outDir;
        r.kind = "DECOMP";
        boolean dryRun = options != null && options.listOnly;
        try {
            Decompiler.Outcome o = Decompiler.decompile(input, outDir, dryRun, true, true, progress);
            r.kind = o.probe == null ? "DECOMP" : o.probe.kind.name();
            r.fileCount = o.files.size();
            if (o.probe != null) {
                r.note(o.probe.summary());
                for (String k : o.probe.notes.keySet()) {
                    r.note("  " + k + " = " + o.probe.notes.get(k));
                }
            }
            if (o.skipped) {
                r.note(o.skipReason);
            }
            if (o.graph != null) {
                r.note(Lang.t("decomp.note.funcs", o.graph.size(), o.graph.edges.size(),
                        o.graph.prologueCount, o.graph.syntheticCount));
            }
            if (o.stats != null) {
                r.note(Lang.t("decomp.note.insn", o.stats.insnCount, o.stats.illegalCount,
                        o.stats.mmioUnique, o.stats.mmioRefs));
                for (String f : o.files) {
                    r.note(f);
                }
            }
            if (o.dryRun) {
                r.note(Lang.t("decomp.note.dryRun"));
            } else if (o.report != null) {
                r.note(Lang.t("decomp.note.report", o.report.getAbsolutePath()));
            }
            r.note(Lang.t("decomp.note.elapsed", o.elapsedMs));
            for (String line : r.notes) {
                if (progress != null) progress.log(line);
            }
            r.exitCode = 0;
        } catch (SbrkFormatException e) {
            r.exitCode = 3;
            r.unknown = true;
            r.note(Lang.t("decomp.note.rejected", e.code, e.getMessage()));
            for (String d : e.detail) {
                r.note("  " + d);
            }
            if (progress != null) {
                progress.warn(Lang.t("decomp.note.rejected", e.code, e.getMessage()));
                for (String d : e.detail) progress.warn("  " + d);
            }
        } catch (Throwable t) {
            r.exitCode = 4;
            r.note(Lang.t("decomp.note.fail", String.valueOf(t)));
            if (progress != null) progress.warn(String.valueOf(t));
        }
        return r;
    }

    @Override
    public JComponent createPanel(ModuleContext ctx) {
        return new DecompPanel(ctx);
    }

    /** 供 CLI/自检直接调用：只做闸门判定，不写盘。 */
    public static String probeOnly(File f) {
        try {
            return FormatProbe.probe(f).summary();
        } catch (Throwable t) {
            return "probe failed: " + t;
        }
    }
}
