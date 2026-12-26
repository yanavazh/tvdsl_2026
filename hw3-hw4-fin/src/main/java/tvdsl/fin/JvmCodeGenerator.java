package tvdsl.fin;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import tvdsl.hw3.types.Type;
import tvdsl.hw4.cfg.BasicBlock;
import tvdsl.hw4.ir.*;
import tvdsl.hw4.opt.RegisterAllocator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class JvmCodeGenerator implements Opcodes {
    private static final String CLASS_NAME = "Main";
    private static final String ARRAY = "ImmutableIntArray";
    private static final String ARRAY_DESC = "LImmutableIntArray;";

    private Map<String, FunctionIR> functions;

    public byte[] generate(IR optimizedIr) {
        Objects.requireNonNull(optimizedIr, "optimizedIr");
        functions = new LinkedHashMap<>();
        for (FunctionIR f : optimizedIr.functions) {
            if (functions.put(f.name, f) != null) {
                throw new IllegalArgumentException("Duplicate function: " + f.name);
            }
        }

        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                if (type1.equals(type2)) return type1;
                return "java/lang/Object";
            }
        };
        cw.visit(V1_8, ACC_PUBLIC | ACC_FINAL | ACC_SUPER, CLASS_NAME, null, "java/lang/Object", null);

        for (FunctionIR f : optimizedIr.functions) {
            new MethodEmitter(cw, f).emit();
        }

        cw.visitEnd();
        return cw.toByteArray();
    }

    public void write(IR optimizedIr, Path outputDirectory) throws IOException {
        Files.createDirectories(outputDirectory);
        Files.write(outputDirectory.resolve(CLASS_NAME + ".class"), generate(optimizedIr));
    }

    private String methodDescriptor(FunctionIR f) {
        StringBuilder d = new StringBuilder("(");
        for (VariableInfo p : f.params) d.append(descriptor(p.type));
        d.append(')');
        if (f.returns.isEmpty()) return d.append('V').toString();
        if (f.returns.size() == 1) return d.append(descriptor(f.returns.getFirst().type)).toString();
        for (VariableInfo r : f.returns) {
            if (r.type != Type.INT) {
                throw new IllegalArgumentException("Multiple returns currently require int values: " + f.name);
            }
        }
        return d.append("[I").toString();
    }

    private static String descriptor(Type t) {
        return switch (t) {
            case INT, PRED -> "I";
            case INT_ARRAY -> ARRAY_DESC;
            default -> throw new IllegalArgumentException("Unsupported JVM type: " + t);
        };
    }

    private String callDescriptor(String name) {
        if ("length".equals(name)) return "(" + ARRAY_DESC + ")I";
        FunctionIR target = functions.get(name);
        if (target == null) throw new IllegalArgumentException("Unknown IR function: " + name);
        return methodDescriptor(target);
    }

    private Type singleReturnType(String name) {
        if ("length".equals(name)) return Type.INT;
        FunctionIR target = functions.get(name);
        if (target == null || target.returns.size() != 1) {
            throw new IllegalArgumentException("Function " + name + " does not have exactly one return value");
        }
        return target.returns.getFirst().type;
    }

    private final class MethodEmitter {
        private final FunctionIR function;
        private final MethodVisitor mv;
        private final Map<String, Integer> slots = new LinkedHashMap<>();
        private final Map<String, Type> types = new LinkedHashMap<>();
        private final Map<String, Label> labels = new HashMap<>();
        private int nextSlot;

        MethodEmitter(ClassWriter cw, FunctionIR function) {
            this.function = function;
            this.mv = cw.visitMethod(ACC_PUBLIC | ACC_STATIC, function.name,
                    methodDescriptor(function), null, null);
        }

        void emit() {
            collectTypesAndSlots();
            mv.visitCode();

            Set<String> parameterNames = new HashSet<>();
            for (VariableInfo p : function.params) parameterNames.add(p.name);
            for (VariableInfo v : function.variables) {
                if (!parameterNames.contains(v.name)) initialize(v.name, types.get(variableKey(v.name)));
            }

            for (BasicBlock block : function.blocks) {
                mv.visitLabel(label(block.label));
                for (Instr instruction : block.instrs) emitInstruction(instruction);
            }

            mv.visitMaxs(0, 0);
            mv.visitEnd();
        }

        private void collectTypesAndSlots() {
            for (VariableInfo v : function.variables) putType(v.name, v.type);
            for (int pass = 0; pass < function.blocks.size() + 2; pass++) {
                boolean changed = false;
                for (BasicBlock b : function.blocks) {
                    for (Instr i : b.instrs) changed |= inferInstructionTypes(i);
                }
                if (!changed) break;
            }

            for (VariableInfo p : function.params) allocate(variableKey(p.name));
            for (VariableInfo v : function.variables) allocate(variableKey(v.name));

            for (String name : types.keySet()) {
                if (name.startsWith("V:")) allocate(name);
            }

            RegisterAllocator allocator = new RegisterAllocator(function.blocks);
            int tempBaseSlot = nextSlot;
            Map<String, Integer> colors = allocator.getColors();

            for (Map.Entry<String, Integer> entry : colors.entrySet()) {
                String tempName = temporaryKey(entry.getKey());
                slots.put(tempName, tempBaseSlot + entry.getValue());
            }
            nextSlot = tempBaseSlot + allocator.colorCount();

            for (String name : types.keySet()) {
                if (name.startsWith("T:") && !slots.containsKey(name)) {
                    allocate(name);
                }
            }
        }

        private boolean inferInstructionTypes(Instr i) {
            boolean changed = false;
            if (i instanceof AssignConst a) {
                changed |= inferFromOperand(a.dst, typeOfConstant(a.c));
            } else if (i instanceof AssignMov a) {
                Type t = operandType(a.src);
                if (t != null) changed |= inferFromOperand(a.dst, t);
            } else if (i instanceof AssignBinOp a) {
                Type t = isPredicateOperator(a.op) ? Type.PRED : Type.INT;
                changed |= inferFromOperand(a.dst, t);
            } else if (i instanceof AssignUnOp a) {
                changed |= inferFromOperand(a.dst, Type.PRED);
            } else if (i instanceof AssignLoad a) {
                changed |= inferFromOperand(a.dst, Type.INT);
            } else if (i instanceof AssignUpdate a) {
                changed |= inferFromOperand(a.dst, Type.INT_ARRAY);
            } else if (i instanceof AssignCall a) {
                changed |= inferFromOperand(a.dst, singleReturnType(a.func));
            } else if (i instanceof MultiAssignCall a) {
                FunctionIR target = functions.get(a.func);
                if (target == null) throw new IllegalArgumentException("Unknown function: " + a.func);
                if (target.returns.size() != a.dsts.size()) {
                    throw new IllegalArgumentException("Tuple arity mismatch for " + a.func);
                }
                for (int n = 0; n < a.dsts.size(); n++) {
                    changed |= inferFromOperand(a.dsts.get(n), target.returns.get(n).type);
                }
            }
            return changed;
        }

        private boolean inferFromOperand(Operand operand, Type type) {
            if (type == null) return false;
            String name = refName(operand);
            if (name == null) return false;
            Type old = types.putIfAbsent(name, type);
            if (old != null && old != type) {
                throw new IllegalStateException("Conflicting types for IR value " + name + ": " + old + " and " + type);
            }
            return old == null;
        }

        private void putType(String name, Type type) {
            Type old = types.putIfAbsent(variableKey(name), type);
            if (old != null && old != type) throw new IllegalStateException("Conflicting variable type: " + name);
        }

        private Type typeOfConstant(Operand op) {
            if (op instanceof ConstInt) return Type.INT;
            if (op instanceof ConstBool) return Type.PRED;
            return null;
        }

        private Type operandType(Operand op) {
            if (op instanceof ConstInt || op instanceof ConstBool) return typeOfConstant(op);
            String name = refName(op);
            return name == null ? null : types.get(name);
        }

        private static String variableKey(String name) { return "V:" + name; }
        private static String temporaryKey(String name) { return "T:" + name; }

        private static boolean isPredicateOperator(String op) {
            return op.startsWith("cmp_") || op.equals("and") || op.equals("or") || op.equals("->");
        }

        private void allocate(String name) {
            if (name != null && !slots.containsKey(name)) slots.put(name, nextSlot++);
        }

        private String refName(Operand op) {
            if (op instanceof VarRef v) return variableKey(v.name);
            if (op instanceof TempRef t) return temporaryKey(t.name);
            return null;
        }

        private void initialize(String name, Type type) {
            if (type == Type.INT_ARRAY) {
                pushInt(0);
                mv.visitIntInsn(NEWARRAY, T_INT);
                mv.visitMethodInsn(INVOKESTATIC, ARRAY, "of", "([I)" + ARRAY_DESC, false);
                store(variableKey(name));
            } else {
                pushInt(0);
                store(variableKey(name));
            }
        }

        private Label label(String name) {
            return labels.computeIfAbsent(name, ignored -> new Label());
        }

        private void pushInt(int value) {
            if (value >= -1 && value <= 5) mv.visitInsn(ICONST_0 + value);
            else if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) mv.visitIntInsn(BIPUSH, value);
            else if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) mv.visitIntInsn(SIPUSH, value);
            else mv.visitLdcInsn(value);
        }

        private void load(String name) {
            Integer slot = slots.get(name);
            Type type = types.get(name);
            if (slot == null || type == null) throw new IllegalStateException("No slot/type for " + name + " in " + function.name);
            mv.visitVarInsn(type == Type.INT_ARRAY ? ALOAD : ILOAD, slot);
        }

        private void store(String name) {
            Integer slot = slots.get(name);
            Type type = types.get(name);
            if (slot == null || type == null) throw new IllegalStateException("No slot/type for " + name + " in " + function.name);
            mv.visitVarInsn(type == Type.INT_ARRAY ? ASTORE : ISTORE, slot);
        }

        private void loadOperand(Operand op) {
            if (op instanceof ConstInt c) pushInt(c.value);
            else if (op instanceof ConstBool c) pushInt(c.value ? 1 : 0);
            else {
                String name = refName(op);
                if (name == null) throw new IllegalArgumentException("Unknown IR operand: " + op);
                load(name);
            }
        }

        private void storeOperand(Operand op) {
            String name = refName(op);
            if (name == null) throw new IllegalArgumentException("IR destination must be a variable/temp: " + op);
            store(name);
        }

        private void emitInstruction(Instr i) {
            if (i instanceof AssignConst a) {
                loadOperand(a.c);
                storeOperand(a.dst);
            } else if (i instanceof AssignMov a) {
                loadOperand(a.src);
                storeOperand(a.dst);
            } else if (i instanceof AssignBinOp a) {
                emitBinary(a);
            } else if (i instanceof AssignUnOp a) {
                loadOperand(a.x);
                if ("not".equals(a.op)) {
                    pushInt(1);
                    mv.visitInsn(IXOR);
                } else if ("-".equals(a.op)) {
                    mv.visitInsn(INEG);
                } else {
                    throw new UnsupportedOperationException("Unsupported IR unary op: " + a.op);
                }
                storeOperand(a.dst);
            } else if (i instanceof AssignLoad a) {
                loadOperand(a.arr);
                loadOperand(a.idx);
                mv.visitMethodInsn(INVOKEVIRTUAL, ARRAY, "get", "(I)I", false);
                storeOperand(a.dst);
            } else if (i instanceof AssignUpdate a) {
                loadOperand(a.arr);
                loadOperand(a.idx);
                loadOperand(a.val);
                mv.visitMethodInsn(INVOKEVIRTUAL, ARRAY, "with", "(II)" + ARRAY_DESC, false);
                storeOperand(a.dst);
            } else if (i instanceof AssignCall a) {
                emitCall(a.func, a.args);
                storeOperand(a.dst);
            } else if (i instanceof MultiAssignCall a) {
                emitCall(a.func, a.args);
                int tupleSlot = nextSlot++;
                mv.visitVarInsn(ASTORE, tupleSlot);
                for (int n = 0; n < a.dsts.size(); n++) {
                    mv.visitVarInsn(ALOAD, tupleSlot);
                    pushInt(n);
                    mv.visitInsn(IALOAD);
                    storeOperand(a.dsts.get(n));
                }
            } else if (i instanceof IfGoto a) {
                loadOperand(a.cond);
                mv.visitJumpInsn(IFNE, label(a.label));
            } else if (i instanceof Goto a) {
                mv.visitJumpInsn(GOTO, label(a.label));
            } else if (i instanceof LabelI a) {
                mv.visitLabel(label(a.label));
            } else if (i instanceof Return a) {
                emitReturn(a.vals);
            } else {
                throw new UnsupportedOperationException("Unsupported IR instruction: " + i.getClass().getSimpleName());
            }
        }

        private void emitCall(String name, List<Operand> args) {
            if ("length".equals(name)) {
                if (args.size() != 1) throw new IllegalArgumentException("length expects one argument");
                loadOperand(args.getFirst());
                mv.visitMethodInsn(INVOKEVIRTUAL, ARRAY, "length", "()I", false);
                return;
            }
            for (Operand arg : args) loadOperand(arg);
            mv.visitMethodInsn(INVOKESTATIC, CLASS_NAME, name, callDescriptor(name), false);
        }

        private void emitBinary(AssignBinOp a) {
            String op = a.op;
            if (op.equals("+") || op.equals("-") || op.equals("*") || op.equals("/") || op.equals("%")) {
                loadOperand(a.left);
                loadOperand(a.right);
                mv.visitInsn(switch (op) {
                    case "+" -> IADD;
                    case "-" -> ISUB;
                    case "*" -> IMUL;
                    case "/" -> IDIV;
                    case "%" -> IREM;
                    default -> throw new IllegalStateException(op);
                });
                storeOperand(a.dst);
                return;
            }
            if (op.equals("and") || op.equals("or") || op.equals("->")) {
                loadOperand(a.left);
                loadOperand(a.right);
                if (op.equals("and")) mv.visitInsn(IAND);
                else if (op.equals("or")) mv.visitInsn(IOR);
                else {
                    pushInt(1);
                    mv.visitInsn(IXOR);
                    mv.visitInsn(IOR);
                }
                storeOperand(a.dst);
                return;
            }

            int jump = switch (op) {
                case "cmp_==" -> IF_ICMPEQ;
                case "cmp_!=" -> IF_ICMPNE;
                case "cmp_>" -> IF_ICMPGT;
                case "cmp_<" -> IF_ICMPLT;
                case "cmp_>=" -> IF_ICMPGE;
                case "cmp_<=" -> IF_ICMPLE;
                default -> throw new UnsupportedOperationException("Unsupported IR binary op: " + op);
            };
            Label yes = new Label(), done = new Label();
            loadOperand(a.left);
            loadOperand(a.right);
            mv.visitJumpInsn(jump, yes);
            pushInt(0);
            mv.visitJumpInsn(GOTO, done);
            mv.visitLabel(yes);
            pushInt(1);
            mv.visitLabel(done);
            storeOperand(a.dst);
        }

        private void emitReturn(List<Operand> values) {
            if (values.isEmpty()) {
                mv.visitInsn(RETURN);
            } else if (values.size() == 1) {
                Operand value = values.getFirst();
                loadOperand(value);
                Type t = operandType(value);
                mv.visitInsn(t == Type.INT_ARRAY ? ARETURN : IRETURN);
            } else {
                pushInt(values.size());
                mv.visitIntInsn(NEWARRAY, T_INT);
                for (int n = 0; n < values.size(); n++) {
                    mv.visitInsn(DUP);
                    pushInt(n);
                    loadOperand(values.get(n));
                    mv.visitInsn(IASTORE);
                }
                mv.visitInsn(ARETURN);
            }
        }
    }
}
