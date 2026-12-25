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

    @Test
    void ctrlXSpaceTogglesBreakpointOnCurrentMcfunctionLineWithRedGutterDot() throws IOException {
        Path file = write("demo.mcfunction", "say one\nsay two\nsay three\n");
        EmacsSession session = session(file);
        int gutter = EmacsRenderer.breakpointGutterWidth();

        assertTrue(session.supportsBreakpoints());
        assertFalse(session.hasBreakpointAt(0));

        ctrlXSpace(session);
        assertTrue(session.hasBreakpointAt(0));
        assertTrue(session.message().contains("Breakpoint set at demo.mcfunction:1"));
        Screen marked = EmacsRenderer.render(session, 10, 80);
        String raw0 = marked.lines().getFirst();
        assertTrue(raw0.contains("\u001b[38;2;243;139;168m●"), raw0);
        assertTrue(marked.plainLine(0).startsWith("●"), marked.plainLine(0));
        assertTrue(marked.plainLine(1).startsWith(" ".repeat(gutter) + "say two"));
        assertFalse(marked.plainLine(1).startsWith("●"));
        assertEquals(gutter, marked.cursorColumn());

        // 移动后在新行设置断点；两行都有圆点。
        press(session, 'n');
        ctrlXSpace(session);
        assertTrue(session.hasBreakpointAt(1));
        assertTrue(session.message().contains("Breakpoint set at demo.mcfunction:2"));
        Screen two = EmacsRenderer.render(session, 10, 80);
        assertTrue(two.plainLine(0).startsWith("●"));
        assertTrue(two.plainLine(1).startsWith("●"));
        assertEquals(gutter, two.cursorColumn());

        // 同一行再按 C-x space 清除断点。
        ctrlXSpace(session);
        assertFalse(session.hasBreakpointAt(1));
        assertTrue(session.message().contains("Breakpoint cleared at demo.mcfunction:2"));
        Screen cleared = EmacsRenderer.render(session, 10, 80);
        assertTrue(cleared.plainLine(0).startsWith("●"));
        assertFalse(cleared.plainLine(1).startsWith("●"));
        assertTrue(cleared.plainLine(1).startsWith(" ".repeat(gutter) + "say two"));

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
        assertTrue(firstAgain.plainLine(0).startsWith("●"));
        assertTrue(firstAgain.plainLine(1).startsWith("●"));

        assertTrue(session.openFile(second.toString()));
        Screen secondAgain = EmacsRenderer.render(session, 10, 80);
        assertTrue(secondAgain.plainLine(0).startsWith("●"));
        assertFalse(secondAgain.plainLine(1).startsWith("●"));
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
    void breakpointGutterSurvivesHorizontalScrollAndKeepsCursorInsideScreen() throws IOException {
        String line = "execute if data storage t:d very_long_resource_path_that_forces_scroll run say \"hello\"";
        Path file = write("long.mcfunction", line + "\n");
        EmacsSession session = session(file);
        ctrlXSpace(session);
        session.resize(6, 24);
        session.moveEndOfLine();
        Screen screen = EmacsRenderer.render(session, 6, 24);
        int gutter = EmacsRenderer.breakpointGutterWidth();

        String plain = screen.plainLine(0);
        assertEquals(24, plain.length());
        assertTrue(plain.startsWith("●"), plain);
        assertTrue(screen.lines().getFirst().contains("\u001b[38;2;243;139;168m●"));
        assertTrue(session.leftColumn() > 0);
        assertEquals(gutter + session.visualColumn() - session.leftColumn(), screen.cursorColumn());
        assertTrue(screen.cursorColumn() >= gutter && screen.cursorColumn() < 24);
    }
}
