package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FunctionHyperlinkUiTest {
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
        session.resize(24, 100);
        return session;
    }

    @Test
    void ctrlEnterJumpsToFunctionFileUnderlinesLinkAndRecordsFindFileHistory() throws IOException {
        Path main = write("pack/data/demo/function/main.mcfunction", "function demo:lib/target\n");
        Path target = write("pack/data/demo/function/lib/target.mcfunction", "say target\n");
        EmacsSession session = session(main);
        Screen before = EmacsRenderer.render(session, 24, 100);
        assertTrue(before.lines().get(0).contains("4;38;2;116;199;236"), before.lines().get(0));
        EditorWindow window = session.selectedWindow();
        window.charOffset = session.buffer().line(0).indexOf("demo:lib/target") + 4;
        session.handleKey(KeyEvent.meta('.'));
        assertEquals("target.mcfunction", session.buffer().displayName());
        assertEquals(0, session.lineIndex());
        assertEquals(0, session.charOffset());
        assertTrue(session.message().startsWith("Jumped to function:"), session.message());

        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.ctrl('f'));
        assertEquals(target.toAbsolutePath().normalize().toString(), session.minibuffer());
        session.handleKey(KeyEvent.ctrl('p'));
        assertEquals(target.toAbsolutePath().normalize().toString(), session.minibuffer());
        session.handleKey(KeyEvent.ctrl('p'));
        assertEquals(main.toAbsolutePath().normalize().toString(), session.minibuffer());
        session.handleKey(KeyEvent.ctrl('n'));
        assertEquals(target.toAbsolutePath().normalize().toString(), session.minibuffer());
    }

    @Test
    void ctrlEnterOnFunctionTagOpensTagJson() throws IOException {
        Path main = write("pack/data/demo/function/tag-link.mcfunction", "function #demo:all\n");
        Path tag = write("pack/data/demo/tags/function/all.json", "{\"values\":[\"demo:lib/target\"]}");
        EmacsSession session = session(main);
        session.selectedWindow().charOffset = session.buffer().line(0).indexOf("#demo:all") + 2;
        session.handleKey(KeyEvent.meta('.'));
        assertEquals("all.json", session.buffer().displayName());
        assertEquals(tag.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
    }
}
