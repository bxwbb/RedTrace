package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TargetSelectorTest {
    @TempDir
    Path tempDir;

    private static NbtCompound entity(String snbt) {
        return (NbtCompound) SnbtParser.parse(snbt);
    }

    private static List<NbtCompound> entities() {
        return List.of(
                entity("{id:\"minecraft:pig\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,0,0,0],Tags:[\"farm\"],data:{owner:\"Alice\"}}"),
                entity("{id:\"minecraft:cow\",Pos:[10.0d,0.0d,0.0d],UUID:[I;2,0,0,0],Tags:[\"farm\",\"animal\"]}"),
                entity("{id:\"minecraft:player\",Pos:[2.0d,0.0d,0.0d],UUID:[I;3,0,0,0],CustomName:\"Alice\"}"),
                entity("{id:\"minecraft:player\",Pos:[20.0d,0.0d,0.0d],UUID:[I;4,0,0,0],CustomName:\"Bob\"}"));
    }

    private static List<Integer> indexes(List<TargetSelector.Target> targets) {
        List<Integer> result = new ArrayList<>();
        for (TargetSelector.Target target : targets) result.add(target.index());
        return result;
    }

    @Test
    void selectorVariablesAndDistancePositionNbtTypeSortLimit() {
        List<NbtCompound> entities = entities();
        TargetSelector.Source origin = TargetSelector.Source.ORIGIN;
        assertEquals(List.of(0, 1, 2, 3), indexes(TargetSelector.select("@e", entities, origin)));
        assertEquals(List.of(2, 3), indexes(TargetSelector.select("@a", entities, origin)));
        assertEquals(List.of(2), indexes(TargetSelector.select("@p", entities, origin)));
        assertEquals(List.of(0, 2), indexes(TargetSelector.select("@e[distance=..5]", entities, origin)));
        assertEquals(List.of(1, 3), indexes(TargetSelector.select("@e[distance=3..]", entities, origin)));
        assertEquals(List.of(1), indexes(TargetSelector.select("@e[type=cow]", entities, origin)));
        assertEquals(List.of(1, 2, 3), indexes(TargetSelector.select("@e[type=!minecraft:pig]", entities, origin)));
        assertEquals(List.of(0), indexes(TargetSelector.select("@e[nbt={data:{owner:\"Alice\"}}]", entities, origin)));
        assertEquals(List.of(0, 2), indexes(TargetSelector.select(
                "@e[x=0,y=0,z=0,dx=5,dy=0,dz=0]", entities, origin)));
        assertEquals(List.of(1, 3), indexes(TargetSelector.select(
                "@e[x=10,y=0,z=0,dx=10,dy=0,dz=0]", entities, origin)));
        assertEquals(List.of(0, 2), indexes(TargetSelector.select(
                "@e[sort=nearest,limit=2]", entities, origin)));
        assertEquals(List.of(3), indexes(TargetSelector.select(
                "@a[sort=furthest,limit=1]", entities, origin)));
        assertEquals(List.of(0), indexes(TargetSelector.select("@s", entities, origin.withExecutor(0))));
        assertTrue(TargetSelector.select("@s", entities, origin).isEmpty());
        assertEquals(1, TargetSelector.select("@r", entities, origin).size());
        assertEquals(2, TargetSelector.parse("@r[limit=2]").select(
                List.of(entity("{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d]}"),
                        entity("{id:\"minecraft:player\",Pos:[1.0d,0.0d,0.0d]}"),
                        entity("{id:\"minecraft:player\",Pos:[2.0d,0.0d,0.0d]}")),
                origin).size());
        assertTrue(TargetSelector.parse("@e[distance=..1]").select(entities,
                new TargetSelector.Source(10, 0, 0, -1)).stream().anyMatch(target -> target.index() == 1));
        CommandExecutionException unsupported = assertThrows(CommandExecutionException.class,
                () -> TargetSelector.parse("@e[name=Alice]"));
        assertTrue(unsupported.getMessage().contains("name"), unsupported.getMessage());
        assertFalse(TargetSelector.isSelector("Alice"));
    }

    @Test
    void selectorTeamFiltersSupportMembershipNegationAndRepeatedConditions() {
        List<NbtCompound> entities = entities();
        TargetSelector.Source origin = TargetSelector.Source.ORIGIN;
        List<TargetSelector.Target> all = TargetSelector.select("@e", entities, origin);
        Teams teams = new Teams();
        teams.addTeam("red", "Red Team");
        teams.addTeam("blue", "Blue Team");
        teams.join("red", List.of(FunctionSimulator.scoreHolderKey(all.get(0)),
                FunctionSimulator.scoreHolderKey(all.get(2))));
        teams.join("blue", List.of(FunctionSimulator.scoreHolderKey(all.get(1))));

        assertEquals(List.of(0, 2), indexes(TargetSelector.select(
                "@e[team=red]", entities, origin, tag -> List.of(), null, teams)));
        assertEquals(List.of(1, 3), indexes(TargetSelector.select(
                "@e[team=!red]", entities, origin, tag -> List.of(), null, teams)),
                "反选应包含其他团队成员与没有团队的实体");
        assertEquals(List.of(1), indexes(TargetSelector.select(
                "@e[team=blue]", entities, origin, tag -> List.of(), null, teams)));
        assertTrue(TargetSelector.select(
                "@e[team=green]", entities, origin, tag -> List.of(), null, teams).isEmpty());
        assertEquals(List.of(0, 2), indexes(TargetSelector.select(
                "@e[team=red,team=!blue]", entities, origin, tag -> List.of(), null, teams)),
                "重复 team 条件必须全部满足");
        assertThrows(CommandExecutionException.class,
                () -> TargetSelector.parse("@e[team=!]"));
    }

    @Test
    void invocationPredictorUsesTeamsForTeamSelectors() {
        MinecraftContext context = new MinecraftContext();
        List<NbtCompound> entities = List.of(
                entity("{id:\"minecraft:player\",UUID:[I;1,2,3,4]}"),
                entity("{id:\"minecraft:pig\",UUID:[I;5,6,7,8]}"));
        context.entities(entities);
        context.teams().addTeam("red", null);
        context.teams().join("red", List.of(FunctionSimulator.scoreHolderKey(
                TargetSelector.select("@e[type=pig]", context.entities(),
                        TargetSelector.Source.ORIGIN).getFirst())));
        java.util.function.Function<String, List<String>> noTags = tag -> List.of();
        String matched = "execute as @e[team=red] run function demo:foo";
        String noMatch = "execute as @e[team=blue] run function demo:foo";

        assertTrue(CommandInvocationPredictor.willInvokeFunction(matched,
                context.storage(), context.scoreboard(), context.entities(),
                TargetSelector.Source.ORIGIN, noTags, List.of(), noTags, null, context.teams()));
        assertFalse(CommandInvocationPredictor.willInvokeFunction(noMatch,
                context.storage(), context.scoreboard(), context.entities(),
                TargetSelector.Source.ORIGIN, noTags, List.of(), noTags, null, context.teams()));
    }

    @Test
    void selectorsSupportEntityScoreboardTagsAndNegatedEntityTypeTags() {
        List<NbtCompound> entities = entities();
        var parsed = TargetSelector.parse("@e[type=!#luisb1202:no_hostil,tag=!spawn_afijo_setup,nbt=!{Invulnerable:1b}]");
        java.util.function.Function<String, List<String>> resolver = tag -> {
            if (tag.equals("luisb1202:no_hostil")) return List.of("minecraft:pig", "minecraft:cow");
            throw new CommandExecutionException("missing " + tag);
        };
        assertEquals(List.of(2, 3), indexes(parsed.select(entities, TargetSelector.Source.ORIGIN, resolver)),
                "type=!#tag 应排除标签中的 pig/cow，保留其余实体");
        assertEquals(List.of(1), indexes(TargetSelector.select("@e[tag=animal]", entities, TargetSelector.Source.ORIGIN)));
        assertEquals(List.of(1), indexes(TargetSelector.select("@e[tag=!spawn_afijo_setup,type=cow]", entities,
                TargetSelector.Source.ORIGIN)));
    }

    @Test
    void repeatedTagNbtAndTypeConditionsAreAllAnded() {
        List<NbtCompound> tagEntities = List.of(
                entity("{id:\"minecraft:pig\",Tags:[\"hostile\"]}"),
                entity("{id:\"minecraft:pig\",Tags:[\"hostile\",\"spawn_afijo_setup\"]}"),
                entity("{id:\"minecraft:pig\",Tags:[\"hostile\"],Invulnerable:1b}"),
                entity("{id:\"minecraft:pig\",Tags:[\"other\"]}"),
                entity("{id:\"minecraft:pig\",Tags:[\"other\"],Invulnerable:1b}"));

        assertEquals(List.of(0), indexes(TargetSelector.select(
                        "@e[tag=hostile,tag=!spawn_afijo_setup,nbt=!{Invulnerable:1b}]",
                        tagEntities, TargetSelector.Source.ORIGIN)),
                "两个 tag 和 nbt 必须同时满足，不能只保留最后一个 tag");

        List<NbtCompound> nbtEntities = List.of(
                entity("{id:\"minecraft:pig\",data:{a:1},Invulnerable:0b}"),
                entity("{id:\"minecraft:pig\",data:{a:1},Invulnerable:1b}"),
                entity("{id:\"minecraft:pig\",data:{a:2},Invulnerable:0b}"));
        assertEquals(List.of(0), indexes(TargetSelector.select(
                        "@e[nbt={data:{a:1}},nbt=!{Invulnerable:1b}]",
                        nbtEntities, TargetSelector.Source.ORIGIN)),
                "重复 nbt 条件应同时匹配");

        List<NbtCompound> typeEntities = List.of(
                entity("{id:\"minecraft:pig\"}"),
                entity("{id:\"minecraft:cow\"}"),
                entity("{id:\"minecraft:zombie\"}"));
        assertTrue(TargetSelector.select("@e[type=pig,type=cow]", typeEntities,
                TargetSelector.Source.ORIGIN).isEmpty(),
                "重复 type 条件必须同时满足，pig 不能匹配 type=cow");
        assertEquals(List.of(0), indexes(TargetSelector.select(
                        "@e[type=pig,type=!cow]", typeEntities, TargetSelector.Source.ORIGIN)),
                "正向和反向 type 条件同时成立时才保留 pig");
    }

    @Test
    void nbtSelectorAcceptsInventoryTagKey() {
        List<NbtCompound> entities = List.of(
                entity("{id:\"minecraft:player\",Inventory:[{Slot:-106b,tag:{kalcifer:1}}]}"),
                entity("{id:\"minecraft:player\",Inventory:[{Slot:-106b,tag:{kalcifer:2}}]}"));

        assertEquals(List.of(0), indexes(TargetSelector.select(
                        "@e[nbt={Inventory:[{Slot:-106b,tag:{kalcifer:1}}]}]",
                        entities, TargetSelector.Source.ORIGIN)),
                "选择器 nbt 条件中的 tag 是普通 NBT 键，不应被当作会进入消息模式的 tag 命令");
    }

    @Test
    void selectorScoresFiltersObjectivesRangesRepeatedConditionsAndMissingScores() throws IOException {
        List<NbtCompound> entities = entities();
        TargetSelector.Source origin = TargetSelector.Source.ORIGIN;
        List<TargetSelector.Target> all = TargetSelector.select("@e", entities, origin);
        Scoreboard board = new Scoreboard();
        board.addObjective("foo", "dummy");
        board.addObjective("bar", "dummy");
        String pigKey = FunctionSimulator.scoreHolderKey(all.get(0));
        String cowKey = FunctionSimulator.scoreHolderKey(all.get(1));
        String aliceKey = FunctionSimulator.scoreHolderKey(all.get(2));
        String bobKey = FunctionSimulator.scoreHolderKey(all.get(3));
        board.set(pigKey, "foo", 10);
        board.set(pigKey, "bar", 3);
        board.set(cowKey, "foo", 5);
        board.set(aliceKey, "foo", 10);
        board.set(aliceKey, "bar", 10);
        board.set(bobKey, "foo", 15);

        assertEquals(List.of(0, 2), indexes(TargetSelector.select(
                "@e[scores={foo=10}]", entities, origin, board)));
        assertEquals(List.of(0, 2), indexes(TargetSelector.select(
                "@e[scores={foo=10..12}]", entities, origin, board)));
        assertEquals(List.of(0, 1, 2, 3), indexes(TargetSelector.select(
                "@e[scores={foo=5..}]", entities, origin, board)));
        assertEquals(List.of(1), indexes(TargetSelector.select(
                "@e[scores={foo=..5}]", entities, origin, board)));
        assertEquals(List.of(0), indexes(TargetSelector.select(
                "@e[scores={foo=10,bar=1..5}]", entities, origin, board)),
                "同一个 scores 中的不同记分项必须同时满足");
        assertEquals(List.of(0, 2), indexes(TargetSelector.select(
                "@e[scores={bar=..15}]", entities, origin, board)),
                "没有该记分项分数的实体不应匹配");
        assertTrue(TargetSelector.select(
                "@e[scores={bar=0}]", entities, origin, board).isEmpty(),
                "没有分数不能按 0 分处理");
        assertTrue(TargetSelector.select(
                "@e[scores={foo=10,foo=5}]", entities, origin, board).isEmpty(),
                "同一 scores 内重复的记分项条件必须全部满足");
        assertEquals(List.of(0, 1, 2, 3), indexes(TargetSelector.select(
                "@e[scores={}]", entities, origin, board)), "空 scores 不额外过滤");
        assertTrue(TargetSelector.select(
                "@e[scores={missing=1}]", entities, origin, board).isEmpty(),
                "不存在的记分项不会报错，只是没有实体匹配");

        assertThrows(CommandExecutionException.class,
                () -> TargetSelector.parse("@e[scores={foo=10},scores={bar=3}]"));
        assertThrows(CommandExecutionException.class,
                () -> TargetSelector.parse("@e[scores={foo=8..3}]"));
        assertThrows(CommandExecutionException.class,
                () -> TargetSelector.parse("@e[scores={foo=!10}]"));
        assertThrows(CommandExecutionException.class,
                () -> TargetSelector.parse("@e[scores={foo=2147483648}]"));
        assertThrows(CommandExecutionException.class,
                () -> TargetSelector.parse("@e[scores={bad:name=1}]"));

        MinecraftContext context = new MinecraftContext();
        context.entities(entities);
        Scoreboard contextBoard = context.scoreboard();
        contextBoard.addObjective("foo", "dummy");
        contextBoard.addObjective("bar", "dummy");
        contextBoard.set(pigKey, "foo", 10);
        contextBoard.set(pigKey, "bar", 3);
        contextBoard.set(aliceKey, "foo", 10);
        contextBoard.set(aliceKey, "bar", 10);
        Run run = run(context, """
                execute as @e[scores={foo=10,bar=1..5}] run say selected
                execute if entity @e[scores={foo=10}] run say found
                execute if score @e[scores={foo=10,bar=1..5},limit=1] foo matches 10 run say score-filtered
                data get entity @e[scores={foo=10},limit=1] UUID
                """);
        assertEquals(List.of("selected", "found", "score-filtered"), run.recorder().says,
                run.recorder().errors.toString());
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());

        assertTrue(CommandInvocationPredictor.willInvokeFunction(
                "execute as @e[scores={foo=10}] run function demo:foo",
                context.storage(), context.scoreboard(), context.entities(), origin,
                tag -> List.of(), List.of(), tag -> List.of()),
                "步进预判也必须使用 scores 过滤");
        assertFalse(CommandInvocationPredictor.willInvokeFunction(
                "execute as @e[scores={foo=99}] run function demo:foo",
                context.storage(), context.scoreboard(), context.entities(), origin,
                tag -> List.of(), List.of(), tag -> List.of()));
    }

    @Test
    void gamemodeFiltersPlayersWithRepeatedPositiveAndNegativeConditions() throws IOException {
        List<NbtCompound> entities = List.of(
                entity("{id:\"minecraft:player\",playerGameType:0,Pos:[0.0d,0.0d,0.0d]}"),
                entity("{id:\"minecraft:player\",playerGameType:1,Pos:[1.0d,0.0d,0.0d]}"),
                entity("{id:\"minecraft:player\",playerGameType:2,Pos:[2.0d,0.0d,0.0d]}"),
                entity("{id:\"minecraft:player\",playerGameType:3,Pos:[3.0d,0.0d,0.0d]}"),
                entity("{id:\"minecraft:pig\",playerGameType:0,Pos:[4.0d,0.0d,0.0d]}"),
                entity("{id:\"minecraft:player\",Pos:[5.0d,0.0d,0.0d]}"));
        TargetSelector.Source origin = TargetSelector.Source.ORIGIN;

        assertEquals(List.of(0, 5), indexes(TargetSelector.select(
                "@a[gamemode=survival]", entities, origin)), "缺失 playerGameType 时按生存模式处理");
        assertEquals(List.of(1), indexes(TargetSelector.select(
                "@a[gamemode=creative]", entities, origin)));
        assertEquals(List.of(2), indexes(TargetSelector.select(
                "@a[gamemode=adventure]", entities, origin)));
        assertEquals(List.of(3), indexes(TargetSelector.select(
                "@a[gamemode=spectator]", entities, origin)));
        assertEquals(List.of(1, 3), indexes(TargetSelector.select(
                "@a[gamemode=!survival,gamemode=!adventure]", entities, origin)),
                "多个反选条件必须全部满足");
        assertEquals(List.of(0, 5), indexes(TargetSelector.select(
                "@e[gamemode=survival]", entities, origin)), "gamemode 参数自动过滤非玩家");
        assertEquals(List.of(1, 2, 3), indexes(TargetSelector.select(
                "@e[gamemode=!survival]", entities, origin)),
                "即使使用反选，非玩家目标也不会被选中");

        CommandExecutionException invalid = assertThrows(CommandExecutionException.class,
                () -> TargetSelector.parse("@a[gamemode=default]"));
        assertTrue(invalid.getMessage().contains("gamemode"), invalid.getMessage());

        MinecraftContext context = new MinecraftContext();
        context.entities(entities);
        Run run = run(context, "execute as @a[gamemode=creative] run say creative\n");
        assertEquals(1, run.recorder().says.stream().filter("creative"::equals).count(),
                run.recorder().says.toString());
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
    }

    private record Run(MinecraftContext context, FunctionSimulator simulator, Recorder recorder, CommandResult result) {
    }

    private static final class Recorder implements SimulationListener {
        final List<String> says = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
        final List<String> tellraws = new ArrayList<>();
        final List<CommandResult> results = new ArrayList<>();

        @Override public void onSay(String message, SourceLocation location) { says.add(message); }
        @Override public void onFormattedSay(FormattedText message, SourceLocation location) {
            String plain = message.plain();
            if (plain.startsWith("[0:0:0#0] ")) plain = plain.substring("[0:0:0#0] ".length());
            says.add(plain.startsWith("[Unknow] ") ? plain.substring("[Unknow] ".length()) : plain);
        }
        @Override public void onFormattedTellraw(String targets, FormattedText message, SourceLocation location) {
            tellraws.add(targets + ":" + message.plain().replace("[0:0:0#0] ", ""));
            onFormattedSay(message, location);
        }
        @Override public void afterCommand(CommandCall call, CommandResult result) {
            results.add(result);
            if (result.error() != null) errors.add(result.error());
        }
    }

    private Run run(MinecraftContext context, String source) throws IOException {
        Path file = Files.createTempFile(tempDir, "selector-", ".mcfunction");
        Files.writeString(file, source, StandardCharsets.UTF_8);
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults());
        return new Run(context, simulator, recorder, simulator.run());
    }

    @Test
    void tellrawTitleScoreboardAndExecuteUseResolvedSelectorTargets() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(entities());
        Run run = run(context, """
                tellraw @a {"text":"hello"}
                scoreboard objectives add pts dummy
                scoreboard players set @e[type=pig,limit=1] pts 7
                execute store result storage demo:data recipients int 1 run tellraw @a {"text":"counted"}
                execute as @a at @s run say player
                execute as @e[type=pig] run tellraw @s {"text":"oink"}
                execute if entity @e[type=pig,nbt={data:{owner:"Alice"}}] run say found
                execute positioned 10 0 0 if entity @e[type=cow,distance=..1] run say cow
                """);
        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertTrue(run.recorder().tellraws.contains("@a:hello"), run.recorder().tellraws.toString());
        assertTrue(run.recorder().says.contains("hello"));
        assertTrue(run.recorder().says.contains("counted"));
        assertEquals(1, run.recorder().says.stream().filter("counted"::equals).count(),
                "tellraw @a 应只输出一次，但接收者数量为 2");
        assertTrue(run.recorder().says.stream().filter("player"::equals).count() == 2,
                "execute as @a 应对两个玩家分支各执行一次 say");
        assertTrue(run.recorder().tellraws.stream().anyMatch(item -> item.endsWith(":oink")));
        assertTrue(run.recorder().says.contains("found"));
        assertTrue(run.recorder().says.contains("cow"));

        TargetSelector.Target pig = TargetSelector.select("@e[type=pig,limit=1]", context.entities(),
                TargetSelector.Source.ORIGIN).getFirst();
        String pigKey = FunctionSimulator.scoreHolderKey(pig);
        assertEquals(7, context.scoreboard().get(pigKey, "pts"));
        assertEquals(2, ((io.github.bxwbb.storage.NbtInt) context.storage()
                .findRoot("demo:data").get("recipients")).value());
    }

    @Test
    void executeEvaluatesAllBranchesBeforeAnyRunCommand() throws IOException {
        MinecraftContext context = new MinecraftContext();
        context.entities(entities());
        Run branches = run(context, """
                scoreboard objectives add pts dummy
                scoreboard players set Bob pts 0
                execute as @a if score Bob pts matches 0 run scoreboard players add Bob pts 1
                """);
        assertEquals(0, branches.simulator().getFailedCommandCount(), branches.recorder().errors.toString());
        CommandResult lastExecute = branches.recorder().results.getLast();
        assertTrue(lastExecute.success(), lastExecute.toString());
        assertEquals(2, lastExecute.result(),
                "两个 @a 分支都应在任何 run 前看到 Bob=0，因此各执行一次加 1；实际 Bob="
                        + context.scoreboard().get("Bob", "pts") + " result=" + lastExecute);
        assertEquals(2, context.scoreboard().get("Bob", "pts"));

        MinecraftContext storeContext = new MinecraftContext();
        storeContext.entities(entities());
        Run stored = run(storeContext, """
                scoreboard objectives add pts dummy
                scoreboard players set Bob pts 0
                execute store result score Bob pts run scoreboard players set Bob pts 7
                """);
        assertEquals(0, stored.simulator().getFailedCommandCount(), stored.recorder().errors.toString());
        assertEquals(1, storeContext.scoreboard().get("Bob", "pts"),
                "store 在 run 之后写入结果，run 设置的 7 被 store 的结果 1 覆盖");
    }

    @Test
    void executeAsResolvesNegatedEntityTypeTagScoreboardTagAndNbt() throws IOException {
        Path pack = Files.createTempDirectory(tempDir, "as-tag-pack-");
        Path main = pack.resolve("data/luisb1202/function/main.mcfunction");
        Path setup = pack.resolve("data/luisb1202/function/afijos/setup_spawn.mcfunction");
        Path tagDir = pack.resolve("data/luisb1202/tags/entity_type");
        Files.createDirectories(main.getParent());
        Files.createDirectories(setup.getParent());
        Files.createDirectories(tagDir);
        Files.writeString(main,
                "execute as @e[type=!#luisb1202:no_hostil,tag=!spawn_afijo_setup,nbt=!{Invulnerable:1b}]"
                        + " run function luisb1202:afijos/setup_spawn\n", StandardCharsets.UTF_8);
        Files.writeString(setup, "say spawned\n", StandardCharsets.UTF_8);
        Files.writeString(tagDir.resolve("no_hostil.json"),
                "{\"values\":[\"minecraft:pig\",{\"id\":\"#luisb1202:passive\",\"required\":true}]}",
                StandardCharsets.UTF_8);
        Files.writeString(tagDir.resolve("passive.json"), "{\"values\":[\"minecraft:cow\"]}",
                StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        context.entities(List.of(
                entity("{id:\"minecraft:pig\",Tags:[\"animal\"]}"),
                entity("{id:\"minecraft:cow\",Tags:[\"spawn_afijo_setup\"]}"),
                entity("{id:\"minecraft:cow\"}"),
                entity("{id:\"minecraft:zombie\",Tags:[\"animal\"]}"),
                entity("{id:\"minecraft:pig\",Invulnerable:1b}")));
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, main, pack, recorder,
                SimulationOptions.defaults());
        simulator.run();
        assertEquals(0, simulator.getFailedCommandCount(), recorder.errors.toString());
        assertEquals(List.of("spawned"), recorder.says,
                "pig 被直接列入类型标签、cow 被嵌套标签列入，因此都因 type=! 被排除；只有 zombie 执行函数");
    }

    @Test
    void bundledVanillaEntityTypeTagsExpandNestedProjectiles() throws IOException {
        FunctionSimulator simulator = new FunctionSimulator(
                new MinecraftContext(), tempDir.resolve("vanilla-tag.mcfunction"), null,
                new Recorder(), SimulationOptions.defaults());

        List<String> types = simulator.resolveEntityTypeTag("minecraft:impact_projectiles");
        assertEquals(List.of(
                "minecraft:arrow",
                "minecraft:spectral_arrow",
                "minecraft:firework_rocket",
                "minecraft:snowball",
                "minecraft:fireball",
                "minecraft:small_fireball",
                "minecraft:egg",
                "minecraft:trident",
                "minecraft:dragon_fireball",
                "minecraft:wither_skull",
                "minecraft:wind_charge",
                "minecraft:breeze_wind_charge"), types,
                "内置原版 impact_projectiles 应包含 #minecraft:arrows 展开后的全部类型");

        List<NbtCompound> entities = List.of(
                entity("{id:\"minecraft:arrow\"}"),
                entity("{id:\"minecraft:snowball\"}"),
                entity("{id:\"minecraft:pig\"}"),
                entity("{id:\"minecraft:trident\"}"));
        assertEquals(List.of(0, 1, 3), indexes(TargetSelector.select(
                        "@e[type=#minecraft:impact_projectiles]", entities,
                        TargetSelector.Source.ORIGIN, simulator::resolveEntityTypeTag)),
                "内置标签应能直接用于服务端快照的实体类型匹配");
    }

    @Test
    void dataPackEntityTypeTagsMergeWithVanillaUnlessReplaced() throws IOException {
        Path pack = tempDir.resolve("vanilla-tag-pack");
        Path tag = pack.resolve("data/minecraft/tags/entity_type/impact_projectiles.json");
        Files.createDirectories(tag.getParent());
        Files.writeString(tag, "{\"values\":[\"minecraft:pig\",\"minecraft:cow\"]}",
                StandardCharsets.UTF_8);

        FunctionSimulator merged = new FunctionSimulator(
                new MinecraftContext(), tempDir.resolve("main.mcfunction"), pack,
                new Recorder(), SimulationOptions.defaults());
        List<String> mergedTypes = merged.resolveEntityTypeTag("minecraft:impact_projectiles");
        assertTrue(mergedTypes.contains("minecraft:arrow"),
                "未设置 replace 的数据包标签应追加到原版标签：" + mergedTypes);
        assertTrue(mergedTypes.containsAll(List.of("minecraft:pig", "minecraft:cow")), mergedTypes.toString());

        Files.writeString(tag,
                "{\"replace\":true,\"values\":[\"minecraft:pig\",\"minecraft:cow\"]}",
                StandardCharsets.UTF_8);
        FunctionSimulator replaced = new FunctionSimulator(
                new MinecraftContext(), tempDir.resolve("main.mcfunction"), pack,
                new Recorder(), SimulationOptions.defaults());
        assertEquals(List.of("minecraft:pig", "minecraft:cow"),
                replaced.resolveEntityTypeTag("minecraft:impact_projectiles"),
                "数据包设置 replace:true 时应整体替换原版标签");
    }

    @Test
    void vanillaEntityTypeDisplayNamesOnlyMapWhenUnambiguous() {
        assertEquals(Optional.of("minecraft:arrow"), VanillaEntityTypes.typeForDisplayName("Arrow"));
        assertTrue(VanillaEntityTypes.typeForDisplayName("Wind Charge").isEmpty(),
                "两种清风弹共用 Wind Charge 显示名，不能据此猜测具体类型");
        assertEquals(List.of("minecraft:breeze_wind_charge", "minecraft:wind_charge"),
                VanillaEntityTypes.typesForDisplayName("Wind Charge"));
    }
}
