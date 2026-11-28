package rockchip.mp4.firmware.tools.modules.strings;


import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JComponent;
import rockchip.mp4.firmware.tools.api.ModuleContext;
import rockchip.mp4.firmware.tools.api.ModuleInfo;
import rockchip.mp4.firmware.tools.api.ProgressListener;
import rockchip.mp4.firmware.tools.api.FirmwareModule;
import rockchip.mp4.firmware.tools.api.ResourceSink;
import rockchip.mp4.firmware.tools.api.UnpackOptions;
import rockchip.mp4.firmware.tools.api.UnpackResult;
import rockchip.mp4.firmware.tools.core.text.StringsProbe;
import rockchip.mp4.firmware.tools.core.text.StringsRunner;

/**
 * 界面文案模块（dist/other/strings.jar）：从任意固件/容器/目录里提取界面文案。
 * 提取与导出逻辑全部走 core 的 {@link StringsRunner}，与 CLI 同一实现。
 * 同时作为 {@link ResourceSink} 接收容器模块（如 RK26）投来的资源清单表格。
 */
public final class StringsModule implements FirmwareModule, ResourceSink {

    /** 最近一次创建的面板；容器模块可能在面板尚未打开时投递，先存着。 */
    private volatile StringsPanel panel;
    private final List<PendingTable> pending = new ArrayList<PendingTable>();

    private static final class PendingTable {
        final String title;
        final String[] columns;
        final List<Object[]> rows;

        PendingTable(String title, String[] columns, List<Object[]> rows) {
            this.title = title;
            this.columns = columns;
            this.rows = rows;
        }
    }

    private static final ModuleInfo INFO = new ModuleInfo(
            "strings", Lang.t("module.strings.name"), "0.0.4", 2,
            Lang.t("module.strings.category"), new String[0], 90,
            Lang.t("module.strings.desc"));

    @Override
    public ModuleInfo info() {
        return INFO;
    }

    /** headless 走 BootMain 的 strings 分支；此处保留可编程入口。 */
    @Override
    public UnpackResult unpack(File input, File outDir, ProgressListener progress, UnpackOptions options) {
        UnpackResult r = new UnpackResult();
        r.moduleId = INFO.id;
        r.input = input;
        r.outDir = outDir;
        r.kind = "STRINGS";
        StringsRunner.Options o = StringsRunner.Options.of(input);
        o.outDir = outDir;
        if (progress != null) o.quiet = false;
        StringsRunner.Log log = progress == null ? null : new StringsRunner.Log() {
            @Override
            public void line(String s) {
                progress.log(s);
            }
        };
        StringsProbe.Report rep = StringsRunner.probe(o, log);
        try {
            List<File> files = StringsRunner.export(rep, o, log);
            r.fileCount = files.size();
            for (File f : files) r.note(Lang.t("strings.note.output", f.getName()));
        } catch (Throwable t) {
            r.note(Lang.t("strings.note.exportFail", t));
            r.exitCode = 4;
        }
        r.notes.add(Lang.t("strings.note.counts", rep.total(), rep.structured.size(), rep.bare.size()));
        if (rep.empty()) {
            r.notes.add(Lang.t("strings.note.empty"));
            r.exitCode = 5;
        }
        return r;
    }

    @Override
    public JComponent createPanel(ModuleContext ctx) {
        StringsPanel p = new StringsPanel(ctx);
        panel = p;
        synchronized (pending) {
            for (PendingTable t : pending) p.attachResourceTable(t.title, t.columns, t.rows);
            pending.clear();
        }
        return p;
    }

    // ---- ResourceSink ----

    @Override
    public String id() {
        return "strings";
    }

    @Override
    public void attachResourceTable(String title, String[] columns, List<Object[]> rows) {
        StringsPanel p = panel;
        if (p != null) {
            p.attachResourceTable(title, columns, rows);
            return;
        }
        synchronized (pending) {
            pending.add(new PendingTable(title, columns, rows));
        }
    }
}
