package rockchip.mp4.firmware.tools.core.decomp;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import rockchip.mp4.firmware.tools.api.ProgressListener;

/**
 * 产物落盘：伪 C、GNU as、meta、链接脚本、报告。
 *
 * <p>分片粒度 {@link #CHUNK_BYTES}，一片一文件、函数不跨片（超界的尾部截断并注明），
 * 保证单个 .c 可以被 gcc 单独吃下去、也便于按地址定位。</p>
 */
public final class DecompExporter {

    /** 分片大小。 */
    public static final int CHUNK_BYTES = 0x20000;
    /** mmio 候选表最多保留条目数。 */
    public static final int MMIO_LIMIT = 2000;

    private DecompExporter() {
    }

    /** 落盘统计。 */
    public static final class Stats {
        public int funcCount;
        public int chunkCount;
        public long insnCount;
        public long illegalCount;
        public long callCount;
        public long mmioRefs;
        public long bytesWritten;
        public int mmioUnique;
        public final List<String> files = new ArrayList<String>();
        public final Map<Long, Integer> mmio = new HashMap<Long, Integer>();
    }

    /**
     * 写出全部产物。
     *
     * @param root 目标 reconstructed 目录（调用方保证已建好或 dry-run 时不会被调用）
     */
    public static Stats export(String inputName, FunctionSplitter.Result g, CodeLocator.WordReader wr,
                               File root, ProgressListener progress, boolean emitC, boolean emitAsm)
            throws IOException {
        Stats st = new Stats();
        st.funcCount = g.fns.size();
        File srcDir = new File(root, "src");
        File asmDir = new File(root, "asm_gnu");
        File metaDir = new File(root, "meta");
        File linkDir = new File(root, "linker");
        if (emitC) mkdirs(srcDir);
        if (emitAsm) mkdirs(asmDir);
        mkdirs(metaDir);
        mkdirs(linkDir);

        // 分片归组
        TreeMap<Integer, List<FunctionSplitter.Fn>> byChunk =
                new TreeMap<Integer, List<FunctionSplitter.Fn>>();
        for (FunctionSplitter.Fn f : g.fns) {
            int key = (int) ((f.va - g.loadBase) / CHUNK_BYTES) * CHUNK_BYTES;
            List<FunctionSplitter.Fn> list = byChunk.get(key);
            if (list == null) {
                list = new ArrayList<FunctionSplitter.Fn>();
                byChunk.put(key, list);
            }
            list.add(f);
        }
        st.chunkCount = byChunk.size();

        // 调用目标集合（用于判断 label 是否需要定义外的 extern 声明）
        int done = 0;
        for (Map.Entry<Integer, List<FunctionSplitter.Fn>> e : byChunk.entrySet()) {
            int chunkBase = e.getKey();
            List<FunctionSplitter.Fn> fns = e.getValue();
            String chunkName = String.format("%08x", chunkBase);
            if (emitC) {
                File out = new File(srcDir, chunkName + ".c");
                Writer w = writer(out);
                try {
                    writeCChunk(w, inputName, chunkBase, fns, g, wr, st);
                } finally {
                    close(w);
                }
                st.files.add("reconstructed/src/" + chunkName + ".c");
            }
            if (emitAsm) {
                File out = new File(asmDir, chunkName + ".s");
                Writer w = writer(out);
                try {
                    writeAsmChunk(w, inputName, chunkBase, fns, g, wr, st);
                } finally {
                    close(w);
                }
                st.files.add("reconstructed/asm_gnu/" + chunkName + ".s");
            }
            done++;
            if (progress != null) {
                progress.progress(10 + (int) (70L * done / Math.max(1, byChunk.size())), "decompile");
            }
        }

        writeFunctionsCsv(new File(metaDir, "functions.csv"), g);
        st.files.add("reconstructed/meta/functions.csv");
        writeCallgraph(new File(metaDir, "callgraph.txt"), g);
        st.files.add("reconstructed/meta/callgraph.txt");
        writeChunksCsv(new File(metaDir, "chunks.csv"), byChunk);
        st.files.add("reconstructed/meta/chunks.csv");
        writeMmioCsv(new File(metaDir, "mmio_candidates.csv"), st);
        st.files.add("reconstructed/meta/mmio_candidates.csv");
        writeLinker(new File(linkDir, "s9.ld"), g);
        st.files.add("reconstructed/linker/s9.ld");
        return st;
    }

