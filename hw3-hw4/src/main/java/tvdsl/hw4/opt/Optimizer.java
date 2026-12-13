package tvdsl.hw4.opt;

import tvdsl.hw4.cfg.BasicBlock;
import java.util.List;

public class Optimizer {
    public static void optimize(List<BasicBlock> blocks) {
        optimize(blocks, true, true, true);
    }

    public static void optimize(List<BasicBlock> blocks, boolean constantPropagation,
                                boolean algebraicSimplification, boolean deadCodeElimination) {
        boolean changed;
        do {
            changed = false;
            if (constantPropagation) changed |= new ConstantPropagation().optimize(blocks);
            if (algebraicSimplification) changed |= AlgebraicSimplification.optimize(blocks);
            if (deadCodeElimination) changed |= LocalDCE.optimize(blocks);
        } while (changed);
    }
}