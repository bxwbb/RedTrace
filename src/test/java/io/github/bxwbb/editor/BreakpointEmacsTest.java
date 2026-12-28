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

class BreakpointEmacsTest {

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

    private static void ctrlXSpace(EmacsSession session) {
        press(session, 'x');
        assertEquals(EmacsSession.InputMode.PREFIX_C_X, session.mode());
        session.handleKey(KeyEvent.character(' '));
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
    }

    private static String linePrefix(EmacsSession session, int line, boolean breakpoint) {
        EditorWindow window = session.selectedWindow();
        int markerWidth = EmacsRenderer.breakpointGutterWidth();
        int numberWidth = EmacsRenderer.totalGutterWidth(window) - markerWidth;
        int number = line == window.lineIndex ? line + 1 : Math.abs(line - window.lineIndex);
        String numberText = Integer.toString(number);
        String marker = breakpoint ? "●" + " ".repeat(markerWidth - 1) : " ".repeat(markerWidth);
        return " ".repeat(Math.max(0, numberWidth - 1 - numberText.length()))
                + numberText + " " + marker;
    }

    @Test
    void ctrlXSpaceTogglesBreakpointOnCurrentMcfunctionLineWithRedGutterDot() throws IOException {
        Path file = write("demo.mcfunction", "say one\nsay two\nsay three\n");
        EmacsSession session = session(file);
        int gutter = EmacsRenderer.totalGutterWidth(session.selectedWindow());

        assertTrue(session.supportsBreakpoints());
        assertFalse(session.hasBreakpointAt(0));

        ctrlXSpace(session);
        assertTrue(session.hasBreakpointAt(0));
        assertTrue(session.message().contains("Breakpoint set at demo.mcfunction:1"));
        Screen marked = EmacsRenderer.render(session, 10, 80);
        String raw0 = marked.lines().getFirst();
        assertTrue(raw0.contains("\u001b[38;2;243;139;168m●"), raw0);
        assertTrue(marked.plainLine(0).startsWith(linePrefix(session, 0, true)), marked.plainLine(0));
        assertTrue(marked.plainLine(1).startsWith(linePrefix(session, 1, false) + "say two"),
                marked.plainLine(1));
        assertFalse(marked.plainLine(1).startsWith("●"));
        assertEquals(gutter, marked.cursorColumn());

        // 移动后在新行设置断点；两行都有圆点。
        press(session, 'n');
        ctrlXSpace(session);
        assertTrue(session.hasBreakpointAt(1));
        assertTrue(session.message().contains("Breakpoint set at demo.mcfunction:2"));
        Screen two = EmacsRenderer.render(session, 10, 80);
        assertTrue(two.plainLine(0).startsWith(linePrefix(session, 0, true)), two.plainLine(0));
        assertTrue(two.plainLine(1).startsWith(linePrefix(session, 1, true)), two.plainLine(1));
        assertEquals(gutter, two.cursorColumn());

        // 同一行再按 C-x space 清除断点。
        ctrlXSpace(session);
        assertFalse(session.hasBreakpointAt(1));
        assertTrue(session.message().contains("Breakpoint cleared at demo.mcfunction:2"));
        Screen cleared = EmacsRenderer.render(session, 10, 80);
        assertTrue(cleared.plainLine(0).startsWith(linePrefix(session, 0, true)), cleared.plainLine(0));
        assertFalse(cleared.plainLine(1).startsWith("●"));
        assertTrue(cleared.plainLine(1).startsWith(linePrefix(session, 1, false) + "say two"),
                cleared.plainLine(1));

        // 再按一次重新设置回来。
        ctrlXSpace(session);
        assertTrue(session.hasBreakpointAt(1));
    }

