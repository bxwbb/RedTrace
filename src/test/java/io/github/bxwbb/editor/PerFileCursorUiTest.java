package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PerFileCursorUiTest {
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
        session.resize(16, 100);
        return session;
    }

    private static void followLink(EmacsSession session) {
        session.handleKey(KeyEvent.ctrl('c'));
        session.handleKey(KeyEvent.character('g'));
    }

    @Test
    void switchingFilesRestoresEachFilesOwnCursorAndScrollPosition() throws IOException {
        Path main = write("pack/data/demo/function/main.mcfunction", """
                function demo:lib/target
                say main marker
                """);
        Path target = write("pack/data/demo/function/lib/target.mcfunction", """
                say zero
                say one
                say two longer line
                say three
                """);
        EmacsSession session = session(main);
        EditorWindow window = session.selectedWindow();
        int mainOffset = session.buffer().line(0).indexOf("demo:lib/target") + 4;
        window.charOffset = mainOffset;
        followLink(session);
        assertEquals("target.mcfunction", session.buffer().displayName());
        assertEquals(0, session.lineIndex());
        assertEquals(0, session.charOffset());

        window.lineIndex = 2;
        window.charOffset = 5;
        window.topLine = 1;
        window.leftColumn = 2;
        window.goalColumn = 9;
        assertTrue(session.openFile(main.toString()));
        assertEquals("main.mcfunction", session.buffer().displayName());
        assertEquals(0, session.lineIndex());
        assertEquals(mainOffset, session.charOffset(), "返回来源文件应回到跳转前的光标位置");
        assertEquals(0, session.topLine());
        assertEquals(0, session.leftColumn());

        assertTrue(session.openFile(target.toString()));
        assertEquals("target.mcfunction", session.buffer().displayName());
        assertEquals(2, session.lineIndex());
        assertEquals(5, session.charOffset());
        assertEquals(1, session.topLine());
        assertEquals(2, session.leftColumn());
    }

    @Test
    void replacingWindowBufferRemembersOldFileCursor() throws IOException {
        Path main = write("pack/data/demo/function/window.mcfunction", "say one\nsay two\n");
        EmacsSession session = session(main);
        EditorWindow window = session.selectedWindow();
        window.lineIndex = 1;
        window.charOffset = 3;
        window.topLine = 0;
        session.showBufferInWindow(window, EditorBuffer.outputFormatted("*RedTrace Output*", "out\n",
                java.util.List.of()));
        assertTrue(session.showBufferInWindow(window, EditorBuffer.open(main)));
        assertEquals(1, window.lineIndex());
        assertEquals(3, window.charOffset());
    }
}
