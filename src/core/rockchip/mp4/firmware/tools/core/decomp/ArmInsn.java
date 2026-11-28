package rockchip.mp4.firmware.tools.core.decomp;

/**
 * 一条 ARMv5TE 指令的解码结果。字段刻意扁平，避免生成期再做一次分支。
 *
 * <p>编码参考 ARM ARM v5 (DDI 0100E) A3/A4/A5 各章。只覆盖 MP4 固件实际出现的子集，
 * 其余编码一律 {@link Op#UNDEFINED}，由调用方按「非法指令」计数。</p>
 */
public final class ArmInsn {

    /** 指令族。命名与伪 C / 汇编导出直接对应。 */
    public enum Op {
        /** mov rd, #imm（含 mvn 常量折叠前的形态） */
        MOV_IMM,
        /** mov rd, rm */
        MOV_REG,
        /** 算术/逻辑，第二操作数为立即数（and/eor/sub/rsb/add/adc/sbc/rsc/orr/bic，含 cmp/cmn/tst/teq） */
        DATA_IMM,
        /** 算术/逻辑，第二操作数为寄存器（无移位） */
        DATA_REG,
        /** 算术/逻辑，第二操作数为「寄存器移位立即数」 */
        DATA_SHIFT_IMM,
        /** 算术/逻辑，第二操作数为「寄存器移位寄存器」 */
        DATA_SHIFT_REG,
        MUL,
        MLA,
        UMULL,
        SMULL,
        SWP,
        LDR,
        STR,
        LDRB,
        STRB,
        LDRH,
        STRH,
        LDRSB,
        LDRSH,
        LDRD,
        STRD,
        LDM,
        STM,
        /** stmdb sp!, {...} */
        PUSH,
        /** ldmia sp!, {...} */
        POP,
        B,
        BL,
        BX,
        BLX,
        SWI,
        MRS,
        MSR,
        /** 协处理器族（cdp/mcr/mrc/ldc/stc），保留原始助记符注释即可 */
        COPROC,
        PLD,
        UNDEFINED
    }

    /** 数据处理操作码，索引即 ARM 编码 bits24-21。 */
    public static final String[] DP_NAME = {
        "and", "eor", "sub", "rsb", "add", "adc", "sbc", "rsc",
        "tst", "teq", "cmp", "cmn", "orr", "mov", "bic", "mvn"
    };

    /** 条件后缀。 */
    public static final String[] COND = {
        "eq", "ne", "cs", "cc", "mi", "pl", "vs", "vc",
        "hi", "ls", "ge", "lt", "gt", "le", "", "nv"
    };

    public final long addr;
    public final int raw;
    public Op op = Op.UNDEFINED;
    public int cond = 14;
    /** bits24-21 的原始操作码值（数据处理指令有意义）。 */
    public int dpOpcode;
    public int rd = -1;
    public int rn = -1;
    public int rm = -1;
    public int rs = -1;
    public long imm;
    public int shiftType;
    public int shiftImm;
    public boolean regShift;
    public boolean setFlags;
    public boolean load;
    public boolean byteAccess;
    public boolean half;
    public boolean signedAccess;
    public boolean preIndex = true;
    public boolean writeBack;
    public boolean up = true;
    public int regList;
    public long target = -1L;
    /** ldr rd,[pc,#imm] 的字面量地址与取值。 */
    public long literalVa = -1L;
    public int literalValue;
    public boolean literalValid;

    public ArmInsn(long addr, int raw) {
        this.addr = addr;
        this.raw = raw;
    }

    public boolean valid() {
        return op != Op.UNDEFINED;
    }

    public String condSuffix() {
        return cond >= 0 && cond < COND.length ? COND[cond] : "";
    }

    /** 是否写 PC（pop {...,pc} / bx lr / ldr pc）。 */
    public boolean writesPc() {
        if (op == Op.POP) return (regList & (1 << 15)) != 0;
        if (op == Op.LDM) return load && (regList & (1 << 15)) != 0;
        if (op == Op.BX || op == Op.BLX) return true;
        if ((op == Op.LDR || op == Op.LDRB) && rd == 15) return true;
        if (op == Op.MOV_REG && rd == 15) return true;
        if (op == Op.DATA_REG && rd == 15) return true;
        return false;
    }

    /** 是否序言（push/stmdb sp!, {..., lr}）。 */
    public boolean isPrologue() {
        return op == Op.PUSH && (regList & (1 << 14)) != 0;
    }

    @Override
    public String toString() {
        return "0x" + Long.toHexString(addr) + " " + op + " raw=0x" + Integer.toHexString(raw);
    }
}
