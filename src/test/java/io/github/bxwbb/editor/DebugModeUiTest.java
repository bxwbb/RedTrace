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

class DebugModeUiTest {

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

    @Test
    void ctrlCCtrlDEntersDebugModeAndCtrlCCtrlQReturnsToNormalMode() throws IOException {
        EmacsSession session = session(write("debug.mcfunction", "say one\nsay two\n"));
        assertFalse(session.isDebugMode());
        Screen normal = EmacsRenderer.render(session, 24, 80);
        assertTrue(normal.plainLine(22).startsWith("-- NORMAL --  -:---  debug.mcfunction"),
                normal.plainLine(22));
        assertTrue(normal.lines().get(22).startsWith(EmacsRenderer.NORMAL_MODE_STYLE));
        assertTrue(normal.lines().get(22).contains(EmacsRenderer.RESET + EmacsRenderer.REVERSE_VIDEO));
        assertTrue(normal.plainLine(23).startsWith("Opened "), normal.plainLine(23));

        press(session, 'c');
        assertEquals(EmacsSession.InputMode.PREFIX_C_C, session.mode());
        press(session, 'd');
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertTrue(session.isDebugMode());
        assertEquals("Entered debug mode", session.message());
        Screen debug = EmacsRenderer.render(session, 24, 80);
        assertTrue(debug.plainLine(22).startsWith("-- DEBUG --  -:---  debug.mcfunction"), debug.plainLine(22));
        assertTrue(debug.lines().get(22).startsWith(EmacsRenderer.DEBUG_MODE_STYLE));
        assertTrue(debug.plainLine(23).startsWith("Entered debug mode"), debug.plainLine(23));

        press(session, 'c', 'd');
        assertTrue(session.isDebugMode());
        assertEquals("Already in debug mode", session.message());

        press(session, 'c', 'q');
        assertFalse(session.isDebugMode());
        assertEquals("Returned to normal mode", session.message());
        Screen back = EmacsRenderer.render(session, 24, 80);
        assertTrue(back.plainLine(22).startsWith("-- NORMAL --  -:---  debug.mcfunction"), back.plainLine(22));
        assertTrue(back.plainLine(23).startsWith("Returned to normal mode"), back.plainLine(23));
        assertFalse(back.plainLine(22).contains("-- DEBUG --"));

        press(session, 'c', 'q');
        assertFalse(session.isDebugMode());
        assertEquals("Not in debug mode", session.message());
    }

    @Test
    void ctrlCPrefixListsCurrentRunAndDebugKeysAndRemovedCommandsAreUndefined() throws IOException {
        Path file = write("removed.mcfunction", "say one\nsay two\n");
        EmacsSession session = session(file);
        String before = Files.readString(file, StandardCharsets.UTF_8);

        press(session, 'c');
        Screen prefix = EmacsRenderer.render(session, 24, 100);
        String echo = prefix.plainLine(23).stripTrailing();
        assertTrue(echo.startsWith("C-c-"), echo);
        assertTrue(prefix.plainLine(22).startsWith("-- NORMAL --"), prefix.plainLine(22));
        assertTrue(echo.contains("C-r Run"), echo);
        assertTrue(echo.contains("s Save"), echo);
        assertTrue(echo.contains("i Into"), echo);
        assertTrue(echo.contains("n Continue"), echo);
        assertFalse(echo.contains("C-s"), echo);
        assertTrue(echo.contains("C-d Debug"), echo);
        assertTrue(echo.contains("C-q Exit"), echo);
        assertTrue(echo.contains("C-g Cancel"), echo);
        assertFalse(echo.contains("Print"), echo);
        press(session, 'g');

        for (char second : new char[]{'c', 'p'}) {
            press(session, 'c', second);
            assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
            assertEquals("C-c " + KeyEvent.ctrl(second).describe() + " is undefined", session.message());
            assertFalse(session.isDebugMode());
        }
        press(session, 'c', 's');
        assertEquals("(No changes need to be saved)", session.message());
        press(session, 'c', 'n');
        assertEquals("No active debug session", session.message());
        assertFalse(session.isDebugMode());
        for (char second : new char[]{'c', 'p'}) {
            press(session, 'c');
            type(session, String.valueOf(second));
            assertEquals("C-c " + second + " is undefined", session.message());
            assertFalse(session.isDebugMode());
        }
        press(session, 'c');
        type(session, "s");
        assertEquals("(No changes need to be saved)", session.message());
        press(session, 'c');
        type(session, "n");
        assertEquals("No active debug session", session.message());
        press(session, 'c');
        type(session, "i");
        assertEquals("No active debug session", session.message());
        press(session, 'c');
        session.handleKey(KeyEvent.character('\t'));
        assertEquals("No active debug session", session.message());
        press(session, 'c', 'i');
        assertEquals("No active debug session", session.message());

        assertEquals(before, Files.readString(file, StandardCharsets.UTF_8));
        assertFalse(session.buffer().isModified());
        Screen after = EmacsRenderer.render(session, 24, 80);
        assertTrue(after.plainLine(22).startsWith("-- NORMAL --"), after.plainLine(22));
    }

    @Test
    void debugModeIsOnlyAStateAndDoesNotBlockEditingOrSaving() throws IOException {
        Path file = write("editable-in-debug.mcfunction", "say one\n");
        EmacsSession session = session(file);
        press(session, 'c', 'd');
        assertTrue(session.isDebugMode());

        type(session, "X");
        assertEquals("Xsay one", session.buffer().line(0));
        assertTrue(session.buffer().isModified());
        Screen edited = EmacsRenderer.render(session, 24, 80);
        assertTrue(edited.plainLine(22).startsWith("-- DEBUG --  -:**-  editable-in-debug.mcfunction"),
                edited.plainLine(22));
        assertTrue(edited.plainLine(22).contains("[RW]"), edited.plainLine(22));

        press(session, 'x');
        type(session, "s");
        assertTrue(session.isDebugMode());
        assertFalse(session.buffer().isModified());
        assertEquals("Xsay one\n", Files.readString(file, StandardCharsets.UTF_8));

        press(session, 'c', 'q');
        assertFalse(session.isDebugMode());
        assertEquals("Returned to normal mode", session.message());
    }
}