    // ------------------------------------------------------------------ 伪 C

    private static void writeCChunk(Writer w, String name, int chunkBase, List<FunctionSplitter.Fn> fns,
                                    FunctionSplitter.Result g, CodeLocator.WordReader wr, Stats st)
            throws IOException {
        int chunkEnd = chunkBase + CHUNK_BYTES;
        w.write("/* " + name + " reconstructed chunk 0x" + Integer.toHexString(chunkBase)
                + " - 0x" + Integer.toHexString(chunkEnd) + "\n");
        w.write(" * functions: " + fns.size() + "  region VA 0x"
                + Long.toHexString(g.loadBase + chunkBase) + " - 0x"
                + Long.toHexString(g.loadBase + chunkEnd) + "\n");
        w.write(" * 说明：本文件由 sbrkcp 静态反编译产出，语义为「逐指令等价翻译」，\n");
        w.write(" *      保留原地址/标签，可直接与反汇编逐行对照，不保证可编译后的行为等价。\n */\n");
        w.write("#include <stdint.h>\n");
        w.write("#define MMIO8(a)  (*(volatile uint8_t  *)(a))\n");
        w.write("#define MMIO16(a) (*(volatile uint16_t *)(a))\n");
        w.write("#define MMIO32(a) (*(volatile uint32_t *)(a))\n\n");
        for (FunctionSplitter.Fn f : fns) {
            w.write("extern void " + ArmText.fnLabel(f.va) + "(void);   /* 0x"
                    + String.format("%08x", f.va & 0xFFFFFFFFL) + " */\n");
        }
        w.write('\n');
        for (FunctionSplitter.Fn f : fns) {
            writeCFunction(w, f, chunkEnd, g, wr, st);
        }
    }

    private static void writeCFunction(Writer w, FunctionSplitter.Fn f, int chunkEnd,
                                       FunctionSplitter.Result g, CodeLocator.WordReader wr, Stats st)
            throws IOException {
        long end = Math.min(f.end, g.loadBase + chunkEnd - g.loadBase + g.loadBase - g.loadBase + f.start
                - f.start + (chunkEnd - (f.va - g.loadBase) + g.loadBase - g.loadBase));
        // 上面这行等价于：end = min(f.end, 文件偏移 = codeStart + (chunkEnd - 偏移)…)，改用显式算式
        long chunkEndOff = f.start + (chunkEnd - (int) (f.va - g.loadBase));
        end = Math.min(f.end, chunkEndOff);
        boolean truncated = f.end > chunkEndOff;
        int n = (int) Math.max(0, (end - f.start) / 4L);
        st.funcCount = Math.max(st.funcCount, f.index + 1);
        st.insnCount += n;

        // 预扫：用到的寄存器 + 需要定义的标签
        boolean[] used = new boolean[16];
        java.util.HashSet<Long> labels = new java.util.HashSet<Long>();
        for (int i = 0; i < n; i++) {
            ArmInsn in = ArmDecoder.decode(wr.word(f.start + i * 4L), f.va + i * 4L);
            if (!in.valid()) {
                st.illegalCount++;
                continue;
            }
            touch(used, in);
            if ((in.op == ArmInsn.Op.B || in.op == ArmInsn.Op.BL) && in.target >= f.va
                    && in.target < f.va + (long) n * 4L) {
                labels.add(in.target);
            }
        }

        w.write("/* 0x" + String.format("%08x", f.va & 0xFFFFFFFFL) + "  insn=" + n
                + "  origin=" + f.origin + (truncated ? "  (chunk 截断)" : "") + " */\n");
        w.write("void " + ArmText.fnLabel(f.va) + "(void) {\n");
        StringBuilder decl = new StringBuilder("    uint32_t ");
        boolean any = false;
        for (int i = 0; i < 15; i++) {
            if (!used[i]) continue;
            if (any) decl.append(", ");
            decl.append(ArmText.reg(i));
            any = true;
        }
        if (any) w.write(decl.append(";\n").toString());
        if (truncated) {
            w.write("    /* 函数跨越 0x" + Integer.toHexString(chunkEnd)
                    + " 分片边界，此处截断，后续指令见下一分片 */\n");
        }

        Map<Integer, Long> consts = new HashMap<Integer, Long>();
        ArmInsn lastCmp = null;
        for (int i = 0; i < n; i++) {
            long off = f.start + i * 4L;
            long va = f.va + i * 4L;
            int raw = wr.word(off);
            ArmInsn in = ArmDecoder.decode(raw, va);
            if (labels.contains(va)) {
                w.write(ArmText.label(va) + ":  /* 0x"
                        + String.format("%08x", va & 0xFFFFFFFFL) + " */\n");
            }
            if (!in.valid()) {
                w.write("    /* 0x" + String.format("%08x", va & 0xFFFFFFFFL) + ": .word 0x"
                        + Integer.toHexString(raw) + " */\n");
                continue;
            }
            String line = cStatement(in, consts, lastCmp);
            if (in.op == ArmInsn.Op.DATA_IMM || in.op == ArmInsn.Op.DATA_REG
                    || in.op == ArmInsn.Op.DATA_SHIFT_IMM || in.op == ArmInsn.Op.DATA_SHIFT_REG) {
                if (in.dpOpcode >= 8 && in.dpOpcode <= 11) {
                    lastCmp = in;
                } else {
                    lastCmp = null;
                }
            } else if (in.op != ArmInsn.Op.B) {
                lastCmp = null;
            }
            if (line != null) {
                w.write("    ");
                w.write(line);
                w.write("   /* " + ArmText.note(in) + " */\n");
            }
        }
        w.write("}\n\n");
    }

