package tvdsl.hw4.ir;

import tvdsl.hw4.cfg.BasicBlock;
import java.util.List;

public class FunctionIR {
    public final String name;
    public final List<VariableInfo> params;
    public final List<VariableInfo> returns;
    public final BasicBlock entry;
    public final List<BasicBlock> blocks;

    public FunctionIR(String name, List<VariableInfo> params, List<VariableInfo> returns, BasicBlock entry, List<BasicBlock> blocks) {
        this.name = name;
        this.params = params;
        this.returns = returns;
        this.entry = entry;
        this.blocks = blocks;
    }
}