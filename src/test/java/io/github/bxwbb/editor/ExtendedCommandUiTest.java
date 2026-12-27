package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExtendedCommandUiTest {
    @TempDir
    Path tempDir;

    private EmacsSession open() throws IOException {
        Path file = tempDir.resolve("commands.txt");
        Files.writeString(file, "one\ntwo\nthree\nfour\nfive\n", StandardCharsets.UTF_8);
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.resize(20, 100);
        return session;
    }

    private static void type(EmacsSession session, String text) {
        for (int i = 0; i < text.length(); i++) session.handleKey(KeyEvent.character(text.charAt(i)));
    }

    private static void enter(EmacsSession session) {
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
    }

    @Test
    void mxPromptExecutesCommandAndNestedGotoLinePrompt() throws IOException {
        EmacsSession session = open();
        session.handleKey(KeyEvent.meta('x'));
        assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
        assertEquals("M-x ", session.prompt());
        assertEquals("", session.minibuffer());

        type(session, "goto-line");
        enter(session);
        assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
        assertEquals("Goto line: ", session.prompt());
        type(session, "3");
        enter(session);
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals(2, session.lineIndex());
        assertEquals("Line 3", session.message());

        session.handleKey(KeyEvent.meta('x'));
        type(session, "end-of-buffer");
        enter(session);
        assertEquals(session.buffer().lineCount() - 1, session.lineIndex());
        session.handleKey(KeyEvent.meta('x'));
        type(session, "beginning-of-buffer");
        enter(session);
        assertEquals(0, session.lineIndex());
    }

    @Test
    void unknownCommandReportsErrorAndLeavesPositionUnchanged() throws IOException {
        EmacsSession session = open();
        session.handleKey(KeyEvent.meta('x'));
        type(session, "no-such-command");
        enter(session);
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals("Undefined command: no-such-command", session.message());
        assertEquals(0, session.lineIndex());
        assertFalse(session.isQuitRequested());
    }

    @Test
    void tabCompletesUniqueCommandAndListsAmbiguousCandidates() throws IOException {
        EmacsSession session = open();
        session.handleKey(KeyEvent.meta('x'));
        type(session, "goto-l");
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("goto-line", session.minibuffer());
        enter(session);
        assertEquals("Goto line: ", session.prompt());
        session.handleKey(KeyEvent.ctrl('g'));

        session.handleKey(KeyEvent.meta('x'));
        type(session, "split-window-");
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("Complete, but not unique", session.message());
        assertEquals("split-window-", session.minibuffer());
        session.handleKey(KeyEvent.character('\t'));
        assertTrue(session.message().contains("split-window-below"), session.message());
        assertTrue(session.message().contains("split-window-right"), session.message());
        session.handleKey(KeyEvent.ctrl('g'));

        session.handleKey(KeyEvent.meta('x'));
        type(session, "definitely-not-a-command");
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("No match", session.message());
        session.handleKey(KeyEvent.ctrl('g'));
    }

    @Test
    void commandHistoryFlipsWithCtrlPAndCtrlNAndEmptyInputRepeatsLastCommand() throws IOException {
        EmacsSession session = open();
        session.handleKey(KeyEvent.meta('x'));
        type(session, "end-of-buffer");
        enter(session);
        int lastLine = session.lineIndex();
        assertTrue(lastLine > 0);

        session.handleKey(KeyEvent.meta('x'));
        type(session, "beginning-of-buffer");
        enter(session);
        assertEquals(0, session.lineIndex());

        session.handleKey(KeyEvent.meta('x'));
        session.handleKey(KeyEvent.ctrl('p'));
        assertEquals("beginning-of-buffer", session.minibuffer());
        session.handleKey(KeyEvent.ctrl('p'));
        assertEquals("end-of-buffer", session.minibuffer());
        session.handleKey(KeyEvent.ctrl('n'));
        assertEquals("beginning-of-buffer", session.minibuffer());
        session.handleKey(KeyEvent.ctrl('n'));
        assertEquals("", session.minibuffer());

        enter(session);
        assertEquals(0, session.lineIndex());
    }

    @Test
    void mxCanInvokeRedTraceDebugAndWindowCommands() throws IOException {
        EmacsSession session = open();
        session.handleKey(KeyEvent.meta('x'));
        type(session, "toggle-debug-mode");
        enter(session);
        assertTrue(session.isDebugMode());
        session.handleKey(KeyEvent.meta('x'));
        type(session, "toggle-debug-mode");
        enter(session);
        assertFalse(session.isDebugMode());

        session.handleKey(KeyEvent.meta('x'));
        type(session, "split-window-below");
        enter(session);
        assertTrue(session.windowCount() > 1);
    }
}
