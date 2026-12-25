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

class EditingAndSavingTest {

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

    private static void replaceMinibufferText(EmacsSession session, String text) {
        press(session, 'a');
        int length = session.minibuffer().length();
        for (int i = 0; i < length; i++) {
            session.handleKey(KeyEvent.special(KeyEvent.Kind.DELETE));
        }
        type(session, text);
    }

    private static void special(EmacsSession session, KeyEvent.Kind kind) {
        session.handleKey(KeyEvent.special(kind));
    }

    @Test
    void printableCharactersEnterBackspaceDeleteAndCtrlDEditBufferAndSetModifiedMarker() throws IOException {
        Path file = write("edit.mcfunction", "abcd\nef\n");
        EmacsSession session = session(file);
        EditorBuffer buffer = session.buffer();

        assertTrue(buffer.isEditable());
        assertFalse(buffer.isModified());
        Screen initial = EmacsRenderer.render(session, 10, 80);
        assertTrue(initial.plainLine(8).startsWith("-- NORMAL --  -:---  edit.mcfunction"));
        assertTrue(initial.plainLine(8).contains("[RW]"));

        press(session, 'f', 'f');
        type(session, "XY");
        assertEquals("abXYcd", buffer.line(0));
        assertEquals(4, session.charOffset());
        assertTrue(buffer.isModified());
        Screen modified = EmacsRenderer.render(session, 10, 80);
        assertTrue(modified.plainLine(8).startsWith("-- NORMAL --  -:**-  edit.mcfunction"));
        assertTrue(modified.plainLine(8).contains("[RW]"));

        special(session, KeyEvent.Kind.ENTER);
        assertEquals("abXY", buffer.line(0));
        assertEquals("cd", buffer.line(1));
        assertEquals("ef", buffer.line(2));
        assertEquals(1, session.lineIndex());
        assertEquals(0, session.charOffset());

        press(session, 'd'); // C-d = delete-char
        assertEquals("d", buffer.line(1));

        special(session, KeyEvent.Kind.BACKSPACE);
        assertEquals("abXYd", buffer.line(0));
        assertEquals(0, session.lineIndex());
        assertEquals(4, session.charOffset());
        assertEquals(3, buffer.lineCount());

        special(session, KeyEvent.Kind.DELETE);
        assertEquals("abXY", buffer.line(0));

        session.handleKey(KeyEvent.meta('>'));
        assertEquals(2, session.lineIndex());
        special(session, KeyEvent.Kind.BACKSPACE);
        assertEquals("ef", buffer.line(1));
        assertEquals(1, session.lineIndex());
        assertEquals(2, session.charOffset());

        type(session, "你");
        assertEquals("ef你", buffer.line(1));
        assertEquals(3, session.charOffset());
    }

    @Test
    void plainCtrlSIsNotSaveButCtrlXCtrlSWritesUtf8AndPreservesBomCrlf() throws IOException {
        Path file = write("save.mcfunction", "\uFEFF# header\r\nsay one\r\n");
        EmacsSession session = session(file);
        EditorBuffer buffer = session.buffer();

        press(session, 'n', 'e');
        type(session, "!");
        assertEquals("say one!", buffer.line(1));
        assertTrue(buffer.isModified());

        // C-s 在 Emacs 中是搜索前缀，不是保存；当前应提示 undefined 且不写文件。
        press(session, 's');
        assertTrue(buffer.isModified());
        assertTrue(session.message().contains("C-s is undefined"));
        assertEquals("\uFEFF# header\r\nsay one\r\n", Files.readString(file, StandardCharsets.UTF_8));

        press(session, 'x', 's');
        assertFalse(buffer.isModified());
        assertTrue(session.message().startsWith("Wrote "));
        assertEquals("\uFEFF# header\r\nsay one!\r\n", Files.readString(file, StandardCharsets.UTF_8));

        Screen saved = EmacsRenderer.render(session, 10, 80);
        assertTrue(saved.plainLine(8).startsWith("-- NORMAL --  -:---  save.mcfunction"));
        assertTrue(saved.plainLine(8).contains("[RW]"));

        press(session, 'x', 's');
        assertEquals("(No changes need to be saved)", session.message());
    }