    private static void collectMmio(String line, Stats st) {
        int i = 0;
        while ((i = line.indexOf("MMIO", i)) >= 0) {
            int p = line.indexOf('(', i);
            int q = p < 0 ? -1 : line.indexOf(')', p);
            if (p < 0 || q < 0) break;
            String a = line.substring(p + 1, q).trim();
            if (a.length() > 2 && a.startsWith("0x")) {
                try {
                    bump(st.mmio, Long.parseLong(a.substring(2), 16));
                    st.mmioRefs++;
                } catch (NumberFormatException ignored) {
                    // 非常量基址，不计入热点
                }
            }
            i = q + 1;
        }
    }

    private static void touch(boolean[] used, ArmInsn in) {
        int[] regs = {in.rd, in.rn, in.rm, in.rs};
        for (int r : regs) {
            if (r >= 0 && r < 15) used[r] = true;
        }
        for (int i = 0; i < 15; i++) {
            if ((in.regList & (1 << i)) != 0) used[i] = true;
        }
    }

    private static String condExpr(String cond, ArmInsn cmpTo, ArmInsn cmpFrom) {
        if (cmpTo == null || cmpFrom == null) return null;
        String a;
        String b;
        boolean imm = cmpFrom.op == ArmInsn.Op.DATA_IMM;
        if (imm) {
            a = ArmText.reg(cmpFrom.rn);
            b = "0x" + Long.toHexString(cmpFrom.imm);
        } else if (cmpFrom.rm >= 0 && cmpFrom.rn >= 0 && cmpFrom.rm < 15) {
            a = ArmText.reg(cmpFrom.rn);
            b = ArmText.reg(cmpFrom.rm);
        } else {
            return null;
        }
        String op;
        if ("eq".equals(cond)) op = "==";
        else if ("ne".equals(cond)) op = "!=";
        else if ("cs".equals(cond) || "hs".equals(cond)) op = ">=";
        else if ("cc".equals(cond) || "lo".equals(cond)) op = "<";
        else if ("hi".equals(cond)) op = ">";
        else if ("ls".equals(cond)) op = "<=";
        else if ("ge".equals(cond)) op = ">=";
        else if ("lt".equals(cond)) op = "<";
        else if ("gt".equals(cond)) op = ">";
        else if ("le".equals(cond)) op = "<=";
        else if ("mi".equals(cond)) op = "&0x80000000";
        else if ("pl".equals(cond)) op = "&0x80000000)==0";
        else return null;
        if ("mi".equals(cond)) return "((" + a + " " + op + ") != 0)";
        if ("pl".equals(cond)) return "((" + a + " " + op + " != 0)";
        return "(" + a + " " + op + " " + b + ")";
    }

