package io.github.bxwbb.editor;

import io.github.bxwbb.simulate.GameContext;
import io.github.bxwbb.simulate.GameContextFiles;
import io.github.bxwbb.storage.NbtInt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameContextUiTest {
    @TempDir
    Path tempDir;

    private Path write(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static EmacsSession session(Path file) throws IOException {
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session.setMinecraftServerLifecycle(server);
        session.resize(24, 88);
        return session;
    }

    private static void press(EmacsSession session, char key) {
        session.handleKey(KeyEvent.ctrl('c'));
        session.handleKey(KeyEvent.ctrl(key));
    }

    private static void type(EmacsSession session, String text) {
        text.codePoints().forEach(codePoint -> session.handleKey(KeyEvent.character(codePoint)));
    }

    private static void pumpUntil(EmacsSession session, java.util.function.BooleanSupplier condition)
            throws InterruptedException {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            session.tickMinecraftServer();
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(5);
        }
        throw new AssertionError("timed out waiting for normal server simulation; message="
                + session.message());
    }

    @Test
    void normalRunUsesGameContextAndSaveLoadShortcutsRoundTripIt()
            throws IOException, InterruptedException {
        Path main = write("pack/data/demo/function/context.mcfunction", """
                data modify storage demo:data n set value 7
                scoreboard objectives add points dummy
                scoreboard players set Alice points 9
                """);
        EmacsSession session = session(main);
        press(session, 'r');
        pumpUntil(session, () -> session.message().startsWith("Simulation finished"));
        assertTrue(session.message().startsWith("Simulation finished"), session.message());

        Path contextFile = tempDir.resolve("saved/context.json");
        press(session, 'w');
        assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
        // the save prompt starts with the default filename; replace it via Backspace is not needed:
        // clear the minibuffer by Ctrl-A then delete forward repeatedly, or simply type after selecting all is unavailable.
        session.handleKey(KeyEvent.ctrl('a'));
        while (!session.minibuffer().isEmpty()) {
            session.handleKey(KeyEvent.special(KeyEvent.Kind.DELETE));
        }
        type(session, contextFile.toString());
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertTrue(Files.isRegularFile(contextFile), session.message());
        assertTrue(session.message().startsWith("Saved game context:"), session.message());
        GameContext saved = GameContextFiles.load(contextFile);
        assertEquals(7, ((NbtInt) saved.storage().findRoot("demo:data").get("n")).value());
        assertEquals(9, saved.scoreboard().get("Alice", "points"));

        EmacsSession other = session(write("pack/data/demo/function/empty.mcfunction", "say hi\n"));
        press(other, 'l');
        assertEquals(EmacsSession.InputMode.MINIBUFFER, other.mode());
        type(other, contextFile.toString());
        other.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertTrue(other.message().startsWith("Loaded game context:"), other.message());
        GameContext loaded = other.gameContextSnapshot();
        assertEquals(7, ((NbtInt) loaded.storage().findRoot("demo:data").get("n")).value());
        assertEquals(9, loaded.scoreboard().get("Alice", "points"));
    }

    @Test
    void pausedDebugContextIsVisibleToSaver() throws IOException {
        Path main = write("pack/data/demo/function/ctx-debug.mcfunction", """
                data modify storage demo:data n set value 11
                say after
                """);
        EmacsSession session = session(main);
        session.handleKey(KeyEvent.ctrl('c'));
        session.handleKey(KeyEvent.ctrl('d'));
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character(' '));
        session.handleKey(KeyEvent.ctrl('c'));
        session.handleKey(KeyEvent.ctrl('r'));
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            session.processDebugEvents();
            if (session.debugSession() != null
                    && session.debugSession().getState() == io.github.bxwbb.debug.DebugState.PAUSED) break;
            try { Thread.sleep(5); } catch (InterruptedException exception) { Thread.currentThread().interrupt(); break; }
        }
        session.processDebugEvents();
        assertNotNull(session.debugSession());
        assertEquals(io.github.bxwbb.debug.DebugState.PAUSED, session.debugSession().getState());
        Path file = tempDir.resolve("paused-context.json");
        session.saveGameContextFile(file);
        GameContext saved = GameContextFiles.load(file);
        assertEquals(11, ((NbtInt) saved.storage().findRoot("demo:data").get("n")).value());
        session.debugSession().close();
    }
}
