package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmacsSessionTest {

    @TempDir
    Path tempDir;

    private Path file(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static EmacsSession session(Path file) throws IOException {
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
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
    void basicCharacterLineAndBufferMovementMatchesEmacsConventions() throws IOException {
        Path file = file("nav.txt", "abcdefghij\nabc\nabcdefghij\nlast");
        EmacsSession session = session(file);

        for (int i = 0; i < 8; i++) {
            press(session, 'f');
        }
        assertEquals(0, session.lineIndex());
        assertEquals(8, session.charOffset());
        assertEquals(8, session.visualColumn());

        press(session, 'n');
        assertEquals(1, session.lineIndex());
        assertEquals(3, session.charOffset());
        press(session, 'n');
        assertEquals(2, session.lineIndex());
        assertEquals(8, session.charOffset(), "短行上应尽量保持之前的视觉列");
        press(session, 'p');
        press(session, 'p');
        assertEquals(0, session.lineIndex());
        assertEquals(8, session.charOffset());

        press(session, 'a');
        assertEquals(0, session.charOffset());
        press(session, 'e');
        assertEquals(10, session.charOffset());
        press(session, 'f');
        assertEquals(1, session.lineIndex());
        assertEquals(0, session.charOffset());
        press(session, 'b');
        assertEquals(0, session.lineIndex());
        assertEquals(10, session.charOffset());

        session.handleKey(KeyEvent.meta('>'));
        assertEquals(3, session.lineIndex());
        assertEquals(4, session.charOffset());
        press(session, 'f');
        assertTrue(session.message().contains("End of buffer"));
        assertEquals(3, session.lineIndex());
        assertEquals(4, session.charOffset());

        session.handleKey(KeyEvent.meta('<'));
        assertEquals(0, session.lineIndex());
        assertEquals(0, session.charOffset());
        press(session, 'b');
        assertTrue(session.message().contains("Beginning of buffer"));

        session.handleKey(KeyEvent.special(KeyEvent.Kind.RIGHT));
        session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
        assertEquals(1, session.lineIndex());
        assertEquals(1, session.charOffset());
        session.handleKey(KeyEvent.special(KeyEvent.Kind.END));
        assertEquals(3, session.charOffset());
        session.handleKey(KeyEvent.special(KeyEvent.Kind.HOME));
        assertEquals(0, session.charOffset());
    }

    @Test
    void wordMovementCrossesWhitespaceAndLines() throws IOException {
        Path file = file("words.txt", "one two\nthree four");
        EmacsSession session = session(file);

        session.handleKey(KeyEvent.meta('f'));
        assertEquals(0, session.lineIndex());
        assertEquals(3, session.charOffset());
        session.handleKey(KeyEvent.meta('f'));
        assertEquals(0, session.lineIndex());
        assertEquals(7, session.charOffset());
        session.handleKey(KeyEvent.meta('f'));
        assertEquals(1, session.lineIndex());
        assertEquals(5, session.charOffset());

        session.handleKey(KeyEvent.meta('b'));
        assertEquals(1, session.lineIndex());
        assertEquals(0, session.charOffset());
        session.handleKey(KeyEvent.meta('b'));
        assertEquals(0, session.lineIndex());
        assertEquals(4, session.charOffset());
        session.handleKey(KeyEvent.meta('b'));
        assertEquals(0, session.lineIndex());
        assertEquals(0, session.charOffset());
        session.handleKey(KeyEvent.meta('b'));
        assertTrue(session.message().contains("Beginning of buffer"));
    }

    @Test
    void verticalScrollingAndHorizontalScrollingKeepCursorVisible() throws IOException {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            text.append("line").append(i).append('\n');
        }
        Path file = file("long.txt", text.toString());
        EmacsSession session = session(file);
        session.resize(10, 20); // 8 行文本窗口

        session.moveBufferEnd();
        assertEquals(100, session.lineIndex()); // 文件末尾换行后的空行
        assertEquals(93, session.topLine());
        assertTrue(session.lineIndex() >= session.topLine()
                && session.lineIndex() < session.topLine() + session.viewportRows());

        session.moveBufferStart();
        assertEquals(0, session.topLine());
        press(session, 'v');
        assertEquals(8, session.lineIndex());
        assertTrue(session.topLine() > 0);
        session.handleKey(KeyEvent.special(KeyEvent.Kind.PAGE_UP));
        assertTrue(session.lineIndex() < 8);

        Path longLine = file("longline.txt", "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ");
        EmacsSession wide = session(longLine);
        wide.resize(10, 10);
        wide.moveEndOfLine();
        assertEquals(36, wide.visualColumn());
        assertTrue(wide.leftColumn() > 0);
        int screenColumn = wide.visualColumn() - wide.leftColumn();
        assertTrue(screenColumn >= 0 && screenColumn < wide.viewportColumns());

        wide.moveBeginningOfLine();
        assertEquals(0, wide.leftColumn());
        assertEquals(0, wide.visualColumn());

        wide.recenter();
        assertEquals(0, wide.topLine());
    }

    @Test
    void ctrlXCfPromptsInEchoAreaCanCancelAndOpenRelativeOrAbsoluteFiles() throws IOException {
        Path first = file("first.txt", "first line\nsecond");
        Path second = file("second.txt", "second file\nwith two lines\n");
        EmacsSession session = session(first);

        press(session, 'x');
        assertEquals(EmacsSession.InputMode.PREFIX_C_X, session.mode());
        press(session, 'g');
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals("Quit", session.message());
        assertEquals("first.txt", session.buffer().displayName());

        press(session, 'x', 'f');
        assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
        assertEquals("Find file: ", session.prompt());
        clearMinibuffer(session);
        type(session, "abc");
        assertEquals("abc", session.minibuffer());
        session.handleKey(KeyEvent.ctrl('b'));
        type(session, "X");
        session.handleKey(KeyEvent.ctrl('a'));
        type(session, "Y");
        assertEquals("YabXc", session.minibuffer());
        assertTrue(session.minibufferCursor() > 0);
        session.handleKey(KeyEvent.special(KeyEvent.Kind.HOME));
        session.handleKey(KeyEvent.special(KeyEvent.Kind.DELETE));
        assertEquals("abXc", session.minibuffer());
        press(session, 'g');
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals("first.txt", session.buffer().displayName());

        press(session, 'x', 'f');
        clearMinibuffer(session);
        type(session, second.toString());
        session.handleKey(KeyEvent.special(KeyEvent.Kind.BACKSPACE));
        type(session, second.toString().substring(second.toString().length() - 1));
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals(second.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
        assertEquals(0, session.lineIndex());
        assertEquals(0, session.charOffset());
        assertTrue(session.message().startsWith("Opened "));

        press(session, 'x', 'f');
        clearMinibuffer(session);
        type(session, tempDir.resolve("does-not-exist.txt").toString());
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals("second.txt", session.buffer().displayName());
        assertTrue(session.message().startsWith("find-file: "));
    }

    @Test
    void textBuffersAreEditableAndOnlyCtrlXCtrlCQuits() throws IOException {
        Path file = file("editable.txt", "hello\nworld");
        EmacsSession session = session(file);
        EditorBuffer buffer = session.buffer();

        type(session, "X");
        assertEquals("Xhello", buffer.line(0));
        assertEquals(1, session.charOffset());
        assertTrue(buffer.isModified());
        assertEquals(0, session.lineIndex());

        press(session, 'c');
        assertFalse(session.isQuitRequested());
        assertEquals(EmacsSession.InputMode.PREFIX_C_C, session.mode());
        press(session, 'g');
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals("Quit", session.message());

        press(session, 'x');
        session.handleKey(KeyEvent.character('z'));
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertTrue(session.message().contains("undefined"));
        assertFalse(session.isQuitRequested());

        press(session, 'x', 'c');
        assertFalse(session.isQuitRequested());
        assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
        assertTrue(session.prompt().contains("really quit"));
        type(session, "no");
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertFalse(session.isQuitRequested());
        assertEquals("Cancelled", session.message());

        press(session, 'x', 'c');
        type(session, "yes");
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertTrue(session.isQuitRequested());
    }

    @Test
    void cursorColumnUsesTabsAndWideCharacters() throws IOException {
        Path file = file("unicode.txt", "\t你好x\n1234567890");
        EmacsSession session = session(file);

        // 起始 tab 视觉宽度 8；向右移动一个字符后位于“你”之前。
        press(session, 'f');
        assertEquals(1, session.charOffset());
        assertEquals(8, session.visualColumn());
        session.moveVertical(1);
        assertEquals(1, session.lineIndex());
        assertEquals(8, session.charOffset());
        session.moveVertical(-1);
        assertEquals(0, session.lineIndex());
        assertEquals(1, session.charOffset());
    }
}
