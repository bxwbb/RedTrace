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

class FormattedOutputUiTest {
    @TempDir
    Path tempDir;

    @Test
    void tellrawJsonColorAndLegacyCodesAreShownInTheReportWindowWithoutChatPrefix() throws IOException {
        Path file = tempDir.resolve("test.mcfunction");
        Files.writeString(file,
                "tellraw @a {\"translate\":\"§l§o<!>§r§f v1.0.17\",\"color\":\"#FBBDFF\"}\n",
                StandardCharsets.UTF_8);
        var context = new io.github.bxwbb.simulate.MinecraftContext();
        context.entities(List.of((io.github.bxwbb.storage.NbtCompound) io.github.bxwbb.parser.SnbtParser.parse(
                "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}")));
        SimulationRunner.Result result = SimulationRunner.run(file, context);
        EditorBuffer report = EditorBuffer.outputFormatted("*RedTrace Output*", result.bufferText(),
                result.styledLines());
        EmacsSession session = new EmacsSession(report);
        session.resize(24, 80);
        Screen screen = EmacsRenderer.render(session, 24, 80);
        int chatIndex = -1;
        for (int row = 0; row < screen.lines().size(); row++) {
            if (screen.plainLine(row).contains("<!> v1.0.17")) {
                chatIndex = row;
                break;
            }
        }
        assertTrue(chatIndex >= 0, "report should contain the rendered chat line");
        String chatRow = screen.lines().get(chatIndex);
        String chatPlain = screen.plainLine(chatIndex);
        assertTrue(chatRow.contains("38;2;251;189;255"), chatRow);
        assertTrue(chatRow.contains(";1;3") || chatRow.contains(";3;1"), chatRow);
        assertTrue(chatRow.contains("38;2;255;255;255"), chatRow);
        assertFalse(chatPlain.contains("[聊天]"), chatPlain);
        assertFalse(chatPlain.contains("§"), chatPlain);
        assertTrue(chatPlain.contains("<!> v1.0.17"), chatPlain);
    }

    @Test
    void reportBufferRendersJavaFormattingAsAnsiWithoutShowingCodes() {
        EditorBuffer buffer = EditorBuffer.outputFormatted("*RedTrace Output*", "Red\n",
                List.of(FormattedText.fromLegacy("§c§lRed")));
        EmacsSession session = new EmacsSession(buffer);
        session.resize(24, 80);
        Screen screen = EmacsRenderer.render(session, 24, 80);
        assertTrue(screen.lines().getFirst().contains("38;2;255;85;85"), screen.lines().getFirst());
        assertTrue(screen.lines().getFirst().contains(";1"), screen.lines().getFirst());
        assertTrue(screen.plainLine(0).contains("Red"), screen.plainLine(0));
        assertFalse(screen.plainLine(0).contains("§c"), screen.plainLine(0));
    }

    @Test
    void missingTargetSelectorAppearsAsWarningInNormalSimulationReport() throws IOException {
        Path file = tempDir.resolve("warning.mcfunction");
        Files.writeString(file, "tag @e[tag=missing] remove missing\n", StandardCharsets.UTF_8);

        SimulationRunner.Result result = SimulationRunner.run(file, new io.github.bxwbb.simulate.MinecraftContext());

        assertTrue(result.success());
        assertEquals(0, result.failedCommands());
        assertTrue(result.bufferText().contains("[警告] "), result.bufferText());
        assertTrue(result.bufferText().contains("没有找到匹配目标选择器的实体：@e[tag=missing]"),
                result.bufferText());
        assertFalse(result.bufferText().contains("[错误]"), result.bufferText());
    }
}
