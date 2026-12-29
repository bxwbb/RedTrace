package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.ParsedFunction;
import io.github.bxwbb.parser.ParsedLine;
import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

class FunctionSimulatorParseCacheTest {

    @TempDir
    Path tempDir;

    private Path write(String relative, String content) throws IOException {
        Path file = tempDir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void nonMacroFunctionParseResultIsReusedUntilContentChanges() throws IOException {
        Path main = write("pack/data/demo/function/main.mcfunction", "say main\n");
        write("pack/data/demo/function/cached.mcfunction", "say cached\n");
        FunctionRepository repository = new FunctionRepository(main, null);
        FunctionSimulator simulator = new FunctionSimulator(
                new MinecraftContext(), main, null, SimulationListener.NOOP,
                SimulationOptions.defaults());
        FunctionRepository.LoadedFunction function = repository.loadFunction("demo:cached");

        ParsedFunction first = simulator.prepare(function, null);
        ParsedFunction second = simulator.prepare(function, null);
        assertSame(first, second, "相同函数的重复调用应复用解析结果");

        FunctionRepository.LoadedFunction changed = new FunctionRepository.LoadedFunction(
                function.id(), "say changed\n");
        ParsedFunction reparsed = simulator.prepare(changed, null);
        assertNotSame(first, reparsed, "函数内容变化后必须重新解析");
        assertEquals("say changed", reparsed.lines().getFirst().text());
    }

    @Test
    void macroParseResultIsReusedForSameArgumentsAndSeparatedForDifferentArguments()
            throws IOException {
        Path main = write("pack/data/demo/function/main.mcfunction", "say main\n");
        write("pack/data/demo/function/macro.mcfunction", "$say hello $(who)\n");
        FunctionRepository repository = new FunctionRepository(main, null);
        FunctionSimulator simulator = new FunctionSimulator(
                new MinecraftContext(), main, null, SimulationListener.NOOP,
                SimulationOptions.defaults());
        FunctionRepository.LoadedFunction function = repository.loadFunction("demo:macro");
        NbtCompound alice = (NbtCompound) SnbtParser.parse("{who:\"Alice\"}");
        NbtCompound aliceAgain = (NbtCompound) SnbtParser.parse("{who:\"Alice\"}");
        NbtCompound bob = (NbtCompound) SnbtParser.parse("{who:\"Bob\"}");

        ParsedFunction first = simulator.prepare(function, alice);
        ParsedFunction sameArguments = simulator.prepare(function, aliceAgain);
        assertSame(first, sameArguments, "宏函数参数相同应复用展开后的解析结果");
        ParsedLine aliceLine = first.lines().getFirst();
        assertEquals("say hello Alice", aliceLine.text());

        ParsedFunction different = simulator.prepare(function, bob);
        assertNotSame(first, different, "宏参数变化后不能复用旧解析结果");
        assertEquals("say hello Bob", different.lines().getFirst().text());
    }
}
