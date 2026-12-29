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

    private static void followLink(EmacsSession session) {
        session.handleKey(KeyEvent.ctrl('c'));
        session.handleKey(KeyEvent.character('g'));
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
        followLink(session);
        assertEquals("target.mcfunction", session.buffer().displayName());
        assertEquals(0, session.lineIndex());
        assertEquals(0, session.charOffset());
        assertTrue(session.message().startsWith("Jumped to function:"), session.message());

        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.ctrl('f'));
        assertEquals(target.toAbsolutePath().normalize().toString(), session.minibuffer());
        session.handleKey(KeyEvent.ctrl('p'));
        assertEquals(main.toAbsolutePath().normalize().toString(), session.minibuffer(),
                "第一下 C-p 跳过与当前草稿相同的目标路径，直接回到来源");
        session.handleKey(KeyEvent.ctrl('p'));
        assertEquals(main.toAbsolutePath().normalize().toString(), session.minibuffer());
        session.handleKey(KeyEvent.ctrl('n'));
        assertEquals(target.toAbsolutePath().normalize().toString(), session.minibuffer());
        session.handleKey(KeyEvent.ctrl('n'));
        assertEquals(target.toAbsolutePath().normalize().toString(), session.minibuffer());
    }

    @Test
    void ctrlEnterOnFunctionTagOpensTagJson() throws IOException {
        Path main = write("pack/data/demo/function/tag-link.mcfunction", "function #demo:all\n");
        Path tag = write("pack/data/demo/tags/function/all.json", "{\"values\":[\"demo:lib/target\"]}");
        EmacsSession session = session(main);
        session.selectedWindow().charOffset = session.buffer().line(0).indexOf("#demo:all") + 2;
        followLink(session);
        assertEquals("all.json", session.buffer().displayName());
        assertEquals(tag.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
    }

    @Test
    void entityTypeTagInsideSelectorOpensEntityTypeTagJson() throws IOException {
        Path main = write("pack/data/demo/function/type-tag.mcfunction",
                "execute as @e[type=!#demo:no_hostil] run say hi\n");
        Path tag = write("pack/data/demo/tags/entity_type/no_hostil.json",
                "{\"values\":[\"minecraft:pig\"]}");
        EmacsSession session = session(main);
        session.selectedWindow().charOffset =
                session.buffer().line(0).indexOf("#demo:no_hostil") + 3;
        session.tickHover(1000L);
        session.tickHover(1000L + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);
        assertTrue(session.hoverPreview() != null
                        && session.hoverPreview().target().toAbsolutePath().normalize().equals(tag.toAbsolutePath().normalize()),
                "实体类型标签超链接也应支持悬停代码预览");
        followLink(session);
        assertEquals("no_hostil.json", session.buffer().displayName());
        assertEquals(tag.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
        assertTrue(session.message().startsWith("Jumped to function:"), session.message());
    }

    @Test
    void predicateIdOpensPredicateJsonAndSupportsHoverPreview() throws IOException {
        Path main = write("pack/data/demo/function/predicate-link.mcfunction",
                "execute if predicate demo:random2.5 run say ok\n");
        Path predicate = write("pack/data/demo/predicate/random2.5.json",
                "{\"condition\":\"minecraft:random_chance\",\"chance\":1.0}\n");
        EmacsSession session = session(main);
        session.selectedWindow().charOffset =
                session.buffer().line(0).indexOf("demo:random2.5") + 4;
        session.tickHover(1000L);
        session.tickHover(1000L + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);
        assertTrue(session.hoverPreview() != null
                        && session.hoverPreview().target().toAbsolutePath().normalize()
                        .equals(predicate.toAbsolutePath().normalize()),
                "谓词 id 超链接也应支持悬停代码预览");
        followLink(session);
        assertEquals("random2.5.json", session.buffer().displayName());
        assertEquals(predicate.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
        assertTrue(session.message().startsWith("Jumped to function:"), session.message());
    }

    @Test
    void blockTagInExecuteConditionOpensBlockTagJsonAndSupportsHoverPreview() throws IOException {
        Path main = write("pack/data/demo/function/block-tag-link.mcfunction",
                "$execute unless block ~ ~ ~ #demo:excluded_blocks"
                        + " if block ~ ~ ~ #$(match) run function demo:lib/queue\n");
        Path tag = write("pack/data/demo/tags/block/excluded_blocks.json",
                "{\"values\":[\"minecraft:stone\"]}");
        EmacsSession session = session(main);
        session.selectedWindow().charOffset =
                session.buffer().line(0).indexOf("#demo:excluded_blocks") + 4;
        session.tickHover(1000L);
        session.tickHover(1000L + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);
        assertTrue(session.hoverPreview() != null
                        && session.hoverPreview().target().toAbsolutePath().normalize()
                        .equals(tag.toAbsolutePath().normalize()),
                "方块标签超链接也应支持悬停代码预览");
        followLink(session);
        assertEquals("excluded_blocks.json", session.buffer().displayName());
        assertEquals(tag.toAbsolutePath().normalize(), session.buffer().path().orElseThrow());
        assertTrue(session.message().startsWith("Jumped to function:"), session.message());
    }
}
