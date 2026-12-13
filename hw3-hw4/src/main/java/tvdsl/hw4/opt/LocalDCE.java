package tvdsl.hw4.opt;

import tvdsl.hw4.cfg.BasicBlock;
import tvdsl.hw4.ir.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class LocalDCE {
    public static boolean optimize(List<BasicBlock> blocks) {
        boolean changed = false;
        List<Set<String>> use = new ArrayList<>();
        List<Set<String>> def = new ArrayList<>();
        List<Set<String>> liveIn = new ArrayList<>();
        List<Set<String>> liveOut = new ArrayList<>();

        for (BasicBlock b : blocks) {
            Set<String> blockUse = new HashSet<>();
            Set<String> blockDef = new HashSet<>();
            for (Instr ins : b.instrs) {
                for (Operand op : getUses(ins)) {
                    String key = key(op);
                    if (key != null && !blockDef.contains(key)) blockUse.add(key);
                }
                for (Operand op : getDefs(ins)) {
                    String key = key(op);
                    if (key != null) blockDef.add(key);
                }
            }
            use.add(blockUse);
            def.add(blockDef);
            liveIn.add(new HashSet<>());
            liveOut.add(new HashSet<>());
        }

        boolean update = true;
        while (update) {
            update = false;
            for (int i = blocks.size() - 1; i >= 0; i--) {
                BasicBlock b = blocks.get(i);
                Set<String> out = new HashSet<>();
                for (BasicBlock s : b.succ) {
                    int si = blocks.indexOf(s);
                    if (si >= 0) out.addAll(liveIn.get(si));
                }
                Set<String> in = new HashSet<>(out);
                in.removeAll(def.get(i));
                in.addAll(use.get(i));
                if (!out.equals(liveOut.get(i)) || !in.equals(liveIn.get(i))) {
                    liveOut.set(i, out);
                    liveIn.set(i, in);
                    update = true;
                }
            }
        }

        for (int bi = 0; bi < blocks.size(); bi++) {
            BasicBlock b = blocks.get(bi);
            Set<String> live = new HashSet<>(liveOut.get(bi));
            for (int i = b.instrs.size() - 1; i >= 0; i--) {
                Instr ins = b.instrs.get(i);
                List<Operand> defs = getDefs(ins);
                boolean removable = isPure(ins) && !defs.isEmpty();
                for (Operand dst : defs) {
                    String k = key(dst);
                    if (k != null && live.contains(k)) removable = false;
                }
                if (removable) {
                    b.instrs.remove(i);
                    changed = true;
                } else {
                    for (Operand dst : defs) {
                        String k = key(dst);
                        if (k != null) live.remove(k);
                    }
                    for (Operand src : getUses(ins)) {
                        String k = key(src);
                        if (k != null) live.add(k);
                    }
                }
            }
        }
        return changed;
    }

    private static boolean isPure(Instr ins) {
        if (ins instanceof AssignCall || ins instanceof MultiAssignCall ||
                ins instanceof AssignUpdate || ins instanceof AssignLoad ||
                ins instanceof IfGoto || ins instanceof Goto || ins instanceof Return ||
                ins instanceof LabelI) return false;
        if (ins instanceof AssignBinOp op && op.op.equals("/")) return false;
        return ins instanceof AssignConst || ins instanceof AssignMov ||
                ins instanceof AssignBinOp || ins instanceof AssignUnOp;
    }

    private static List<Operand> getDefs(Instr ins) {
        List<Operand> result = new ArrayList<>();
        if (ins instanceof AssignConst a) result.add(a.dst);
        else if (ins instanceof AssignMov a) result.add(a.dst);
        else if (ins instanceof AssignBinOp a) result.add(a.dst);
        else if (ins instanceof AssignUnOp a) result.add(a.dst);
        else if (ins instanceof AssignLoad a) result.add(a.dst);
        else if (ins instanceof AssignUpdate a) result.add(a.dst);
        else if (ins instanceof AssignCall a) result.add(a.dst);
        else if (ins instanceof MultiAssignCall a) result.addAll(a.dsts);
        return result;
    }

    private static List<Operand> getUses(Instr ins) {
        List<Operand> result = new ArrayList<>();
        if (ins instanceof AssignMov a) result.add(a.src);
        else if (ins instanceof AssignBinOp a) { result.add(a.left); result.add(a.right); }
        else if (ins instanceof AssignUnOp a) result.add(a.x);
        else if (ins instanceof AssignLoad a) { result.add(a.arr); result.add(a.idx); }
        else if (ins instanceof AssignUpdate a) { result.add(a.arr); result.add(a.idx); result.add(a.val); }
        else if (ins instanceof AssignCall a) result.addAll(a.args);
        else if (ins instanceof MultiAssignCall a) result.addAll(a.args);
        else if (ins instanceof IfGoto a) result.add(a.cond);
        else if (ins instanceof Return a) result.addAll(a.vals);
        return result;
    }

    private static String key(Operand op) {
        if (op instanceof VarRef v) return "V:" + v.name;
        if (op instanceof TempRef t) return "T:" + t.name;
        return null;
    }
}