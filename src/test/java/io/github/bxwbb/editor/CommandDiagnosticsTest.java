package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandDiagnosticsTest {

    @TempDir
    Path tempDir;

    private EditorBuffer buffer(String content) throws IOException {
        Path file = tempDir.resolve("main.mcfunction");
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return EditorBuffer.open(file);
    }

    @Test
    void typoAtCommandStartGivesFriendlyMessageAndSuggestion() throws IOException {
        EditorDiagnostic diagnostic = CommandDiagnostics.parse(
                buffer("exectue as @a run say hi\n")).getFirst();

        assertEquals(EditorDiagnostic.Kind.PARSE_ERROR, diagnostic.kind());
        assertEquals(1, diagnostic.line());
        assertEquals(1, diagnostic.column());
        assertEquals("exectue as @a run say hi", diagnostic.command());
        assertEquals(EditorLocalization.t("Unknown command \"%s\"", "exectue"),
                diagnostic.message());
        assertEquals(EditorLocalization.t("Did you mean \"%s\"?", "execute"),
                diagnostic.suggestion());
        assertNull(diagnostic.hint());
        assertFalse(diagnostic.message().contains("mismatched"),
                "卡片不应直接显示 ANTLR 英文错误：" + diagnostic.message());
    }

    @Test
    void knownVanillaCommandIsReportedAsNotSupportedInsteadOfTypo() throws IOException {
        EditorDiagnostic diagnostic = CommandDiagnostics.parse(
                buffer("give @s stone 1\n")).getFirst();

        assertEquals(EditorDiagnostic.Kind.UNSUPPORTED, diagnostic.kind());
        assertEquals(EditorLocalization.t(
                "RedTrace does not support the command \"%s\" yet", "give"), diagnostic.message());
        assertNull(diagnostic.suggestion());
        assertTrue(diagnostic.hint().contains("execute"), diagnostic.hint());
        assertTrue(diagnostic.hint().contains("compute"), diagnostic.hint());
    }

    @Test
    void unknownCommandAfterExecuteRunUsesItsPreciseColumnAndUnsupportedLabel() throws IOException {
        EditorDiagnostic diagnostic = CommandDiagnostics.parse(
                buffer("execute as @a run teleport @s ~ ~ ~\n")).getFirst();

        assertEquals(EditorDiagnostic.Kind.UNSUPPORTED, diagnostic.kind());
        assertEquals(1, diagnostic.line());
        assertEquals(19, diagnostic.column());
        assertEquals(EditorLocalization.t(
                "RedTrace does not support the command \"%s\" yet", "teleport"), diagnostic.message());
        assertFalse(diagnostic.hint().contains("teleport"),
                "提示列出的是当前支持的顶层命令：" + diagnostic.hint());
    }

    @Test
    void genericParseErrorHasFriendlyExplanationAndColumn() throws IOException {
        EditorDiagnostic diagnostic = CommandDiagnostics.parse(
                buffer("data modify storage\n")).getFirst();

        assertEquals(EditorDiagnostic.Kind.PARSE_ERROR, diagnostic.kind());
        assertEquals(1, diagnostic.line());
        assertTrue(diagnostic.column() >= 1);
        assertFalse(diagnostic.message().isBlank());
        assertFalse(diagnostic.message().contains("no viable alternative"),
                "已知的槽位错误应被翻译为友好说明：" + diagnostic.message());
        assertEquals(EditorLocalization.t("Check the syntax and argument order on this line."),
                diagnostic.hint());
    }

    @Test
    void runtimeErrorKeepsOriginalLineAndDoesNotInventColumn() {
        EditorDiagnostic diagnostic = CommandDiagnostics.runtime(
                "scoreboard players get @s", 4, "scoreboard players get 需要目标与记分项");

        assertEquals(EditorDiagnostic.Kind.RUNTIME_ERROR, diagnostic.kind());
        assertEquals(4, diagnostic.line());
        assertEquals(0, diagnostic.column());
        assertEquals("scoreboard players get @s", diagnostic.command());
        assertEquals("scoreboard players get 需要目标与记分项", diagnostic.message());
        assertNull(diagnostic.suggestion());
        assertNull(diagnostic.hint());
    }

    @Test
    void runtimeUnsupportedErrorUsesOffendingTokenColumnFromMessage() {
        EditorDiagnostic diagnostic = CommandDiagnostics.runtime(
                "say hello", 2, "不支持的槽位源：hello");

        assertEquals(EditorDiagnostic.Kind.UNSUPPORTED, diagnostic.kind());
        assertEquals(5, diagnostic.column());
        assertEquals(EditorLocalization.t(
                "This command or syntax is not implemented in RedTrace yet."), diagnostic.hint());
    }

    @Test
    void strictParseStillReportsAnErrorWhenSkipUnparsableLinesIsEnabled() throws IOException {
        EditorBuffer buffer = buffer("say ok\nexectue\nsay after\n");

        List<EditorDiagnostic> diagnostics = CommandDiagnostics.parse(buffer);

        assertEquals(1, diagnostics.size(), diagnostics.toString());
        assertEquals(2, diagnostics.getFirst().line());
        assertEquals(EditorDiagnostic.Kind.PARSE_ERROR, diagnostics.getFirst().kind());
    }
}
