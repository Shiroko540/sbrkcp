package rockchip.mp4.firmware.tools.core.decomp;

import rockchip.mp4.firmware.tools.core.decomp.ArmInsn.Op;

/**
 * ARMv5TE（ARM 模式、小端）指令解码器。
 *
 * <p>不追求完整覆盖 ARM 架构手册，只覆盖 RK26/RK28 MP4 固件实际出现的子集：
 * 数据处理、乘法、单/半字访存、块传输（push/pop）、分支、协处理器。其余编码返回
 * {@link Op#UNDEFINED}，由闸门 L3 计为非法指令 —— 这是「数据当指令」的主要观测量。</p>
 */
public final class ArmDecoder {

    private ArmDecoder() {
    }

    /** 完整解码。{@code va} 是该指令的虚拟地址（用于 PC 相对计算），可为 0。 */
    public static ArmInsn decode(int raw, long va) {
        ArmInsn in = new ArmInsn(va, raw);
        int cond = (raw >>> 28) & 0xF;
        in.cond = cond;
        if (cond == 0xF) {          // NV：ARMv5 下保留，实测固件里出现即为数据
            return in;
        }
        int b24_27 = (raw >>> 24) & 0xF;
        int b25_27 = (raw >>> 25) & 0x7;
        int b26_27 = (raw >>> 26) & 0x3;
        int bit4 = (raw >>> 4) & 1;
        int n7_4 = (raw >>> 4) & 0xF;

        // ------------------------------------------------ 分支 / 软中断
        if (b24_27 == 0xF) {                       // 1111: SWI
            in.op = Op.SWI;
            in.imm = raw & 0xFFFFFFL;
            return in;
        }
        if (b25_27 == 0x5) {                       // 101: B / BL
            boolean link = ((raw >>> 24) & 1) != 0;
            int imm24 = raw & 0xFFFFFF;
            int off = (imm24 << 8) >> 6;           // 符号扩展 24 位再 <<2
            in.target = va + 8L + off;
            in.op = link ? Op.BL : Op.B;
            return in;
        }

        // ------------------------------------------------ 块传输
        if (b25_27 == 0x4) {
            in.load = ((raw >>> 20) & 1) != 0;
            in.preIndex = ((raw >>> 24) & 1) != 0;
            in.up = ((raw >>> 23) & 1) != 0;
            in.writeBack = ((raw >>> 21) & 1) != 0;
            in.rn = (raw >>> 16) & 0xF;
            in.regList = raw & 0xFFFF;
            if (in.regList == 0) return in;        // 空寄存器表：未定义
            if (in.rn == 13 && in.writeBack && !in.up && !in.load) {
                in.op = Op.PUSH;
            } else if (in.rn == 13 && in.writeBack && in.up && in.load) {
                in.op = Op.POP;
            } else {
                in.op = in.load ? Op.LDM : Op.STM;
            }
            return in;
        }

        // ------------------------------------------------ 单数据传送（LDR/STR）
        if (b26_27 == 0x1) {
            in.load = ((raw >>> 20) & 1) != 0;
            in.byteAccess = ((raw >>> 22) & 1) != 0;
            in.preIndex = ((raw >>> 24) & 1) != 0;
            in.up = ((raw >>> 23) & 1) != 0;
            in.writeBack = ((raw >>> 21) & 1) != 0;
            in.rn = (raw >>> 16) & 0xF;
            in.rd = (raw >>> 12) & 0xF;
            boolean regOff = ((raw >>> 25) & 1) != 0;
            in.regShift = regOff;
            if (regOff) {
                in.rm = raw & 0xF;
                in.shiftType = (raw >>> 5) & 0x3;
                in.shiftImm = (raw >>> 7) & 0x1F;
            } else {
                in.imm = raw & 0xFFF;
                if (in.rn == 15) {                 // ldr rd,[pc,#imm] → 字面量
                    in.literalVa = va + 8L + (in.up ? in.imm : -in.imm);
                }
            }
            if (in.load) {
                in.op = in.byteAccess ? Op.LDRB : Op.LDR;
            } else {
                in.op = in.byteAccess ? Op.STRB : Op.STR;
            }
            return in;
        }

        // ------------------------------------------------ 数据处理 / 乘除 / 杂项
        if (b26_27 == 0x0) {
            if (bit4 == 0) {
                return dataProcessing(in, raw);
            }
            int b6_5 = (raw >>> 5) & 0x3;
            if (n7_4 == 0x9 && b6_5 == 0) {
                return multiply(in, raw);
            }
            if (((raw >>> 7) & 1) == 1 && (n7_4 == 0x9 || b6_5 != 0)) {
                return halfword(in, raw);
            }
            if (b24_27 == 0x1) {                   // 0001 系列：BX / BLX / MRS / MSR
                if (n7_4 == 0x1) {
                    in.op = Op.BX;
                    in.rm = raw & 0xF;
                    return in;
                }
                if (n7_4 == 0x3) {
                    in.op = Op.BLX;
                    in.rm = raw & 0xF;
                    return in;
                }
                if (n7_4 == 0x0) {
                    in.op = ((raw >>> 21) & 1) == 0 ? Op.MRS : Op.MSR;
                    in.rd = (raw >>> 12) & 0xF;
                    in.rm = raw & 0xF;
                    return in;
                }
                // 0001 其它（CLZ 等）：按合法指令计，导出注释
                in.op = Op.COPROC;
                in.rd = (raw >>> 12) & 0xF;
                in.rm = raw & 0xF;
                return in;
            }
            return in;
        }

        // ------------------------------------------------ 协处理器
        if (b24_27 == 0xE || b25_27 == 0x6 || b25_27 == 0x7) {
            in.op = Op.COPROC;
            in.rn = (raw >>> 16) & 0xF;
            in.rd = (raw >>> 12) & 0xF;
            return in;
        }
        return in;
    }

