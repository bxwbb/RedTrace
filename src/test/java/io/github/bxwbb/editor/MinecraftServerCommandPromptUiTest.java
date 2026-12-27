package io.github.bxwbb.editor;

import io.github.bxwbb.debug.DebugState;
import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.server.MinecraftServerStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class MinecraftServerCommandPromptUiTest {
    @TempDir
    Path tempDir;

    @Test
    void mtsEntersPersistentServerCommandPromptAndReturnsResponses() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        EmacsSession[] holder = new EmacsSession[1];
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            Path file = write("commands.mcfunction", "say first\nsay second\n");
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            EmacsSession session = session(file, server);
            holder[0] = session;
            startDebugAndPauseAtFirstBreakpoint(session);

            session.handleKey(KeyEvent.meta('x'));
            type(session, "mts");
            enter(session);
            assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
            assertEquals("Minecraft server command: ", session.prompt());
            assertEquals("", session.minibuffer());
            assertEquals(DebugState.PAUSED, session.debugSession().getState());
            assertEquals(MinecraftServerStatus.RUNNING, session.minecraftServerStatus());

            server.executeOutputLines = List.of("The game is frozen");
            type(session, "tick freeze");
            enter(session);
            assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
            assertEquals("Minecraft server command: ", session.prompt());
            assertEquals("", session.minibuffer());
            pumpUntil(session, () -> session.message().equals("The game is frozen"));
            assertEquals(List.of("tick freeze"), server.executedCommands);
            assertTrue(outputText(session).contains("Minecraft server command: tick freeze"));
            assertTrue(outputText(session).contains("The game is frozen"));

            server.executeOutputLines = List.of("Line one", "Line two");
            type(session, "list");
            enter(session);
            pumpUntil(session, () -> session.message().equals("Line one | Line two"));
            assertEquals(List.of("tick freeze", "list"), server.executedCommands);
            assertTrue(outputText(session).contains("Line one"));
            assertTrue(outputText(session).contains("Line two"));

            server.executeError = "server offline";
            type(session, "fail-me");
            enter(session);
            pumpUntil(session, () -> session.message().equals("Minecraft server command failed: server offline"));
            assertTrue(outputText(session).contains("[错误] server offline"));

            enter(session);
            assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
            assertEquals("Quit", session.message());
        } finally {
            if (holder[0] != null) {
                holder[0].close();
            }
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void minecraftTestServerAliasUsesSamePromptAndCtrlGCancels() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        EmacsSession[] holder = new EmacsSession[1];
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            Path file = write("alias.mcfunction", "say first\nsay second\n");
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            EmacsSession session = session(file, server);
            holder[0] = session;
            startDebugAndPauseAtFirstBreakpoint(session);

            session.handleKey(KeyEvent.meta('x'));
            type(session, "minecraft_test_server");
            enter(session);
            assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
            assertEquals("Minecraft server command: ", session.prompt());

            server.executeOutputLines = List.of("ok");
            type(session, "list");
            enter(session);
            pumpUntil(session, () -> session.message().equals("ok"));
            assertEquals(List.of("list"), server.executedCommands);

            session.handleKey(KeyEvent.ctrl('g'));
            assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
            assertEquals("Quit", session.message());
        } finally {
            if (holder[0] != null) {
                holder[0].close();
            }
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void mtsRequiresDebugModeActiveDebugRunAndReadyServer() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        EmacsSession[] holder = new EmacsSession[1];
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            Path file = write("requirements.mcfunction", "say first\nsay second\n");
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            EmacsSession session = session(file, server);
            holder[0] = session;

            session.handleKey(KeyEvent.meta('x'));
            type(session, "mts");
            enter(session);
            assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
            assertEquals("Minecraft server commands are only available in debug mode", session.message());

            press(session, 'c', 'd');
            session.handleKey(KeyEvent.meta('x'));
            type(session, "mts");
            enter(session);
            assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
            assertEquals("Start a debug run before using Minecraft server commands", session.message());

            press(session, 'c', 'r');
            session.handleKey(KeyEvent.meta('x'));
            type(session, "mts");
            enter(session);
            assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
            assertEquals("Minecraft server is still starting", session.message());
            assertTrue(server.executedCommands.isEmpty());
            assertFalse(session.minibuffer().contains("mts"));
        } finally {
            if (holder[0] != null) {
                holder[0].close();
            }
            EditorLocalization.restore(snapshot);
        }
    }

    private static void startDebugAndPauseAtFirstBreakpoint(EmacsSession session) throws InterruptedException {
        press(session, 'c', 'd');
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character(' '));
        press(session, 'c', 'r');
        pumpUntil(session, () -> session.debugSession() != null
                && session.debugSession().getState() == DebugState.PAUSED);
    }

    private Path write(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static EmacsSession session(Path file, FakeMinecraftServerLifecycle server) throws IOException {
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.setMinecraftServerLifecycle(server);
        session.resize(24, 100);
        return session;
    }

    private static void press(EmacsSession session, char... keys) {
        for (char key : keys) {
            session.handleKey(KeyEvent.ctrl(key));
        }
    }

    private static void type(EmacsSession session, String text) {
        for (int i = 0; i < text.length(); i++) {
            session.handleKey(KeyEvent.character(text.charAt(i)));
        }
    }

    private static void enter(EmacsSession session) {
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
    }

    private static void pumpUntil(EmacsSession session, BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            session.processDebugEvents();
            session.tickMinecraftServer();
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(5);
        }
        session.processDebugEvents();
        session.tickMinecraftServer();
        if (!condition.getAsBoolean()) {
            fail("timed out waiting for condition; message=" + session.message());
        }
    }

    private static String outputText(EmacsSession session) {
        for (EditorWindow window : session.windows()) {
            if (!window.buffer().displayName().equals("*RedTrace Output*")) {
                continue;
            }
            EditorBuffer buffer = window.buffer();
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < buffer.lineCount(); i++) {
                if (i > 0) {
                    text.append('\n');
                }
                text.append(buffer.line(i));
            }
            return text.toString();
        }
        return "";
    }
}
