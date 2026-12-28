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

class WindowManagementTest {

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

    private static void ctrlX(EmacsSession session, char key) {
        press(session, 'x');
        type(session, String.valueOf(key));
    }

    @Test
    void splitBelowCreatesIndependentViewsOfSharedBufferWithSeparateModeLines() throws IOException {
        Path file = write("shared.mcfunction", "say one\nsay two\nsay three\n");
        EmacsSession session = session(file);
        EditorWindow top = session.selectedWindow();
        assertEquals(1, session.windowCount());
        assertEquals(22, top.viewportRows());

        ctrlX(session, '2');
        assertEquals(2, session.windowCount());
        List<EditorWindow> windows = session.windows();
        EditorWindow bottom = windows.get(1);
        assertSame(top, windows.get(0));
        assertSame(bottom, session.selectedWindow());
        assertSame(top.buffer(), bottom.buffer());
        assertEquals(10, top.viewportRows());
        assertEquals(10, bottom.viewportRows());
        assertEquals(80 - EmacsRenderer.breakpointGutterWidth(), top.viewportColumns());
        assertEquals(top.viewportColumns(), bottom.viewportColumns());

        Screen split = EmacsRenderer.render(session, 24, 80);
        assertTrue(split.plainLine(10).startsWith("-- NORMAL --  -:---  shared.mcfunction"), split.plainLine(10));
        assertTrue(split.plainLine(22).startsWith("-- NORMAL --  -:---  shared.mcfunction"), split.plainLine(22));
        assertTrue(split.lines().get(22).contains(EmacsRenderer.RESET + EmacsRenderer.REVERSE_VIDEO),
                "选中的下方窗口 mode line 应反显");
        assertFalse(split.lines().get(10).contains(EmacsRenderer.REVERSE_VIDEO),
                "未选中的上方窗口 mode line 不应反显");
        assertEquals("─".repeat(80), split.plainLine(11), "上下窗口之间应有一整行制表符横线");
        assertTrue(split.plainLine(23).startsWith("Split below: new window selected"), split.plainLine(23));
        assertEquals(12, split.cursorRow());
        assertEquals(EmacsRenderer.totalGutterWidth(session.selectedWindow()), split.cursorColumn());

        session.handleKey(KeyEvent.ctrl('n'));
        type(session, "X");
        assertEquals(1, bottom.lineIndex());
        assertEquals(1, bottom.charOffset());
        assertEquals(0, top.lineIndex());
        assertEquals(0, top.charOffset());
        assertEquals("Xsay two", bottom.buffer().line(1));
        assertTrue(top.buffer().isModified());

        Screen edited = EmacsRenderer.render(session, 24, 80);
        assertTrue(edited.plainLine(10).contains("-:**-"), edited.plainLine(10));
        assertTrue(edited.plainLine(22).contains("-:**-"), edited.plainLine(22));

        ctrlX(session, 'o');
        assertSame(top, session.selectedWindow());
        assertEquals("Window 1/2", session.message());
        assertEquals(0, session.lineIndex());
        assertEquals(0, top.charOffset());
        assertEquals(1, bottom.lineIndex());
        assertEquals(1, bottom.charOffset());

        Screen switched = EmacsRenderer.render(session, 24, 80);
        assertTrue(switched.lines().get(10).contains(EmacsRenderer.RESET + EmacsRenderer.REVERSE_VIDEO));
        assertFalse(switched.lines().get(22).contains(EmacsRenderer.REVERSE_VIDEO));
        assertEquals(0, switched.cursorRow());
    }

