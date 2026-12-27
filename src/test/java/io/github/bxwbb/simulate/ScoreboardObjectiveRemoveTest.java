package io.github.bxwbb.simulate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScoreboardObjectiveRemoveTest {
    @TempDir
    Path tempDir;

    private static final class Recorder implements SimulationListener {
        final List<CommandResult> results = new ArrayList<>();
        final List<String> errors = new ArrayList<>();

        @Override
        public void afterCommand(CommandCall call, CommandResult result) {
            results.add(result);
            if (result.error() != null) {
                errors.add(result.error());
            }
        }
    }

    private record Run(MinecraftContext context, FunctionSimulator simulator, Recorder recorder) {
    }

    private static final class FakeServer implements ServerCommandMirror {
        final List<String> executed = new ArrayList<>();
        final List<String> mirrored = new ArrayList<>();
        final List<Boolean> objectivePresentAtExecute = new ArrayList<>();
        private final BooleanSupplier objectivePresent;

        FakeServer(BooleanSupplier objectivePresent) {
            this.objectivePresent = objectivePresent;
        }

        @Override
        public void mirror(String command) {
            mirrored.add(command);
        }

        @Override
        public Optional<List<String>> execute(String command) {
            executed.add(command);
            if (objectivePresent != null) {
                objectivePresentAtExecute.add(objectivePresent.getAsBoolean());
            }
            return Optional.of(List.of());
        }
    }

    private Run run(MinecraftContext context, String source, ServerCommandMirror mirror) throws IOException {
        Path file = Files.createTempFile(tempDir, "objective-remove-", ".mcfunction");
        Files.writeString(file, source, StandardCharsets.UTF_8);
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults(), mirror);
        simulator.run();
        return new Run(context, simulator, recorder);
    }

    private Run run(MinecraftContext context, String source) throws IOException {
        return run(context, source, ServerCommandMirror.NOOP);
    }

    @Test
    void objectiveRemoveRunsOnServerBeforeDeletingLocalObjectiveScoresAndDisplayName() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.scoreboard().addObjective("pts", "dummy", "{\"text\":\"Points\"}");
        context.scoreboard().set("Alice", "pts", 10);
        FakeServer server = new FakeServer(() -> context.scoreboard().hasObjective("pts"));

        Run run = run(context, "scoreboard objectives remove pts\n", server);

        assertEquals(List.of("scoreboard objectives remove pts"), server.executed);
        assertEquals(List.of(true), server.objectivePresentAtExecute,
                "完整命令应先到达服务端，之后才删除本地计分项");
        assertEquals(List.of(), server.mirrored, "已同步执行的命令不应再经通用镜像重复发送");
        assertEquals(List.of(), run.recorder().errors);
        assertTrue(run.recorder().results.getFirst().success());
        assertEquals(1, run.recorder().results.getFirst().result());
        assertFalse(context.scoreboard().hasObjective("pts"));
        assertNull(context.scoreboard().get("Alice", "pts"));
        assertNull(context.scoreboard().displayName("pts"));
    }

    @Test
    void objectiveRemoveStillSendsCommandWhenLocalObjectiveDoesNotExistAndChangesNothing() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.scoreboard().addObjective("keep", "dummy");
        FakeServer server = new FakeServer(() -> context.scoreboard().hasObjective("missing"));

        Run run = run(context, "scoreboard objectives remove missing\n", server);

        assertEquals(List.of("scoreboard objectives remove missing"), server.executed);
        assertEquals(List.of(false), server.objectivePresentAtExecute);
        assertEquals(List.of(), server.mirrored);
        assertEquals(List.of(), run.recorder().errors);
        assertFalse(run.recorder().results.getFirst().success());
        assertEquals(0, run.recorder().results.getFirst().result());
        assertTrue(context.scoreboard().hasObjective("keep"));
        assertFalse(context.scoreboard().hasObjective("missing"));
    }

    @Test
    void objectiveRemoveFallsBackToLocalMutationWithoutSynchronousServerChannel() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.scoreboard().addObjective("pts", "dummy");

        Run run = run(context, """
                scoreboard objectives remove pts
                scoreboard objectives remove missing
                """);

        assertEquals(List.of(), run.recorder().errors);
        assertTrue(run.recorder().results.get(0).success());
        assertEquals(1, run.recorder().results.get(0).result());
        assertFalse(run.recorder().results.get(1).success());
        assertEquals(0, run.recorder().results.get(1).result());
        assertFalse(context.scoreboard().hasObjective("pts"));
    }
}
