package io.github.bxwbb.editor;

import io.github.bxwbb.debug.DebugSession;
import io.github.bxwbb.debug.DebugState;
import io.github.bxwbb.i18n.EditorLocalization;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiagnosticCardUiTest {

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
        session.resize(20, 100);
        return session;
    }

    private static void openDiagnostic(EmacsSession session) {
        session.handleKey(KeyEvent.ctrl('c'));
        session.handleKey(KeyEvent.character('!'));
    }

    private static List<String> plainLines(Screen screen) {
        List<String> lines = new ArrayList<>(screen.lines().size());
        for (int row = 0; row < screen.lines().size(); row++) {
            lines.add(screen.plainLine(row));
        }
        return lines;
    }

    private static void pumpUntil(EmacsSession session, BooleanSupplier condition,
                                  String description) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            session.processDebugEvents();
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(5);
        }
        session.processDebugEvents();
        throw new AssertionError("Timed out waiting for " + description
                + "; debug=" + session.debugSession() + "; message=" + session.message());
    }

    @Test
    void shortcutShowsParseErrorCardWithCommandCaretReasonSuggestionAndEsc() throws IOException {
        Path file = write("pack/data/demo/function/main.mcfunction", """
                say before
                exectue as @a run say hi
                say after
                """);
        EmacsSession session = session(file);
        session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
        assertEquals(1, session.lineIndex());

        openDiagnostic(session);

        EditorDiagnostic card = session.diagnosticCard();
        assertNotNull(card);
        assertEquals(EditorDiagnostic.Kind.PARSE_ERROR, card.kind());
        assertEquals(2, card.line());
        assertEquals(1, card.column());
        assertEquals(1, session.lineIndex(), "卡片不能移动源码光标");
        assertEquals(0, session.charOffset());
        assertEquals(EditorLocalization.t("Did you mean \"%s\"?", "execute"), card.suggestion());

        Screen screen = EmacsRenderer.render(session, 20, 100);
        List<String> rows = plainLines(screen);
        String plain = String.join("\n", rows);
        assertTrue(plain.contains("┌─ " + EditorLocalization.t(
                "Line %d, column %d · %s", 2, 1, EditorLocalization.t("Parse error"))), plain);
        assertTrue(plain.contains("exectue as @a run say hi"), plain);
        assertTrue(plain.contains(EditorLocalization.t("Unknown command \"%s\"", "exectue")), plain);
        assertTrue(plain.contains(EditorLocalization.t("Did you mean \"%s\"?", "execute")), plain);
        assertTrue(rows.stream().anyMatch(line -> line.strip().replace("│", "").strip().equals("^")),
                "应在出错列下方显示 ^：" + plain);
        assertTrue(plain.contains("└─ " + EditorLocalization.t("Esc close")), plain);
        assertTrue(screen.lines().stream().anyMatch(line ->
                line.contains("38;2;243;139;168") && line.contains("┌─")), "卡片边框应使用错误强调色");
        assertTrue(screen.lines().stream().anyMatch(line ->
                line.contains("38;2;243;139;168") && line.contains("^")), "脱字符应使用错误强调色");

        session.handleKey(KeyEvent.special(KeyEvent.Kind.ESCAPE));
        assertNull(session.diagnosticCard(), "Esc 应关闭卡片");
        session.tickHover(1_000);
        session.tickHover(1_000 + EmacsSession.DIAGNOSTIC_CARD_DELAY_MILLIS + 50);
        assertNull(session.diagnosticCard(), "Esc 关闭后，光标不动时不应立即重新弹出");
        session.handleKey(KeyEvent.special(KeyEvent.Kind.RIGHT));
        session.tickHover(3_000);
        session.tickHover(3_000 + EmacsSession.DIAGNOSTIC_CARD_DELAY_MILLIS + 50);
        assertNull(session.diagnosticCard(), "Esc 关闭后，在同一行内移动光标也不应自动重开");
        assertTrue(plainLines(EmacsRenderer.render(session, 20, 100)).stream()
                .noneMatch(line -> line.contains("┌─")), "关闭后屏幕不应残留卡片");

        session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
        session.tickHover(5_000);
        session.handleKey(KeyEvent.special(KeyEvent.Kind.UP));
        session.tickHover(6_000);
        session.tickHover(6_000 + EmacsSession.DIAGNOSTIC_CARD_DELAY_MILLIS);
        assertNotNull(session.diagnosticCard(), "离开出错行再回来应恢复自动显示");
    }

    @Test
    void diagnosticLineNumbersUseRedBackgroundEvenWhenTheyAreNotTheCursorLine()
            throws IOException {
        Path file = write("pack/data/demo/function/gutter-error.mcfunction",
                "say before\nexectue as @a run say hi\nsay after\n");
        EmacsSession session = session(file);
        Screen idle = EmacsRenderer.render(session, 20, 100);

        assertTrue(idle.lines().get(1).contains(EmacsRenderer.ERROR_LINE_NUMBER_STYLE + "1"),
                "未移动到错误行时，相对行号也应显示红色背景：" + idle.lines().get(1));
        assertTrue(idle.lines().get(0).contains(EmacsRenderer.CURRENT_LINE_NUMBER_STYLE + "1"),
                "普通当前行行号应保持原来的橙色背景：" + idle.lines().get(0));
        assertFalse(idle.lines().get(2).contains(EmacsRenderer.ERROR_LINE_NUMBER_STYLE),
                "没有错误的行号不应标红");

        session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
        Screen onError = EmacsRenderer.render(session, 20, 100);
        assertTrue(onError.lines().get(1).contains(EmacsRenderer.ERROR_LINE_NUMBER_STYLE + "2"),
                "当前行本身有错误时也应使用红色背景：" + onError.lines().get(1));
        assertFalse(onError.lines().get(1).contains(EmacsRenderer.CURRENT_LINE_NUMBER_STYLE),
                "错误行的行号红色背景应覆盖普通当前行橙色");
    }

    @Test
    void cursorDwellShowsCardOnlyAfterDelayAndLeavingLineClearsIt() throws IOException {
        Path file = write("pack/data/demo/function/dwell.mcfunction",
                "say ok\nexectue as @a run say hi\nsay after\n");
        EmacsSession session = session(file);
        session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));

        session.tickHover(10_000);
        assertNull(session.diagnosticCard());
        session.tickHover(10_000 + EmacsSession.DIAGNOSTIC_CARD_DELAY_MILLIS - 1);
        assertNull(session.diagnosticCard(), "未达到停留阈值时不应弹出");
        session.tickHover(10_000 + EmacsSession.DIAGNOSTIC_CARD_DELAY_MILLIS);
        assertNotNull(session.diagnosticCard());
        assertEquals(2, session.diagnosticCard().line());

        session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
        session.tickHover(20_000);
        assertNull(session.diagnosticCard(), "移动到没有诊断的行后应清除卡片");
        assertTrue(plainLines(EmacsRenderer.render(session, 20, 100)).stream()
                .noneMatch(line -> line.contains("┌─")));
    }

    @Test
    void diagnosticCardTakesPriorityOverFunctionLinkPreview() throws IOException {
        Path main = write("pack/data/demo/function/main.mcfunction", """
                function demo:lib/target }
                say after
                """);
        write("pack/data/demo/function/lib/target.mcfunction", "say target\n");
        EmacsSession session = session(main);
        session.selectedWindow().charOffset =
                session.buffer().line(0).indexOf("demo:lib/target") + 3;
        long start = 30_000L;

        session.tickHover(start);
        session.tickHover(start + EmacsSession.DIAGNOSTIC_CARD_DELAY_MILLIS);
        assertNotNull(session.diagnosticCard());
        assertNull(session.hoverPreview(), "诊断行不应同时显示函数预览");
        Screen screen = EmacsRenderer.render(session, 20, 100);
        assertTrue(plainLines(screen).stream().anyMatch(line -> line.contains("┌─ ")));
        assertTrue(plainLines(screen).stream().noneMatch(line -> line.contains("┌─ demo:lib/target")));
        session.tickHover(start + EmacsSession.HOVER_PREVIEW_DELAY_MILLIS);
        assertNull(session.hoverPreview(), "函数预览等待时间更长时也不能抢占诊断行");
    }

    @Test
    void shortcutOnValidLineOrNonFunctionExplainsWhyNoCardIsShown() throws IOException {
        EmacsSession valid = session(write("pack/data/demo/function/valid.mcfunction", "say ok\n"));
        openDiagnostic(valid);
        assertNull(valid.diagnosticCard());
        assertEquals(EditorLocalization.t("No diagnostic on this line"), valid.message());

        EmacsSession text = session(write("notes.txt", "say ok\n"));
        openDiagnostic(text);
        assertNull(text.diagnosticCard());
        assertEquals(EditorLocalization.t(
                "Diagnostics are only supported in .mcfunction files"), text.message());
    }

    @Test
    void runtimeFailureCardUsesLineOnlyAndShowsOriginalCommandAndReason() throws IOException {
        Path file = write("pack/data/demo/function/runtime.mcfunction", """
                say before
                data get storage missing:data n
                say after
                """);
        EmacsSession session = session(file);
        session.resize(24, 100);
        session.handleKey(KeyEvent.ctrl('c'));
        session.handleKey(KeyEvent.ctrl('r'));
        assertTrue(session.message().contains("failed command"), session.message());

        session.handleKey(KeyEvent.special(KeyEvent.Kind.DOWN));
        openDiagnostic(session);

        EditorDiagnostic card = session.diagnosticCard();
        assertNotNull(card);
        assertEquals(EditorDiagnostic.Kind.RUNTIME_ERROR, card.kind());
        assertEquals(2, card.line());
        assertEquals(0, card.column());
        assertEquals("data get storage missing:data n", card.command());
        assertTrue(card.message().contains("missing:data"), card.message());
        Screen screen = EmacsRenderer.render(session, 24, 100);
        List<String> rows = plainLines(screen);
        String plain = String.join("\n", rows);
        assertTrue(plain.contains("┌─ " + EditorLocalization.t(
                "Line %d · %s", 2, EditorLocalization.t("Runtime error"))), plain);
        assertTrue(plain.contains("data get storage missing:data n"), plain);
        assertTrue(plain.contains(card.message()), plain);
        assertFalse(plain.contains("column 0"), "未知列号不应显示为第 0 列");
        assertTrue(rows.stream().noneMatch(line ->
                line.strip().replace("│", "").strip().equals("^")),
                "运行期错误没有精确列时不显示脱字符");

        session.handleKey(KeyEvent.character('x'));
        session.tickHover(2_000);
        session.tickHover(2_000 + EmacsSession.DIAGNOSTIC_CARD_DELAY_MILLIS);
        EditorDiagnostic afterEdit = session.diagnosticCard();
        if (afterEdit != null) {
            assertFalse(afterEdit.message().contains("missing:data"),
                    "内容修改后旧运行期错误快照应失效");
        }
    }

    @Test
    void debugRuntimeFailureIsAvailableAsCardAfterSteppingAndReleasingTheCursor() throws Exception {
        Path file = write("pack/data/demo/function/debug-runtime.mcfunction", """
                data get storage missing:data n
                say after
                """);
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.setMinecraftServerLifecycle(server);
        session.resize(24, 100);
        session.handleKey(KeyEvent.ctrl('c'));
        session.handleKey(KeyEvent.ctrl('d'));
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character(' '));
        try {
            session.handleKey(KeyEvent.ctrl('c'));
            session.handleKey(KeyEvent.ctrl('r'));
            pumpUntil(session, () -> {
                DebugSession debug = session.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && session.lineIndex() == 0;
            }, "debug pause at the first line");

            session.handleKey(KeyEvent.ctrl('c'));
            session.handleKey(KeyEvent.ctrl('s'));
            pumpUntil(session, () -> {
                DebugSession debug = session.debugSession();
                return debug != null && debug.getState() == DebugState.PAUSED
                        && session.lineIndex() == 1;
            }, "debug pause after the failing command");
            session.processDebugEvents();

            session.handleKey(KeyEvent.ctrl('c'));
            session.handleKey(KeyEvent.ctrl('f'));
            session.handleKey(KeyEvent.special(KeyEvent.Kind.UP));
            assertEquals(0, session.lineIndex());
            openDiagnostic(session);

            EditorDiagnostic card = session.diagnosticCard();
            assertNotNull(card);
            assertEquals(EditorDiagnostic.Kind.RUNTIME_ERROR, card.kind());
            assertEquals(1, card.line());
            assertEquals("data get storage missing:data n", card.command());
            assertTrue(card.message().contains("missing:data"), card.message());
        } finally {
            if (session.debugSession() != null) {
                session.debugSession().close();
            }
        }
    }

    @Test
    void chineseCardUsesLocalizedLabelsAndKeepsEveryScreenRowAligned() throws IOException {
        EditorLocalization.Snapshot previous = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir.resolve("zh-config"), Locale.SIMPLIFIED_CHINESE);
            Path file = write("pack/data/demo/function/chinese.mcfunction", "give @s stone 1\n");
            EmacsSession session = session(file);
            openDiagnostic(session);

            EditorDiagnostic card = session.diagnosticCard();
            assertNotNull(card);
            assertEquals(EditorDiagnostic.Kind.UNSUPPORTED, card.kind());
            assertEquals(EditorLocalization.t(
                    "RedTrace does not support the command \"%s\" yet", "give"), card.message());
            assertTrue(card.hint().contains("execute"), card.hint());

            Screen screen = EmacsRenderer.render(session, 24, 80);
            String plain = String.join("\n", plainLines(screen));
            assertTrue(plain.contains("第 1 行，第 1 列 · 暂不支持"), plain);
            assertTrue(plain.contains("当前版本支持："), plain);
            assertTrue(plain.contains("└─ Esc 关闭"), plain);
            for (int row = 0; row < screen.lines().size(); row++) {
                assertEquals(80, DisplayWidth.widthOf(screen.plainLine(row)),
                        "第 " + row + " 行在中文卡片显示后仍应保持 80 列对齐：" + screen.plainLine(row));
            }
        } finally {
            EditorLocalization.restore(previous);
        }
    }

    @Test
    void longCommandWrapsFullyWithCaretAfterItsFirstSegment() throws IOException {
        String sourceLine = "    exectue as @a run say hi " + "x".repeat(80);
        Path file = write("pack/data/demo/function/long.mcfunction", sourceLine + "\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.resize(20, 50);
        openDiagnostic(session);

        EditorDiagnostic card = session.diagnosticCard();
        assertNotNull(card);
        assertEquals(5, card.column());
        Screen screen = EmacsRenderer.render(session, 20, 50);
        List<String> rows = plainLines(screen);
        for (int row = 0; row < rows.size(); row++) {
            assertEquals(50, DisplayWidth.widthOf(rows.get(row)),
                    "第 " + row + " 行应保持 50 列： " + rows.get(row));
        }
        int top = -1;
        int bottom = -1;
        for (int row = 0; row < rows.size(); row++) {
            if (rows.get(row).contains("┌─")) top = row;
            if (rows.get(row).contains("└─")) bottom = row;
        }
        assertTrue(top >= 0 && bottom > top, rows.toString());
        StringBuilder reconstructedCommand = new StringBuilder();
        int commandRows = 0;
        for (int row = top + 1; row < bottom; row++) {
            String interior = rows.get(row).substring(2, rows.get(row).length() - 2).stripTrailing();
            if (interior.contains(EditorLocalization.t("Unknown command \"%s\"", "exectue"))) {
                break;
            }
            if (interior.strip().equals("^")) {
                continue;
            }
            reconstructedCommand.append(interior);
            commandRows++;
        }
        assertTrue(commandRows >= 2, "长命令应拆成多个卡片行：" + rows);
        assertEquals(sourceLine, reconstructedCommand.toString(),
                "软换行不能丢失命令文本");
        String firstCommandRow = rows.get(top + 1);
        assertTrue(firstCommandRow.contains("exectue"), firstCommandRow);
        String caretRow = rows.get(top + 2).strip().replace("│", "").strip();
        assertEquals("^", caretRow, "脱字符应紧跟在包含第 5 列的首段之后");
        assertTrue(rows.get(top + 2).startsWith("│     ^"),
                "第 5 列应位于首行命令的 4 个前导空格之后：" + rows.get(top + 2));
    }

    @Test
    void invalidGameRuleIsReportedBeforeRunningAndKeepsTheStaticCardAfterAFailedRun() throws IOException {
        String sourceLine = "gamerule keepInventory true";
        Path file = write("pack/data/demo/function/invalid-rule.mcfunction", sourceLine + "\n");
        EmacsSession session = session(file);
        openDiagnostic(session);

        EditorDiagnostic card = session.diagnosticCard();
        assertNotNull(card, "即使尚未运行模拟，无效游戏规则也应立即显示诊断");
        assertEquals(EditorDiagnostic.Kind.INVALID_ARGUMENT, card.kind());
        assertEquals(1, card.line());
        assertEquals(sourceLine.indexOf("keepInventory") + 1, card.column());
        assertEquals(EditorLocalization.t("Unknown game rule: %s", "keepInventory"),
                card.message());
        assertEquals(EditorLocalization.t("Did you mean \"%s\"?", "keep_inventory"),
                card.suggestion());

        Screen screen = EmacsRenderer.render(session, 24, 100);
        String plain = String.join("\n", plainLines(screen));
        assertTrue(plain.contains("┌─ " + EditorLocalization.t(
                "Line %d, column %d · %s", 1,
                sourceLine.indexOf("keepInventory") + 1,
                EditorLocalization.t("Invalid argument"))), plain);
        assertTrue(plain.contains(EditorLocalization.t("Did you mean \"%s\"?", "keep_inventory")),
                plain);

        session.handleKey(KeyEvent.ctrl('c'));
        session.handleKey(KeyEvent.ctrl('r'));
        assertTrue(session.message().contains("failed command"), session.message());
        openDiagnostic(session);
        EditorDiagnostic afterRun = session.diagnosticCard();
        assertNotNull(afterRun);
        assertEquals(EditorDiagnostic.Kind.INVALID_ARGUMENT, afterRun.kind(),
                "同一行应保留带建议的静态诊断，而不是被泛化的运行期错误覆盖");
        assertEquals(card.message(), afterRun.message());
        assertEquals(card.suggestion(), afterRun.suggestion());
    }
}