    @Test
    void splitRightCreatesSideBySideWindowsWithOwnWidthsAndCursorPosition() throws IOException {
        Path file = write("side.txt", "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ\nsecond line\n");
        EmacsSession session = session(file);
        ctrlX(session, '3');
        assertEquals(2, session.windowCount());
        List<EditorWindow> windows = session.windows();
        EditorWindow left = windows.get(0);
        EditorWindow right = windows.get(1);
        assertSame(right, session.selectedWindow());
        assertSame(left.buffer(), right.buffer());
        assertEquals(22, left.viewportRows());
        assertEquals(22, right.viewportRows());
        assertEquals(39, left.viewportColumns());
        assertEquals(40, right.viewportColumns());

        Screen screen = EmacsRenderer.render(session, 24, 80);
        assertEquals(80, screen.plainLine(0).length());
        String modes = screen.plainLine(22);
        int firstBadge = modes.indexOf("-- NORMAL --");
        int secondBadge = modes.indexOf("-- NORMAL --", firstBadge + 1);
        assertEquals(0, firstBadge);
        assertEquals(40, secondBadge, modes);
        String rawModes = screen.lines().get(22);
        assertTrue(rawModes.contains(EmacsRenderer.RESET + EmacsRenderer.INACTIVE_MODE_LINE_STYLE));
        assertTrue(rawModes.contains(EmacsRenderer.RESET + EmacsRenderer.REVERSE_VIDEO));
        assertEquals(0, screen.cursorRow());
        assertEquals(40 + EmacsRenderer.totalGutterWidth(right), screen.cursorColumn(),
                "光标属于右侧选中窗口");
        assertEquals('│', screen.plainLine(0).charAt(39), "左右窗口之间应有竖线");
        assertEquals('│', screen.plainLine(22).charAt(39), "竖线应穿过两个窗口 mode line 所在行");
        assertTrue(screen.lines().get(0).contains(EmacsRenderer.SEPARATOR_STYLE));

        session.handleKey(KeyEvent.ctrl('f'));
        session.handleKey(KeyEvent.ctrl('n'));
        assertEquals(1, right.lineIndex());
        assertEquals(1, right.charOffset());
        assertEquals(0, left.lineIndex());
        assertEquals(0, left.charOffset());
        Screen moved = EmacsRenderer.render(session, 24, 80);
        assertEquals(1, moved.cursorRow());
        assertEquals(41 + EmacsRenderer.totalGutterWidth(right), moved.cursorColumn());
    }

    @Test
    void otherWindowCyclesAndDeleteWindowRestoresGeometryForSurvivors() throws IOException {
        Path file = write("three.txt", "first\nsecond\n");
        EmacsSession session = session(file);
        ctrlX(session, '2');
        ctrlX(session, '2');
        assertEquals(3, session.windowCount());
        List<EditorWindow> three = session.windows();
        EditorWindow first = three.get(0);
        EditorWindow second = three.get(1);
        EditorWindow third = three.get(2);
        assertSame(third, session.selectedWindow());
        assertEquals(10, first.viewportRows());
        assertEquals(4, second.viewportRows());
        assertEquals(4, third.viewportRows());

        ctrlX(session, 'o');
        assertSame(first, session.selectedWindow());
        assertEquals("Window 1/3", session.message());
        ctrlX(session, 'o');
        assertSame(second, session.selectedWindow());
        assertEquals("Window 2/3", session.message());

        ctrlX(session, '0');
        assertEquals(2, session.windowCount());
        assertEquals(List.of(first, third), session.windows());
        assertSame(third, session.selectedWindow());
        assertEquals("Deleted window", session.message());
        assertEquals(10, first.viewportRows());
        assertEquals(10, third.viewportRows());

        ctrlX(session, '0');
        assertEquals(1, session.windowCount());
        assertSame(first, session.selectedWindow());
        assertEquals(22, first.viewportRows());
        assertEquals(80, first.viewportColumns());
        assertEquals("Deleted window", session.message());

        ctrlX(session, '0');
        assertEquals(1, session.windowCount());
        assertEquals("Only one window", session.message());
        Screen finalScreen = EmacsRenderer.render(session, 24, 80);
        assertEquals(24, finalScreen.lines().size());
        assertTrue(finalScreen.plainLine(22).startsWith("-- NORMAL --"));
        assertTrue(finalScreen.lines().get(22).contains(EmacsRenderer.REVERSE_VIDEO));
    }

