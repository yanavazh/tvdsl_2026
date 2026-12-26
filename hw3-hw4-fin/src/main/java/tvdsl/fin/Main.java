package tvdsl.fin;

import java_cup.runtime.Symbol;
import tvdsl.hw3.Lexer;
import tvdsl.hw3.parser;
import tvdsl.hw3.ast.Program;
import tvdsl.hw3.ast.TypeCheckVisitor;
import tvdsl.hw3.types.SemanticError;
import tvdsl.hw4.gen.IRGenVisitor;
import tvdsl.hw4.ir.FunctionIR;
import tvdsl.hw4.ir.IR;
import tvdsl.hw4.opt.Optimizer;

import java.io.FileReader;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.List;

public final class Main {
    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            usage();
            System.exit(2);
        }

        String command = args[0];
        String source = args[1];
        String output = command.equals("run")
                ? (args.length > 3 ? args[3] : "generated")
                : (args.length > 2 ? args[2] : "generated");
        String functionName = command.equals("run")
                ? (args.length > 2 ? args[2] : "main")
                : null;

        IR optimizedIr = compileToOptimizedIR(source);
        Path out = Path.of(output).toAbsolutePath();
        new JvmCodeGenerator().write(optimizedIr, out);
        System.out.println("Generated from optimized IR: " + out.resolve("Main.class"));

        if (command.equals("run")) {
            runGenerated(out, functionName);
        }
        else if (!command.equals("compile")) {
            throw new IllegalArgumentException("Unknown command: " + command);
        }
    }

    private static void usage() {
        System.err.println("Usage:");
        System.err.println("  compile <file.funny> [output-dir]");
        System.err.println("  run <file.funny> [function] [output-dir]");
    }

    private static IR compileToOptimizedIR(String file) throws Exception {
        Program program = parseAndCheck(file);

        IRGenVisitor irGenerator = new IRGenVisitor();
        program.accept(irGenerator);
        IR ir = irGenerator.getIR();

        for (FunctionIR function : ir.functions) {
            Optimizer.optimize(function.blocks);
        }
        return ir;
    }

    private static Program parseAndCheck(String file) throws Exception {
        Symbol parsed;
        try (FileReader reader = new FileReader(file)) {
            parsed = new parser(new Lexer(reader)).parse();
        }
        if (parsed == null || !(parsed.value instanceof Program p)) {
            throw new IllegalArgumentException("Parser returned no program");
        }

        TypeCheckVisitor checker = new TypeCheckVisitor();
        p.accept(checker);
        List<SemanticError> errors = checker.getTable().getErrors();
        if (!errors.isEmpty()) {
            StringBuilder message = new StringBuilder("Semantic errors:\n");
            for (SemanticError error : errors) message.append("  ").append(error).append('\n');
            throw new IllegalArgumentException(message.toString());
        }
        return p;
    }

    private static void runGenerated(Path outputDirectory, String functionName) throws Exception {
        Path runtime = Path.of("funny-runtime.jar").toAbsolutePath();
        URL[] urls = runtime.toFile().exists()
                ? new URL[]{outputDirectory.toUri().toURL(), runtime.toUri().toURL()}
                : new URL[]{outputDirectory.toUri().toURL()};

        try (URLClassLoader loader = new URLClassLoader(urls, Main.class.getClassLoader())) {
            Class<?> generated = Class.forName("Main", true, loader);
            Method entry = generated.getMethod(functionName);
            Object result = entry.invoke(null);
            if (result != null) {
                if (result instanceof int[] tuple) System.out.println("Result: " + java.util.Arrays.toString(tuple));
                else System.out.println("Result: " + result);
            }
        }
    }
}