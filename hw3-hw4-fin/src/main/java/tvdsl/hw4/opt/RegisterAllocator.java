
package tvdsl.hw4.opt;

import tvdsl.hw4.cfg.BasicBlock;
import tvdsl.hw4.ir.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class RegisterAllocator {
    private final Map<String, Set<String>> graph = new LinkedHashMap<>();
    private final Map<String, Integer> colors = new LinkedHashMap<>();

    private final Map<BasicBlock, Set<String>> use = new LinkedHashMap<>();
    private final Map<BasicBlock, Set<String>> def = new LinkedHashMap<>();
    private final Map<BasicBlock, Set<String>> in = new LinkedHashMap<>();
    private final Map<BasicBlock, Set<String>> out = new LinkedHashMap<>();

    private final List<BasicBlock> blocks;

    public RegisterAllocator(List<BasicBlock> blocks) {
        this.blocks = blocks;
        analyze();
        buildInterferenceGraph();
        color();
    }

    public Map<String, Integer> getColors() {
        return colors;
    }

    public Map<String, Set<String>> getGraph() {
        return graph;
    }

    public int colorCount() {
        return new HashSet<>(colors.values()).size();
    }

    public String toDot() {
        StringBuilder sb = new StringBuilder("graph interference {\n");

        for (String node : graph.keySet()) {
            sb.append("  \"").append(node).append("\";\n");
        }

        for (String node : graph.keySet()) {
            for (String neighbor : graph.get(node)) {
                if (node.compareTo(neighbor) < 0) {
                    sb.append("  \"").append(node)
                            .append("\" -- \"")
                            .append(neighbor)
                            .append("\";\n");
                }
            }
        }

        return sb.append("}\n").toString();
    }

    private void analyze() {
        for (BasicBlock block : blocks) {
            Set<String> blockUse = new HashSet<>();
            Set<String> blockDef = new HashSet<>();

            for (Instr ins : block.instrs) {
                for (Operand op : uses(ins)) {
                    String name = temp(op);
                    if (name != null && !blockDef.contains(name)) {
                        blockUse.add(name);
                    }
                }

                for (Operand op : defs(ins)) {
                    String name = temp(op);
                    if (name != null) {
                        blockDef.add(name);
                    }
                }
            }

            use.put(block, blockUse);
            def.put(block, blockDef);
            in.put(block, new HashSet<>());
            out.put(block, new HashSet<>());

            for (String name : blockUse) {
                graph.putIfAbsent(name, new HashSet<>());
            }

            for (String name : blockDef) {
                graph.putIfAbsent(name, new HashSet<>());
            }
        }

        Map<BasicBlock, Integer> blockIndex = new HashMap<>();
        for (int i = 0; i < blocks.size(); i++) {
            blockIndex.put(blocks.get(i), i);
        }

        boolean changed;

        do {
            changed = false;

            for (int i = blocks.size() - 1; i >= 0; i--) {
                BasicBlock block = blocks.get(i);
                Set<String> newOut = new HashSet<>();

                for (BasicBlock successor : block.succ) {
                    Integer index = blockIndex.get(successor);
                    if (index != null) {
                        newOut.addAll(in.get(blocks.get(index)));
                    }
                }

                Set<String> newIn = new HashSet<>(newOut);
                newIn.removeAll(def.get(block));
                newIn.addAll(use.get(block));

                if (!newOut.equals(out.get(block))
                        || !newIn.equals(in.get(block))) {
                    out.put(block, newOut);
                    in.put(block, newIn);
                    changed = true;
                }
            }
        } while (changed);
    }

    private void buildInterferenceGraph() {
        for (BasicBlock block : blocks) {
            Set<String> live = new HashSet<>(out.get(block));
            List<Instr> instructions = block.instrs;

            for (int i = instructions.size() - 1; i >= 0; i--) {
                Instr ins = instructions.get(i);
                List<String> destinations = new ArrayList<>();

                for (Operand op : defs(ins)) {
                    String name = temp(op);
                    if (name != null) {
                        destinations.add(name);
                    }
                }

                for (String dst : destinations) {
                    for (String other : live) {
                        addEdge(dst, other);
                    }
                }

                for (int d = 0; d < destinations.size(); d++) {
                    for (int other = d + 1; other < destinations.size(); other++) {
                        addEdge(destinations.get(d), destinations.get(other));
                    }
                }

                destinations.forEach(live::remove);

                for (Operand op : uses(ins)) {
                    String name = temp(op);
                    if (name != null) {
                        live.add(name);
                    }
                }
            }
        }
    }

    private void addEdge(String a, String b) {
        if (a.equals(b)) {
            return;
        }

        graph.putIfAbsent(a, new HashSet<>());
        graph.putIfAbsent(b, new HashSet<>());

        graph.get(a).add(b);
        graph.get(b).add(a);
    }

    private void color() {
        List<String> nodes = new ArrayList<>(graph.keySet());

        nodes.sort((a, b) ->
                Integer.compare(graph.get(b).size(), graph.get(a).size()));

        for (String node : nodes) {
            Set<Integer> unavailable = new HashSet<>();

            for (String neighbor : graph.get(node)) {
                Integer neighborColor = colors.get(neighbor);
                if (neighborColor != null) {
                    unavailable.add(neighborColor);
                }
            }

            int color = 0;
            while (unavailable.contains(color)) {
                color++;
            }

            colors.put(node, color);
        }
    }

    private static String temp(Operand op) {
        return op instanceof TempRef t ? t.name : null;
    }

    private static List<Operand> defs(Instr ins) {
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

    private static List<Operand> uses(Instr ins) {
        List<Operand> result = new ArrayList<>();

        if (ins instanceof AssignMov a) result.add(a.src);
        else if (ins instanceof AssignBinOp a) {
            result.add(a.left);
            result.add(a.right);
        } else if (ins instanceof AssignUnOp a) result.add(a.x);
        else if (ins instanceof AssignLoad a) {
            result.add(a.arr);
            result.add(a.idx);
        } else if (ins instanceof AssignUpdate a) {
            result.add(a.arr);
            result.add(a.idx);
            result.add(a.val);
        } else if (ins instanceof AssignCall a) result.addAll(a.args);
        else if (ins instanceof MultiAssignCall a) result.addAll(a.args);
        else if (ins instanceof IfGoto a) result.add(a.cond);
        else if (ins instanceof Return a) result.addAll(a.vals);

        return result;
    }
}
