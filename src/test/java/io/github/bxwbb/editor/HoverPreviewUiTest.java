package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HoverPreviewUiTest {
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

    @Test
    void hoveredFunctionLinkShowsPopupAfterDwellAndClearsWhenCursorLeaves() throws IOException {
        Path main = write("pack/data/demo/function/main.mcfunction", "function demo:lib/target\n");
        write("pack/data/demo/function/lib/target.mcfunction", """
                say alpha
                say beta
                say gamma
                say delta
                say epsilon
                say zeta
                """);
        EmacsSession session = session(main);
        EditorWindow window = session.selectedWindow();
        window.charOffset = session.buffer().line(0).indexOf("demo:lib/target") + 4;
        long start = 10_000L;
        session.tickHover(start);
        Screen before = EmacsRenderer.render(session, 16, 100);
        assertNull(session.hoverPreview());
        assertFalse(before.plainLine(1).contains("┌"), before.plainLine(1));

        session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS - 1);
        assertNull(session.hoverPreview(), "未达到停留阈值时不应显示预览");
        session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);
        assertNotNull(session.hoverPreview());
        assertEquals("demo:lib/target", session.hoverPreview().token());
        Screen shown = EmacsRenderer.render(session, 16, 100);
        String top = shown.plainLine(1);
        assertTrue(top.contains("┌─ demo:lib/target"), top);
        assertTrue(top.contains("demo:lib/target ──"), "标题后应紧接横线而不是大片空格：" + top);
        assertTrue(top.stripTrailing().endsWith("┐"), "顶部边框必须闭合到右上角：" + top);
        assertTrue(shown.plainLine(2).contains("│ say alpha"), shown.plainLine(2));
        assertTrue(shown.lines().get(2).contains("38;2;137;180;250msay"),
                "预览窗中的 mcfunction 内容应使用命令语法高亮：" + shown.lines().get(2));
        assertTrue(shown.lines().get(2).contains("38;2;166;227;161m alpha"),
                "预览窗中的 say 消息应使用字符串高亮：" + shown.lines().get(2));
        assertTrue(shown.lines().get(2).contains("\u001b[0m\u001b[48;2;30;30;46m"),
                "语法高亮重置后必须恢复预览窗背景色：" + shown.lines().get(2));
        assertTrue(shown.plainLine(3).contains("│ say beta"), shown.plainLine(3));
        assertTrue(shown.plainLine(7).contains("│ say zeta"), shown.plainLine(7));
        assertTrue(shown.plainLine(8).contains("└"), shown.plainLine(8));
        assertFalse(shown.plainLine(9).contains("│ "), "弹窗底部下方不应再绘制内容行: " + shown.plainLine(9));
        assertTrue(shown.lines().size() == 16);
        assertTrue(shown.plainLine(15).startsWith("Opened "), shown.plainLine(15));

        window.charOffset = 0;
        session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS + 100);
        assertNull(session.hoverPreview());
        Screen after = EmacsRenderer.render(session, 16, 100);
        assertTrue(after.lines().stream().noneMatch(line -> line.contains("┌─ demo:lib/target")));
    }

    @Test
    void keyPressOrMissingTargetClearsOrSuppressesHoverPopup() throws IOException {
        Path main = write("pack/data/demo/function/keys.mcfunction", "function demo:lib/target\n");
        write("pack/data/demo/function/lib/target.mcfunction", "say hover\n");
        EmacsSession session = session(main);
        EditorWindow window = session.selectedWindow();
        window.charOffset = session.buffer().line(0).indexOf("demo:lib/target") + 2;
        long start = 20_000L;
        session.tickHover(start);
        session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);
        assertNotNull(session.hoverPreview());
        session.handleKey(KeyEvent.ctrl('f'));
        assertNull(session.hoverPreview(), "按键后预览应立即消失并重新计时");

        Path missing = write("pack/data/demo/function/missing.mcfunction", "function demo:lib/not_there\n");
        EmacsSession missingSession = session(missing);
        missingSession.selectedWindow().charOffset =
                missingSession.buffer().line(0).indexOf("demo:lib/not_there") + 1;
        missingSession.tickHover(start);
        missingSession.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);
        assertNull(missingSession.hoverPreview(), "无法解析的链接不应显示预览");
    }

    @Test
    void hoverPopupUsesAvailableTerminalSpaceInsteadOfFixedCaps() throws IOException {
        Path main = write("pack/data/demo/function/large.mcfunction", "function demo:lib/large\n");
        StringBuilder content = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            content.append(i == 9 ? "say " + "x".repeat(80) : "say line-" + i).append('\n');
        }
        write("pack/data/demo/function/lib/large.mcfunction", content.toString());
        EmacsSession session = session(main);
        session.resize(20, 140);
        session.selectedWindow().charOffset = session.buffer().line(0).indexOf("demo:lib/large") + 2;
        long start = 30_000L;
        session.tickHover(start);
        session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);
        Screen shown = EmacsRenderer.render(session, 20, 140);
        String top = shown.plainLine(1);
        assertTrue(top.stripTrailing().endsWith("┐"), top);
        assertTrue(top.contains("─".repeat(60)), "宽度不应再被限制为旧的 52 列上限：" + top);
        assertTrue(shown.plainLine(2).contains("say line-0"), shown.plainLine(2));
        assertTrue(shown.plainLine(10).contains("say line-8"), shown.plainLine(10));
        assertTrue(shown.plainLine(11).contains("x".repeat(80)),
                "长内容行应按终端宽度展示，而不是按固定小窗口截断：" + shown.plainLine(11));
        assertTrue(shown.plainLine(12).contains("└"), shown.plainLine(12));
        assertEquals(140, DisplayWidth.widthOf(shown.plainLine(11)));
    }

    @Test
    void hoveredEntityTypeTagPreviewUsesJsonSyntaxHighlighting() throws IOException {
        Path main = write("pack/data/demo/function/tag-hover.mcfunction",
                "execute as @e[type=!#demo:no_hostil] run say hi\n");
        write("pack/data/demo/tags/entity_type/no_hostil.json", """
                {
                  "values": ["minecraft:pig", "#demo:passive"],
                  "replace": false
                }
                """);
        EmacsSession session = session(main);
        session.selectedWindow().charOffset = session.buffer().line(0).indexOf("#demo:no_hostil") + 2;
        long start = 40_000L;
        session.tickHover(start);
        session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);
        Screen shown = EmacsRenderer.render(session, 16, 100);
        String values = shown.lines().stream().filter(line -> line.contains("\"values\""))
                .findFirst().orElseThrow();
        assertTrue(values.contains("38;2;137;180;250m\"values\""),
                "标签 JSON 键应使用粗体蓝色高亮：" + values);
        assertTrue(values.contains("38;2;166;227;161m\"minecraft:pig\""),
                "标签 JSON 字符串值应为绿色：" + values);
        String replace = shown.lines().stream().filter(line -> line.contains("\"replace\""))
                .findFirst().orElseThrow();
        assertTrue(replace.contains("38;2;203;166;247mfalse"),
                "标签 JSON 的 false 应为淡紫色关键字：" + replace);
        assertTrue(replace.contains("\u001b[0m\u001b[48;2;30;30;46m"),
                "JSON 高亮后仍应保持预览窗背景色：" + replace);
    }

    @Test
    void hoverPopupKeepsSyntaxHighlightingOnCoveredSourceLines() throws IOException {
        Path main = write("pack/data/demo/function/overlay.mcfunction", """
                function demo:lib/target
                execute as @e[type=pig] run say "AFTER_POPUP"
                say third
                """);
        write("pack/data/demo/function/lib/target.mcfunction", """
                say alpha
                say beta
                """);
        EmacsSession session = session(main);
        session.selectedWindow().charOffset =
                session.buffer().line(0).indexOf("demo:lib/target") + 2;
        long start = 50_000L;
        session.tickHover(start);
        session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);
        Screen shown = EmacsRenderer.render(session, 16, 100);
        String covered = shown.lines().get(1);

        assertTrue(shown.plainLine(1).contains("execute as"),
                "弹窗左侧应保留被遮挡源行的前缀：" + shown.plainLine(1));
        assertTrue(shown.plainLine(1).contains("AFTER_POPUP"),
                "弹窗右侧应保留被遮挡源行的后缀：" + shown.plainLine(1));
        assertTrue(shown.plainLine(1).contains("┌─ demo:lib/target"),
                "预览弹窗仍应覆盖在源行上");
        assertTrue(covered.contains("38;2;137;180;250;1mexecute"),
                "被遮挡源行的前缀仍应保留命令高亮：" + covered);
        assertTrue(covered.contains("38;2;166;227;161mAFTER_POPUP"),
                "被遮挡源行的后缀仍应保留字符串高亮：" + covered);
    }

    @Test
    void hoveredMacroLineShowsExpandedArgumentsAndRestoresWhenCursorLeaves() throws IOException {
        Path main = write("pack/data/demo/function/macro-hover.mcfunction", """
                data modify storage t:d args set value {name:"Steve"}
                function demo:lib/greet with storage t:d args
                """);
        Path macro = write("pack/data/demo/function/lib/greet.mcfunction", "$say hello $(name)\n");
        EmacsSession session = session(main);
        session.handleKey(KeyEvent.ctrl('c'));
        session.handleKey(KeyEvent.ctrl('r'));
        assertTrue(session.message().startsWith("Simulation finished"), session.message());
        assertTrue(session.openFile(macro.toAbsolutePath().toString()));

        EditorWindow window = session.selectedWindow();
        window.charOffset = 0;
        long start = 60_000L;
        session.tickHover(start);
        assertNull(session.macroHoverPreview());
        session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS - 1);
        assertNull(session.macroHoverPreview(), "未达到停留阈值时不应展开宏行");
        session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);
        assertNotNull(session.macroHoverPreview());
        assertEquals("say hello Steve", session.macroHoverPreview().text());

        Screen shown = EmacsRenderer.render(session, 16, 100);
        assertTrue(shown.plainLine(0).contains("say hello Steve"),
                "悬停行首 $ 后应在原位置显示展开后的宏行：" + shown.plainLine(0));
        assertEquals("$say hello $(name)", session.buffer().line(0), "悬停不得修改缓冲区");

        window.charOffset = 1;
        session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS + 100);
        assertNull(session.macroHoverPreview());
        Screen restored = EmacsRenderer.render(session, 16, 100);
        assertTrue(restored.plainLine(0).contains("$say hello $(name)"),
                "光标离开后应恢复原始宏行：" + restored.plainLine(0));
    }

    @Test
    void macroHoverDoesNotExpandWithoutKnownCallArguments() throws IOException {
        Path macro = write("pack/data/demo/function/uncalled.mcfunction", "$say hello $(name)\n");
        EmacsSession session = session(macro);
        session.selectedWindow().charOffset = 0;
        long start = 70_000L;
        session.tickHover(start);
        session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);

        assertNull(session.macroHoverPreview());
        Screen screen = EmacsRenderer.render(session, 16, 100);
        assertTrue(screen.plainLine(0).contains("$say hello $(name)"));
    }
}
