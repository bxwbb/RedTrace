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

class EmacsRendererTest {

    @TempDir
    Path tempDir;

    private Path file(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static String linePrefix(EmacsSession session, int line) {
        EditorWindow window = session.selectedWindow();
        int marker = window.buffer().isMcFunction() ? EmacsRenderer.breakpointGutterWidth() : 0;
        int numberWidth = EmacsRenderer.totalGutterWidth(window) - marker;
        int number = line == window.lineIndex ? line + 1 : Math.abs(line - window.lineIndex);
        String text = Integer.toString(number);
        return " ".repeat(Math.max(0, numberWidth - 1 - text.length())) + text + " "
                + " ".repeat(marker);
    }

    private static void clearMinibuffer(EmacsSession session) {
        session.handleKey(KeyEvent.ctrl('a'));
        while (!session.minibuffer().isEmpty()) {
            session.handleKey(KeyEvent.special(KeyEvent.Kind.DELETE));
        }
    }

    @Test
    void rendersSingleTextWindowModeLineAndEchoArea() throws IOException {
        Path file = file("demo.mcfunction", "say hi\nsecond line\nthird\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        Screen screen = EmacsRenderer.render(session, 8, 80);
        int gutter = EmacsRenderer.totalGutterWidth(session.selectedWindow());

        assertEquals(8, screen.lines().size());
        assertEquals(linePrefix(session, 0) + "say hi", screen.plainLine(0).stripTrailing());
        assertEquals(linePrefix(session, 1) + "second line", screen.plainLine(1).stripTrailing());
        assertEquals(linePrefix(session, 2) + "third", screen.plainLine(2).stripTrailing());
        // 文件末尾换行产生的空逻辑行仍带行号栏。
        assertEquals(linePrefix(session, 3).stripTrailing(), screen.plainLine(3).stripTrailing());
        assertEquals(80, screen.plainLine(0).length());
        assertEquals(80, screen.plainLine(4).length());

        String modeLine = screen.plainLine(6);
        assertTrue(modeLine.startsWith("-- NORMAL --  -:---  demo.mcfunction"));
        assertFalse(modeLine.contains("Fundamental"));
        assertTrue(modeLine.contains("All L1 C0"));
        assertTrue(modeLine.contains("[RW]"));
        assertEquals(80, modeLine.length());
        assertTrue(screen.lines().get(6).startsWith(EmacsRenderer.NORMAL_MODE_STYLE));
        assertTrue(screen.lines().get(6).contains(EmacsRenderer.RESET + EmacsRenderer.REVERSE_VIDEO));
        assertTrue(screen.lines().get(6).endsWith(EmacsRenderer.RESET));

        assertTrue(screen.plainLine(7).startsWith("Opened "));
        assertEquals(0, screen.cursorRow());
        assertEquals(gutter, screen.cursorColumn());
        assertEquals(gutter, screen.jlineCursorPosition(80));

        session.handleKey(KeyEvent.ctrl('n'));
        session.handleKey(KeyEvent.ctrl('f'));
        Screen moved = EmacsRenderer.render(session, 8, 80);
        assertEquals(1, moved.cursorRow());
        assertEquals(gutter + 1, moved.cursorColumn());
        assertEquals(1 * 81 + gutter + 1, moved.jlineCursorPosition(80));
        assertTrue(moved.plainLine(6).contains("L2 C1"));
    }

    @Test
    void modeLineShowsTopPercentageAndBottomWhenScrolled() throws IOException {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            text.append("line ").append(i).append('\n');
        }
        EmacsSession session = new EmacsSession(EditorBuffer.open(file("many.txt", text.toString())));
        // 6 行终端 = 4 行文本窗口 + mode line + echo area

        Screen top = EmacsRenderer.render(session, 6, 60);
        assertTrue(top.plainLine(4).contains("Top L1 C0"));

        for (int i = 0; i < 10; i++) {
            session.handleKey(KeyEvent.ctrl('n'));
        }
        Screen middle = EmacsRenderer.render(session, 6, 60);
        assertTrue(middle.plainLine(4).contains("52% L11 C0"), middle.plainLine(4));

        session.moveBufferEnd();
        Screen bottom = EmacsRenderer.render(session, 6, 60);
        assertTrue(bottom.plainLine(4).contains("Bot L21 C0"), bottom.plainLine(4));
    }

    @Test
    void minibufferPromptIsRenderedAtEchoAreaAndLongInputScrollsHorizontally() throws IOException {
        EmacsSession session = new EmacsSession(EditorBuffer.scratch());
        session.handleKey(KeyEvent.ctrl('x'));
        screen(session, 8, 40);

        session.handleKey(KeyEvent.ctrl('f'));
        clearMinibuffer(session);
        Screen emptyPrompt = EmacsRenderer.render(session, 8, 40);
        assertEquals(7, emptyPrompt.cursorRow());
        assertEquals("Find file:", emptyPrompt.plainLine(7).stripTrailing());
        assertEquals("Find file: ".length(), emptyPrompt.cursorColumn());

        for (char c : "abc".toCharArray()) {
            session.handleKey(KeyEvent.character(c));
        }
        Screen typed = EmacsRenderer.render(session, 8, 40);
        assertTrue(typed.plainLine(7).startsWith("Find file: abc"));
        assertEquals("Find file: ".length() + 3, typed.cursorColumn());
        assertEquals(7, typed.cursorRow());

        for (int i = 0; i < 30; i++) {
            session.handleKey(KeyEvent.character('x'));
        }
        Screen longInput = EmacsRenderer.render(session, 8, 30);
        assertEquals(29, longInput.cursorColumn());
        assertTrue(longInput.plainLine(7).startsWith("Find file: "));
        assertEquals(30, longInput.plainLine(7).length());
        assertEquals(30, longInput.lines().get(7).length());
    }

    @Test
    void fileContentCannotInjectTerminalEscapesAndTabsAndWideTextRenderCorrectly() throws IOException {
        Path file = file("escape.txt", "\u001b[31mred\t你\nsecond");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        Screen screen = EmacsRenderer.render(session, 6, 30);

        assertEquals(linePrefix(session, 0) + "^[[31mred" + " ".repeat(7) + "你",
                screen.plainLine(0).stripTrailing());
        assertFalse(screen.plainLine(0).contains("\u001b"));
        assertTrue(screen.plainLine(0).startsWith(linePrefix(session, 0) + "^[[31mred"));
        // 当前行号本身带样式；文件内容里的 ESC 必须变成可见的 ^[，不能原样进入终端序列。
        assertFalse(screen.lines().get(0).contains("\u001b[31m"));
    }

    private static void screen(EmacsSession session, int rows, int columns) {
        EmacsRenderer.render(session, rows, columns);
    }
}
