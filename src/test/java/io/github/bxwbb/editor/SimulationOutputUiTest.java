package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimulationOutputUiTest {

    @TempDir
    Path tempDir;

    private Path write(String relative, String content) throws IOException {
        Path file = tempDir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static EmacsSession session(Path file) throws IOException {
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.loadGameContext(io.github.bxwbb.simulate.GameContext.blank().withEntities(List.of(
                (io.github.bxwbb.storage.NbtCompound) io.github.bxwbb.parser.SnbtParser.parse(
                        "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}"))));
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

    private static void run(EmacsSession session) {
        press(session, 'c', 'r');
    }

    private static String text(EditorBuffer buffer) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < buffer.lineCount(); i++) {
            if (i > 0) {
                builder.append('\n');
            }
            builder.append(buffer.line(i));
        }
        return builder.toString();
    }

    @Test
    void ctrlCCtrlROpensReadOnlyOutputOnTheRightWithoutChangingFocus() throws IOException {
        Path main = write("pack/data/demo/function/main.mcfunction", """
                say hello from main
                data modify storage demo:data counter set value 2
                data get storage demo:data counter
                function demo:lib/announce
                say done
                tellraw @a {"text":"hello ","color":"gold","extra":[{"text":"tellraw"}]}
                """);
        write("pack/data/demo/function/lib/announce.mcfunction", """
                say from helper
                data get storage demo:data counter
                """);
        EmacsSession session = session(main);
        press(session, 'n');
        assertEquals(1, session.lineIndex());
        EditorWindow origin = session.selectedWindow();
        EditorBuffer source = origin.buffer();

        run(session);

        assertEquals(2, session.windowCount());
        List<EditorWindow> windows = session.windows();
        assertSame(origin, windows.get(0));
        assertSame(origin, session.selectedWindow(), "运行后焦点必须留在原窗口");
        assertSame(source, origin.buffer());
        assertEquals(1, session.lineIndex(), "原窗口光标位置不应移动");
        assertEquals(0, session.charOffset());

        EditorWindow outputWindow = windows.get(1);
        EditorBuffer output = outputWindow.buffer();
        assertNotSame(outputWindow, session.selectedWindow());
        assertEquals("*RedTrace Output*", output.displayName());
        assertTrue(output.path().isEmpty());
        assertTrue(output.isReadOnly());
        assertFalse(output.isEditable());
        assertFalse(output.isDirectoryListing());
        assertFalse(output.isMcFunction());
        assertFalse(output.isModified());
        assertFalse(outputWindow.buffer() == source);
        assertEquals(39 - EmacsRenderer.breakpointGutterWidth(), origin.viewportColumns());
        assertEquals(40, outputWindow.viewportColumns());

        String report = text(output);
        assertTrue(report.startsWith("RedTrace simulation run\n"), report);
        assertTrue(report.contains("Status: OK\n"), report);
        assertTrue(report.contains("Commands: 8  Failed: 0\n"), report);
        assertTrue(report.contains("hello from main\n"), report);
        assertTrue(report.contains("from helper\n"), report);
        assertTrue(report.contains("done\n"), report);
        assertTrue(report.contains("hello tellraw\n"), report);
        assertTrue(report.contains("[数据] counter = 2\n"), report);
        assertTrue(session.message().startsWith("Simulation finished: commands=8;"), session.message());

        Screen screen = EmacsRenderer.render(session, 24, 80);
        String modeLines = screen.plainLine(22);
        assertTrue(modeLines.contains("*RedTrace Output"), modeLines);
        assertEquals('│', screen.plainLine(0).charAt(39));
        assertEquals(1, screen.cursorRow(), "屏幕光标仍在左侧源窗口");
        assertEquals(EmacsRenderer.totalGutterWidth(origin), screen.cursorColumn());
        Screen wide = EmacsRenderer.render(session, 24, 120);
        String wideModeLines = wide.plainLine(22);
        assertEquals('│', wideModeLines.charAt(59));
        assertTrue(wideModeLines.substring(60).contains("[RO]"), wideModeLines);

        // 结果窗口只读：输入、保存、另存为都不会改动它或磁盘。
        press(session, 'x');
        type(session, "o");
        assertSame(outputWindow, session.selectedWindow());
        type(session, "X");
        assertEquals("Buffer is read-only", session.message());
        assertEquals(report, text(output));
        assertFalse(output.isModified());
        press(session, 'x');
        type(session, "s");
        assertEquals("Buffer is read-only", session.message());
        press(session, 'x', 'w');
        assertEquals("Buffer is read-only", session.message());
    }

    @Test
    void successfulRunReusesTheSameOutputWindowAndRefreshesItsContents() throws IOException {
        Path main = write("pack/data/demo/function/reuse.mcfunction", "say first run\n");
        EmacsSession session = session(main);
        EditorWindow origin = session.selectedWindow();
        run(session);
        assertEquals(2, session.windowCount());
        EditorWindow outputWindow = session.windows().get(1);
        EditorBuffer firstOutput = outputWindow.buffer();
        assertTrue(text(firstOutput).contains("first run\n"));

        Files.writeString(main, "say second run\ndata get storage missing:data n\n", StandardCharsets.UTF_8);
        assertTrue(session.openFile(main.toString()));
        assertSame(origin, session.selectedWindow());

        run(session);
        assertEquals(2, session.windowCount(), "重复运行应复用右侧结果窗口而不是继续拆分");
        assertSame(origin, session.selectedWindow(), "重新运行后焦点仍在原窗口");
        assertSame(outputWindow, session.windows().get(1));
        assertNotSame(firstOutput, outputWindow.buffer());
        assertTrue(text(firstOutput).contains("first run\n"), "旧的报告对象保持不变");
        String second = text(outputWindow.buffer());
        assertFalse(second.contains("first run"), second);
        assertTrue(second.contains("second run\n"), second);
        assertTrue(second.contains("[错误]"), second);
        assertTrue(second.contains("Status: completed with errors\n"), second);
        assertTrue(second.contains("Commands: 2  Failed: 1\n"), second);
        assertTrue(session.message().startsWith("Simulation finished with 1 failed command(s);"), session.message());
        assertSame(origin, session.selectedWindow());
    }

    @Test
    void commandErrorsAndFatalParseErrorsAppearInOutputBuffer() throws IOException {
        Path main = write("pack/data/demo/function/errors.mcfunction", """
                say before
                data get storage missing:data n
                tellraw @a {"text":
                say after
                """);
        EmacsSession session = session(main);
        run(session);
        assertEquals(2, session.windowCount());
        String report = text(session.windows().get(1).buffer());
        assertTrue(report.contains("before\n"), report);
        assertTrue(report.contains("[错误]"), report);
        assertTrue(report.contains("missing:data"), report);
        assertTrue(report.contains("tellraw 的 JSON 文本组件无效"), report);
        assertTrue(report.contains("after\n"), report);
        assertTrue(report.contains("Status: completed with errors\n"), report);
        assertTrue(report.contains("Commands: 4  Failed: 2\n"), report);
        assertTrue(session.message().startsWith("Simulation finished with 2 failed command(s);"), session.message());

        Path broken = write("pack/data/demo/function/broken.mcfunction", "data modify storage\n");
        EmacsSession brokenSession = session(broken);
        run(brokenSession);
        assertEquals(2, brokenSession.windowCount(), "语法错误也应在结果窗口显示");
        assertSame(brokenSession.windows().get(0), brokenSession.selectedWindow());
        String brokenReport = text(brokenSession.windows().get(1).buffer());
        assertTrue(brokenReport.contains("Status: aborted: 语法错误\n"), brokenReport);
        assertTrue(brokenReport.contains("[错误]"), brokenReport);
        assertTrue(brokenReport.contains("Commands: 0  Failed: 0\n"), brokenReport);
        assertTrue(brokenSession.message().startsWith("Simulation failed: 语法错误"), brokenSession.message());
    }

    @Test
    void simulationRequiresSavedMcfunctionAndRoomForRightOutputWindow() throws IOException {
        Path textFile = write("notes.txt", "say not a function\n");
        EmacsSession text = session(textFile);
        run(text);
        assertEquals("Simulation is only supported in .mcfunction files", text.message());
        assertEquals(1, text.windowCount());

        Path main = write("pack/data/demo/function/save-first.mcfunction", "say one\n");
        EmacsSession modified = session(main);
        type(modified, "X");
        assertTrue(modified.buffer().isModified());
        run(modified);
        assertEquals("Save buffer before simulation (C-x s)", modified.message());
        assertEquals(1, modified.windowCount());
        assertEquals("say one\n", Files.readString(main, StandardCharsets.UTF_8));

        EmacsSession tooNarrow = session(main);
        tooNarrow.resize(24, 24);
        run(tooNarrow);
        assertEquals("Window is too small to open simulation output on the right", tooNarrow.message());
        assertEquals(1, tooNarrow.windowCount());
        assertTrue(tooNarrow.buffer().isEditable());
    }

    @Test
    void prefixHintAdvertisesSimulationWithoutLosingOtherDebugModeKeys() throws IOException {
        EmacsSession session = session(write("hint.txt", "hint\n"));
        press(session, 'c');
        Screen screen = EmacsRenderer.render(session, 24, 80);
        String echo = screen.plainLine(23).stripTrailing();
        assertTrue(echo.startsWith("C-c-"), echo);
        assertTrue(echo.contains("C-r Run"), echo);
        assertTrue(echo.contains("s Save"), echo);
        assertTrue(echo.contains("i Into"), echo);
        assertTrue(echo.contains("n Continue"), echo);
        assertFalse(echo.contains("C-s"), echo);
        assertTrue(echo.contains("C-d Debug"), echo);
        assertTrue(echo.contains("C-q Exit"), echo);
        assertTrue(echo.length() <= 80, "C-c 提示应不超过 80 列：" + echo.length());
    }

    @Test
    void tellrawArraysAndTranslateKeysAreExtractedAsPlainText() throws IOException {
        Path file = write("pack/data/demo/function/tellraw-only.mcfunction", """
                tellraw @a [{"text":"part "},{"text":"two"}]
                tellraw @s {"translate":"chat.type.text"}
                """);
        var context = new io.github.bxwbb.simulate.MinecraftContext();
        context.entities(List.of((io.github.bxwbb.storage.NbtCompound) io.github.bxwbb.parser.SnbtParser.parse(
                "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}")));
        SimulationRunner.Result result = SimulationRunner.run(file, context);
        assertTrue(result.success(), result.bufferText());
        assertTrue(result.bufferText().contains("part two\n"), result.bufferText());
        assertTrue(result.bufferText().contains("chat.type.text\n"), result.bufferText());
    }
}
