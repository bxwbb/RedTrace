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

class SyntaxHighlightingRendererTest {

    private static final String COMMAND = "\u001b[1;38;2;137;180;250m";
    private static final String KEYWORD = "\u001b[38;2;203;166;247m";
    private static final String STRING = "\u001b[38;2;166;227;161m";
    private static final String NUMBER = "\u001b[38;2;250;179;135m";
    private static final String COMMENT = "\u001b[38;2;127;132;156m";
    private static final String MACRO = "\u001b[38;2;249;226;175m";

    @TempDir
    Path tempDir;

    private Path write(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void mcfunctionRowsAreStyledButTextAndCursorPositionsStayIdentical() throws IOException {
        String line = "execute if data storage t:d n run say \"hello\" # tail";
        Path file = write("colored.mcfunction", line + "\n# just a comment\nsay hello\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        Screen screen = EmacsRenderer.render(session, 8, 100);
        int gutter = EmacsRenderer.breakpointGutterWidth();
        String gutterPrefix = " ".repeat(gutter);

        String raw0 = screen.lines().getFirst();
        assertEquals(gutterPrefix + line, screen.plainLine(0).stripTrailing());
        assertTrue(raw0.contains(COMMAND + "execute"), raw0);
        assertTrue(raw0.contains(KEYWORD + "if"), raw0);
        assertTrue(raw0.contains(KEYWORD + "run"), raw0);
        assertTrue(raw0.contains(COMMAND + "say"), raw0);
        assertTrue(raw0.contains(STRING + "\"hello\""), raw0);
        assertFalse(raw0.contains(COMMENT + "# tail"), "非行首 # 不应按注释着色：" + raw0);
        assertTrue(raw0.contains("\u001b[0m"), "每个着色文本行应包含样式复位");
        assertEquals(0, screen.cursorRow());
        assertEquals(gutter, screen.cursorColumn());
        assertEquals(100, screen.plainLine(0).length());

        String raw1 = screen.lines().get(1);
        assertEquals(gutterPrefix + "# just a comment", screen.plainLine(1).stripTrailing());
        assertTrue(raw1.contains(COMMENT + "# just a comment"));
        String raw2 = screen.lines().get(2);
        assertEquals(gutterPrefix + "say hello", screen.plainLine(2).stripTrailing());
        assertTrue(raw2.contains(COMMAND + "say\u001b[0m" + STRING + " hello"));

        // mode line 左端的模式徽标以及 echo area 不应被语法高亮逻辑污染。
        String mode = screen.plainLine(6);
        assertTrue(mode.startsWith("-- NORMAL --  -:---"), mode);
        assertFalse(mode.contains("着色"));
        String echo = screen.plainLine(7);
        assertTrue(echo.startsWith("Opened "), echo);
        assertFalse(echo.contains("着色"));
    }

    @Test
    void nonMcfunctionFilesAndDirectoryListingsRemainUnstyled() throws IOException {
        String line = "execute if data storage t:d n run say \"hello\" 123 # tail";
        Path txt = write("notes.txt", line + "\n");
        EmacsSession textSession = new EmacsSession(EditorBuffer.open(txt));
        Screen textScreen = EmacsRenderer.render(textSession, 6, 100);
        assertFalse(textScreen.lines().getFirst().contains("\u001b["), textScreen.lines().getFirst());
        assertEquals(line, textScreen.plainLine(0).stripTrailing());

        write("listing/script.mcfunction", "say hi\n");
        write("listing/readme.txt", "text\n");
        EmacsSession dirSession = new EmacsSession(EditorBuffer.openDirectory(tempDir.resolve("listing")));
        Screen dirScreen = EmacsRenderer.render(dirSession, 8, 100);
        String diredMode = dirScreen.plainLine(6);
        assertTrue(diredMode.startsWith("-- DIRED --"), diredMode);
        assertTrue(dirScreen.plainLine(7).startsWith("Opened directory "));
        for (int row = 0; row < 6; row++) {
            assertFalse(dirScreen.lines().get(row).contains("\u001b["),
                    "目录列表在 row=" + row + " 应保持无样式");
        }
    }

    @Test
    void softPaletteHasDistinctNumberAndMacroColors() throws IOException {
        Path file = write("palette.mcfunction",
                "data modify storage t:d n compute add value $(amount) 42\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        Screen screen = EmacsRenderer.render(session, 6, 120);
        String raw = screen.lines().getFirst();

        assertTrue(raw.contains(COMMAND + "data"), raw);
        assertTrue(raw.contains(KEYWORD + "modify"), raw);
        assertTrue(raw.contains(MACRO + "$(amount)"), raw);
        assertTrue(raw.contains(NUMBER + "42"), raw);
        assertTrue(raw.contains(KEYWORD + "compute"), raw);
        assertTrue(raw.contains(KEYWORD + "add"), raw);
        assertTrue(raw.contains(KEYWORD + "value"), raw);
    }

    @Test
    void highlightedTextSurvivesHorizontalScrolling() throws IOException {
        String line = "execute if data storage t:d very_long_resource_path_that_forces_scroll run say \"hello\"";
        Path file = write("scroll.mcfunction", line + "\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.resize(6, 24);
        session.moveEndOfLine();
        Screen screen = EmacsRenderer.render(session, 6, 24);

        assertTrue(session.leftColumn() > 0);
        String raw = screen.lines().getFirst();
        int gutter = EmacsRenderer.breakpointGutterWidth();
        String expectedPlain = DisplayWidth.renderRange(line, session.leftColumn(),
                session.viewportColumns());
        assertEquals(" ".repeat(gutter) + expectedPlain, screen.plainLine(0));
        assertTrue(raw.contains("\u001b["), "滚动后可见的 say/字符串仍应有样式");
        assertTrue(raw.contains(STRING + "\"hello\"") || raw.contains(STRING + "\"hell"),
                "滚动窗口应保留字符串高亮：" + raw);
        assertEquals(gutter + session.visualColumn() - session.leftColumn(), screen.cursorColumn());
    }
}
