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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScoreboardObjectiveAddTest {
    @TempDir
    Path tempDir;

    private static final class Recorder implements SimulationListener {
        final List<String> errors = new ArrayList<>();
        final List<CommandResult> results = new ArrayList<>();
        @Override public void afterCommand(CommandCall call, CommandResult result) {
            results.add(result);
            if (result.error() != null) errors.add(result.error());
        }
    }

    private Run run(String source) throws IOException {
        Path file = Files.createTempFile(tempDir, "objective-", ".mcfunction");
        Files.writeString(file, source, StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults());
        simulator.run();
        return new Run(context, simulator, recorder);
    }

    private record Run(MinecraftContext context, FunctionSimulator simulator, Recorder recorder) {
    }

    @Test
    void objectiveAddAcceptsFullNameCharsetCriteriaAndDisplayName() throws IOException {
        Run run = run("""
                scoreboard objectives add foo dummy
                scoreboard objectives add 012 dummy
                scoreboard objectives add foo-bar dummy
                scoreboard objectives add foo_bar dummy
                scoreboard objectives add foo.bar dummy
                scoreboard objectives add .hidden dummy
                scoreboard objectives add stat1 minecraft.mined:minecraft.oak_log
                scoreboard objectives add stat2 minecraft.killed_by:minecraft.zombie
                scoreboard objectives add team1 teamkill.red
                scoreboard objectives add team2 killedByTeam.dark_blue
                scoreboard objectives add heart health {"text":"❤ Health","color":"#FF0000"}
                """);
        assertEquals(List.of(), run.recorder().errors);
        assertEquals(0, run.simulator().getFailedCommandCount());
        Scoreboard board = run.context().scoreboard();
        for (String name : List.of("foo", "012", "foo-bar", "foo_bar", "foo.bar", ".hidden")) {
            assertEquals("dummy", board.criteria(name), name);
        }
        assertEquals("minecraft.mined:minecraft.oak_log", board.criteria("stat1"));
        assertEquals("minecraft.killed_by:minecraft.zombie", board.criteria("stat2"));
        assertEquals("teamkill.red", board.criteria("team1"));
        assertEquals("killedByTeam.dark_blue", board.criteria("team2"));
        assertEquals("health", board.criteria("heart"));
        assertTrue(board.displayName("heart").contains("\"text\":\"❤ Health\""),
                board.displayName("heart"));
        assertNull(board.displayName("foo"));

        Path saved = tempDir.resolve("objectives-context.json");
        GameContextFiles.save(saved, run.context().snapshot());
        Scoreboard loaded = GameContextFiles.load(saved).scoreboard();
        assertEquals("health", loaded.criteria("heart"));
        assertEquals(board.displayName("heart"), loaded.displayName("heart"));
        assertEquals("minecraft.mined:minecraft.oak_log", loaded.criteria("stat1"));
    }

    @Test
    void objectiveAddRejectsInvalidNamesCriteriaAndDuplicateObjectives() throws IOException {
        Run run = run("""
                scoreboard objectives add bad:name dummy
                scoreboard objectives add badcrit not_a_criteria
                scoreboard objectives add badteam teamkill.orange
                scoreboard objectives add dup dummy
                scoreboard objectives add dup dummy
                """);
        assertEquals(4, run.recorder().errors.size(), run.recorder().errors.toString());
        assertEquals(4, run.simulator().getFailedCommandCount());
        assertTrue(run.recorder().errors.get(0).contains("记分项名称"), run.recorder().errors.get(0));
        assertTrue(run.recorder().errors.get(1).contains("准则"), run.recorder().errors.get(1));
        assertTrue(run.recorder().errors.get(2).contains("准则"), run.recorder().errors.get(2));
        assertTrue(run.recorder().errors.get(3).contains("已存在"), run.recorder().errors.get(3));
    }
}
