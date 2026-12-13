package tvdsl.hw4;

import org.junit.jupiter.api.Test;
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

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HW4PipelineTest {

    private List<BasicBlock> compileToIR(String resource) throws Exception {
        InputStream input = getClass().getClassLoader().getResourceAsStream(resource);
        assertNotNull(input, "Missing test resource: " + resource);

        Lexer lexer = new Lexer(new InputStreamReader(input, StandardCharsets.UTF_8));
        parser p = new parser(lexer);
        Program program = (Program) p.parse().value;

        TypeCheckVisitor checker = new TypeCheckVisitor();
        program.accept(checker);
        List<SemanticError> errors = checker.getTable().getErrors();
        assertTrue(errors.isEmpty(), "Semantic errors in " + resource + ": " + errors);

        IRGenVisitor generator = new IRGenVisitor();
        program.accept(generator);
        return generator.getBlocks();
    }

    private long tempCount(String ir) {
        return ir.lines()
                .filter(line -> line.matches(".*\\bt\\d+\\s*:=.*"))
                .count();
    }

    @Test
    void ifProgramBuildsBranchingCfgAndIr() throws Exception {
        List<BasicBlock> blocks = compileToIR("good_if_basic.funny");
        String ir = IRPrinter.printProgram(blocks);

        assertTrue(ir.contains("cmp_<"), "Expected comparison operation in IR");
        assertTrue(ir.contains("if "), "Expected conditional jump in IR");
        assertTrue(ir.contains("goto "), "Expected branch/jump in IR");
        assertTrue(ir.contains("return r"), "Expected return of function result");

        assertTrue(blocks.size() >= 4, "If/else should produce condition, branches and join blocks");
        assertTrue(blocks.stream().anyMatch(b -> b.succ.size() >= 2),
                "Condition block should have two successors");
    }

    @Test
    void whileProgramBuildsLoopCfgAndIr() throws Exception {
        List<BasicBlock> blocks = compileToIR("good_while_nested.funny");
        String ir = IRPrinter.printProgram(blocks);

        assertTrue(ir.contains("cmp_>"), "Expected loop comparison in IR");
        assertTrue(ir.contains("if "), "Expected conditional jump in IR");
        assertTrue(ir.contains("goto "), "Expected loop back edge in IR");
        assertTrue(ir.contains("r + 1"), "Expected loop accumulation");
        assertTrue(blocks.stream().anyMatch(b ->
                        b.succ.stream().anyMatch(s -> blocks.indexOf(s) <= blocks.indexOf(b))),
                "Expected a CFG back edge to an earlier block");
    }

    @Test
    void optimizationAndRegisterAllocationRunForBothPrograms() throws Exception {
        for (String resource : List.of("good_if_basic.funny", "good_while_nested.funny")) {
            List<BasicBlock> blocks = compileToIR(resource);
            String before = IRPrinter.printProgram(blocks);
            assertFalse(before.isBlank());

            Optimizer.optimize(blocks, true, true, true);
            String after = IRPrinter.printProgram(blocks);
            assertFalse(after.isBlank());
            assertTrue(after.contains("return"), "Optimized IR must preserve return in " + resource);

            RegisterAllocator allocator = new RegisterAllocator(blocks);
            assertTrue(allocator.colorCount() >= 0);
            assertEquals(allocator.getColors().keySet(), allocator.getGraph().keySet(),
                    "Every graph node should receive a color");
            allocator.getGraph().forEach((node, neighbors) -> {
                for (String neighbor : neighbors) {
                    assertTrue(allocator.getGraph().get(neighbor).contains(node),
                            "Interference graph must be symmetric: " + node + " -- " + neighbor);
                    assertNotEquals(allocator.getColors().get(node),
                            allocator.getColors().get(neighbor),
                            "Interfering temps must not share a color");
                }
            });
            assertTrue(allocator.toDot().startsWith("graph interference"));
        }
    }

    @Test
    void optimizerIsIdempotentOnIfAndWhilePrograms() throws Exception {
        for (String resource : List.of("good_if_basic.funny", "good_while_nested.funny")) {
            List<BasicBlock> blocks = compileToIR(resource);
            Optimizer.optimize(blocks, true, true, true);
            String once = IRPrinter.printProgram(blocks);

            Optimizer.optimize(blocks, true, true, true);
            String twice = IRPrinter.printProgram(blocks);

            assertEquals(once, twice, "Optimization should reach a fixed point for " + resource);
        }
    }
}