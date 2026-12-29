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
    private static final String MACRO = "\u001b[30;48;2;249;226;175m";
    private static final String BLOCK_ID = "\u001b[38;2;148;226;213m";
    private static final String BLOCK_STATE = "\u001b[1;38;2;137;220;235m";
    private static final String ENTITY_ID = "\u001b[38;2;245;194;231m";
    private static final String SELECTOR = "\u001b[38;2;148;226;213m";
    private static final String SELECTOR_KEY = "\u001b[38;2;203;166;247m";
    private static final String SELECTOR_VALUE = "\u001b[38;2;166;227;161m";

    @TempDir
    Path tempDir;

    private Path write(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.createDirectories(file.getParent());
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

    @Test
    void mcfunctionRowsAreStyledButTextAndCursorPositionsStayIdentical() throws IOException {
        String line = "execute if data storage t:d n run say \"hello\" # tail";
        Path file = write("colored.mcfunction", line + "\n# just a comment\nsay hello\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        Screen screen = EmacsRenderer.render(session, 8, 100);
        int gutter = EmacsRenderer.totalGutterWidth(session.selectedWindow());

        String raw0 = screen.lines().getFirst();
        assertEquals(linePrefix(session, 0) + line, screen.plainLine(0).stripTrailing());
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
        assertEquals(linePrefix(session, 1) + "# just a comment", screen.plainLine(1).stripTrailing());
        assertTrue(raw1.contains(COMMENT + "# just a comment"));
        String raw2 = screen.lines().get(2);
        assertEquals(linePrefix(session, 2) + "say hello", screen.plainLine(2).stripTrailing());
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
        String textRaw = textScreen.lines().getFirst();
        assertFalse(textRaw.contains(COMMAND), textRaw);
        assertFalse(textRaw.contains(KEYWORD), textRaw);
        assertFalse(textRaw.contains(STRING), textRaw);
        assertFalse(textRaw.contains(NUMBER), textRaw);
        assertFalse(textRaw.contains(COMMENT), textRaw);
        assertFalse(textRaw.contains(MACRO), textRaw);
        assertEquals(linePrefix(textSession, 0) + line, textScreen.plainLine(0).stripTrailing());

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
    void macroPrefixAndPlaceholdersUseInverseMacroColors() throws IOException {
        String line = "$say hello $(name)";
        Path file = write("macro-inverse.mcfunction", line + "\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        Screen screen = EmacsRenderer.render(session, 6, 120);
        String raw = screen.lines().getFirst();

        assertTrue(raw.contains(MACRO + "$"), raw);
        assertTrue(raw.contains(MACRO + "$(name)"), raw);
        assertTrue(MACRO.contains("48;2;249;226;175"), "反色应为淡黄背景、黑色文字");
        assertTrue(MACRO.startsWith("\u001b[30;"), MACRO);
        assertEquals(linePrefix(session, 0) + line, screen.plainLine(0).stripTrailing());
    }

    @Test
    void highlightedTextSurvivesSoftWrap() throws IOException {
        String line = "execute if data storage t:d very_long_resource_path_that_forces_scroll run say \"hello\"";
        Path file = write("scroll.mcfunction", line + "\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.resize(10, 24);
        session.moveEndOfLine();
        Screen screen = EmacsRenderer.render(session, 10, 24);

        int gutter = EmacsRenderer.totalGutterWidth(session.selectedWindow());
        String joined = "";
        String raw = "";
        int wrappedRows = EmacsRenderer.wrappedRowCount(session.selectedWindow(), 0);
        for (int row = 0; row < wrappedRows; row++) {
            String plainRow = screen.plainLine(row);
            assertEquals(24, plainRow.length());
            if (row == 0) {
                assertTrue(plainRow.startsWith(linePrefix(session, 0)), plainRow);
            } else {
                assertTrue(plainRow.substring(0, gutter).isBlank(), plainRow);
            }
            joined += plainRow.substring(gutter).stripTrailing();
            raw += screen.lines().get(row);
        }
        assertEquals(line, joined, "软换行展开后应还原整行文本");
        assertTrue(raw.contains(STRING + "\"hello"),
                "软换行后字符串高亮应保留：" + raw);
        int firstStringStyle = raw.indexOf(STRING);
        assertTrue(raw.indexOf(STRING, firstStringStyle + 1) > 0,
                "字符串被软换行拆开后两段仍应保留高亮：" + raw);
        assertTrue(screen.cursorRow() > 0, "光标应落在换行后的视觉行");
        assertTrue(screen.cursorColumn() >= gutter && screen.cursorColumn() < 24);
    }

    @Test
    void blockTestSubcommandRendersCoordinateBlockAndStateColors() throws IOException {
        String line = "execute unless block ~ ~ ~ water[level=0] run say no";
        Path file = write("block.mcfunction", line + "\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        Screen screen = EmacsRenderer.render(session, 8, 120);
        String raw = screen.lines().getFirst();

        assertTrue(raw.contains(KEYWORD + "block"), raw);
        assertTrue(raw.contains(NUMBER + "~"), raw);
        assertTrue(raw.contains(BLOCK_ID + "water"), raw);
        assertTrue(raw.contains(BLOCK_STATE + "level"), raw);
        assertTrue(raw.contains(NUMBER + "0"), raw);
        assertEquals(linePrefix(session, 0) + line, screen.plainLine(0).stripTrailing());
    }

    @Test
    void summonCommandRendersEntityAndNbtColors() throws IOException {
        String line = "execute positioned ~ ~ ~ summon minecraft:acacia_boat run say hi";
        Path file = write("summon.mcfunction", line + "\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        Screen screen = EmacsRenderer.render(session, 8, 120);
        String raw = screen.lines().getFirst();

        assertTrue(raw.contains(COMMAND + "summon"), raw);
        assertTrue(raw.contains(ENTITY_ID + "minecraft:acacia_boat"), raw);
        assertTrue(raw.contains(NUMBER + "~"), raw);
        assertEquals(linePrefix(session, 0) + line, screen.plainLine(0).stripTrailing());

        String nbtLine = "summon acacia_boat {CustomName:'\"Probe\"',NoAI:1b}";
        Path nbtFile = write("summon-nbt.mcfunction", nbtLine + "\n");
        EmacsSession nbtSession = new EmacsSession(EditorBuffer.open(nbtFile));
        String nbtRaw = EmacsRenderer.render(nbtSession, 8, 120).lines().getFirst();
        assertTrue(nbtRaw.contains(ENTITY_ID + "acacia_boat"), nbtRaw);
        assertTrue(nbtRaw.contains(BLOCK_STATE + "CustomName"), nbtRaw);
        assertTrue(nbtRaw.contains(STRING + "'\"Probe\"'"), nbtRaw);
        assertTrue(nbtRaw.contains(NUMBER + "1b"), nbtRaw);
    }

    @Test
    void positionedFormsRenderCoordinatesAndSelectorColors() throws IOException {
        String line = "execute positioned ~ ~ ~ positioned as @e[type=pig] run say hi";
        Path file = write("positioned.mcfunction", line + "\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        Screen screen = EmacsRenderer.render(session, 8, 140);
        String raw = screen.lines().getFirst();

        assertTrue(raw.contains(KEYWORD + "positioned"), raw);
        assertTrue(raw.contains(NUMBER + "~"), raw);
        assertTrue(raw.contains(KEYWORD + "as"), raw);
        assertTrue(raw.contains(SELECTOR + "@e"), raw);
        assertTrue(raw.contains(SELECTOR_KEY + "type"), raw);
        assertTrue(raw.contains(SELECTOR_VALUE + "pig"), raw);
        assertEquals(linePrefix(session, 0) + line, screen.plainLine(0).stripTrailing());
    }
}
