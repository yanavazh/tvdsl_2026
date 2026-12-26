package tvdsl.fin;

import org.junit.jupiter.api.Test;
import tvdsl.hw3.Lexer;
import tvdsl.hw3.ast.Program;
import tvdsl.hw3.ast.TypeCheckVisitor;
import tvdsl.hw3.parser;
import tvdsl.hw3.types.SemanticError;
import tvdsl.hw4.gen.IRGenVisitor;
import tvdsl.hw4.ir.IR;
import tvdsl.hw4.ir.FunctionIR;
import tvdsl.hw4.opt.Optimizer;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class JvmBackendTest {
    private static final Path RUNTIME = Path.of("src/main/java/tvdsl/fin/funny-runtime.jar")
            .toAbsolutePath();

    private IR compile(String resource) throws Exception {
        InputStream input = getClass().getClassLoader().getResourceAsStream(resource);
        assertNotNull(input, "Missing test resource: " + resource);
        Program program;
        try (input) {
            program = (Program) new parser(new Lexer(
                    new InputStreamReader(input, StandardCharsets.UTF_8))).parse().value;
        }

        TypeCheckVisitor checker = new TypeCheckVisitor();
        program.accept(checker);
        List<SemanticError> errors = checker.getTable().getErrors();
        assertTrue(errors.isEmpty(), "Semantic errors in " + resource + ": " + errors);

        IRGenVisitor generator = new IRGenVisitor();
        program.accept(generator);
        IR ir = generator.getIR();
        for (FunctionIR function : ir.functions) Optimizer.optimize(function.blocks);
        return ir;
    }

    private Class<?> generateAndLoad(String resource, URLClassLoader[] holder) throws Exception {
        byte[] bytecode = new JvmCodeGenerator().generate(compile(resource));
        Path output = Files.createTempDirectory("funny-jvm-test");
        Files.write(output.resolve("Main.class"), bytecode);
        URL[] urls = RUNTIME.toFile().isFile()
                ? new URL[]{output.toUri().toURL(), RUNTIME.toUri().toURL()}
                : new URL[]{output.toUri().toURL()};
        holder[0] = new URLClassLoader(urls, getClass().getClassLoader());
        return Class.forName("Main", true, holder[0]);
    }

    @Test
    void generatedScalarMethodExecutesFunctionCall() throws Exception {
        URLClassLoader[] loader = new URLClassLoader[1];
        try {
            Class<?> generated = generateAndLoad("good_calls_single.funny", loader);
            assertEquals(5, generated.getMethod("main").invoke(null));
        } finally {
            if (loader[0] != null) loader[0].close();
        }
    }

    @Test
    void generatedIfAndWhileMethodsExecute() throws Exception {
        URLClassLoader[] loader = new URLClassLoader[1];
        try {
            Class<?> generated = generateAndLoad("good_if_basic.funny", loader);
            assertEquals(7, generated.getMethod("abs", int.class).invoke(null, -7));
        } finally {
            if (loader[0] != null) loader[0].close();
        }

        loader[0] = null;
        try {
            Class<?> generated = generateAndLoad("good_while_nested.funny", loader);
            assertEquals(4, generated.getMethod("countdown", int.class).invoke(null, 4));
            assertEquals(0, generated.getMethod("countdown", int.class).invoke(null, 0));
        } finally {
            if (loader[0] != null) loader[0].close();
        }
    }

    @Test
    void growarrayExampleReturnsExpectedImmutableArray() throws Exception {
        URLClassLoader[] loader = new URLClassLoader[1];
        try {
            Class<?> generated = generateAndLoad("growarray.funny", loader);
            Object result = generated.getMethod("growarray").invoke(null);
            assertArrayEquals(new int[]{42, 0, 0, 17}, toIntArray(result));
        } finally {
            if (loader[0] != null) loader[0].close();
        }
    }

    @Test
    void arrayUpdateSugarReturnsUpdatedCopyAndPreservesInput() throws Exception {
        URLClassLoader[] loader = new URLClassLoader[1];
        try {
            Class<?> generated = generateAndLoad("good_array_update_sugar.funny", loader);
            Class<?> arrayClass = loader[0].loadClass("ImmutableIntArray");
            Object input = arrayClass.getMethod("of", int[].class)
                    .invoke(null, (Object) new int[]{5, 6, 7});
            Object result = generated.getMethod("setfirst", arrayClass).invoke(null, input);

            assertArrayEquals(new int[]{42, 6, 7}, toIntArray(result));
            assertArrayEquals(new int[]{5, 6, 7}, toIntArray(input),
                    "Immutable update must not modify the original array");
        } finally {
            if (loader[0] != null) loader[0].close();
        }
    }

    @Test
    void existingNestedArrayUpdateProgramExecutes() throws Exception {
        URLClassLoader[] loader = new URLClassLoader[1];
        try {
            Class<?> generated = generateAndLoad("good_array_update_nested.funny", loader);
            Class<?> arrayClass = loader[0].loadClass("ImmutableIntArray");
            Object input = arrayClass.getMethod("of", int[].class)
                    .invoke(null, (Object) new int[]{8, 9});
            Object result = generated.getMethod("setdiag", arrayClass).invoke(null, input);
            assertArrayEquals(new int[]{1, 3}, toIntArray(result));
            assertArrayEquals(new int[]{8, 9}, toIntArray(input));
        } finally {
            if (loader[0] != null) loader[0].close();
        }
    }

    private int[] toIntArray(Object immutableArray) throws Exception {
        Class<?> type = immutableArray.getClass();
        int length = (int) type.getMethod("length").invoke(immutableArray);
        int[] values = new int[length];
        Method get = type.getMethod("get", int.class);
        for (int i = 0; i < length; i++) values[i] = (int) get.invoke(immutableArray, i);
        return values;
    }
}