    @Test
    void openingAnotherFileReplacesOnlySelectedWindowAndKeepsDirtyStatesIndependent() throws IOException {
        Path first = write("a.mcfunction", "say a\n");
        Path second = write("b.mcfunction", "say b\n");
        EmacsSession session = session(first);
        ctrlX(session, '3');
        EditorWindow left = session.windows().get(0);
        EditorWindow right = session.selectedWindow();
        EditorBuffer firstBuffer = left.buffer();
        assertSame(firstBuffer, right.buffer());

        assertTrue(session.openFile(second.toString()));
        assertSame(left, session.windows().get(0));
        assertSame(right, session.selectedWindow());
        assertSame(firstBuffer, left.buffer());
        assertNotSame(firstBuffer, right.buffer());
        assertEquals("b.mcfunction", right.buffer().displayName());

        type(session, "X");
        assertFalse(left.buffer().isModified());
        assertTrue(right.buffer().isModified());
        assertFalse(firstBuffer.isModified());

        Screen screen = EmacsRenderer.render(session, 24, 80);
        String modes = screen.plainLine(22);
        String leftMode = modes.substring(0, 40);
        String rightMode = modes.substring(40);
        assertTrue(leftMode.contains("-:---  a.mcfunction"), leftMode);
        assertTrue(rightMode.contains("-:**-  b.mcfunction"), rightMode);
        assertEquals("Xsay b", right.buffer().line(0));
        assertEquals("say a", left.buffer().line(0));
        assertEquals(0, left.lineIndex());
        assertEquals(1, right.charOffset());
    }

    @Test
    void deletingOtherWindowsAndSoleModifiedViewAreGuardedButSharedModifiedBufferIsSafe() throws IOException {
        Path first = write("guard-a.mcfunction", "say a\n");
        Path second = write("guard-b.mcfunction", "say b\n");
        EmacsSession session = session(first);
        ctrlX(session, '2');
        EditorWindow top = session.windows().get(0);
        EditorWindow bottom = session.selectedWindow();
        assertTrue(session.openFile(second.toString()));
        assertEquals("guard-b.mcfunction", bottom.buffer().displayName());
        assertEquals("guard-a.mcfunction", top.buffer().displayName());
        type(session, "X");

        ctrlX(session, 'o');
        assertSame(top, session.selectedWindow());
        ctrlX(session, '1');
        assertEquals(2, session.windowCount());
        assertEquals("Unsaved changes in another window; save before deleting other windows", session.message());

        ctrlX(session, 'o');
        assertSame(bottom, session.selectedWindow());
        ctrlX(session, '0');
        assertEquals(2, session.windowCount());
        assertEquals("Unsaved changes; save before deleting the only window showing this buffer",
                session.message());

        press(session, 'x');
        type(session, "s");
        assertFalse(bottom.buffer().isModified());
        ctrlX(session, '0');
        assertEquals(1, session.windowCount());
        assertSame(top, session.selectedWindow());
        assertEquals("Deleted window", session.message());
        assertFalse(top.buffer().isModified());

        // 另一个场景：两个窗口显示同一个已修改缓冲区时，删掉一个不会丢失内容。
        EmacsSession shared = session(first);
        ctrlX(shared, '2');
        EditorWindow sharedBottom = shared.selectedWindow();
        type(shared, "Y");
        assertTrue(sharedBottom.buffer().isModified());
        ctrlX(shared, '1');
        assertEquals(1, shared.windowCount());
        assertSame(sharedBottom, shared.selectedWindow());
        assertEquals("Deleted other windows", shared.message());
        assertTrue(shared.selectedWindow().buffer().isModified());
        assertEquals("Ysay a", shared.selectedWindow().buffer().line(0));
    }

    @Test
    void splitRespectsMinimumSizeAndTooSmallTerminalCollapsesLayout() throws IOException {
        Path file = write("small.mcfunction", "say one\nsay two\n");
        EmacsSession narrow = session(file);
        narrow.resize(10, 30);
        ctrlX(narrow, '3');
        assertEquals(2, narrow.windowCount());
        assertEquals(15, narrow.selectedWindow().viewportColumns() + EmacsRenderer.breakpointGutterWidth());
        ctrlX(narrow, '3');
        assertEquals(2, narrow.windowCount());
        assertEquals("Window is too small to split right", narrow.message());

        EmacsSession shortSession = session(file);
        shortSession.resize(6, 80);
        ctrlX(shortSession, '2');
        assertEquals(2, shortSession.windowCount());
        ctrlX(shortSession, '2');
        assertEquals(2, shortSession.windowCount());
        assertEquals("Window is too small to split below", shortSession.message());

        EditorWindow selected = shortSession.selectedWindow();
        Screen tiny = EmacsRenderer.render(shortSession, 3, 80);
        assertEquals(1, shortSession.windowCount());
        assertSame(selected, shortSession.selectedWindow());
        assertEquals("Window layout collapsed: terminal too small", shortSession.message());
        assertEquals(3, tiny.lines().size());
        assertEquals(0, tiny.cursorRow());
        assertTrue(tiny.plainLine(1).startsWith("-- NORMAL --"));
    }

