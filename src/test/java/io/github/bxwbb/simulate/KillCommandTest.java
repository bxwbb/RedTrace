package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KillCommandTest {
    @TempDir
    Path tempDir;

    private static final String PLAYER =
            "{id:\"minecraft:player\",Pos:[0.0d,64.0d,0.0d],UUID:[I;1,2,3,4]}";
    private static final String PIG =
            "{id:\"minecraft:pig\",Pos:[1.0d,64.0d,0.0d],UUID:[I;5,6,7,8]}";
    private static final String PIG2 =
            "{id:\"minecraft:pig\",Pos:[2.0d,64.0d,0.0d],UUID:[I;9,10,11,12]}";
    private static final String NAMED_COW =
            "{id:\"minecraft:cow\",Pos:[3.0d,64.0d,0.0d],UUID:[I;13,14,15,16],CustomName:\"Big Bob\"}";

    private static final class Recorder implements SimulationListener {
        final List<CommandResult> results = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();

        @Override
        public void afterCommand(CommandCall call, CommandResult result) {
            results.add(result);
            if (result.error() != null) {
                errors.add(result.error());
            }
        }

        @Override
        public void onWarning(String message, SourceLocation location) {
            warnings.add(message);
        }
    }

    private record Run(MinecraftContext context, FunctionSimulator simulator, Recorder recorder,
                       CommandResult result) {
    }

    private Run run(MinecraftContext context, String source) throws IOException {
        return run(context, source, ServerCommandMirror.NOOP);
    }

    private Run run(MinecraftContext context, String source, ServerCommandMirror mirror) throws IOException {
        Path directory = Files.createTempDirectory(tempDir, "kill-");
        Path main = directory.resolve("main.mcfunction");
        Files.writeString(main, source, StandardCharsets.UTF_8);
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, main, null, recorder,
                SimulationOptions.defaults(), mirror);
        CommandResult result = simulator.run();
        return new Run(context, simulator, recorder, result);
    }

    private static MinecraftContext context(String... entities) {
        MinecraftContext context = new MinecraftContext();
        List<NbtCompound> list = new ArrayList<>();
        for (String snbt : entities) {
            list.add((NbtCompound) SnbtParser.parse(snbt));
        }
        context.entities(list);
        return context;
    }

    private static List<String> entityTypes(MinecraftContext context) {
        List<String> types = new ArrayList<>();
        for (NbtCompound entity : context.entities()) {
            if (entity.get("id") instanceof NbtString id) {
                types.add(id.value());
            }
        }
        return types;
    }

    private static boolean hasUuid(MinecraftContext context, String uuidArraySnbt) {
        for (NbtCompound entity : context.entities()) {
            if (entity.get("UUID") != null && entity.get("UUID").toSnbt().equals(uuidArraySnbt)) {
                return true;
            }
        }
        return false;
    }

    @Test
    void killRemovesSelectedEntitiesAndReturnsKilledCount() throws IOException {
        MinecraftContext context = context(PLAYER, PIG, PIG2, NAMED_COW);

        Run run = run(context, """
                execute store result storage t:o first int 1 run kill @e[type=pig]
                execute store result storage t:o second int 1 run kill @e[type=pig]
                """);

        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());
        NbtCompound out = (NbtCompound) context.storage().findRoot("t:o");
        assertEquals("2", out.require("first").toSnbt());
        assertEquals("0", out.require("second").toSnbt());
        assertEquals(List.of("minecraft:player", "minecraft:cow"), entityTypes(context));
        assertTrue(run.recorder().warnings.stream()
                        .anyMatch(warning -> warning.contains("没有找到匹配目标选择器的实体")),
                run.recorder().warnings.toString());
    }

    @Test
    void killWithoutTargetUsesExecutorAndFailsWithoutOne() throws IOException {
        MinecraftContext withPlayer = context(PLAYER, PIG);
        Run first = run(withPlayer, "kill\n");
        assertTrue(first.recorder().results.getFirst().success());
        assertEquals(1, first.recorder().results.getFirst().result());
        assertEquals(List.of("minecraft:pig"), entityTypes(withPlayer));

        MinecraftContext noPlayer = context(PIG);
        Run direct = run(noPlayer, "kill\n");
        assertFalse(direct.recorder().results.getFirst().success());
        assertEquals(0, direct.recorder().results.getFirst().result());
        assertTrue(direct.recorder().errors.isEmpty(), direct.recorder().errors.toString());

        Run stored = run(noPlayer, "execute store result storage t:o value int 1 run kill\n");
        assertTrue(stored.recorder().errors.isEmpty(), stored.recorder().errors.toString());
        NbtCompound out = (NbtCompound) noPlayer.storage().findRoot("t:o");
        assertEquals("0", out.require("value").toSnbt());
        assertEquals(List.of("minecraft:pig"), entityTypes(noPlayer));
    }

    @Test
    void killResolvesUuidAndQuotedNameTargets() throws IOException {
        MinecraftContext context = context(PLAYER, PIG, NAMED_COW);

        Run run = run(context, """
                execute store result storage t:o byUuid int 1 run kill 00000005-0000-0006-0000-000700000008
                execute store result storage t:o byName int 1 run kill "Big Bob"
                """);

        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());
        NbtCompound out = (NbtCompound) context.storage().findRoot("t:o");
        assertEquals("1", out.require("byUuid").toSnbt());
        assertEquals("1", out.require("byName").toSnbt());
        assertEquals(List.of("minecraft:player"), entityTypes(context));
        assertFalse(hasUuid(context, "[I;5,6,7,8]"));
        assertFalse(hasUuid(context, "[I;13,14,15,16]"));
    }

    @Test
    void killKeepsExecutorIndexInSyncAfterLowerIndexRemoval() throws IOException {
        MinecraftContext context = context(PIG, PLAYER, NAMED_COW);

        Run run = run(context, "kill @e[type=pig]\nkill\n");

        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());
        assertEquals(2, run.recorder().results.size());
        assertTrue(run.recorder().results.get(0).success());
        assertEquals(1, run.recorder().results.get(0).result());
        assertTrue(run.recorder().results.get(1).success(), "玩家执行者下标应随实体移除而前移");
        assertEquals(1, run.recorder().results.get(1).result());
        assertEquals(List.of("minecraft:cow"), entityTypes(context));
    }

    @Test
    void killInsideExecuteAsRebindsEachBranchAfterRemoval() throws IOException {
        MinecraftContext context = context(PLAYER, PIG, PIG2, NAMED_COW);
        List<String> mirrored = new ArrayList<>();

        Run run = run(context, "execute as @e[type=pig] run kill\n", mirrored::add);

        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());
        assertEquals(List.of("minecraft:player", "minecraft:cow"), entityTypes(context));
        assertEquals(List.of(
                "execute as 00000005-0000-0006-0000-000700000008 run kill",
                "execute as 00000009-0000-000a-0000-000b0000000c run kill"), mirrored);
    }

    @Test
    void killMirrorsTopLevelDefaultAndExecuteContextTargets() throws IOException {
        List<String> mirrored = new ArrayList<>();
        run(context(PLAYER, PIG), "kill\n", mirrored::add);
        assertEquals(List.of(
                "execute as 00000001-0000-0002-0000-000300000004 run kill"), mirrored);

        mirrored.clear();
        run(context(PLAYER, PIG), "execute as @e[type=pig] run kill @s\n", mirrored::add);
        assertEquals(List.of(
                "execute as 00000005-0000-0006-0000-000700000008 run kill @s"), mirrored);
    }

    @Test
    void killRejectsExtraArguments() throws IOException {
        MinecraftContext context = context(PLAYER, PIG);

        Run run = run(context, "kill @e[type=pig] extra\n");

        assertEquals(1, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertFalse(run.recorder().results.getFirst().success());
        assertEquals(List.of("minecraft:player", "minecraft:pig"), entityTypes(context));
    }
}
