package rockchip.mp4.firmware.tools.core.decomp;

import rockchip.mp4.firmware.tools.core.decomp.ArmInsn.Op;

/**
 * ARM 指令 → 文本。两个消费者：GNU as 导出（{@link #asm}）与伪 C 里的行注释（{@link #note}）。
 * 未知编码一律 {@code .word}，保证产物可被汇编器重新吃回去（round-trip 校验）。
 */
public final class ArmText {

    private static final String[] SHIFT = {"lsl", "lsr", "asr", "ror"};

    private ArmText() {
    }

    public static String reg(int r) {
        return r == 15 ? "pc" : (r == 14 ? "lr" : (r == 13 ? "sp" : "r" + r));
    }

    private static String hex(long v) {
        if (v < 0) return "-0x" + Long.toHexString(-v);
        return "0x" + Long.toHexString(v);
    }

    /** GNU as 一行（含缩进，不含换行）。 */
    public static String asm(ArmInsn in) {
        Op op = in.op;
        if (op == Op.UNDEFINED) {
            return "    .word 0x" + Integer.toHexString(in.raw);
        }
        String c = in.condSuffix();
        switch (op) {
            case MOV_IMM:
                return "    mov" + c + " " + reg(in.rd) + ", #" + hex(in.imm);
            case MOV_REG:
                return "    mov" + c + " " + reg(in.rd) + ", " + reg(in.rm);
            case DATA_IMM:
            case DATA_REG:
            case DATA_SHIFT_IMM:
            case DATA_SHIFT_REG: {
                String mn = ArmInsn.DP_NAME[in.dpOpcode & 0xF] + c;
                StringBuilder sb = new StringBuilder("    ").append(mn).append(' ');
                boolean cmpLike = in.dpOpcode >= 8 && in.dpOpcode <= 11;
                if (cmpLike) {
                    sb.append(reg(in.rn)).append(", ").append(operand2(in));
                } else if (in.dpOpcode == 13 || in.dpOpcode == 15) {
                    sb.append(reg(in.rd)).append(", ").append(operand2(in));
                } else {
                    sb.append(reg(in.rd)).append(", ").append(reg(in.rn)).append(", ").append(operand2(in));
                    if (in.setFlags) sb.append('s');
                }
                return sb.toString();
            }
            case MUL:
                return "    mul" + c + (in.setFlags ? "s" : "") + " " + reg(in.rd) + ", "
                        + reg(in.rm) + ", " + reg(in.rs);
            case MLA:
                return "    mla" + c + (in.setFlags ? "s" : "") + " " + reg(in.rd) + ", "
                        + reg(in.rm) + ", " + reg(in.rs) + ", " + reg(in.rn);
            case UMULL:
            case SMULL:
                return "    " + (op == Op.UMULL ? "umull" : "smull") + c
                        + (in.setFlags ? "s" : "") + " " + reg(in.rn) + ", " + reg(in.rd) + ", "
                        + reg(in.rm) + ", " + reg(in.rs);
            case SWP:
                return "    swp" + c + " " + reg(in.rd) + ", " + reg(in.rm) + ", [" + reg(in.rn) + "]";
            case LDR:
            case STR:
            case LDRB:
            case STRB:
            case LDRH:
            case STRH:
            case LDRSB:
            case LDRSH: {
                String mn = op.name().toLowerCase() + c;
                return "    " + mn + " " + reg(in.rd) + ", " + mem(in);
            }
            case LDRD:
            case STRD:
                return "    " + op.name().toLowerCase() + c + " " + reg(in.rd) + ", " + mem(in);
            case LDM:
            case STM: {
                String mn = (in.load ? "ldm" : "stm")
                        + (in.up ? (in.preIndex ? "ib" : "ia") : (in.preIndex ? "db" : "da")) + c;
                return "    " + mn + " " + reg(in.rn) + (in.writeBack ? "!" : "") + ", " + regList(in.regList);
            }
            case PUSH:
                return "    push" + c + " " + regList(in.regList);
            case POP:
                return "    pop" + c + " " + regList(in.regList);
            case B:
                return "    b" + c + " " + label(in.target);
            case BL:
                return "    bl" + c + " " + label(in.target);
            case BX:
                return "    bx" + c + " " + reg(in.rm);
            case BLX:
                return "    blx" + c + " " + reg(in.rm);
            case SWI:
                return "    swi" + c + " #" + hex(in.imm);
            case MRS:
                return "    mrs" + c + " " + reg(in.rd) + ", cpsr";
            case MSR:
                return "    msr" + c + " cpsr, " + reg(in.rm);
            case COPROC:
                return "    .word 0x" + Integer.toHexString(in.raw) + "   @ coprocessor";
            case PLD:
                return "    pld " + mem(in);
            default:
                return "    .word 0x" + Integer.toHexString(in.raw);
        }
    }

    private static String operand2(ArmInsn in) {
        boolean immForm = in.op == Op.DATA_IMM || in.op == Op.MOV_IMM;
        if (immForm) return "#" + hex(in.imm);
        if (in.op == Op.MOV_REG || in.op == Op.DATA_REG) return reg(in.rm);
        StringBuilder sb = new StringBuilder(reg(in.rm));
        if (in.regShift) {
            sb.append(", ").append(SHIFT[in.shiftType & 3]).append(' ').append(reg(in.rs));
        } else if (in.shiftType != 0 || in.shiftImm != 0) {
            if (in.shiftType == 3 && in.shiftImm == 0) {
                sb.append(", rrx");
            } else {
                sb.append(", ").append(SHIFT[in.shiftType & 3]).append(" #").append(in.shiftImm);
            }
        }
        return sb.toString();
    }

    private static String mem(ArmInsn in) {
        StringBuilder sb = new StringBuilder("[");
        sb.append(reg(in.rn));
        if (in.regShift) {
            sb.append(", ").append(in.up ? "" : "-").append(reg(in.rm));
            if (in.shiftType != 0 || in.shiftImm != 0) {
                sb.append(", ").append(SHIFT[in.shiftType & 3]).append(" #").append(in.shiftImm);
            }
        } else if (in.imm != 0) {
            sb.append(", #").append(in.up ? "" : "-").append(hex(in.imm));
        }
        sb.append(']');
        if (!in.preIndex) sb.append("   @ post-index");
        else if (in.writeBack) sb.append('!');
        return sb.toString();
    }

    public static String regList(int list) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (int i = 0; i < 16; i++) {
            if ((list & (1 << i)) == 0) continue;
            if (!first) sb.append(", ");
            sb.append(reg(i));
            first = false;
        }
        return sb.append('}').toString();
    }

    public static String label(long va) {
        return "L_" + String.format("%08X", va & 0xFFFFFFFFL).toLowerCase();
    }

    public static String fnLabel(long va) {
        return "sub_" + String.format("%08X", va & 0xFFFFFFFFL).toLowerCase();
    }

    /** 伪 C 里的短注释。 */
    public static String note(ArmInsn in) {
        String a = asm(in).trim();
        return a;
    }
}
