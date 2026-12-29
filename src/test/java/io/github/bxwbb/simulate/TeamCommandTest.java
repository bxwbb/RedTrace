package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeamCommandTest {
    @TempDir
    Path tempDir;

    private static final class Recorder implements SimulationListener {
        final List<String> says = new ArrayList<>();
        final List<CommandResult> results = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
        final List<String> data = new ArrayList<>();

        @Override
        public void afterCommand(CommandCall call, CommandResult result) {
            results.add(result);
            if (result.error() != null) {
                errors.add(result.error());
            }
        }

        @Override
        public void onSay(String message, SourceLocation location) {
            says.add(message);
        }

        @Override
        public void onData(String path, NbtTag value, SourceLocation location) {
            data.add(path + "=" + value.toSnbt());
        }
    }

    private record Run(MinecraftContext context, FunctionSimulator simulator, Recorder recorder) {
    }

    private Run run(String source) throws IOException {
        return run(new MinecraftContext(), source);
    }

    private Run run(MinecraftContext context, String source) throws IOException {
        Path file = Files.createTempFile(tempDir, "team-", ".mcfunction");
        Files.writeString(file, source);
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(
                context, file, null, recorder, SimulationOptions.defaults());
        simulator.run();
        return new Run(context, simulator, recorder);
    }

    private static NbtCompound entity(String snbt) {
        return (NbtCompound) SnbtParser.parse(snbt);
    }

    @Test
    void teamCommandsManageMembersSettingsResultsAndSelectorFiltering() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:player\",Tags:[\"a\"],UUID:[I;1,2,3,4]}"),
                entity("{id:\"minecraft:pig\",Tags:[\"a\"],UUID:[I;5,6,7,8]}"),
                entity("{id:\"minecraft:cow\",Tags:[\"b\"],UUID:[I;9,10,11,12]}")));
        Run run = run(context, """
                execute store result storage t:o addRed int 1 run team add red
                execute store result storage t:o addBlue int 1 run team add blue {"text":"Blue Team","color":"blue"}
                execute store result storage t:o addGreen int 1 run team add green
                execute store result storage t:o joinA int 1 run team join red @e[tag=a]
                execute store result storage t:o joinPigAgain int 1 run team join red @e[type=pig,limit=1]
                execute store result storage t:o joinCow int 1 run team join blue @e[type=cow,limit=1]
                execute store result storage t:o joinSelf int 1 run team join red
                execute store result storage t:o joinAlice int 1 run team join red Alice
                execute store result storage t:o modResult int 1 run team modify red friendlyFire false
                team modify red color dark_red
                team modify red seeFriendlyInvisibles false
                team modify red nametagVisibility hideForOtherTeams
                team modify red deathMessageVisibility never
                team modify red collisionRule pushOtherTeams
                team modify red prefix {"text":"[R]","color":"red"}
                team modify red suffix {"text":"!"}
                team modify red displayName {"text":"Red Team","color":"red"}
                execute store result storage t:o leavePig int 1 run team leave @e[type=pig,limit=1]
                execute store result storage t:o leavePigAgain int 1 run team leave @e[type=pig,limit=1]
                execute store result storage t:o emptyGreen int 1 run team empty green
                execute store result storage t:o removeBlue int 1 run team remove blue
                execute store result storage t:o listAll int 1 run team list
                execute store result storage t:o listRed int 1 run team list red
                execute store result storage t:o selectRed int 1 if entity @e[team=red]
                execute store result storage t:o selectNotRed int 1 if entity @e[team=!red]
                execute store result storage t:o selectBlue int 1 if entity @e[team=blue]
                """);

        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        NbtCompound out = context.storage().root("t:o");
        assertEquals("1", out.require("addRed").toSnbt());
        assertEquals("2", out.require("addBlue").toSnbt());
        assertEquals("3", out.require("addGreen").toSnbt());
        assertEquals("2", out.require("joinA").toSnbt());
        assertEquals("1", out.require("joinPigAgain").toSnbt());
        assertEquals("1", out.require("joinCow").toSnbt());
        assertEquals("1", out.require("joinSelf").toSnbt());
        assertEquals("1", out.require("joinAlice").toSnbt());
        assertEquals("0", out.require("modResult").toSnbt());
        assertEquals("1", out.require("leavePig").toSnbt());
        assertEquals("0", out.require("leavePigAgain").toSnbt());
        assertEquals("0", out.require("emptyGreen").toSnbt());
        assertEquals("2", out.require("removeBlue").toSnbt());
        assertEquals("2", out.require("listAll").toSnbt());
        assertEquals("2", out.require("listRed").toSnbt());
        assertEquals("1", out.require("selectRed").toSnbt());
        assertEquals("2", out.require("selectNotRed").toSnbt());
        assertEquals("0", out.require("selectBlue").toSnbt());

        Teams teams = context.teams();
        assertEquals(List.of("red", "green"), teams.names());
        Team red = teams.find("red");
        assertNotNull(red);
        assertEquals("{\"text\":\"Red Team\",\"color\":\"red\"}", red.displayName());
        assertEquals("dark_red", red.color());
        assertFalse(red.friendlyFire());
        assertFalse(red.seeFriendlyInvisibles());
        assertEquals("hideForOtherTeams", red.nametagVisibility());
        assertEquals("never", red.deathMessageVisibility());
        assertEquals("pushOtherTeams", red.collisionRule());
        assertEquals("{\"text\":\"[R]\",\"color\":\"red\"}", red.prefix());
        assertEquals("{\"text\":\"!\"}", red.suffix());
        assertEquals(List.of("00000001-0000-0002-0000-000300000004", "Alice"), red.members());
        assertNull(teams.teamNameOf("00000005-0000-0006-0000-000700000008"));
        assertNull(teams.teamNameOf("00000009-0000-000a-0000-000b0000000c"));
        assertTrue(run.recorder().data.contains("teams=\"red, green\""),
                run.recorder().data.toString());
        assertTrue(run.recorder().data.contains(
                "team red=\"00000001-0000-0002-0000-000300000004, Alice\""),
                run.recorder().data.toString());
    }

    @Test
    void teamCommandsRejectInvalidNamesMembersAndOptions() throws IOException {
        Run run = run("""
                team add red
                team add red
                team remove missing
                team list missing
                team join missing Alice
                team empty missing
                team modify missing friendlyFire true
                team modify red friendlyFire maybe
                team modify red color orange
                team modify red unknown value
                team leave
                team add
                """);

        assertEquals(11, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertTrue(run.recorder().errors.stream().anyMatch(error -> error.contains("已存在")),
                run.recorder().errors.toString());
        assertTrue(run.recorder().errors.stream().anyMatch(error -> error.contains("不存在")),
                run.recorder().errors.toString());
        assertTrue(run.recorder().errors.stream().anyMatch(error -> error.contains("true 或 false")),
                run.recorder().errors.toString());
        assertTrue(run.recorder().errors.stream().anyMatch(error -> error.contains("颜色")),
                run.recorder().errors.toString());
        assertTrue(run.recorder().errors.stream().anyMatch(error -> error.contains("设置项")),
                run.recorder().errors.toString());
    }

    @Test
    void teamJoinWithoutMembersRequiresAnExecutorEntity() throws IOException {
        Run run = run("team add red\nteam join red\n");

        assertEquals(1, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertTrue(run.recorder().errors.getFirst().contains("执行实体"),
                run.recorder().errors.toString());
        assertTrue(run.context().teams().find("red").members().isEmpty());
    }
}
