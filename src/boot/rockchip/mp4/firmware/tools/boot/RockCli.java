package rockchip.mp4.firmware.tools.boot;

import rockchip.mp4.firmware.tools.core.i18n.Lang;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import rockchip.mp4.firmware.tools.core.rock.RockAnalyzer;
import rockchip.mp4.firmware.tools.core.rock.RockReport;
import rockchip.mp4.firmware.tools.core.rock.RockTable;

/** `rock` 子命令：ROCK 头 + 目录表容器探测。 */
public final class RockCli {

    public static final long MAX_BYTES = 512L * 1024L * 1024L;

    public static final class Options {
        public File input;
        public File out;
        public boolean quiet;
    }

    private RockCli() {
    }

    public static int run(Options o) {
        List<File> files = new ArrayList<File>();
        if (o.input == null || !o.input.exists()) {
            System.out.println(Lang.t("cli.err.inputMissing") + (o.input == null ? Lang.t("word.empty") : o.input.getPath()));
            return 2;
        }
        if (o.input.isDirectory()) {
            File[] all = o.input.listFiles();
            if (all != null) {
                Arrays.sort(all);
                for (File f : all) {
                    if (f.isFile()) {
                        files.add(f);
                    }
                }
            }
        } else {
            files.add(o.input);
        }
        if (files.isEmpty()) {
            System.out.println(Lang.t("cli.err.emptyDir"));
            return 2;
        }
        File base = o.out;
        if (base == null) {
            base = new File(files.get(0).getParentFile(), "rock_out");
        }
        if (!base.exists() && !base.mkdirs()) {
            System.out.println(Lang.t("cli.err.outdir") + base.getPath());
            return 2;
        }
        int ok = 0;
        for (File f : files) {
            String name = f.getName();
            int dot = name.lastIndexOf('.');
            String stem = dot > 0 ? name.substring(0, dot) : name;
            File dir = files.size() == 1 ? base : new File(base, stem);
            if (!dir.exists() && !dir.mkdirs()) {
                System.out.println("[rock] " + name + " " + Lang.t("word.outdirSkipped"));
                continue;
            }
            long t0 = System.currentTimeMillis();
            byte[] d;
            try {
                d = RockTable.readAll(f, MAX_BYTES);
            } catch (IOException e) {
                System.out.println("[rock] " + name + " " + Lang.t("word.readFail") + e.getMessage());
                continue;
            }
            RockTable t = RockTable.probe(d);
            if (!t.valid()) {
                System.out.println("[rock] " + name + " " + Lang.t("word.noRockTable") + t.notes);
                continue;
            }
            RockAnalyzer.Ctx c = RockAnalyzer.analyze(d, t);
            List<String> warn = t.validate();
            long ms = System.currentTimeMillis() - t0;
            try {
                RockReport.writeTable(dir, t, c);
                RockReport.writeMap(dir, f, t, c);
                RockReport.writeBlocks(dir, c);
                RockReport.writeTexts(dir, c);
                RockReport.writeFontPng(dir, d, c);
                RockReport.writePixelPng(dir, d, c);
                RockReport.writeReport(dir, f, t, c, warn, ms);
            } catch (IOException e) {
                System.out.println("[rock] " + name + " " + Lang.t("word.writeFail") + e.getMessage());
                continue;
            }
            ok++;
            if (!o.quiet) {
                System.out.println("[rock] " + name + Lang.t("cli.tableEq") + RockTable.hex(t.tableOffset)
                        + Lang.t("cli.entryEq") + t.entryCount + Lang.t("cli.fontEq") + c.fonts.size()
                        + Lang.t("cli.pixelEq") + c.pixels.size() + Lang.t("cli.indexEq") + c.indexes.size()
                        + Lang.t("cli.plainEq") + c.texts.size() + Lang.t("cli.elapsedEq") + ms + "ms → " + dir.getPath());
            }
        }
        System.out.println(Lang.t("cli.done") + " " + ok + "/" + files.size());
        return ok > 0 ? 0 : 1;
    }
}