    private static ArmInsn dataProcessing(ArmInsn in, int raw) {
        int dp = (raw >>> 21) & 0xF;
        in.dpOpcode = dp;
        in.setFlags = ((raw >>> 20) & 1) != 0;
        in.rn = (raw >>> 16) & 0xF;
        in.rd = (raw >>> 12) & 0xF;
        boolean immForm = ((raw >>> 25) & 1) != 0;
        boolean regShift = ((raw >>> 4) & 1) != 0;
        if (immForm) {
            int imm8 = raw & 0xFF;
            int rot = ((raw >>> 8) & 0xF) * 2;
            in.imm = Integer.toUnsignedLong(Integer.rotateRight(imm8, rot));
        } else if (regShift) {
            in.rm = raw & 0xF;
            in.rs = (raw >>> 8) & 0xF;
            in.shiftType = (raw >>> 5) & 0x3;
            in.regShift = true;
        } else {
            in.rm = raw & 0xF;
            in.shiftType = (raw >>> 5) & 0x3;
            in.shiftImm = (raw >>> 7) & 0x1F;
        }
        if (dp == 13) {                            // mov
            in.op = immForm ? Op.MOV_IMM
                    : (in.shiftType == 0 && in.shiftImm == 0 && !regShift ? Op.MOV_REG : Op.DATA_SHIFT_IMM);
        } else if (dp == 15) {                     // mvn
            in.op = immForm ? Op.DATA_IMM : (regShift ? Op.DATA_SHIFT_REG : Op.DATA_SHIFT_IMM);
        } else if (immForm) {
            in.op = Op.DATA_IMM;
        } else if (regShift) {
            in.op = Op.DATA_SHIFT_REG;
        } else if (in.shiftType != 0 || in.shiftImm != 0) {
            in.op = Op.DATA_SHIFT_IMM;
        } else {
            in.op = Op.DATA_REG;
        }
        return in;
    }

