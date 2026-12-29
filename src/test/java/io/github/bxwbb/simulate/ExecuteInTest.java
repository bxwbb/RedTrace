package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.FunctionParseException;
import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExecuteInTest {
    @TempDir
    Path tempDir;

    private static final class Recorder implements SimulationListener {
        final List<String> says = new ArrayList<>();
        final List<CommandResult> results = new ArrayList<>();
        final List<List<ExecuteTrace>> executeTraces = new ArrayList<>();
        final List<String> errors = new ArrayList<>();

        @Override
        public void onFormattedSay(FormattedText message, SourceLocation location) {
            says.add(message.plain());
        }

        @Override
        public void afterCommand(CommandCall call, CommandResult result) {
            results.add(result);
            if (result.error() != null) {
                errors.add(result.error());
            }
        }

        @Override
        public void afterCommand(CommandCall call, CommandResult result, List<ExecuteTrace> traces) {
            afterCommand(call, result);
            executeTraces.add(traces);
        }
    }

    private record Run(MinecraftContext context, FunctionSimulator simulator, Recorder recorder,
                       CommandResult result) {
    }

    private Run run(MinecraftContext context, String source) throws IOException {
        return run(context, source, null, ServerCommandMirror.NOOP);
    }

    private Run run(MinecraftContext context, String source, Path packRoot) throws IOException {
        return run(context, source, packRoot, ServerCommandMirror.NOOP);
    }

    private Run run(MinecraftContext context, String source, Path packRoot, ServerCommandMirror mirror)
            throws IOException {
        Path directory = Files.createTempDirectory(tempDir, "execute-in-");
        Path main = directory.resolve("main.mcfunction");
        Files.writeString(main, source, StandardCharsets.UTF_8);
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, main, packRoot, recorder,
                SimulationOptions.defaults(), mirror);
        CommandResult result = simulator.run();
        return new Run(context, simulator, recorder, result);
    }

    private static ReferencedBlock stone(String dimension, int x, int y, int z) {
        return block(dimension, x, y, z, "minecraft:stone");
    }

    private static ReferencedBlock block(String dimension, int x, int y, int z, String type) {
        return new ReferencedBlock(dimension, x, y, z, type, null, Map.of(),
                ReferencedBlock.BlockEntityState.UNKNOWN, null);
    }

    private static NbtCompound entity(String snbt) {
        return (NbtCompound) SnbtParser.parse(snbt);
    }

    private static void collectTraceLabels(ExecuteTrace trace, List<String> labels) {
        labels.add(trace.label());
        for (ExecuteTrace child : trace.children()) {
            collectTraceLabels(child, labels);
        }
    }

    private static void assertBlockCondition(Run run, boolean expected) {
        assertFalse(run.recorder().results.isEmpty(), "应执行到 if block");
        assertEquals(expected, run.recorder().results.getFirst().success(),
                run.recorder().errors.toString());
        assertEquals(expected ? 1 : 0, run.recorder().results.getFirst().result());
    }

    @Test
    void inScalesXAndZByCoordinateScaleAndKeepsY() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.putBlock(stone("minecraft:the_nether", 10, 70, -20));

        Run run = run(context, "execute positioned 80.0 70.5 -160.0 in the_nether if block ~ ~ ~ minecraft:stone\n");

        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());
        assertBlockCondition(run, true);
    }

    @Test
    void inScalesBetweenAllVanillaDimensionTypes() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.putBlock(stone("minecraft:overworld", 64, 64, -64));
        context.putBlock(stone("minecraft:overworld", 80, 64, -160));
        context.putBlock(stone("minecraft:the_end", 64, 64, -64));
        context.putBlock(stone("minecraft:the_end", 80, 64, -160));
        context.putBlock(stone("minecraft:the_nether", 10, 64, -20));

        // 下界(scale=8) → 主世界(scale=1)：x/z ×8
        assertBlockCondition(run(context,
                "execute in the_nether positioned 8.0 64.0 -8.0 in overworld if block ~ ~ ~ minecraft:stone\n"), true);
        // 下界(8) → 末地(1)：x/z ×8
        assertBlockCondition(run(context,
                "execute in the_nether positioned 8.0 64.0 -8.0 in the_end if block ~ ~ ~ minecraft:stone\n"), true);
        // 末地(1) → 下界(8)：x/z ÷8
        assertBlockCondition(run(context,
                "execute in the_end positioned 80.0 64.0 -160.0 in the_nether if block ~ ~ ~ minecraft:stone\n"), true);
        // 主世界(1) → 末地(1)：坐标不变
        assertBlockCondition(run(context,
                "execute positioned 80.0 64.0 -160.0 in the_end if block ~ ~ ~ minecraft:stone\n"), true);
        // 主世界 → 下界 → 主世界：往返后恢复原坐标
        assertBlockCondition(run(context,
                "execute positioned 80.0 64.0 -160.0 in the_nether in overworld if block ~ ~ ~ minecraft:stone\n"), true);
    }

    @Test
    void inRejectsUnknownDimensionWithoutRunningInnerCommand() throws IOException {
        Run run = run(new MinecraftContext(), "execute in minecraft:nope run say hi\n");

        assertEquals(1, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertTrue(run.recorder().errors.stream().anyMatch(error -> error.contains("nope")),
                run.recorder().errors.toString());
        assertTrue(run.recorder().says.isEmpty());
    }

    @Test
    void inRequiresAResourceIdAndRejectsTags() {
        assertThrows(FunctionParseException.class,
                () -> run(new MinecraftContext(), "execute in #minecraft:overworld run say hi\n"));
        assertThrows(FunctionParseException.class,
                () -> run(new MinecraftContext(), "execute in run say hi\n"));
    }

    @Test
    void inTokenRemainsUsableAsIdentifierInOtherArguments() throws IOException {
        Run run = run(new MinecraftContext(), "data modify storage t:d in set value 1\n");

        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());
        NbtCompound root = (NbtCompound) run.context().storage().findRoot("t:d");
        assertEquals("1", root.require("in").toSnbt());
    }

    @Test
    void inUsesDatapackDimensionTypeCoordinateScale() throws IOException {
        Path pack = tempDir.resolve("pack");
        write(pack, "data/demo/dimension_type/custom_type.json", """
                {"coordinate_scale": 2.5}
                """);
        write(pack, "data/demo/dimension/custom.json", """
                {"type":"demo:custom_type","generator":{"type":"minecraft:debug"}}
                """);
        MinecraftContext context = new MinecraftContext();
        context.putBlock(stone("demo:custom", 32, 64, -16));

        Run run = run(context,
                "execute positioned 80.0 64.0 -40.0 in demo:custom if block ~ ~ ~ minecraft:stone\n", pack);

        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());
        assertBlockCondition(run, true);
        assertEquals(2.5, run.context().dimension("demo:custom").coordinateScale());
    }

    @Test
    void inIsIncludedInMirroredServerCommand() throws IOException {
        List<String> mirrored = new ArrayList<>();
        run(new MinecraftContext(), "execute in the_nether run say hi\n", null, mirrored::add);
        assertEquals(List.of("execute in minecraft:the_nether run say hi"), mirrored);

        MinecraftContext withPlayer = new MinecraftContext();
        withPlayer.entities(List.of(entity(
                "{id:\"minecraft:player\",Pos:[80.0d,64.0d,-160.0d],UUID:[I;1,2,3,4]}")));
        mirrored.clear();
        run(withPlayer,
                "execute positioned 80.0 64.0 -160.0 in the_nether run say hi\n", null, mirrored::add);
        assertEquals(List.of(
                "execute as 00000001-0000-0002-0000-000300000004 in minecraft:the_nether"
                        + " positioned 10 64 -20 run say hi"), mirrored);
    }

    @Test
    void inPreservesInnerResultAndExecuteStore() throws IOException {
        MinecraftContext context = new MinecraftContext();
        Run run = run(context,
                "execute store result storage t:r value int 1 in minecraft:the_nether run say hi\n");

        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());
        assertTrue(run.recorder().results.getFirst().success());
        assertEquals(1, run.recorder().results.getFirst().result());
        assertTrue(run.recorder().says.getFirst().endsWith("hi"));
        NbtCompound root = (NbtCompound) context.storage().findRoot("t:r");
        assertEquals("1", root.require("value").toSnbt());
    }

    @Test
    void inTraceAndStepPredictionUseTargetDimensionAndScaledPosition() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.putBlock(stone("minecraft:the_nether", 10, 64, -20));
        context.putBlock(block("minecraft:the_end", 80, 64, -160, "minecraft:dirt"));
        Run run = run(context,
                "execute positioned 80.0 64.0 -160.0 in the_nether if block ~ ~ ~ minecraft:stone\n");

        List<String> labels = new ArrayList<>();
        for (ExecuteTrace trace : run.recorder().executeTraces.getFirst()) {
            collectTraceLabels(trace, labels);
        }
        assertTrue(labels.contains("in 子命令：minecraft:the_nether，坐标缩放 0.125"), labels.toString());

        Function<String, List<String>> tagResolver = tag -> List.of();
        Function<String, NbtTag> predicateResolver = id -> null;
        String command = "execute positioned 80.0 64.0 -160.0 in the_nether"
                + " if block ~ ~ ~ minecraft:stone run function demo:foo";
        assertTrue(CommandInvocationPredictor.willInvokeFunction(command,
                context.storage(), context.scoreboard(), List.of(), TargetSelector.Source.ORIGIN,
                tagResolver, context.blocks(), tagResolver, predicateResolver,
                context.teams(), context.dimensions()));

        var preview = CommandInvocationPredictor.preview(command,
                context.storage(), context.scoreboard(), List.of(), TargetSelector.Source.ORIGIN,
                tagResolver, context.blocks(), tagResolver, predicateResolver,
                context.teams(), context.dimensions());
        assertTrue(preview.invokesFunction());
        List<String> previewLabels = new ArrayList<>();
        for (ExecuteTrace trace : preview.traces()) {
            collectTraceLabels(trace, previewLabels);
        }
        assertTrue(previewLabels.contains("in 子命令：minecraft:the_nether，坐标缩放 0.125"),
                previewLabels.toString());
        assertTrue(previewLabels.contains("执行维度：minecraft:the_nether"), previewLabels.toString());
        assertTrue(previewLabels.contains("方块位置：10 64 -20"), previewLabels.toString());

        String wrongDimension = "execute positioned 80.0 64.0 -160.0 in the_end"
                + " if block ~ ~ ~ minecraft:stone run function demo:foo";
        assertFalse(CommandInvocationPredictor.willInvokeFunction(wrongDimension,
                context.storage(), context.scoreboard(), List.of(), TargetSelector.Source.ORIGIN,
                tagResolver, context.blocks(), tagResolver, predicateResolver,
                context.teams(), context.dimensions()));
    }

    private static void write(Path pack, String relative, String content) throws IOException {
        Path file = pack.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }
}
