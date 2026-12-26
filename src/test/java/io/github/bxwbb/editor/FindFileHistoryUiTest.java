package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FindFileHistoryUiTest {
    @TempDir
    Path tempDir;

    private Path write(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static EmacsSession session(Path file) throws IOException {
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.resize(24, 90);
        return session;
    }

    private static void openFindFile(EmacsSession session) {
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.ctrl('f'));
    }

    private static void clearMinibuffer(EmacsSession session) {
        session.handleKey(KeyEvent.ctrl('a'));
        while (!session.minibuffer().isEmpty()) {
            session.handleKey(KeyEvent.special(KeyEvent.Kind.DELETE));
        }
    }

    private static void type(EmacsSession session, String text) {
        text.codePoints().forEach(codePoint -> session.handleKey(KeyEvent.character(codePoint)));
    }

    private static void enter(EmacsSession session) {
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
    }

    @Test
    void findFilePrefillsCurrentPathAndCpnNavigatesHistoryLikeShell() throws IOException {
        Path a = write("a.mcfunction", "say a\n");
        Path b = write("b.mcfunction", "say b\n");
        EmacsSession session = session(a);
        openFindFile(session);
        assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
        assertEquals(a.toAbsolutePath().normalize().toString(), session.minibuffer());
        enter(session);
        assertEquals("a.mcfunction", session.buffer().displayName());

        openFindFile(session);
        clearMinibuffer(session);
        type(session, b.toString());
        enter(session);
        assertEquals("b.mcfunction", session.buffer().displayName());

        openFindFile(session);
        assertEquals(b.toAbsolutePath().normalize().toString(), session.minibuffer());
        session.handleKey(KeyEvent.ctrl('p'));
        assertEquals(b.toAbsolutePath().normalize().toString(), session.minibuffer());
        session.handleKey(KeyEvent.ctrl('p'));
        assertEquals(a.toAbsolutePath().normalize().toString(), session.minibuffer());
        session.handleKey(KeyEvent.ctrl('n'));
        assertEquals(b.toAbsolutePath().normalize().toString(), session.minibuffer());
        session.handleKey(KeyEvent.ctrl('n'));
        assertEquals(b.toAbsolutePath().normalize().toString(), session.minibuffer());
    }

    @Test
    void scratchFindFileDefaultsToWorkingDirectoryWithSeparator() throws IOException {
        EmacsSession session = new EmacsSession(EditorBuffer.scratch());
        session.resize(24, 90);
        openFindFile(session);
        String expected = Path.of("").toAbsolutePath().normalize().toString() + java.io.File.separator;
        assertEquals(expected, session.minibuffer());
        assertTrue(session.minibuffer().endsWith(java.io.File.separator));
    }
}
