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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
        final List<String> warnings = new ArrayList<>();

        @Override public void onFormattedSay(FormattedText message, SourceLocation location) {
            String plain = message.plain();
            if (plain.startsWith("[0:0:0#0] ")) plain = plain.substring("[0:0:0#0] ".length());
            says.add(plain);
        }

        @Override public void afterCommand(CommandCall call, CommandResult result) {
            results.add(result);
            if (result.error() != null) errors.add(result.error());
        }

        @Override public void onWarning(String message, SourceLocation location) {
            warnings.add(message);
        }
    }

    private Recorder run(MinecraftContext context, String source) throws IOException {
        return run(context, source, ServerCommandMirror.NOOP);
    }

    private Recorder run(MinecraftContext context, String source, ServerCommandMirror mirror)
            throws IOException {
        Path file = Files.createTempFile(tempDir, "tag-", ".mcfunction");
        Files.writeString(file, source, StandardCharsets.UTF_8);
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults(), mirror);
        simulator.run();
        return recorder;
    }

    private static final class FakeServer implements ServerCommandMirror {
        final List<String> executed = new ArrayList<>();
        final List<String> mirrored = new ArrayList<>();
        final Map<String, List<String>> responses = new HashMap<>();

        @Override
        public void mirror(String command) {
            mirrored.add(command);
        }

        @Override
        public Optional<List<String>> execute(String command) {
            executed.add(command);
            return Optional.of(responses.getOrDefault(command, List.of()));
        }
    }

    private static String uuid(int a, int b, int c, int d) {
        long most = ((long) a << 32) | (b & 0xffffffffL);
        long least = ((long) c << 32) | (d & 0xffffffffL);
        return new UUID(most, least).toString();
    }

    private static String customName(NbtCompound entity) {
        return entity.get("CustomName") instanceof NbtString name ? name.value() : "";
    }

    private static NbtCompound entityNamed(MinecraftContext context, String customName) {
        return context.entities().stream()
                .filter(entity -> customName(entity).equals(customName))
                .findFirst()
                .orElseThrow();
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

    @Test
    void tagRemoveRunsOnServerFirstThenRefreshesTagsAndDropsMissingEntities() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:pig\",CustomName:\"Piggy\",UUID:[I;1,2,3,4],"
                        + "Tags:[\"keep\",\"remove_me\"]}"),
                entity("{id:\"minecraft:cow\",CustomName:\"Gone\",UUID:[I;5,6,7,8],"
                        + "Tags:[\"remove_me\"]}"),
                entity("{id:\"minecraft:cow\",CustomName:\"Cow\",UUID:[I;9,10,11,12],"
                        + "Tags:[\"remove_me\",\"other\"]}"),
                entity("{id:\"minecraft:cow\",CustomName:\"Bare\",UUID:[I;13,14,15,16],"
                        + "Tags:[\"remove_me\"]}")));
        FakeServer server = new FakeServer();
        server.responses.put("data get entity " + uuid(1, 2, 3, 4) + " Tags",
                List.of("Piggy has the following entity data: [\"from_server\",\"keep\"]"));
        server.responses.put("data get entity " + uuid(5, 6, 7, 8) + " Tags",
                List.of("No entity was found"));
        server.responses.put("data get entity " + uuid(9, 10, 11, 12) + " Tags",
                List.of("Cow has the following entity data: [\"server\",\"other\"]"));
        server.responses.put("data get entity " + uuid(13, 14, 15, 16) + " Tags",
                List.of("Found no elements matching Tags"));

        Recorder recorder = run(context, "tag @e[tag=remove_me] remove remove_me\n", server);

        assertEquals(List.of(
                "tag @e[tag=remove_me] remove remove_me",
                "data get entity " + uuid(1, 2, 3, 4) + " Tags",
                "data get entity " + uuid(5, 6, 7, 8) + " Tags",
                "data get entity " + uuid(9, 10, 11, 12) + " Tags",
                "data get entity " + uuid(13, 14, 15, 16) + " Tags"), server.executed);
        assertEquals(List.of(), server.mirrored, "服务端已执行的 tag remove 不应再经通用镜像重复发送");
        assertEquals(List.of(), recorder.errors);
        assertTrue(recorder.results.getFirst().success());
        assertEquals(4, recorder.results.getFirst().result());

        assertEquals(3, context.entities().size());
        assertEquals(List.of("from_server", "keep"), tags(entityNamed(context, "Piggy")));
        assertEquals(List.of("server", "other"), tags(entityNamed(context, "Cow")));
        assertFalse(entityNamed(context, "Bare").contains("Tags"));
        assertTrue(context.entities().stream().noneMatch(entity -> customName(entity).equals("Gone")),
                "服务端报告 No entity was found 时，应从游戏上下文删除对应实体");
    }

    @Test
    void tagRemoveIsStillSentWhenTheTagIsMissingLocally() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(entity(
                "{id:\"minecraft:pig\",CustomName:\"Piggy\",UUID:[I;1,2,3,4],Tags:[\"keep\"]}")));
        FakeServer server = new FakeServer();
        server.responses.put("data get entity " + uuid(1, 2, 3, 4) + " Tags",
                List.of("Piggy has the following entity data: [\"keep\"]"));

        Recorder recorder = run(context, "tag @e remove absent\n", server);

        assertEquals(List.of(
                "tag @e remove absent",
                "data get entity " + uuid(1, 2, 3, 4) + " Tags"), server.executed);
        assertEquals(List.of(), server.mirrored);
        assertEquals(List.of(), recorder.errors);
        assertEquals(List.of("keep"), tags(entityNamed(context, "Piggy")));
        assertFalse(recorder.results.getFirst().success());
        assertEquals(0, recorder.results.getFirst().result());
    }

    @Test
    void noMatchingTargetSelectorIsWarningNotCommandError() throws IOException {
        MinecraftContext context = new MinecraftContext();
        Recorder recorder = run(context, """
                scoreboard objectives add points dummy
                tag @e[tag=missing] remove missing
                scoreboard players set @e[tag=missing] points 1
                tellraw @e[tag=missing] {"text":"hi"}
                title @e[tag=missing] title {"text":"hi"}
                execute as @e[tag=missing] run say hi
                """);

        assertEquals(List.of(), recorder.errors);
        assertEquals(List.of(), recorder.says);
        assertEquals(5, recorder.warnings.size());
        for (String warning : recorder.warnings) {
            assertTrue(warning.contains("没有找到匹配目标选择器的实体："), warning);
        }
        assertEquals(6, recorder.results.size());
        assertTrue(recorder.results.getFirst().success());
        for (int i = 1; i < recorder.results.size(); i++) {
            CommandResult result = recorder.results.get(i);
            assertFalse(result.success());
            assertEquals(0, result.result());
            assertNull(result.error(), "无匹配目标不应产生命令错误");
        }
    }
}