    @Test
    void existingBufferCanBeShownInAChosenWindowAsFoundationForOutputPanes() throws IOException {
        Path first = write("pane-a.txt", "aaa\n");
        Path second = write("pane-b.txt", "bbb\n");
        EmacsSession session = session(first);
        EditorWindow top = session.selectedWindow();
        EditorBuffer firstBuffer = top.buffer();
        ctrlX(session, '2');
        EditorWindow bottom = session.selectedWindow();

        EditorBuffer paneBuffer = EditorBuffer.open(second);
        assertTrue(session.showBufferInWindow(bottom, paneBuffer));
        assertSame(top, session.windows().get(0));
        assertSame(bottom, session.selectedWindow());
        assertSame(paneBuffer, bottom.buffer());
        assertSame(paneBuffer, session.buffer());
        assertSame(firstBuffer, top.buffer());
        assertEquals("Showing pane-b.txt", session.message());

        type(session, "#");
        assertEquals("#bbb", paneBuffer.line(0));
        assertTrue(paneBuffer.isModified());
        assertFalse(firstBuffer.isModified());

        assertFalse(session.showBufferInWindow(bottom, firstBuffer));
        assertEquals("Unsaved changes; save before replacing this window's buffer", session.message());
        assertSame(paneBuffer, bottom.buffer());

        // 未修改的另一个窗口可以被重新指向同一个缓冲区，两个窗口随之共享它。
        assertTrue(session.showBufferInWindow(top, paneBuffer));
        assertSame(paneBuffer, top.buffer());
        assertSame(paneBuffer, bottom.buffer());
        assertTrue(paneBuffer.isModified());
    }

    @Test
    void boxDrawingSeparatorsUseJunctionsWhereNestedSplitsMeet() throws IOException {
        Path file = write("junction.txt", "one\ntwo\nthree\nfour\n");
        EmacsSession session = session(file);
        ctrlX(session, '2');
        ctrlX(session, '3');
        Screen screen = EmacsRenderer.render(session, 24, 80);

        String horizontal = screen.plainLine(11);
        assertEquals(80, horizontal.length());
        assertEquals("─".repeat(39) + "┬" + "─".repeat(40), horizontal,
                "上方全宽窗口与下方左右分割的交点应是带向下分支的 ┬");
        assertTrue(screen.lines().get(11).contains(EmacsRenderer.SEPARATOR_STYLE));
        assertEquals('│', screen.plainLine(12).charAt(39));
        assertEquals('│', screen.plainLine(22).charAt(39), "竖线应穿过 mode line 所在行");
        assertEquals(-1, screen.plainLine(0).indexOf('│'), "只有上方全宽窗口的行不应出现竖线");
        assertEquals(-1, screen.plainLine(10).indexOf('│'), "上方 mode line 不应被下方竖线打断");
        assertEquals(80, screen.plainLine(22).length());
    }

