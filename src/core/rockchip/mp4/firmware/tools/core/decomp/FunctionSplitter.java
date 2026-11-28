package rockchip.mp4.firmware.tools.core.decomp;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/**
 * 函数切分：入口集合 = 代码起点 ∪ 序言点 ∪ bl 目标（落在代码区内），按入口升序切片。
 *
 * <p>不依赖符号表（固件早被 strip），因此只认两类强证据：{@code push {…,lr}} 序言、
 * 被 bl 直接调到。两者都没有的孤立代码块按 {@link #maxFnBytes} 兜底切分成合成函数，
 * 保证每一字节代码都归属某个函数、不丢内容。</p>
 */
public final class FunctionSplitter {

    /** 一个函数（以文件偏移表示区间）。 */
    public static final class Fn {
        public final int index;
        public final long start;
        public final long end;
        public final long va;
        /** 入口来源：prologue / call / code-start / synthetic。 */
        public final String origin;
        public int insn;
        public int callsOut;
        public int callsIn;

        Fn(int index, long start, long end, long va, String origin) {
            this.index = index;
            this.start = start;
            this.end = end;
            this.va = va;
            this.origin = origin;
        }

        public long length() {
            return end - start;
        }
    }

    /** 一条调用边（文件偏移）。 */
    public static final class Edge {
        public final long callerVa;
        public final long calleeVa;
        public final long callSiteVa;

        Edge(long callerVa, long calleeVa, long callSiteVa) {
            this.callerVa = callerVa;
            this.calleeVa = calleeVa;
            this.callSiteVa = callSiteVa;
        }
    }

    /** 切分结果。 */
    public static final class Result {
        public final List<Fn> fns = new ArrayList<Fn>();
        public final List<Edge> edges = new ArrayList<Edge>();
        public final BitSet entries = new BitSet();
        public long codeStart;
        public long codeEnd;
        public long loadBase;
        public int prologueCount;
        public int callTargetCount;
        public int syntheticCount;
        public int unresolvedBl;
        public int dupEntry;

        public int size() {
            return fns.size();
        }

        public long vaOf(long off) {
            return loadBase + (off - codeStart);
        }

        public Fn at(long va) {
            int lo = 0;
            int hi = fns.size() - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                Fn f = fns.get(mid);
                if (va < f.va) {
                    hi = mid - 1;
                } else if (va >= f.va + f.length()) {
                    lo = mid + 1;
                } else {
                    return f;
                }
            }
            return null;
        }
    }

    private FunctionSplitter() {
    }

    /**
     * @param maxFnBytes 单函数字节上限；超过则按此粒度切成合成函数（防止一段数据吞掉半个固件）
     */
    public static Result split(CodeLocator.WordReader wr, long codeStart, long codeEnd, long loadBase,
                               int maxFnBytes) {
        Result res = new Result();
        res.codeStart = codeStart;
        res.codeEnd = codeEnd;
        res.loadBase = loadBase;
        long codeLen = Math.max(0L, codeEnd - codeStart);
        int words = (int) (codeLen / 4L);
        if (words <= 0) return res;

        BitSet entries = new BitSet(words + 1);
        entries.set(0);
        // 1) 序言点
        int prologues = 0;
        for (int i = 0; i < words; i++) {
            int w = wr.word(codeStart + i * 4L);
            if (ArmDecoder.isPrologueWord(w)) {
                entries.set(i);
                prologues++;
            }
        }
        // 2) bl 目标
        int callTargets = 0;
        int blTotal = 0;
        for (int i = 0; i < words; i++) {
            long off = codeStart + i * 4L;
            int w = wr.word(off);
            if ((w & 0x0F000000) != 0x0B000000) continue;      // bl（任意条件域）
            blTotal++;
            long va = loadBase + (off - codeStart);
            int imm24 = w & 0xFFFFFF;
            int delta = (imm24 << 8) >> 6;
            long target = va + 8L + delta;
            long tOff = target - loadBase + codeStart;
            if (tOff < codeStart || tOff >= codeEnd) {
                res.unresolvedBl++;
                continue;
            }
            if ((tOff - codeStart) % 4L != 0) {
                res.unresolvedBl++;
                continue;
            }
            int idx = (int) ((tOff - codeStart) / 4L);
            if (!entries.get(idx)) {
                entries.set(idx);
                callTargets++;
            } else {
                res.dupEntry++;
            }
        }
        res.entries.or(entries);
        res.prologueCount = prologues;
        res.callTargetCount = callTargets;

        // 3) 切片
        List<Integer> list = new ArrayList<Integer>();
        for (int i = entries.nextSetBit(0); i >= 0; i = entries.nextSetBit(i + 1)) list.add(i);
        int maxWords = Math.max(1, maxFnBytes / 4);
        int synthetic = 0;
        for (int k = 0; k < list.size(); k++) {
            int from = list.get(k);
            int to = k + 1 < list.size() ? list.get(k + 1) : words;
            if (to <= from) continue;
            long start = codeStart + from * 4L;
            long end = codeStart + to * 4L;
            String origin = from == 0 ? "code-start"
                    : (ArmDecoder.isPrologueWord(wr.word(start)) ? "prologue" : "call");
            if (to - from <= maxWords) {
                add(res, start, end, loadBase + (start - codeStart), origin);
            } else {
                // 超长区间：按 maxFnBytes 切，首片保留原来源，其余标 synthetic
                for (int s = from; s < to; s += maxWords) {
                    int e = Math.min(to, s + maxWords);
                    boolean first = s == from;
                    add(res, codeStart + s * 4L, codeStart + e * 4L,
                            loadBase + (codeStart + s * 4L - codeStart),
                            first ? origin : "synthetic");
                    if (!first) synthetic++;
                }
            }
        }
        res.syntheticCount = synthetic;

        // 4) 边与统计
        for (int k = 0; k < res.fns.size(); k++) {
            Fn f = res.fns.get(k);
            int n = (int) (f.length() / 4L);
            f.insn = n;
            for (int i = 0; i < n; i++) {
                long off = f.start + i * 4L;
                int w = wr.word(off);
                if ((w & 0x0F000000) != 0x0B000000) continue;
                long siteVa = f.va + i * 4L;
                int imm24 = w & 0xFFFFFF;
                long target = siteVa + 8L + ((imm24 << 8) >> 6);
                Fn callee = res.at(target);
                if (callee == null) {
                    res.unresolvedBl++;
                    continue;
                }
                f.callsOut++;
                callee.callsIn++;
                res.edges.add(new Edge(f.va, callee.va, siteVa));
            }
        }
        return res;
    }

    private static void add(Result res, long start, long end, long va, String origin) {
        res.fns.add(new Fn(res.fns.size(), start, end, va, origin));
    }
}
