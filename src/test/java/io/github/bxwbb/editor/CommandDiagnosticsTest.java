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
                buffer("execute as @a run give @s stone 1\n")).getFirst();

        assertEquals(EditorDiagnostic.Kind.UNSUPPORTED, diagnostic.kind());
        assertEquals(1, diagnostic.line());
        assertEquals(19, diagnostic.column());
        assertEquals(EditorLocalization.t(
                "RedTrace does not support the command \"%s\" yet", "give"), diagnostic.message());
        assertFalse(diagnostic.hint().contains("give"),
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

    @Test
    void invalidGameRuleCaseIsReportedStaticallyWithSnakeCaseSuggestion() throws IOException {
        String sourceLine = "  gamerule keepInventory true";
        List<EditorDiagnostic> diagnostics = CommandDiagnostics.parse(buffer(sourceLine + "\n"));

        assertEquals(1, diagnostics.size(), diagnostics.toString());
        EditorDiagnostic diagnostic = diagnostics.getFirst();
        assertEquals(EditorDiagnostic.Kind.INVALID_ARGUMENT, diagnostic.kind());
        assertEquals(1, diagnostic.line());
        assertEquals(sourceLine.indexOf("keepInventory") + 1, diagnostic.column());
        assertEquals(EditorLocalization.t("Unknown game rule: %s", "keepInventory"),
                diagnostic.message());
        assertEquals(EditorLocalization.t("Did you mean \"%s\"?", "keep_inventory"),
                diagnostic.suggestion());
        assertEquals(sourceLine, diagnostic.command());
    }

    @Test
    void invalidGameRuleValueTypeAndRangeAreReportedAtTheValueColumn() throws IOException {
        String booleanLine = "gamerule keep_inventory maybe";
        EditorDiagnostic booleanDiagnostic = CommandDiagnostics.parse(
                buffer(booleanLine + "\n")).getFirst();
        assertEquals(EditorDiagnostic.Kind.INVALID_ARGUMENT, booleanDiagnostic.kind());
        assertEquals(booleanLine.indexOf("maybe") + 1, booleanDiagnostic.column());
        assertEquals(EditorLocalization.t(
                "Game rule %s expects a boolean value (true or false)", "keep_inventory"),
                booleanDiagnostic.message());

        String integerLine = "gamerule random_tick_speed 2147483648";
        EditorDiagnostic integerDiagnostic = CommandDiagnostics.parse(
                buffer(integerLine + "\n")).getFirst();
        assertEquals(EditorDiagnostic.Kind.INVALID_ARGUMENT, integerDiagnostic.kind());
        assertEquals(integerLine.indexOf("2147483648") + 1, integerDiagnostic.column());
        assertEquals(EditorLocalization.t(
                "Game rule %s expects a 32-bit integer value", "random_tick_speed"),
                integerDiagnostic.message());
    }

    @Test
    void validGameRulesIncludingQueriesAndNestedCommandsProduceNoFalseDiagnostics() throws IOException {
        assertTrue(CommandDiagnostics.parse(buffer("""
                gamerule keep_inventory true
                gamerule keep_inventory
                execute as @a run gamerule random_tick_speed 5
                return run gamerule advance_time true
                """)).isEmpty());
    }

    @Test
    void invalidNestedGameRulesAreStillReportedWithTheirCommandColumn() throws IOException {
        String executeLine = "execute as @a run gamerule keepInventory true";
        EditorDiagnostic executeDiagnostic = CommandDiagnostics.parse(
                buffer(executeLine + "\n")).getFirst();
        assertEquals(EditorDiagnostic.Kind.INVALID_ARGUMENT, executeDiagnostic.kind());
        assertEquals(executeLine.indexOf("keepInventory") + 1, executeDiagnostic.column());
        assertEquals(EditorLocalization.t("Did you mean \"%s\"?", "keep_inventory"),
                executeDiagnostic.suggestion());

        String returnLine = "return run gamerule keepInventory";
        EditorDiagnostic returnDiagnostic = CommandDiagnostics.parse(
                buffer(returnLine + "\n")).getFirst();
        assertEquals(EditorDiagnostic.Kind.INVALID_ARGUMENT, returnDiagnostic.kind());
        assertEquals(returnLine.indexOf("keepInventory") + 1, returnDiagnostic.column());
    }

    @Test
    void validMacroLinesAreSkippedWhileOtherLinesKeepTheirDiagnostics() throws IOException {
        List<EditorDiagnostic> diagnostics = CommandDiagnostics.parse(buffer("""
                $say hello $(name)
                gamerule keepInventory true
                """));

        assertEquals(1, diagnostics.size(), diagnostics.toString());
        assertEquals(2, diagnostics.getFirst().line(),
                "跳过宏行时仍应保留后续物理行号");
        assertEquals(EditorDiagnostic.Kind.INVALID_ARGUMENT, diagnostics.getFirst().kind());
    }

    @Test
    void functionWithEntityMacroArgumentsProducesNoParseDiagnostic() throws IOException {
        assertTrue(CommandDiagnostics.parse(buffer(
                "function vm:detection/check_present with entity @s data\n")).isEmpty());
    }

    @Test
    void dataRemoveBlockAndEntityTargetsProduceNoParseDiagnostic() throws IOException {
        List<EditorDiagnostic> diagnostics = CommandDiagnostics.parse(buffer("""
                data remove block ~ 70 ~-2 Items[0].count
                data remove entity @s data.items[1]
                data remove storage demo:data root.list[0]
                """));
        assertTrue(diagnostics.isEmpty(), diagnostics.toString());
    }

    @Test
    void teleportCommandFormsProduceNoParseDiagnostic() throws IOException {
        List<EditorDiagnostic> diagnostics = CommandDiagnostics.parse(buffer("""
                teleport @s
                tp @s @e[type=pig,limit=1]
                teleport ~1 64 ~-2
                teleport 123 456 789
                tp @e[type=pig] 10 70 -3
                teleport @s 11 65 -21 90 -30
                tp @s 12 66 -22 facing 13 67 -23
                teleport @e[type=pig] 14 68 -24 facing entity @e[type=cow,limit=1] eyes
                tp @s 15 69 -25 facing entity Steve feet
                """));
        assertTrue(diagnostics.isEmpty(), diagnostics.toString());
    }

    @Test
    void executeStoreEntityFormsProduceNoParseDiagnostic() throws IOException {
        List<EditorDiagnostic> diagnostics = CommandDiagnostics.parse(buffer("""
                execute store result entity @s data.frontier[-1].x int 1 run data get entity @s Pos[0]
                execute store result entity @s data.frontier[-1].y int 1 run data get entity @s Pos[1]
                execute store result entity @s data.frontier[-1].z int 1 run data get entity @s Pos[2]
                execute store success entity @e[type=player,limit=1] data.value double 2 run say ok
                """));
        assertTrue(diagnostics.isEmpty(), diagnostics.toString());
    }
}
