
package tvdsl.hw4.opt;

import tvdsl.hw4.cfg.BasicBlock;
import tvdsl.hw4.ir.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ConstantPropagation {
    private final Map<String, Operand> env = new HashMap<>();

    public boolean optimize(List<BasicBlock> blocks) {
        boolean changed = false;
        env.clear();

        for (BasicBlock b : blocks) {
            env.clear();

            for (int i = 0; i < b.instrs.size(); i++) {
                Instr ins = b.instrs.get(i);

                switch (ins) {
                    case AssignBinOp assignBinOp -> {
                        AssignBinOp binOp = assignBinOp;

                        Operand newLeft = getConstOrVar(binOp.left);
                        Operand newRight = getConstOrVar(binOp.right);

                        if (newLeft != binOp.left || newRight != binOp.right) {
                            b.instrs.set(i, new AssignBinOp(binOp.dst, binOp.op, newLeft, newRight));
                            changed = true;
                            binOp = (AssignBinOp) b.instrs.get(i);
                        }

                        if (binOp.left instanceof ConstInt && binOp.right instanceof ConstInt) {
                            int l = ((ConstInt) binOp.left).value;
                            int r = ((ConstInt) binOp.right).value;
                            Operand c = calculate(binOp.op, l, r);

                            if (c != null) {
                                b.instrs.set(i, new AssignConst(binOp.dst, c));
                                addToEnv(binOp.dst, c);
                                changed = true;
                            } else {
                                removeFromEnv(binOp.dst);
                            }
                        } else if (binOp.left instanceof ConstBool && binOp.right instanceof ConstBool) {
                            boolean l = ((ConstBool) binOp.left).value;
                            boolean r = ((ConstBool) binOp.right).value;
                            Operand c = calculateBool(binOp.op, l, r);
                            if (c != null) {
                                b.instrs.set(i, new AssignConst(binOp.dst, c));
                                addToEnv(binOp.dst, c);
                                changed = true;
                            } else {
                                removeFromEnv(binOp.dst);
                            }
                        } else {
                            removeFromEnv(binOp.dst);
                        }
                    }
                    case AssignConst c -> addToEnv(c.dst, c.c);
                    case AssignMov mov -> {
                        Operand newSrc = getConstOrVar(mov.src);

                        if (newSrc != mov.src) {
                            b.instrs.set(i, new AssignMov(mov.dst, newSrc));
                            changed = true;
                        }

                        if (newSrc instanceof ConstInt || newSrc instanceof ConstBool) {
                            addToEnv(mov.dst, newSrc);
                        } else {
                            removeFromEnv(mov.dst);
                        }
                    }
                    case AssignCall call -> {
                        List<Operand> args = replaceArgs(call.args);
                        if (!args.equals(call.args)) {
                            b.instrs.set(i, new AssignCall(call.dst, call.func, args));
                            changed = true;
                        }
                        removeFromEnv(call.dst);
                    }
                    case MultiAssignCall call -> {
                        List<Operand> args = replaceArgs(call.args);
                        if (!args.equals(call.args)) {
                            b.instrs.set(i, new MultiAssignCall(call.dsts, call.func, args));
                            changed = true;
                        }
                        for (Operand dst : call.dsts) removeFromEnv(dst);
                    }
                    case AssignLoad load -> removeFromEnv(load.dst);
                    case AssignUpdate update -> removeFromEnv(update.dst);
                    case AssignUnOp unOp -> {
                        Operand x = getConstOrVar(unOp.x);
                        if (x != unOp.x) {
                            b.instrs.set(i, new AssignUnOp(unOp.dst, unOp.op, x));
                            changed = true;
                        }
                        if (x instanceof ConstBool c && unOp.op.equals("not")) {
                            Operand result = new ConstBool(!c.value);
                            b.instrs.set(i, new AssignConst(unOp.dst, result));
                            addToEnv(unOp.dst, result);
                            changed = true;
                        } else removeFromEnv(unOp.dst);
                    }
                    case IfGoto jump -> {
                        Operand cond = getConstOrVar(jump.cond);
                        if (cond != jump.cond) {
                            b.instrs.set(i, new IfGoto(cond, jump.label));
                            changed = true;
                        }
                    }
                    case Return ret -> {
                        List<Operand> vals = replaceArgs(ret.vals);
                        if (!vals.equals(ret.vals)) {
                            b.instrs.set(i, new Return(vals));
                            changed = true;
                        }
                    }
                    default -> { }
                }
            }
        }
        return changed;
    }

    private List<Operand> replaceArgs(List<Operand> args) {
        List<Operand> result = new java.util.ArrayList<>();
        for (Operand arg : args) result.add(getConstOrVar(arg));
        return result;
    }

    private Operand getConstOrVar(Operand op) {
        if (op instanceof VarRef || op instanceof TempRef) {
            String name = (op instanceof VarRef) ? ((VarRef) op).name : ((TempRef) op).name;
            if (env.containsKey(name)) return env.get(name);
        }
        return op;
    }

    private void addToEnv(Operand dst, Operand c) {
        if (dst instanceof VarRef) env.put(((VarRef) dst).name, c);
        if (dst instanceof TempRef) env.put(((TempRef) dst).name, c);
    }

    private void removeFromEnv(Operand dst) {
        if (dst instanceof VarRef) env.remove(((VarRef) dst).name);
        if (dst instanceof TempRef) env.remove(((TempRef) dst).name);
    }

    private Operand calculate(String op, int l, int r) {
        return switch (op) {
            case "+" -> new ConstInt(l + r);
            case "-" -> new ConstInt(l - r);
            case "*" -> new ConstInt(l * r);
            case "/" -> r == 0 ? null : new ConstInt(l / r);
            case "cmp_==" -> new ConstBool(l == r);
            case "cmp_!=" -> new ConstBool(l != r);
            case "cmp_>" -> new ConstBool(l > r);
            case "cmp_<" -> new ConstBool(l < r);
            case "cmp_>=" -> new ConstBool(l >= r);
            case "cmp_<=" -> new ConstBool(l <= r);
            default -> null;
        };
    }

    private Operand calculateBool(String op, boolean l, boolean r) {
        return switch (op) {
            case "and" -> new ConstBool(l && r);
            case "or" -> new ConstBool(l || r);
            case "->" -> new ConstBool(!l || r);
            case "cmp_==" -> new ConstBool(l == r);
            case "cmp_!=" -> new ConstBool(l != r);
            default -> null;
        };
    }
}
