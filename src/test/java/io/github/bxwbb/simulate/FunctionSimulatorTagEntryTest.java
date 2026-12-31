package io.github.bxwbb.simulate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FunctionSimulatorTagEntryTest {

    @TempDir
    Path tempDir;

    private Path write(String relative, String content) throws IOException {
        Path file = tempDir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void invalidEntryTargetIsReportedAndSkippedWhileOtherTargetsRun() throws IOException {
        Path main = write("pack/data/demo/function/main.mcfunction", "say main\n");
        write("pack/data/minecraft/tags/function/load.json",
                "{\"values\":[\"demo:good\",\"demo:bad\"]}\n");
        write("pack/data/demo/function/good.mcfunction", "say good\n");
        write("pack/data/demo/function/bad.mcfunction",
                "say bad-before\nsetblock ~ ~ ~ stone\nsay bad-after\n");
        List<String> says = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        List<SourceLocation> locations = new ArrayList<>();
        SimulationListener listener = new SimulationListener() {
            @Override
            public void onFormattedSay(FormattedText message, SourceLocation location) {
                says.add(message.plain().replaceFirst("^\\[[^\\]]+\\] ", ""));
            }

            @Override
            public void onError(String message, SourceLocation location) {
                errors.add(message);
                locations.add(location);
            }
        };
        FunctionSimulator simulator = new FunctionSimulator(new MinecraftContext(), main, null,
                listener, SimulationOptions.defaults());

        simulator.runFunctionTag("minecraft:load");

        assertEquals(List.of("[Unknow] good"), says, "坏函数不应执行，其他目标应继续");
        assertEquals(1, errors.size(), errors.toString());
        assertTrue(errors.getFirst().contains("demo:bad"), errors.toString());
        assertTrue(errors.getFirst().contains("无法解析"), errors.toString());
        assertTrue(errors.getFirst().contains("setblock"), errors.toString());
        assertEquals(1, simulator.getFailedCommandCount());
        assertTrue(locations.getFirst().source().endsWith("bad.mcfunction"),
                locations.getFirst().source());
        assertEquals(2, locations.getFirst().line());
    }

    @Test
    void entryTagsRunAsTopLevelFunctionsAndMissingEntryTagIsEmpty() throws IOException {
        Path main = write("pack/data/demo/function/main.mcfunction", "say main\n");
        write("pack/data/minecraft/tags/function/load.json",
                "{\"values\":[\"demo:load\"]}\n");
        write("pack/data/minecraft/tags/function/tick.json",
                "{\"values\":[\"demo:tick\",\"#demo:extra\"]}\n");
        write("pack/data/demo/tags/function/extra.json", "{\"values\":[\"demo:extra\"]}\n");
        write("pack/data/demo/function/load.mcfunction", "say loaded\n");
        write("pack/data/demo/function/tick.mcfunction", "say ticked\n");
        write("pack/data/demo/function/extra.mcfunction", "say extra\n");
        List<String> says = new ArrayList<>();
        SimulationListener listener = new SimulationListener() {
            @Override
            public void onFormattedSay(FormattedText message, SourceLocation location) {
                says.add(message.plain().replaceFirst("^\\[[^\\]]+\\] ", ""));
            }
        };
        MinecraftContext context = new MinecraftContext();
        FunctionSimulator simulator = new FunctionSimulator(context, main, null,
                listener, SimulationOptions.defaults());

        simulator.runFunctionTag("minecraft:load");
        assertEquals(1, simulator.getExecutedCommandCount());
        assertEquals(0, simulator.getFailedCommandCount());
        assertEquals(List.of("[Unknow] loaded"), says);

        says.clear();
        simulator.runFunctionTag("minecraft:tick");
        assertEquals(2, simulator.getExecutedCommandCount());
        assertEquals(List.of("[Unknow] ticked", "[Unknow] extra"), says);

        says.clear();
        simulator.runFunctionTag("minecraft:missing");
        assertTrue(says.isEmpty());
        assertEquals(0, simulator.getExecutedCommandCount());
    }

    @Test
    void advancingGameTicksUpdatesOutputClockAtTwentyTicksPerSecond() {
        MinecraftContext context = new MinecraftContext();
        assertEquals("0:0:0#0", context.clock().current().toString());

        context.advanceGameTicks(21);

        assertEquals(21, context.gameTicks());
        assertEquals("0:0:1#1", context.clock().current().toString());
    }
}
