package io.github.bxwbb.editor;

import io.github.bxwbb.simulate.FormattedText;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarkClipboardUiTest {
    @TempDir
    Path tempDir;

    private Path write(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static EmacsSession session(EditorBuffer buffer) {
        EmacsSession session = new EmacsSession(buffer);
        session.resize(16, 100);
        return session;
    }

    private static void press(EmacsSession session, ModifierKey key) {
        session.handleKey(key.event);
    }

    private enum ModifierKey {
        MARK(KeyEvent.ctrl(' ')), COPY(KeyEvent.meta('w')), KILL(KeyEvent.ctrl('w')),
        YANK(KeyEvent.ctrl('y')), QUIT(KeyEvent.ctrl('g'));
        final KeyEvent event;
        ModifierKey(KeyEvent event) { this.event = event; }
    }

    @Test
    void markCopyFromReadOnlyFormattedOutputPastesPlainLogicalText() throws IOException {
        EditorBuffer report = EditorBuffer.outputFormatted("*RedTrace Output*",
                "Red error\nsecond line\n",
                List.of(FormattedText.fromLegacy("§cRed error"), FormattedText.fromLegacy("second line")));
        EmacsSession session = session(report);
        EditorWindow window = session.selectedWindow();
        window.lineIndex = 0;
        window.charOffset = 0;
        press(session, ModifierKey.MARK);
        window.lineIndex = 1;
        window.charOffset = "second".length();
        press(session, ModifierKey.COPY);
        assertTrue(session.message().startsWith("Region copied:"), session.message());
        assertTrue(session.buffer().isReadOnly());

        window.lineIndex = 0;
        window.charOffset = 0;
        press(session, ModifierKey.MARK);
        window.lineIndex = 1;
        window.charOffset = 6;
        press(session, ModifierKey.KILL);
        assertEquals("Buffer is read-only", session.message());
        assertEquals("Red error", session.buffer().line(0), "只读输出缓冲区不应被剪切修改");

        Path target = write("target.mcfunction", "before\n");
        assertTrue(session.openFile(target.toString()));
        window = session.selectedWindow();
        window.lineIndex = 0;
        window.charOffset = "before".length();
        press(session, ModifierKey.YANK);
        assertTrue(session.message().startsWith("Yanked "), session.message());
        assertEquals("beforeRed error", session.buffer().line(0));
        assertEquals("second", session.buffer().line(1));
        assertEquals(1, session.lineIndex());
        assertEquals(6, session.charOffset());
        assertFalse(session.buffer().line(1).contains("\u001b"));
    }

    @Test
    void killAndYankRegionRoundTripsAndQuitCancelsMark() throws IOException {
        Path file = write("edit.mcfunction", "hello world\nsecond line\n");
        EmacsSession session = session(EditorBuffer.open(file));
        EditorWindow window = session.selectedWindow();
        window.lineIndex = 0;
        window.charOffset = 6;
        press(session, ModifierKey.MARK);
        Screen markedScreen = EmacsRenderer.render(session, 16, 100);
        assertTrue(markedScreen.lines().stream().anyMatch(line -> line.contains("[MARK]")),
                "mark 激活时 mode line 应显示 [MARK]");
        window.lineIndex = 1;
        window.charOffset = 3;
        press(session, ModifierKey.KILL);
        assertTrue(session.message().startsWith("Region killed:"), session.message());
        assertEquals("hello ond line", session.buffer().line(0));
        assertEquals(2, session.buffer().lineCount());
        assertEquals(0, session.lineIndex());
        assertEquals(6, session.charOffset());
        assertTrue(session.buffer().isModified());

        press(session, ModifierKey.YANK);
        assertTrue(session.message().startsWith("Yanked "), session.message());
        assertEquals("hello world", session.buffer().line(0));
        assertEquals("second line", session.buffer().line(1));
        assertEquals(1, session.lineIndex());
        assertEquals(3, session.charOffset());

        press(session, ModifierKey.QUIT);
        Screen clearedScreen = EmacsRenderer.render(session, 16, 100);
        assertTrue(clearedScreen.lines().stream().noneMatch(line -> line.contains("[MARK]")));
        press(session, ModifierKey.COPY);
        assertEquals("No mark set", session.message());
    }

    @Test
    void markWholeBufferCopiesMultilineTextAndPastesIntoAnotherBuffer() throws IOException {
        Path first = write("first.mcfunction", "one\ntwo\nthree\n");
        Path second = write("second.mcfunction", "prefix ");
        EmacsSession session = session(EditorBuffer.open(first));
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character('h'));
        assertEquals("Mark set", session.message());
        press(session, ModifierKey.COPY);
        assertTrue(session.openFile(second.toString()));
        session.selectedWindow().lineIndex = 0;
        session.selectedWindow().charOffset = "prefix ".length();
        press(session, ModifierKey.YANK);
        assertEquals("prefix one", session.buffer().line(0));
        assertEquals("two", session.buffer().line(1));
        assertEquals("three", session.buffer().line(2));
        assertEquals("", session.buffer().line(3));
        assertEquals(3, session.lineIndex());
        assertEquals(0, session.charOffset());
    }

    @Test
    void activeRegionHasVisibleBackgroundInSourceAndReadOnlyOutput() throws IOException {
        Path file = write("visible.mcfunction", "hello world\nsecond line\n");
        EmacsSession session = session(EditorBuffer.open(file));
        EditorWindow window = session.selectedWindow();
        window.lineIndex = 0;
        window.charOffset = 6;
        press(session, ModifierKey.MARK);
        window.lineIndex = 1;
        window.charOffset = 3;
        Screen screen = EmacsRenderer.render(session, 16, 100);
        int firstRow = -1;
        int secondRow = -1;
        for (int row = 0; row < screen.lines().size(); row++) {
            if (screen.plainLine(row).contains("hello world")) firstRow = row;
            if (screen.plainLine(row).contains("second line")) secondRow = row;
        }
        assertTrue(firstRow >= 0 && secondRow >= 0);
        assertTrue(screen.lines().get(firstRow).contains(
                EmacsRenderer.REGION_SELECTION_BG + "world"), "第一行选区应有高亮背景");
        assertTrue(screen.lines().get(secondRow).contains(
                EmacsRenderer.REGION_SELECTION_BG + "sec"), "跨行选区第二行应有高亮背景");
        press(session, ModifierKey.QUIT);
        Screen cleared = EmacsRenderer.render(session, 16, 100);
        assertTrue(cleared.lines().stream().noneMatch(line -> line.contains(EmacsRenderer.REGION_SELECTION_BG)),
                "取消 mark 后不应残留选区背景");

        EditorBuffer report = EditorBuffer.outputFormatted("*RedTrace Output*",
                "Red error\nsecond line\n",
                List.of(FormattedText.fromLegacy("§cRed error"), FormattedText.fromLegacy("second line")));
        EmacsSession outputSession = session(report);
        EditorWindow outputWindow = outputSession.selectedWindow();
        outputWindow.lineIndex = 0;
        outputWindow.charOffset = 0;
        press(outputSession, ModifierKey.MARK);
        outputWindow.charOffset = 4;
        Screen outputScreen = EmacsRenderer.render(outputSession, 16, 100);
        int outputRow = -1;
        for (int row = 0; row < outputScreen.lines().size(); row++) {
            if (outputScreen.plainLine(row).contains("Red error")) outputRow = row;
        }
        assertTrue(outputRow >= 0);
        assertTrue(outputScreen.lines().get(outputRow).contains(
                EmacsRenderer.REGION_SELECTION_BG + "Red"), "只读输出窗口也要显示选区背景");
    }

    @Test
    void activeRegionHighlightsSoftWrappedContinuationRow() throws IOException {
        Path file = write("wrapped.mcfunction", "abcdefghijklmnopqrstuvwxyz\n");
        EmacsSession session = session(EditorBuffer.open(file));
        session.resize(12, 20);
        EditorWindow window = session.selectedWindow();
        window.lineIndex = 0;
        window.charOffset = 0;
        press(session, ModifierKey.MARK);
        window.charOffset = 20;
        Screen screen = EmacsRenderer.render(session, 12, 20);
        int firstRow = -1;
        int continuationRow = -1;
        for (int row = 0; row < screen.lines().size(); row++) {
            if (screen.plainLine(row).contains("abcdefghijklm")) firstRow = row;
            if (screen.plainLine(row).contains("nopqrstuvwxyz")) continuationRow = row;
        }
        assertTrue(firstRow >= 0 && continuationRow >= 0, "长行应被分成两个视觉行");
        assertTrue(screen.lines().get(firstRow).contains(
                EmacsRenderer.REGION_SELECTION_BG + "abcdefghijklm"));
        assertTrue(screen.lines().get(continuationRow).contains(
                EmacsRenderer.REGION_SELECTION_BG + "nopqrst"), "软换行后的选区应继续高亮");
    }
}
