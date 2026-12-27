package io.github.bxwbb.editor;

import io.github.bxwbb.server.MinecraftServerStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerStatusIndicatorUiTest {
    @TempDir
    Path tempDir;

    private EmacsSession open() throws IOException {
        Path file = tempDir.resolve("status.mcfunction");
        Files.writeString(file, "say one\n", StandardCharsets.UTF_8);
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.resize(24, 80);
        return session;
    }

    @Test
    void rightEndOfModeLineShowsGrayYellowGreenServerIndicator() throws IOException {
        EmacsSession session = open();
        assertEquals(MinecraftServerStatus.STOPPED, session.minecraftServerStatus());
        Screen stopped = EmacsRenderer.render(session, 24, 80);
        String stoppedMode = stopped.plainLine(22);
        assertTrue(stoppedMode.endsWith(EmacsRenderer.SERVER_STATUS_INDICATOR), stoppedMode);
        assertEquals(80, DisplayWidth.widthOf(stoppedMode));
        assertTrue(stopped.lines().get(22).contains(
                EmacsRenderer.SERVER_STATUS_STOPPED_STYLE + EmacsRenderer.SERVER_STATUS_INDICATOR));
        assertFalse(stopped.lines().get(22).contains(
                EmacsRenderer.SERVER_STATUS_RUNNING_STYLE + EmacsRenderer.SERVER_STATUS_INDICATOR));

        session.setMinecraftServerStatus(MinecraftServerStatus.STARTING);
        Screen starting = EmacsRenderer.render(session, 24, 80);
        assertTrue(starting.plainLine(22).endsWith(EmacsRenderer.SERVER_STATUS_INDICATOR));
        assertTrue(starting.lines().get(22).contains(
                EmacsRenderer.SERVER_STATUS_STARTING_STYLE + EmacsRenderer.SERVER_STATUS_INDICATOR));
        assertFalse(starting.lines().get(22).contains(
                EmacsRenderer.SERVER_STATUS_STOPPED_STYLE + EmacsRenderer.SERVER_STATUS_INDICATOR));

        session.setMinecraftServerStatus(MinecraftServerStatus.RUNNING);
        Screen running = EmacsRenderer.render(session, 24, 80);
        assertTrue(running.plainLine(22).endsWith(EmacsRenderer.SERVER_STATUS_INDICATOR));
        assertTrue(running.lines().get(22).contains(
                EmacsRenderer.SERVER_STATUS_RUNNING_STYLE + EmacsRenderer.SERVER_STATUS_INDICATOR));
        assertEquals(80, DisplayWidth.widthOf(running.plainLine(22)));
    }
}
