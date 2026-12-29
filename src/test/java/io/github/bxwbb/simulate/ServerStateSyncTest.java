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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerStateSyncTest {
    @TempDir
    Path tempDir;

    private static final class Recorder implements SimulationListener {
        final List<CommandResult> results = new ArrayList<>();

        @Override
        public void afterCommand(CommandCall call, CommandResult result) {
            results.add(result);
        }
    }

    @Test
    void syncBeforeCommandRunsOnlyForScoreboardReadersAndFailureOnlyFailsThatCommand() throws IOException {
        Path file = Files.createTempFile(tempDir, "sync-", ".mcfunction");
        Files.writeString(file, """
                scoreboard objectives add pts minecraft.mined:minecraft.stone
                scoreboard players set Alice pts 5
                scoreboard players get Alice pts
                say not-reading
                scoreboard players get Alice pts
                scoreboard players add Alice pts 1
                """, StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        List<String> events = new ArrayList<>();
        List<MinecraftContext> synchronizedContexts = new ArrayList<>();
        int[] syncs = {0};
        ServerCommandMirror mirror = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
                events.add("mirror:" + command);
            }

            @Override
            public void syncBeforeCommand(MinecraftContext synced) throws IOException {
                syncs[0]++;
                synchronizedContexts.add(synced);
                events.add("sync:" + syncs[0]);
                if (syncs[0] == 2) {
                    throw new IOException("server offline");
                }
            }
        };
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults(), mirror);

        simulator.run();

        assertEquals(List.of(
                "mirror:scoreboard objectives add pts minecraft.mined:minecraft.stone",
                "mirror:scoreboard players set Alice pts 5",
                "sync:1", "mirror:scoreboard players get Alice pts",
                "mirror:say not-reading",
                "sync:2",
                "sync:3", "mirror:scoreboard players add Alice pts 1"), events);
        assertEquals(3, synchronizedContexts.size());
        assertSame(context, synchronizedContexts.get(0));
        assertEquals(1, simulator.getFailedCommandCount());
        assertEquals(6, recorder.results.size());
        assertTrue(recorder.results.get(4).error().contains("server offline"),
                recorder.results.get(4).error());
    }

    @Test
    void syncBeforeCommandSkipsCommandsThatOnlyTouchDummyObjectives() throws IOException {
        Path file = Files.createTempFile(tempDir, "sync-dummy-", ".mcfunction");
        Files.writeString(file, """
                scoreboard objectives add break_spawner minecraft.mined:minecraft.stone
                scoreboard objectives add q_aplastante dummy
                execute if predicate {"type":"random_chance","chance":1.0} run scoreboard players add Alice q_aplastante 3
                """, StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        List<String> events = new ArrayList<>();
        int[] syncs = {0};
        ServerCommandMirror mirror = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
                events.add("mirror:" + command);
            }

            @Override
            public void syncBeforeCommand(MinecraftContext synced) {
                syncs[0]++;
                events.add("sync");
            }
        };
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults(), mirror);

        simulator.run();

        assertEquals(0, syncs[0], "dummy 计分项不应触发无关非 dummy 计分项的服务端刷新");
        assertTrue(events.stream().anyMatch(event ->
                        event.contains("scoreboard players add Alice q_aplastante 3")),
                events.toString());
        assertEquals(0, simulator.getFailedCommandCount());
        assertEquals(3, context.scoreboard().get("Alice", "q_aplastante"));
    }
}
