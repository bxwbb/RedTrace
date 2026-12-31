package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.FunctionParseException;
import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtPath;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FunctionSimulatorTest {

    @TempDir
    Path tempDir;

    private static final class Recorder implements SimulationListener {
        final List<String> says = new ArrayList<>();
        final List<FormattedText> formattedSays = new ArrayList<>();
        final List<String> data = new ArrayList<>();
        final List<CommandCall> calls = new ArrayList<>();
        final List<CommandCall> resultCalls = new ArrayList<>();
        final List<CommandResult> results = new ArrayList<>();
        final List<List<ExecuteTrace>> executeTraces = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();

        @Override
        public void beforeCommand(CommandCall call) {
            calls.add(call);
        }

        @Override
        public void afterCommand(CommandCall call, CommandResult result) {
            resultCalls.add(call);
            results.add(result);
            if (result.error() != null) {
                errors.add(result.error());
            }
        }

        @Override
        public void afterCommand(CommandCall call, CommandResult result, List<ExecuteTrace> traces) {
            afterCommand(call, result);
            executeTraces.add(traces);
        }

        @Override
        public void onSay(String message, SourceLocation location) {
            says.add(message);
        }

        @Override
        public void onFormattedSay(FormattedText message, SourceLocation location) {
            formattedSays.add(message);
            String plain = message.plain();
            if (plain.startsWith("[0:0:0#0] ")) plain = plain.substring("[0:0:0#0] ".length());
            // says 保存聊天内容本身；显示用的 [Unknow] 前缀单独在 formattedSays 中验证。
            says.add(plain.startsWith("[Unknow] ") ? plain.substring("[Unknow] ".length()) : plain);
        }

        @Override
        public void onData(String path, NbtTag value, SourceLocation location) {
            data.add(path + "=" + value.toSnbt());
        }

        @Override
        public void onWarning(String message, SourceLocation location) {
            warnings.add(message);
        }
    }

    private record Run(MinecraftContext context, FunctionSimulator simulator, Recorder recorder,
                       CommandResult result) {
    }

    private Run run(String source) throws IOException {
        return run(source, SimulationOptions.defaults());
    }

    private Run run(String source, SimulationOptions options) throws IOException {
        return run(source, options, ServerCommandMirror.NOOP);
    }

    private Run run(String source, SimulationOptions options, ServerCommandMirror mirror)
            throws IOException {
        Path directory = Files.createTempDirectory(tempDir, "run-");
        Path file = directory.resolve("main.mcfunction");
        Files.writeString(file, source, StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of((NbtCompound) SnbtParser.parse(
                "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}")));
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder, options, mirror);
        CommandResult result = simulator.run();
        return new Run(context, simulator, recorder, result);
    }

    private Run runWithContext(MinecraftContext context, String source) throws IOException {
        Path directory = Files.createTempDirectory(tempDir, "run-context-");
        Path file = directory.resolve("main.mcfunction");
        Files.writeString(file, source, StandardCharsets.UTF_8);
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(
                context, file, null, recorder, SimulationOptions.defaults(), ServerCommandMirror.NOOP);
        CommandResult result = simulator.run();
        return new Run(context, simulator, recorder, result);
    }

    private Run runWithPack(MinecraftContext context, Path packRoot, String functionPath,
                            String source) throws IOException {
        Path file = packRoot.resolve(functionPath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, source, StandardCharsets.UTF_8);
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(
                context, file, packRoot, recorder, SimulationOptions.defaults(),
                ServerCommandMirror.NOOP);
        CommandResult result = simulator.run();
        return new Run(context, simulator, recorder, result);
    }

    private static NbtCompound root(Run run, String id) {
        NbtCompound root = run.context().storage().findRoot(id);
        return assertInstanceOf(NbtCompound.class, root);
    }

    private static NbtCompound compound(String snbt) {
        return assertInstanceOf(NbtCompound.class, SnbtParser.parse(snbt));
    }

    private static CommandResult topLevelResult(Run run, String commandPrefix) {
        for (int i = 0; i < run.recorder().resultCalls.size(); i++) {
            CommandCall call = run.recorder().resultCalls.get(i);
            if (call.depth() == 0 && call.command().startsWith(commandPrefix)) {
                return run.recorder().results.get(i);
            }
        }
        throw new AssertionError("没有找到顶层命令结果：" + commandPrefix);
    }

    private static Path writeFunction(Path packRoot, String id, String content) throws IOException {
        String namespace = id.substring(0, id.indexOf(':'));
        String path = id.substring(id.indexOf(':') + 1);
        Path file = packRoot.resolve("data").resolve(namespace).resolve("function")
                .resolve(path + ".mcfunction");
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static void writeTag(Path packRoot, String id, String json) throws IOException {
        String namespace = id.substring(0, id.indexOf(':'));
        String path = id.substring(id.indexOf(':') + 1);
        Path file = packRoot.resolve("data").resolve(namespace).resolve("tags").resolve("function")
                .resolve(path + ".json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, json, StandardCharsets.UTF_8);
    }

    private static void writePredicate(Path packRoot, String id, String json) throws IOException {
        String namespace = id.substring(0, id.indexOf(':'));
        String path = id.substring(id.indexOf(':') + 1);
        Path file = packRoot.resolve("data").resolve(namespace).resolve("predicate")
                .resolve(path + ".json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, json, StandardCharsets.UTF_8);
    }

    private Run runPack(Path packRoot, String id, SimulationOptions options) throws IOException {
        Path main = packRoot.resolve("data").resolve(id.substring(0, id.indexOf(':')))
                .resolve("function").resolve(id.substring(id.indexOf(':') + 1) + ".mcfunction");
        MinecraftContext context = new MinecraftContext();
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, main, null, recorder, options);
        CommandResult result = simulator.run();
        return new Run(context, simulator, recorder, result);
    }

    @Test
    void sayHandlesSpacingCrlfEmptyMessagesBomAndMissingFinalNewline() throws IOException {
        Path directory = Files.createTempDirectory(tempDir, "say-");
        Path file = directory.resolve("say.mcfunction");
        Files.writeString(file, "\uFEFF# 注释\r\nsay  Hello  \r\nsay\r\nsay 你好，世界", StandardCharsets.UTF_8);
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(
                new MinecraftContext(), file, null, recorder, SimulationOptions.defaults());

        CommandResult result = simulator.run();

        assertEquals(List.of("Hello  ", "", "你好，世界"), recorder.says);
        assertTrue(result.success());
        assertFalse(result.hasResult(), "函数正常到达末尾而没有 return 时返回 Void");
        assertEquals(3, simulator.getExecutedCommandCount());
        assertEquals(0, simulator.getFailedCommandCount());
        assertEquals(List.of(2, 3, 4), recorder.calls.stream().map(call -> call.location().line()).toList());
    }

    @Test
    void dataModifyLifecycleWorksAndTypedArraysKeepTheirType() throws IOException {
        Run run = run("""
                data modify storage test:data root set value {n:1,list:[1,2],nested:{a:1},arr:[I;10,20]}
                data modify storage test:data root.n compute add value 4
                data modify storage test:data root.list append value [3,4]
                data modify storage test:data root.list prepend value 0
                data modify storage test:data root.list insert 2 value [8,9]
                data modify storage test:data root.extra merge value {b:2}
                data modify storage test:data root.arr append value 30
                data remove storage test:data root.list[1]
                data get storage test:data root
                """);

        assertEquals("{n:5,list:[0,[8,9],2,[3,4]],nested:{a:1},arr:[I;10,20,30],extra:{b:2}}",
                root(run, "test:data").require("root").toSnbt());
        assertEquals(List.of("root=" + root(run, "test:data").require("root").toSnbt()), run.recorder().data);
        assertEquals(0, run.simulator().getFailedCommandCount());
        assertEquals(9, run.simulator().getExecutedCommandCount());
    }

    @Test
    void dataSnbtAcceptsMessageCommandWordsAsKeys() throws IOException {
        Run run = run("""
                data modify storage test:data item set value {Inventory:[{Slot:-106b,tag:{kalcifer:1}}],say:2,tellraw:3,title:4}
                execute if data storage test:data item run say found
                """);

        assertEquals("{Inventory:[{Slot:-106b,tag:{kalcifer:1}}],say:2,tellraw:3,title:4}",
                root(run, "test:data").require("item").toSnbt());
        assertTrue(run.recorder().says.contains("found"), run.recorder().says.toString());
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertEquals(2, run.simulator().getExecutedCommandCount());
    }

    @Test
    void dataModifyAppendEmptyListToNegativeLastListElement() throws IOException {
        Run run = run("""
                data modify storage test:data stack set value [[1],[]]
                data modify storage test:data stack[-1] append value []
                data get storage test:data stack
                """);

        assertEquals("[[1],[[]]]", root(run, "test:data").require("stack").toSnbt());
        assertEquals(List.of("stack=[[1],[[]]]"), run.recorder().data);
        assertEquals(0, run.simulator().getFailedCommandCount());
        assertEquals(3, run.simulator().getExecutedCommandCount());
    }

    @Test
    void dataGetStorageReturnsVanillaSizesAndScaledResults() throws IOException {
        Run run = run("""
                data modify storage t:d n set value 7
                data modify storage t:d f set value 2.6d
                data modify storage t:d s set value "hello"
                data modify storage t:d zh set value "你好"
                data modify storage t:d emoji set value "😀"
                data modify storage t:d c set value {a:1,b:2}
                data modify storage t:d l set value [1,2,3]
                data modify storage t:d iarr set value [I;1,2,3]
                data modify storage t:d barr set value [B;1b,2b]
                data modify storage t:d larr set value [L;1L,2L,3L,4L]
                execute store result storage t:o n int 1 run data get storage t:d n
                execute store result storage t:o f int 1 run data get storage t:d f
                execute store result storage t:o scaled int 1 run data get storage t:d n 2.5
                execute store result storage t:o floatScaled int 1 run data get storage t:d f 2.0
                execute store result storage t:o s int 1 run data get storage t:d s
                execute store result storage t:o zh int 1 run data get storage t:d zh
                execute store result storage t:o emoji int 1 run data get storage t:d emoji
                execute store result storage t:o c int 1 run data get storage t:d c
                execute store result storage t:o l int 1 run data get storage t:d l
                execute store result storage t:o iarr int 1 run data get storage t:d iarr
                execute store result storage t:o barr int 1 run data get storage t:d barr
                execute store result storage t:o larr int 1 run data get storage t:d larr
                execute store result storage t:o whole int 1 run data get storage t:d
                execute store success storage t:o successString byte 1 run data get storage t:d s
                execute store success storage t:o successList byte 1 run data get storage t:d l
                execute store success storage t:o successCompound byte 1 run data get storage t:d c
                execute store success storage t:o successScaled byte 1 run data get storage t:d n 2.5
                execute store success storage t:o successWhole byte 1 run data get storage t:d
                """);

        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        NbtCompound out = root(run, "t:o");
        assertEquals("7", out.require("n").toSnbt());
        assertEquals("2", out.require("f").toSnbt(), "2.6d 无缩放时应向下取整");
        assertEquals("17", out.require("scaled").toSnbt(), "7 × 2.5 向下取整为 17");
        assertEquals("5", out.require("floatScaled").toSnbt(), "2.6 × 2 向下取整为 5");
        assertEquals("5", out.require("s").toSnbt(), "字符串返回 UTF-16 长度");
        assertEquals("2", out.require("zh").toSnbt());
        assertEquals("2", out.require("emoji").toSnbt(), "emoji 占两个 UTF-16 码元");
        assertEquals("2", out.require("c").toSnbt(), "复合标签返回键数量");
        assertEquals("3", out.require("l").toSnbt(), "列表返回元素数量");
        assertEquals("3", out.require("iarr").toSnbt());
        assertEquals("2", out.require("barr").toSnbt());
        assertEquals("4", out.require("larr").toSnbt());
        assertEquals("1", out.require("whole").toSnbt(), "未指定 path 时 data get 返回 1");
        for (String name : List.of("successString", "successList", "successCompound",
                "successScaled", "successWhole")) {
            assertEquals("1b", out.require(name).toSnbt(),
                    "成功的 data get 的 execute store success 必须写入 1：" + name);
        }
    }

    @Test
    void dataGetRejectsMultipleTagsAndNonNumericScale() throws IOException {
        Run run = run("""
                data modify storage t:d s set value "hello"
                data modify storage t:d l set value [1,2,3]
                data get storage t:d s 2.5
                data get storage t:d l[]
                data get storage t:d l[] 2.5
                execute store result storage t:o stringResult int 1 run data get storage t:d s 2.5
                execute store result storage t:o multiResult int 1 run data get storage t:d l[] 2.5
                execute store success storage t:o stringSuccess byte 1 run data get storage t:d s 2.5
                execute store success storage t:o multiSuccess byte 1 run data get storage t:d l[] 2.5
                """);

        assertEquals(7, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertTrue(run.recorder().errors.get(0).contains("scale 只能用于单个数值标签"),
                run.recorder().errors.get(0));
        assertTrue(run.recorder().errors.get(1).contains("必须恰好选中一个标签"),
                run.recorder().errors.get(1));
        assertTrue(run.recorder().errors.get(2).contains("必须恰好选中一个标签"),
                run.recorder().errors.get(2));
        assertTrue(run.recorder().data.isEmpty(), "失败的 data get 不应输出任何数据行");
        assertEquals("0", root(run, "t:o").require("stringResult").toSnbt(),
                "非数值加 scale 的失败结果应作为 0 写入 execute store result");
        assertEquals("0", root(run, "t:o").require("multiResult").toSnbt(),
                "路径多选的失败结果应作为 0 写入 execute store result");
        assertEquals("0b", root(run, "t:o").require("stringSuccess").toSnbt(),
                "失败的 data get 的 execute store success 必须写入 0");
        assertEquals("0b", root(run, "t:o").require("multiSuccess").toSnbt(),
                "多选失败的 data get 的 execute store success 必须写入 0");
    }

    @Test
    void dataCommandStoreOutputsFollowVanillaTable() throws IOException {
        Run run = run("""
                data modify storage t:d removeMe set value 7
                data modify storage t:d removeMe2 set value 8
                execute store result storage t:o removeResult int 1 run data remove storage t:d removeMe
                execute store success storage t:o removeSuccess byte 1 run data remove storage t:d removeMe2
                execute store result storage t:o mergeResult int 1 run data merge storage t:d {merged:1}
                execute store success storage t:o mergeSuccess byte 1 run data merge storage t:d {merged2:2}
                data modify storage t:d lists set value [[],[],[]]
                execute store result storage t:o appendResult int 1 run data modify storage t:d lists[] append value 1
                execute store success storage t:o appendSuccess byte 1 run data modify storage t:d lists[] append value 2
                execute store result storage t:o prependResult int 1 run data modify storage t:d lists[] prepend value 0
                execute store result storage t:o insertResult int 1 run data modify storage t:d lists[] insert 0 value 9
                data modify storage t:d nums set value [1,2,3]
                execute store result storage t:o setResult int 1 run data modify storage t:d nums[] set value 9
                execute store success storage t:o setSuccess byte 1 run data modify storage t:d nums[] set value 8
                data modify storage t:d compounds set value {a:{x:1},b:{y:1}}
                execute store result storage t:o mergeModifyResult int 1 run data modify storage t:d compounds[] merge value {z:1}
                execute store success storage t:o mergeModifySuccess byte 1 run data modify storage t:d compounds[] merge value {w:1}
                """);

        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        NbtCompound out = root(run, "t:o");
        assertEquals("1", out.require("removeResult").toSnbt(),
                "data remove 成功时 execute store result 应为 1，而不是删除的标签数量");
        assertEquals("1b", out.require("removeSuccess").toSnbt());
        assertEquals("1", out.require("mergeResult").toSnbt());
        assertEquals("1b", out.require("mergeSuccess").toSnbt());
        assertEquals("3", out.require("appendResult").toSnbt());
        assertEquals("1b", out.require("appendSuccess").toSnbt());
        assertEquals("3", out.require("prependResult").toSnbt());
        assertEquals("3", out.require("insertResult").toSnbt());
        assertEquals("3", out.require("setResult").toSnbt());
        assertEquals("1b", out.require("setSuccess").toSnbt());
        assertEquals("2", out.require("mergeModifyResult").toSnbt());
        assertEquals("1b", out.require("mergeModifySuccess").toSnbt());
    }

    @Test
    void dataGetEntitySupportsSelectorsUuidNamesAndScale() throws IOException {
        Path pack = tempDir.resolve("data-get-entity-pack");
        Path main = writeFunction(pack, "demo:main", """
                execute store result storage t:o self int 1 run data get entity @s Health
                execute store result storage t:o offlineName int 1 run data get entity Alice Health
                execute store result storage t:o customName int 1 run data get entity Piggy Health
                execute store result storage t:o quotedName int 1 run data get entity "Piggy" Health
                execute store result storage t:o selector int 1 run data get entity @e[type=pig,limit=1] Health
                execute store result storage t:o uuid int 1 run data get entity 00000005-0000-0006-0000-000700000008 Health 2.5
                execute store result storage t:o whole int 1 run data get entity @e[type=pig,limit=1]
                execute store result storage t:o tags int 1 run data get entity Piggy Tags
                data get entity @e
                data get entity Nobody
                """);
        UUID offline = UUID.nameUUIDFromBytes(
                ("OfflinePlayer:Alice").getBytes(StandardCharsets.UTF_8));
        long most = offline.getMostSignificantBits();
        long least = offline.getLeastSignificantBits();
        String player = "{id:\"minecraft:player\",Health:6.0f,UUID:[I;"
                + (int) (most >>> 32) + "," + (int) most + ","
                + (int) (least >>> 32) + "," + (int) least + "]}";
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity(player),
                entity("{id:\"minecraft:pig\",CustomName:\"Piggy\",Health:7.0f,"
                        + "UUID:[I;5,6,7,8],Tags:[\"a\",\"b\"]}")));
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(
                context, main, pack, recorder, SimulationOptions.defaults());

        simulator.run();

        NbtCompound out = assertInstanceOf(NbtCompound.class, context.storage().findRoot("t:o"));
        assertEquals("6", out.require("self").toSnbt());
        assertEquals("6", out.require("offlineName").toSnbt(), "离线玩家名应能解析到对应 UUID");
        assertEquals("7", out.require("customName").toSnbt());
        assertEquals("7", out.require("quotedName").toSnbt());
        assertEquals("7", out.require("selector").toSnbt());
        assertEquals("17", out.require("uuid").toSnbt());
        assertEquals("1", out.require("whole").toSnbt());
        assertEquals("2", out.require("tags").toSnbt());
        assertEquals(1, simulator.getFailedCommandCount(), recorder.errors.toString());
        assertEquals(1, recorder.errors.size(), recorder.errors.toString());
        assertTrue(recorder.errors.stream().anyMatch(error -> error.contains("恰好一个实体")),
                recorder.errors.toString());
        assertTrue(recorder.warnings.stream().anyMatch(warning ->
                        warning.contains("没有找到实体：Nobody")),
                recorder.warnings.toString());
    }

    @Test
    void dataEntityMissingTargetsAreWarningsAndLaterCommandsStillRun() throws IOException {
        Run run = run("""
                data get entity @e[type=cow]
                data merge entity Ghost {n:1}
                data modify entity @e[type=cow] n set value 1
                data modify entity Ghost n set value 1
                say after-warnings
                """);

        assertEquals(List.of("after-warnings"), run.recorder().says);
        assertEquals(0, run.simulator().getFailedCommandCount(),
                run.recorder().errors.toString());
        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());
        assertEquals(List.of("没有找到实体：@e[type=cow]", "没有找到实体：Ghost",
                "没有找到实体：@e[type=cow]", "没有找到实体：Ghost"),
                run.recorder().warnings);
    }

    @Test
    void dataGetBlockReadsReferencedBlockNbtAndMissingBlockEntityFails() throws IOException {
        Path pack = tempDir.resolve("data-get-block-pack");
        Path main = writeFunction(pack, "demo:main", """
                execute store result storage t:o count int 1 run data get block 0 70 0 Items[0].count
                execute store result storage t:o scaled int 1 run data get block 0 70 0 Items[0].count 2.5
                execute store result storage t:o whole int 1 run data get block 0 70 0
                execute store result storage t:o name int 1 run data get block 0 70 0 CustomName
                data get block 1 70 0
                """);
        MinecraftContext context = new MinecraftContext();
        context.putBlock(new ReferencedBlock("minecraft:overworld", 0, 70, 0, "minecraft:chest",
                null, Map.of(), ReferencedBlock.BlockEntityState.PRESENT,
                entity("{id:\"minecraft:chest\",CustomName:\"Chest\","
                        + "Items:[{Slot:0b,id:\"minecraft:stone\",count:5b}]}")));
        context.putBlock(new ReferencedBlock("minecraft:overworld", 1, 70, 0, "minecraft:stone",
                null, Map.of(), ReferencedBlock.BlockEntityState.ABSENT, null));
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(
                context, main, pack, recorder, SimulationOptions.defaults());

        simulator.run();

        NbtCompound out = assertInstanceOf(NbtCompound.class, context.storage().findRoot("t:o"));
        assertEquals("5", out.require("count").toSnbt());
        assertEquals("12", out.require("scaled").toSnbt());
        assertEquals("1", out.require("whole").toSnbt());
        assertEquals("5", out.require("name").toSnbt());
        assertEquals(1, simulator.getFailedCommandCount(), recorder.errors.toString());
        assertTrue(recorder.errors.getFirst().contains("不是方块实体"),
                recorder.errors.getFirst());
    }

    @Test
    void dataGetBlockFallsBackToServerAndCachesBlockEntityNbt() throws IOException {
        int[] loads = new int[1];
        ServerCommandMirror mirror = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
            }

            @Override
            public Optional<ReferencedBlock> loadBlockEntity(String dimension, int x, int y, int z) {
                loads[0]++;
                if (x != 5 || y != 6 || z != 7) {
                    return Optional.empty();
                }
                return Optional.of(new ReferencedBlock(dimension, x, y, z, null, null, Map.of(),
                        ReferencedBlock.BlockEntityState.PRESENT,
                        entity("{id:\"minecraft:chest\",n:7}")));
            }
        };

        Run run = run("""
                execute store result storage t:o n int 1 run data get block 5 6 7 n
                execute store result storage t:o whole int 1 run data get block 5 6 7
                """, SimulationOptions.defaults(), mirror);

        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertEquals("7", root(run, "t:o").require("n").toSnbt());
        assertEquals("1", root(run, "t:o").require("whole").toSnbt());
        assertEquals(1, loads[0], "同一坐标读取后应缓存方块实体 NBT");
        ReferencedBlock cached = run.context().block("minecraft:overworld", 5, 6, 7);
        assertNotNull(cached);
        assertEquals(ReferencedBlock.BlockEntityState.PRESENT, cached.blockEntityState());
        assertEquals("7", cached.nbt().require("n").toSnbt());
    }

    @Test
    void dataModifySupportsBlockEntityAndStorageTargets() throws IOException {
        Path pack = tempDir.resolve("data-modify-targets");
        Path main = writeFunction(pack, "demo:main", """
                execute if predicate luisb1202:random2.5 run data modify entity @s[tag=afijo_infernal,tag=!b4_h8_enem,tag=!no_estigia] DeathLootTable set value "luisb1202:entities/estigia"
                data modify block 0 70 0 nested set value {a:1}
                data modify block 0 70 0 Items[0].count compute add value 2
                data modify entity @e[type=pig,limit=1] Stats.Kills compute add value 1
                data modify entity @e[type=pig,limit=1] Tags append value "new"
                data modify entity @e[type=pig,limit=1] UUID set value [I;9,9,9,9]
                data modify entity @e[type=pig,limit=1] id set value "minecraft:cow"
                execute store result storage t:o changed int 1 run data modify storage t:d list append value 3
                """);
        writePredicate(pack, "luisb1202:random2.5",
                "{\"condition\":\"minecraft:random_chance\",\"chance\":1.0}");
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4],"
                        + "Tags:[\"afijo_infernal\"]}"),
                entity("{id:\"minecraft:pig\",Pos:[1.0d,0.0d,0.0d],UUID:[I;2,3,4,5],"
                        + "Stats:{Kills:1}}")));
        context.putBlock(new ReferencedBlock("minecraft:overworld", 0, 70, 0, "minecraft:chest",
                null, Map.of(), ReferencedBlock.BlockEntityState.PRESENT,
                entity("{id:\"minecraft:chest\",Items:[{Slot:0b,id:\"minecraft:stone\",count:5b}]}")));
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(
                context, main, pack, recorder, SimulationOptions.defaults());

        simulator.run();

        assertEquals(0, simulator.getFailedCommandCount(), recorder.errors.toString());

        NbtCompound player = context.entities().getFirst();
        assertEquals("\"luisb1202:entities/estigia\"",
                player.require("DeathLootTable").toSnbt());

        ReferencedBlock block = context.block("minecraft:overworld", 0, 70, 0);
        assertNotNull(block);
        NbtCompound blockNbt = block.nbt();
        assertNotNull(blockNbt);
        assertEquals("{a:1}", blockNbt.require("nested").toSnbt());
        assertEquals("7b", io.github.bxwbb.storage.NbtPath.parse("Items[0].count")
                .getOne(blockNbt).toSnbt());

        NbtCompound pig = context.entities().get(1);
        assertEquals("{Kills:2}", pig.require("Stats").toSnbt());
        assertEquals("[\"new\"]", pig.require("Tags").toSnbt());
        assertEquals("[I;2,3,4,5]", pig.require("UUID").toSnbt(),
                "data modify entity 不应改写实体已有的 UUID");
        assertEquals("minecraft:pig", ((NbtString) pig.require("id")).value(),
                "data modify entity 不应改写实体类型 id");

        NbtCompound out = assertInstanceOf(NbtCompound.class,
                context.storage().findRoot("t:o"));
        assertEquals("1", out.require("changed").toSnbt());
        NbtCompound storage = assertInstanceOf(NbtCompound.class,
                context.storage().findRoot("t:d"));
        assertEquals("[3]", storage.require("list").toSnbt());
        assertEquals(0, simulator.getFailedCommandCount(), recorder.errors.toString());
    }

    @Test
    void dataRemoveSupportsBlockEntityAndStorageTargets() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.putBlock(new ReferencedBlock("minecraft:overworld", 0, 70, 0, "minecraft:chest",
                Map.of("facing", "north"), Map.of("minecraft:chest", true),
                ReferencedBlock.BlockEntityState.PRESENT,
                entity("{id:\"minecraft:chest\",CustomName:\"Chest\",nested:{remove:1,keep:2},"
                        + "Items:[{Slot:0b,id:\"minecraft:stone\",count:5b}]}")));
        context.entities(List.of(entity("""
                {id:"minecraft:player",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4],
                 data:{removeMe:1,keep:2},Tags:["a","b"]}
                """)));

        Run run = runWithContext(context, """
                execute store result storage t:o blockResult int 1 run data remove block 0 70 0 nested.remove
                data remove entity @e[type=player,limit=1] data.removeMe
                data remove entity @e[type=player,limit=1] UUID
                data remove entity @e[type=player,limit=1] id
                data remove entity @e[type=player,limit=1] Tags[0]
                execute store success storage t:o entitySuccess byte 1 run data remove entity @e[type=player,limit=1] data.keep
                """);

        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        NbtCompound out = root(run, "t:o");
        assertEquals("1", out.require("blockResult").toSnbt(),
                "data remove 成功时结果固定为 1");
        assertEquals("1b", out.require("entitySuccess").toSnbt());

        ReferencedBlock block = context.block("minecraft:overworld", 0, 70, 0);
        assertNotNull(block);
        assertEquals(ReferencedBlock.BlockEntityState.PRESENT, block.blockEntityState());
        assertTrue(block.typeChecks().isEmpty(), "data remove block 应清除方块谓词缓存");
        assertEquals(Map.of("facing", "north"), block.states());
        NbtCompound blockNbt = block.nbt();
        assertNotNull(blockNbt);
        assertEquals("{keep:2}", blockNbt.require("nested").toSnbt());
        assertEquals("\"Chest\"", blockNbt.require("CustomName").toSnbt(),
                "删除嵌套路径不应影响其他方块实体 NBT");

        NbtCompound player = context.entities().getFirst();
        assertEquals("{}", player.require("data").toSnbt(),
                "删除 data.removeMe 后应保留的 data.keep 随后被显式删除");
        assertEquals("[I;1,2,3,4]", player.require("UUID").toSnbt(),
                "data remove entity 不应删除实体已有的 UUID");
        assertEquals("\"minecraft:player\"", player.require("id").toSnbt(),
                "data remove entity 不应删除实体类型 id");
        assertEquals("[\"b\"]", player.require("Tags").toSnbt());
    }

    @Test
    void dataRemoveMissingPathsAndInvalidBlockTargetsFailButLaterLinesRun() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.putBlock(new ReferencedBlock("minecraft:overworld", 0, 70, 0, "minecraft:chest",
                null, Map.of(), ReferencedBlock.BlockEntityState.PRESENT,
                entity("{id:\"minecraft:chest\",n:1}")));
        context.putBlock(new ReferencedBlock("minecraft:overworld", 1, 70, 0, "minecraft:stone",
                null, Map.of(), ReferencedBlock.BlockEntityState.ABSENT, null));
        context.entities(List.of(entity("""
                {id:"minecraft:player",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4],data:{keep:2}}
                """)));

        Run run = runWithContext(context, """
                data modify storage t:d present set value 1
                data remove block 0 70 0 missing
                data remove block 1 70 0 n
                data remove entity @e[type=player,limit=1] missing
                data remove storage t:d missing
                execute store result storage t:o result int 1 run data remove storage t:d present
                say still-runs
                """);

        assertEquals(4, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertTrue(run.recorder().errors.get(0).contains("无法删除方块"),
                run.recorder().errors.get(0));
        assertTrue(run.recorder().errors.get(1).contains("不是方块实体"),
                run.recorder().errors.get(1));
        assertTrue(run.recorder().errors.get(2).contains("无法删除 entity"),
                run.recorder().errors.get(2));
        assertTrue(run.recorder().errors.get(3).contains("无法删除 storage"),
                run.recorder().errors.get(3));
        assertEquals("1", root(run, "t:o").require("result").toSnbt());
        assertEquals(List.of("still-runs"), run.recorder().says);
    }

    @Test
    void teleportBetweenEntitiesCopiesPositionAndRotation() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:player\",Pos:[0.0d,64.0d,0.0d],Rotation:[10.0f,20.0f],"
                        + "UUID:[I;1,2,3,4],data:{keep:1}}"),
                entity("{id:\"minecraft:cow\",Pos:[5.0d,70.0d,-3.0d],Rotation:[90.0f,-45.0f],"
                        + "UUID:[I;2,3,4,5]}"),
                entity("{id:\"minecraft:pig\",Pos:[1.0d,64.0d,1.0d],Rotation:[5.0f,6.0f],"
                        + "UUID:[I;3,4,5,6],Tags:[\"moved\"]}"),
                entity("{id:\"minecraft:pig\",Pos:[2.0d,64.0d,2.0d],Rotation:[7.0f,8.0f],"
                        + "UUID:[I;4,5,6,7]}")));

        Run run = runWithContext(context, """
                tp @s @e[type=cow,limit=1]
                teleport @e[type=pig,limit=1] @e[type=cow,limit=1]
                """);

        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        List<NbtCompound> entities = context.entities();
        assertEntityTransform(entities.get(0), 5, 70, -3, 90, -45);
        assertEntityTransform(entities.get(1), 5, 70, -3, 90, -45);
        assertEntityTransform(entities.get(2), 5, 70, -3, 90, -45);
        assertEntityTransform(entities.get(3), 2, 64, 2, 7, 8);
        assertEquals("{keep:1}", entities.get(0).require("data").toSnbt());
        assertEquals("\"minecraft:pig\"", entities.get(2).require("id").toSnbt());
        assertEquals("[I;3,4,5,6]", entities.get(2).require("UUID").toSnbt());
        assertEquals("[\"moved\"]", entities.get(2).require("Tags").toSnbt());
    }

    @Test
    void teleportLocationFormsUseSourceRotationOnlyForExecutorForm() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:player\",Pos:[0.0d,64.0d,0.0d],Rotation:[10.0f,20.0f],"
                        + "UUID:[I;1,2,3,4]}"),
                entity("{id:\"minecraft:cow\",Pos:[5.0d,70.0d,-3.0d],Rotation:[90.0f,-45.0f],"
                        + "UUID:[I;2,3,4,5]}"),
                entity("{id:\"minecraft:pig\",Pos:[1.0d,64.0d,1.0d],Rotation:[5.0f,6.0f],"
                        + "UUID:[I;3,4,5,6]}"),
                entity("{id:\"minecraft:pig\",Pos:[2.0d,64.0d,2.0d],Rotation:[7.0f,8.0f],"
                        + "UUID:[I;4,5,6,7]}")));

        Run run = runWithContext(context, """
                execute at @e[type=cow,limit=1] run teleport ~ ~1 ~
                tp @e[type=pig] 3 65 4
                """);

        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        List<NbtCompound> entities = context.entities();
        assertEntityTransform(entities.get(0), 5, 71, -3, 90, -45);
        assertEntityTransform(entities.get(2), 3, 65, 4, 5, 6);
        assertEntityTransform(entities.get(3), 3, 65, 4, 7, 8);
    }

    @Test
    void teleportRotationFacingLocationAndEntityAnchor() throws IOException {
        Run explicit = runWithContext(teleportFacingContext(),
                "teleport @e[type=pig,limit=1] 20 65 -4 450 -100\n");
        assertEquals(0, explicit.simulator().getFailedCommandCount(),
                explicit.recorder().errors.toString());
        assertEntityTransform(explicit.context().entities().get(1), 20, 65, -4, 90, -100);

        Run facingLocation = runWithContext(teleportFacingContext(),
                "tp @e[type=pig,limit=1] 0 64 0 facing 0 64 10\n");
        assertEquals(0, facingLocation.simulator().getFailedCommandCount(),
                facingLocation.recorder().errors.toString());
        assertEntityTransform(facingLocation.context().entities().get(1), 0, 64, 0, 0, 0);

        Run facingFeet = runWithContext(teleportFacingContext(),
                "teleport @e[type=pig,limit=1] 0 64 0 facing entity @p\n");
        assertEquals(0, facingFeet.simulator().getFailedCommandCount(),
                facingFeet.recorder().errors.toString());
        assertEntityTransform(facingFeet.context().entities().get(1), 0, 64, 0, -90, 0);

        Run explicitFeet = runWithContext(teleportFacingContext(),
                "tp @e[type=pig,limit=1] 0 64 0 facing entity @p feet\n");
        assertEquals(0, explicitFeet.simulator().getFailedCommandCount(),
                explicitFeet.recorder().errors.toString());
        assertEntityTransform(explicitFeet.context().entities().get(1), 0, 64, 0, -90, 0);

        Run facingEyes = runWithContext(teleportFacingContext(),
                "tp @e[type=pig,limit=1] 0 64 0 facing entity @p eyes\n");
        assertEquals(0, facingEyes.simulator().getFailedCommandCount(),
                facingEyes.recorder().errors.toString());
        double eyePitch = -Math.toDegrees(Math.atan2(1.62, 10.0));
        assertEntityTransform(facingEyes.context().entities().get(1),
                0, 64, 0, -90, eyePitch);
    }

    @Test
    void teleportResultIsTargetCountAndKeepsOtherNbt() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:player\",Pos:[0.0d,64.0d,0.0d],Rotation:[10.0f,20.0f],"
                        + "UUID:[I;1,2,3,4]}"),
                entity("{id:\"minecraft:pig\",Pos:[1.0d,64.0d,1.0d],Rotation:[5.0f,6.0f],"
                        + "UUID:[I;3,4,5,6],Tags:[\"kept\"]}"),
                entity("{id:\"minecraft:pig\",Pos:[2.0d,64.0d,2.0d],Rotation:[7.0f,8.0f],"
                        + "UUID:[I;4,5,6,7]}")));

        Run run = runWithContext(context, """
                execute store result storage t:o count int 1 run tp @e[type=pig] 1 2 3
                execute store success storage t:o success byte 1 run teleport @e[type=pig] 1 2 3
                """);

        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertEquals("2", root(run, "t:o").require("count").toSnbt(),
                "teleport 的 result 应是实际传送的实体数量");
        assertEquals("1b", root(run, "t:o").require("success").toSnbt());
        List<NbtCompound> entities = context.entities();
        assertEntityTransform(entities.get(1), 1, 2, 3, 5, 6);
        assertEntityTransform(entities.get(2), 1, 2, 3, 7, 8);
        assertEquals("\"minecraft:pig\"", entities.get(1).require("id").toSnbt());
        assertEquals("[I;3,4,5,6]", entities.get(1).require("UUID").toSnbt());
        assertEquals("[\"kept\"]", entities.get(1).require("Tags").toSnbt());
    }

    @Test
    void teleportRejectsAmbiguousDestinationAndMissingExecutor() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:player\",Pos:[0.0d,64.0d,0.0d],Rotation:[10.0f,20.0f],"
                        + "UUID:[I;1,2,3,4]}"),
                entity("{id:\"minecraft:cow\",Pos:[1.0d,64.0d,0.0d],UUID:[I;2,3,4,5]}"),
                entity("{id:\"minecraft:cow\",Pos:[2.0d,64.0d,0.0d],UUID:[I;3,4,5,6]}")));

        Run ambiguous = runWithContext(context, """
                tp @s @e[type=cow]
                say after
                """);
        assertEquals(1, ambiguous.simulator().getFailedCommandCount(),
                ambiguous.recorder().errors.toString());
        assertTrue(ambiguous.recorder().errors.getFirst().contains("需要恰好一个实体"),
                ambiguous.recorder().errors.getFirst());
        assertEquals(List.of("after"), ambiguous.recorder().says);
        assertEntityTransform(context.entities().getFirst(), 0, 64, 0, 10, 20);

        MinecraftContext noExecutor = new MinecraftContext();
        noExecutor.entities(List.of(entity(
                "{id:\"minecraft:cow\",Pos:[0.0d,64.0d,0.0d],UUID:[I;2,3,4,5]}")));
        Run missing = runWithContext(noExecutor, "teleport ~ ~ ~\n");
        assertEquals(1, missing.simulator().getFailedCommandCount());
        assertTrue(missing.recorder().errors.getFirst().contains("需要执行实体"),
                missing.recorder().errors.getFirst());

        Run unmatched = runWithContext(teleportFacingContext(),
                "tp @e[type=ghost] 1 2 3\nsay after\n");
        assertEquals(0, unmatched.simulator().getFailedCommandCount(),
                unmatched.recorder().errors.toString());
        assertTrue(unmatched.recorder().warnings.stream()
                        .anyMatch(warning -> warning.contains("没有找到匹配目标选择器的实体")),
                unmatched.recorder().warnings.toString());
        assertEquals(List.of("after"), unmatched.recorder().says);
    }

    @Test
    void teleportMirrorsExplicitSourcePositionAndRotation() throws IOException {
        Path directory = Files.createTempDirectory(tempDir, "tp-mirror-");
        Path file = directory.resolve("main.mcfunction");
        Files.writeString(file, "teleport ~ ~1 ~\n", StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(entity(
                "{id:\"minecraft:player\",Pos:[0.0d,64.0d,0.0d],Rotation:[10.0f,20.0f],"
                        + "UUID:[I;1,2,3,4]}")));
        List<String> mirrored = new ArrayList<>();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, new Recorder(),
                SimulationOptions.defaults(), mirrored::add);

        simulator.run();

        assertEquals(0, simulator.getFailedCommandCount(), mirrored.toString());
        assertEquals(1, mirrored.size(), mirrored.toString());
        assertTrue(mirrored.getFirst().startsWith("execute as "), mirrored.getFirst());
        assertTrue(mirrored.getFirst().contains(
                        " positioned 0 64 0 rotated 10 20 run teleport ~ ~1 ~"),
                mirrored.getFirst());
        assertEntityTransform(context.entities().getFirst(), 0, 65, 0, 10, 20);
    }

    @Test
    void executeStoreEntityWritesScaledResultAndPreservesIdentity() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(entity("""
                {id:"minecraft:player",Pos:[0.0d,64.0d,0.0d],Rotation:[10.0f,20.0f],
                 UUID:[I;1,2,3,4],data:{frontier:[{x:0,y:0,z:0}],keep:7}}
                """)));

        Run run = runWithContext(context, """
                execute store result entity @s data.frontier[-1].x int 1 run data get entity @s Pos[0]
                execute store result entity @s data.frontier[-1].y int 1 run data get entity @s Pos[1]
                execute store result entity @s data.frontier[-1].z int 1 run data get entity @s Pos[2]
                execute store result entity @s data.frontier[-1].x int 2 run data get entity @s Pos[1]
                execute store success entity @s data.frontier[-1].y int 1 run data get entity @s Pos[2]
                """);

        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        NbtCompound player = context.entities().getFirst();
        assertEquals("128", NbtPath.parse("data.frontier[-1].x").getOne(player).toSnbt());
        assertEquals("1", NbtPath.parse("data.frontier[-1].y").getOne(player).toSnbt());
        assertEquals("0", NbtPath.parse("data.frontier[-1].z").getOne(player).toSnbt());
        assertEquals("7", NbtPath.parse("data.keep").getOne(player).toSnbt());
        assertEquals("\"minecraft:player\"", player.require("id").toSnbt());
        assertEquals("[I;1,2,3,4]", player.require("UUID").toSnbt());
    }

    @Test
    void dataMergeSupportsBlockEntityAndStorageTargets() throws IOException {
        Path pack = tempDir.resolve("data-merge-targets");
        Path main = writeFunction(pack, "demo:main", """
                data merge storage t:d {a:{x:1},list:[1,2],flag:true}
                data merge storage t:d {a:{y:2},list:[3],flag:false,extra:"new"}
                execute store result storage t:o blockResult int 1 run data merge block 0 70 0 {CustomName:"Merged",nested:{b:2},Items:[{Slot:0b,id:"minecraft:dirt",count:3b}],extra:7}
                execute store result storage t:o entityResult int 1 run data merge entity @e[type=pig,limit=1] {CustomName:"MergedPig",Health:9.0f,Tags:["new"],nested:{b:2},extra:8,UUID:[I;9,9,9,9],id:"minecraft:cow"}
                """);
        MinecraftContext context = new MinecraftContext();
        context.putBlock(new ReferencedBlock("minecraft:overworld", 0, 70, 0, "minecraft:chest",
                null, Map.of(), ReferencedBlock.BlockEntityState.PRESENT,
                entity("{id:\"minecraft:chest\",CustomName:\"Original\",nested:{a:1},"
                        + "Items:[{Slot:0b,id:\"minecraft:stone\",count:2b}]}")));
        context.entities(List.of(entity("{id:\"minecraft:pig\",CustomName:\"OriginalPig\","
                + "Health:5.0f,Tags:[\"old\"],UUID:[I;2,3,4,5],nested:{a:1}}")));
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(
                context, main, pack, recorder, SimulationOptions.defaults());

        simulator.run();

        NbtCompound storage = assertInstanceOf(NbtCompound.class,
                context.storage().findRoot("t:d"));
        assertEquals("{x:1,y:2}", storage.require("a").toSnbt());
        assertEquals("[3]", storage.require("list").toSnbt());
        assertEquals("0b", storage.require("flag").toSnbt());
        assertEquals("\"new\"", storage.require("extra").toSnbt());

        NbtCompound out = assertInstanceOf(NbtCompound.class,
                context.storage().findRoot("t:o"));
        assertEquals("1", out.require("blockResult").toSnbt());
        assertEquals("1", out.require("entityResult").toSnbt());

        ReferencedBlock block = context.block("minecraft:overworld", 0, 70, 0);
        assertNotNull(block);
        NbtCompound blockNbt = block.nbt();
        assertNotNull(blockNbt);
        assertEquals("minecraft:chest", block.type());
        assertEquals("\"Merged\"", blockNbt.require("CustomName").toSnbt());
        assertEquals("{a:1,b:2}", blockNbt.require("nested").toSnbt());
        assertEquals("7", blockNbt.require("extra").toSnbt());
        assertEquals("[{Slot:0b,id:\"minecraft:dirt\",count:3b}]",
                blockNbt.require("Items").toSnbt());

        NbtCompound pig = context.entities().getFirst();
        assertEquals("\"MergedPig\"", pig.require("CustomName").toSnbt());
        assertEquals("9.0f", pig.require("Health").toSnbt());
        assertEquals("[\"new\"]", pig.require("Tags").toSnbt());
        assertEquals("{a:1,b:2}", pig.require("nested").toSnbt());
        assertEquals("8", pig.require("extra").toSnbt());
        assertEquals("minecraft:pig", ((NbtString) pig.require("id")).value(),
                "data merge entity 不应改写实体类型 id");
        assertEquals("[I;2,3,4,5]", pig.require("UUID").toSnbt(),
                "data merge entity 不应改写已有 UUID");
        assertEquals(0, simulator.getFailedCommandCount(), recorder.errors.toString());
    }

    @Test
    void dataMergeBlockFallsBackToServerAndCachesMergedNbt() throws IOException {
        int[] loads = new int[1];
        ServerCommandMirror mirror = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
            }

            @Override
            public Optional<ReferencedBlock> loadBlockEntity(String dimension, int x, int y, int z) {
                loads[0]++;
                if (x != 5 || y != 6 || z != 7) {
                    return Optional.empty();
                }
                return Optional.of(new ReferencedBlock(dimension, x, y, z, null, null, Map.of(),
                        ReferencedBlock.BlockEntityState.PRESENT,
                        entity("{id:\"minecraft:chest\",n:7,nested:{a:1}}")));
            }
        };

        Run run = run("""
                execute store result storage t:o result int 1 run data merge block 5 6 7 {n:9,nested:{b:2},extra:true}
                data get block 5 6 7
                """, SimulationOptions.defaults(), mirror);

        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertEquals("1", root(run, "t:o").require("result").toSnbt());
        ReferencedBlock cached = run.context().block("minecraft:overworld", 5, 6, 7);
        assertNotNull(cached);
        assertEquals(ReferencedBlock.BlockEntityState.PRESENT, cached.blockEntityState());
        assertEquals("9", cached.nbt().require("n").toSnbt());
        assertEquals("{a:1,b:2}", cached.nbt().require("nested").toSnbt());
        assertEquals("1b", cached.nbt().require("extra").toSnbt());
        assertEquals(1, loads[0], "合并后应缓存方块实体 NBT，后续读取不应再次查询服务端");
    }

    @Test
    void dataMergeRejectsInvalidNbtAndMissingTargets() throws IOException {
        Path pack = tempDir.resolve("data-merge-errors");
        Path main = writeFunction(pack, "demo:main", """
                data merge storage t:d [1,2]
                data merge block 0 70 0 {n:1}
                data merge entity Nobody {n:1}
                data merge entity @e {n:1}
                data merge block 1 70 0 {n:1}
                """);
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}"),
                entity("{id:\"minecraft:player\",Pos:[1.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}")));
        context.putBlock(new ReferencedBlock("minecraft:overworld", 1, 70, 0,
                "minecraft:stone", null, Map.of(), ReferencedBlock.BlockEntityState.ABSENT, null));
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(
                context, main, pack, recorder, SimulationOptions.defaults());

        simulator.run();

        assertEquals(4, simulator.getFailedCommandCount(), recorder.errors.toString());
        assertEquals(4, recorder.errors.size());
        assertTrue(recorder.errors.stream().anyMatch(error -> error.contains("需要复合标签")),
                recorder.errors.toString());
        assertTrue(recorder.errors.stream().anyMatch(error -> error.contains("无法读取方块 0 70 0")),
                recorder.errors.toString());
        assertTrue(recorder.warnings.stream().anyMatch(warning ->
                        warning.contains("没有找到实体：Nobody")),
                recorder.warnings.toString());
        assertTrue(recorder.errors.stream().anyMatch(
                        error -> error.contains("data merge entity 需要恰好一个实体")),
                recorder.errors.toString());
        assertTrue(recorder.errors.stream().anyMatch(error -> error.contains("不是方块实体")),
                recorder.errors.toString());
    }

    @Test
    void fromStorageCopiesDeeplyAcrossStorages() throws IOException {
        Run run = run("""
                data modify storage a:one whole set value {items:[1,2],nested:{v:1}}
                data modify storage b:two copy set from storage a:one whole
                data modify storage b:two copy.items append value 3
                data modify storage b:two copy.nested.v compute add value 4
                data get storage a:one whole
                data get storage b:two copy
                """);

        assertEquals("{items:[1,2],nested:{v:1}}", root(run, "a:one").require("whole").toSnbt());
        assertEquals("{items:[1,2,3],nested:{v:5}}", root(run, "b:two").require("copy").toSnbt());
        assertEquals(List.of(
                "whole={items:[1,2],nested:{v:1}}",
                "copy={items:[1,2,3],nested:{v:5}}"), run.recorder().data);
        assertEquals(0, run.simulator().getFailedCommandCount());
    }

    @Test
    void dataModifyFromBlockEntityAndStorageSources() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                compound("{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}"),
                compound("{id:\"minecraft:pig\",UUID:[I;5,6,7,8],CustomName:\"Piggy\","
                        + "Health:7.0f,Nested:{Value:3}}")));
        context.putBlock(new ReferencedBlock("minecraft:overworld", 0, 70, 0, "minecraft:chest",
                null, Map.of(), ReferencedBlock.BlockEntityState.PRESENT,
                compound("{id:\"minecraft:chest\",CustomName:\"Chest\",txt:\"hello\","
                        + "nested:{value:3},Items:[{Slot:0b,id:\"minecraft:stone\",count:5b}]}")));
        Run run = runWithContext(context, """
                data modify storage t:s root set value {nested:{value:3}}
                data modify storage t:d wholeBlock set from block 0 70 0
                data modify storage t:d pathBlock set from block 0 70 0 nested.value
                data modify storage t:d wholeEntity set from entity @e[type=pig,limit=1]
                data modify storage t:d pathEntity set from entity @e[type=pig,limit=1] Health
                data modify storage t:d pathEntityByName set from entity Piggy Nested.Value
                data modify storage t:d wholeStorage set from storage t:s root
                data modify storage t:d pathStorage set from storage t:s root.nested.value
                data modify storage t:d missingStorage set from storage t:none
                data modify storage t:d overwritten set value 1
                data modify storage t:d overwritten set from storage t:none
                """);

        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        NbtCompound out = root(run, "t:d");
        NbtCompound wholeBlock = assertInstanceOf(NbtCompound.class, out.require("wholeBlock"));
        assertEquals("Chest", ((NbtString) wholeBlock.require("CustomName")).value());
        assertEquals("hello", ((NbtString) wholeBlock.require("txt")).value());
        assertEquals("3", out.require("pathBlock").toSnbt());
        NbtCompound wholeEntity = assertInstanceOf(NbtCompound.class, out.require("wholeEntity"));
        assertEquals("Piggy", ((NbtString) wholeEntity.require("CustomName")).value());
        assertEquals("7.0f", out.require("pathEntity").toSnbt());
        assertEquals("3", out.require("pathEntityByName").toSnbt());
        assertEquals("3", io.github.bxwbb.storage.NbtPath.parse("nested.value")
                .getOne(assertInstanceOf(NbtCompound.class, out.require("wholeStorage"))).toSnbt());
        assertEquals("3", out.require("pathStorage").toSnbt());
        assertEquals("{}", out.require("missingStorage").toSnbt(),
                "缺失的 storage 按空复合标签作为来源");
        assertEquals("{}", out.require("overwritten").toSnbt(),
                "from storage 会用空复合标签覆盖已有目标");
    }

    @Test
    void dataModifyStringSourcesSliceByUtf16AndConvertNumbersWithSnbtSuffixes() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                compound("{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}"),
                compound("{id:\"minecraft:pig\",UUID:[I;5,6,7,8],CustomName:\"Piggy\"}")));
        context.putBlock(new ReferencedBlock("minecraft:overworld", 0, 70, 0, "minecraft:chest",
                null, Map.of(), ReferencedBlock.BlockEntityState.PRESENT,
                compound("{id:\"minecraft:chest\",txt:\"hello\"}")));
        Run run = runWithContext(context, """
                data modify storage t:s text set value "abcdef"
                data modify storage t:s emoji set value "a\uD83D\uDE00bc"
                data modify storage t:s num set value 12345
                data modify storage t:s byte set value 5b
                data modify storage t:s short set value 6s
                data modify storage t:s long set value 8L
                data modify storage t:s float set value 2.5f
                data modify storage t:s double set value 3.25d
                data modify storage t:s comp set value {a:1}
                data modify storage t:s nested set value {value:"xyz"}
                data modify storage t:d whole set string storage t:s text
                data modify storage t:d range set string storage t:s text 2 4
                data modify storage t:d negative set string storage t:s text -3
                data modify storage t:d negativeRange set string storage t:s text -3 -1
                data modify storage t:d mixed set string storage t:s text 2 -1
                data modify storage t:d emojiSlice set string storage t:s emoji 1 3
                data modify storage t:d intText set string storage t:s num
                data modify storage t:d byteText set string storage t:s byte
                data modify storage t:d shortText set string storage t:s short
                data modify storage t:d longText set string storage t:s long
                data modify storage t:d floatText set string storage t:s float
                data modify storage t:d doubleText set string storage t:s double
                data modify storage t:d entityName set string entity @e[type=pig,limit=1] CustomName
                data modify storage t:d blockText set string block 0 70 0 txt 1 5
                data modify storage t:d nestedText set string storage t:s nested.value 1 3
                execute store result storage t:o start int 1 run data modify storage t:d failStart set string storage t:s text 7
                execute store success storage t:o startOk byte 1 run data modify storage t:d failStart set string storage t:s text 7
                execute store result storage t:o end int 1 run data modify storage t:d failEnd set string storage t:s text 0 99
                execute store result storage t:o order int 1 run data modify storage t:d failOrder set string storage t:s text 4 2
                execute store result storage t:o comp int 1 run data modify storage t:d failComp set string storage t:s comp
                execute store result storage t:o missing int 1 run data modify storage t:d failMissing set string storage t:s nope
                execute store result storage t:o ghost int 1 run data modify storage t:d failGhost set from entity Ghost
                execute store success storage t:o ghostOk byte 1 run data modify storage t:d failGhost set from entity Ghost
                """);

        NbtCompound out = root(run, "t:d");
        for (Map.Entry<String, String> entry : Map.ofEntries(
                Map.entry("whole", "abcdef"),
                Map.entry("range", "cd"),
                Map.entry("negative", "def"),
                Map.entry("negativeRange", "de"),
                Map.entry("mixed", "cde"),
                Map.entry("emojiSlice", "\uD83D\uDE00"),
                Map.entry("intText", "12345"),
                Map.entry("byteText", "5b"),
                Map.entry("shortText", "6s"),
                Map.entry("longText", "8L"),
                Map.entry("floatText", "2.5f"),
                Map.entry("doubleText", "3.25d"),
                Map.entry("entityName", "Piggy"),
                Map.entry("blockText", "ello"),
                Map.entry("nestedText", "yz")).entrySet()) {
            assertEquals(entry.getValue(),
                    assertInstanceOf(NbtString.class, out.require(entry.getKey())).value(),
                    entry.getKey());
        }
        for (String key : List.of("failStart", "failEnd", "failOrder", "failComp",
                "failMissing", "failGhost")) {
            assertNull(out.get(key), key + " 失败时不应写入目标");
        }
        NbtCompound stored = root(run, "t:o");
        for (String key : List.of("start", "end", "order", "comp", "missing", "ghost")) {
            assertEquals("0", stored.require(key).toSnbt(), key);
        }
        assertEquals("0b", stored.require("startOk").toSnbt());
        assertEquals("0b", stored.require("ghostOk").toSnbt());
        assertEquals(6, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertEquals(2, run.recorder().warnings.stream()
                        .filter(w -> w.contains("没有找到实体：Ghost")).count(),
                run.recorder().warnings.toString());
    }

    @Test
    void returnRunEntitySourceWarningEndsFunctionAsFailure() throws IOException {
        Run run = run("""
                return run data modify storage t:d missing set from entity Ghost
                say never
                """);

        assertFalse(run.result().success());
        assertEquals(0, run.result().result());
        assertNull(run.result().error(), "实体未找到是失败 0，不是命令错误");
        assertTrue(run.recorder().says.isEmpty());
        assertTrue(run.recorder().warnings.stream().anyMatch(w -> w.contains("没有找到实体：Ghost")),
                run.recorder().warnings.toString());
        assertEquals(1, run.recorder().calls.size());
    }

    @Test
    void dataModifyComputeSourcesSupportDefaultBlockEntityTargets() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                compound("{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}"),
                compound("{id:\"minecraft:pig\",UUID:[I;5,6,7,8]}")));
        Run run = runWithContext(context, """
                data modify storage t:s n set value 42
                data modify storage t:d a set compute default integer {"type":"constant","value":5}
                data modify storage t:d b set compute default float {"type":"constant","value":2.5f}
                data modify storage t:d c set compute block 0 70 0 integer {"type":"constant","value":6}
                data modify storage t:d e set compute entity @e[type=pig,limit=1] float {"type":"constant","value":3.5f}
                data modify storage t:d f set compute default integer {"type":"storage","storage":"t:s","path":"n"}
                execute store result storage t:o cResult int 1 run data modify storage t:d c set compute block 0 70 0 integer {"type":"constant","value":7}
                execute store result storage t:o eResult int 1 run data modify storage t:d e set compute entity @e[type=pig,limit=1] float {"type":"constant","value":4.5f}
                execute store result storage t:o ghost int 1 run data modify storage t:d missing set compute entity Ghost integer {"type":"constant","value":5}
                """);

        NbtCompound out = root(run, "t:d");
        assertEquals("5", out.require("a").toSnbt());
        assertEquals("2.5f", out.require("b").toSnbt());
        assertEquals("7", out.require("c").toSnbt());
        assertEquals("4.5f", out.require("e").toSnbt());
        assertEquals("42", out.require("f").toSnbt());
        assertNull(out.get("missing"));
        NbtCompound stored = root(run, "t:o");
        assertEquals("1", stored.require("cResult").toSnbt());
        assertEquals("1", stored.require("eResult").toSnbt());
        assertEquals("0", stored.require("ghost").toSnbt());
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertTrue(run.recorder().warnings.stream().anyMatch(w -> w.contains("没有找到实体：Ghost")),
                run.recorder().warnings.toString());
    }

    @Test
    void dataModifyCountsOnlyChangedTargetsAndWritesZeroStoresOnFailure() throws IOException {
        Run run = run("""
                data modify storage t:d nums set value [1,2,3]
                execute store result storage t:o setSame int 1 run data modify storage t:d nums set value [1,2,3]
                execute store success storage t:o setSameOk byte 1 run data modify storage t:d nums set value [1,2,3]
                data modify storage t:d same set value 5
                execute store result storage t:o scalarSame int 1 run data modify storage t:d same set value 5
                execute store result storage t:o setAll int 1 run data modify storage t:d nums[] set value 9
                data modify storage t:d comp set value {a:1,b:2}
                execute store result storage t:o mergeSame int 1 run data modify storage t:d comp merge value {a:1}
                execute store result storage t:o mergeChange int 1 run data modify storage t:d comp merge value {c:3}
                data modify storage t:d lists set value [[1],[2],[3]]
                execute store result storage t:o appendAll int 1 run data modify storage t:d lists[] append value 7
                execute store result storage t:o prependAll int 1 run data modify storage t:d lists[] prepend value 0
                execute store result storage t:o insertAll int 1 run data modify storage t:d lists[] insert 0 value 6
                execute store result storage t:d same int 1 run data get storage t:d same
                """);

        NbtCompound out = root(run, "t:o");
        assertEquals("0", out.require("setSame").toSnbt());
        assertEquals("0b", out.require("setSameOk").toSnbt());
        assertEquals("0", out.require("scalarSame").toSnbt());
        assertEquals("3", out.require("setAll").toSnbt());
        assertEquals("0", out.require("mergeSame").toSnbt());
        assertEquals("1", out.require("mergeChange").toSnbt());
        assertEquals("3", out.require("appendAll").toSnbt());
        assertEquals("3", out.require("prependAll").toSnbt());
        assertEquals("3", out.require("insertAll").toSnbt());
        assertEquals("[[6,0,1,7],[6,0,2,7],[6,0,3,7]]",
                root(run, "t:d").require("lists").toSnbt());
        assertEquals("5", root(run, "t:d").require("same").toSnbt(),
                "execute store storage 写入相同值仍应成功");
        assertEquals(4, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
    }

    @Test
    void failedCommandsAreReportedButLaterLinesStillRun() throws IOException {
        Run run = run("""
                data get storage missing:x p
                data remove storage missing:x p
                data modify storage t:d n set value 1
                data modify storage t:d n compute mul value 0
                data modify storage t:d n compute div value 0
                data modify storage t:d n compute add value 5
                say still-runs
                """);

        assertEquals(3, run.simulator().getFailedCommandCount());
        assertEquals(7, run.simulator().getExecutedCommandCount());
        assertEquals(3, run.recorder().errors.size());
        assertTrue(run.recorder().errors.get(0).contains("不存在"));
        assertTrue(run.recorder().errors.get(2).contains("compute"));
        assertEquals(List.of("still-runs"), run.recorder().says);
        assertEquals(new io.github.bxwbb.storage.NbtInt(5),
                io.github.bxwbb.storage.NbtPath.parse("n").getOne(root(run, "t:d")));
        assertTrue(run.result().success());
    }

    @Test
    void computeSupportsAllDocumentedNumericTargetTypesAndOperators() throws IOException {
        Run run = run("""
                data modify storage t:d data set value {b:1b,s:2s,i:3,l:4L,f:1.5f,d:2.5d}
                data modify storage t:d data.b compute add value 2b
                data modify storage t:d data.s compute mul value 3s
                data modify storage t:d data.i compute sub value 10
                data modify storage t:d data.l compute div value 2L
                data modify storage t:d data.f compute mul value 2.0f
                data modify storage t:d data.d compute mod value 2.0d
                """);

        assertEquals("{b:3b,s:6s,i:-7,l:2L,f:3.0f,d:0.5d}",
                root(run, "t:d").require("data").toSnbt());
        assertEquals(0, run.simulator().getFailedCommandCount());
    }

    @Test
    void executeIfUnlessAndRootMatcherControlWhetherRunExecutes() throws IOException {
        Run run = run("""
                data modify storage t:d state set value {user:{level:3,tags:["a","b"]}}
                execute if data storage t:d state.user run say path-exists
                execute if data storage t:d state.missing run say never1
                execute if data storage t:d state.missing run say never2
                execute unless data storage t:d state.missing run say unless-missing
                execute if data storage t:d {state:{user:{level:3}}} run say root-match
                execute if data storage t:d {state:{user:{level:3b}}} run say wrong-type
                execute unless data storage t:missing anything run say absent-storage
                """);

        assertEquals(List.of("path-exists", "unless-missing", "root-match", "absent-storage"),
                run.recorder().says);
        assertEquals(0, run.simulator().getFailedCommandCount());
        assertTrue(run.recorder().errors.isEmpty());
        assertEquals(3, run.recorder().results.stream().filter(result -> !result.success()).count());
        assertFalse(run.result().hasResult());
    }

    @Test
    void executeStoreAppliesOutputsAndInterruptedConditionLeavesTargetsUntouched() throws IOException {
        Run run = run("""
                data modify storage t:d init set value {n:7,list:[1,2]}
                execute store result storage t:d out.result int 2 run data get storage t:d init.n
                execute store success storage t:d out.success byte 1 run data get storage t:d init.n
                execute store result storage t:d out.missing int 5 if data storage t:d nope run say never
                execute store result storage t:d out.notRun int 1 run data get storage t:d nope
                execute store result storage t:d out.scaled double 0.5 run data get storage t:d init.n
                execute store success storage t:d out.failedSuccess byte 1 run data get storage t:d nope
                execute store result storage t:d init.list[1] int 1 run data get storage t:d init.n
                """);

        assertEquals("""
                {result:14,success:1b,notRun:0,scaled:3.5d,failedSuccess:0b}""",
                root(run, "t:d").require("out").toSnbt());
        assertFalse(root(run, "t:d").require("out").toSnbt().contains("missing"),
                "中途条件不成立时分支执行中断，已记录的 store 也不执行，不能创建 missing 并写入 0");
        assertEquals("{n:7,list:[1,7]}", root(run, "t:d").require("init").toSnbt());
        assertEquals(2, run.simulator().getFailedCommandCount());
        assertTrue(run.recorder().says.isEmpty());
        assertEquals(2, run.recorder().errors.size());
    }

    @Test
    void executeStoreResultStorageAcceptsDottedKeywordPathAndScoreGet() throws IOException {
        Run run = run("""
                scoreboard objectives add vmr.owner dummy
                scoreboard players set @s vmr.owner 42
                execute store result storage vm:runtime owner.value int 1 run scoreboard players get @s vmr.owner
                """);

        NbtCompound root = root(run, "vm:runtime");
        assertEquals(new io.github.bxwbb.storage.NbtInt(42),
                io.github.bxwbb.storage.NbtPath.parse("owner.value").getOne(root));
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertTrue(run.recorder().errors.isEmpty());
    }

    @Test
    void nestedExecuteAndChainedSubcommandsWork() throws IOException {
        Run run = run("""
                data modify storage t:d v set value {n:4}
                execute if data storage t:d v unless data storage t:d nope store result storage t:d out int 1 run data get storage t:d v.n
                execute if data storage t:d v run execute store result storage t:d out2 int 3 run data get storage t:d v.n
                execute if data storage t:d nope run execute store result storage t:d out3 int 1 run data get storage t:d v.n
                """);

        NbtCompound root = root(run, "t:d");
        assertEquals(new io.github.bxwbb.storage.NbtInt(4),
                io.github.bxwbb.storage.NbtPath.parse("out").getOne(root));
        assertEquals(new io.github.bxwbb.storage.NbtInt(12),
                io.github.bxwbb.storage.NbtPath.parse("out2").getOne(root));
        assertFalse(io.github.bxwbb.storage.NbtPath.parse("out3").exists(root));
        assertEquals(0, run.simulator().getFailedCommandCount());
        assertTrue(run.recorder().errors.isEmpty());
    }

    @Test
    void functionsResolveFromDatapackRootAndMacrosUseSnbtValues() throws IOException {
        Path pack = tempDir.resolve("pack");
        writeFunction(pack, "demo:lib/announce", "say helper\n");
        writeFunction(pack, "demo:lib/add_counter", "$data modify storage t:d counter compute add value $(amount)\n");
        writeFunction(pack, "demo:lib/message", "$say 宏-$(label)-$(amount)\n");
        Path main = writeFunction(pack, "demo:main", """
                data modify storage t:d counter set value 10
                data modify storage t:d args set value {amount:5,label:"hi"}
                function demo:lib/announce
                function demo:lib/add_counter with storage t:d args
                function demo:lib/message with storage t:d args
                """);

        Recorder recorder = new Recorder();
        MinecraftContext context = new MinecraftContext();
        FunctionSimulator simulator = new FunctionSimulator(context, main, null, recorder, SimulationOptions.defaults());
        CommandResult result = simulator.run();

        assertEquals(pack.toAbsolutePath().normalize(), simulator.getPackRoot());
        assertEquals(List.of("helper", "宏-hi-5"), recorder.says,
                "宏字符串参数插入不带引号的原始值，数字不保留 SNBT 类型后缀");
        assertEquals(new io.github.bxwbb.storage.NbtInt(15),
                io.github.bxwbb.storage.NbtPath.parse("counter").getOne(
                        assertInstanceOf(NbtCompound.class, context.storage().findRoot("t:d"))));
        assertTrue(result.success());
        assertFalse(result.hasResult());
        assertEquals(8, simulator.getExecutedCommandCount());
        assertEquals(0, simulator.getFailedCommandCount());
        assertTrue(recorder.calls.stream().anyMatch(call ->
                call.depth() == 1 && call.location().source().equals("demo:lib/announce")
                        && call.location().line() == 1));
        assertEquals(Arrays.asList(0, 0, 0, 1, 0, 1, 0, 1),
                recorder.calls.stream().map(CommandCall::depth).toList());
    }

    @Test
    void badMacrosAndBrokenCalleesFailOnlyTheirOwnCallLine() throws IOException {
        Path pack = tempDir.resolve("bad-pack");
        writeFunction(pack, "demo:lib/add_counter", "$data modify storage t:d counter compute add value $(amount)\n");
        writeFunction(pack, "demo:lib/broken", "this is not a command\n");
        writeFunction(pack, "demo:main", """
                data modify storage t:d args set value {other:1}
                function demo:lib/add_counter with storage t:d args
                say after-missing
                function demo:lib/broken
                say after-broken
                """);

        Run run = runPack(pack, "demo:main", SimulationOptions.defaults());

        assertEquals(List.of("after-missing", "after-broken"), run.recorder().says);
        assertEquals(2, run.simulator().getFailedCommandCount());
        assertEquals(2, run.recorder().errors.size());
        assertTrue(run.recorder().errors.get(0).contains("$(amount)"));
        assertTrue(run.recorder().errors.get(1).contains("无法解析"));
    }

    @Test
    void recursionDepthLimitAbortsRun() throws IOException {
        Path pack = tempDir.resolve("recursive-pack");
        writeFunction(pack, "demo:lib/recurse", """
                data modify storage t:d count compute add value 1
                function demo:lib/recurse
                """);
        writeFunction(pack, "demo:main", """
                data modify storage t:d count set value 0
                function demo:lib/recurse
                say never
                """);

        MinecraftContext context = new MinecraftContext();
        Recorder recorder = new Recorder();
        Path main = pack.resolve("data/demo/function/main.mcfunction");
        FunctionSimulator simulator = new FunctionSimulator(context, main, null, recorder,
                new SimulationOptions(5, 1000));

        SimulationLimitException exception = assertThrows(SimulationLimitException.class, simulator::run);
        assertTrue(exception.getMessage().contains("递归深度"));
        assertEquals(new io.github.bxwbb.storage.NbtInt(5),
                io.github.bxwbb.storage.NbtPath.parse("count").getOne(
                        assertInstanceOf(NbtCompound.class, context.storage().findRoot("t:d"))));
        assertTrue(recorder.says.isEmpty());
    }

    @Test
    void commandCountLimitAbortsBeforeRunningTheOverflowingLine() throws IOException {
        MinecraftContext context = new MinecraftContext();
        Recorder recorder = new Recorder();
        Path directory = Files.createTempDirectory(tempDir, "limit-");
        Path file = directory.resolve("main.mcfunction");
        Files.writeString(file, "say 1\nsay 2\nsay 3\n", StandardCharsets.UTF_8);
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                new SimulationOptions(64, 2));

        SimulationLimitException exception = assertThrows(SimulationLimitException.class, simulator::run);
        assertTrue(exception.getMessage().contains("命令执行数超过上限 2"));
        assertEquals(List.of("1", "2"), recorder.says);
        assertEquals(2, simulator.getExecutedCommandCount());
    }

    @Test
    void inlinePredicatesSupportBooleanCombinatorsAndStorageLeaf() throws IOException {
        Run run = run("""
                data modify storage t:d state set value {ok:true,n:2,list:[1,2,3]}
                execute if predicate true run say p-true
                execute if predicate false run say never1
                execute if predicate {type:"all_of",terms:[true,{type:"storage",storage:"t:d",path:"state.ok"}]} run say p-all
                execute if predicate {type:"any_of",terms:[false,{type:"storage",storage:"t:d",path:"state.missing"}]} run say never2
                execute if predicate {type:"inverted",term:false} run say p-inv
                execute if predicate {type:"storage",storage:"t:d",path:"state.list[]",match:2} run say p-match
                execute if predicate {type:"storage",storage:"t:d",path:"state.list[]",match:2b} run say never3
                execute if predicate {type:"minecraft:all_of",terms:[{type:"storage",storage:"t:d",path:"state.n",match:2}]} run say p-ns
                execute if predicate {type:"unknown"} run say never4
                say end
                """);

        assertEquals(List.of("p-true", "p-all", "p-inv", "p-match", "p-ns", "end"), run.recorder().says);
        assertEquals(1, run.simulator().getFailedCommandCount());
        assertTrue(run.recorder().errors.getFirst().contains("不支持的谓词类型"));
    }

    @Test
    void keywordsCanBeUsedAsNbtPathKeysAndQuotedKeysWork() throws IOException {
        Run run = run("""
                data modify storage t:d data set value {value:{set:1}, "a.b":{x:2}}
                data get storage t:d data.value.set
                data get storage t:d data."a.b".x
                """);

        assertEquals(List.of("data.value.set=1", "data.\"a.b\".x=2"), run.recorder().data);
        assertEquals(0, run.simulator().getFailedCommandCount());
        assertFalse(run.result().hasResult());
    }

    @Test
    void returnRunsNestedDataAndFunctionAndStopsRemainingLines() throws IOException {
        Run simple = run("""
                return run say returned
                say should not run
                """);
        assertTrue(simple.result().success());
        assertEquals(1, simple.result().result());
        assertEquals(List.of("returned"), simple.recorder().says);
        assertEquals(1, simple.recorder().calls.size());

        Run value = run("""
                return 7
                say should not run
                """);
        assertTrue(value.result().success());
        assertEquals(7, value.result().result());
        assertEquals(1, value.recorder().calls.size());

        Run failure = run("""
                return fail
                say should not run
                """);
        assertFalse(failure.result().success());
        assertTrue(failure.result().hasResult());
        assertEquals(0, failure.result().result());
        assertNull(failure.result().error(), "return fail 是失败语义，不是语法/执行错误");
        assertEquals(1, failure.recorder().calls.size());
    }

    @Test
    void macroLinesReturnAndRandomSupportNewClassStyleFunctionChain() throws IOException {
        Path pack = tempDir.resolve("return-pack");
        Path main = writeFunction(pack, "demo:main", """
                data modify storage t:d new_class.class set value "io.github.bxwbb.text.Test"
                data modify storage t:d new_class.fields set value {x:1}
                execute store result storage t:d new_tmp int 1 run function demo:tool/new_class
                say done
                """);
        writeFunction(pack, "demo:tool/new_class", """
                execute store result storage t:d new_class.path int 1 run random value 0..2147483646 redscript:class
                return run function demo:tool/new_class_1 with storage t:d new_class
                """);
        writeFunction(pack, "demo:tool/new_class_1", """
                $execute if data storage t:d heap.$(path) run return run function demo:tool/new_class
                $data modify storage t:d heap.$(path) set value {class:$(class), hash:$(path)}
                $data modify storage t:d heap.$(path) merge from storage t:d new_class.fields
                return run data get storage t:d new_class.path
                """);

        Run run = runPack(pack, "demo:main", SimulationOptions.defaults());
        assertTrue(run.result().success(), () -> "error=" + run.result().error());
        assertEquals(0, run.simulator().getFailedCommandCount(),
                () -> "errors=" + run.recorder().errors
                        + " calls=" + run.recorder().calls.stream().map(CommandCall::command).toList()
                        + " results=" + run.recorder().results);
        assertEquals(List.of("done"), run.recorder().says);
        NbtCompound root = root(run, "t:d");
        NbtCompound newClass = assertInstanceOf(NbtCompound.class, root.require("new_class"));
        String path = newClass.require("path").toSnbt();
        assertTrue(Integer.parseInt(path) >= 0 && Integer.parseInt(path) <= 2147483646,
                "new_class 的随机路径应落在 0..2147483646 内，实际为 " + path);
        assertEquals(path, root.require("new_tmp").toSnbt(),
                "execute store result 应收到 new_class 的 return 值");
        NbtCompound heap = assertInstanceOf(NbtCompound.class, root.require("heap"));
        NbtCompound entry = assertInstanceOf(NbtCompound.class, heap.require(path));
        assertEquals("\"io.github.bxwbb.text.Test\"", entry.require("class").toSnbt());
        assertEquals(path, entry.require("hash").toSnbt());

        List<CommandCall> calls = run.recorder().calls;
        assertTrue(calls.stream().anyMatch(call -> call.command().startsWith("return run function demo:tool/new_class_1")
                && call.invokesFunction()), "return run function 应标记为包含函数调用");
        assertTrue(calls.stream().anyMatch(call -> call.location().source().contains("new_class_1")
                && call.command().startsWith("execute if data storage t:d heap.")
                && call.invokesFunction()), () -> calls.stream().map(CommandCall::command).toList().toString());
        assertTrue(calls.stream().anyMatch(call -> call.command().startsWith("return run data get")
                && !call.invokesFunction()));
        assertTrue(run.recorder().results.stream().anyMatch(result -> result.success()
                && result.result() == Integer.parseInt(path)), "random value 的返回值应等于最终保存的 path");
        assertEquals(main.toAbsolutePath().normalize().toString(),
                calls.getFirst().location().source());
    }

    @Test
    void returnValueMustBeAnInt32Literal() throws IOException {
        assertThrows(FunctionParseException.class, () -> run("return 2147483648\n"));
        assertThrows(FunctionParseException.class, () -> run("return -2147483649\n"));
        assertThrows(FunctionParseException.class, () -> run("return 1.0\n"));
        assertThrows(FunctionParseException.class, () -> run("return 1b\n"));
        assertThrows(FunctionParseException.class, () -> run("return\n"));

        Run max = run("return 2147483647\nsay never\n");
        assertTrue(max.result().success());
        assertTrue(max.result().hasResult());
        assertEquals(Integer.MAX_VALUE, max.result().result());
        assertEquals(1, max.recorder().calls.size());

        Run min = run("return -2147483648\nsay never\n");
        assertTrue(min.result().success());
        assertTrue(min.result().hasResult());
        assertEquals(Integer.MIN_VALUE, min.result().result());
        assertEquals(1, min.recorder().calls.size());
    }

    @Test
    void executeStoreAroundReturnCapturesReturnOutputAndReturnStillEndsFunction() throws IOException {
        Run resultStore = run("""
                data modify storage t:d x set value 5
                execute store result storage t:d out int 1 run return run data get storage t:d x
                say never
                """);
        assertTrue(resultStore.result().success());
        assertTrue(resultStore.result().hasResult());
        assertEquals(5, resultStore.result().result());
        NbtCompound resultRoot = root(resultStore, "t:d");
        assertEquals(new io.github.bxwbb.storage.NbtInt(5), resultRoot.require("out"));
        assertTrue(resultStore.recorder().says.isEmpty());
        assertEquals(2, resultStore.simulator().getExecutedCommandCount());
        assertEquals(0, resultStore.simulator().getFailedCommandCount());

        Run failStore = run("""
                data modify storage t:d out set value 9
                execute store result storage t:d out int 1 run return fail
                say never
                """);
        assertFalse(failStore.result().success());
        assertTrue(failStore.result().hasResult());
        assertEquals(0, failStore.result().result());
        assertEquals(new io.github.bxwbb.storage.NbtInt(0), root(failStore, "t:d").require("out"));
        assertTrue(failStore.recorder().says.isEmpty());
        assertTrue(failStore.recorder().errors.isEmpty(), "return fail 不应产生 [错误]");
        assertEquals(0, failStore.simulator().getFailedCommandCount());

        Run successStore = run("""
                execute store success storage t:d ok byte 1 run return 5
                say never
                """);
        assertTrue(successStore.result().success());
        assertTrue(successStore.result().hasResult());
        assertEquals(5, successStore.result().result());
        assertEquals(new io.github.bxwbb.storage.NbtByte((byte) 1),
                root(successStore, "t:d").require("ok"));
        assertTrue(successStore.recorder().says.isEmpty());

        Run innerExecuteStore = run("""
                data modify storage t:d x set value 7
                return run execute store result storage t:d out int 1 run data get storage t:d x
                say never
                """);
        assertTrue(innerExecuteStore.result().success());
        assertTrue(innerExecuteStore.result().hasResult());
        assertEquals(7, innerExecuteStore.result().result());
        assertEquals(new io.github.bxwbb.storage.NbtInt(7), root(innerExecuteStore, "t:d").require("out"));
        assertTrue(innerExecuteStore.recorder().says.isEmpty());
    }

    @Test
    void returnRunPropagatesNestedFunctionResultsAndFailsForVoidOrFailedCommand() throws IOException {
        Path pack = tempDir.resolve("return-semantics-pack");
        writeFunction(pack, "demo:lib/void", "say inside-void\n");
        writeFunction(pack, "demo:lib/zero", "return 0\n");
        writeFunction(pack, "demo:lib/seven", "return 7\n");
        writeFunction(pack, "demo:plain_void", "say plain\n");
        writeFunction(pack, "demo:return_void", "return run function demo:lib/void\nsay never\n");
        writeFunction(pack, "demo:return_zero", "return run function demo:lib/zero\nsay never\n");
        writeFunction(pack, "demo:return_value", "return run function demo:lib/seven\nsay never\n");
        writeFunction(pack, "demo:return_failed_data", "return run data get storage t:d missing\nsay never\n");

        Run plainVoid = runPack(pack, "demo:plain_void", SimulationOptions.defaults());
        assertTrue(plainVoid.result().success());
        assertFalse(plainVoid.result().hasResult(), "未执行 return 的函数是 Void");
        assertEquals(List.of("plain"), plainVoid.recorder().says);

        Run returnVoid = runPack(pack, "demo:return_void", SimulationOptions.defaults());
        assertFalse(returnVoid.result().success(), "return run 一个 Void 函数应失败");
        assertTrue(returnVoid.result().hasResult());
        assertEquals(0, returnVoid.result().result());
        assertNull(returnVoid.result().error());
        assertEquals(List.of("inside-void"), returnVoid.recorder().says);

        Run returnZero = runPack(pack, "demo:return_zero", SimulationOptions.defaults());
        assertTrue(returnZero.result().success(), "return run 的结果成功与否来自内层命令");
        assertTrue(returnZero.result().hasResult());
        assertEquals(0, returnZero.result().result(), "返回值为 0 但成败标志仍可成功");
        assertEquals(List.of(), returnZero.recorder().says);

        Run returnValue = runPack(pack, "demo:return_value", SimulationOptions.defaults());
        assertTrue(returnValue.result().success());
        assertEquals(7, returnValue.result().result());
        assertTrue(returnValue.result().hasResult());

        Run returnFailed = runPack(pack, "demo:return_failed_data", SimulationOptions.defaults());
        assertFalse(returnFailed.result().success());
        assertTrue(returnFailed.result().hasResult());
        assertEquals(0, returnFailed.result().result());
        assertTrue(returnFailed.result().error().contains("不存在"));
        assertEquals(1, returnFailed.simulator().getFailedCommandCount());
        assertEquals(List.of(), returnFailed.recorder().says);

        Run returnExecuteFalse = run("""
                return run execute if data storage t:d missing run say never
                say after-never
                """);
        assertFalse(returnExecuteFalse.result().success(),
                "return run execute ... 条件不成立时 return 仍执行并令函数失败返回 0");
        assertTrue(returnExecuteFalse.result().hasResult());
        assertEquals(0, returnExecuteFalse.result().result());
        assertTrue(returnExecuteFalse.recorder().says.isEmpty());
        assertEquals(1, returnExecuteFalse.recorder().calls.size());

        Run executeReturnFalse = run("""
                execute if data storage t:d missing run return run say never
                say after
                """);
        assertTrue(executeReturnFalse.result().success());
        assertFalse(executeReturnFalse.result().hasResult());
        assertEquals(List.of("after"), executeReturnFalse.recorder().says,
                "execute ... run return ... 外层条件不成立时 return 不执行，函数继续下一行");
        assertEquals(2, executeReturnFalse.recorder().calls.size());
    }

    @Test
    void executeFunctionConditionChecksExistingNonZeroReturnAndVoidSkipsStores() throws IOException {
        Path pack = tempDir.resolve("return-condition-pack");
        writeFunction(pack, "demo:lib/void", "say in-void\n");
        writeFunction(pack, "demo:lib/zero", "return 0\n");
        writeFunction(pack, "demo:lib/seven", "return 7\n");
        writeFunction(pack, "demo:lib/minus", "return -1\n");
        writeFunction(pack, "demo:main", """
                data modify storage t:d keep set value 99
                execute store result storage t:d keep int 1 run function demo:lib/void
                execute if function demo:lib/zero run say zero-true
                execute if function demo:lib/void run say void-true
                execute if function demo:lib/seven run say seven-true
                execute if function demo:lib/minus run say minus-true
                execute unless function demo:lib/zero run say zero-false
                execute store success storage t:d ok byte 1 run function demo:lib/void
                execute store result storage t:d got int 1 run function demo:lib/seven
                say end
                """);

        Run run = runPack(pack, "demo:main", SimulationOptions.defaults());
        assertTrue(run.result().success());
        assertFalse(run.result().hasResult(), "主函数自己没有 return，结果仍为 Void");
        assertEquals(List.of("in-void", "in-void", "seven-true", "minus-true",
                "zero-false", "in-void", "end"), run.recorder().says);
        assertEquals(0, run.simulator().getFailedCommandCount());
        assertTrue(run.recorder().errors.isEmpty());
        assertEquals(18, run.simulator().getExecutedCommandCount(),
                "if/unless function 会真正执行被调函数；Void 函数也在条件求值时执行");
        NbtCompound root = root(run, "t:d");
        assertEquals(new io.github.bxwbb.storage.NbtInt(99), root.require("keep"),
                "execute store ... run function void 没有 success/result 输出，不能覆盖旧值");
        assertFalse(root.contains("ok"), "Void 函数没有成败输出，execute store success 也不应写入");
        assertEquals(new io.github.bxwbb.storage.NbtInt(7), root.require("got"),
                "有 return 结果的函数可以被 execute store result 接收 return 值");

        List<CommandCall> calls = run.recorder().calls;
        assertTrue(calls.stream().anyMatch(call -> call.command().equals("execute if function demo:lib/seven run say seven-true")
                && call.invokesFunction()), "if function 也是条件中实际发生的函数调用");
    }

    @Test
    void randomValueAndRollSupportIntRangeFormsAndEnforceCountLimits() throws IOException {
        for (String range : List.of("5..10", "-3..3", "0..1", "2..", "..-3", "0..2147483645",
                "0..2147483646", "0..", "..", "-2147483648..2147483647")) {
            Run run = run("random value " + range + "\n");
            CommandResult randomResult = run.recorder().results.getFirst();
            assertTrue(randomResult.success(), "random value " + range);
            assertTrue(randomResult.hasResult());
            int value = randomResult.result();
            int separator = range.indexOf("..");
            int min = range.startsWith("..") ? Integer.MIN_VALUE : Integer.parseInt(range.substring(0, separator));
            int max = range.endsWith("..") ? Integer.MAX_VALUE
                    : Integer.parseInt(range.substring(separator + 2));
            assertTrue(value >= min && value <= max, range + " -> " + value);
            assertEquals(0, run.simulator().getFailedCommandCount());
        }

        Run roll = run("random roll 5..10\n".repeat(40));
        assertTrue(roll.result().success());
        assertTrue(roll.recorder().says.isEmpty(), "random 不模拟玩家提示接收者，不产生聊天行");
        for (CommandResult result : roll.recorder().results) {
            assertTrue(result.success());
            assertTrue(result.hasResult());
            assertTrue(result.result() >= 5 && result.result() <= 10, "roll result=" + result.result());
        }

        Run invalidCounts = run("""
                data modify storage t:d out set value 9
                execute store result storage t:d out int 1 run random value 0..0
                execute store success storage t:d ok byte 1 run random value 5
                random value 5
                random value 5..4
                random value 2147483647
                """);
        NbtCompound root = root(invalidCounts, "t:d");
        assertEquals(new io.github.bxwbb.storage.NbtInt(0), root.require("out"),
                "range 可能值个数不足时 random 失败输出 0，execute store result 写入 0");
        assertEquals(new io.github.bxwbb.storage.NbtByte((byte) 0), root.require("ok"),
                "单值范围只有一个可能值，random 失败，execute store success 写入 0");
        assertTrue(invalidCounts.recorder().errors.isEmpty(),
                "范围个数不合法是执行失败，不是错误：" + invalidCounts.recorder().errors);
        assertEquals(0, invalidCounts.simulator().getFailedCommandCount());
        for (int i = 1; i <= 5; i++) {
            CommandResult result = invalidCounts.recorder().results.get(i);
            assertFalse(result.success(), "第 " + (i + 1) + " 行 range 个数不合法");
            assertTrue(result.hasResult());
            assertEquals(0, result.result());
            assertNull(result.error());
        }
        Run malformed = run("""
                random value 1.5
                random value 2147483648..2147483649
                random reset demo:bad 1.0
                """);
        assertEquals(3, malformed.simulator().getFailedCommandCount());
        assertTrue(malformed.recorder().errors.get(0).contains("32 位整数"));
        assertTrue(malformed.recorder().errors.get(1).contains("32 位整数"));
        assertTrue(malformed.recorder().errors.get(2).contains("32 位整数"));
    }

    @Test
    void randomSequencesAreDeterministicAfterResetAndHonorSeedIdFlags() throws IOException {
        Run repeated = run("""
                random reset demo:test 42 false true
                random value 1..1000000000 demo:test
                random value 1..1000000000 demo:test
                random reset demo:test 42 false true
                random value 1..1000000000 demo:test
                random value 1..1000000000 demo:test
                """);
        List<CommandResult> results = repeated.recorder().results;
        assertEquals(1, results.get(0).result(), "重置单个序列的结果是 1");
        assertEquals(results.get(1).result(), results.get(4).result(),
                "相同 seed/flags/id 重置后随机序列应从相同位置重新开始");
        assertEquals(results.get(2).result(), results.get(5).result());
        assertFalse(results.get(1).result() == results.get(2).result()
                && results.get(1).result() == results.get(4).result(), "连续抽取应推进序列状态（极小概率碰撞不在这里）");

        Run flags = run("""
                random reset demo:same_a 7 false false
                random value 1..1000000000 demo:same_a
                random reset demo:same_b 7 false false
                random value 1..1000000000 demo:same_b
                random reset demo:diff_a 7 false true
                random value 1..1000000000 demo:diff_a
                random reset demo:diff_b 7 false true
                random value 1..1000000000 demo:diff_b
                random reset demo:world 7 false true
                random value 1..1000000000 demo:world
                random reset demo:world 7 true true
                random value 1..1000000000 demo:world
                """);
        List<CommandResult> flagResults = flags.recorder().results;
        assertEquals(flagResults.get(1).result(), flagResults.get(3).result(),
                "includeSequenceId=false 时相同 seed 的不同 sequence 使用相同随机流");
        assertTrue(flagResults.get(5).result() != flagResults.get(7).result(),
                "includeSequenceId=true 时不同 sequence id 应影响初始状态");
        assertTrue(flagResults.get(9).result() != flagResults.get(11).result(),
                "includeWorldSeed=true/false 应产生不同的模拟序列状态");
    }

    @Test
    void randomResetWildcardReturnsResetCountAndUpdatesDefaultCreationParameters() throws IOException {
        Run counts = run("""
                random reset *
                random reset demo:one
                random reset demo:one
                random reset *
                random reset *
                """);
        List<CommandResult> countResults = counts.recorder().results;
        assertTrue(countResults.get(0).success());
        assertEquals(0, countResults.get(0).result(), "没有序列时 reset * 重置 0 个");
        assertEquals(1, countResults.get(1).result(), "reset <sequence> 重新创建 1 个序列");
        assertEquals(1, countResults.get(2).result());
        assertEquals(1, countResults.get(3).result(), "reset * 返回真正移除的序列数量");
        assertEquals(0, countResults.get(4).result());

        Run defaults = run("""
                random reset * 123 false false
                random value 1..1000000000 demo:auto
                random reset demo:manual 123 false false
                random value 1..1000000000 demo:manual
                random reset * 77 true true
                random value 1..1000000000 demo:after
                random reset demo:after 77 true true
                random value 1..1000000000 demo:after
                """);
        List<CommandResult> defaultResults = defaults.recorder().results;
        assertEquals(0, defaultResults.get(0).result());
        assertEquals(1, defaultResults.get(2).result());
        assertEquals(defaultResults.get(1).result(), defaultResults.get(3).result(),
                "reset * 更新默认 seed/flags 后现场创建的序列应与用相同参数显式重置的序列一致");
        assertEquals(2, defaultResults.get(4).result(),
                "带参数的 reset * 返回此前存在的序列数量（auto 和 manual）");
        assertEquals(1, defaultResults.get(6).result());
        assertEquals(defaultResults.get(5).result(), defaultResults.get(7).result(),
                "第二次 reset * 的新默认参数应作用于之后现场创建的序列");
    }

    @Test
    void executeCanEndWithConditionsAndReturnsMatchCountsOrOneForUnless() throws IOException {
        Run run = run("""
                data modify storage t:d v set value {n:1,list:[1,2,3]}
                execute if data storage t:d v.n
                execute if data storage t:d v.list[]
                execute if data storage t:d v.list[0,2]
                execute if data storage t:d {v:{n:1}}
                execute unless data storage t:d v.missing
                execute unless data storage t:d v.n
                execute if predicate true
                execute unless predicate false
                execute if predicate false
                execute unless predicate true
                """);
        List<CommandResult> results = run.recorder().results;
        assertTrue(results.get(1).success());
        assertEquals(1, results.get(1).result());
        assertTrue(results.get(2).success());
        assertEquals(3, results.get(2).result(), "if data ... <path> 的 result 是路径选中的标签数量");
        assertTrue(results.get(3).success());
        assertEquals(2, results.get(3).result(), "多下标列表路径选中两个标签");
        assertTrue(results.get(4).success());
        assertEquals(1, results.get(4).result());
        assertTrue(results.get(5).success(), "unless 在条件原本不成立时通过");
        assertEquals(1, results.get(5).result(), "unless 成功时 result=1，而不是匹配数量");
        assertFalse(results.get(6).success(), "unless 在条件原本成立时失败");
        assertEquals(0, results.get(6).result());
        assertTrue(results.get(7).success());
        assertEquals(1, results.get(7).result());
        assertTrue(results.get(8).success());
        assertEquals(1, results.get(8).result());
        assertFalse(results.get(9).success());
        assertEquals(0, results.get(9).result());
        assertFalse(results.get(10).success());
        assertEquals(0, results.get(10).result());
        for (int i = 1; i <= 10; i++) {
            assertTrue(results.get(i).hasResult());
            assertNull(results.get(i).error());
        }
        assertEquals(0, run.simulator().getFailedCommandCount());
        assertTrue(run.recorder().errors.isEmpty());
        assertFalse(run.result().hasResult(), "主函数没有 return 仍是 Void");

        Run chained = run("""
                data modify storage t:d v set value {n:1,list:[1,2,3]}
                execute if data storage t:d v.n if data storage t:d v.list[] unless data storage t:d v.missing if data storage t:d v.list[]
                """);
        CommandResult chainedResult = chained.recorder().results.get(1);
        assertTrue(chainedResult.success());
        assertEquals(3, chainedResult.result(), "多个条件后接结尾条件时输出最后一个 if 条件的匹配数量");
    }

    @Test
    void executeStoreWithTerminalConditionStoresConditionOutputAndInterruptionSkipsStores() throws IOException {
        Run terminal = run("""
                data modify storage t:d v set value {n:1,list:[1,2,3]}
                execute store result storage t:d out.ifCount int 1 if data storage t:d v.list[]
                execute store success storage t:d out.ifSuccess byte 1 if data storage t:d v.n
                execute store result storage t:d out.unlessCount int 1 unless data storage t:d v.missing
                execute store success storage t:d out.unlessPass byte 1 unless data storage t:d v.missing
                execute store result storage t:d out.ifFail int 1 if data storage t:d v.missing
                """);
        NbtCompound out = assertInstanceOf(NbtCompound.class, root(terminal, "t:d").require("out"));
        assertEquals(new io.github.bxwbb.storage.NbtInt(3), out.require("ifCount"));
        assertEquals(new io.github.bxwbb.storage.NbtByte((byte) 1), out.require("ifSuccess"));
        assertEquals(new io.github.bxwbb.storage.NbtInt(1), out.require("unlessCount"));
        assertEquals(new io.github.bxwbb.storage.NbtByte((byte) 1), out.require("unlessPass"));
        assertEquals(new io.github.bxwbb.storage.NbtInt(0), out.require("ifFail"),
                "结尾条件测试失败本身是一个已执行完的失败结果，store 写入 0");

        Run interrupted = run("""
                data modify storage t:d keep set value 9
                execute store result storage t:d keep int 1 if data storage t:d missing store success storage t:d untouched byte 1 run say never
                execute store result storage t:d keep int 1 if data storage t:d missing run say never
                execute store result storage t:d absent int 1 if data storage t:d missing run say never
                """);
        NbtCompound interruptedRoot = root(interrupted, "t:d");
        assertEquals(new io.github.bxwbb.storage.NbtInt(9), interruptedRoot.require("keep"),
                "中途条件不成立时分支执行中断，store 不写入，原值保留");
        assertFalse(interruptedRoot.contains("untouched"));
        assertFalse(interruptedRoot.contains("absent"));
        assertTrue(interrupted.recorder().says.isEmpty());
        assertTrue(interrupted.recorder().errors.isEmpty());
        assertEquals(0, interrupted.simulator().getFailedCommandCount());

        Run withoutModifiers = run("execute run say bare\n");
        assertTrue(withoutModifiers.result().success());
        assertEquals(List.of("bare"), withoutModifiers.recorder().says);
        assertEquals(1, withoutModifiers.simulator().getExecutedCommandCount());

        assertThrows(FunctionParseException.class, () -> run("execute if function demo:missing\n"),
                "Java 版 execute if/unless function 不能位于子命令链末尾，应在解析时拒绝");
    }

    @Test
    void macroArgumentsUseWikiConversionsAndOnlyDollarLinesAreExpanded() throws IOException {
        Path pack = tempDir.resolve("macro-wiki-pack");
        writeFunction(pack, "demo:macro", """
                $say s=$(s)|b=$(b)|sh=$(sh)|i=$(i)|l=$(l)|f=$(f)|d=$(d)|p=$(precise)|list=$(list)|comp=$(comp)|ba=$(ba)|ia=$(ia)|la=$(la)|extra=$(extra)
                """);
        writeFunction(pack, "demo:macro_missing", """
                $say $(present) $(missing)
                """);
        writeFunction(pack, "demo:macro_no_placeholder", """
                $say no-placeholder
                """);
        writeFunction(pack, "demo:plain", "say plain\n");
        writeFunction(pack, "demo:root_macro", "$say root=$(msg)\n");
        writeFunction(pack, "demo:main", """
                data modify storage t:d root_args set value {msg:"from-root"}
                function demo:macro {s:"hello world",b:5b,sh:7s,i:8,l:9L,f:1.2f,d:1.2E1d,precise:1.2345678901234567d,list:[1,2],comp:{a:1},ba:[B;1b,2b],ia:[I;3,4],la:[L;5L,6L],extra:"ignored"}
                function demo:plain {unused:"ignored"}
                function demo:plain with storage t:d root_args
                function demo:root_macro with storage t:d root_args
                say done
                """);

        Run run = runPack(pack, "demo:main", SimulationOptions.defaults());
        assertEquals(List.of(
                "s=hello world|b=5|sh=7|i=8|l=9|f=1.2|d=12|p=1.234567890123457"
                        + "|list=[1,2]|comp={a:1}|ba=[B;1b,2b]|ia=[I;3,4]|la=[L;5L,6L]|extra=ignored",
                "plain", "plain", "root=from-root", "done"), run.recorder().says);
        assertEquals(0, run.simulator().getFailedCommandCount());
        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());

        writeFunction(pack, "demo:bad_macros", """
                function demo:macro_missing {present:1}
                say after-missing
                function demo:macro_no_placeholder {x:1}
                say after-no-placeholder
                function demo:macro
                say after-noargs
                function demo:plain {unused:1}
                say after-plain
                """);
        Run bad = runPack(pack, "demo:bad_macros", SimulationOptions.defaults());
        assertEquals(List.of("after-missing", "after-no-placeholder", "after-noargs", "plain", "after-plain"),
                bad.recorder().says);
        assertEquals(3, bad.simulator().getFailedCommandCount());
        assertTrue(bad.recorder().errors.get(0).contains("$(missing)"), bad.recorder().errors.get(0));
        assertTrue(bad.recorder().errors.get(1).contains("缺少有效"), bad.recorder().errors.get(1));
        assertTrue(bad.recorder().errors.get(2).contains("必须提供参数复合标签"), bad.recorder().errors.get(2));
    }

    @Test
    void macroFunctionWithEntityReadsCompoundFromEntityNbtPath() throws IOException {
        Path pack = tempDir.resolve("macro-entity-pack");
        writeFunction(pack, "demo:macro", "$say $(name)-$(n)\n");
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(entity("""
                {id:"minecraft:player",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4],
                 data:{name:"Steve",n:7}}
                """)));

        Run run = runWithPack(context, pack, "data/demo/function/main.mcfunction", """
                function demo:macro with entity @s data
                function demo:macro with entity @s data.name
                say done
                """);

        assertEquals(List.of("Steve-7", "done"), run.recorder().says);
        assertEquals(1, run.simulator().getFailedCommandCount());
        assertTrue(run.recorder().errors.getFirst().contains("宏参数必须是复合标签"),
                run.recorder().errors.toString());
    }

    @Test
    void functionTagsRunDeduplicatedFunctionsSequenceResultsAndOptionalEntries() throws IOException {
        Path pack = tempDir.resolve("function-tag-pack");
        writeFunction(pack, "demo:tag_a", "say a\nreturn 5\nsay a-never\n");
        writeFunction(pack, "demo:tag_b", "say b\nreturn 7\nsay b-never\n");
        writeFunction(pack, "demo:tag_c", "say c\n");
        writeTag(pack, "demo:test", """
                {"values":["demo:tag_a","demo:tag_c","demo:tag_b","demo:tag_a"]}
                """);
        writeTag(pack, "demo:void_tag", """
                {"values":["demo:tag_c","demo:tag_c"]}
                """);
        writeTag(pack, "demo:macro_tag", """
                {"values":["demo:macro_tag_fn1","demo:macro_tag_fn2"]}
                """);
        writeFunction(pack, "demo:macro_tag_fn1", "$say one-$(who)\nreturn 3\n");
        writeFunction(pack, "demo:macro_tag_fn2", "$say two-$(who)\nreturn 4\n");

        writeFunction(pack, "demo:direct_tag", "function #demo:test\nsay direct-done\n");
        Run direct = runPack(pack, "demo:direct_tag", SimulationOptions.defaults());
        assertEquals(List.of("a", "c", "b", "direct-done"), direct.recorder().says);
        CommandResult directResult = topLevelResult(direct, "function #demo:test");
        assertTrue(directResult.success());
        assertTrue(directResult.hasResult());
        assertEquals(12, directResult.result(), () -> "直接 function #tag 应累加非 Void 返回值；calls="
                + direct.recorder().calls.stream().map(c -> c.depth() + ":" + c.command()).toList()
                + " results=" + direct.recorder().results);

        writeFunction(pack, "demo:void_tag_main", "function #demo:void_tag\nsay void-done\n");
        Run voidTag = runPack(pack, "demo:void_tag_main", SimulationOptions.defaults());
        assertEquals(List.of("c", "void-done"), voidTag.recorder().says);
        assertFalse(topLevelResult(voidTag, "function #demo:void_tag").hasResult(),
                "标签内全是 Void 函数时 function 也是 Void");
        assertTrue(topLevelResult(voidTag, "function #demo:void_tag").success());

        writeFunction(pack, "demo:return_tag_main", "return run function #demo:test\nsay never\n");
        Run returnTag = runPack(pack, "demo:return_tag_main", SimulationOptions.defaults());
        assertEquals(List.of("a"), returnTag.recorder().says,
                "return run function #tag 在首个非 Void 返回值处停止整个标签");
        assertEquals(5, returnTag.result().result());
        assertTrue(returnTag.result().hasResult());
        assertTrue(returnTag.result().success());

        writeFunction(pack, "demo:return_tag_store", """
                return run execute store result storage t:d tagout int 1 run function #demo:test
                say never
                """);
        Run returnTagStore = runPack(pack, "demo:return_tag_store", SimulationOptions.defaults());
        assertEquals(List.of("a"), returnTagStore.recorder().says);
        assertEquals(5, returnTagStore.result().result());
        assertEquals(new io.github.bxwbb.storage.NbtInt(5),
                root(returnTagStore, "t:d").require("tagout"));

        writeFunction(pack, "demo:if_tag", """
                execute if function #demo:test run say yes
                say if-done
                """);
        Run ifTag = runPack(pack, "demo:if_tag", SimulationOptions.defaults());
        assertEquals(List.of("a", "yes", "if-done"), ifTag.recorder().says,
                "if function #tag 只执行到首个非 Void 结果，不再运行后续标签函数");
        assertTrue(topLevelResult(ifTag, "execute if function #demo:test").success());

        writeFunction(pack, "demo:if_void_tag", """
                execute if function #demo:void_tag run say no
                say if-void-done
                """);
        Run ifVoidTag = runPack(pack, "demo:if_void_tag", SimulationOptions.defaults());
        assertEquals(List.of("c", "if-void-done"), ifVoidTag.recorder().says);
        assertFalse(topLevelResult(ifVoidTag, "execute if function #demo:void_tag").success());

        writeFunction(pack, "demo:call_macro_tag", """
                function #demo:macro_tag {who:"Bob"}
                say macro-tag-done
                """);
        Run macroTag = runPack(pack, "demo:call_macro_tag", SimulationOptions.defaults());
        assertEquals(List.of("one-Bob", "two-Bob", "macro-tag-done"), macroTag.recorder().says);
        assertEquals(7, topLevelResult(macroTag, "function #demo:macro_tag").result());

        writeTag(pack, "demo:optional_missing", """
                {"values":[{"id":"demo:not_found","required":false},"demo:tag_c"]}
                """);
        writeTag(pack, "demo:missing_required", """
                {"values":["demo:not_found"]}
                """);
        writeTag(pack, "demo:cycle_a", """
                {"values":["#demo:cycle_b"]}
                """);
        writeTag(pack, "demo:cycle_b", """
                {"values":["#demo:cycle_a"]}
                """);
        writeFunction(pack, "demo:call_optional", "function #demo:optional_missing\nsay after-optional\n");
        writeFunction(pack, "demo:call_missing", "function #demo:missing_required\nsay after-missing\n");
        writeFunction(pack, "demo:call_cycle", "function #demo:cycle_a\nsay after-cycle\n");

        Run optional = runPack(pack, "demo:call_optional", SimulationOptions.defaults());
        assertEquals(List.of("c", "after-optional"), optional.recorder().says);
        assertTrue(optional.recorder().errors.isEmpty());

        Run missing = runPack(pack, "demo:call_missing", SimulationOptions.defaults());
        assertEquals(List.of("after-missing"), missing.recorder().says);
        assertEquals(1, missing.simulator().getFailedCommandCount());
        assertTrue(missing.recorder().errors.getFirst().contains("引用的函数不存在"),
                missing.recorder().errors.toString());

        Run cycle = runPack(pack, "demo:call_cycle", SimulationOptions.defaults());
        assertEquals(List.of("after-cycle"), cycle.recorder().says);
        assertEquals(1, cycle.simulator().getFailedCommandCount());
        assertTrue(cycle.recorder().errors.getFirst().contains("循环引用"), cycle.recorder().errors.toString());
    }

    @Test
    void functionTagSkipsUnrecognizedTargetsAndRunsTheRest() throws IOException {
        Path pack = tempDir.resolve("mixed-tag-pack");
        writeTag(pack, "demo:mixed", """
                {"values":["demo:good","demo:bad","demo:good2"]}
                """);
        writeFunction(pack, "demo:good", "say good\n");
        writeFunction(pack, "demo:bad",
                "say bad-before\nloot spawn ~ ~ ~ mine ~ ~ ~ mainhand\nsay bad-after\n");
        writeFunction(pack, "demo:good2", "say good2\n");
        writeFunction(pack, "demo:main", "function #demo:mixed\nsay after\n");

        Run run = runPack(pack, "demo:main", SimulationOptions.defaults());

        assertEquals(List.of("good", "good2", "after"), run.recorder().says,
                "坏函数应整体跳过，标签中的其他目标与调用者后续命令继续执行");
        assertEquals(1, run.simulator().getFailedCommandCount());
        assertEquals(1, run.recorder().errors.size());
        assertTrue(run.recorder().errors.getFirst().contains("demo:bad"),
                run.recorder().errors.toString());
        assertTrue(run.recorder().errors.getFirst().contains("无法解析"),
                run.recorder().errors.toString());
        assertTrue(run.recorder().errors.getFirst().contains("loot"),
                run.recorder().errors.toString());
    }

    @Test
    void computeCommandAndDataComputeProvidersMatchJava263InlineSyntax() throws IOException {
        Run run = run("""
                data modify storage t:d n set value 4
                data modify storage t:d n set compute default integer {"type":"add","inputs":[{"type":"storage","storage":"t:d","path":"n"},{"type":"constant","value":1}]}
                compute default integer {"type":"add","inputs":[{"type":"storage","storage":"t:d","path":"n"},{"type":"constant","value":2}]}
                compute default float {"type":"div","left":{"type":"constant","value":5},"right":{"type":"constant","value":2}}
                execute if predicate {"type":"int_value_check","value":{"type":"storage","storage":"t:d","path":"n"},"test":{"max":{"type":"constant","value":5}}} run say le5
                execute if predicate {"type":"all_of","terms":[{"type":"int_value_check","value":{"type":"storage","storage":"t:d","path":"n"},"test":{"max":{"type":"constant","value":5}}},{"type":"inverted","term":{"type":"int_value_check","value":{"type":"storage","storage":"t:d","path":"n"},"test":{"type":"constant","value":5}}}]} run say lt5
                data merge storage t:d {flag:true, extra:{x:3}}
                data modify storage t:d text set value "abcdef"
                data modify storage t:d slice set string storage t:d text 1 4
                data modify storage t:d neg set string storage t:d text -2
                """);
        assertEquals(new io.github.bxwbb.storage.NbtInt(5), root(run, "t:d").require("n"));
        assertEquals("bcd", ((io.github.bxwbb.storage.NbtString) root(run, "t:d").require("slice")).value());
        assertEquals("ef", ((io.github.bxwbb.storage.NbtString) root(run, "t:d").require("neg")).value());
        assertEquals(new io.github.bxwbb.storage.NbtByte((byte) 1), root(run, "t:d").require("flag"));
        assertEquals(new io.github.bxwbb.storage.NbtInt(3),
                ((NbtCompound) root(run, "t:d").require("extra")).require("x"));
        assertEquals(List.of("le5"), run.recorder().says);
        List<CommandResult> top = run.recorder().results.stream()
                .filter(r -> r.hasResult()).toList();
        assertTrue(top.stream().anyMatch(r -> r.success() && r.result() == 7), "compute integer 应返回7");
        assertTrue(top.stream().anyMatch(r -> r.success() && r.result() == 2), "compute float 5/2 向下取整应返回2");
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
    }

    @Test
    void scoreboardCoreObjectivesPlayersExecuteScoreAndStoreScoreWork() throws IOException {
        Run run = run("""
                scoreboard objectives add pts dummy
                scoreboard players set Alice pts 10
                scoreboard players remove Alice pts 3
                data modify storage t:d n set value 5
                execute store result score Bob pts run data get storage t:d n
                execute if score Alice pts > Bob pts run say greater
                execute if score Alice pts = Bob pts run say equal
                execute if score Alice pts matches 7 run say seven
                execute unless score Alice pts matches ..6 run say at-least-seven
                scoreboard players operation Alice pts += Bob pts
                scoreboard players get Alice pts
                execute store success score Zero pts run say hi
                scoreboard players remove Bob pts 2
                scoreboard players reset Bob pts
                """);
        Scoreboard board = run.context().scoreboard();
        assertEquals(12, board.get("Alice", "pts"));
        assertNull(board.get("Bob", "pts"));
        assertEquals(1, board.get("Zero", "pts"));
        assertEquals(List.of("greater", "seven", "at-least-seven", "hi"), run.recorder().says);
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertTrue(run.recorder().data.stream().anyMatch(line -> line.contains("scoreboard Alice pts=12")),
                run.recorder().data.toString());
    }

    @Test
    void scoreboardOperationUsesTargetOuterSourceInnerOrderAndSumsFinalScores()
            throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                compound("""
                        {id:"minecraft:player",UUID:[I;1,2,3,4],Pos:[0.0d,0.0d,0.0d]}
                        """),
                compound("""
                        {id:"minecraft:player",UUID:[I;5,6,7,8],Pos:[1.0d,0.0d,0.0d]}
                        """)));
        String alice = "00000001-0000-0002-0000-000300000004";
        String bob = "00000005-0000-0006-0000-000700000008";
        Run run = runWithContext(context, """
                scoreboard objectives add a dummy
                scoreboard objectives add b dummy
                scoreboard objectives add result dummy
                scoreboard players set %s a 1
                scoreboard players set %s a 2
                scoreboard players set %s b 3
                scoreboard players set %s b 10
                execute store result score #res result run scoreboard players operation @a a += @a b
                """.formatted(alice, bob, alice, bob));

        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());
        assertEquals(14, context.scoreboard().get(alice, "a"));
        assertEquals(15, context.scoreboard().get(bob, "a"));
        assertEquals(29, context.scoreboard().get("#res", "result"),
                "operation result 应累加所有目标运算后的最终分数");
    }

    @Test
    void executeScoreConditionsSupportComparisonsRangesSelectorsUuidAndWildcard() throws IOException {
        Run run = run("""
                scoreboard objectives add a dummy
                scoreboard objectives add b dummy
                scoreboard objectives add my.obj dummy
                scoreboard players set @s a 5
                scoreboard players set @s b 5
                scoreboard players set Bob b 3
                scoreboard players set Offline a 7
                scoreboard players set Alice my.obj 9
                execute if score @s a = @s b run say self-equal
                execute if score @s a > Bob b run say greater
                execute if score Bob b < @s a run say less
                execute if score @s a >= @s b run say greater-equal
                execute if score Bob b <= @s a run say less-equal
                execute if score 00000001-0000-0002-0000-000300000004 a matches 5 run say uuid-match
                execute if score Offline a matches 7 run say offline-name
                execute if score @s a matches 5 run say exact
                execute if score @s a matches -5..5 run say closed-negative
                execute if score @s a matches ..5 run say upper-bound
                execute if score @s a matches 5.. run say lower-bound
                execute if score @s a matches .. run say any-value
                execute if score Alice my.obj matches 9 run say dotted-objective
                execute unless score @s a matches 6.. run say unless-false
                execute if score @s a < Bob b run say never-less
                execute if score Nobody a matches 0 run say never-missing
                execute if score Nobody a = Missing b run say never-missing-pair
                execute if score * a matches 5 run say never-star
                execute if score * a = Bob b run say never-star-compare
                execute if score @s a = * b run say never-source-star
                """);

        assertEquals(List.of("self-equal", "greater", "less", "greater-equal", "less-equal",
                        "uuid-match", "offline-name", "exact", "closed-negative", "upper-bound",
                        "lower-bound", "any-value", "dotted-objective", "unless-false"),
                run.recorder().says,
                run.recorder().errors.toString());
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
    }

    @Test
    void executeScoreConditionsRejectUnknownObjectivesMultiSelectorsAndInvalidRanges()
            throws IOException {
        Run run = run("""
                scoreboard objectives add a dummy
                scoreboard objectives add b dummy
                scoreboard players set @s a 5
                scoreboard players set Bob b 3
                execute if score @a a matches 5 run say never1
                execute unless score @e a matches 0 run say never2
                execute if score Alice missing matches 0 run say never3
                execute if score @s a = Bob missing run say never4
                execute if score @s a matches 8..3 run say never5
                execute if score @s a matches 5..3 run say never6
                execute if score @s a > @a b run say never7
                execute if score @s a matches 2147483648 run say never8
                execute if score @s a matches 1.5 run say never9
                """);

        assertTrue(run.recorder().says.isEmpty(), run.recorder().says.toString());
        assertEquals(9, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertEquals(9, run.recorder().errors.size(), run.recorder().errors.toString());
        assertTrue(run.recorder().errors.stream().anyMatch(error -> error.contains("最多选中一个实体")),
                run.recorder().errors.toString());
        assertTrue(run.recorder().errors.stream().anyMatch(error -> error.contains("记分项 missing 不存在")),
                run.recorder().errors.toString());
        assertTrue(run.recorder().errors.stream().anyMatch(error -> error.contains("最小值不能大于最大值")),
                run.recorder().errors.toString());
        assertTrue(run.recorder().errors.stream().anyMatch(error -> error.contains("超出 32 位整数范围")),
                run.recorder().errors.toString());
        assertTrue(run.recorder().errors.stream().anyMatch(error -> error.contains("必须是 32 位整数范围")),
                run.recorder().errors.toString());
    }

    @Test
    void scoreboardPlayersAddStartsAtZeroRejectsNegativeAndClampsAtMax() throws IOException {
        Run run = run("""
                scoreboard objectives add pts dummy
                scoreboard players add New pts 5
                scoreboard players add Zero pts 0
                scoreboard players add Max pts 2147483646
                scoreboard players add Max pts 10
                scoreboard players set Neg pts -2147483648
                scoreboard players add Neg pts 1
                scoreboard players add @a pts 3
                scoreboard players add Bad pts -1
                scoreboard players remove BadRemove pts -2147483648
                scoreboard players add After pts 4
                """);
        Scoreboard board = run.context().scoreboard();
        assertEquals(5, board.get("New", "pts"), "没有分数时应从 0 开始增加");
        assertEquals(0, board.get("Zero", "pts"));
        assertEquals(Integer.MAX_VALUE, board.get("Max", "pts"), "增加结果应限制在 32 位上限");
        assertEquals(Integer.MIN_VALUE + 1, board.get("Neg", "pts"));
        assertEquals(3, board.get("00000001-0000-0002-0000-000300000004", "pts"));
        assertNull(board.get("Bad", "pts"), "负数 add 不应修改或创建分数");
        assertNull(board.get("BadRemove", "pts"), "负数 remove 不应修改或创建分数");
        assertEquals(4, board.get("After", "pts"));
        assertEquals(2, run.recorder().errors.size(), run.recorder().errors.toString());
        assertTrue(run.recorder().errors.get(0).contains("add 的分数不能为负数"),
                run.recorder().errors.get(0));
        assertTrue(run.recorder().errors.get(1).contains("remove 的分数不能为负数"),
                run.recorder().errors.get(1));
        assertEquals(2, run.simulator().getFailedCommandCount());
    }

    @Test
    void scoreboardPlayersEnableUnlocksTriggerAndInitializesMissingScores() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}"),
                entity("{id:\"minecraft:pig\",Pos:[1.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}")));
        String player = "00000001-0000-0002-0000-000300000004";
        String pig = "00000005-0000-0006-0000-000700000008";
        Run run = runWithContext(context, """
                scoreboard objectives add t trigger
                scoreboard objectives add t2 trigger
                scoreboard objectives add result dummy
                scoreboard players set @e[type=pig] t 5
                scoreboard players enable @e t
                execute store result score #enabled result run scoreboard players enable @e t2
                scoreboard players set Bob t 9
                scoreboard players enable Bob t
                scoreboard players reset Bob t
                """);

        Scoreboard board = context.scoreboard();
        assertEquals(0, board.get(player, "t"), "缺失分数应被建立为 0");
        assertEquals(5, board.get(pig, "t"), "已有分数应保持原值");
        assertTrue(board.isTriggerEnabled(player, "t"));
        assertTrue(board.isTriggerEnabled(pig, "t"), "非玩家实体也应被接受并记录启用状态");
        assertEquals(2, board.get("#enabled", "result"), "成功结果应返回新启用的目标数量");
        assertEquals(0, board.get(player, "t2"));
        assertEquals(0, board.get(pig, "t2"));
        assertTrue(board.isTriggerEnabled(player, "t2"));
        assertTrue(board.isTriggerEnabled(pig, "t2"));
        assertNull(board.get("Bob", "t"));
        assertFalse(board.isTriggerEnabled("Bob", "t"), "重置分数应同时清除启用状态");
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
    }

    @Test
    void scoreboardPlayersEnableWarnsForAlreadyEnabledAndRejectsInvalidTargets()
            throws IOException {
        Run run = run("""
                scoreboard objectives add t trigger
                scoreboard objectives add d dummy
                scoreboard players enable Alice t
                scoreboard players enable Alice t
                scoreboard players enable Alice d
                scoreboard players enable Alice missing
                scoreboard players enable Alice t extra
                """);

        Scoreboard board = run.context().scoreboard();
        assertEquals(0, board.get("Alice", "t"));
        assertTrue(board.isTriggerEnabled("Alice", "t"));
        assertEquals(3, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertTrue(run.recorder().warnings.getFirst().contains("已经启用"),
                run.recorder().warnings.toString());
        assertTrue(run.recorder().errors.get(0).contains("trigger 类型记分项"),
                run.recorder().errors.get(0));
        assertTrue(run.recorder().errors.get(1).contains("记分项 missing 不存在"),
                run.recorder().errors.get(1));
        assertTrue(run.recorder().errors.get(2).contains("需要 <targets> <objective>"),
                run.recorder().errors.get(2));
        assertFalse(board.hasObjective("missing"));
    }

    @Test
    void executeStoreScoreAcceptsSelectorsUuidWildcardAndDottedObjectives() throws IOException {
        Path pack = tempDir.resolve("store-score-selectors");
        Path main = writeFunction(pack, "demo:main", """
                scoreboard objectives add healthmax dummy
                scoreboard objectives add successobj dummy
                scoreboard objectives add uuidobj dummy
                scoreboard objectives add allplayers dummy
                scoreboard objectives add my.obj dummy
                scoreboard objectives add wildcard dummy
                data modify storage t:d n set value 7
                execute as @s run execute store result score @s healthmax run data get entity @s Health
                execute store success score @s successobj run data get storage t:d n
                execute store result score 00000001-0000-0002-0000-000300000004 uuidobj run data get storage t:d n
                execute store result score @a allplayers run data get storage t:d n
                execute store result score Bob my.obj run data get storage t:d n
                execute store success score #temp my.obj run data get storage t:d n
                execute store result score * wildcard run data get storage t:d n
                """);
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],"
                        + "UUID:[I;1,2,3,4],Health:6.0f}"),
                entity("{id:\"minecraft:player\",Pos:[1.0d,0.0d,0.0d],Health:8.0f}")));
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, main, pack, recorder,
                SimulationOptions.defaults());
        simulator.run();

        String player = "00000001-0000-0002-0000-000300000004";
        Scoreboard board = context.scoreboard();
        assertEquals(6, board.get(player, "healthmax"), recorder.errors.toString());
        assertEquals(1, board.get(player, "successobj"));
        assertEquals(7, board.get(player, "uuidobj"), "UUID 字面量应作为分数持有者");
        assertEquals(7, board.get(player, "allplayers"));
        assertEquals(7, board.get("@e[1]", "allplayers"), "没有 UUID 的玩家使用实体列表下标持有者键");
        assertEquals(7, board.get("Bob", "my.obj"), "带点记分项名称应能正常写入");
        assertEquals(1, board.get("#temp", "my.obj"));
        for (String holder : List.of(player, "@e[1]", "Bob", "#temp")) {
            assertEquals(7, board.get(holder, "wildcard"), "* 应写入所有被追踪持有者：" + holder);
        }
        assertEquals(0, simulator.getFailedCommandCount(), recorder.errors.toString());
    }

    @Test
    void predicateCombinationsFloatRandomAndScoreboardChecksWork() throws IOException {
        Run run = run("""
                data modify storage t:d f set value 1.5f
                scoreboard objectives add pts dummy
                scoreboard players set Alice pts 7
                execute if predicate {"type":"all_of","terms":{"type":"float_value_check","value":{"type":"storage","storage":"t:d","path":"f"},"test":{"min":{"type":"constant","value":1.0},"max":{"type":"constant","value":2.0}}}} run say float-ok
                execute if predicate {"type":"any_of","terms":[{"type":"int_value_check","value":0,"test":1},{"type":"float_value_check","value":2.5,"test":2.5}]} run say any-ok
                execute if predicate {"type":"random_chance","chance":1.0} run say certain
                execute unless predicate {"type":"random_chance","chance":0.0} run say never-fails
                execute if predicate {"type":"entity_scores","entity":"Alice","scores":{"pts":{"min":{"type":"constant","value":5}}}} run say score-ok
                execute if predicate {"type":"weather_check","raining":false,"thundering":false} run say clear
                execute if predicate {"type":"weather_check","raining":true} run say never
                """);
        assertEquals(List.of("float-ok", "any-ok", "certain", "never-fails", "score-ok", "clear"),
                run.recorder().says);
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
    }

    @Test
    void externalPredicateFilesUseConditionFieldsAndNestedConditions() throws IOException {
        Path pack = tempDir.resolve("external-predicate-pack");
        Path main = writeFunction(pack, "demo:main", """
                execute if predicate demo:random2.5 run say external-true
                execute unless predicate demo:random2.5 run say never1
                execute if predicate demo:nested run say nested-true
                execute if predicate demo:false run say never2
                execute if predicate {type:"random_chance",chance:1.0} run say inline-true
                execute store result storage t:d out int 1 if predicate demo:random2.5
                execute if predicate demo:missing run say never3
                """);
        writePredicate(pack, "demo:random2.5",
                "{\"condition\":\"minecraft:random_chance\",\"chance\":1.0}");
        writePredicate(pack, "demo:nested", """
                {"condition":"minecraft:all_of","terms":[
                  {"condition":"minecraft:weather_check","raining":false},
                  {"type":"minecraft:weather_check","raining":false}
                ]}
                """);
        writePredicate(pack, "demo:false",
                "{\"condition\":\"minecraft:random_chance\",\"chance\":0.0}");
        MinecraftContext context = new MinecraftContext();
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(
                context, main, pack, recorder, SimulationOptions.defaults());

        simulator.run();

        assertEquals(List.of("external-true", "nested-true", "inline-true"), recorder.says,
                recorder.errors.toString());
        NbtCompound out = assertInstanceOf(NbtCompound.class, context.storage().findRoot("t:d"));
        assertEquals("1", out.require("out").toSnbt());
        assertEquals(1, simulator.getFailedCommandCount(), recorder.errors.toString());
        assertTrue(recorder.errors.stream().anyMatch(error -> error.contains("找不到谓词 demo:missing")),
                recorder.errors.toString());

        String predicateCommand = "execute if predicate demo:true run function demo:foo";
        assertTrue(CommandInvocationPredictor.willInvokeFunction(predicateCommand,
                        context.storage(), context.scoreboard(), List.of(),
                        TargetSelector.Source.ORIGIN, tag -> List.of(), List.of(), tag -> List.of(),
                        id -> SnbtParser.parse("{condition:\"weather_check\",raining:false}")),
                "谓词预演应使用外部谓词解析器");
    }

    @Test
    void binomialAndWeightedListNumberProvidersWork() throws IOException {
        Run run = run("""
                compute default integer {"type":"binomial","n":10,"p":1.0f}
                compute default integer {"type":"weighted_list","distribution":[{"weight":1,"data":{"type":"constant","value":4}}]}
                compute default float {"type":"weighted_list","distribution":[{"weight":1,"data":{"type":"constant","value":2.5f}}]}
                """);
        assertEquals(10, run.recorder().results.get(0).result());
        assertEquals(4, run.recorder().results.get(1).result());
        assertEquals(2, run.recorder().results.get(2).result(), "compute float 对加权浮点结果向下取整");
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
    }

    @Test
    void executeProducesDetailedPredicateAndSubcommandTrace() throws IOException {
        Run run = run("""
                data modify storage t:d n set value 4
                execute store result storage t:d out int 1 if predicate {"type":"all_of","terms":[{"type":"int_value_check","value":{"type":"storage","storage":"t:d","path":"n"},"test":{"max":{"type":"constant","value":5}}},{"type":"inverted","term":{"type":"int_value_check","value":{"type":"storage","storage":"t:d","path":"n"},"test":{"type":"constant","value":5}}}]} run say branch
                """);
        List<ExecuteTrace> traces = run.recorder().executeTraces.get(1);
        assertFalse(traces.isEmpty(), "execute 命令应产生执行步骤树");
        List<String> labels = new ArrayList<>();
        collectTraceLabels(traces.getFirst(), labels);
        for (String expected : List.of(
                "execute 执行结果：成功，result=1",
                "store 子命令：store result storage t:d out（类型 INT，倍率 1.0）",
                "if 子命令：通过",
                "all_of：全部通过：通过",
                "int_value_check：整型检查：通过",
                "inverted：取反：通过",
                "检查值", "NBT 存储：t:d", "路径：n", "类型：NBT 存储",
                "测试范围", "最大值", "常量", "值：5", "结果：4",
                "run 子命令", "运行命令：say branch", "执行结果：成功，result=1")) {
            assertTrue(labels.contains(expected), "缺少步骤节点：" + expected + "；实际=" + labels);
        }
    }

    @Test
    void executeAsTraceGroupsBranchesUnderLinkedCallerUuids() throws IOException {
        Path file = Files.createTempFile(tempDir, "as-trace-", ".mcfunction");
        Files.writeString(file, "execute as @e if entity @s run say hi\n", StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:pig\",Pos:[0.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}"),
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}")));
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults());

        simulator.run();

        List<ExecuteTrace> traces = recorder.executeTraces.getFirst();
        assertEquals(1, traces.size());
        ExecuteTrace root = traces.getFirst();
        assertEquals("execute 执行结果：成功，result=2", root.label());
        assertEquals(1, root.children().size(), "as 分支应分组，不再平铺到 execute 结果下");
        ExecuteTrace as = root.children().getFirst();
        assertEquals("as 子命令：@e，匹配 2 个实体", as.label());
        assertNull(as.linkTarget());
        assertEquals(2, as.children().size());
        assertCallerTrace(as.children().get(0), "00000005-0000-0006-0000-000700000008");
        assertCallerTrace(as.children().get(1), "00000001-0000-0002-0000-000300000004");
        assertEquals(2, recorder.says.size());
        assertEquals(0, simulator.getFailedCommandCount(), recorder.errors.toString());
    }

    private static void assertCallerTrace(ExecuteTrace caller, String uuid) {
        assertEquals(uuid, caller.label());
        assertEquals(uuid, caller.linkTarget(), "调用者节点应链接到实体 UUID");
        assertEquals(2, caller.children().size(), "调用者下应保留其余子命令和 run 节点");
        assertEquals("if 子命令：通过", caller.children().get(0).label());
        assertEquals("run 子命令", caller.children().get(1).label());
        assertEquals("运行命令：say hi", caller.children().get(1).children().get(0).label());
        assertEquals("执行结果：成功，result=1", caller.children().get(1).children().get(1).label());
    }

    private static void collectTraceLabels(ExecuteTrace node, List<String> labels) {
        labels.add(node.label());
        for (ExecuteTrace child : node.children()) {
            collectTraceLabels(child, labels);
        }
    }

    @Test
    void invocationPredictorSkipsStepPromptWhenExecuteConditionsAreFalse() {
        MinecraftContext context = new MinecraftContext();
        context.storage().root("t:d").put("n", new io.github.bxwbb.storage.NbtInt(4));
        context.scoreboard().addObjective("pts", "dummy");
        context.scoreboard().set("Alice", "pts", 4);
        var s = context.storage();
        var b = context.scoreboard();
        String truePredicate = """
                execute if predicate {"type":"int_value_check","value":{"type":"storage","storage":"t:d","path":"n"},"test":{"max":{"type":"constant","value":5}}} run function demo:foo""";
        String falsePredicate = """
                execute if predicate {"type":"int_value_check","value":{"type":"storage","storage":"t:d","path":"n"},"test":{"max":{"type":"constant","value":3}}} run function demo:foo""";
        assertTrue(CommandInvocationPredictor.willInvokeFunction(truePredicate, s, b));
        assertFalse(CommandInvocationPredictor.willInvokeFunction(falsePredicate, s, b));
        assertTrue(CommandInvocationPredictor.willInvokeFunction(
                "execute if data storage t:d n run function demo:foo", s, b));
        assertFalse(CommandInvocationPredictor.willInvokeFunction(
                "execute if data storage t:d missing run function demo:foo", s, b));
        assertFalse(CommandInvocationPredictor.willInvokeFunction(
                "execute unless data storage t:d n run function demo:foo", s, b));
        assertTrue(CommandInvocationPredictor.willInvokeFunction(
                "execute if score Alice pts matches 4 run function demo:foo", s, b));
        assertFalse(CommandInvocationPredictor.willInvokeFunction(
                "execute if score Alice pts matches 5 run function demo:foo", s, b));
        assertTrue(CommandInvocationPredictor.willInvokeFunction("function demo:foo", s, b));
        assertFalse(CommandInvocationPredictor.willInvokeFunction("say function demo:foo", s, b));
        var preview = CommandInvocationPredictor.preview(truePredicate, s, b);
        assertTrue(preview.invokesFunction());
        assertFalse(preview.containsFunctionCondition());
        List<String> labels = new ArrayList<>();
        collectTraceLabels(preview.traces().getFirst(), labels);
        assertTrue(labels.stream().anyMatch(v -> v.contains("execute 执行结果：条件预演")), labels.toString());
        assertTrue(labels.stream().anyMatch(v -> v.contains("if 子命令：通过")), labels.toString());
        assertTrue(labels.contains("最大值"), labels.toString());
        var failedPreview = CommandInvocationPredictor.preview(falsePredicate, s, b);
        assertFalse(failedPreview.invokesFunction());
        List<String> failedLabels = new ArrayList<>();
        collectTraceLabels(failedPreview.traces().getFirst(), failedLabels);
        assertTrue(failedLabels.contains("分支执行中断：后续子命令不执行"), failedLabels.toString());
    }

    @Test
    void invocationPredictorSupportsSelectorScoresWildcardAndRanges() {
        MinecraftContext context = new MinecraftContext();
        context.scoreboard().addObjective("a", "dummy");
        context.scoreboard().set("00000001-0000-0002-0000-000300000004", "a", 5);
        List<NbtCompound> entities = List.of(entity(
                "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}"));
        TargetSelector.Source source = TargetSelector.Source.ORIGIN.withExecutor(0);
        var storage = context.storage();
        var scoreboard = context.scoreboard();
        Function<String, List<String>> noTags = tag -> List.of();

        assertTrue(CommandInvocationPredictor.willInvokeFunction(
                "execute if score @s a matches 5 run function demo:foo",
                storage, scoreboard, entities, source, noTags, List.of(), noTags));
        assertTrue(CommandInvocationPredictor.willInvokeFunction(
                "execute if score @s a = 00000001-0000-0002-0000-000300000004 a run function demo:foo",
                storage, scoreboard, entities, source, noTags, List.of(), noTags));
        assertFalse(CommandInvocationPredictor.willInvokeFunction(
                "execute if score @s a matches 6..10 run function demo:foo",
                storage, scoreboard, entities, source, noTags, List.of(), noTags));
        assertFalse(CommandInvocationPredictor.willInvokeFunction(
                "execute if score * a matches 5 run function demo:foo",
                storage, scoreboard, entities, source, noTags, List.of(), noTags));
        assertFalse(CommandInvocationPredictor.willInvokeFunction(
                "execute if score @a a matches 5 run function demo:foo",
                storage, scoreboard, entities, source, noTags, List.of(), noTags),
                "多目标选择器不是合法的单个 score_holder");

        var preview = CommandInvocationPredictor.preview(
                "execute if score @s a matches 5 run function demo:foo",
                storage, scoreboard, entities, source, noTags, List.of(), noTags);
        assertTrue(preview.invokesFunction());
        List<String> labels = new ArrayList<>();
        collectTraceLabels(preview.traces().getFirst(), labels);
        assertTrue(labels.contains("记分板：@s a matches 5"), labels.toString());
        assertTrue(labels.contains("if 子命令：通过"), labels.toString());
    }

    @Test
    void invocationPredictorDoesNotTreatUncertainConditionAsFunctionCall() {
        MinecraftContext context = new MinecraftContext();
        var storage = context.storage();
        var scoreboard = context.scoreboard();
        Function<String, List<String>> noTags = tag -> List.of();
        Function<String, NbtTag> predicates = id -> {
            if (!id.equals("luisb1202:random2.5")) {
                throw new CommandExecutionException("找不到谓词 " + id);
            }
            return SnbtParser.parse("{condition:\"minecraft:random_chance\",chance:0.5}");
        };
        String dataCommand = "execute if predicate luisb1202:random2.5 run data modify entity "
                + "@s[tag=afijo_aplastante,tag=!b4_h8_enem,tag=!no_estigia] "
                + "DeathLootTable set value \"luisb1202:entities/estigia\"";

        assertFalse(CommandInvocationPredictor.willInvokeFunction(dataCommand,
                storage, scoreboard, List.of(), TargetSelector.Source.ORIGIN,
                noTags, List.of(), noTags, predicates));
        var dataPreview = CommandInvocationPredictor.preview(dataCommand,
                storage, scoreboard, List.of(), TargetSelector.Source.ORIGIN,
                noTags, List.of(), noTags, predicates);
        assertFalse(dataPreview.invokesFunction());
        assertFalse(dataPreview.containsFunctionCondition());

        String functionCommand = "execute if predicate luisb1202:random2.5 run function demo:foo";
        assertTrue(CommandInvocationPredictor.willInvokeFunction(functionCommand,
                storage, scoreboard, List.of(), TargetSelector.Source.ORIGIN,
                noTags, List.of(), noTags, predicates),
                "真正包含 run function 的随机条件仍需在步进前询问");
        var functionPreview = CommandInvocationPredictor.preview(functionCommand,
                storage, scoreboard, List.of(), TargetSelector.Source.ORIGIN,
                noTags, List.of(), noTags, predicates);
        assertTrue(functionPreview.invokesFunction());
        assertTrue(functionPreview.containsFunctionCondition());
    }

    @Test
    void invocationPredictorEvaluatesAsCallersWithSourceAndTypeTagsInPreview() {
        MinecraftContext context = new MinecraftContext();
        var storage = context.storage();
        var scoreboard = context.scoreboard();
        List<NbtCompound> entities = List.of((NbtCompound) SnbtParser.parse(
                "{id:\"minecraft:pig\",Pos:[0.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}"));
        Function<String, List<String>> tagResolver = tag -> List.of("minecraft:pig");
        String command = "execute as @e[type=#demo:animals] if entity @s run function demo:foo";

        assertTrue(CommandInvocationPredictor.willInvokeFunction(command, storage, scoreboard,
                entities, TargetSelector.Source.ORIGIN, tagResolver));
        var preview = CommandInvocationPredictor.preview(command, storage, scoreboard,
                entities, TargetSelector.Source.ORIGIN, tagResolver);
        assertTrue(preview.invokesFunction());
        assertFalse(preview.containsFunctionCondition());

        ExecuteTrace root = preview.traces().getFirst();
        assertEquals("execute 执行结果：条件预演（尚未执行 run）", root.label());
        ExecuteTrace as = root.children().getFirst();
        assertEquals("as 子命令：@e[type=#demo:animals]，匹配 1 个实体", as.label());
        assertNull(as.linkTarget());
        ExecuteTrace caller = as.children().getFirst();
        String uuid = "00000005-0000-0006-0000-000700000008";
        assertEquals(uuid, caller.label());
        assertEquals(uuid, caller.linkTarget());
        assertEquals("if 子命令：通过", caller.children().getFirst().label());
        List<String> labels = new ArrayList<>();
        collectTraceLabels(root, labels);
        assertTrue(labels.contains("实体选择器：@s"), labels.toString());
        assertTrue(labels.contains("匹配结果：result=1"), labels.toString());
        assertTrue(labels.contains("待执行命令：function demo:foo"), labels.toString());
    }

    @Test
    void invocationPredictorEvaluatesItemsConditionWithItemTagResolver() {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(compound("""
                {id:"minecraft:zombie",UUID:[I;1,2,3,4],Pos:[0.0d,0.0d,0.0d],equipment:{mainhand:{id:"minecraft:diamond_sword",count:1,components:{"minecraft:enchantments":{"minecraft:sharpness":3}}}}}
                """)));
        String command = "execute if items entity @e weapon.mainhand "
                + "#vm:valid_tools[minecraft:enchantments~[{enchantments:\"minecraft:sharpness\","
                + "levels:{min:3}}]] run function demo:foo";
        Function<String, List<String>> itemTags = id -> id.equals("vm:valid_tools")
                ? List.of("minecraft:diamond_sword") : List.of();

        assertTrue(CommandInvocationPredictor.willInvokeFunction(command,
                context.storage(), context.scoreboard(), context.entities(),
                TargetSelector.Source.ORIGIN, id -> List.of(), context.blocks(), id -> List.of(),
                null, context.teams(), context.dimensions(), itemTags));
        var preview = CommandInvocationPredictor.preview(command,
                context.storage(), context.scoreboard(), context.entities(),
                TargetSelector.Source.ORIGIN, id -> List.of(), context.blocks(), id -> List.of(),
                null, context.teams(), context.dimensions(), itemTags);
        assertTrue(preview.invokesFunction());
        List<String> labels = new ArrayList<>();
        collectTraceLabels(preview.traces().getFirst(), labels);
        assertTrue(labels.contains("槽位：weapon.mainhand"), labels.toString());
        assertTrue(labels.contains("物品谓词："
                + "#vm:valid_tools[minecraft:enchantments~[{enchantments:\"minecraft:sharpness\",levels:{min:3}}]]"),
                labels.toString());
    }

    @Test
    void invocationPredictorCountsExecuteFunctionCallBranches() {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}"),
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}")));
        var preview = CommandInvocationPredictor.preview(
                "execute as @a run function demo:foo",
                context.storage(), context.scoreboard(), context.entities(),
                TargetSelector.Source.ORIGIN, tag -> List.of());

        assertEquals(2, preview.functionCallBranches());
        assertTrue(preview.invokesFunction());

        var limited = CommandInvocationPredictor.preview(
                "execute as @a[limit=1] run function demo:foo",
                context.storage(), context.scoreboard(), context.entities(),
                TargetSelector.Source.ORIGIN, tag -> List.of());
        assertEquals(1, limited.functionCallBranches());
    }

    @Test
    void invocationPredictorAppliesAllRepeatedEntitySelectorFilters() {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:pig\",Tags:[\"other\"]}"),
                entity("{id:\"minecraft:pig\",Tags:[\"hostile\",\"spawn_afijo_setup\"]}"),
                entity("{id:\"minecraft:pig\",Tags:[\"hostile\"],Invulnerable:1b}"),
                entity("{id:\"minecraft:pig\",Tags:[\"other\"]}")));
        String selector = "@e[tag=hostile,tag=!spawn_afijo_setup,nbt=!{Invulnerable:1b}]";
        var preview = CommandInvocationPredictor.preview(
                "execute as " + selector + " run function demo:foo",
                context.storage(), context.scoreboard(), context.entities(),
                TargetSelector.Source.ORIGIN, tag -> List.of());

        assertEquals(0, preview.functionCallBranches(),
                "没有实体同时拥有 hostile、未拥有 spawn_afijo_setup 且不满足 Invulnerable:1b");
        assertFalse(preview.invokesFunction());
        ExecuteTrace as = preview.traces().getFirst().children().getFirst();
        assertEquals("as 子命令：" + selector + "，匹配 0 个实体", as.label());
    }

    @Test
    void invocationPredictorReportsInterruptedAsBranchWhenNoCallersMatch() {
        MinecraftContext context = new MinecraftContext();
        var storage = context.storage();
        var scoreboard = context.scoreboard();
        Function<String, List<String>> tagResolver = tag -> List.of("minecraft:pig");
        String command = "execute as @e[type=#demo:animals] run function demo:foo";

        assertFalse(CommandInvocationPredictor.willInvokeFunction(command, storage, scoreboard,
                List.of(), TargetSelector.Source.ORIGIN, tagResolver));
        var preview = CommandInvocationPredictor.preview(command, storage, scoreboard,
                List.of(), TargetSelector.Source.ORIGIN, tagResolver);
        assertFalse(preview.invokesFunction());

        ExecuteTrace root = preview.traces().getFirst();
        assertEquals("execute 执行结果：没有匹配的调用者，执行预演", root.label());
        ExecuteTrace as = root.children().getFirst();
        assertEquals("as 子命令：@e[type=#demo:animals]，匹配 0 个实体", as.label());
        assertEquals(1, as.children().size());
        assertEquals("分支执行中断：后续子命令不执行", as.children().getFirst().label());
        List<String> labels = new ArrayList<>();
        collectTraceLabels(root, labels);
        assertFalse(labels.contains("run 子命令"), labels.toString());
        assertFalse(labels.stream().anyMatch(v -> v.contains("条件已通过")), labels.toString());
    }

    @Test
    void invocationPredictorUsesExecutorSourceForAtSelf() {
        MinecraftContext context = new MinecraftContext();
        var storage = context.storage();
        var scoreboard = context.scoreboard();
        List<NbtCompound> entities = List.of((NbtCompound) SnbtParser.parse(
                "{id:\"minecraft:pig\",Pos:[0.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}"));
        String command = "execute as @s run function demo:foo";

        assertTrue(CommandInvocationPredictor.willInvokeFunction(command, storage, scoreboard,
                entities, new TargetSelector.Source(0, 0, 0, 0), tag -> List.of()));
        assertFalse(CommandInvocationPredictor.willInvokeFunction(command, storage, scoreboard,
                entities, TargetSelector.Source.ORIGIN, tag -> List.of()));
        var preview = CommandInvocationPredictor.preview(command, storage, scoreboard, entities,
                new TargetSelector.Source(0, 0, 0, 0), tag -> List.of());
        assertEquals("as 子命令：@s，匹配 1 个实体",
                preview.traces().getFirst().children().getFirst().label());
    }

    @Test
    void executeRunMirrorPreservesExecutorAtAndPositionedContext() throws IOException {
        String pigUuid = "00000005-0000-0006-0000-000700000008";
        String playerUuid = "00000001-0000-0002-0000-000300000004";
        Path file = Files.createTempFile(tempDir, "mirror-execute-context-", ".mcfunction");
        Files.writeString(file, """
                execute as @e at @s run say hi
                execute as @e[type=minecraft:pig] at @p run say nearest
                execute as @e[type=minecraft:pig] positioned 1 2 3 run say moved
                execute as @e[type=minecraft:cow] run say nobody
                say top
                """, StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:pig\",Pos:[0.0d,64.0d,0.0d],UUID:[I;5,6,7,8]}"),
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:player\",Pos:[10.0d,64.0d,10.0d],UUID:[I;1,2,3,4]}")));
        List<String> mirrored = new ArrayList<>();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null,
                SimulationListener.NOOP, SimulationOptions.defaults(), mirrored::add);

        simulator.run();

        assertEquals(List.of(
                "execute as " + pigUuid + " at " + pigUuid + " run say hi",
                "execute as " + playerUuid + " at " + playerUuid + " run say hi",
                "execute as " + pigUuid + " at " + playerUuid + " run say nearest",
                "execute as " + pigUuid + " positioned 1 2 3 run say moved",
                "say top"), mirrored);
    }

    @Test
    void executeRunMirrorKeepsContextInsideFunctionsAndFunctionConditions() throws IOException {
        String pigUuid = "00000005-0000-0006-0000-000700000008";
        String playerUuid = "00000001-0000-0002-0000-000300000004";
        Path pack = tempDir.resolve("mirror-context-pack");
        writeFunction(pack, "demo:inner", """
                say inside
                execute run say nested
                """);
        writeFunction(pack, "demo:check", """
                say checking
                return 1
                """);
        Path main = writeFunction(pack, "demo:main", """
                execute as @e[type=minecraft:pig] at @p positioned 1 2 3 run function demo:inner
                execute as @e[type=minecraft:pig] if function demo:check run say passed
                """);
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:pig\",Pos:[0.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}"),
                (NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}")));
        List<String> mirrored = new ArrayList<>();
        FunctionSimulator simulator = new FunctionSimulator(context, main, null,
                SimulationListener.NOOP, SimulationOptions.defaults(), mirrored::add);

        simulator.run();

        assertEquals(List.of(
                "execute as " + pigUuid + " at " + playerUuid
                        + " positioned 1 2 3 run say inside",
                "execute as " + pigUuid + " at " + playerUuid
                        + " positioned 1 2 3 run say nested",
                "execute as " + pigUuid + " run say checking",
                "execute as " + pigUuid + " run say passed"), mirrored);
    }

    @Test
    void serverMirrorCommandBoundaryHookRunsBeforeEveryExecutedLine() throws IOException {
        Path pack = tempDir.resolve("mirror-boundary-pack");
        writeFunction(pack, "demo:inner", "say inner\n");
        Path main = writeFunction(pack, "demo:main", """
                say top
                function demo:inner
                """);
        List<String> boundaries = new ArrayList<>();
        ServerCommandMirror mirror = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
            }

            @Override
            public void syncAtCommandBoundary(MinecraftContext context) {
                boundaries.add("boundary");
            }
        };
        FunctionSimulator simulator = new FunctionSimulator(new MinecraftContext(), main, null,
                SimulationListener.NOOP, SimulationOptions.defaults(), mirror);

        simulator.run();

        assertEquals(3, boundaries.size(),
                "顶层命令、function 调用行和函数体内每条命令行执行前都应调用边界钩子");
    }

    @Test
    void executeIfBlockMatchesTypeStatesTagsNbtAndRecordsReferences() throws IOException {
        Path pack = tempDir.resolve("block-condition-pack");
        Files.createDirectories(pack.resolve("data/demo/tags/block"));
        Files.writeString(pack.resolve("data/demo/tags/block/stairs.json"),
                "{\"values\":[\"minecraft:oak_stairs\"]}", StandardCharsets.UTF_8);
        Path main = writeFunction(pack, "demo:main", """
                execute if block 0 64 0 minecraft:stone run say stone
                execute if block 0 64 0 minecraft:dirt run say wrong
                execute unless block 0 64 0 minecraft:dirt run say unless-dirt
                execute if block 1 64 0 minecraft:oak_stairs[facing=north,half=bottom] run say stairs
                execute if block 1 64 0 minecraft:oak_stairs[half=top] run say wrong-state
                execute if block 1 64 0 #demo:stairs run say tagged
                execute if block 2 64 0 minecraft:chest{Items:[]} run say chest
                execute if block 3 64 0 minecraft:chest{Items:[]} run say no-entity
                execute if block 4 64 0 minecraft:stone run say missing
                execute unless block 4 64 0 minecraft:stone run say missing-unless
                """);
        MinecraftContext context = new MinecraftContext();
        context.putBlock(new ReferencedBlock("minecraft:overworld", 0, 64, 0, "minecraft:stone",
                null, Map.of(), ReferencedBlock.BlockEntityState.UNKNOWN, null));
        context.putBlock(new ReferencedBlock("minecraft:overworld", 1, 64, 0,
                "minecraft:oak_stairs", Map.of("facing", "north", "half", "bottom"), Map.of(),
                ReferencedBlock.BlockEntityState.UNKNOWN, null));
        context.putBlock(new ReferencedBlock("minecraft:overworld", 2, 64, 0, "minecraft:chest",
                null, Map.of(), ReferencedBlock.BlockEntityState.PRESENT,
                (NbtCompound) SnbtParser.parse("{id:\"minecraft:chest\",Items:[]}")));
        context.putBlock(new ReferencedBlock("minecraft:overworld", 3, 64, 0, "minecraft:chest",
                null, Map.of(), ReferencedBlock.BlockEntityState.ABSENT, null));
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, main, null, recorder,
                SimulationOptions.defaults());

        simulator.run();

        assertEquals(List.of("stone", "unless-dirt", "stairs", "tagged", "chest"),
                recorder.says);
        ReferencedBlock stone = context.block("minecraft:overworld", 0, 64, 0);
        assertEquals(Boolean.TRUE, stone.typeChecks().get("minecraft:stone"));
        assertEquals(Boolean.FALSE, stone.typeChecks().get("minecraft:dirt"));
        ReferencedBlock missing = context.block("minecraft:overworld", 4, 64, 0);
        assertNotNull(missing, "未被预加载的方块坐标也应被记录为引用方块");
        assertNull(missing.type());
        assertNull(missing.states());
        assertTrue(missing.typeChecks().isEmpty());
        assertEquals(ReferencedBlock.BlockEntityState.UNKNOWN, missing.blockEntityState());
    }

    @Test
    void executeIfBlockSupportsFinalConditionRelativeCoordinatesAndFloors() throws IOException {
        Path file = Files.createTempFile(tempDir, "ifblock-final-", ".mcfunction");
        Files.writeString(file,
                "execute positioned 2.9 64.1 -1.1 if block ~ ~ ~ minecraft:stone\n",
                StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        context.putBlock(new ReferencedBlock("minecraft:overworld", 2, 64, -2, "minecraft:stone",
                null, Map.of(), ReferencedBlock.BlockEntityState.UNKNOWN, null));
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults());

        simulator.run();

        assertTrue(recorder.results.getFirst().success());
        assertEquals(1, recorder.results.getFirst().result());
    }

    @Test
    void invocationPredictorEvaluatesBlockConditionsUsingReferencedBlocks() {
        MinecraftContext context = new MinecraftContext();
        context.putBlock(new ReferencedBlock("minecraft:overworld", 0, 64, 0, "minecraft:stone",
                null, Map.of(), ReferencedBlock.BlockEntityState.UNKNOWN, null));
        String trueCommand = "execute if block 0 64 0 minecraft:stone run function demo:foo";
        String falseCommand = "execute if block 0 64 0 minecraft:dirt run function demo:foo";
        String unknownCommand = "execute if block 5 64 0 minecraft:stone run function demo:foo";
        Function<String, List<String>> tagResolver = tag -> List.of();

        assertTrue(CommandInvocationPredictor.willInvokeFunction(trueCommand,
                context.storage(), context.scoreboard(), List.of(), TargetSelector.Source.ORIGIN,
                tag -> List.of(), context.blocks(), tagResolver));
        assertFalse(CommandInvocationPredictor.willInvokeFunction(falseCommand,
                context.storage(), context.scoreboard(), List.of(), TargetSelector.Source.ORIGIN,
                tag -> List.of(), context.blocks(), tagResolver));
        assertTrue(CommandInvocationPredictor.willInvokeFunction(unknownCommand,
                context.storage(), context.scoreboard(), List.of(), TargetSelector.Source.ORIGIN,
                tag -> List.of(), context.blocks(), tagResolver),
                "方块数据不足时应保守询问，而不是断定函数不会执行");

        var preview = CommandInvocationPredictor.preview(trueCommand, context.storage(),
                context.scoreboard(), List.of(), TargetSelector.Source.ORIGIN, tag -> List.of(),
                context.blocks(), tagResolver);
        assertTrue(preview.invokesFunction());
        List<String> labels = new ArrayList<>();
        collectTraceLabels(preview.traces().getFirst(), labels);
        assertTrue(labels.contains("执行维度：minecraft:overworld"), labels.toString());
        assertTrue(labels.contains("方块位置：0 64 0"), labels.toString());
        assertTrue(labels.contains("方块谓词：minecraft:stone"), labels.toString());
        assertTrue(labels.contains("匹配结果：result=1"), labels.toString());
    }

    @Test
    void executeItemsMatchesEquipmentComponentsItemTagsAndReturnsCounts()
            throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(compound("""
                {id:"minecraft:zombie",UUID:[I;1,2,3,4],Pos:[0.0d,0.0d,0.0d],equipment:{mainhand:{id:"minecraft:diamond_sword",count:1,components:{"minecraft:enchantments":{"minecraft:sharpness":3},"minecraft:custom_data":{id:"test:bar"}}},offhand:{id:"minecraft:diamond_sword",count:2},head:{id:"minecraft:golden_helmet",count:1}}}
                """)));
        context.scoreboard().addObjective("test", "dummy");
        context.putBlock(new ReferencedBlock("minecraft:overworld", 0, 0, 0,
                "minecraft:chest", Map.of(), Map.of(),
                ReferencedBlock.BlockEntityState.PRESENT,
                compound("""
                        {id:"minecraft:chest",Items:[{Slot:0b,id:"minecraft:stone",count:5},{Slot:2b,id:"minecraft:diamond_sword",count:1,components:{"minecraft:enchantments":{"minecraft:sharpness":3}}}]}
                        """)));
        Path pack = tempDir.resolve("items-pack");
        Path tag = pack.resolve("data/vm/tags/item/valid_tools.json");
        Files.createDirectories(tag.getParent());
        Files.writeString(tag, "{\"values\":[\"minecraft:diamond_sword\"]}",
                StandardCharsets.UTF_8);
        Run run = runWithPack(context, pack, "data/vm/function/main.mcfunction", """
                execute as @e if items entity @s weapon.mainhand #vm:valid_tools[minecraft:enchantments~[{enchantments:"minecraft:sharpness",levels:{min:3}}]] run tag @s add vmr.enchanted
                execute as @e if entity @s[tag=vmr.enchanted] run say enchanted
                execute if items entity @e weapon.mainhand *[minecraft:custom_data~{id:"test:bar"}] run say custom
                execute store result score #swords test if items entity @e weapon.mainhand #minecraft:swords
                execute store result score #weapon test if items entity @e weapon.* #minecraft:swords
                execute store result score #helmet test if items entity @e armor.* minecraft:golden_helmet
                execute store result score #exact test if items entity @e weapon.mainhand minecraft:diamond_sword[minecraft:enchantments={"minecraft:sharpness":3}]
                execute store result score #stone test if items block 0 0 0 container.0 minecraft:stone
                execute store result score #stoneCount test if items block 0 0 0 container.0 minecraft:stone[count=5]
                execute store result score #unless test unless items entity @e weapon.mainhand minecraft:cobblestone
                execute store result score #enchantedBlock test if items block 0 0 0 container.2 *[minecraft:enchantments~[{enchantments:"minecraft:sharpness",levels:{min:3}}]]
                """);

        assertEquals(List.of("enchanted", "custom"), run.recorder().says,
                run.recorder().errors.toString());
        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());
        assertEquals(0, run.simulator().getFailedCommandCount(),
                run.recorder().errors.toString());
        assertEquals(Integer.valueOf(1), context.scoreboard().get("#swords", "test"));
        assertEquals(Integer.valueOf(3), context.scoreboard().get("#weapon", "test"),
                "weapon.* 应合计主手 1 个和副手 2 个匹配物品");
        assertEquals(Integer.valueOf(1), context.scoreboard().get("#helmet", "test"));
        assertEquals(Integer.valueOf(1), context.scoreboard().get("#exact", "test"));
        assertEquals(Integer.valueOf(5), context.scoreboard().get("#stone", "test"));
        assertEquals(Integer.valueOf(5), context.scoreboard().get("#stoneCount", "test"),
                "if items 的 result 是匹配物品数量之和，而不是槽位数");
        assertEquals(Integer.valueOf(1), context.scoreboard().get("#unless", "test"),
                "unless 成功时 result 固定为 1");
        assertEquals(Integer.valueOf(1), context.scoreboard().get("#enchantedBlock", "test"));
    }

    @Test
    void executeItemsReadsPlayerInventoryHotbarEnderChestAndSumsEntities()
            throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                compound("""
                        {id:"minecraft:player",UUID:[I;1,2,3,4],Pos:[0.0d,0.0d,0.0d],Inventory:[{Slot:0b,id:"minecraft:diamond_pickaxe",count:1},{Slot:9b,id:"minecraft:oak_planks",count:12}],EnderItems:[{Slot:4b,id:"minecraft:emerald",count:3}],equipment:{head:{id:"minecraft:golden_helmet",count:1}}}
                        """),
                compound("""
                        {id:"minecraft:player",UUID:[I;5,6,7,8],Pos:[1.0d,0.0d,0.0d],Inventory:[{Slot:1b,id:"minecraft:diamond_pickaxe",count:2}]}
                        """)));
        context.scoreboard().addObjective("test", "dummy");
        Run run = runWithContext(context, """
                execute store result score #hotbar test if items entity @a hotbar.0 minecraft:diamond_pickaxe
                execute store result score #inventory test if items entity @a inventory.0 minecraft:oak_planks
                execute store result score #ender test if items entity @a enderchest.4 minecraft:emerald
                execute store result score #allPick test if items entity @a hotbar.* minecraft:diamond_pickaxe
                execute store result score #helmet test if items entity @a armor.head minecraft:golden_helmet
                """);

        assertTrue(run.recorder().errors.isEmpty(), run.recorder().errors.toString());
        assertEquals(Integer.valueOf(1), context.scoreboard().get("#hotbar", "test"));
        assertEquals(Integer.valueOf(12), context.scoreboard().get("#inventory", "test"),
                "inventory.0 对应玩家 NBT 的 Slot 9");
        assertEquals(Integer.valueOf(3), context.scoreboard().get("#ender", "test"));
        assertEquals(Integer.valueOf(3), context.scoreboard().get("#allPick", "test"),
                "多个实体和多个槽位的匹配数量应相加");
        assertEquals(Integer.valueOf(1), context.scoreboard().get("#helmet", "test"));
    }

    @Test
    void numericProviderInsideExecuteRunHasRecursiveCalculationTree() throws IOException {
        Run run = run("""
                data modify storage t:d n set value 4
                execute unless data storage t:d {break_0:1} run data modify storage t:d n set compute default integer {"type":"add","inputs":[{"type":"storage","storage":"t:d","path":"n"},{"type":"constant","value":1}]}
                """);
        assertEquals(new io.github.bxwbb.storage.NbtInt(5), root(run, "t:d").require("n"));
        List<ExecuteTrace> traces = run.recorder().executeTraces.get(1);
        List<String> labels = new ArrayList<>();
        collectTraceLabels(traces.getFirst(), labels);
        for (String expected : List.of(
                "execute 执行结果：成功，result=1",
                "unless 子命令：通过",
                "NBT 存储：t:d", "匹配模式：{break_0:1}", "匹配结果：result=0",
                "run 子命令",
                "数值提供器计算树：整数 → 5",
                "add：整数求和",
                "输入 1", "输入 2", "NBT 存储：t:d", "路径：n", "常量", "类型：常量", "值：1", "结果：5")) {
            assertTrue(labels.contains(expected), "缺少计算树节点：" + expected + "；实际=" + labels);
        }
        assertTrue(labels.stream().anyMatch(label -> label.startsWith(
                "运行命令：data modify storage t:d n set compute default integer ")), labels.toString());
    }

    @Test
    void numericStorageProviderResolvesUnnamespacedIdToMinecraft() throws IOException {
        Run run = run("""
                data modify storage minecraft:__memory__ n set value 4
                execute unless data storage minecraft:__memory__ {break_0:1} run data modify storage minecraft:__memory__ n set compute default integer {"type":"add","inputs":[{"type":"storage","storage":"__memory__","path":"n"},{"type":"constant","value":1}]}
                """);
        assertEquals(new io.github.bxwbb.storage.NbtInt(5), root(run, "minecraft:__memory__").require("n"));
        List<String> labels = new ArrayList<>();
        collectTraceLabels(run.recorder().executeTraces.get(1).getFirst(), labels);
        for (String expected : List.of(
                "execute 执行结果：成功，result=1",
                "unless 子命令：通过",
                "NBT 存储：minecraft:__memory__", "匹配模式：{break_0:1}", "匹配结果：result=0",
                "数值提供器计算树：整数 → 5",
                "add：整数求和", "NBT 存储：__memory__", "路径：n", "结果：4", "值：1", "结果：5")) {
            assertTrue(labels.contains(expected), "缺少节点：" + expected + "；实际=" + labels);
        }
    }

    @Test
    void tellrawEvaluatesTextComponentsTranslationScoresAndStorageNbt() throws IOException {
        Run run = run("""
                data modify storage demo:data name set value "Steve"
                data modify storage demo:data message set value '{"text":"Hello","color":"green"}'
                data modify storage demo:data nums set value [1,2]
                scoreboard objectives add points dummy
                scoreboard players set Alice points 42
                tellraw @a {"text":"Hello ","color":"gold","extra":[{"text":"world","bold":true}]}
                tellraw @s {"translate":"chat.type.text","with":[{"text":"Steve"},{"text":"Hi"}]}
                tellraw @s {"translate":"demo.greeting","fallback":"Hello %2$s, %1$s!","with":[3,5]}
                tellraw @s {"score":{"name":"Alice","objective":"points"}}
                tellraw @s ["/",{"nbt":"name","storage":"demo:data"},"/",{"selector":"@s"},"/",{"keybind":"key.jump"}]
                tellraw @s {"nbt":"message","storage":"demo:data","interpret":true}
                tellraw @s {"type":"translatable","translate":"custom.key","fallback":"[%s]","with":["typed"]}
                tellraw @s {"nbt":"nums[]","storage":"demo:data","separator":" | "}
                """);
        assertEquals(List.of(
                "Hello world",
                "<Steve> Hi",
                "Hello 5, 3!",
                "42",
                "/Steve/@s/key.jump",
                "Hello",
                "[typed]",
                "1 | 2"), run.recorder().says);
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
    }

    @Test
    void tellrawSendsToServerBeforeLoggingInfoLevelFormattedSimulationText() throws IOException {
        Path file = Files.createTempFile(tempDir, "tellraw-order-", ".mcfunction");
        Files.writeString(file, "tellraw @a {\"text\":\"Hello \",\"color\":\"gold\","
                + "\"extra\":[{\"text\":\"World\",\"bold\":true}]}\n", StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of((NbtCompound) SnbtParser.parse(
                "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}")));
        List<String> events = new ArrayList<>();
        List<FormattedText> outputs = new ArrayList<>();
        List<CommandResult> results = new ArrayList<>();
        ServerCommandMirror mirror = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
                events.add("send:" + command);
            }
        };
        SimulationListener listener = new SimulationListener() {
            @Override
            public void onFormattedTellraw(String targets, FormattedText message,
                                           SourceLocation location) {
                outputs.add(message);
                events.add("log:" + message.plain());
            }

            @Override
            public void afterCommand(CommandCall call, CommandResult result) {
                results.add(result);
            }
        };
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, listener,
                SimulationOptions.defaults(), mirror);

        simulator.run();

        assertEquals(2, events.size(), events.toString());
        assertTrue(events.get(0).startsWith("send:tellraw @a "), events.toString());
        assertEquals("log:[0:0:0#0] Hello World", events.get(1));
        FormattedText output = outputs.getFirst();
        assertEquals(Integer.valueOf(SimulationOutputLevel.INFO.backgroundColor()),
                output.styleAt(0).bgRgb(), "tellraw 输出时间戳应使用信息级蓝色背景");
        assertEquals(Integer.valueOf(0xFFAA00),
                output.styleAt(output.plain().indexOf("Hello")).rgb());
        assertTrue(output.styleAt(output.plain().indexOf("World")).bold());
        assertTrue(results.getFirst().success());
    }

    @Test
    void tellrawServerSendFailureSkipsSimulatedLog() throws IOException {
        Path file = Files.createTempFile(tempDir, "tellraw-failure-", ".mcfunction");
        Files.writeString(file, "tellraw @a {\"text\":\"never logged\"}\n", StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        List<String> events = new ArrayList<>();
        List<CommandResult> results = new ArrayList<>();
        ServerCommandMirror mirror = new ServerCommandMirror() {
            @Override
            public void mirror(String command) throws IOException {
                events.add("send");
                throw new IOException("server offline");
            }
        };
        SimulationListener listener = new SimulationListener() {
            @Override
            public void onFormattedTellraw(String targets, FormattedText message,
                                           SourceLocation location) {
                events.add("log");
            }

            @Override
            public void afterCommand(CommandCall call, CommandResult result) {
                results.add(result);
            }
        };
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, listener,
                SimulationOptions.defaults(), mirror);

        simulator.run();

        assertEquals(List.of("send"), events);
        assertFalse(results.getFirst().success());
        assertTrue(results.getFirst().error().contains("server offline"),
                results.getFirst().error());
    }

    @Test
    void sayAndTellrawStripJavaFormattingCodesButNotBedrockOnlyCodes() throws IOException {
        String ts = "[0:0:0#0] ";
        Run run = run("""
                say §c红色 §l粗体§r 普通 §g金色
                tellraw @s {"text":"§aGreen","extra":[{"text":"§l Bold"}]}
                """);
        assertEquals(List.of("红色 粗体 普通 §g金色", "Green Bold"), run.recorder().says);
        assertEquals(ts + "[Unknow] 红色 粗体 普通 §g金色", run.recorder().formattedSays.get(0).plain());
        assertEquals(0xFF5555, run.recorder().formattedSays.get(0).styleAt(
                run.recorder().formattedSays.get(0).plain().indexOf("红色")).rgb());
        assertTrue(run.recorder().formattedSays.get(0).styleAt(
                run.recorder().formattedSays.get(0).plain().indexOf("粗体")).bold());
        assertEquals(ts + "Green Bold", run.recorder().formattedSays.get(1).plain());
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
    }

    @Test
    void sayShowsUnknowSenderAndDoesNotInterpretJsonTextComponents() throws IOException {
        Run run = run("""
                say {"text":"hello","color":"red"}
                """);
        assertEquals(List.of("{\"text\":\"hello\",\"color\":\"red\"}"), run.recorder().says);
        assertEquals("[0:0:0#0] [Unknow] {\"text\":\"hello\",\"color\":\"red\"}",
                run.recorder().formattedSays.get(0).plain());
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
    }

    @Test
    void titleCommandsEmitDistinctFormattedEventLinesAndRespectTimes() throws IOException {
        String ts = "[0:0:0#0] ";
        Run run = run("""
                title @a times 5 40 10
                title @a title {"text":"Hello ","color":"#FBBDFF","bold":true,"extra":[{"text":"World","italic":true}]}
                title @s subtitle "§c§lSub"
                title @a actionbar {"translate":"chat.type.text","with":["Steve","Hi"]}
                execute if predicate true run title @a actionbar true
                title @a clear
                title @a reset
                title @a title true
                """);
        List<FormattedText> events = run.recorder().formattedSays;
        assertEquals(8, events.size(), run.recorder().errors.toString());
        assertEquals(ts + "[事件] 设置标题时间（目标=@a，淡入=5，停留=40，淡出=10，持续时间=55 tick）",
                events.get(0).plain());
        assertEquals(ts + "[事件] 发送标题（类型=title，目标=@a，淡入=5，停留=40，淡出=10，持续时间=55 tick） Hello World",
                events.get(1).plain());
        assertEquals(ts + "[事件] 发送标题（类型=subtitle，目标=@s，淡入=10，停留=70，淡出=20，持续时间=100 tick） Sub",
                events.get(2).plain());
        assertEquals(ts + "[事件] 发送标题（类型=actionbar，目标=@a，淡入=5，停留=40，淡出=10，持续时间=55 tick） <Steve> Hi",
                events.get(3).plain());
        assertEquals(ts + "[事件] 发送标题（类型=actionbar，目标=@a，淡入=5，停留=40，淡出=10，持续时间=55 tick） true",
                events.get(4).plain());
        assertEquals(ts + "[事件] 清除标题（目标=@a）", events.get(5).plain());
        assertEquals(ts + "[事件] 重置标题与时间（目标=@a）", events.get(6).plain());
        assertEquals(ts + "[事件] 发送标题（类型=title，目标=@a，淡入=10，停留=70，淡出=20，持续时间=100 tick） true",
                events.get(7).plain());
        FormattedText title = events.get(1);
        assertEquals(0x1565C0, title.styleAt(0).bgRgb());
        assertTrue(title.styleAt(0).bold());
        int eventStart = title.plain().indexOf("[事件]");
        assertEquals(0x3B2E5A, title.styleAt(eventStart).bgRgb());
        assertTrue(title.styleAt(eventStart).bold());
        assertEquals(0xF9E2AF, title.styleAt(eventStart).rgb());
        assertTrue(title.styleAt(title.plain().indexOf("Hello")).bold());
        assertEquals(0xFBBDFF, title.styleAt(title.plain().indexOf("Hello")).rgb());
        assertTrue(title.styleAt(title.plain().indexOf("World")).italic());
        assertEquals(0x3B2E5A, title.styleAt(title.plain().indexOf("World")).bgRgb());
        String ansi = title.toAnsi();
        assertTrue(ansi.contains("48;2;21;101;192"), ansi);
        assertTrue(ansi.contains("48;2;59;46;90"), ansi);
        assertTrue(ansi.contains("38;2;251;189;255"), ansi);
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
    }

    @Test
    void maxCommandSequenceLengthLimitsOnlyFunctionExecutionChains() throws IOException {
        Path pack = Files.createTempDirectory(tempDir, "sequence-limit-");
        Path main = pack.resolve("data/demo/function/main.mcfunction");
        Path child = pack.resolve("data/demo/function/lib/child.mcfunction");
        Files.createDirectories(main.getParent());
        Files.createDirectories(child.getParent());
        Files.writeString(main, "say one\nsay two\nfunction demo:lib/child\nsay never\n", StandardCharsets.UTF_8);
        Files.writeString(child, "say three\nsay four\n", StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        context.load(context.snapshot().withGameRule("max_command_sequence_length", GameRuleValue.of(3)));
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, main, pack, recorder,
                SimulationOptions.defaults());
        SimulationLimitException error = org.junit.jupiter.api.Assertions.assertThrows(
                SimulationLimitException.class, simulator::run);
        assertTrue(error.getMessage().contains("max_command_sequence_length"), error.getMessage());
        assertTrue(error.getMessage().contains("仅实现函数执行链"), error.getMessage());
        assertTrue(error.getMessage().contains("命令方块链未实现"), error.getMessage());
        assertEquals(3, simulator.getExecutedCommandCount());
        assertEquals(List.of("one", "two"), recorder.says);
    }

    @Test
    void maxCommandForksLimitsMultiTargetFunctionTagContexts() throws IOException {
        Path pack = Files.createTempDirectory(tempDir, "fork-limit-");
        Path functionDir = pack.resolve("data/demo/function/lib");
        Path tagDir = pack.resolve("data/demo/tags/function");
        Files.createDirectories(functionDir);
        Files.createDirectories(tagDir);
        Path main = pack.resolve("data/demo/function/main.mcfunction");
        Files.writeString(main, "function #demo:many\nsay after\n", StandardCharsets.UTF_8);
        Files.writeString(functionDir.resolve("a.mcfunction"), "say a\n", StandardCharsets.UTF_8);
        Files.writeString(functionDir.resolve("b.mcfunction"), "say b\n", StandardCharsets.UTF_8);
        Files.writeString(functionDir.resolve("c.mcfunction"), "say c\n", StandardCharsets.UTF_8);
        Files.writeString(tagDir.resolve("many.json"),
                "{\"values\":[\"demo:lib/a\",\"demo:lib/b\",\"demo:lib/c\"]}", StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        context.load(context.snapshot().withGameRule("max_command_forks", GameRuleValue.of(2)));
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, main, pack, recorder,
                SimulationOptions.defaults());
        SimulationLimitException error = org.junit.jupiter.api.Assertions.assertThrows(
                SimulationLimitException.class, simulator::run);
        assertTrue(error.getMessage().contains("max_command_forks"), error.getMessage());
        assertTrue(error.getMessage().contains("函数标签多目标调用"), error.getMessage());
        assertEquals(List.of("a", "b"), recorder.says);
        assertEquals(true, context.gameRule("max_command_forks").type() == GameRuleType.INTEGER);
    }

    @Test
    void gameruleQueriesAndSetsBooleanAndIntegerRulesWithValidation() throws IOException {
        Run run = run("""
                gamerule keep_inventory
                gamerule keep_inventory true
                gamerule keep_inventory
                gamerule random_tick_speed 5
                gamerule random_tick_speed
                execute store result storage demo:data rule_result int 1 run gamerule keep_inventory
                """);
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertEquals(true, run.context().gameRule("keep_inventory").asBoolean());
        assertEquals(5, run.context().gameRule("random_tick_speed").asInteger());
        assertEquals(1, ((io.github.bxwbb.storage.NbtInt) run.context().storage()
                .findRoot("demo:data").get("rule_result")).value());
        assertEquals(List.of(
                "Gamerule keep_inventory is currently set to: false",
                "Gamerule keep_inventory is now set to: true",
                "Gamerule keep_inventory is currently set to: true",
                "Gamerule random_tick_speed is now set to: 5",
                "Gamerule random_tick_speed is currently set to: 5",
                "Gamerule keep_inventory is currently set to: true"), run.recorder().says);
        for (CommandResult result : run.recorder().results) {
            assertTrue(result.success());
            assertEquals(1, result.result());
        }

        Run invalid = run("""
                gamerule keep_inventory maybe
                gamerule random_tick_speed true
                gamerule random_tick_speed 2147483648
                gamerule not_a_rule
                gamerule keepInventory true
                """);
        assertEquals(5, invalid.simulator().getFailedCommandCount(), invalid.recorder().errors.toString());
        assertEquals(false, invalid.context().gameRule("keep_inventory").asBoolean());
        assertEquals(3, invalid.context().gameRule("random_tick_speed").asInteger());
        assertTrue(invalid.recorder().errors.get(0).contains("boolean"), invalid.recorder().errors.toString());
        assertTrue(invalid.recorder().errors.get(1).contains("32-bit integer"), invalid.recorder().errors.toString());
        assertTrue(invalid.recorder().errors.get(2).contains("32-bit integer"), invalid.recorder().errors.toString());
        assertTrue(invalid.recorder().errors.get(3).contains("Unknown game rule"), invalid.recorder().errors.toString());
        assertTrue(invalid.recorder().errors.get(4).contains("Unknown game rule"), invalid.recorder().errors.toString());
    }

    @Test
    void mirrorsSuccessfulFinalCommandsIncludingFunctionsNestedExecuteAndMacros() throws IOException {
        Path pack = tempDir.resolve("mirror-pack");
        writeFunction(pack, "test:inner", """
                scoreboard players   set Alice pts 10
                gamerule keep_inventory true
                return run scoreboard players get Alice pts
                """);
        writeFunction(pack, "test:macro", "$say $(message)");
        Path main = writeFunction(pack, "test:main", """
                say mirrored too
                scoreboard objectives add pts dummy
                function test:inner
                function test:macro {message:"macro expanded"}
                execute if score Alice pts matches 10 run scoreboard players add Alice pts 2
                execute if score Alice pts matches 0 run gamerule random_tick_speed 5
                execute store result storage test:data n int 1 run gamerule random_tick_speed
                gamerule keep_inventory maybe
                scoreboard players get Alice pts
                """);
        MinecraftContext context = new MinecraftContext();
        Recorder recorder = new Recorder();
        List<String> mirrored = new ArrayList<>();
        FunctionSimulator simulator = new FunctionSimulator(context, main, pack, recorder,
                SimulationOptions.defaults(), mirrored::add);

        simulator.run();

        assertEquals(List.of(
                "say mirrored too",
                "scoreboard objectives add pts dummy",
                "scoreboard players   set Alice pts 10",
                "gamerule keep_inventory true",
                "scoreboard players get Alice pts",
                "say macro expanded",
                "scoreboard players add Alice pts 2",
                "gamerule random_tick_speed",
                "scoreboard players get Alice pts"), mirrored);
        assertEquals(1, simulator.getFailedCommandCount(), recorder.errors.toString());
        assertTrue(recorder.errors.getFirst().contains("boolean"), recorder.errors.toString());
        assertTrue(context.gameRule("keep_inventory").asBoolean());
    }

    @Test
    void mirrorFailureIsReportedAsCommandErrorAfterLocalExecution() throws IOException {
        Path directory = Files.createTempDirectory(tempDir, "mirror-error-");
        Path file = directory.resolve("main.mcfunction");
        Files.writeString(file, "gamerule keep_inventory true\n", StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        Recorder recorder = new Recorder();
        List<String> mirrored = new ArrayList<>();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults(), command -> {
                    mirrored.add(command);
                    throw new IOException("server offline");
                });

        simulator.run();

        assertEquals(List.of("gamerule keep_inventory true"), mirrored);
        assertEquals(1, simulator.getFailedCommandCount());
        assertTrue(recorder.errors.getFirst().contains("server offline"), recorder.errors.toString());
        assertTrue(context.gameRule("keep_inventory").asBoolean(),
                "the local rule is applied before mirroring fails");
    }

    @Test
    void skipUnparsableLinesOptionStillRejectsTheWholeMainFunction() throws IOException {
        String source = "say before\nsetblock ~ ~ ~ stone\nsay after\n";

        FunctionParseException exception = assertThrows(FunctionParseException.class,
                () -> run(source, SimulationOptions.defaults().withSkipUnparsableLines(true)));
        assertTrue(exception.getMessage().contains("setblock"), exception.getMessage());
        assertThrows(FunctionParseException.class, () -> run(source));
    }

    @Test
    void skipUnparsableLinesOptionStillRejectsBadCalleesAndExpandedMacros() throws IOException {
        Path pack = tempDir.resolve("skip-pack");
        writeFunction(pack, "demo:lib/helper",
                "say helper-before\nsetblock ~ ~ ~ stone\nsay helper-after\n");
        writeFunction(pack, "demo:lib/macro",
                "$say macro-$(value)\n$setblock ~ ~ ~ $(block)\n");
        writeFunction(pack, "demo:main", """
                function demo:lib/helper
                function demo:lib/macro {value:1,block:"stone"}
                say main-after
                """);

        Run run = runPack(pack, "demo:main", SimulationOptions.defaults().withSkipUnparsableLines(true));

        assertEquals(List.of("main-after"), run.recorder().says);
        assertEquals(2, run.simulator().getFailedCommandCount());
        assertEquals(2, run.recorder().errors.size());
        assertTrue(run.recorder().errors.get(0).contains("demo:lib/helper"), run.recorder().errors.toString());
        assertTrue(run.recorder().errors.get(0).contains("无法解析"), run.recorder().errors.toString());
        assertTrue(run.recorder().errors.get(1).contains("demo:lib/macro"), run.recorder().errors.toString());
        assertTrue(run.recorder().errors.get(1).contains("无法解析"), run.recorder().errors.toString());
    }

    @Test
    void commentsOnlyStartWhenHashIsTheFirstCharacterOfALine() throws IOException {
        Run comments = run("""
                # line-start comment
                #second comment
                say kept # this is still part of say's message
                """);
        assertEquals(0, comments.simulator().getFailedCommandCount(), comments.recorder().errors.toString());
        assertEquals(List.of("kept # this is still part of say's message"), comments.recorder().says);
        assertThrows(FunctionParseException.class, () -> run(" # leading whitespace is not a comment\nsay never\n"));
        assertThrows(FunctionParseException.class, () -> run("data get storage t:d n # trailing hash is not a comment\n"));
    }

    @Test
    void runLoadsDatapackDimensionsIntoGameContext() throws IOException {
        Path pack = tempDir.resolve("dimension-pack");
        writeFunction(pack, "demo:main", "say hi\n");
        Path dimensionFile = pack.resolve("data/demo/dimension/void.json");
        Files.createDirectories(dimensionFile.getParent());
        Files.writeString(dimensionFile, """
                {"type":"demo:void_type","generator":{"type":"minecraft:debug"}}
                """, StandardCharsets.UTF_8);

        Run run = runPack(pack, "demo:main", SimulationOptions.defaults());

        DimensionDefinition custom = run.context().dimension("demo:void");
        assertNotNull(custom);
        assertEquals("demo:void_type", ((NbtString) custom.definition().get("type")).value());
        assertEquals(4, run.context().dimensions().size());
        assertNotNull(run.context().dimension("minecraft:overworld"));
    }

    private static MinecraftContext teleportFacingContext() {
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:player\",Pos:[10.0d,64.0d,0.0d],Rotation:[10.0f,20.0f],"
                        + "UUID:[I;1,2,3,4]}"),
                entity("{id:\"minecraft:pig\",Pos:[0.0d,64.0d,0.0d],Rotation:[5.0f,6.0f],"
                        + "UUID:[I;2,3,4,5]}")));
        return context;
    }

    private static void assertEntityTransform(NbtCompound entity, double x, double y, double z,
                                              double yaw, double pitch) {
        double[] position = TargetSelector.position(entity);
        assertEquals(x, position[0], 1e-6);
        assertEquals(y, position[1], 1e-6);
        assertEquals(z, position[2], 1e-6);
        double[] rotation = TargetSelector.rotation(entity);
        assertEquals(yaw, rotation[0], 1e-4);
        assertEquals(pitch, rotation[1], 1e-4);
    }

    private static NbtCompound entity(String snbt) {
        return (NbtCompound) SnbtParser.parse(snbt);
    }
}
