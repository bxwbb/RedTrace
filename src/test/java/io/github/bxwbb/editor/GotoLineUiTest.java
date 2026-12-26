package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GotoLineUiTest {
    @TempDir
    Path tempDir;

    private Path linesFile(int count) throws IOException {
        StringBuilder content = new StringBuilder();
        for (int i = 1; i <= count; i++) content.append("line ").append(i).append('\n');
        Path file = tempDir.resolve("goto.mcfunction");
        Files.writeString(file, content.toString(), StandardCharsets.UTF_8);
        return file;
    }

    private static EmacsSession open(Path file, int rows, int columns) throws IOException {
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.resize(rows, columns);
        return session;
    }

    private static void openPrompt(EmacsSession session) {
        session.handleKey(KeyEvent.meta('g'));
        assertEquals(EmacsSession.InputMode.PREFIX_M_G, session.mode());
        session.handleKey(KeyEvent.character('g'));
        assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
        assertEquals("Goto line: ", session.prompt());
    }

    private static void type(EmacsSession session, String text) {
        for (int i = 0; i < text.length(); i++) session.handleKey(KeyEvent.character(text.charAt(i)));
    }

    @Test
    void mgGotoLineMovesToRequestedLineStartAndScrollsItVisible() throws IOException {
        EmacsSession session = open(linesFile(30), 10, 60);
        openPrompt(session);
        type(session, "12");
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals(11, session.lineIndex());
        assertEquals(0, session.charOffset());
        assertEquals("Line 12", session.message());
        assertTrue(session.selectedWindow().topLine > 0, "跳到底部行时应滚动窗口");
        Screen screen = EmacsRenderer.render(session, 10, 60);
        assertTrue(screen.plainLine(screen.cursorRow()).contains("line 12"));
    }

    @Test
    void mgMetaGAlsoWorksAndOutOfRangeClampsToLastLine() throws IOException {
        EmacsSession session = open(linesFile(15), 8, 60);
        session.handleKey(KeyEvent.meta('g'));
        session.handleKey(KeyEvent.meta('g'));
        assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
        type(session, "999");
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertEquals(15, session.lineIndex(), "文件末尾换行后的空行也是缓冲区的最后一行");
        assertEquals(0, session.charOffset());
        assertTrue(session.message().contains("beyond end"), session.message());
    }

    @Test
    void invalidNonPositiveInputKeepsPositionAndReportsError() throws IOException {
        EmacsSession session = open(linesFile(15), 8, 60);
        session.selectedWindow().lineIndex = 4;
        session.selectedWindow().charOffset = 3;
        openPrompt(session);
        type(session, "abc");
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertEquals(4, session.lineIndex());
        assertEquals(3, session.charOffset());
        assertEquals("Invalid line number: abc", session.message());

        openPrompt(session);
        type(session, "0");
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertEquals(4, session.lineIndex());
        assertEquals("Line number must be positive: 0", session.message());
    }

    @Test
    void ctrlGOrEscapeCancelsGotoLinePrompt() throws IOException {
        EmacsSession session = open(linesFile(15), 8, 60);
        session.handleKey(KeyEvent.meta('g'));
        session.handleKey(KeyEvent.ctrl('g'));
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals("Quit", session.message());
        assertEquals(0, session.lineIndex());

        openPrompt(session);
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ESCAPE));
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals("Quit", session.message());
    }

    @Test
    void emptyInputUsesCurrentLineLikeEmacsDefault() throws IOException {
        EmacsSession session = open(linesFile(15), 8, 60);
        session.selectedWindow().lineIndex = 4;
        session.selectedWindow().charOffset = 3;
        openPrompt(session);
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
        assertEquals(4, session.lineIndex());
        assertEquals(0, session.charOffset());
        assertEquals("Line 5", session.message());
    }
}