    @Test
    void verticalResizeKeysAdjustHeightStopAtMinimumAndBalance() throws IOException {
        Path file = write("resize-height.txt", "one\ntwo\nthree\nfour\nfive\nsix\nseven\neight\n");
        EmacsSession session = session(file);
        ctrlX(session, '2');
        EditorWindow top = session.windows().get(0);
        EditorWindow bottom = session.selectedWindow();
        assertEquals(10, top.viewportRows());
        assertEquals(10, bottom.viewportRows());

        ctrlX(session, '^');
        assertEquals(9, top.viewportRows());
        assertEquals(11, bottom.viewportRows());
        Screen taller = EmacsRenderer.render(session, 24, 80);
        assertTrue(taller.plainLine(9).startsWith("-- NORMAL --"));
        assertEquals("─".repeat(80), taller.plainLine(10));
        assertEquals(11, taller.cursorRow());

        ctrlX(session, '^');
        assertEquals(8, top.viewportRows());
        assertEquals(12, bottom.viewportRows());
        ctrlX(session, '-');
        assertEquals(9, top.viewportRows());
        assertEquals(11, bottom.viewportRows());

        int guard = 0;
        while (session.shrinkWindowHeight() && guard++ < 30) {
            // 收缩到极限
        }
        assertEquals("Cannot resize further: window is at minimum size", session.message());
        assertEquals(1, bottom.viewportRows());
        assertEquals(19, top.viewportRows());
        Screen minimum = EmacsRenderer.render(session, 24, 80);
        assertEquals("─".repeat(80), minimum.plainLine(20));

        assertTrue(session.enlargeWindowHeight());
        assertEquals(2, bottom.viewportRows());
        assertEquals(18, top.viewportRows());
        ctrlX(session, '+');
        assertEquals("Balanced windows", session.message());
        assertEquals(10, top.viewportRows());
        assertEquals(10, bottom.viewportRows());

        EmacsSession single = session(file);
        ctrlX(single, '^');
        assertEquals("No split window to resize in that direction", single.message());
        assertEquals(1, single.windowCount());
    }

    @Test
    void horizontalResizeKeysAdjustWidthStopAtMinimumAndBalance() throws IOException {
        Path file = write("resize-width.txt", "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ\nsecond line\n");
        EmacsSession session = session(file);
        ctrlX(session, '3');
        EditorWindow left = session.windows().get(0);
        EditorWindow right = session.selectedWindow();
        assertEquals(39, left.viewportColumns());
        assertEquals(40, right.viewportColumns());
        assertEquals('│', EmacsRenderer.render(session, 24, 80).plainLine(0).charAt(39));

        ctrlX(session, '}');
        assertEquals(38, left.viewportColumns());
        assertEquals(41, right.viewportColumns());
        Screen widened = EmacsRenderer.render(session, 24, 80);
        assertEquals('│', widened.plainLine(0).charAt(38));
        assertEquals(39 + EmacsRenderer.totalGutterWidth(right), widened.cursorColumn());

        ctrlX(session, '{');
        assertEquals(39, left.viewportColumns());
        assertEquals(40, right.viewportColumns());
        Screen restored = EmacsRenderer.render(session, 24, 80);
        assertEquals('│', restored.plainLine(0).charAt(39));
        assertEquals(40 + EmacsRenderer.totalGutterWidth(right), restored.cursorColumn());

        int guard = 0;
        while (session.shrinkWindowWidth() && guard++ < 60) {
            // 收窄到最小宽度
        }
        assertEquals("Cannot resize further: window is at minimum size", session.message());
        assertEquals(WindowLayout.MINIMUM_WINDOW_COLUMNS, right.viewportColumns());
        assertEquals(67, left.viewportColumns());
        Screen minimum = EmacsRenderer.render(session, 24, 80);
        assertEquals('│', minimum.plainLine(0).charAt(67));
        assertEquals(68 + EmacsRenderer.totalGutterWidth(right), minimum.cursorColumn());

        assertTrue(session.enlargeWindowWidth());
        assertEquals(66, left.viewportColumns());
        assertEquals(13, right.viewportColumns());
        ctrlX(session, '+');
        assertEquals("Balanced windows", session.message());
        assertEquals(39, left.viewportColumns());
        assertEquals(40, right.viewportColumns());

        EmacsSession single = session(file);
        ctrlX(single, '}');
        assertEquals("No split window to resize in that direction", single.message());
    }

    @Test
    void ctrlXPrefixHintListsWindowCommands() throws IOException {
        EmacsSession session = session(write("hint.txt", "hint\n"));
        press(session, 'x');
        Screen screen = EmacsRenderer.render(session, 24, 80);
        String echo = screen.plainLine(23).stripTrailing();
        assertTrue(echo.startsWith("C-x-"), echo);
        assertTrue(echo.contains("2/3 Split"), echo);
        assertTrue(echo.contains("o Other"), echo);
        assertTrue(echo.contains("0/1 Del"), echo);
        assertTrue(echo.contains("{/} Width"), echo);
        assertTrue(echo.contains("^/- Height"), echo);
        assertTrue(echo.contains("+ Balance"), echo);
        assertTrue(echo.length() <= 80, "窗口命令提示在 80 列内应完整：" + echo.length());
    }
}