    @Test
    void breakpointsAreStoredPerFileAndSurviveFindFileSwitching() throws IOException {
        Path first = write("first.mcfunction", "say first-a\nsay first-b\n");
        Path second = write("second.mcfunction", "say second-a\nsay second-b\n");
        EmacsSession session = session(first);

        ctrlXSpace(session);
        press(session, 'n');
        ctrlXSpace(session);
        assertTrue(session.hasBreakpointAt(0));
        assertTrue(session.hasBreakpointAt(1));

        assertTrue(session.openFile(second.toString()));
        assertFalse(session.hasBreakpointAt(0));
        assertFalse(session.hasBreakpointAt(1));
        ctrlXSpace(session);
        assertTrue(session.hasBreakpointAt(0));
        assertFalse(session.hasBreakpointAt(1));

        assertTrue(session.openFile(first.toString()));
        assertTrue(session.hasBreakpointAt(0));
        assertTrue(session.hasBreakpointAt(1));
        Screen firstAgain = EmacsRenderer.render(session, 10, 80);
        assertTrue(firstAgain.plainLine(0).contains("●"), firstAgain.plainLine(0));
        assertTrue(firstAgain.plainLine(1).contains("●"), firstAgain.plainLine(1));

        assertTrue(session.openFile(second.toString()));
        Screen secondAgain = EmacsRenderer.render(session, 10, 80);
        assertTrue(secondAgain.plainLine(0).contains("●"), secondAgain.plainLine(0));
        assertFalse(secondAgain.plainLine(1).contains("●"), secondAgain.plainLine(1));
    }

    @Test
    void debugOperationsAreRejectedOutsideMcfunctionFiles() throws IOException {
        Path txt = write("notes.txt", "say one\nsay two\n");
        EmacsSession text = session(txt);
        assertFalse(text.supportsBreakpoints());
        ctrlXSpace(text);
        assertEquals("Breakpoints are only supported in .mcfunction files", text.message());
        assertFalse(text.hasBreakpointAt(0));
        Screen textScreen = EmacsRenderer.render(text, 10, 80);
        assertFalse(textScreen.plainLine(0).startsWith("●"));
        assertFalse(textScreen.lines().getFirst().contains("\u001b[38;2;243;139;168m●"));

        EmacsSession scratch = new EmacsSession(EditorBuffer.scratch());
        scratch.resize(24, 80);
        assertFalse(scratch.supportsBreakpoints());
        ctrlXSpace(scratch);
        assertEquals("Breakpoints are only supported in .mcfunction files", scratch.message());
        assertFalse(scratch.hasBreakpointAt(0));

        Path folder = tempDir.resolve("folder");
        Files.createDirectories(folder);
        write("folder/inside.mcfunction", "say inside\n");
        EmacsSession directory = new EmacsSession(EditorBuffer.openDirectory(folder));
        directory.resize(24, 80);
        assertFalse(directory.supportsBreakpoints());
        ctrlXSpace(directory);
        assertEquals("Breakpoints are only supported in .mcfunction files", directory.message());
        assertTrue(directory.buffer().isDirectoryListing());
        Screen dirScreen = EmacsRenderer.render(directory, 12, 80);
        for (int row = 0; row < 8; row++) {
            assertFalse(dirScreen.plainLine(row).startsWith("●"));
            assertFalse(dirScreen.lines().get(row).contains("\u001b[38;2;243;139;168m●"));
        }
    }

    @Test
    void breakpointGutterSurvivesSoftWrapAndKeepsCursorInsideScreen() throws IOException {
        String line = "execute if data storage t:d very_long_resource_path_that_forces_scroll run say \"hello\"";
        Path file = write("long.mcfunction", line + "\n");
        EmacsSession session = session(file);
        ctrlXSpace(session);
        session.resize(10, 24);
        int gutter = EmacsRenderer.totalGutterWidth(session.selectedWindow());

        Screen before = EmacsRenderer.render(session, 10, 24);
        String plain = before.plainLine(0);
        assertEquals(24, plain.length());
        assertTrue(plain.startsWith(linePrefix(session, 0, true)), plain);
        assertTrue(before.lines().getFirst().contains("\u001b[38;2;243;139;168m●"));

        session.moveEndOfLine();
        Screen screen = EmacsRenderer.render(session, 10, 24);
        assertTrue(screen.cursorRow() > 0, "长行应软换行到后续视觉行");
        assertTrue(screen.cursorColumn() >= gutter && screen.cursorColumn() < 24);
        assertTrue(screen.plainLine(0).startsWith(linePrefix(session, 0, true)),
                "断点行号与圆点应保留在首个视觉行");
        assertTrue(screen.lines().getFirst().contains("\u001b[38;2;243;139;168m●"));
    }
}