    @Test
    void ctrlXCtrlWPromptsPrefilledPathConfirmsOverwriteAndMovesBreakpoints() throws IOException {
        Path source = write("source.mcfunction", "say source\n");
        Path target = write("target.mcfunction", "old target\n");
        EmacsSession session = session(source);

        type(session, "X");
        assertEquals("Xsay source", session.buffer().line(0));
        press(session, 'x');
        session.handleKey(KeyEvent.character(' '));
        assertTrue(session.hasBreakpointAt(0));

        press(session, 'x', 'w');
        assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
        assertEquals("Write file: ", session.prompt());
        assertEquals(source.toAbsolutePath().normalize().toString(), session.minibuffer());
        assertEquals(session.minibuffer().length(), session.minibufferCursor());

        replaceMinibufferText(session, target.toString());
        special(session, KeyEvent.Kind.ENTER);
        assertEquals(EmacsSession.InputMode.MINIBUFFER, session.mode());
        assertTrue(session.prompt().startsWith("File exists; overwrite?"));
        type(session, "no");
        special(session, KeyEvent.Kind.ENTER);
        assertEquals("Cancelled", session.message());
        assertEquals(source.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
        assertTrue(session.buffer().isModified());
        assertEquals("old target\n", Files.readString(target, StandardCharsets.UTF_8));

        press(session, 'x', 'w');
        replaceMinibufferText(session, target.toString());
        special(session, KeyEvent.Kind.ENTER);
        type(session, "yes");
        special(session, KeyEvent.Kind.ENTER);

        assertTrue(session.message().startsWith("Wrote "));
        assertEquals(target.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
        assertFalse(session.buffer().isModified());
        assertEquals("Xsay source\n", Files.readString(target, StandardCharsets.UTF_8));
        assertEquals("say source\n", Files.readString(source, StandardCharsets.UTF_8));
        assertTrue(session.hasBreakpointAt(0));

        assertTrue(session.openFile(source.toString()));
        assertFalse(session.hasBreakpointAt(0));
        assertTrue(session.openFile(target.toString()));
        assertTrue(session.hasBreakpointAt(0));
    }

    @Test
    void scratchCtrlXCtrlSPromptsForFilenameAndRejectsSavingOverDirectory() throws IOException {
        EmacsSession scratch = new EmacsSession(EditorBuffer.scratch());
        scratch.resize(24, 80);
        type(scratch, "say hi");
        assertTrue(scratch.buffer().isModified());

        press(scratch, 's'); // 单独 C-s 不保存
        assertTrue(scratch.buffer().isModified());
        assertTrue(scratch.message().contains("C-s is undefined"));
        assertEquals(EmacsSession.InputMode.NORMAL, scratch.mode());

        press(scratch, 'x', 's');
        assertEquals(EmacsSession.InputMode.MINIBUFFER, scratch.mode());
        assertEquals("Write file: ", scratch.prompt());
        assertEquals("", scratch.minibuffer());

        Path folder = tempDir.resolve("a-directory");
        Files.createDirectories(folder);
        type(scratch, folder.toString());
        special(scratch, KeyEvent.Kind.ENTER);
        assertTrue(scratch.message().startsWith("Save failed: "));
        assertEquals(EmacsSession.InputMode.NORMAL, scratch.mode());
        assertTrue(scratch.buffer().isModified());
        assertTrue(scratch.buffer().path().isEmpty());

        Path newFile = tempDir.resolve("new.mcfunction");
        press(scratch, 'x', 's');
        type(scratch, newFile.toString());
        special(scratch, KeyEvent.Kind.ENTER);
        assertTrue(scratch.message().startsWith("Wrote "));
        assertEquals(newFile.toAbsolutePath().normalize(), scratch.buffer().path().orElseThrow());
        assertFalse(scratch.buffer().isModified());
        assertEquals("say hi", Files.readString(newFile, StandardCharsets.UTF_8));
        assertTrue(scratch.supportsBreakpoints());
    }

    @Test
    void diredStaysReadOnlyAndUnsavedChangesBlockSwitchingAway() throws IOException {
        Path folder = tempDir.resolve("listed");
        write("listed/a.txt", "a\n");
        EmacsSession dired = new EmacsSession(EditorBuffer.openDirectory(folder));
        dired.resize(24, 80);
        int lineCount = dired.buffer().lineCount();
        String originalLine = dired.buffer().line(2);

        type(dired, "x");
        assertEquals("Buffer is read-only", dired.message());
        assertEquals(lineCount, dired.buffer().lineCount());
        assertEquals(originalLine, dired.buffer().line(2));
        press(dired, 'x', 's');
        assertEquals("Buffer is read-only", dired.message());
        assertFalse(dired.isQuitRequested());
        press(dired, 'x', 'w');
        assertEquals("Buffer is read-only", dired.message());
        assertFalse(dired.isQuitRequested());

        Path first = write("first.mcfunction", "say first\n");
        Path second = write("second.mcfunction", "say second\n");
        EmacsSession editable = session(first);
        type(editable, "X");
        assertTrue(editable.buffer().isModified());
        assertFalse(editable.openFile(second.toString()));
        assertTrue(editable.message().contains("Unsaved changes"));
        assertEquals(first.toAbsolutePath().normalize(), editable.buffer().path().orElseThrow());
        assertEquals("Xsay first", editable.buffer().line(0));
        assertTrue(editable.buffer().isModified());
    }

    @Test
    void insertingAndDeletingLineBreaksKeepsFileBreakpointsAttachedToTheirLines() throws IOException {
        Path file = write("lines.mcfunction", "one\ntwo\nthree\n");
        EmacsSession session = session(file);

        press(session, 'n');
        press(session, 'x');
        session.handleKey(KeyEvent.character(' '));
        press(session, 'n');
        press(session, 'x');
        session.handleKey(KeyEvent.character(' '));
        assertTrue(session.hasBreakpointAt(1)); // 1 起始第 2 行对应 0 起始第 1 行
        assertTrue(session.hasBreakpointAt(2));

        session.handleKey(KeyEvent.meta('<'));
        special(session, KeyEvent.Kind.ENTER); // 在当前首行前插入一个空行
        assertEquals("", session.buffer().line(0));
        assertEquals("one", session.buffer().line(1));
        assertFalse(session.hasBreakpointAt(1));
        assertTrue(session.hasBreakpointAt(2));
        assertTrue(session.hasBreakpointAt(3));

        special(session, KeyEvent.Kind.BACKSPACE); // 合并回原样
        assertEquals("one", session.buffer().line(0));
        assertEquals("two", session.buffer().line(1));
        assertEquals("three", session.buffer().line(2));
        assertTrue(session.hasBreakpointAt(1));
        assertTrue(session.hasBreakpointAt(2));
        assertFalse(session.hasBreakpointAt(3));
    }

    @Test
    void ctrlXPlainSIsASaveAliasThatDoesNotUseCtrlS() throws IOException {
        Path file = write("save-alias.mcfunction", "say one\n");
        EmacsSession session = session(file);
        type(session, "X");
        assertTrue(session.buffer().isModified());

        press(session, 'x');
        assertEquals(EmacsSession.InputMode.PREFIX_C_X, session.mode());
        type(session, "s"); // 不使用会被 Windows Terminal 吞掉的 Ctrl-S
        assertFalse(session.buffer().isModified());
        assertEquals("Xsay one\n", Files.readString(file, StandardCharsets.UTF_8));
        assertTrue(session.message().startsWith("Wrote "));
    }
}