    private static ArmInsn multiply(ArmInsn in, int raw) {
        int kind = (raw >>> 21) & 0x7;             // bit23,22,21
        boolean accumulate = (kind & 1) != 0;
        boolean longMul = ((raw >>> 23) & 1) != 0;
        in.setFlags = ((raw >>> 20) & 1) != 0;
        in.rd = (raw >>> 16) & 0xF;
        in.rn = (raw >>> 12) & 0xF;
        in.rs = (raw >>> 8) & 0xF;
        in.rm = raw & 0xF;
        if (longMul) {
            in.op = ((raw >>> 22) & 1) != 0 ? Op.SMULL : Op.UMULL;
        } else {
            in.op = accumulate ? Op.MLA : Op.MUL;
        }
        return in;
    }

    private static ArmInsn halfword(ArmInsn in, int raw) {
        int b6_5 = (raw >>> 5) & 0x3;
        in.preIndex = ((raw >>> 24) & 1) != 0;
        in.up = ((raw >>> 23) & 1) != 0;
        in.writeBack = ((raw >>> 21) & 1) != 0;
        in.load = ((raw >>> 20) & 1) != 0;
        in.rn = (raw >>> 16) & 0xF;
        in.rd = (raw >>> 12) & 0xF;
        boolean immForm = ((raw >>> 22) & 1) != 0;
        if (immForm) {
            in.imm = ((raw >>> 4) & 0xF0) | (raw & 0xF);
        } else {
            in.rm = raw & 0xF;
            in.regShift = true;
        }
        in.half = true;
        if (b6_5 == 0x1) {                         // 01: LDRH / STRH
            in.op = in.load ? Op.LDRH : Op.STRH;
        } else if (b6_5 == 0x2) {                  // 10: LDRSB / LDRSH
            in.signedAccess = true;
            in.op = ((raw >>> 6) & 1) != 0 ? Op.LDRSH : Op.LDRSB;
        } else if (b6_5 == 0x3) {                  // 11: LDRD / STRD
            in.op = in.load ? Op.LDRD : Op.STRD;
        } else {
            in.op = Op.UNDEFINED;
        }
        return in;
    }

    /** 仅判定合法性（闸门 L3 用），不构造完整对象。 */
    public static boolean isLegalWord(int raw) {
        int cond = (raw >>> 28) & 0xF;
        if (cond == 0xF) return false;
        int b24_27 = (raw >>> 24) & 0xF;
        if (b24_27 == 0xF) return true;            // swi
        int b25_27 = (raw >>> 25) & 0x7;
        if (b25_27 == 0x5) return true;            // b / bl
        if (b25_27 == 0x4) return (raw & 0xFFFF) != 0;
        int b26_27 = (raw >>> 26) & 0x3;
        // 01 空间是 LDR/STR：bit4 属于 imm12 的低位（如 ldr r0,[r1,#16]），
        // 不能拿它当"媒体指令"判据，否则立即数低 4 位为 1 的访问会被误判非法。
        if (b26_27 == 0x1) return true;
        if (b26_27 != 0x0) return true;            // 协处理器
        if (((raw >>> 4) & 1) == 1) {
            int n = (raw >>> 4) & 0xF;
            int b6_5 = (raw >>> 5) & 0x3;
            if (n == 0x9 && b6_5 == 0) return true;
            if (((raw >>> 7) & 1) == 1) return true;
            if (b24_27 == 0x1 && (n == 0x1 || n == 0x3 || n == 0x0)) return true;
            return false;
        }
        // 数据处理里 rd/rs 组合不可能全 0 的极少，不额外收紧
        return true;
    }

    /** 序言：push/stmdb sp!，寄存器表含 lr。 */
    public static boolean isPrologueWord(int raw) {
        return (raw & 0xFFFF0000) == 0xE92D0000 && ((raw >>> 14) & 1) != 0;
    }
}
