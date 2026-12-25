package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BreakpointPersistenceTest {
    @TempDir
    Path tempDir;

    private static void ctrlXSpace(EmacsSession session) {
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character(' '));
    }

    @Test
    void breakpointsSurviveRestartAndRemovalIsPersisted() throws IOException {
        Path file = tempDir.resolve("function.mcfunction");
        Files.writeString(file, "say one\nsay two\nsay three\n", StandardCharsets.UTF_8);
        Path store = tempDir.resolve("config/breakpoints.properties");

        EmacsSession first = EmacsSession.openWithBreakpointStore(EditorBuffer.open(file), store);
        first.resize(24, 80);
        ctrlXSpace(first);
        first.handleKey(KeyEvent.ctrl('n'));
        ctrlXSpace(first);
        assertTrue(Files.isRegularFile(store), "断点操作后应立即写入持久化文件");
        assertTrue(first.hasBreakpointAt(first.selectedWindow(), 0));
        assertTrue(first.hasBreakpointAt(first.selectedWindow(), 1));

        EmacsSession restarted = EmacsSession.openWithBreakpointStore(EditorBuffer.open(file), store);
        restarted.resize(24, 80);
        assertTrue(restarted.hasBreakpointAt(restarted.selectedWindow(), 0));
        assertTrue(restarted.hasBreakpointAt(restarted.selectedWindow(), 1));
        assertFalse(restarted.hasBreakpointAt(restarted.selectedWindow(), 2));
        Screen screen = EmacsRenderer.render(restarted, 24, 80);
        assertTrue(screen.plainLine(0).contains("●"), screen.plainLine(0));
        assertTrue(screen.plainLine(1).contains("●"), screen.plainLine(1));

        ctrlXSpace(restarted);
        EmacsSession again = EmacsSession.openWithBreakpointStore(EditorBuffer.open(file), store);
        again.resize(24, 80);
        assertFalse(again.hasBreakpointAt(again.selectedWindow(), 0));
        assertTrue(again.hasBreakpointAt(again.selectedWindow(), 1));
    }

    @Test
    void defaultSessionsDoNotTouchUserConfiguration() throws IOException {
        Path file = tempDir.resolve("plain.mcfunction");
        Files.writeString(file, "say hi\n", StandardCharsets.UTF_8);
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.resize(24, 80);
        ctrlXSpace(session);
        assertTrue(session.hasBreakpointAt(session.selectedWindow(), 0));
    }
}
