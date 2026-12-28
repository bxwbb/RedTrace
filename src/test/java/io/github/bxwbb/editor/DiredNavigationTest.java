package io.github.bxwbb.editor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiredNavigationTest {

    @TempDir
    Path tempDir;

    private Path home;
    private Path work;
    private Path src;
    private FileNameCompleter completer;

    private void touch(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "content of " + file.getFileName(), StandardCharsets.UTF_8);
    }

    @BeforeEach
    void setUp() throws IOException {
        home = tempDir.resolve("home");
        work = tempDir.resolve("work");
        src = work.resolve("src");
        Files.createDirectories(home);
        Files.createDirectories(src);
        touch(work.resolve("alpha.mcfunction"));
        touch(work.resolve("beta.txt"));
        touch(work.resolve(".hidden"));
        touch(src.resolve("child.mcfunction"));
        completer = new FileNameCompleter(work, home, '/', false);
    }

    private EmacsSession sessionForDirectory(Path directory) throws IOException {
        EmacsSession session = new EmacsSession(EditorBuffer.openDirectory(directory), completer);
        session.resize(24, 80);
        return session;
    }

    private static void press(EmacsSession session, char... keys) {
        for (char key : keys) {
            session.handleKey(KeyEvent.ctrl(key));
        }
    }

    private static void type(EmacsSession session, String text) {
        text.codePoints().forEach(codePoint -> session.handleKey(KeyEvent.character(codePoint)));
    }

    private static void clearMinibuffer(EmacsSession session) {
        session.handleKey(KeyEvent.ctrl('a'));
        while (!session.minibuffer().isEmpty()) {
            session.handleKey(KeyEvent.special(KeyEvent.Kind.DELETE));
        }
    }

    @Test
    void directoryBufferRendersAsDiredAndEnterOpensDirectoryAndFiles() throws IOException {
        EmacsSession session = sessionForDirectory(work);

        assertTrue(session.buffer().isDirectoryListing());
        assertEquals(2, session.lineIndex());
        assertEquals("..", session.buffer().entryAtLine(session.lineIndex()).orElseThrow().name());
        Screen screen = EmacsRenderer.render(session, 24, 80);
        assertEquals("../", screen.plainLine(2).strip());
        assertEquals("src/", screen.plainLine(3).strip());
        assertTrue(screen.plainLine(22).startsWith("-- DIRED --"), screen.plainLine(22));
        assertTrue(screen.lines().get(22).startsWith(EmacsRenderer.DIRED_MODE_STYLE));
        assertTrue(screen.plainLine(23).startsWith("Opened directory "), screen.plainLine(23));
        assertTrue(screen.plainLine(22).contains("L3 C0"));

        // C-n 到 src/，Enter 进入子目录。
        press(session, 'n');
        assertEquals(3, session.lineIndex());
        assertEquals("src", session.buffer().entryAtLine(session.lineIndex()).orElseThrow().name());
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertTrue(session.buffer().isDirectoryListing());
        assertEquals(src.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
        assertEquals(2, session.lineIndex());
        assertEquals("..", session.buffer().entryAtLine(2).orElseThrow().name());

        // 再移动到 child.mcfunction，Enter 打开普通文件。
        press(session, 'n');
        assertEquals("child.mcfunction", session.buffer().entryAtLine(session.lineIndex()).orElseThrow().name());
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertFalse(session.buffer().isDirectoryListing());
        assertEquals(src.resolve("child.mcfunction").toAbsolutePath().normalize(),
                session.buffer().path().orElseThrow());
        assertEquals(0, session.lineIndex());
        assertTrue(session.message().startsWith("Opened "));
        Screen reopened = EmacsRenderer.render(session, 24, 80);
        assertTrue(reopened.plainLine(22).startsWith("-- NORMAL --"), reopened.plainLine(22));
        assertTrue(reopened.plainLine(23).startsWith("Opened "), reopened.plainLine(23));
    }

    @Test
    void parentEntryAndCaretGoUpWhileHeaderLinesDoNothing() throws IOException {
        EmacsSession session = sessionForDirectory(src);
        assertEquals(2, session.lineIndex());
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertTrue(session.buffer().isDirectoryListing());
        assertEquals(work.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
        assertEquals(2, session.lineIndex());

        EmacsSession fromCaret = sessionForDirectory(src);
        fromCaret.handleKey(KeyEvent.character('^'));
        assertTrue(fromCaret.buffer().isDirectoryListing());
        assertEquals(work.toAbsolutePath().normalize(), fromCaret.buffer().path().orElseThrow());

        EmacsSession onHeader = sessionForDirectory(work);
        press(onHeader, 'p', 'p');
        assertEquals(0, onHeader.lineIndex());
        onHeader.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertEquals("No file on this line", onHeader.message());
        assertTrue(onHeader.buffer().isDirectoryListing());
        assertEquals(work.toAbsolutePath().normalize(), onHeader.buffer().path().orElseThrow());
        assertEquals(0, onHeader.lineIndex());
    }

    @Test
    void findFileMinibufferEnterOnDirectoryPathAndTabCompletedDirectoryOpensDired() throws IOException {
        EmacsSession session = new EmacsSession(EditorBuffer.scratch(), completer);
        session.resize(24, 80);
        press(session, 'x', 'f');
        clearMinibuffer(session);
        type(session, work.toString());
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertTrue(session.buffer().isDirectoryListing());
        assertEquals(work.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
        assertEquals(2, session.lineIndex());
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());

        press(session, 'x', 'f');
        clearMinibuffer(session);
        String root = work.toString();
        char separator = File.separatorChar;
        type(session, root + separator + "sr");
        session.handleKey(KeyEvent.character('\t'));
        assertEquals(root + separator + "src" + separator, session.minibuffer());
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertTrue(session.buffer().isDirectoryListing());
        assertEquals(src.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
        assertEquals(2, session.lineIndex());
    }
}
