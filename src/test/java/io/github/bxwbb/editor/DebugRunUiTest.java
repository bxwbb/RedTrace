package io.github.bxwbb.editor;

import io.github.bxwbb.debug.DebugSession;
import io.github.bxwbb.debug.DebugState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class DebugRunUiTest {

    /** 旧调试 UI 用例按“每条源码占一行”计算屏幕行，使用超宽画布避免行号栏导致软换行。 */
    private static final int LAYOUT_COLUMNS = 600;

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
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session.setMinecraftServerLifecycle(server);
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

    private static void ctrlXSpace(EmacsSession session) {
        press(session, 'x');
        type(session, " ");
    }

    @Test
    void debugReportsMainFunctionParseErrorWithoutRunningAnyLine() throws Exception {
        Path file = write("parse-error-pack/data/demo/function/main.mcfunction",
                "say before\nsetblock ~ ~ ~ stone\nsay after\n");
        EmacsSession session = session(file);
        press(session, 'c', 'd');
        try {
            press(session, 'c', 'r');
            pumpUntil(session, () -> session.debugSession() == null,
                    "debug main-function parse failure");

            String report = text(session.windows().get(1).buffer());
            assertTrue(report.contains("[错误] 调试模拟失败"), report);
            assertTrue(report.contains("setblock"), report);
            assertFalse(report.contains("[Unknow] before"), "主函数出错时一行都不应执行：" + report);
            assertFalse(report.contains("[Unknow] after"), "主函数出错时一行都不应执行：" + report);
            assertTrue(session.message().startsWith("Debug simulation failed:"), session.message());
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
            session.close();
        }
    }

    @Test
    void debugEntityTreeMarksCurrentExecutor() throws Exception {
        Path file = write("pack/data/demo/function/executor-marker.mcfunction", "say hi\n");
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.readyOutputLines = List.of(
                "Alice has the following entity data: "
                        + "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}",
                "Pig has the following entity data: "
                        + "{id:\"minecraft:pig\",Pos:[0.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.setMinecraftServerLifecycle(server);
        session.resize(24, 80);
        press(session, 'c', 'd');
        ctrlXSpace(session);
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 0);
            pressEnter(session);
            for (int i = 0; i < 4; i++) {
                press(session, 'n');
            }
            assertEquals(DebugStorageTree.ENTITIES_PATH,
                    session.debugSelectedStorageTreePath());
            pressEnter(session);

            List<String> lines = plainLines(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS));
            String playerUuid = "00000001-0000-0002-0000-000300000004";
            String pigUuid = "00000005-0000-0006-0000-000700000008";
            assertTrue(lines.stream().anyMatch(line ->
                            line.contains(playerUuid) && line.contains("Executor")),
                    "当前执行者行应带 Executor 标记：" + lines);
            assertTrue(lines.stream().anyMatch(line ->
                            line.contains(pigUuid) && !line.contains("Executor")),
                    "非执行者实体不应带 Executor 标记：" + lines);
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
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

    private static void pumpUntil(EmacsSession session, BooleanSupplier condition, String description)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            session.processDebugEvents();
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(5);
        }
        session.processDebugEvents();
        DebugSession debug = session.debugSession();
        fail("等待调试状态超时：" + description + "；state="
                + (debug == null ? "null" : debug.getState()) + "；message=" + session.message());
    }

    private static void pumpNormalServerRun(EmacsSession session) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            session.tickMinecraftServer();
            if (session.message().startsWith("Simulation finished")) {
                return;
            }
            Thread.sleep(5);
        }
        session.tickMinecraftServer();
        if (!session.message().startsWith("Simulation finished")) {
            fail("等待普通模式服务端模拟完成超时；message=" + session.message());
        }
    }

    private static void pumpForPauseAt(EmacsSession session, int lineIndex) throws InterruptedException {
        pumpUntil(session, () -> {
            DebugSession debug = session.debugSession();
            return debug != null && debug.getState() == DebugState.PAUSED
                    && session.lineIndex() == lineIndex;
        }, "pause at line index " + lineIndex);
    }

    private static void pumpForFinish(EmacsSession session) throws InterruptedException {
        pumpUntil(session, () -> session.debugSession() == null
                && session.message().startsWith("Debug simulation finished"), "debug finish");
    }

    private static boolean hasHighlight(Screen screen) {
        for (int row = 0; row < screen.lines().size() - 1; row++) {
            if (screen.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasPauseArrow(Screen screen) {
        for (String line : screen.lines()) {
            if (line.contains(EmacsRenderer.DEBUG_PAUSE_ARROW)) {
                return true;
            }
        }
        return false;
    }

    private static long selectedTreeRowCount(Screen screen) {
        return screen.lines().stream()
                .filter(line -> line.contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE))
                .count();
    }

    /** 去掉左侧断点栏空格后的存储树行文本，保留节点缩进。 */
    private static String treeCellText(Screen screen, int row) {
        String plain = leftText(screen, row);
        // 这些用例的源文件都是 .mcfunction，行号栏宽度为 4、断点栏宽度为 3。
        int gutter = Math.min(7, plain.length());
        return plain.substring(gutter);
    }

    private static int changedTreeRow(Screen screen, String label) {
        for (int row = 0; row < screen.lines().size(); row++) {
            if (screen.lines().get(row).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE)
                    && treeCellText(screen, row).contains(label)) {
                return row;
            }
        }
        fail("没有找到标红且包含 " + label + " 的树节点");
        return -1;
    }

    private static boolean leftTextContains(Screen screen, String text) {
        for (int row = 0; row < screen.lines().size(); row++) {
            if (leftText(screen, row).contains(text)) {
                return true;
            }
        }
        return false;
    }

    /** 左侧来源窗口的纯文本，止于两窗口之间的分隔线。 */
    private static String leftText(Screen screen, int row) {
        String line = screen.plainLine(row);
        int separator = line.indexOf('│');
        return separator < 0 ? line : line.substring(0, separator);
    }

    /** 行号栏之后的断点/暂停/函数调用标记栏；这些用例的源码均不足 1000 行，行号栏固定 4 列。 */
    private static String markerText(Screen screen, int row) {
        String line = screen.plainLine(row);
        return line.length() <= 4 ? "" : line.substring(4);
    }

    private static int plainRowContaining(Screen screen, String text) {
        for (int row = 0; row < screen.lines().size() - 1; row++) {
            if (screen.plainLine(row).contains(text)) {
                return row;
            }
        }
        return -1;
    }

    private static List<String> plainLines(Screen screen) {
        return java.util.stream.IntStream.range(0, screen.lines().size())
                .mapToObj(screen::plainLine).toList();
    }

    /** 当前树根行：白色选中且文本为游戏上下文。 */
    private static int treeRootRow(Screen screen) {
        for (int row = 0; row < screen.lines().size() - 1; row++) {
            if (screen.lines().get(row).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE)
                    && leftText(screen, row).contains("Game context")) {
                return row;
            }
        }
        return -1;
    }

    private static void pressEnter(EmacsSession session) {
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
    }

    private static void pressArrow(EmacsSession session, KeyEvent.Kind kind) {
        session.handleKey(KeyEvent.special(kind));
    }

    @Test
    void debugRunStopsAtBreakpointHighlightsStepsAndClearsHighlightOnContinue() throws Exception {
        Path file = write("pack/data/demo/function/main.mcfunction", """
                say before breakpoint
                data modify storage demo:data n set value 1
                say at breakpoint line
                data modify storage demo:data n set value 2
                say after breakpoint
                """);
        Path otherFile = write("pack/data/demo/function/other.mcfunction", "say other\n");
        EmacsSession session = session(file);
        EditorWindow origin = session.selectedWindow();
        EditorBuffer source = origin.buffer();
        press(session, 'c', 'd');
        assertTrue(session.isDebugMode());
        press(session, 'n', 'n');
        ctrlXSpace(session);
        assertTrue(session.hasBreakpointAt(2));
        session.handleKey(KeyEvent.meta('<'));
        assertEquals(0, session.lineIndex());
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 2);
            assertTrue(session.message().startsWith("Paused at breakpoint:"), session.message());
            assertSame(origin, session.selectedWindow(), "调试暂停时焦点仍在源窗口");
            assertSame(source, origin.buffer());
            assertEquals(2, session.windowCount());
            EditorWindow outputWindow = session.windows().get(1);
            EditorBuffer output = outputWindow.buffer();
            assertEquals("*RedTrace Output*", output.displayName());
            assertTrue(output.isReadOnly());
            assertFalse(outputWindow == session.selectedWindow());

            String pausedReport = text(output);
            assertTrue(pausedReport.startsWith("RedTrace debug simulation\n"), pausedReport);
            assertTrue(pausedReport.contains("File: "), pausedReport);
            assertTrue(pausedReport.contains("Status: paused\n"), pausedReport);
            assertTrue(pausedReport.contains("before breakpoint\n"), pausedReport);
            assertTrue(pausedReport.contains("at breakpoint line\n"),
                    "断点行执行完成后才暂停，因此右侧报告已包含该行的输出");
            assertFalse(pausedReport.contains("after breakpoint\n"), pausedReport);
            assertFalse(pausedReport.contains("[暂停]"), pausedReport);

            Screen paused = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            for (int row = 0; row <= 1; row++) {
                assertFalse(paused.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE),
                        "历史执行行不再高亮也不再显示摘要，row=" + row);
            }
            for (int row = 2; row <= 5; row++) {
                assertTrue(paused.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE),
                        "暂停行代码、上下空行和摘要自身组成唯一的高亮块，row=" + row);
            }
            assertTrue(paused.lines().get(6).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE),
                    "摘要下方再多空一行，仍是淡蓝背景");
            assertFalse(paused.lines().get(7).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(paused.lines().get(7).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE),
                    "存储树根节点默认选中，使用白色背景");
            assertTrue(leftText(paused, 7).contains("▸ {} Game context"),
                    paused.plainLine(7));
            for (int row = 8; row <= 9; row++) {
                assertFalse(paused.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            }
            assertEquals(2, paused.cursorRow());
            assertTrue(paused.plainLine(2).contains("say at breakpoint line"));
            assertTrue(leftText(paused, 4).contains("at breakpoint line"),
                    paused.plainLine(4));
            assertEquals("", leftText(paused, 3).strip());
            assertEquals("", leftText(paused, 5).strip());
            for (int row = 0; row < 8; row++) {
                assertFalse(leftText(paused, row).contains("[Unknow] before breakpoint"),
                        "上一行的旧摘要不应留在屏幕里，row=" + row);
            }
            assertTrue(markerText(paused, 2).startsWith("▸●"),
                    "暂停行最左侧应有黄色小箭头，原有断点圆点紧随其后");
            assertTrue(paused.lines().get(2).contains(EmacsRenderer.DEBUG_PAUSE_ARROW));
            assertTrue(paused.lines().get(2).contains("\u001b[38;2;243;139;168m●"));
            assertFalse(paused.lines().get(0).contains(EmacsRenderer.DEBUG_PAUSE_ARROW),
                    "历史执行行不应有暂停箭头");
            assertFalse(paused.lines().get(4).contains(EmacsRenderer.DEBUG_PAUSE_ARROW));

            type(session, "Z");
            assertEquals("Cannot edit while debugging; continue to completion or press C-c C-q", session.message());
            assertFalse(session.buffer().isModified());
            assertFalse(session.openFile(otherFile.toString()));
            assertEquals("Debug session active; press C-c C-q to leave debug mode before opening files",
                    session.message());
            assertFalse(session.deleteSelectedWindow());
            assertEquals("Cannot delete windows while debugging; finish or press C-c C-q", session.message());
            assertSame(origin, session.selectedWindow());
            assertEquals(2, session.lineIndex());

            press(session, 'c', 's');
            assertEquals("Stepping to next line...", session.message());
            Screen justStepping = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertFalse(hasHighlight(justStepping),
                    "开始下一步时当前行高亮应立即消失，等待下一次 Stopped 再出现");
            assertFalse(hasPauseArrow(justStepping), "开始下一步后黄色箭头也应立即消失");

            pumpForPauseAt(session, 3);
            assertSame(origin, session.selectedWindow());
            assertTrue(session.message().startsWith("Paused:"), session.message());
            Screen stepped = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals("data modify storage demo:data n set value 2", session.buffer().line(3));
            assertEquals(3, stepped.cursorRow());
            for (int row = 0; row <= 2; row++) {
                assertFalse(stepped.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE),
                        "旧暂停行的摘要和代码高亮应全部消失，row=" + row);
            }
            for (int row = 3; row <= 6; row++) {
                assertTrue(stepped.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE),
                        "单步后只保留新暂停行的摘要块，row=" + row);
            }
            assertTrue(stepped.lines().get(7).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE),
                    "摘要之后多空出的那一行仍是淡蓝背景");
            assertTrue(stepped.lines().get(8).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(stepped, 8).startsWith("▾ {} Game context"), stepped.plainLine(8));
            assertTrue(stepped.lines().get(9).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(stepped, 9).startsWith("  ▾ {} Storage"), stepped.plainLine(9));
            assertTrue(stepped.lines().get(10).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(stepped, 10).startsWith("    ▾ {} demo:data"), stepped.plainLine(10));
            assertTrue(stepped.lines().get(11).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE),
                    "当前命令改变的 n 节点行应标红");
            assertFalse(stepped.lines().get(11).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(stepped, 11).contains("I n"), stepped.plainLine(11));
            assertTrue(treeCellText(stepped, 11).contains("1 → 2"), stepped.plainLine(11));
            assertTrue(stepped.lines().get(12).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(stepped.lines().get(12).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));
            assertTrue(stepped.plainLine(3).contains("data modify storage demo:data"));
            assertEquals("", leftText(stepped, 4).strip());
            assertTrue(leftText(stepped, 5).contains("storage demo:data n: 1 → 2"),
                    stepped.plainLine(5));
            assertEquals("", leftText(stepped, 6).strip());
            for (int row = 0; row <= 7; row++) {
                assertFalse(leftText(stepped, row).contains("[Unknow] at breakpoint line"),
                        "上一条 say 的摘要已随暂停行一起消失，row=" + row);
            }
            assertTrue(markerText(stepped, 3).startsWith("▸ "),
                    "无断点的暂停行也只在最左侧显示黄色小箭头");
            assertFalse(stepped.lines().get(3).contains("\u001b[38;2;243;139;168m●"));
            assertFalse(stepped.lines().get(2).contains(EmacsRenderer.DEBUG_PAUSE_ARROW),
                    "箭头移动到新暂停行后，旧断点行不再有箭头");
            assertTrue(markerText(stepped, 2).startsWith("● "),
                    "旧的断点行恢复为普通断点圆点");
            String steppedReport = text(session.windows().get(1).buffer());
            assertTrue(steppedReport.contains("at breakpoint line\n"), steppedReport);
            assertFalse(steppedReport.contains("after breakpoint\n"), steppedReport);

            press(session, 'c', 'n');
            assertEquals("Continuing execution...", session.message());
            Screen justContinuing = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertFalse(hasHighlight(justContinuing),
                    "继续执行而没有暂停行时高亮必须消失");
            assertFalse(hasPauseArrow(justContinuing), "继续执行后不应留下黄色箭头");
            pumpForFinish(session);
            assertSame(origin, session.selectedWindow());
            assertSame(source, origin.buffer(), "结束后源窗口恢复原来的主函数缓冲区");
            assertEquals(0, session.lineIndex(), "结束后恢复运行前的光标位置");
            assertTrue(session.hasBreakpointAt(2));
            String finalReport = text(session.windows().get(1).buffer());
            assertTrue(finalReport.contains("Status: finished\n"), finalReport);
            assertTrue(finalReport.contains("Commands: 5  Failed: 0\n"), finalReport);
            assertTrue(finalReport.contains("after breakpoint\n"), finalReport);
            assertFalse(finalReport.contains("[暂停]"), finalReport);
            assertFalse(hasHighlight(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)));
            assertFalse(hasPauseArrow(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)));
            assertTrue(session.message().startsWith("Debug simulation finished: commands=5;"), session.message());
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void breakInCalledFunctionOpensItsSourceHighlightsAndRestoresOriginalMainOnFinish() throws Exception {
        Path main = write("pack/data/demo/function/caller.mcfunction", """
                say main start
                function demo:lib/helper
                say main end
                """);
        Path helper = write("pack/data/demo/function/lib/helper.mcfunction", """
                say helper start
                data modify storage demo:data n set value 3
                say helper end
                """);
        EmacsSession session = session(main);
        assertTrue(session.openFile(helper.toString()));
        press(session, 'n');
        ctrlXSpace(session);
        assertTrue(session.hasBreakpointAt(1));
        assertTrue(session.openFile(main.toString()));
        EditorWindow origin = session.selectedWindow();
        EditorBuffer source = origin.buffer();
        assertEquals("caller.mcfunction", source.displayName());
        press(session, 'c', 'd');
        try {
            press(session, 'c', 'r');
            pumpUntil(session, () -> {
                DebugSession debug = session.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && session.buffer().displayName().equals("helper.mcfunction");
            }, "pause in helper");
            assertSame(origin, session.selectedWindow());
            assertEquals("helper.mcfunction", session.buffer().displayName());
            assertEquals(1, session.lineIndex());
            Screen paused = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals("data modify storage demo:data n set value 3", session.buffer().line(1));
            assertEquals(1, paused.cursorRow());
            assertFalse(paused.lines().get(0).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            for (int row = 1; row <= 5; row++) {
                assertTrue(paused.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE),
                        "只显示 helper 当前暂停行及其摘要块，row=" + row);
            }
            assertFalse(paused.lines().get(6).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(paused.lines().get(6).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(paused, 6).startsWith("▾ {} Game context"), paused.plainLine(6));
            assertTrue(paused.lines().get(7).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(paused, 7).startsWith("  ▾ {} Storage"), paused.plainLine(7));
            assertTrue(paused.lines().get(8).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(paused, 8).startsWith("    ▾ {} demo:data"), paused.plainLine(8));
            assertTrue(paused.lines().get(9).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));
            assertFalse(paused.lines().get(9).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(paused, 9).contains("I n"), paused.plainLine(9));
            assertTrue(treeCellText(paused, 9).contains("(missing) → 3"), paused.plainLine(9));
            assertTrue(paused.lines().get(10).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(paused.lines().get(10).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));
            assertEquals("", leftText(paused, 2).strip());
            assertTrue(leftText(paused, 3).contains("storage demo:data 新增 {n:3}"),
                    paused.plainLine(3));
            assertEquals("", leftText(paused, 4).strip());
            assertTrue(markerText(paused, 1).startsWith("▸●"));
            assertFalse(leftText(paused, 0).contains("[Unknow] helper start"),
                    "helper 上一行的旧摘要不应残留");
            String pausedReport = text(session.windows().get(1).buffer());
            assertTrue(pausedReport.contains("main start\n"), pausedReport);
            assertTrue(pausedReport.contains("helper start\n"), pausedReport);
            assertFalse(pausedReport.contains("helper end\n"), pausedReport);

            press(session, 'c', 'n');
            pumpForFinish(session);
            assertSame(origin, session.selectedWindow());
            assertSame(source, origin.buffer(), "调试结束后应恢复原来的主函数缓冲区对象");
            assertEquals("caller.mcfunction", session.buffer().displayName());
            assertEquals(0, session.lineIndex());
            assertFalse(hasHighlight(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)));
            String finalReport = text(session.windows().get(1).buffer());
            assertTrue(finalReport.contains("Status: finished\n"), finalReport);
            assertTrue(finalReport.contains("Commands: 6  Failed: 0\n"), finalReport);
            assertTrue(finalReport.contains("helper end\n"), finalReport);
            assertTrue(finalReport.contains("main end\n"), finalReport);
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void nextStepIsStepOverAndDoesNotEnterACalledFunction() throws Exception {
        Path main = write("pack/data/demo/function/step-over.mcfunction", """
                say main before
                function demo:lib/inner
                say main after
                """);
        write("pack/data/demo/function/lib/inner.mcfunction", """
                say inner one
                say inner two
                """);
        EmacsSession session = session(main);
        EditorWindow origin = session.selectedWindow();
        press(session, 'c', 'd');
        ctrlXSpace(session);
        assertTrue(session.hasBreakpointAt(0));
        session.handleKey(KeyEvent.meta('<'));
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 0);
            String before = text(session.windows().get(1).buffer());
            assertTrue(before.contains("main before\n"), before);
            assertFalse(before.contains("inner one\n"), before);
            Screen firstStop = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals(0, firstStop.cursorRow());
            for (int row = 0; row <= 4; row++) {
                assertTrue(firstStop.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            }
            assertFalse(firstStop.lines().get(5).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(firstStop.lines().get(5).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(leftText(firstStop, 5).contains("Game context"),
                    firstStop.plainLine(5));
            assertFalse(firstStop.lines().get(6).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(leftText(firstStop, 2).contains("main before"),
                    firstStop.plainLine(2));

            press(session, 'c', 's');
            assertEquals("Next line calls a function: i Into  s Over  (C-g Cancel)",
                    session.message());
            type(session, "s");
            assertEquals("Stepping to next line...", session.message());
            pumpForPauseAt(session, 1);
            assertSame(origin, session.selectedWindow());
            assertEquals("step-over.mcfunction", session.buffer().displayName(),
                    "下一步是 step over，不应进入 helper，而应停在调用者的函数调用行");
            assertTrue(session.message().startsWith("Paused:"), session.message());
            String report = text(session.windows().get(1).buffer());
            assertTrue(report.contains("inner one\n"), report);
            assertTrue(report.contains("inner two\n"), report);
            assertFalse(report.contains("main after\n"), report);
            Screen afterStep = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals(1, afterStep.cursorRow());
            assertFalse(afterStep.lines().get(0).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE),
                    "上一暂停行及其摘要已经消失");
            for (int row = 1; row <= 4; row++) {
                assertTrue(afterStep.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE),
                        "只保留函数调用暂停行的摘要块，row=" + row);
            }
            assertTrue(afterStep.lines().get(5).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(afterStep.lines().get(6).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(afterStep.lines().get(6).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertFalse(afterStep.lines().get(7).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(afterStep.plainLine(1).contains("function demo:lib/inner"));
            assertTrue(afterStep.plainLine(3).contains(
                            "Call function demo:lib/inner (no return value)"),
                    afterStep.plainLine(3));
            assertTrue(markerText(afterStep, 1).startsWith("▸"),
                    "函数调用暂停行显示黄色箭头");
            assertTrue(markerText(afterStep, 1).contains("ƒ"),
                    "函数调用行在标记栏显示 ƒ");
            assertTrue(markerText(afterStep, 0).startsWith("● "),
                    "旧断点行只保留圆点，不再有箭头或摘要");
            for (int row = 0; row <= 5; row++) {
                assertFalse(leftText(afterStep, row).contains("[Unknow] main before"),
                        "上一暂停行的摘要不应累计，row=" + row);
            }

            press(session, 'c', 'n');
            pumpForFinish(session);
            String finalReport = text(session.windows().get(1).buffer());
            assertTrue(finalReport.contains("Commands: 5  Failed: 0\n"), finalReport);
            assertTrue(finalReport.contains("main after\n"), finalReport);
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void plainSAndNSecondKeysStepAndContinueForWindowsTerminal() throws Exception {
        Path file = write("pack/data/demo/function/plain-debug-keys.mcfunction", """
                say first paused line
                say second paused line
                say third paused line
                """);
        EmacsSession session = session(file);
        press(session, 'c', 'd');
        ctrlXSpace(session);
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 0);
            Screen paused = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(paused.lines().get(0).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            for (int row = 0; row <= 3; row++) {
                assertTrue(paused.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            }
            assertTrue(paused.lines().get(4).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(paused.lines().get(5).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(paused.lines().get(5).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertFalse(paused.lines().get(6).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(leftText(paused, 2).contains("first paused line"),
                    paused.plainLine(2));

            // C-c s：Windows Terminal 吞掉 Ctrl-S 时，不带 Ctrl 的第二键 s 仍可下一步。
            press(session, 'c');
            type(session, "s");
            assertEquals("Stepping to next line...", session.message());
            pumpForPauseAt(session, 1);
            Screen stepped = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals(1, stepped.cursorRow());
            assertFalse(stepped.lines().get(0).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            for (int row = 1; row <= 4; row++) {
                assertTrue(stepped.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            }
            assertTrue(stepped.lines().get(5).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(stepped.lines().get(6).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(stepped.lines().get(6).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertFalse(stepped.lines().get(7).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(leftText(stepped, 3).contains("second paused line"),
                    stepped.plainLine(3));
            assertEquals("", leftText(stepped, 2).strip());
            assertEquals("", leftText(stepped, 4).strip());
            for (int row = 0; row <= 5; row++) {
                assertFalse(leftText(stepped, row).contains("[Unknow] first paused line"),
                        "第一行的摘要不应继续显示，row=" + row);
            }

            // C-c n：不带 Ctrl 的第二键 n 继续执行到结束。
            press(session, 'c');
            type(session, "n");
            assertEquals("Continuing execution...", session.message());
            assertFalse(hasHighlight(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)));
            pumpForFinish(session);
            assertTrue(session.message().startsWith("Debug simulation finished: commands=3;"), session.message());
            assertFalse(hasHighlight(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)));
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void inlineTraceShowsOutputsStorageChangesAndErrorsOnThePausedLineOnly() throws Exception {
        Path file = write("pack/data/demo/function/inline-trace.mcfunction", """
                say hello inline
                data modify storage demo:data n set value 1
                data modify storage demo:data n compute add value 2
                data get storage missing:data n
                say last
                """);
        EmacsSession session = session(file);
        press(session, 'c', 'd');
        ctrlXSpace(session);
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 0);
            Screen outputStep = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals(0, outputStep.cursorRow());
            for (int row = 0; row <= 4; row++) {
                assertTrue(outputStep.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            }
            assertFalse(outputStep.lines().get(5).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(outputStep.lines().get(5).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertFalse(outputStep.lines().get(6).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertEquals("", leftText(outputStep, 1).strip(),
                    "输出上方应有整行淡蓝空行");
            assertTrue(leftText(outputStep, 2).contains("hello inline"),
                    outputStep.plainLine(2));
            assertEquals("", leftText(outputStep, 3).strip(),
                    "输出下方应有整行淡蓝空行");
            assertTrue(outputStep.plainLine(6).contains("data modify storage demo:data"));
            assertTrue(markerText(outputStep, 0).startsWith("▸●"));

            press(session, 'c', 's');
            pumpForPauseAt(session, 1);
            Screen setStep = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals(1, setStep.cursorRow());
            assertFalse(setStep.lines().get(0).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            for (int row = 1; row <= 5; row++) {
                assertTrue(setStep.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            }
            assertTrue(setStep.lines().get(6).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(setStep, 6).startsWith("▾ {} Game context"), setStep.plainLine(6));
            assertTrue(setStep.lines().get(7).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(setStep, 7).startsWith("  ▾ {} Storage"), setStep.plainLine(7));
            assertTrue(setStep.lines().get(8).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(setStep, 8).startsWith("    ▾ {} demo:data"), setStep.plainLine(8));
            assertTrue(setStep.lines().get(9).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));
            assertTrue(treeCellText(setStep, 9).contains("I n"), setStep.plainLine(9));
            assertTrue(treeCellText(setStep, 9).contains("(missing) → 1"), setStep.plainLine(9));
            assertTrue(setStep.lines().get(10).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(setStep.lines().get(10).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));
            assertTrue(treeCellText(setStep, 10).startsWith("    {} Scoreboard"), setStep.plainLine(10));
            assertEquals("", leftText(setStep, 2).strip());
            assertTrue(leftText(setStep, 3).contains("storage demo:data 新增 {n:1}"),
                    setStep.plainLine(3));
            assertEquals("", leftText(setStep, 4).strip());
            assertTrue(setStep.plainLine(15).contains("data modify storage demo:data"));
            assertTrue(markerText(setStep, 1).startsWith("▸ "));
            for (int row = 0; row <= 15; row++) {
                assertFalse(leftText(setStep, row).contains("[Unknow] hello inline"),
                        "say 的摘要已随暂停行移走，row=" + row);
            }

            press(session, 'c', 's');
            pumpForPauseAt(session, 2);
            Screen computeStep = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals(2, computeStep.cursorRow());
            for (int row = 0; row <= 1; row++) {
                assertFalse(computeStep.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            }
            for (int row = 2; row <= 6; row++) {
                assertTrue(computeStep.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            }
            assertTrue(computeStep.lines().get(7).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(computeStep, 7).startsWith("▾ {} Game context"), computeStep.plainLine(7));
            assertTrue(computeStep.lines().get(8).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(computeStep, 8).startsWith("  ▾ {} Storage"), computeStep.plainLine(8));
            assertTrue(computeStep.lines().get(9).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(computeStep, 9).startsWith("    ▾ {} demo:data"), computeStep.plainLine(9));
            assertTrue(computeStep.lines().get(10).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));
            assertFalse(computeStep.lines().get(10).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(computeStep, 10).contains("I n"), computeStep.plainLine(10));
            assertTrue(treeCellText(computeStep, 10).contains("1 → 3"), computeStep.plainLine(10));
            assertTrue(computeStep.lines().get(11).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(computeStep.lines().get(11).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));
            assertEquals("", leftText(computeStep, 3).strip());
            assertTrue(leftText(computeStep, 4).contains("storage demo:data n: 1 → 3"),
                    computeStep.plainLine(4));
            assertEquals("", leftText(computeStep, 5).strip());
            for (int row = 0; row <= 10; row++) {
                assertFalse(leftText(computeStep, row).contains("新增 {n:1}"),
                        "上一步的 storage 新增摘要不应累计，row=" + row);
            }

            press(session, 'c', 's');
            pumpForPauseAt(session, 3);
            Screen errorStep = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals(3, errorStep.cursorRow());
            for (int row = 0; row <= 2; row++) {
                assertFalse(errorStep.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            }
            for (int row = 3; row <= 7; row++) {
                assertTrue(errorStep.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE),
                        "只有错误所在的暂停行及其摘要块高亮，row=" + row);
            }
            assertTrue(errorStep.lines().get(8).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(errorStep, 8).startsWith("▾ {} Game context"), errorStep.plainLine(8));
            assertTrue(errorStep.lines().get(9).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(errorStep.lines().get(10).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(errorStep, 9).startsWith("  ▾ {} Storage"), errorStep.plainLine(9));
            assertTrue(treeCellText(errorStep, 10).startsWith("    ▾ {} demo:data"), errorStep.plainLine(10));
            assertTrue(errorStep.lines().get(11).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(errorStep.lines().get(11).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE),
                    "data get 错误没有改变存储，n 行不再标红也不再显示旧值");
            assertFalse(treeCellText(errorStep, 11).contains("1 → 3"),
                    "上一条命令的值变化不累计到当前存储树");
            assertTrue(errorStep.lines().get(12).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(errorStep, 12).startsWith("    {} Scoreboard"), errorStep.plainLine(12));
            assertEquals("", leftText(errorStep, 4).strip());
            assertTrue(leftText(errorStep, 5).contains("[错误] storage missing:data"),
                    errorStep.plainLine(5));
            assertEquals("", leftText(errorStep, 6).strip());
            assertTrue(errorStep.plainLine(17).contains("say last"));
            for (int row = 0; row <= 11; row++) {
                assertFalse(leftText(errorStep, row).contains("1 → 3"),
                        "上一步的 storage 变化摘要不应累计，row=" + row);
            }

            press(session, 'c', 'n');
            assertFalse(hasHighlight(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)),
                    "继续执行时没有暂停行，所有内联摘要块和高亮都应隐藏");
            pumpForFinish(session);
            assertTrue(session.message().startsWith("Debug simulation finished with 1 failed command(s);"),
                    session.message());
            assertFalse(hasHighlight(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)));
            String report = text(session.windows().get(1).buffer());
            assertTrue(report.contains("Commands: 5  Failed: 1\n"), report);
            assertTrue(report.contains("[错误] storage missing:data"), report);
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void inlineTraceScrollingKeepsThePausedLineAndSummaryBlocksVisible() throws Exception {
        StringBuilder source = new StringBuilder();
        for (int line = 1; line <= 30; line++) {
            source.append("say scroll line ").append(String.format("%02d", line)).append('\n');
        }
        Path file = write("pack/data/demo/function/inline-scroll.mcfunction", source.toString());
        EmacsSession session = session(file);
        press(session, 'c', 'd');
        ctrlXSpace(session);
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 0);
            for (int target = 1; target <= 25; target++) {
                press(session, 'c', 's');
                pumpForPauseAt(session, target);
            }
            assertTrue(session.topLine() > 0, "摘要块撑高内容后，虚拟行滚动应推进 topLine");
            Screen screen = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(screen.cursorRow() >= 0 && screen.cursorRow() < 22);
            assertTrue(screen.plainLine(screen.cursorRow()).contains("say scroll line 26"));
            for (int row = 0; row <= 21; row++) {
                boolean insideBlueBlock = row >= screen.cursorRow() && row <= screen.cursorRow() + 4;
                if (insideBlueBlock) {
                    assertTrue(screen.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE),
                            "只高亮当前暂停行、摘要块和树前的空行，row=" + row);
                } else if (row == screen.cursorRow() + 5) {
                    assertFalse(screen.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
                    assertTrue(screen.lines().get(row).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE),
                            "树根节点是白色选中行，row=" + row);
                    assertTrue(leftText(screen, row).contains("Game context"),
                            screen.plainLine(row));
                } else {
                    assertFalse(screen.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE),
                            "不应有历史高亮块，row=" + row);
                }
            }
            String summaryRow = leftText(screen, screen.cursorRow() + 2);
            assertTrue(summaryRow.contains("scroll line 26"),
                    "滚动后的可见区域仍应显示当前暂停行的摘要块；cursorRow="
                            + screen.cursorRow() + "，row=" + summaryRow
                            + "，next=" + leftText(screen, screen.cursorRow() + 1)
                            + "，prev=" + leftText(screen, screen.cursorRow() - 1));

            press(session, 'c', 'n');
            pumpForFinish(session);
            assertEquals(0, session.topLine(), "结束后恢复运行前的 topLine");
            assertFalse(hasHighlight(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)));
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void debugCursorCanBeReleasedForFreeFileMovementAndLockedAgain() throws Exception {
        StringBuilder source = new StringBuilder();
        for (int line = 1; line <= 30; line++) {
            source.append("say line ").append(String.format("%02d", line)).append('\n');
        }
        Path file = write("pack/data/demo/function/free-cursor.mcfunction", source.toString());
        EmacsSession session = session(file);
        try {
            press(session, 'c', 'f');
            assertFalse(session.isDebugCursorReleased());
            assertEquals("Not paused at a debug source line", session.message());

            press(session, 'c', 'd');
            ctrlXSpace(session);
            press(session, 'c', 'r');
            pumpForPauseAt(session, 0);
            assertEquals("Debug cursor released; move freely in the source file, press C-c C-f to lock it again",
                    lockAndCheckMessage(session, true));
            pressArrow(session, KeyEvent.Kind.DOWN);
            assertEquals(1, session.lineIndex(), "释放后方向键应移动文件光标");
            for (int i = 0; i < 19; i++) {
                press(session, 'n');
            }
            assertEquals(20, session.lineIndex());
            assertTrue(session.topLine() > 0, "自由移动下方行时视口应跟随滚动");
            Screen moved = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(moved.plainLine(moved.cursorRow()).contains("say line 21"),
                    moved.plainLine(moved.cursorRow()));

            assertEquals("Debug cursor locked to the paused line",
                    lockAndCheckMessage(session, false));
            assertEquals(0, session.lineIndex(), "再次按 C-c C-f 应回到暂停行");
            Screen returned = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(returned.plainLine(returned.cursorRow()).contains("say line 01"),
                    returned.plainLine(returned.cursorRow()));
            assertTrue(java.util.stream.IntStream.range(0, returned.lines().size())
                            .anyMatch(row -> returned.plainLine(row).contains("Game context")),
                    "返回后应重新显示暂停行的内联游戏上下文树");

            press(session, 'c', 's');
            pumpForPauseAt(session, 1);
            assertFalse(session.isDebugCursorReleased(), "新暂停应恢复调试光标锁定");
            press(session, 'n');
            assertEquals(1, session.lineIndex(), "锁定状态下上下键仍操作内联树");
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    private static String lockAndCheckMessage(EmacsSession session, boolean release) {
        press(session, 'c', 'f');
        assertEquals(release, session.isDebugCursorReleased());
        return session.message();
    }

    @Test
    void storageTreeSupportsArrowNavigationWhiteSelectionAndEnterExpandCollapse() throws Exception {
        Path file = write("pack/data/demo/function/storage-tree-ui.mcfunction", """
                data modify storage alpha:data count set value 1
                data modify storage minecraft:__memory__ stack set value [[],{x:1}]
                say done
                """);
        EmacsSession session = session(file);
        press(session, 'c', 'd');
        press(session, 'n', 'n');
        ctrlXSpace(session);
        session.handleKey(KeyEvent.meta('<'));
        EditorWindow origin = session.selectedWindow();
        EditorBuffer source = origin.buffer();
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 2);
            Screen collapsed = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals(1, selectedTreeRowCount(collapsed));
            assertTrue(collapsed.lines().get(7).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(collapsed, 7).startsWith("▸ {} Game context"),
                    collapsed.plainLine(7));
            assertFalse(collapsed.lines().get(8).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(collapsed.lines().get(7).contains(EmacsRenderer.DEBUG_PAUSE_ARROW),
                    "黄色暂停箭头在断点栏，文本区树根只有普通深色三角");

            pressEnter(session);
            Screen expandedRoot = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals(1, selectedTreeRowCount(expandedRoot));
            assertTrue(treeCellText(expandedRoot, 7).startsWith("▾ {} Game context"),
                    expandedRoot.plainLine(7));
            assertTrue(treeCellText(expandedRoot, 8).startsWith("  ▸ {} Storage"),
                    expandedRoot.plainLine(8));
            assertTrue(treeCellText(expandedRoot, 9).startsWith("    {} Scoreboard"),
                    expandedRoot.plainLine(9));
            assertTrue(expandedRoot.lines().get(8).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(expandedRoot.lines().get(9).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(expandedRoot.lines().get(8).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(expandedRoot, 13).startsWith("    {} Referenced Blocks"));
            assertFalse(expandedRoot.lines().get(14).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));

            pressEnter(session);
            Screen collapsedAgain = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(treeCellText(collapsedAgain, 7).startsWith("▸ {} Game context"));
            assertFalse(collapsedAgain.lines().get(8).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertEquals(1, selectedTreeRowCount(collapsedAgain));
            pressEnter(session);

            // 根节点现在是游戏上下文，先移动到 Storage 并展开。
            press(session, 'n');
            assertEquals("$/__storage__", session.debugSelectedStorageTreePath());
            Screen storageSelected = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(storageSelected.lines().get(8).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(storageSelected.lines().get(7).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(storageSelected.lines().get(7).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertEquals(2, session.lineIndex(), "树中移动不改变暂停代码行");
            assertEquals(2, storageSelected.cursorRow(), "白色选中行不是编辑器光标行");
            assertEquals(1, selectedTreeRowCount(storageSelected));

            pressEnter(session);
            press(session, 'n');
            Screen alphaSelected = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals("$/__storage__/alpha:data", session.debugSelectedStorageTreePath());
            assertTrue(alphaSelected.lines().get(9).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(alphaSelected.lines().get(8).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(alphaSelected.lines().get(8).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertEquals(1, selectedTreeRowCount(alphaSelected));

            pressArrow(session, KeyEvent.Kind.DOWN);
            Screen memorySelected = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals("$/__storage__/minecraft:__memory__", session.debugSelectedStorageTreePath());
            assertTrue(memorySelected.lines().get(10).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertFalse(memorySelected.lines().get(9).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            for (int i = 0; i < 5; i++) {
                press(session, 'n');
            }
            assertEquals(DebugStorageTree.BLOCKS_PATH, session.debugSelectedStorageTreePath());
            press(session, 'n');
            assertEquals(DebugStorageTree.BLOCKS_PATH, session.debugSelectedStorageTreePath(),
                    "已在最后一个可见节点时继续向下不越界");
            pressArrow(session, KeyEvent.Kind.UP);
            assertEquals(DebugStorageTree.DIMENSIONS_PATH, session.debugSelectedStorageTreePath());
            pressArrow(session, KeyEvent.Kind.DOWN);
            assertEquals(DebugStorageTree.BLOCKS_PATH, session.debugSelectedStorageTreePath());
            for (int i = 0; i < 5; i++) {
                press(session, 'p');
            }
            assertEquals("$/__storage__/minecraft:__memory__", session.debugSelectedStorageTreePath());
            press(session, 'p');
            assertEquals("$/__storage__/alpha:data", session.debugSelectedStorageTreePath());
            press(session, 'p');
            assertEquals("$/__storage__", session.debugSelectedStorageTreePath());
            press(session, 'p');
            assertEquals("$", session.debugSelectedStorageTreePath());
            press(session, 'p');
            assertEquals("$", session.debugSelectedStorageTreePath(), "已在根节点时向上不越界");

            press(session, 'n');
            assertEquals("$/__storage__", session.debugSelectedStorageTreePath());
            press(session, 'n');
            assertEquals("$/__storage__/alpha:data", session.debugSelectedStorageTreePath());
            pressEnter(session);
            Screen countVisible = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals("$/__storage__/alpha:data", session.debugSelectedStorageTreePath());
            assertTrue(countVisible.lines().get(9).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(countVisible, 7).startsWith("▾ {} Game context"));
            assertTrue(treeCellText(countVisible, 8).startsWith("  ▾ {} Storage"));
            assertTrue(treeCellText(countVisible, 9).startsWith("    ▾ {} alpha:data"),
                    countVisible.plainLine(9));
            String leafCount = treeCellText(countVisible, 10);
            assertEquals("I count 1", leafCount.strip());
            assertEquals(8, leafCount.indexOf("I count"), "叶子节点没有箭头，文字与带箭头节点对齐");
            assertTrue(countVisible.lines().get(10).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(countVisible, 11).startsWith("    ▸ {} minecraft:__memory__"));
            assertTrue(treeCellText(countVisible, 12).startsWith("    {} Scoreboard"));
            assertFalse(countVisible.lines().get(17).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));

            press(session, 'n');
            Screen leafSelected = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals("$/__storage__/alpha:data/count", session.debugSelectedStorageTreePath());
            assertTrue(leafSelected.lines().get(10).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            int linesBeforeLeafEnter = session.buffer().lineCount();
            pressEnter(session);
            Screen leafAfterEnter = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals("$/__storage__/alpha:data/count", session.debugSelectedStorageTreePath());
            assertEquals(1, selectedTreeRowCount(leafAfterEnter), "叶子节点可选中，Enter 不改变树");
            assertEquals(linesBeforeLeafEnter, session.buffer().lineCount());
            assertFalse(session.buffer().isModified());
            assertTrue(leafAfterEnter.lines().get(10).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(leafAfterEnter, 11).startsWith("    ▸ {} minecraft:__memory__"));

            press(session, 'n');
            pressEnter(session);
            Screen memoryExpanded = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals("$/__storage__/minecraft:__memory__", session.debugSelectedStorageTreePath());
            assertTrue(treeCellText(memoryExpanded, 11).startsWith("    ▾ {} minecraft:__memory__"),
                    memoryExpanded.plainLine(11));
            String stackLine = treeCellText(memoryExpanded, 12);
            assertEquals("▸ [] stack", stackLine.strip());
            assertEquals(6, stackLine.indexOf("▸ [] stack"));

            press(session, 'n');
            pressEnter(session);
            Screen stackExpanded = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals("$/__storage__/minecraft:__memory__/stack", session.debugSelectedStorageTreePath());
            assertTrue(treeCellText(stackExpanded, 12).startsWith("      ▾ [] stack"),
                    stackExpanded.plainLine(12));
            assertTrue(stackExpanded.lines().get(12).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            String listZero = treeCellText(stackExpanded, 13);
            assertEquals("[] [0]", listZero.strip());
            assertEquals(10, listZero.indexOf("[]"));
            String listOne = treeCellText(stackExpanded, 14);
            assertEquals("▸ {} [1]", listOne.strip());
            assertEquals(8, listOne.indexOf("▸ {} [1]"));
            assertFalse(stackExpanded.lines().get(13).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(stackExpanded.lines().get(15).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(stackExpanded.lines().get(20).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));

            press(session, 'n');
            assertEquals("$/__storage__/minecraft:__memory__/stack[0]",
                    session.debugSelectedStorageTreePath());
            Screen emptyListLeaf = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(emptyListLeaf.lines().get(13).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE),
                    "空列表节点也是可选择、无子节点的叶子");
            pressEnter(session);
            assertEquals("$/__storage__/minecraft:__memory__/stack[0]",
                    session.debugSelectedStorageTreePath());
            assertEquals(1, selectedTreeRowCount(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)));

            press(session, 'n');
            pressEnter(session);
            Screen nestedExpanded = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals("$/__storage__/minecraft:__memory__/stack[1]",
                    session.debugSelectedStorageTreePath());
            assertTrue(treeCellText(nestedExpanded, 14).startsWith("        ▾ {} [1]"),
                    nestedExpanded.plainLine(14));
            String xLine = treeCellText(nestedExpanded, 15);
            assertEquals("I x 1", xLine.strip());
            assertEquals(12, xLine.indexOf("I x"));
            assertFalse(nestedExpanded.lines().get(15).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(nestedExpanded.lines().get(14).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(nestedExpanded.lines().get(16).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(nestedExpanded.lines().get(16).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));

            press(session, 'p');
            press(session, 'p');
            assertEquals("$/__storage__/minecraft:__memory__/stack",
                    session.debugSelectedStorageTreePath());
            pressEnter(session);
            Screen collapsedStack = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals("▸ [] stack", treeCellText(collapsedStack, 12).strip());
            assertFalse(treeCellText(collapsedStack, 13).contains("[0]"));
            assertTrue(treeCellText(collapsedStack, 13).startsWith("    {} Scoreboard"),
                    "折叠后其子节点整棵子树消失");
            assertTrue(collapsedStack.lines().get(13).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(collapsedStack.lines().get(12).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertEquals(1, selectedTreeRowCount(collapsedStack));

            String selectedBefore = session.debugSelectedStorageTreePath();
            press(session, 'x');
            type(session, "o");
            assertFalse(origin == session.selectedWindow());
            press(session, 'n');
            assertEquals(selectedBefore, session.debugSelectedStorageTreePath(),
                    "焦点在输出窗口时 C-n 不移动 storage 树选择");
            press(session, 'x');
            type(session, "o");
            assertSame(origin, session.selectedWindow());
            assertEquals(2, session.lineIndex());

            press(session, 'c', 'n');
            assertFalse(hasHighlight(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)));
            assertFalse(hasPauseArrow(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)));
            assertEquals(0, selectedTreeRowCount(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)));
            pumpForFinish(session);
            assertSame(origin, session.selectedWindow());
            assertSame(source, origin.buffer());
            assertEquals(0, session.lineIndex());
            Screen finished = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertFalse(hasHighlight(finished));
            assertEquals(0, selectedTreeRowCount(finished), "运行结束后整个存储树随暂停块隐藏");
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void storageTreeShowsColoredTypeBadgesForAllTwelveNbtTypes() throws Exception {
        Path file = write("pack/data/demo/function/storage-tree-tags.mcfunction", """
                data modify storage types:all myByte set value 1b
                data modify storage types:all myShort set value 2s
                data modify storage types:all myInt set value 3
                data modify storage types:all myLong set value 4L
                data modify storage types:all myFloat set value 1.5
                data modify storage types:all myDouble set value 2.5d
                data modify storage types:all myByteArray set value [B;1b,2b]
                data modify storage types:all myIntArray set value [I;1,2]
                data modify storage types:all myLongArray set value [L;1L,2L]
                data modify storage types:all myList set value [1,"x"]
                data modify storage types:all myString set value "hi"
                data modify storage types:all myCompound set value {child:1}
                say ready
                """);
        Map<DebugStorageTree.TagType, String> expectedBadges = new LinkedHashMap<>();
        expectedBadges.put(DebugStorageTree.TagType.BYTE, "B");
        expectedBadges.put(DebugStorageTree.TagType.SHORT, "S");
        expectedBadges.put(DebugStorageTree.TagType.INT, "I");
        expectedBadges.put(DebugStorageTree.TagType.LONG, "L");
        expectedBadges.put(DebugStorageTree.TagType.FLOAT, "F");
        expectedBadges.put(DebugStorageTree.TagType.DOUBLE, "D");
        expectedBadges.put(DebugStorageTree.TagType.BYTE_ARRAY, "[B]");
        expectedBadges.put(DebugStorageTree.TagType.INT_ARRAY, "[I]");
        expectedBadges.put(DebugStorageTree.TagType.LONG_ARRAY, "[L]");
        expectedBadges.put(DebugStorageTree.TagType.LIST, "[]");
        expectedBadges.put(DebugStorageTree.TagType.STRING, "\"\"");
        expectedBadges.put(DebugStorageTree.TagType.COMPOUND, "{}");
        String white = "\u001b[38;2;255;255;255m";
        String orange = "\u001b[48;2;230;126;34m" + white;
        String magenta = "\u001b[48;2;194;24;150m" + white;
        String deepPurple = "\u001b[48;2;94;53;177m" + white;
        String blue = "\u001b[48;2;21;101;192m" + white;
        String ochre = "\u001b[48;2;184;138;43m" + white;
        String yellowGreen = "\u001b[48;2;124;179;66m" + white;
        String gray = "\u001b[48;2;110;119;129m";
        Map<DebugStorageTree.TagType, String> expectedStyles = new LinkedHashMap<>();
        expectedStyles.put(DebugStorageTree.TagType.BYTE, orange);
        expectedStyles.put(DebugStorageTree.TagType.SHORT, magenta);
        expectedStyles.put(DebugStorageTree.TagType.INT, deepPurple);
        expectedStyles.put(DebugStorageTree.TagType.LONG, blue);
        expectedStyles.put(DebugStorageTree.TagType.FLOAT, ochre);
        expectedStyles.put(DebugStorageTree.TagType.DOUBLE, yellowGreen);
        expectedStyles.put(DebugStorageTree.TagType.BYTE_ARRAY, orange);
        expectedStyles.put(DebugStorageTree.TagType.INT_ARRAY, deepPurple);
        expectedStyles.put(DebugStorageTree.TagType.LONG_ARRAY, blue);
        expectedStyles.put(DebugStorageTree.TagType.LIST, orange);
        expectedStyles.put(DebugStorageTree.TagType.STRING, gray + white);
        expectedStyles.put(DebugStorageTree.TagType.COMPOUND, gray + "\u001b[38;2;255;158;64m");
        for (DebugStorageTree.TagType type : DebugStorageTree.TagType.values()) {
            assertEquals(expectedBadges.get(type), EmacsRenderer.tagBadgeText(type), "类型字符：" + type);
            assertEquals(expectedStyles.get(type), EmacsRenderer.tagBadgeStyle(type), "类型配色：" + type);
        }

        EmacsSession session = session(file);
        press(session, 'c', 'd');
        for (int i = 0; i < 12; i++) {
            press(session, 'n');
        }
        ctrlXSpace(session);
        session.handleKey(KeyEvent.meta('<'));
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 12);
            pressEnter(session);
            press(session, 'n');
            pressEnter(session);
            press(session, 'n');
            pressEnter(session);
            Screen screen = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            int base = screen.cursorRow() + 5;
            assertTrue(base + 14 < 22, "测试用的 12 个类型节点应全部可见");
            assertTrue(treeCellText(screen, base).startsWith("▾ {} Game context"), treeCellText(screen, base));
            assertTrue(treeCellText(screen, base + 1).startsWith("  ▾ {} Storage"),
                    treeCellText(screen, base + 1));
            assertTrue(treeCellText(screen, base + 2).startsWith("    ▾ {} types:all"),
                    treeCellText(screen, base + 2));
            assertTrue(screen.lines().get(base + 2).contains(EmacsRenderer.tagBadgeStyle(
                    DebugStorageTree.TagType.COMPOUND) + "{}"), "选中行的复合标签徽标仍保留自己的灰底橙字");
            List<String> labels = List.of("myByte", "myShort", "myInt", "myLong", "myFloat", "myDouble",
                    "myByteArray", "myIntArray", "myLongArray", "myList", "myString", "myCompound");
            List<String> currentValues = java.util.Arrays.asList(
                    "1b", "2s", "3", "4L", "1.5f", "2.5d",
                    "[B;1b,2b]", "[I;1,2]", "[L;1L,2L]", null, "\"hi\"", null);
            int i = 0;
            for (DebugStorageTree.TagType type : expectedBadges.keySet()) {
                String label = labels.get(i);
                int row = base + 3 + i;
                String badge = expectedBadges.get(type);
                String raw = screen.lines().get(row);
                assertTrue(raw.contains(expectedStyles.get(type) + badge),
                        "缺少彩色徽标 " + type + " / " + label + "：" + screen.plainLine(row));
                assertTrue(treeCellText(screen, row).contains(badge + " " + label),
                        "徽标应位于节点名称之前：" + screen.plainLine(row));
                String value = currentValues.get(i);
                if (value != null) {
                    assertTrue(treeCellText(screen, row).contains(label + " " + value),
                            type + " 节点应在名称后显示当前值 " + value + "：" + screen.plainLine(row));
                    assertFalse(raw.contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE),
                            "未被当前命令改变的普通值行不应标红");
                } else {
                    assertTrue(treeCellText(screen, row).strip().endsWith(label),
                            type + " 节点由其子节点展示结构，本行不重复整个值：" + screen.plainLine(row));
                }
                i++;
            }
            assertFalse(screen.lines().get(base + 3).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(screen.lines().get(base + 2).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));

            press(session, 'c', 'n');
            pumpForFinish(session);
            assertFalse(hasHighlight(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)));
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void leftRightKeysMoveOnlyAmongVisibleExpandableTreeNodes() throws Exception {
        Path file = write("pack/data/demo/function/storage-tree-expandable.mcfunction", """
                data modify storage demo:data a set value 1
                data modify storage demo:data nest set value {b:2}
                say ready
                """);
        EmacsSession session = session(file);
        press(session, 'c', 'd');
        press(session, 'n', 'n');
        ctrlXSpace(session);
        session.handleKey(KeyEvent.meta('<'));
        EditorWindow origin = session.selectedWindow();
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 2);
            pressEnter(session);
            press(session, 'n');
            pressEnter(session);
            press(session, 'n');
            pressEnter(session);
            assertEquals("$/__storage__/demo:data", session.debugSelectedStorageTreePath());
            Screen expanded = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            int base = expanded.cursorRow() + 5;
            assertTrue(treeCellText(expanded, base).startsWith("▾ {} Game context"));
            assertTrue(treeCellText(expanded, base + 1).startsWith("  ▾ {} Storage"));
            assertTrue(treeCellText(expanded, base + 2).startsWith("    ▾ {} demo:data"));
            assertTrue(treeCellText(expanded, base + 3).strip().equals("I a 1"),
                    treeCellText(expanded, base + 3));
            assertTrue(treeCellText(expanded, base + 4).startsWith("      ▸ {} nest"),
                    treeCellText(expanded, base + 4));

            pressArrow(session, KeyEvent.Kind.RIGHT);
            assertEquals("$/__storage__/demo:data/nest", session.debugSelectedStorageTreePath(),
                    "右键跳过叶子 a，选中下一个有子节点的 nest");
            Screen nestSelected = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(nestSelected.lines().get(base + 4).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertFalse(nestSelected.lines().get(base + 3).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            pressArrow(session, KeyEvent.Kind.RIGHT);
            assertEquals(DebugStorageTree.GAME_RULES_PATH, session.debugSelectedStorageTreePath(),
                    "右键继续跳到下一个可展开的游戏上下文分支");
            pressArrow(session, KeyEvent.Kind.LEFT);
            assertEquals("$/__storage__/demo:data/nest", session.debugSelectedStorageTreePath());
            pressArrow(session, KeyEvent.Kind.LEFT);
            assertEquals("$/__storage__/demo:data", session.debugSelectedStorageTreePath(),
                    "左键跳过中间的叶子 a，回到上一个可展开节点 demo:data");
            pressArrow(session, KeyEvent.Kind.LEFT);
            assertEquals("$/__storage__", session.debugSelectedStorageTreePath());
            pressArrow(session, KeyEvent.Kind.LEFT);
            assertEquals("$", session.debugSelectedStorageTreePath());
            pressArrow(session, KeyEvent.Kind.LEFT);
            assertEquals("$", session.debugSelectedStorageTreePath(), "根节点已是最前不越界");

            press(session, 'f');
            assertEquals("$/__storage__", session.debugSelectedStorageTreePath(), "C-f 下一个可展开节点");
            press(session, 'f');
            assertEquals("$/__storage__/demo:data", session.debugSelectedStorageTreePath());
            press(session, 'f');
            assertEquals("$/__storage__/demo:data/nest", session.debugSelectedStorageTreePath());
            press(session, 'f');
            assertEquals(DebugStorageTree.GAME_RULES_PATH, session.debugSelectedStorageTreePath());
            press(session, 'b');
            assertEquals("$/__storage__/demo:data/nest", session.debugSelectedStorageTreePath());
            press(session, 'b');
            assertEquals("$/__storage__/demo:data", session.debugSelectedStorageTreePath(),
                    "C-b 上一个可展开节点");
            press(session, 'b');
            assertEquals("$/__storage__", session.debugSelectedStorageTreePath());
            press(session, 'b');
            assertEquals("$", session.debugSelectedStorageTreePath());
            press(session, 'b');
            assertEquals("$", session.debugSelectedStorageTreePath());

            press(session, 'n');
            press(session, 'n');
            press(session, 'n');
            assertEquals("$/__storage__/demo:data/a", session.debugSelectedStorageTreePath(),
                    "上下键仍可选叶子节点");
            pressArrow(session, KeyEvent.Kind.LEFT);
            assertEquals("$/__storage__/demo:data", session.debugSelectedStorageTreePath(),
                    "叶子上的左键回到上一个可展开节点");
            press(session, 'n');
            assertEquals("$/__storage__/demo:data/a", session.debugSelectedStorageTreePath());
            pressArrow(session, KeyEvent.Kind.RIGHT);
            assertEquals("$/__storage__/demo:data/nest", session.debugSelectedStorageTreePath(),
                    "叶子上的右键去下一个可展开节点");
            assertEquals(2, session.lineIndex(), "左右移动树选中不改变暂停代码行");
            Screen afterNavigation = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals(2, afterNavigation.cursorRow(), "编辑器光标仍停在暂停代码行");
            assertEquals(1, selectedTreeRowCount(afterNavigation));

            press(session, 'x');
            type(session, "o");
            assertFalse(origin == session.selectedWindow());
            pressArrow(session, KeyEvent.Kind.LEFT);
            press(session, 'f');
            assertEquals("$/__storage__/demo:data/nest", session.debugSelectedStorageTreePath(),
                    "焦点在输出窗口时左右键只移动输出光标，不操作树");
            press(session, 'x');
            type(session, "o");
            assertSame(origin, session.selectedWindow());

            press(session, 'c', 'n');
            pumpForFinish(session);
            Screen finished = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertFalse(hasHighlight(finished));
            assertEquals(0, selectedTreeRowCount(finished));
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void largeStorageTreeScrollsWithSelectionAndKeepsAllNodesReachable() throws Exception {
        StringBuilder snbt = new StringBuilder("{");
        for (int i = 0; i < 30; i++) {
            if (i > 0) {
                snbt.append(',');
            }
            snbt.append(String.format("k%02d:%d", i, i));
        }
        snbt.append('}');
        Path file = write("pack/data/demo/function/storage-tree-scroll.mcfunction",
                "data modify storage big:data root set value " + snbt + "\nsay ready\n");
        EmacsSession session = session(file);
        press(session, 'c', 'd');
        press(session, 'n');
        ctrlXSpace(session);
        session.handleKey(KeyEvent.meta('<'));
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 1);
            pressEnter(session);
            press(session, 'n');
            assertEquals("$/__storage__", session.debugSelectedStorageTreePath());
            pressEnter(session);
            press(session, 'n');
            assertEquals("$/__storage__/big:data", session.debugSelectedStorageTreePath());
            pressEnter(session);
            press(session, 'n');
            assertEquals("$/__storage__/big:data/root", session.debugSelectedStorageTreePath());
            pressEnter(session);
            Screen expanded = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals(1, session.topLine(), "整块恰好 22 行时上移一行以完整显示");
            assertEquals(0, expanded.cursorRow());
            assertTrue(treeCellText(expanded, 5).startsWith("▾ {} Game context"));
            assertTrue(expanded.lines().get(5).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(expanded, 6).startsWith("  ▾ {} Storage"),
                    expanded.plainLine(6));
            assertTrue(treeCellText(expanded, 7).startsWith("    ▾ {} big:data"), expanded.plainLine(7));
            assertTrue(treeCellText(expanded, 8).startsWith("      ▾ {} root"), expanded.plainLine(8));
            assertTrue(expanded.lines().get(8).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertEquals("I k00 0", treeCellText(expanded, 9).strip(),
                    "整型标量叶子在名称后显示自己的当前值");

            for (int i = 0; i < 30; i++) {
                press(session, 'n');
            }
            assertEquals("$/__storage__/big:data/root/k29", session.debugSelectedStorageTreePath());
            Screen bottom = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertEquals(1, selectedTreeRowCount(bottom));
            assertTrue(bottom.lines().get(21).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE),
                    "选中树中第 32 个节点时，树窗口自动滚动到末尾使其可见");
            assertEquals("I k29 29", treeCellText(bottom, 21).strip());
            assertEquals("I k28 28", treeCellText(bottom, 20).strip());
            assertTrue(bottom.lines().get(20).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertEquals(0, bottom.cursorRow());
            assertTrue(bottom.plainLine(0).contains("say ready"));
            for (int row = 5; row <= 21; row++) {
                assertFalse(treeCellText(bottom, row).contains("▾ {} Game context"),
                        "向上滚出视口的根节点不再显示");
            }

            press(session, 'p');
            assertEquals("$/__storage__/big:data/root/k28", session.debugSelectedStorageTreePath());
            Screen upOne = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(upOne.lines().get(20).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertEquals("I k28 28", treeCellText(upOne, 20).strip());
            assertEquals("I k29 29", treeCellText(upOne, 21).strip());
            assertTrue(upOne.lines().get(21).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));

            for (int i = 0; i < 16; i++) {
                press(session, 'p');
            }
            assertEquals("$/__storage__/big:data/root/k12", session.debugSelectedStorageTreePath());
            Screen topWindow = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(topWindow.lines().get(5).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE),
                    "向上越过树窗口顶部时滚动窗口跟随，选中节点保持在可见范围");
            assertEquals("I k12 12", treeCellText(topWindow, 5).strip());
            assertEquals("I k13 13", treeCellText(topWindow, 6).strip());
            assertFalse(topWindow.lines().get(6).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertEquals(1, selectedTreeRowCount(topWindow));

            press(session, 'c', 'n');
            pumpForFinish(session);
            assertEquals(0, session.topLine(), "结束后恢复运行前的 topLine");
            Screen finished = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertFalse(hasHighlight(finished));
            assertEquals(0, selectedTreeRowCount(finished));
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void changedStorageNodeShowsOldToNewAndStaysRedWhenSelected() throws Exception {
        Path file = write("pack/data/demo/function/storage-tree-changed.mcfunction", """
                data modify storage demo:data list set value [1,2]
                data remove storage demo:data list[1]
                say ready
                """);
        EmacsSession session = session(file);
        press(session, 'c', 'd');
        press(session, 'n');
        ctrlXSpace(session);
        session.handleKey(KeyEvent.meta('<'));
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 1);
            Screen changed = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            int base = changed.cursorRow() + 5;
            assertTrue(treeCellText(changed, base).startsWith("▾ {} Game context"),
                    "根节点因变化路径被默认展开");
            assertTrue(changed.lines().get(base).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(changed, base + 1).startsWith("  ▾ {} Storage"),
                    "父 storage 也被默认展开");
            assertTrue(changed.lines().get(base + 1).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(changed, base + 2).startsWith("    ▾ {} demo:data"),
                    treeCellText(changed, base + 2));
            assertTrue(changed.lines().get(base + 2).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(changed, base + 3).startsWith("      ▾ [] list"),
                    treeCellText(changed, base + 3));
            assertTrue(treeCellText(changed, base + 3).contains("[1,2] → [1]"),
                    "删除最后一个元素时，仍存在的父列表行显示父列表的旧值 → 新值："
                            + treeCellText(changed, base + 3));
            assertTrue(changed.lines().get(base + 3).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE),
                    "发生变化但未被选中的行使用红底白字");
            assertFalse(changed.lines().get(base + 3).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertEquals("I [0] 1", treeCellText(changed, base + 4).strip(),
                    "被删除的子元素不在执行后的树中，剩余元素正常显示");
            assertTrue(changed.lines().get(base + 4).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(changed.lines().get(base + 4).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));
            assertTrue(changed.lines().get(base + 5).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertTrue(treeCellText(changed, base + 5).startsWith("    {} Scoreboard"));

            press(session, 'n');
            assertEquals("$/__storage__", session.debugSelectedStorageTreePath());
            press(session, 'n');
            assertEquals("$/__storage__/demo:data", session.debugSelectedStorageTreePath());
            press(session, 'n');
            assertEquals("$/__storage__/demo:data/list", session.debugSelectedStorageTreePath());
            Screen selectedChanged = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(selectedChanged.lines().get(base + 3)
                            .contains(EmacsRenderer.DEBUG_TREE_CHANGED_SELECTED_STYLE),
                    "选中的变化行保持白色背景，但改为红色前景以继续标记变化");
            assertFalse(selectedChanged.lines().get(base + 3)
                    .contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));
            assertFalse(selectedChanged.lines().get(base + 3)
                    .contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(treeCellText(selectedChanged, base + 3).contains("[1,2] → [1]"),
                    "选中状态仍显示旧值 → 新值");
            assertFalse(selectedChanged.lines().get(base + 2)
                    .contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));

            press(session, 'n');
            assertEquals("$/__storage__/demo:data/list[0]", session.debugSelectedStorageTreePath());
            Screen movedOffChanged = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(movedOffChanged.lines().get(base + 3).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE),
                    "选中移走后，变化行恢复红底白字");
            assertTrue(movedOffChanged.lines().get(base + 4).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertFalse(movedOffChanged.lines().get(base + 4).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));

            press(session, 'c', 'n');
            pumpForFinish(session);
            Screen finished = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertFalse(hasHighlight(finished));
            assertFalse(finished.lines().stream().anyMatch(line -> line.contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE)
                    || line.contains(EmacsRenderer.DEBUG_TREE_CHANGED_SELECTED_STYLE)));
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void newlyAddedCompoundMarksAndShowsItsNestedStringChildAsChanged() throws Exception {
        Path file = write("pack/data/demo/function/storage-tree-new-class.mcfunction", """
                say ready
                data modify storage minecraft:__memory__ new_class.class set value "io.github.bxwbb.text.Test"
                say done
                """);
        EmacsSession session = session(file);
        press(session, 'c', 'd');
        press(session, 'n');
        ctrlXSpace(session);
        session.handleKey(KeyEvent.meta('<'));
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 1);
            Screen screen = EmacsRenderer.render(session, 24, 100);
            int base = treeRootRow(screen);
            assertTrue(base >= 0, "应显示选中的游戏上下文树根");
            assertTrue(treeCellText(screen, base).startsWith("▾ {} Game context"));
            assertTrue(treeCellText(screen, base + 1).startsWith("  ▾ {} Storage"));
            assertTrue(treeCellText(screen, base + 2).startsWith("    ▾ {} minecraft:__memory__"));
            assertTrue(treeCellText(screen, base + 3).startsWith("      ▾ {} new_class"),
                    treeCellText(screen, base + 3));
            assertTrue(treeCellText(screen, base + 3).contains("(missing) → {")
                            && treeCellText(screen, base + 3).contains("class"),
                    "新增的复合标签本身仍标红并显示旧值→新值：" + treeCellText(screen, base + 3));
            assertTrue(screen.lines().get(base + 3).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));

            String childLine = treeCellText(screen, base + 4);
            assertTrue(childLine.strip().startsWith("\"\" class"), "class 节点应显示字符串类型徽标：" + childLine);
            assertTrue(childLine.contains("(missing) → \""),
                    "class 节点应显示自己新增的旧值→新值：" + childLine);
            assertTrue(childLine.contains("io.git") && childLine.contains("…"),
                    "窄窗口下长值保留开头并带省略号：" + childLine);
            assertTrue(screen.lines().get(base + 4).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE),
                    "新复合标签内部的 class 子节点行也应标红，而不是普通蓝底");
            assertFalse(screen.lines().get(base + 4).contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE));
            assertTrue(screen.lines().get(base + 5).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE));
            assertFalse(screen.lines().get(base + 5).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));

            press(session, 'n');
            press(session, 'n');
            press(session, 'n');
            press(session, 'n');
            assertEquals("$/__storage__/minecraft:__memory__/new_class/class",
                    session.debugSelectedStorageTreePath());
            Screen selectedChild = EmacsRenderer.render(session, 24, 100);
            assertTrue(selectedChild.lines().get(base + 4)
                    .contains(EmacsRenderer.DEBUG_TREE_CHANGED_SELECTED_STYLE));
            assertTrue(treeCellText(selectedChild, base + 4).contains("(missing) → \"io.git"),
                    "选中后仍能看到 class 的旧值→新值");

            Screen wide = EmacsRenderer.render(session, 24, 240);
            int wideBase = wide.cursorRow() + 5;
            assertTrue(wide.plainLine(wideBase + 4)
                            .contains("\"\" class (missing) → \"io.github.bxwbb.text.Test\""),
                    "宽窗口下应完整显示新增字符串的旧值→新值：" + wide.plainLine(wideBase + 4));

            press(session, 'c', 'n');
            pumpForFinish(session);
            Screen finished = EmacsRenderer.render(session, 24, 80);
            assertFalse(finished.lines().stream().anyMatch(line -> line.contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE)
                    || line.contains(EmacsRenderer.DEBUG_TREE_CHANGED_SELECTED_STYLE)));
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void scoreboardChangeUsesRedTreeRowAndInlineSummary() throws Exception {
        Path file = write("pack/data/demo/function/scoreboard-tree-changed.mcfunction", """
                scoreboard objectives add pts dummy
                scoreboard players set Alice pts 1
                say ready
                """);
        EmacsSession session = session(file);
        press(session, 'c', 'd');
        press(session, 'n');
        ctrlXSpace(session);
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 1);
            Screen changed = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            int row = changedTreeRow(changed, "Alice");
            assertTrue(changed.lines().get(row).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));
            assertTrue(treeCellText(changed, row).contains("→ 1"),
                    "新增分数应显示旧值缺失 → 新值：" + treeCellText(changed, row));
            assertTrue(leftTextContains(changed, "scoreboard pts Alice: 新增 1"),
                    changed.plainLine(row));

            press(session, 'c', 'n');
            pumpForFinish(session);
            Screen finished = EmacsRenderer.render(session, 24, 80);
            assertFalse(finished.lines().stream().anyMatch(line ->
                    line.contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE)
                            || line.contains(EmacsRenderer.DEBUG_TREE_CHANGED_SELECTED_STYLE)));
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void gameRuleChangeUsesRedTreeRowAndInlineSummary() throws Exception {
        Path file = write("pack/data/demo/function/gamerule-tree-changed.mcfunction", """
                gamerule keep_inventory true
                say ready
                """);
        EmacsSession session = session(file);
        session.resize(90, 80);
        press(session, 'c', 'd');
        ctrlXSpace(session);
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 0);
            Screen changed = EmacsRenderer.render(session, 90, LAYOUT_COLUMNS);
            int row = changedTreeRow(changed, "keep_inventory");
            assertTrue(changed.lines().get(row).contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE));
            assertTrue(treeCellText(changed, row).contains("false → true"),
                    treeCellText(changed, row));
            assertTrue(leftTextContains(changed, "gamerule keep_inventory: false → true"),
                    changed.plainLine(row));

            press(session, 'c', 'n');
            pumpForFinish(session);
            Screen finished = EmacsRenderer.render(session, 90, 80);
            assertFalse(finished.lines().stream().anyMatch(line ->
                    line.contains(EmacsRenderer.DEBUG_TREE_CHANGED_STYLE)
                            || line.contains(EmacsRenderer.DEBUG_TREE_CHANGED_SELECTED_STYLE)));
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void stepIntoEntersDirectFunctionAndStopsAfterItsFirstExecutedLine() throws Exception {
        Path main = write("pack/data/demo/function/step-into-direct.mcfunction", """
                say start
                function demo:lib/into_helper
                say end
                """);
        Path helper = write("pack/data/demo/function/lib/into_helper.mcfunction", """
                say helper first
                say helper second
                """);
        EmacsSession session = session(main);
        EditorWindow origin = session.selectedWindow();
        EditorBuffer source = origin.buffer();
        press(session, 'c', 'd');
        ctrlXSpace(session);
        session.handleKey(KeyEvent.meta('<'));
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 0);
            Screen before = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            int callRow = plainRowContaining(before, "function demo:lib/into_helper");
            assertTrue(callRow >= 0, "未显示下一行的 function 调用");
            assertTrue(before.lines().get(callRow).contains(
                            "\u001b[1;4;38;2;116;199;236mdemo:lib/into_helper"),
                    "普通代码行中 function 后面的函数名应使用另一种颜色：" + before.lines().get(callRow));

            press(session, 'c');
            type(session, "i");
            assertEquals("Stepping into next line...", session.message());
            assertFalse(hasHighlight(EmacsRenderer.render(session, 24, LAYOUT_COLUMNS)),
                    "开始步入后旧暂停块先隐藏，等待被调函数第一行执行完成后暂停");
            pumpUntil(session, () -> {
                DebugSession debug = session.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && session.buffer().displayName().equals("into_helper.mcfunction");
            }, "step into direct function");
            assertSame(origin, session.selectedWindow());
            assertEquals("into_helper.mcfunction", session.buffer().displayName());
            assertEquals(0, session.lineIndex());
            assertEquals("say helper first", session.buffer().line(0));
            assertTrue(session.message().startsWith("Paused:"), session.message());
            String reportInside = text(session.windows().get(1).buffer());
            assertTrue(reportInside.contains("start\n"), reportInside);
            assertTrue(reportInside.contains("helper first\n"), reportInside);
            assertFalse(reportInside.contains("helper second\n"), reportInside);
            assertFalse(reportInside.contains("end\n"), reportInside);

            // 进入函数内部后，普通的“下一步”只在当前函数逐行执行。
            press(session, 'c');
            type(session, "s");
            pumpUntil(session, () -> {
                DebugSession debug = session.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && session.buffer().displayName().equals("into_helper.mcfunction")
                        && session.lineIndex() == 1;
            }, "step over inside callee");
            assertEquals("say helper second", session.buffer().line(1));
            String reportStopped = text(session.windows().get(1).buffer());
            assertTrue(reportStopped.contains("helper second\n"), reportStopped);
            assertFalse(reportStopped.contains("end\n"), reportStopped);

            press(session, 'c', 'n');
            pumpForFinish(session);
            assertSame(origin, session.selectedWindow());
            assertSame(source, origin.buffer());
            assertEquals(0, session.lineIndex());
            String finalReport = text(session.windows().get(1).buffer());
            assertTrue(finalReport.contains("Status: finished\n"), finalReport);
            assertTrue(finalReport.contains("helper first\n"), finalReport);
            assertTrue(finalReport.contains("helper second\n"), finalReport);
            assertTrue(finalReport.contains("end\n"), finalReport);
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void stepIntoEntersFunctionInsideExecuteRunAndHighlightsItsName() throws Exception {
        Path main = write("pack/data/demo/function/step-into-execute.mcfunction", """
                say start
                execute store result storage minecraft:__memory__ new_tmp int 1 run function __redscript_tool__:new_class
                say end
                """);
        Path helper = write("pack/data/__redscript_tool__/function/new_class.mcfunction", """
                data modify storage minecraft:__memory__ new_class set value {class:"io.github.bxwbb.text.Test"}
                say new class helper
                """);
        EmacsSession session = session(main);
        EditorWindow origin = session.selectedWindow();
        EditorBuffer source = origin.buffer();
        press(session, 'c', 'd');
        ctrlXSpace(session);
        session.handleKey(KeyEvent.meta('<'));
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 0);
            Screen before = EmacsRenderer.render(session, 24, 260);
            int callRow = plainRowContaining(before, "execute store result storage minecraft:__memory__");
            assertTrue(callRow >= 0, "未显示 execute ... run function 调用行");
            assertTrue(before.lines().get(callRow).contains(
                            "\u001b[1;4;38;2;116;199;236m__redscript_tool__:new_class"),
                    "execute ... run function 的函数名也应高亮：" + before.lines().get(callRow));

            press(session, 'c');
            type(session, "i");
            assertEquals("Stepping into next line...", session.message());
            pumpUntil(session, () -> {
                DebugSession debug = session.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && session.buffer().displayName().equals("new_class.mcfunction");
            }, "step into function inside execute run");
            assertSame(origin, session.selectedWindow());
            assertEquals("new_class.mcfunction", session.buffer().displayName());
            assertEquals(0, session.lineIndex());
            assertTrue(session.buffer().line(0).startsWith("data modify storage minecraft:__memory__ new_class"),
                    session.buffer().line(0));
            String reportInside = text(session.windows().get(1).buffer());
            assertTrue(reportInside.contains("start\n"), reportInside);
            assertFalse(reportInside.contains("new class helper\n"), reportInside);
            assertFalse(reportInside.contains("end\n"), reportInside);

            press(session, 'c', 'n');
            pumpForFinish(session);
            assertSame(origin, session.selectedWindow());
            assertSame(source, origin.buffer());
            String finalReport = text(session.windows().get(1).buffer());
            assertTrue(finalReport.contains("Status: finished\n"), finalReport);
            assertTrue(finalReport.contains("new class helper\n"), finalReport);
            assertTrue(finalReport.contains("end\n"), finalReport);
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }

        // 断点/普通单步停在含 function 的暂停行时，整行虽然是淡蓝底，函数名仍用深青加粗高亮。
        EmacsSession pausedCall = session(main);
        press(pausedCall, 'c', 'd');
        press(pausedCall, 'n');
        ctrlXSpace(pausedCall);
        pausedCall.handleKey(KeyEvent.meta('<'));
        try {
            press(pausedCall, 'c', 'r');
            pumpForPauseAt(pausedCall, 1);
            Screen paused = EmacsRenderer.render(pausedCall, 24, 260);
            int row = paused.cursorRow();
            assertTrue(paused.lines().get(row).contains(EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE),
                    "暂停行仍为淡蓝整行背景");
            assertTrue(paused.lines().get(row).contains(
                            EmacsRenderer.DEBUG_FUNCTION_NAME_STYLE + "__redscript_tool__:new_class"),
                    "淡蓝暂停行上的函数名应使用深青色高亮：" + paused.lines().get(row));
            assertTrue(paused.plainLine(row).contains("execute store result storage minecraft:__memory__"));
            assertTrue(paused.lines().get(row).contains(
                            EmacsRenderer.DEBUG_COMMAND_STYLE + "execute"),
                    "暂停行应保留命令名高亮：" + paused.lines().get(row));
            assertTrue(paused.lines().get(row).contains(
                            EmacsRenderer.DEBUG_KEYWORD_STYLE + "store"),
                    "暂停行应保留关键字高亮：" + paused.lines().get(row));
            assertTrue(paused.lines().get(row).contains(
                            EmacsRenderer.DEBUG_NUMBER_STYLE + "1"),
                    "暂停行应保留数字高亮：" + paused.lines().get(row));
            press(pausedCall, 'c', 'n');
            pumpForFinish(pausedCall);
        } finally {
            if (pausedCall.debugSession() != null) {
                pausedCall.debugSession().close();
            }
        }
    }

    @Test
    void stepThroughExecuteFunctionBranchesOneByOneInUi() throws Exception {
        Path main = write("pack/data/demo/function/branch-step-ui.mcfunction",
                "execute as @a run function demo:branch/foo\n");
        write("pack/data/demo/function/branch/foo.mcfunction", "say AlphaBranchOutput\n");
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.readyOutputLines = List.of(
                "player has the following entity data: "
                        + "{Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}",
                "player has the following entity data: "
                        + "{Pos:[0.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}",
                "player has the following entity data: [I;1,2,3,4]",
                "player has the following entity data: [I;5,6,7,8]");
        EmacsSession session = new EmacsSession(EditorBuffer.open(main));
        session.setMinecraftServerLifecycle(server);
        session.resize(24, 80);
        press(session, 'c', 'd');
        ctrlXSpace(session);
        session.handleKey(KeyEvent.meta('<'));
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 0);
            press(session, 'c');
            type(session, "i");
            pumpUntil(session, () -> session.debugSession() != null
                    && session.debugSession().getState() == DebugState.PAUSED
                    && session.message().contains("Function call branch 1/2"),
                    "first function branch prompt");
            assertTrue(session.message().contains("00000001"), session.message());
            assertEquals("branch-step-ui.mcfunction", session.buffer().displayName());
            assertEquals(0, session.lineIndex());
            Screen firstBranchScreen = EmacsRenderer.render(session, 24, 120);
            assertTrue(firstBranchScreen.plainLine(0).contains("execute as @a run function"),
                    "分支暂停仍高亮 execute 行：" + firstBranchScreen.plainLine(0));
            assertTrue(plainLines(firstBranchScreen).stream()
                            .anyMatch(line -> line.contains("execute 执行中：函数调用分支 1/2")),
                    "分支 1 询问时应同时显示 execute 执行树：" + plainLines(firstBranchScreen));
            assertTrue(plainLines(firstBranchScreen).stream()
                            .anyMatch(line -> line.contains("as 子命令：@a，匹配 2 个实体")),
                    plainLines(firstBranchScreen).toString());
            assertTrue(plainLines(firstBranchScreen).stream()
                            .anyMatch(line -> line.contains("等待选择：i 步入 / s 步进")),
                    plainLines(firstBranchScreen).toString());

            type(session, "i");
            pumpUntil(session, () -> session.debugSession() != null
                    && session.debugSession().getState() == DebugState.PAUSED
                    && session.buffer().displayName().equals("foo.mcfunction"),
                    "enter first branch function");
            assertEquals(0, session.lineIndex());
            assertTrue(text(session.windows().get(1).buffer()).contains("AlphaBranchOutput"),
                    text(session.windows().get(1).buffer()));

            press(session, 'c');
            type(session, "s");
            pumpUntil(session, () -> session.debugSession() != null
                    && session.debugSession().getState() == DebugState.PAUSED
                    && session.message().contains("Function call branch 2/2"),
                    "second function branch prompt");
            assertTrue(session.message().contains("00000005"), session.message());
            assertEquals("branch-step-ui.mcfunction", session.buffer().displayName());
            assertEquals(0, session.lineIndex());
            Screen secondBranchScreen = EmacsRenderer.render(session, 24, 120);
            assertTrue(plainLines(secondBranchScreen).stream()
                            .anyMatch(line -> line.contains("execute 执行中：函数调用分支 2/2")),
                    "分支 2 询问时应刷新 execute 执行树：" + plainLines(secondBranchScreen));
            assertTrue(plainLines(secondBranchScreen).stream()
                            .anyMatch(line -> line.contains("运行命令：function demo:branch/foo")),
                    "已完成分支应显示真实 run 节点：" + plainLines(secondBranchScreen));

            type(session, "s");
            pumpUntil(session, () -> session.debugSession() != null
                    && session.debugSession().getState() == DebugState.PAUSED
                    && session.message().startsWith("Paused")
                    && session.buffer().displayName().equals("branch-step-ui.mcfunction"),
                    "finish execute after last branch");
            assertEquals(0, session.lineIndex());
            String report = text(session.windows().get(1).buffer());
            assertEquals(2,
                    report.lines().filter(line -> line.contains("AlphaBranchOutput")).count(),
                    report);

            press(session, 'c');
            type(session, "n");
            pumpForFinish(session);
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void steppingFromPreviousLineStartsExecuteBranchPrompts() throws Exception {
        Path main = write("pack/data/demo/function/branch-step-from-previous.mcfunction",
                """
                say start
                execute as @a run function demo:branch/foo
                """);
        write("pack/data/demo/function/branch/foo.mcfunction", "say AlphaBranchOutput\n");
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.readyOutputLines = List.of(
                "player has the following entity data: "
                        + "{Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}",
                "player has the following entity data: "
                        + "{Pos:[0.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}",
                "player has the following entity data: [I;1,2,3,4]",
                "player has the following entity data: [I;5,6,7,8]");
        EmacsSession session = new EmacsSession(EditorBuffer.open(main));
        session.setMinecraftServerLifecycle(server);
        session.resize(24, 80);
        press(session, 'c', 'd');
        ctrlXSpace(session);
        session.handleKey(KeyEvent.meta('<'));
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 0);
            press(session, 'c');
            type(session, "s");
            pumpUntil(session, () -> session.debugSession() != null
                    && session.debugSession().getState() == DebugState.PAUSED
                    && session.message().contains("Function call branch 1/2"),
                    "first function branch prompt after stepping from previous line");
            assertEquals("branch-step-from-previous.mcfunction", session.buffer().displayName());
            assertEquals(1, session.lineIndex());
            Screen branchScreen = EmacsRenderer.render(session, 24, 120);
            assertTrue(plainLines(branchScreen).stream()
                            .anyMatch(line -> line.contains("execute 执行中：函数调用分支 1/2")),
                    "从上一行步进进入分支模式时也应显示 execute 执行树："
                            + plainLines(branchScreen));

            type(session, "s");
            pumpUntil(session, () -> session.debugSession() != null
                    && session.debugSession().getState() == DebugState.PAUSED
                    && session.message().contains("Function call branch 2/2"),
                    "second function branch prompt after stepping over first branch");
            assertEquals("branch-step-from-previous.mcfunction", session.buffer().displayName());
            assertEquals(1, session.lineIndex());

            type(session, "s");
            pumpUntil(session, () -> session.debugSession() != null
                    && session.debugSession().getState() == DebugState.PAUSED
                    && session.message().startsWith("Paused")
                    && session.buffer().displayName().equals(
                    "branch-step-from-previous.mcfunction"),
                    "finish execute after stepping over both branches");
            press(session, 'c');
            type(session, "n");
            pumpForFinish(session);
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void breakpointOnFunctionCallPausesBeforeCallAndStepOverThenExecutesWholeFunction() throws Exception {
        Path main = write("pack/data/demo/function/break-on-call.mcfunction", """
                say start
                function demo:lib/call_helper
                say end
                """);
        write("pack/data/demo/function/lib/call_helper.mcfunction", """
                say helper one
                say helper two
                """);

        EmacsSession stepping = session(main);
        press(stepping, 'c', 'd');
        press(stepping, 'n');
        ctrlXSpace(stepping);
        stepping.handleKey(KeyEvent.meta('<'));
        try {
            press(stepping, 'c', 'r');
            pumpForPauseAt(stepping, 1);
            String before = text(stepping.windows().get(1).buffer());
            assertTrue(before.contains("start\n"), before);
            assertFalse(before.contains("helper one\n"),
                    "断点位于函数调用行时，应先停在执行前，不能已经执行被调函数");
            assertEquals("function demo:lib/call_helper", stepping.buffer().line(1));
            assertEquals(1, stepping.lineIndex());
            Screen stoppedBefore = EmacsRenderer.render(stepping, 24, LAYOUT_COLUMNS);
            assertTrue(stoppedBefore.lines().get(stoppedBefore.cursorRow())
                            .contains(EmacsRenderer.DEBUG_FUNCTION_NAME_STYLE + "demo:lib/call_helper"),
                    "调用行暂停时函数名仍应有深青高亮");

            press(stepping, 'c');
            type(stepping, "i");
            pumpUntil(stepping, () -> {
                DebugSession debug = stepping.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && stepping.buffer().displayName().equals("call_helper.mcfunction");
            }, "step into function from breakpoint on call line");
            assertEquals(0, stepping.lineIndex());
            assertEquals("say helper one", stepping.buffer().line(0));
            String inside = text(stepping.windows().get(1).buffer());
            assertTrue(inside.contains("helper one\n"), inside);
            assertFalse(inside.contains("helper two\n"), inside);
            press(stepping, 'c', 'n');
            pumpForFinish(stepping);
        } finally {
            if (stepping.debugSession() != null) {
                stepping.debugSession().close();
            }
        }

        EmacsSession over = session(main);
        press(over, 'c', 'd');
        press(over, 'n');
        ctrlXSpace(over);
        over.handleKey(KeyEvent.meta('<'));
        try {
            press(over, 'c', 'r');
            pumpForPauseAt(over, 1);
            assertFalse(text(over.windows().get(1).buffer()).contains("helper one\n"));
            press(over, 'c');
            type(over, "s");
            assertEquals("Next line calls a function: i Into  s Over  (C-g Cancel)",
                    over.message());
            type(over, "s");
            assertEquals("Stepping to next line...", over.message());
            pumpForPauseAt(over, 1);
            assertEquals("function demo:lib/call_helper", over.buffer().line(1));
            String after = text(over.windows().get(1).buffer());
            assertTrue(after.contains("helper one\n"),
                    "在调用行按 C-c s 必须完整执行被调函数");
            assertTrue(after.contains("helper two\n"), after);
            assertFalse(after.contains("end\n"), after);
            assertTrue(over.message().startsWith("Paused:"), over.message());
            press(over, 'c', 'n');
            pumpForFinish(over);
            String finished = text(over.windows().get(1).buffer());
            assertTrue(finished.contains("helper two\n"), finished);
            assertTrue(finished.contains("end\n"), finished);
        } finally {
            if (over.debugSession() != null) {
                over.debugSession().close();
            }
        }
    }

    @Test
    void stepIntoCanEnterAFunctionCalledOnTheFirstLineOfAnotherFunction() throws Exception {
        Path main = write("pack/data/demo/function/nested-step-into.mcfunction", """
                say start
                function demo:lib/outer_fn
                say end
                """);
        write("pack/data/demo/function/lib/outer_fn.mcfunction", """
                function demo:lib/inner_fn
                say outer after
                """);
        write("pack/data/demo/function/lib/inner_fn.mcfunction", """
                say inner one
                say inner two
                """);
        EmacsSession session = session(main);
        EditorWindow origin = session.selectedWindow();
        EditorBuffer source = origin.buffer();
        press(session, 'c', 'd');
        ctrlXSpace(session);
        session.handleKey(KeyEvent.meta('<'));
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 0);
            press(session, 'c');
            type(session, "i");
            pumpUntil(session, () -> {
                DebugSession debug = session.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && session.buffer().displayName().equals("outer_fn.mcfunction");
            }, "enter outer function and pause before nested call");
            assertEquals(0, session.lineIndex());
            assertEquals("function demo:lib/inner_fn", session.buffer().line(0));
            String outerReport = text(session.windows().get(1).buffer());
            assertTrue(outerReport.contains("start\n"), outerReport);
            assertFalse(outerReport.contains("inner one\n"),
                    "进入外层函数后，停在它第一行的嵌套函数调用之前，不应已经执行内层函数");
            Screen outerScreen = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(outerScreen.lines().get(outerScreen.cursorRow()).contains(
                            EmacsRenderer.DEBUG_FUNCTION_NAME_STYLE + "demo:lib/inner_fn"),
                    "外层函数内的嵌套调用行被暂停时函数名也高亮");

            press(session, 'c');
            type(session, "i");
            pumpUntil(session, () -> {
                DebugSession debug = session.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && session.buffer().displayName().equals("inner_fn.mcfunction");
            }, "step into nested function");
            assertEquals(0, session.lineIndex());
            assertEquals("say inner one", session.buffer().line(0));
            String innerReport = text(session.windows().get(1).buffer());
            assertTrue(innerReport.contains("inner one\n"), innerReport);
            assertFalse(innerReport.contains("inner two\n"), innerReport);
            assertFalse(innerReport.contains("outer after\n"), innerReport);
            assertFalse(innerReport.contains("end\n"), innerReport);

            press(session, 'c');
            type(session, "s");
            pumpUntil(session, () -> {
                DebugSession debug = session.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && session.buffer().displayName().equals("inner_fn.mcfunction")
                        && session.lineIndex() == 1;
            }, "step inside nested function");
            assertEquals("say inner two", session.buffer().line(1));
            String innerSecond = text(session.windows().get(1).buffer());
            assertTrue(innerSecond.contains("inner two\n"), innerSecond);
            assertFalse(innerSecond.contains("outer after\n"), innerSecond);

            press(session, 'c', 'n');
            pumpForFinish(session);
            assertSame(origin, session.selectedWindow());
            assertSame(source, origin.buffer());
            assertEquals(0, session.lineIndex());
            String finished = text(session.windows().get(1).buffer());
            assertTrue(finished.contains("Status: finished\n"), finished);
            assertTrue(finished.contains("inner one\n"), finished);
            assertTrue(finished.contains("inner two\n"), finished);
            assertTrue(finished.contains("outer after\n"), finished);
            assertTrue(finished.contains("end\n"), finished);
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void stepIntoEntersReturnRunFunctionNestedInAnotherFunction() throws Exception {
        Path main = write("pack/data/demo/function/return-run-step.mcfunction", """
                say start
                function demo:lib/return_outer
                say end
                """);
        write("pack/data/demo/function/lib/return_outer.mcfunction", """
                return run function demo:lib/return_inner
                say outer never
                """);
        write("pack/data/demo/function/lib/return_inner.mcfunction", """
                say inner
                return 9
                say inner never
                """);
        EmacsSession session = session(main);
        EditorWindow origin = session.selectedWindow();
        EditorBuffer source = origin.buffer();
        press(session, 'c', 'd');
        ctrlXSpace(session);
        session.handleKey(KeyEvent.meta('<'));
        try {
            press(session, 'c', 'r');
            pumpForPauseAt(session, 0);

            press(session, 'c');
            type(session, "i");
            pumpUntil(session, () -> {
                DebugSession debug = session.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && session.buffer().displayName().equals("return_outer.mcfunction");
            }, "enter outer function that returns a nested function call");
            assertEquals(0, session.lineIndex());
            assertEquals("return run function demo:lib/return_inner", session.buffer().line(0));
            String outerReport = text(session.windows().get(1).buffer());
            assertTrue(outerReport.contains("start\n"), outerReport);
            assertFalse(outerReport.contains("inner\n"), outerReport);

            press(session, 'c');
            type(session, "i");
            pumpUntil(session, () -> {
                DebugSession debug = session.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && session.buffer().displayName().equals("return_inner.mcfunction");
            }, "step into function nested under return run");
            assertEquals(0, session.lineIndex());
            assertEquals("say inner", session.buffer().line(0));
            String innerReport = text(session.windows().get(1).buffer());
            assertTrue(innerReport.contains("inner\n"), innerReport);
            assertFalse(innerReport.contains("end\n"), innerReport);

            press(session, 'c');
            type(session, "s");
            pumpUntil(session, () -> {
                DebugSession debug = session.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && session.buffer().displayName().equals("return_inner.mcfunction")
                        && session.lineIndex() == 1;
            }, "pause on return value line in nested function");
            assertEquals("return 9", session.buffer().line(1));
            String returnedReport = text(session.windows().get(1).buffer());
            assertTrue(returnedReport.contains("inner\n"), returnedReport);
            assertFalse(returnedReport.contains("outer never\n"), returnedReport);
            Screen returnedScreen = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            boolean showsReturnValue = false;
            for (int row = 0; row < returnedScreen.lines().size(); row++) {
                if (returnedScreen.plainLine(row).contains("Return 9")) {
                    showsReturnValue = true;
                    break;
                }
            }
            assertTrue(showsReturnValue, "暂停在内联 return 行时应显示返回 9 的摘要");

            press(session, 'c', 'n');
            pumpForFinish(session);
            assertSame(origin, session.selectedWindow());
            assertSame(source, origin.buffer());
            assertEquals(0, session.lineIndex());
            String finished = text(session.windows().get(1).buffer());
            assertTrue(finished.contains("Status: finished\n"), finished);
            assertTrue(finished.contains("inner\n"), finished);
            assertTrue(finished.contains("end\n"), finished);
            assertFalse(finished.contains("outer never\n"), finished);
            assertFalse(finished.contains("inner never\n"), finished);
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void normalRunIgnoresBreakpointsAndDebugShortcutsRequireAnActiveSession() throws Exception {
        Path file = write("pack/data/demo/function/normal.mcfunction", """
                say normal first
                say normal second
                """);
        EmacsSession normal = session(file);
        ctrlXSpace(normal);
        assertFalse(normal.isDebugMode());
        press(normal, 'c', 's');
        assertEquals("(No changes need to be saved)", normal.message());
        press(normal, 'c', 'n');
        assertEquals("No active debug session", normal.message());
        press(normal, 'c', 'r');
        pumpNormalServerRun(normal);
        assertTrue(normal.debugSession() == null);
        assertEquals(2, normal.windowCount());
        assertTrue(normal.message().startsWith("Simulation finished: commands=2;"), normal.message());
        String report = text(normal.windows().get(1).buffer());
        assertTrue(report.startsWith("RedTrace simulation run\n"), report);
        assertTrue(report.contains("normal first\n"), report);
        assertFalse(hasHighlight(EmacsRenderer.render(normal, 24, LAYOUT_COLUMNS)),
                "普通模式运行到断点不应暂停或高亮");

        EmacsSession debug = session(file);
        ctrlXSpace(debug);
        EditorWindow origin = debug.selectedWindow();
        EditorBuffer source = origin.buffer();
        press(debug, 'c', 'd');
        try {
            press(debug, 'c', 'r');
            pumpForPauseAt(debug, 0);
            assertTrue(hasHighlight(EmacsRenderer.render(debug, 24, LAYOUT_COLUMNS)));
            press(debug, 'c', 'q');
            assertFalse(debug.isDebugMode());
            assertTrue(debug.debugSession() == null);
            assertSame(origin, debug.selectedWindow());
            assertSame(source, origin.buffer());
            assertEquals(0, debug.lineIndex());
            assertFalse(hasHighlight(EmacsRenderer.render(debug, 24, LAYOUT_COLUMNS)));
            String cancelled = text(debug.windows().get(1).buffer());
            assertTrue(cancelled.contains("Status: cancelled\n"), cancelled);
            assertEquals("Returned to normal mode", debug.message());
        } finally {
            if (debug.debugSession() != null) {
                debug.debugSession().close();
            }
        }
    }

    @Test
    void debugPausedMacroLineExpandsHoverArgumentsAndRestoresWhenCursorLeaves() throws Exception {
        Path main = write("pack/data/demo/function/macro-debug-hover.mcfunction", """
                data modify storage t:d args set value {name:"Alex"}
                function demo:macros/greet with storage t:d args
                """);
        Path macro = write("pack/data/demo/function/macros/greet.mcfunction",
                "$say hello $(name)\n");
        EmacsSession session = session(main);
        assertTrue(session.openFile(macro.toString()));
        ctrlXSpace(session);
        assertTrue(session.hasBreakpointAt(0));
        assertTrue(session.openFile(main.toString()));
        press(session, 'c', 'd');
        try {
            press(session, 'c', 'r');
            pumpUntil(session, () -> {
                DebugSession debug = session.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && session.buffer().displayName().equals("greet.mcfunction");
            }, "pause inside macro function");

            EditorWindow window = session.selectedWindow();
            window.charOffset = 0;
            long start = 80_000L;
            session.tickHover(start);
            session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);
            assertTrue(session.macroHoverPreview() != null,
                    "调试暂停在已调用宏函数时应显示参数展开结果");
            assertEquals("say hello Alex", session.macroHoverPreview().text());
            Screen shown = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(shown.plainLine(0).contains("say hello Alex"),
                    "调试暂停行应显示展开后的宏行：" + shown.plainLine(0));

            window.charOffset = 1;
            session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS + 100);
            assertTrue(session.macroHoverPreview() == null);
            Screen restored = EmacsRenderer.render(session, 24, LAYOUT_COLUMNS);
            assertTrue(restored.plainLine(0).contains("$say hello $(name)"),
                    "光标离开后应恢复原始宏行：" + restored.plainLine(0));
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }
}
