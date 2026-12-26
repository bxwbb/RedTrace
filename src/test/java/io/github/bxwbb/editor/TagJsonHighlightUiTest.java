package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TagJsonHighlightUiTest {
    @TempDir
    Path tempDir;

    private Path write(String relative, String content) throws IOException {
        Path file = tempDir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void dataPackTagJsonUsesReadonlyJsonSyntaxColorsWithoutChangingTextLayout() throws IOException {
        Path tag = write("pack/data/demo/tags/entity_type/no_hostil.json", """
                {
                  "values": [
                    "minecraft:pig",
                    {"id": "#demo:passive", "required": false},
                    123
                  ],
                  "replace": true
                }
                """);
        EmacsSession session = new EmacsSession(EditorBuffer.open(tag));
        session.resize(16, 100);
        assertTrue(session.buffer().isTagJson());
        assertTrue(session.buffer().isEditable(), "标签文件仍是普通可编辑文本，不是 Dired 只读缓冲区");
        Screen screen = EmacsRenderer.render(session, 16, 100);
        String values = screen.lines().get(1);
        String pig = screen.lines().get(2);
        String object = screen.lines().get(3);
        String number = screen.lines().get(4);
        String replace = screen.lines().get(6);
        assertTrue(values.contains("38;2;137;180;250m\"values\""), values);
        assertTrue(pig.contains("38;2;166;227;161m\"minecraft:pig\""), pig);
        assertTrue(object.contains("38;2;137;180;250m\"id\""), object);
        assertTrue(object.contains("38;2;166;227;161m\"#demo:passive\""), object);
        assertTrue(object.contains("38;2;203;166;247mfalse"), object);
        assertTrue(number.contains("38;2;250;179;135m123"), number);
        assertTrue(replace.contains("38;2;203;166;247mtrue"), replace);
        assertTrue(screen.plainLine(2).contains("\"minecraft:pig\""));
        assertTrue(screen.plainLine(3).contains("\"required\": false"));
        assertTrue(screen.plainLine(6).contains("\"replace\": true"));
    }

    @Test
    void ordinaryJsonOutsideTagsDirectoryRemainsUnstyled() throws IOException {
        Path file = write("plain/config.json", "{\"values\":[\"minecraft:pig\"],\"enabled\":true}\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.resize(10, 100);
        assertFalse(session.buffer().isTagJson());
        Screen screen = EmacsRenderer.render(session, 10, 100);
        assertFalse(screen.lines().get(0).contains("38;2;137;180;250"), "普通 JSON 不应应用标签 JSON 的键高亮：" + screen.lines().get(0));
        assertFalse(screen.lines().get(0).contains("38;2;166;227;161"), "普通 JSON 不应应用标签 JSON 的字符串高亮：" + screen.lines().get(0));
    }
}
