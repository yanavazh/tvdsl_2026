package tvdsl.hw4;

import tvdsl.hw3.Lexer;
import tvdsl.hw3.parser;
import tvdsl.hw3.ast.Program;
import tvdsl.hw3.ast.TypeCheckVisitor;
import tvdsl.hw3.types.SemanticError;
import tvdsl.hw4.cfg.BasicBlock;
import tvdsl.hw4.gen.IRGenVisitor;
import tvdsl.hw4.ir.IRPrinter;
import tvdsl.hw4.opt.Optimizer;
import tvdsl.hw4.opt.RegisterAllocator;
import java_cup.runtime.Symbol;

import java.io.FileReader;
import java.util.List;

public class Main {
    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            usage();
            System.exit(1);
        }

        String filepath = args[0];
        boolean constProp = false;
        boolean simplify = false;
        boolean dce = false;

        for (int i = 1; i < args.length; i++) {
            switch (args[i]) {
                case "--opt" -> {
                    constProp = true;
                    simplify = true;
                    dce = true;
                }
                case "--const-prop" -> constProp = true;
                case "--simplify" -> simplify = true;
                case "--dce" -> dce = true;
                default -> {
                    System.err.println("Unknown argument: " + args[i]);
                    usage();
                    System.exit(1);
                }
            }
        }

        Symbol result;
        try {
            Lexer lexer = new Lexer(new FileReader(filepath));
            parser p = new parser(lexer);
            result = p.parse();
        } catch (Exception e) {
            System.err.println("Parsing failed: " + e.getMessage());
            System.exit(1);
            return;
        }

        if (result == null || !(result.value instanceof Program)) {
            System.err.println("Parsing returned null or not a Program.");
            System.exit(1);
            return;
        }

        Program program = (Program) result.value;
        TypeCheckVisitor checker = new TypeCheckVisitor();
        program.accept(checker);
        List<SemanticError> errors = checker.getTable().getErrors();
        if (!errors.isEmpty()) {
            System.err.println("Semantic errors (" + errors.size() + "):");
            for (SemanticError error : errors) System.err.println("  " + error);
            System.exit(1);
            return;
        }

        IRGenVisitor irGen = new IRGenVisitor();
        program.accept(irGen);
        List<BasicBlock> blocks = irGen.getBlocks();
        String irBefore = IRPrinter.printProgram(blocks);

        Optimizer.optimize(blocks, constProp, simplify, dce);
        String irAfter = IRPrinter.printProgram(blocks);
        RegisterAllocator allocator = new RegisterAllocator(blocks);

        System.out.println("No semantic errors.\n");
        System.out.println("IR before optimizations:");
        System.out.println(irBefore);
        System.out.println("IR after optimizations:");
        System.out.println(irAfter);
        System.out.println("CFG:");
        System.out.println(cfgToText(blocks));
        System.out.println("Register interference graph:");
        System.out.println(interferenceToText(allocator));
        System.out.println("Register color count: " + allocator.colorCount());
    }

    private static String cfgToText(List<BasicBlock> blocks) {
        StringBuilder sb = new StringBuilder();
        for (BasicBlock block : blocks) {
            sb.append(block.label).append(" -> ");
            if (block.succ.isEmpty()) sb.append("(exit)");
            else sb.append(String.join(", ", block.succ.stream().map(b -> b.label).toList()));
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String interferenceToText(RegisterAllocator allocator) {
        StringBuilder sb = new StringBuilder("Colors:\n");
        allocator.getColors().forEach((temp, color) -> sb.append(temp).append(" -> ").append(color).append('\n'));
        sb.append("\nEdges:\n");
        allocator.getGraph().forEach((temp, neighbors) -> {
            for (String neighbor : neighbors) {
                if (temp.compareTo(neighbor) < 0) sb.append(temp).append(" -- ").append(neighbor).append('\n');
            }
        });
        return sb.toString();
    }

    private static void usage() {
        System.err.println("Usage: java tvdsl.hw4.Main <filepath> [optimization flags]");
        System.err.println("  --opt                 Enable all optimizations");
        System.err.println("  --const-prop          Enable constant propagation");
        System.err.println("  --simplify            Enable algebraic simplification");
        System.err.println("  --dce                 Enable dead code elimination");
    }
}