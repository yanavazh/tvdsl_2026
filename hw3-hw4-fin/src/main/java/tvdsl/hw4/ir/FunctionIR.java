package tvdsl.hw4.ir;

import tvdsl.hw4.cfg.BasicBlock;
import java.util.List;

public class FunctionIR {
    public final String name;
    public final List<VariableInfo> params;
    public final List<VariableInfo> returns;
    public final List<VariableInfo> variables;
    public final BasicBlock entry;
    public final List<BasicBlock> blocks;

    public FunctionIR(String name, List<VariableInfo> params, List<VariableInfo> returns, List<VariableInfo> variables, BasicBlock entry, List<BasicBlock> blocks) {
        this.name = name;
        this.params = params;
        this.returns = returns;
        this.variables = variables;
        this.entry = entry;
        this.blocks = blocks;
    }

    public FunctionIR(String name, List<VariableInfo> params, List<VariableInfo> returns, BasicBlock entry, List<BasicBlock> blocks) {
        this(name, params, returns, merge(params, returns), entry, blocks);
    }

    private static List<VariableInfo> merge(List<VariableInfo> params, List<VariableInfo> returns) {
        java.util.ArrayList<VariableInfo> all = new java.util.ArrayList<>(params);
        for (VariableInfo v : returns) {
            if (all.stream().noneMatch(x -> x.name.equals(v.name))) all.add(v);
        }
        return all;
    }
}