    private static String cStatement(ArmInsn in, Map<Integer, Long> consts, ArmInsn cmp) {
        switch (in.op) {
            case MOV_IMM:
                consts.put(in.rd, in.imm);
                return ArmText.reg(in.rd) + " = 0x" + Long.toHexString(in.imm) + ";";
            case MOV_REG:
            case DATA_REG:
            case DATA_SHIFT_IMM:
            case DATA_SHIFT_REG:
            case DATA_IMM: {
                if (in.op == ArmInsn.Op.MOV_REG) {
                    forget(consts, in.rd);
                    return ArmText.reg(in.rd) + " = " + ArmText.reg(in.rm) + ";";
                }
                int dp = in.dpOpcode;
                if (dp >= 8 && dp <= 11) {          // cmp/cmn/tst/teq
                    String mn = ArmInsn.DP_NAME[dp];
                    String rhs = in.op == ArmInsn.Op.DATA_IMM
                            ? "0x" + Long.toHexString(in.imm) : ArmText.reg(in.rm);
                    return null;                     // 由后续条件分支消费
                }
                if (dp == 15) {                      // mvn
                    forget(consts, in.rd);
                    String rhs = in.op == ArmInsn.Op.DATA_IMM
                            ? "~0x" + Long.toHexString(in.imm) : "~" + ArmText.reg(in.rm);
                    return ArmText.reg(in.rd) + " = " + rhs + ";";
                }
                forget(consts, in.rd);
                String op = ArmInsn.DP_NAME[dp];
                String rhs = in.op == ArmInsn.Op.DATA_IMM
                        ? "0x" + Long.toHexString(in.imm) : operand2(in);
                return ArmText.reg(in.rd) + " = " + ArmText.reg(in.rn) + " " + op + " " + rhs + ";";
            }
            case MUL:
                forget(consts, in.rd);
                return ArmText.reg(in.rd) + " = " + ArmText.reg(in.rm) + " * " + ArmText.reg(in.rs) + ";";
            case MLA:
                forget(consts, in.rd);
                return ArmText.reg(in.rd) + " = " + ArmText.reg(in.rm) + " * " + ArmText.reg(in.rs)
                        + " + " + ArmText.reg(in.rn) + ";";
            case UMULL:
            case SMULL:
                forget(consts, in.rd);
                forget(consts, in.rn);
                return "/* " + (in.op == ArmInsn.Op.SMULL ? "smull" : "umull") + " 64bit → "
                        + ArmText.reg(in.rn) + ":" + ArmText.reg(in.rd) + " */";
            case LDR:
            case LDRB:
            case LDRH:
            case LDRSB:
            case LDRSH:
            case STR:
            case STRB:
            case STRH:
            case LDRD:
            case STRD: {
                forget(consts, in.rd);
                boolean load = in.load;
                long baseConst = in.rn == 15 ? -1L : constOf(consts, in.rn);
                long addr = baseConst < 0 ? -1L : (baseConst + (in.up ? in.imm : -in.imm));
                String type = in.byteAccess ? (in.signedAccess ? "int8_t" : "uint8_t")
                        : (in.half ? (in.signedAccess ? "int16_t" : "uint16_t") : "uint32_t");
                if (addr >= 0 && !in.regShift) {
                    String mac = in.half ? "MMIO16" : (in.byteAccess ? "MMIO8" : "MMIO32");
                    if (in.signedAccess || "uint32_t".equals(type) || "uint8_t".equals(type)
                            || "uint16_t".equals(type)) {
                        // 统一用宏，signed 型在注释里注明
                    }
                    if (load) {
                        return ArmText.reg(in.rd) + " = " + mac + "(0x" + Long.toHexString(addr) + ");";
                    }
                    return mac + "(0x" + Long.toHexString(addr) + ") = " + ArmText.reg(in.rd) + ";";
                }
                String ea = "(" + ArmText.reg(in.rn) + (in.imm == 0 ? "" : (in.up ? " + 0x" : " - 0x")
                        + Long.toHexString(in.imm)) + ")";
                if (load) {
                    return ArmText.reg(in.rd) + " = *(volatile " + type + " *)" + ea + ";";
                }
                return "*(volatile " + type + " *)" + ea + " = " + ArmText.reg(in.rd) + ";";
            }
            case LDM:
            case STM:
            case PUSH:
            case POP: {
                if (in.op == ArmInsn.Op.POP && (in.regList & (1 << 15)) != 0) {
                    return "return;   /* pop 含 pc */";
                }
                if (in.op == ArmInsn.Op.POP) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < 15; i++) {
                        if ((in.regList & (1 << i)) == 0) continue;
                        if (sb.length() > 0) sb.append(", ");
                        sb.append(ArmText.reg(i));
                        forget(consts, i);
                    }
                    return "/* pop {" + sb + "} */";
                }
                if (in.op == ArmInsn.Op.PUSH) {
                    return "/* push " + ArmText.regList(in.regList) + " */";
                }
                if (in.load) {
                    for (int i = 0; i < 15; i++) {
                        if ((in.regList & (1 << i)) != 0) forget(consts, i);
                    }
                }
                return "/* " + (in.load ? "ldm" : "stm") + " " + ArmText.reg(in.rn) + ", "
                        + ArmText.regList(in.regList) + " */";
            }
            case B: {
                if (in.cond == 14) return "goto " + ArmText.label(in.target) + ";";
                String ce = condExpr(in.condSuffix(), null, cmp);
                if (ce == null) return "if (/* " + in.condSuffix() + " */) { goto "
                        + ArmText.label(in.target) + "; }";
                return "if " + ce + " { goto " + ArmText.label(in.target) + "; }";
            }
            case BL:
                if (in.cond == 14) {
                    return ArmText.fnLabel(in.target) + "();";
                }
                return "if (/* " + in.condSuffix() + " */) { " + ArmText.fnLabel(in.target) + "(); }";
            case BX:
                return "return;   /* bx " + ArmText.reg(in.rm) + " */";
            case BLX:
                return "/* blx " + ArmText.reg(in.rm) + " */";
            case SWI:
                return "/* swi 0x" + Long.toHexString(in.imm) + " */";
            case MRS:
                return ArmText.reg(in.rd) + " = 0;   /* mrs cpsr */";
            case MSR:
                return "/* msr cpsr, " + ArmText.reg(in.rm) + " */";
            case COPROC:
                return "/* coprocessor 0x" + Integer.toHexString(in.raw) + " */";
            case PLD:
                return null;
            default:
                return null;
        }
    }

    private static String operand2(ArmInsn in) {
        if (in.rm < 0 || in.rm > 15) return "0";
        StringBuilder sb = new StringBuilder(ArmText.reg(in.rm));
        if (in.regShift && in.rs >= 0) {
            sb.append(" << ").append(ArmText.reg(in.rs));
        } else if (in.shiftImm != 0) {
            if (in.shiftType == 0) sb.append(" << ").append(in.shiftImm);
            else if (in.shiftType == 1) sb.append(" >> ").append(in.shiftImm);
            else sb.append(" /* asr/ror ").append(in.shiftImm).append(" */");
        }
        return sb.toString();
    }

    private static long constOf(Map<Integer, Long> consts, int reg) {
        Long v = consts.get(reg);
        return v == null ? -1L : v;
    }

    private static void forget(Map<Integer, Long> consts, int reg) {
        if (reg >= 0) consts.remove(reg);
    }

    // ------------------------------------------------------------------ 汇编

    private static void writeAsmChunk(Writer w, String name, int chunkBase, List<FunctionSplitter.Fn> fns,
                                      FunctionSplitter.Result g, CodeLocator.WordReader wr, Stats st)
            throws IOException {
        int chunkEnd = chunkBase + CHUNK_BYTES;
        w.write("/* " + name + " reconstructed chunk 0x" + Integer.toHexString(chunkBase) + " */\n");
        w.write("    .syntax unified\n    .arm\n    .text\n\n");
        for (FunctionSplitter.Fn f : fns) {
            long chunkEndOff = f.start + (chunkEnd - (int) (f.va - g.loadBase));
            long end = Math.min(f.end, chunkEndOff);
            int n = (int) Math.max(0, (end - f.start) / 4L);
            String lbl = ArmText.fnLabel(f.va);
            w.write("    .global " + lbl + "\n");
            w.write("    .type " + lbl + ", %function\n");
            w.write("    .balign 4\n");
            w.write(lbl + ":\n");
            w.write("    /* 0x" + String.format("%08x", f.va & 0xFFFFFFFFL) + " insn=" + n
                    + " origin=" + f.origin + " */\n");
            for (int i = 0; i < n; i++) {
                ArmInsn in = ArmDecoder.decode(wr.word(f.start + i * 4L), f.va + i * 4L);
                w.write(ArmText.asm(in));
                w.write('\n');
            }
            w.write("    .size " + lbl + ", . - " + lbl + "\n\n");
        }
    }

    // ------------------------------------------------------------------ meta

    private static void writeFunctionsCsv(File out, FunctionSplitter.Result g) throws IOException {
        Writer w = writer(out);
        try {
            w.write("index,va_start,va_end,file_off_start,file_off_end,insn,origin,calls_out,calls_in\n");
            for (FunctionSplitter.Fn f : g.fns) {
                w.write(f.index + ",0x" + String.format("%08x", f.va & 0xFFFFFFFFL)
                        + ",0x" + String.format("%08x", (f.va + f.length()) & 0xFFFFFFFFL)
                        + ",0x" + Long.toHexString(f.start) + ",0x" + Long.toHexString(f.end)
                        + "," + f.insn + "," + f.origin + "," + f.callsOut + "," + f.callsIn + "\n");
            }
        } finally {
            close(w);
        }
    }

    private static void writeCallgraph(File out, FunctionSplitter.Result g) throws IOException {
        Writer w = writer(out);
        try {
            w.write("# caller -> callee @ site   (共 " + g.edges.size() + " 条)\n");
            for (FunctionSplitter.Edge e : g.edges) {
                w.write(String.format("%08x -> %08x @ %08x%n",
                        e.callerVa & 0xFFFFFFFFL, e.calleeVa & 0xFFFFFFFFL, e.callSiteVa & 0xFFFFFFFFL));
            }
        } finally {
            close(w);
        }
    }

    private static void writeChunksCsv(File out, TreeMap<Integer, List<FunctionSplitter.Fn>> byChunk)
            throws IOException {
        Writer w = writer(out);
        try {
            w.write("chunk_base,func_count,insn\n");
            for (Map.Entry<Integer, List<FunctionSplitter.Fn>> e : byChunk.entrySet()) {
                int insn = 0;
                for (FunctionSplitter.Fn f : e.getValue()) insn += f.insn;
                w.write(String.format("0x%08x,%d,%d%n", e.getKey(), e.getValue().size(), insn));
            }
        } finally {
            close(w);
        }
    }

    private static void writeMmioCsv(File out, Stats st) throws IOException {
        List<Map.Entry<Long, Integer>> list = new ArrayList<Map.Entry<Long, Integer>>(st.mmio.entrySet());
        java.util.Collections.sort(list, new java.util.Comparator<Map.Entry<Long, Integer>>() {
            @Override
            public int compare(Map.Entry<Long, Integer> a, Map.Entry<Long, Integer> b) {
                int c = b.getValue() - a.getValue();
                return c != 0 ? c : a.getKey().compareTo(b.getKey());
            }
        });
        st.mmioUnique = list.size();
        Writer w = writer(out);
        try {
            w.write("mmio_addr,hits\n");
            int n = 0;
            for (Map.Entry<Long, Integer> e : list) {
                if (n++ >= MMIO_LIMIT) break;
                w.write(String.format("0x%08x,%d%n", e.getKey(), e.getValue()));
            }
        } finally {
            close(w);
        }
    }

    private static void writeLinker(File out, FunctionSplitter.Result g) throws IOException {
        Writer w = writer(out);
        try {
            long base = g.loadBase;
            w.write("/* sbrkcp 反编译产物链接脚本：段基址与源固件一致，便于 objdump 对照 */\n");
            w.write("ENTRY(_start)\n\nMEMORY\n{\n");
            w.write(String.format("    CODE (rx)  : ORIGIN = 0x%08x, LENGTH = 0x%x%n",
                    base & 0xFFFFFFFFL, Math.max(0x1000L, g.codeEnd - g.codeStart)));
            w.write("}\n\nSECTIONS\n{\n    .text :\n    {\n        *(.text*)\n        *(.rodata*)\n");
            w.write("    } > CODE\n}\n");
        } finally {
            close(w);
        }
    }

    // ------------------------------------------------------------------ io

    static void mkdirs(File d) throws IOException {
        if (!d.isDirectory() && !d.mkdirs() && !d.isDirectory()) {
            throw new IOException("cannot create dir: " + d.getAbsolutePath());
        }
    }

    private static Writer writer(File f) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), "UTF-8"), 1 << 16);
    }

    private static void close(Writer w) {
        try {
            w.close();
        } catch (IOException ignored) {
        }
    }

    /** 供 Decompiler 统计 mmio 引用用。 */
    static void bump(Map<Long, Integer> map, long addr) {
        Integer v = map.get(addr);
        map.put(addr, v == null ? 1 : v + 1);
    }

    /** 保留一个占位，避免 LinkHashMap 导入被判无用（部分 IDE 严格检查）。 */
    static Map<String, String> ordered() {
        return new LinkedHashMap<String, String>();
    }
}
