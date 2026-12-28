package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExecutePositionedAsTest {
    @TempDir
    Path tempDir;

    private static final class Recorder implements SimulationListener {
        final List<String> says = new ArrayList<>();
        final List<CommandResult> results = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        final List<List<ExecuteTrace>> executeTraces = new ArrayList<>();

        @Override
        public void onFormattedSay(FormattedText message, SourceLocation location) {
            says.add(message.plain());
        }

        @Override
        public void afterCommand(CommandCall call, CommandResult result) {
            results.add(result);
            if (result.error() != null) errors.add(result.error());
        }

        @Override
        public void afterCommand(CommandCall call, CommandResult result, List<ExecuteTrace> traces) {
            afterCommand(call, result);
            executeTraces.add(traces);
        }

        @Override
        public void onWarning(String message, SourceLocation location) {
            warnings.add(message);
        }
    }

    private record Run(MinecraftContext context, FunctionSimulator simulator, Recorder recorder,
                       CommandResult result) {
    }

    private Run run(MinecraftContext context, String source, ServerCommandMirror mirror)
            throws IOException {
        Path file = Files.createTempFile(tempDir, "positioned-as-", ".mcfunction");
        Files.writeString(file, source, StandardCharsets.UTF_8);
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults(), mirror);
        CommandResult result = simulator.run();
        return new Run(context, simulator, recorder, result);
    }

    private static NbtCompound entity(String snbt) {
        return (NbtCompound) SnbtParser.parse(snbt);
    }

    private static String uuid(int a, int b, int c, int d) {
        long most = ((long) a << 32) | (b & 0xffffffffL);
        long least = ((long) c << 32) | (d & 0xffffffffL);
        return new UUID(most, least).toString();
    }

    private static MinecraftContext contextWithTargets() {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}"),
                entity("{id:\"minecraft:pig\",Pos:[10.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}"),
                entity("{id:\"minecraft:pig\",Pos:[-5.0d,0.0d,0.0d],UUID:[I;9,10,11,12]}"),
                entity("{id:\"minecraft:cow\",Pos:[100.0d,0.0d,0.0d],UUID:[I;13,14,15,16]}")));
        return context;
    }

    private static List<String> tags(NbtCompound entity) {
        List<String> result = new ArrayList<>();
        if (entity.get("Tags") instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i) instanceof NbtString value) result.add(value.value());
            }
        }
        return result;
    }

    private static void collectTraceLabels(ExecuteTrace trace, List<String> labels) {
        labels.add(trace.label());
        for (ExecuteTrace child : trace.children()) {
            collectTraceLabels(child, labels);
        }
    }

    @Test
    void positionedAsBranchesAtEachTargetPositionInSelectionOrder() throws IOException {
        MinecraftContext context = contextWithTargets();
        List<String> mirrored = new ArrayList<>();
        Run run = run(context, "execute positioned as @e[type=pig] run say hi\n", mirrored::add);

        assertEquals(List.of(), run.recorder().errors);
        assertEquals(List.of(), run.recorder().warnings);
        assertTrue(run.recorder().results.getFirst().success());
        assertEquals(2, run.recorder().says.size());
        assertEquals(List.of(
                "execute as " + uuid(1, 2, 3, 4) + " positioned 10 0 0 run say hi",
                "execute as " + uuid(1, 2, 3, 4) + " positioned -5 0 0 run say hi"), mirrored);
    }

    @Test
    void positionedAsUsesTheCurrentPositionForSelectionAndKeepsTheExecutor() throws IOException {
        MinecraftContext context = contextWithTargets();
        List<String> mirrored = new ArrayList<>();
        Run run = run(context,
                "execute positioned 10 0 0 positioned as @e[type=pig,distance=..1] run tag @s add here\n",
                mirrored::add);

        assertEquals(List.of(), run.recorder().errors);
        assertEquals(List.of(), run.recorder().warnings);
        assertTrue(run.recorder().results.getFirst().success());
        assertEquals(1, run.recorder().results.getFirst().result());
        assertEquals(List.of("execute as " + uuid(1, 2, 3, 4)
                + " positioned 10 0 0 run tag @s add here"), mirrored,
                "只应选择距离当前执行位置 1 格以内的那只猪，并且 @s 仍是原玩家");
        assertEquals(List.of("here"), tags(context.entities().get(0)));
        assertEquals(List.of(), tags(context.entities().get(1)));
        assertEquals(List.of(), tags(context.entities().get(2)));
    }

    @Test
    void positionedAsWithNoMatchingTargetWarnsAndFailsLikeAt() throws IOException {
        MinecraftContext context = contextWithTargets();
        Run run = run(context,
                "execute positioned as @e[type=minecraft:sheep] run say hi\n",
                ServerCommandMirror.NOOP);

        assertFalse(run.recorder().results.getFirst().success());
        assertEquals(0, run.recorder().results.getFirst().result());
        assertNull(run.recorder().results.getFirst().error());
        assertEquals(List.of(), run.recorder().says);
        assertEquals(List.of("没有找到匹配目标选择器的实体：@e[type=minecraft:sheep]"),
                run.recorder().warnings);
    }

    @Test
    void positionedAsPreviewEvaluatesEveryTargetBranch() {
        MinecraftContext context = contextWithTargets();
        Function<String, List<String>> tagResolver = tag -> List.of();
        String command = "execute positioned as @e[type=pig] run function demo:foo";

        assertTrue(CommandInvocationPredictor.willInvokeFunction(command,
                context.storage(), context.scoreboard(), context.entities(),
                TargetSelector.Source.ORIGIN, tagResolver, List.of(), tagResolver));
        var preview = CommandInvocationPredictor.preview(command,
                context.storage(), context.scoreboard(), context.entities(),
                TargetSelector.Source.ORIGIN, tagResolver, List.of(), tagResolver);
        assertTrue(preview.invokesFunction());
        assertFalse(preview.containsFunctionCondition());
        List<String> labels = new ArrayList<>();
        collectTraceLabels(preview.traces().getFirst(), labels);
        assertTrue(labels.contains("positioned as 子命令：@e[type=pig]，匹配 2 个实体"), labels.toString());
        assertEquals(2, labels.stream().filter(label -> label.equals("run 子命令")).count(),
                labels.toString());

        String noMatch = "execute positioned as @e[type=minecraft:sheep] run function demo:foo";
        assertFalse(CommandInvocationPredictor.willInvokeFunction(noMatch,
                context.storage(), context.scoreboard(), context.entities(),
                TargetSelector.Source.ORIGIN, tagResolver, List.of(), tagResolver));
        assertFalse(CommandInvocationPredictor.preview(noMatch,
                context.storage(), context.scoreboard(), context.entities(),
                TargetSelector.Source.ORIGIN, tagResolver, List.of(), tagResolver).invokesFunction());
    }

    @Test
    void positionedTraceAndPreviewKeepSpacesBetweenCoordinates() throws IOException {
        MinecraftContext context = contextWithTargets();
        Run run = run(context, "execute positioned 8 5 7 run say hi\n", ServerCommandMirror.NOOP);
        List<String> labels = new ArrayList<>();
        for (ExecuteTrace trace : run.recorder().executeTraces.getFirst()) {
            collectTraceLabels(trace, labels);
        }
        assertTrue(labels.contains("positioned 子命令：8 5 7"), labels.toString());
        assertFalse(labels.stream().anyMatch(label -> label.contains("positioned 子命令：857")),
                labels.toString());

        Function<String, List<String>> tagResolver = tag -> List.of();
        String command = "execute positioned 8 5 7 run say hi";
        var preview = CommandInvocationPredictor.preview(command, context.storage(),
                context.scoreboard(), context.entities(), TargetSelector.Source.ORIGIN,
                tagResolver, List.of(), tagResolver);
        List<String> previewLabels = new ArrayList<>();
        for (ExecuteTrace trace : preview.traces()) {
            collectTraceLabels(trace, previewLabels);
        }
        assertTrue(previewLabels.contains("positioned 子命令：8 5 7"), previewLabels.toString());
        assertFalse(previewLabels.stream().anyMatch(label -> label.contains("positioned 子命令：857")),
                previewLabels.toString());
    }
}
