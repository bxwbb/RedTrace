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
    void syncBeforeCommandRunsBeforeEveryCommandAndFailureOnlyFailsThatCommand() throws IOException {
        Path file = Files.createTempFile(tempDir, "sync-", ".mcfunction");
        Files.writeString(file, "say one\nsay two\nsay three\n", StandardCharsets.UTF_8);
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
                "sync:1", "mirror:say one",
                "sync:2",
                "sync:3", "mirror:say three"), events);
        assertEquals(3, synchronizedContexts.size());
        assertSame(context, synchronizedContexts.get(0));
        assertEquals(1, simulator.getFailedCommandCount());
        assertEquals(3, recorder.results.size());
        assertTrue(recorder.results.get(1).error().contains("server offline"),
                recorder.results.get(1).error());
    }
}
