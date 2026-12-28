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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FindFileCompletionTest {

    @TempDir
    Path tempDir;

    private Path work;
    private Path home;
    private FileNameCompleter completer;
    private char sep;

    private void touch(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, "content of " + file.getFileName(), StandardCharsets.UTF_8);
    }

    @BeforeEach
    void setUp() throws IOException {
        work = tempDir.resolve("work");
        home = tempDir.resolve("home");
        Files.createDirectories(work);
        Files.createDirectories(home);
        touch(work.resolve("alpha.mcfunction"));
        touch(work.resolve("alphabet.mcfunction"));
        touch(work.resolve("alpine.mcfunction"));
        touch(work.resolve("beta.txt"));
        touch(work.resolve("src/main.mcfunction"));
        touch(work.resolve("src/util.mcfunction"));
        touch(home.resolve("notes.txt"));
        touch(home.resolve("docs/notes.txt"));
        completer = new FileNameCompleter(work, home, '/', false);
        sep = File.separatorChar;
    }

    private EmacsSession session() {
        EmacsSession session = new EmacsSession(EditorBuffer.scratch(), completer);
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

    private static void findFile(EmacsSession session) {
        press(session, 'x', 'f');
        clearMinibuffer(session);
    }

    private static void clearMinibuffer(EmacsSession session) {
        session.handleKey(KeyEvent.ctrl('a'));
        while (!session.minibuffer().isEmpty()) {
            session.handleKey(KeyEvent.special(KeyEvent.Kind.DELETE));
        }
    }

    @Test
    void uniqueFileAndDirectoryCompletionsCanBeOpenedWithEnter() throws IOException {
        EmacsSession session = session();
        findFile(session);
        String root = work.toString();
        type(session, root + sep + "alpha.");
        session.handleKey(KeyEvent.character('\t'));

        assertEquals(root + sep + "alpha.mcfunction", session.minibuffer());
        assertEquals(session.minibuffer().length(), session.minibufferCursor());
        assertEquals("", session.message());

        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals(work.resolve("alpha.mcfunction"), session.buffer().path().orElseThrow());

        EmacsSession second = session();
        findFile(second);
        type(second, root + sep + "sr");
        second.handleKey(KeyEvent.character('\t'));
        assertEquals(root + sep + "src" + sep, second.minibuffer());

        type(second, "ma");
        second.handleKey(KeyEvent.character('\t'));
        assertEquals(root + sep + "src" + sep + "main.mcfunction", second.minibuffer());
        second.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertEquals(work.resolve("src/main.mcfunction"), second.buffer().path().orElseThrow());
    }

    @Test
    void multipleMatchesExtendCommonPrefixThenListAndCycleCandidatesInEchoArea() throws IOException {
        EmacsSession session = session();
        session.resize(24, 60);
        findFile(session);
        String root = work.toString();
        type(session, root + sep + "al");
        session.handleKey(KeyEvent.character('\t'));

        // "al" -> 三个候选的公共前缀 "alp"
        assertEquals(root + sep + "alp", session.minibuffer());
        assertEquals(session.minibuffer().length(), session.minibufferCursor());
        assertEquals("", session.message());

        // 已经到公共前缀尽头：第一次 TAB 给出 Emacs 风格提示，不修改输入。
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("Complete, but not unique", session.message());
        assertEquals(root + sep + "alp", session.minibuffer());
        Screen hint = EmacsRenderer.render(session, 24, 60);
        assertTrue(hint.plainLine(23).startsWith("Complete, but not unique"));
        assertEquals(23, hint.cursorRow());

        // 第二次 TAB 在 echo area 列出候选；60 列宽度下每个页面一个候选，三次循环。
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("Completions (1/3): alpha.mcfunction", session.message());
        assertTrue(EmacsRenderer.render(session, 24, 60).plainLine(23).startsWith("Completions (1/3):"));
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("Completions (2/3): alphabet.mcfunction", session.message());
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("Completions (3/3): alpine.mcfunction", session.message());
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("Completions (1/3): alpha.mcfunction", session.message());

        // 继续输入会关闭提示并恢复普通 prompt。
        type(session, "h");
        assertEquals("", session.message());
        assertEquals(root + sep + "alph", session.minibuffer());
        Screen promptAgain = EmacsRenderer.render(session, 24, 60);
        assertTrue(promptAgain.plainLine(23).startsWith("Find file: "));

        session.handleKey(KeyEvent.character('\t'));
        assertEquals(root + sep + "alpha", session.minibuffer());
        assertEquals("", session.message());
        type(session, ".");
        session.handleKey(KeyEvent.character('\t'));
        assertEquals(root + sep + "alpha.mcfunction", session.minibuffer());
        assertEquals("", session.message());
    }

    @Test
    void noMatchTildeAndTextAfterCursorAreHandledLikeEmacsMinibufferCompletion() {
        EmacsSession session = session();
        findFile(session);
        String root = work.toString();
        type(session, root + sep + "zzz");
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("No match", session.message());
        assertEquals(root + sep + "zzz", session.minibuffer());
        assertTrue(EmacsRenderer.render(session, 24, 80).plainLine(23).startsWith("No match"));
        type(session, "x");
        assertEquals("", session.message());
        assertTrue(EmacsRenderer.render(session, 24, 80).plainLine(23).startsWith("Find file: "));

        press(session, 'g'); // 退出当前 minibuffer
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        findFile(session);
        type(session, "~/do");
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("~/docs/", session.minibuffer());
        type(session, "no");
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("~/docs/notes.txt", session.minibuffer());

        press(session, 'g');
        findFile(session);
        type(session, "~");
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("~/", session.minibuffer());

        type(session, "docs/no");
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("~/docs/notes.txt", session.minibuffer());

        press(session, 'g');
        findFile(session);
        type(session, root + sep + "alZZZ");
        press(session, 'b', 'b', 'b');
        session.handleKey(KeyEvent.character('\t'));
        String expected = root + sep + "alpZZZ";
        assertEquals(expected, session.minibuffer());
        assertEquals(expected.length() - 3, session.minibufferCursor());
    }

    @Test
    void completionHintDoesNotLeakIntoNormalBufferMessagesAndCanBeCancelled() {
        EmacsSession session = session();
        findFile(session);
        String root = work.toString();
        type(session, root + sep + "al");
        session.handleKey(KeyEvent.character('\t'));
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("Complete, but not unique", session.message());
        assertNotNull(session.minibuffer());
        press(session, 'g');
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals("Quit", session.message());
        assertEquals("*scratch*", session.buffer().displayName());
        assertEquals(0, session.minibufferCursor());
    }
}
