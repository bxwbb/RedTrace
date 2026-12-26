package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TagCommandTest {
    @TempDir
    Path tempDir;

    private static NbtCompound entity(String snbt) {
        return (NbtCompound) SnbtParser.parse(snbt);
    }

    private static final class Recorder implements SimulationListener {
        final List<String> says = new ArrayList<>();
        final List<CommandResult> results = new ArrayList<>();
        final List<String> errors = new ArrayList<>();

        @Override public void onFormattedSay(FormattedText message, SourceLocation location) {
            String plain = message.plain();
            if (plain.startsWith("[0:0:0#0] ")) plain = plain.substring("[0:0:0#0] ".length());
            says.add(plain);
        }

        @Override public void afterCommand(CommandCall call, CommandResult result) {
            results.add(result);
            if (result.error() != null) errors.add(result.error());
        }
    }

    private Recorder run(MinecraftContext context, String source) throws IOException {
        Path file = Files.createTempFile(tempDir, "tag-", ".mcfunction");
        Files.writeString(file, source, StandardCharsets.UTF_8);
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults());
        simulator.run();
        return recorder;
    }

    private static List<String> tags(NbtCompound entity) {
        List<String> result = new ArrayList<>();
        if (entity.get("Tags") instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i) instanceof NbtString value) result.add(value.value());
            }
        }
        return result;
    }

    @Test
    void tagAddRemoveAndListModifyEntityNbtTagsAndReturnChangedCounts() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:pig\",CustomName:\"Piggy\",Tags:[\"existing\"]}"),
                entity("{id:\"minecraft:cow\"}")));
        Recorder recorder = run(context, """
                tag @e[type=pig] add farm
                tag @e[type=pig] add farm
                tag @e[type=pig] list
                tag @e[type=cow] add farm
                tag @e[tag=farm] remove farm
                tag @e[type=cow] list
                """);
        assertEquals(List.of(), recorder.errors);
        assertEquals(List.of("existing"), tags(context.entities().get(0)));
        assertEquals(List.of(), tags(context.entities().get(1)));
        assertFalse(context.entities().get(1).contains("Tags"), "空 Tags 列表应从实体 NBT 中移除");
        assertTrue(recorder.results.get(0).success());
        assertEquals(1, recorder.results.get(0).result());
        assertFalse(recorder.results.get(1).success(), "重复添加同一标签不应计为新增");
        assertEquals(0, recorder.results.get(1).result());
        assertEquals(2, recorder.results.get(2).result());
        assertEquals(1, recorder.results.get(3).result());
        assertEquals(2, recorder.results.get(4).result(), "两个带 farm 的实体都应被移除");
        assertFalse(recorder.results.get(5).success());
        assertEquals(0, recorder.results.get(5).result());
        assertEquals(List.of("Piggy has the following tags: existing, farm"), recorder.says);
        assertTrue(tags(context.snapshot().entities().get(0)).contains("existing"));
    }

    @Test
    void tagAddRespectsPerEntity1024TagLimit() throws IOException {
        NbtList tags = new NbtList();
        for (int i = 0; i < 1024; i++) tags.addLast(new NbtString("t" + i));
        NbtCompound entity = entity("{id:\"minecraft:pig\"}");
        entity.put("Tags", tags);
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(entity));
        Recorder recorder = run(context, "tag @e add overflow\n");
        assertEquals(List.of(), recorder.errors);
        assertFalse(recorder.results.get(0).success());
        assertEquals(0, recorder.results.get(0).result());
        assertEquals(1024, tags(context.entities().get(0)).size());
    }
}
