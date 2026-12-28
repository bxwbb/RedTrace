package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtByte;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SummonCommandTest {
    @TempDir
    Path tempDir;

    private static final class Recorder implements SimulationListener {
        final List<CommandResult> results = new ArrayList<>();
        final List<String> errors = new ArrayList<>();

        @Override
        public void afterCommand(CommandCall call, CommandResult result) {
            results.add(result);
            if (result.error() != null) errors.add(result.error());
        }
    }

    private record Run(FunctionSimulator simulator, Recorder recorder) {
    }

    private static final class FakeServer implements ServerCommandMirror {
        final List<String> executed = new ArrayList<>();
        final List<String> mirrored = new ArrayList<>();
        final Map<String, List<String>> responses = new HashMap<>();

        @Override
        public void mirror(String command) {
            mirrored.add(command);
        }

        @Override
        public Optional<List<String>> execute(String command) {
            executed.add(command);
            return Optional.of(responses.getOrDefault(command, List.of()));
        }
    }

    private Run run(MinecraftContext context, String source, ServerCommandMirror mirror) throws IOException {
        Path file = Files.createTempFile(tempDir, "summon-", ".mcfunction");
        Files.writeString(file, source, StandardCharsets.UTF_8);
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults(), mirror);
        simulator.run();
        return new Run(simulator, recorder);
    }

    private static String uuid(int a, int b, int c, int d) {
        long most = ((long) a << 32) | (b & 0xffffffffL);
        long least = ((long) c << 32) | (d & 0xffffffffL);
        return new UUID(most, least).toString();
    }

    private static String entityData(String entityName, String snbt) {
        return entityName + " has the following entity data: " + snbt;
    }

    private static NbtCompound entity(String snbt) {
        return (NbtCompound) SnbtParser.parse(snbt);
    }

    private static UUID uuidOf(Object tag) {
        if (!(tag instanceof io.github.bxwbb.storage.NbtArray array) || array.size() != 4) {
            return null;
        }
        int a = (int) ((io.github.bxwbb.storage.NbtScalar) array.get(0)).asLong();
        int b = (int) ((io.github.bxwbb.storage.NbtScalar) array.get(1)).asLong();
        int c = (int) ((io.github.bxwbb.storage.NbtScalar) array.get(2)).asLong();
        int d = (int) ((io.github.bxwbb.storage.NbtScalar) array.get(3)).asLong();
        return UUID.fromString(uuid(a, b, c, d));
    }

    @Test
    void summonStoresLocallyGeneratedEntityWhenServerExecutionIsUnavailable() throws IOException {
        MinecraftContext context = new MinecraftContext();
        Run run = run(context, "summon acacia_boat 10 64 -3 {CustomName:'\"Probe\"',NoAI:1b}\n",
                ServerCommandMirror.NOOP);

        assertEquals(List.of(), run.recorder().errors);
        assertTrue(run.recorder().results.getFirst().success());
        assertEquals(1, run.recorder().results.getFirst().result());
        assertEquals(1, context.entities().size());
        NbtCompound boat = context.entities().getFirst();
        assertEquals("minecraft:acacia_boat", ((NbtString) boat.get("id")).value());
        assertEquals("[10.0d,64.0d,-3.0d]", boat.get("Pos").toSnbt());
        assertEquals("[0.0d,0.0d,0.0d]", boat.get("Motion").toSnbt());
        assertEquals("[0.0f,0.0f]", boat.get("Rotation").toSnbt());
        assertEquals("\"Probe\"", ((NbtString) boat.get("CustomName")).value());
        assertEquals(new NbtByte((byte) 1), boat.get("NoAI"));
        assertNotNull(boat.get("UUID"));
        assertEquals("[I;", boat.get("UUID").toSnbt().substring(0, 3));
    }

    @Test
    void summonOnServerStoresInitialNbtDirectlyWhenNoNbtWasWritten() throws IOException {
        MinecraftContext context = new MinecraftContext();
        String query = "execute positioned 0.5 100 0.5 summon minecraft:acacia_boat"
                + " run data get entity @s";
        FakeServer server = new FakeServer();
        server.responses.put(query, List.of(entityData("Acacia Boat",
                "{Motion: [0.0d, 0.0d, 0.0d], Pos: [0.5d, 100.0d, 0.5d], "
                        + "UUID: [I; 1, 2, 3, 4], Rotation: [0.0f, 0.0f]}")));

        Run run = run(context, "summon acacia_boat 0.5 100 0.5\n", server);

        assertEquals(List.of(), run.recorder().errors);
        assertEquals(List.of(query), server.executed);
        assertEquals(List.of(), server.mirrored,
                "无 NBT 时不应再发送 data merge 或重复发送原始 summon");
        assertTrue(run.recorder().results.getFirst().success());
        assertEquals(1, run.recorder().results.getFirst().result());
        NbtCompound boat = context.entities().getFirst();
        assertEquals("minecraft:acacia_boat", ((NbtString) boat.get("id")).value());
        assertEquals("[I;1,2,3,4]", boat.get("UUID").toSnbt());
        assertEquals("[0.5d,100.0d,0.5d]", boat.get("Pos").toSnbt());
    }

    @Test
    void summonParsesTheFullEntityFeedbackReturnedByMinecraft263() throws IOException {
        MinecraftContext context = new MinecraftContext();
        String query = "execute positioned 0 100 0 summon minecraft:acacia_boat"
                + " run data get entity @s";
        FakeServer server = new FakeServer();
        server.responses.put(query, List.of("Acacia Boat has the following entity data: "
                + "{Motion: [0.0d, 0.0d, 0.0d], Pos: [0.5d, 100.0d, 0.5d], Fire: 0s, "
                + "Invulnerable: 0b, fall_distance: 0.0d, Air: 300s, OnGround: 0b, "
                + "PortalCooldown: 0, UUID: [I; -2104760003, -258914470, -1570333972, 1409071725], "
                + "Rotation: [0.0f, 0.0f]}"));

        Run run = run(context, "summon minecraft:acacia_boat 0 100 0\n", server);

        assertEquals(List.of(), run.recorder().errors);
        NbtCompound boat = context.entities().getFirst();
        assertEquals("minecraft:acacia_boat", ((NbtString) boat.get("id")).value());
        assertEquals(UUID.fromString(uuid(-2104760003, -258914470, -1570333972, 1409071725)),
                uuidOf(boat.get("UUID")));
        assertEquals("[0.5d,100.0d,0.5d]", boat.get("Pos").toSnbt());
        assertEquals(new NbtByte((byte) 0), boat.get("OnGround"));
        assertEquals("300s", boat.get("Air").toSnbt());
    }

    @Test
    void summonUsesTheExecutionPositionWhenPositionIsOmittedAndResolvesRelativeCoordinates()
            throws IOException {
        MinecraftContext context = new MinecraftContext();
        String omitted = "execute positioned 2 3 4 summon minecraft:acacia_boat"
                + " run data get entity @s";
        String relative = "execute positioned 2 4 2 summon minecraft:acacia_boat"
                + " run data get entity @s";
        FakeServer server = new FakeServer();
        server.responses.put(omitted, List.of(entityData("Acacia Boat",
                "{Pos: [2.5d, 3.0d, 4.5d], UUID: [I; 13, 14, 15, 16], "
                        + "Motion: [0.0d, 0.0d, 0.0d], Rotation: [0.0f, 0.0f]}")));
        server.responses.put(relative, List.of(entityData("Acacia Boat",
                "{Pos: [2.5d, 4.0d, 2.5d], UUID: [I; 17, 18, 19, 20], "
                        + "Motion: [0.0d, 0.0d, 0.0d], Rotation: [0.0f, 0.0f]}")));

        Run run = run(context, """
                execute positioned 2 3 4 run summon acacia_boat
                execute positioned 2 3 4 run summon acacia_boat ~ ~1 ~-2
                """, server);

        assertEquals(List.of(), run.recorder().errors);
        assertEquals(List.of(omitted, relative), server.executed);
        assertEquals(List.of(), server.mirrored);
        assertEquals(2, context.entities().size());
        assertEquals("[2.5d,3.0d,4.5d]", context.entities().get(0).get("Pos").toSnbt());
        assertEquals("[2.5d,4.0d,2.5d]", context.entities().get(1).get("Pos").toSnbt());
    }

    @Test
    void summonWithNbtMergesByUuidThenReadsFinalEntityData() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(entity("{id:\"minecraft:pig\"}")));
        String serverUuid = uuid(1, 2, 3, 4);
        String query = "execute positioned 10 64 -3 summon minecraft:acacia_boat"
                + " run data get entity @s";
        FakeServer server = new FakeServer();
        server.responses.put(query, List.of(entityData("Acacia Boat",
                "{Motion: [0.0d, 0.0d, 0.0d], Pos: [10.0d, 64.0d, -3.0d], "
                        + "UUID: [I; 1, 2, 3, 4], Rotation: [0.0f, 0.0f]}")));
        server.responses.put("data get entity " + serverUuid, List.of(entityData("\"Probe\"",
                "{Motion: [0.0d, 0.0d, 0.0d], CustomName: '\"Probe\"', NoAI: 1b, "
                        + "Pos: [10.0d, 64.0d, -3.0d], UUID: [I; 1, 2, 3, 4], "
                        + "Rotation: [0.0f, 0.0f]}")));

        Run run = run(context,
                "summon minecraft:acacia_boat 10 64 -3 {CustomName:'\"Probe\"',NoAI:1b}\n", server);

        assertEquals(List.of(), run.recorder().errors);
        assertEquals(List.of(query, "data get entity " + serverUuid), server.executed);
        assertEquals(List.of("data merge entity " + serverUuid
                        + " {CustomName:'\"Probe\"',NoAI:1b}"), server.mirrored,
                "有 NBT 时应把原始 SNBT 通过 data merge 应用到刚生成的实体，且不重复发送 summon");
        assertTrue(run.recorder().results.getFirst().success());
        assertEquals(2, context.entities().size(), "新实体应追加而不是替换已有实体");
        NbtCompound boat = context.entities().get(1);
        assertEquals("minecraft:acacia_boat", ((NbtString) boat.get("id")).value());
        assertEquals("[I;1,2,3,4]", boat.get("UUID").toSnbt());
        assertEquals("\"Probe\"", ((NbtString) boat.get("CustomName")).value());
        assertEquals(new NbtByte((byte) 1), boat.get("NoAI"));
    }

    @Test
    void summonTemporarilyForceLoadsAnUnloadedChunkThenReappliesNbt() throws IOException {
        MinecraftContext context = new MinecraftContext();
        String serverUuid = uuid(21, 22, 23, 24);
        String query = "execute positioned 100000 100 100000 summon minecraft:acacia_boat"
                + " run data get entity @s";
        String initial = entityData("Acacia Boat",
                "{Motion: [0.0d, 0.0d, 0.0d], Pos: [100000.5d, 100.0d, 100000.5d], "
                        + "UUID: [I; 21, 22, 23, 24], Rotation: [0.0f, 0.0f]}");
        String finalEntity = entityData("\"Probe\"",
                "{Motion: [0.0d, 0.0d, 0.0d], CustomName: '\"Probe\"', NoAI: 1b, "
                        + "Pos: [100000.5d, 100.0d, 100000.5d], UUID: [I; 21, 22, 23, 24], "
                        + "Rotation: [0.0f, 0.0f]}");
        List<String> executed = new ArrayList<>();
        List<String> mirrored = new ArrayList<>();
        boolean[] forceLoaded = {false};
        ServerCommandMirror server = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
                mirrored.add(command);
            }

            @Override
            public Optional<List<String>> execute(String command) {
                executed.add(command);
                if (command.equals(query)) return Optional.of(List.of(initial));
                if (command.equals("forceload add 100000 100000")) {
                    forceLoaded[0] = true;
                    return Optional.of(List.of(
                            "Marked chunk [6250, 6250] in minecraft:overworld to be force loaded"));
                }
                if (command.equals("forceload query 100000 100000")) {
                    return Optional.of(List.of("Chunk at [6250, 6250] in minecraft:overworld "
                            + "is not marked for force loading"));
                }
                if (command.equals("data get entity " + serverUuid)) {
                    return Optional.of(forceLoaded[0]
                            ? List.of(finalEntity) : List.of("No entity was found"));
                }
                return Optional.of(List.of());
            }
        };

        Run run = run(context, "summon minecraft:acacia_boat 100000 100 100000"
                + " {CustomName:'\"Probe\"',NoAI:1b}\n", server);

        assertEquals(List.of(), run.recorder().errors);
        assertTrue(run.recorder().results.getFirst().success());
        assertEquals(List.of(query, "data get entity " + serverUuid,
                "forceload query 100000 100000", "forceload add 100000 100000",
                "data get entity " + serverUuid, "data get entity " + serverUuid), executed);
        assertEquals(List.of(
                "data merge entity " + serverUuid + " {CustomName:'\"Probe\"',NoAI:1b}",
                "data merge entity " + serverUuid + " {CustomName:'\"Probe\"',NoAI:1b}",
                "forceload remove 100000 100000"), mirrored);
        NbtCompound boat = context.entities().getFirst();
        assertEquals("minecraft:acacia_boat", ((NbtString) boat.get("id")).value());
        assertEquals("\"Probe\"", ((NbtString) boat.get("CustomName")).value());
        assertEquals(new NbtByte((byte) 1), boat.get("NoAI"));
    }

    @Test
    void summonDoesNotRemoveAChunkThatWasAlreadyForceLoaded() throws IOException {
        MinecraftContext context = new MinecraftContext();
        String serverUuid = uuid(25, 26, 27, 28);
        String query = "execute positioned 100000 100 100000 summon minecraft:acacia_boat"
                + " run data get entity @s";
        List<String> executed = new ArrayList<>();
        List<String> mirrored = new ArrayList<>();
        ServerCommandMirror server = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
                mirrored.add(command);
            }

            @Override
            public Optional<List<String>> execute(String command) {
                executed.add(command);
                if (command.equals(query)) {
                    return Optional.of(List.of(entityData("Acacia Boat",
                            "{Motion: [0.0d, 0.0d, 0.0d], Pos: [100000.5d, 100.0d, 100000.5d], "
                                    + "UUID: [I; 25, 26, 27, 28], Rotation: [0.0f, 0.0f]}")));
                }
                if (command.equals("forceload query 100000 100000")) {
                    return Optional.of(List.of("Chunk at [6250, 6250] in minecraft:overworld "
                            + "is marked for force loading"));
                }
                if (command.equals("data get entity " + serverUuid)) {
                    return Optional.of(List.of("No entity was found"));
                }
                return Optional.of(List.of());
            }
        };

        Run run = run(context, "summon minecraft:acacia_boat 100000 100 100000"
                + " {CustomName:'\"Probe\"',NoAI:1b}\n", server);

        assertFalse(run.recorder().results.getFirst().success());
        assertTrue(run.recorder().errors.getFirst().contains("No entity was found"),
                run.recorder().errors.toString());
        assertEquals(List.of(query, "data get entity " + serverUuid,
                "forceload query 100000 100000"), executed);
        assertEquals(List.of("data merge entity " + serverUuid
                + " {CustomName:'\"Probe\"',NoAI:1b}"), mirrored,
                "已经由其他来源强制加载的区块不应被临时加载后又取消加载");
        assertEquals(0, context.entities().size());
    }

    @Test
    void executeSummonSpawnsAtExecutionPositionAndSwitchesExecutor() throws IOException {
        MinecraftContext context = new MinecraftContext();
        String serverUuid = uuid(5, 6, 7, 8);
        String query = "execute positioned 5 70 -2 summon minecraft:acacia_boat"
                + " run data get entity @s";
        FakeServer server = new FakeServer();
        server.responses.put(query, List.of(entityData("Acacia Boat",
                "{Motion: [0.0d, 0.0d, 0.0d], Pos: [5.5d, 70.0d, -1.5d], "
                        + "UUID: [I; 5, 6, 7, 8], Rotation: [0.0f, 0.0f]}")));

        Run run = run(context, "execute positioned 5 70 -2 summon acacia_boat"
                + " run tag @s add summoned\n", server);

        assertEquals(List.of(), run.recorder().errors);
        assertEquals(List.of(query), server.executed);
        assertEquals(List.of("execute as " + serverUuid
                + " positioned 5 70 -2 run tag @s add summoned"), server.mirrored);
        assertTrue(run.recorder().results.getFirst().success());
        assertEquals(1, run.recorder().results.getFirst().result());
        assertEquals(1, context.entities().size());
        NbtCompound boat = context.entities().getFirst();
        assertEquals("minecraft:acacia_boat", ((NbtString) boat.get("id")).value());
        assertEquals("[\"summoned\"]", boat.get("Tags").toSnbt());
    }

    @Test
    void executeSummonAlsoWorksForAFinalEntityCondition() throws IOException {
        MinecraftContext context = new MinecraftContext();
        String query = "execute positioned 1 2 3 summon minecraft:acacia_boat"
                + " run data get entity @s";
        FakeServer server = new FakeServer();
        server.responses.put(query, List.of(entityData("Acacia Boat",
                "{Motion: [0.0d, 0.0d, 0.0d], Pos: [1.5d, 2.0d, 3.5d], "
                        + "UUID: [I; 9, 10, 11, 12], Rotation: [0.0f, 0.0f]}")));

        Run run = run(context, "execute positioned 1 2 3 summon minecraft:acacia_boat"
                + " if entity @s\n", server);

        assertEquals(List.of(), run.recorder().errors);
        assertEquals(List.of(query), server.executed);
        assertTrue(run.recorder().results.getFirst().success());
        assertEquals(1, run.recorder().results.getFirst().result());
        assertEquals(1, context.entities().size());
    }

    @Test
    void summonRejectsNonCompoundNbt() throws IOException {
        MinecraftContext context = new MinecraftContext();
        Run run = run(context, "summon minecraft:acacia_boat 0 64 0 [1,2]\n",
                ServerCommandMirror.NOOP);

        assertFalse(run.recorder().results.getFirst().success());
        assertTrue(run.recorder().errors.getFirst().contains("复合标签"),
                run.recorder().errors.toString());
        assertEquals(0, context.entities().size());
    }

    @Test
    void predictorTreatsExecuteSummonAsUncertainInsteadOfUsingTheOldExecutor() {
        MinecraftContext context = new MinecraftContext();
        Function<String, List<String>> tagResolver = tag -> List.of();

        assertTrue(CommandInvocationPredictor.willInvokeFunction(
                "execute summon minecraft:acacia_boat run function demo:foo",
                context.storage(), context.scoreboard(), List.of(), TargetSelector.Source.ORIGIN,
                tag -> List.of(), List.of(), tagResolver));
        var preview = CommandInvocationPredictor.preview(
                "execute summon minecraft:acacia_boat run function demo:foo",
                context.storage(), context.scoreboard(), List.of(), TargetSelector.Source.ORIGIN,
                tag -> List.of(), List.of(), tagResolver);
        assertTrue(preview.containsFunctionCondition());
        assertEquals(List.of(), preview.traces());
    }
}
