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
        return run(new MinecraftContext(), source);
    }

    private Run run(MinecraftContext context, String source) throws IOException {
        Path file = Files.createTempFile(tempDir, "objective-", ".mcfunction");
        Files.writeString(file, source, StandardCharsets.UTF_8);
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

    @Test
    void playersSetAppliesAllSelectedTargetsAndAcceptsQualifiedObjectiveName() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                (io.github.bxwbb.storage.NbtCompound) io.github.bxwbb.parser.SnbtParser.parse(
                        "{id:\"minecraft:player\",CustomName:\"Alice\",UUID:[I;1,0,0,0]}"),
                (io.github.bxwbb.storage.NbtCompound) io.github.bxwbb.parser.SnbtParser.parse(
                        "{id:\"minecraft:player\",CustomName:\"Bob\",UUID:[I;2,0,0,0]}"),
                (io.github.bxwbb.storage.NbtCompound) io.github.bxwbb.parser.SnbtParser.parse(
                        "{id:\"minecraft:pig\",UUID:[I;3,0,0,0]}")));
        Run run = run(context, """
                scoreboard objectives add points dummy
                scoreboard objectives add vmr.run dummy
                scoreboard players set @a points 7
                scoreboard players set @e[type=pig] vmr.run -12
                scoreboard players set Alex points 3
                """);
        assertEquals(List.of(), run.recorder().errors);
        Scoreboard board = run.context().scoreboard();
        for (TargetSelector.Target target : TargetSelector.select("@a", context.entities(),
                TargetSelector.Source.ORIGIN)) {
            assertEquals(7, board.get(FunctionSimulator.scoreHolderKey(target), "points"),
                    "players set @a 应设置所有匹配玩家，而不是只允许一个目标");
        }
        for (TargetSelector.Target target : TargetSelector.select("@e[type=pig]", context.entities(),
                TargetSelector.Source.ORIGIN)) {
            assertEquals(-12, board.get(FunctionSimulator.scoreHolderKey(target), "vmr.run"));
        }
        assertEquals(3, board.get("Alex", "points"));
        for (int i = 2; i <= 4; i++) {
            assertTrue(run.recorder().results.get(i).success());
            assertEquals(1, run.recorder().results.get(i).result());
        }
    }

    @Test
    void playersSetRejectsOutOfRangeScoreAndMissingObjective() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of((io.github.bxwbb.storage.NbtCompound) io.github.bxwbb.parser.SnbtParser.parse(
                "{id:\"minecraft:player\",UUID:[I;1,0,0,0]}")));
        Run run = run(context, """
                scoreboard objectives add points dummy
                scoreboard players set @a points 2147483648
                scoreboard players set @a missing 1
                """);
        assertEquals(2, run.recorder().errors.size(), run.recorder().errors.toString());
        assertTrue(run.recorder().errors.get(0).contains("32 位整数"), run.recorder().errors.get(0));
        assertTrue(run.recorder().errors.get(1).contains("不存在"), run.recorder().errors.get(1));
    }

    @Test
    void pluralTargetsSupportWildcardWhileSingularGetRejectsIt() throws IOException {
        Run run = run("""
                scoreboard objectives add points dummy
                scoreboard players set Alex points 1
                scoreboard players set Bob points 2
                scoreboard players set * points 5
                scoreboard players set Carol points 0
                scoreboard players add * points 3
                scoreboard players remove * points 2
                scoreboard players get * points
                scoreboard players operation * points += Alex points
                """);
        Scoreboard board = run.context().scoreboard();
        assertEquals(6, board.get("Alex", "points"));
        assertEquals(6, board.get("Bob", "points"));
        assertEquals(1, board.get("Carol", "points"));
        assertEquals(2, run.recorder().errors.size(), run.recorder().errors.toString());
        assertTrue(run.recorder().errors.get(0).contains("* 无效"), run.recorder().errors.get(0));
        assertTrue(run.recorder().errors.get(1).contains("* 无效"), run.recorder().errors.get(1));
    }

    @Test
    void hashPrefixedFakePlayersWorkInScoreboardAndExecuteScoreConditions() throws IOException {
        Run run = run("""
                #leafdecay_hook
                scoreboard objectives add points dummy
                scoreboard players set #leafdecay_hook points 5
                execute if score #leafdecay_hook points matches 5 run scoreboard players add #leafdecay_hook points 2
                execute store result score #stored points run scoreboard players get #leafdecay_hook points
                """);
        assertEquals(List.of(), run.recorder().errors, run.recorder().errors.toString());
        Scoreboard board = run.context().scoreboard();
        assertEquals(7, board.get("#leafdecay_hook", "points"));
        assertEquals(7, board.get("#stored", "points"));
    }
}
