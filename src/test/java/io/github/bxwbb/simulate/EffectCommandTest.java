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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EffectCommandTest {
    @TempDir
    Path tempDir;

    private static final String PLAYER =
            "{id:\"minecraft:player\",Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}";
    private static final String PIG =
            "{id:\"minecraft:pig\",Pos:[1.0d,0.0d,0.0d],UUID:[I;5,6,7,8]}";
    private static final String PIG2 =
            "{id:\"minecraft:pig\",Pos:[2.0d,0.0d,0.0d],UUID:[I;9,10,11,12]}";
    private static final String ITEM =
            "{id:\"minecraft:item\",Pos:[3.0d,0.0d,0.0d],UUID:[I;13,14,15,16]}";
    private static final String PIG_UUID = "00000005-0000-0006-0000-000700000008";

    private static final class Recorder implements SimulationListener {
        final List<String> errors = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();

        @Override
        public void afterCommand(CommandCall call, CommandResult result) {
            if (result.error() != null) {
                errors.add(result.error());
            }
        }

        @Override
        public void onWarning(String message, SourceLocation location) {
            warnings.add(message);
        }
    }

    private record Run(MinecraftContext context, FunctionSimulator simulator, Recorder recorder) {
    }

    private Run run(MinecraftContext context, String source) throws IOException {
        return run(context, source, ServerCommandMirror.NOOP);
    }

    private Run run(MinecraftContext context, String source, ServerCommandMirror mirror)
            throws IOException {
        Path file = Files.createTempFile(tempDir, "effect-", ".mcfunction");
        Files.writeString(file, source, StandardCharsets.UTF_8);
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(
                context, file, null, recorder, SimulationOptions.defaults(), mirror);
        simulator.run();
        return new Run(context, simulator, recorder);
    }

    private static MinecraftContext context(String... entities) {
        MinecraftContext context = new MinecraftContext();
        List<NbtCompound> list = new ArrayList<>();
        for (String snbt : entities) {
            list.add((NbtCompound) SnbtParser.parse(snbt));
        }
        context.entities(list);
        return context;
    }

    private static NbtCompound entity(MinecraftContext context, String uuid) {
        for (NbtCompound candidate : context.entities()) {
            if (FunctionSimulator.scoreHolderKey(new TargetSelector.Target(0, candidate, 0))
                    .equals(uuid)) {
                return candidate;
            }
        }
        throw new AssertionError("找不到实体：" + uuid);
    }

    private static NbtCompound entityOfType(MinecraftContext context, String type) {
        for (NbtCompound candidate : context.entities()) {
            if (candidate.get("id") instanceof NbtString id && id.value().equals(type)) {
                return candidate;
            }
        }
        throw new AssertionError("找不到实体类型：" + type);
    }

    private static NbtCompound root(Run run, String id) {
        return assertInstanceOf(NbtCompound.class, run.context().storage().findRoot(id));
    }

    private static NbtList effects(NbtCompound entity) {
        return assertInstanceOf(NbtList.class, entity.require("active_effects"));
    }

    private static NbtCompound effect(NbtList effects, String id) {
        for (int i = 0; i < effects.size(); i++) {
            NbtCompound entry = assertInstanceOf(NbtCompound.class, effects.get(i));
            if (entry.get("id") instanceof NbtString value && value.value().equals(id)) {
                return entry;
            }
        }
        throw new AssertionError("找不到效果：" + id);
    }

    @Test
    void effectGiveUpdatesActiveEffectsAndReturnsChangedEntityCount() throws IOException {
        MinecraftContext context = context(PLAYER, PIG, ITEM);
        Run run = run(context, """
                execute store result storage t:o giveResult int 1 run effect give @e[type=!player] speed
                execute store success storage t:o giveSuccess byte 1 run effect give @e[type=!player] slowness
                execute store result storage t:o duplicateResult int 1 run effect give @e[type=pig,limit=1] speed
                execute store success storage t:o duplicateSuccess byte 1 run effect give @e[type=pig,limit=1] speed
                effect give @e[type=pig,limit=1] speed 60 1 true
                effect give @e[type=pig,limit=1] speed 30 2 true
                effect give @e[type=pig,limit=1] speed infinite 2 true
                effect give @e[type=pig,limit=1] speed infinite 2 false
                """);

        NbtCompound out = root(run, "t:o");
        assertEquals("1", out.require("giveResult").toSnbt(),
                "非生物目标应被忽略，只统计实际获得效果的实体");
        assertEquals("1b", out.require("giveSuccess").toSnbt());
        assertEquals("0", out.require("duplicateResult").toSnbt(),
                "相同效果的重复给予失败，execute store result 应为 0");
        assertEquals("0b", out.require("duplicateSuccess").toSnbt(),
                "失败命令的 execute store success 必须为 0");
        assertEquals(2, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());

        NbtCompound pig = entity(context, PIG_UUID);
        NbtList effects = effects(pig);
        assertEquals(2, effects.size());
        NbtCompound speed = effect(effects, "minecraft:speed");
        assertEquals("-1", speed.require("duration").toSnbt(), "infinite 以 duration:-1 保存");
        assertEquals("1b", speed.require("show_icon").toSnbt(),
                "显式 hideParticles=false 应恢复 show_icon:1b");
        assertNull(speed.get("show_particles"),
                "hideParticles=false 时默认的 show_particles 字段省略");
        assertEquals("2b", speed.require("amplifier").toSnbt());
        NbtCompound hidden = assertInstanceOf(NbtCompound.class, speed.require("hidden_effect"));
        assertEquals("1200", hidden.require("duration").toSnbt());
        assertEquals("0b", hidden.require("show_icon").toSnbt());
        assertEquals("1b", hidden.require("amplifier").toSnbt());
        assertEquals("0b", hidden.require("show_particles").toSnbt());
        assertNull(hidden.get("id"), "hidden_effect 不包含 id");
        NbtCompound slowness = effect(effects, "minecraft:slowness");
        assertEquals("600", slowness.require("duration").toSnbt());
        assertEquals("1b", slowness.require("show_icon").toSnbt());
        assertNull(slowness.get("amplifier"));
        assertNull(entity(context, "0000000d-0000-000e-0000-000f00000010").get("active_effects"),
                "非生物目标不应写入 active_effects");
    }

    @Test
    void effectClearCountsEntitiesAndDefaultsToExecutor() throws IOException {
        MinecraftContext context = context(PLAYER, PIG, PIG2, ITEM);
        Run run = run(context, """
                effect give @a speed 30
                execute store success storage t:o selfClearSuccess byte 1 run effect clear
                effect give @a speed 30
                execute store result storage t:o selfClearResult int 1 run effect clear
                effect give @e[type=pig] speed 30
                effect give @e[type=pig] night_vision 30
                execute store result storage t:o clearOne int 1 run effect clear 00000005-0000-0006-0000-000700000008 speed
                data modify storage t:snap pigAfterClearOne set from entity 00000005-0000-0006-0000-000700000008 active_effects
                execute store result storage t:o clearOneAgain int 1 run effect clear 00000005-0000-0006-0000-000700000008 speed
                execute store result storage t:o regivePartial int 1 run effect give @e[type=pig] speed 30
                execute store result storage t:o clearAllPigs int 1 run effect clear @e[type=pig]
                execute store result storage t:o clearAllPigsAgain int 1 run effect clear @e[type=pig]
                execute store success storage t:o clearItemSuccess byte 1 run effect clear @e[type=item]
                """);

        NbtCompound out = root(run, "t:o");
        assertEquals("1b", out.require("selfClearSuccess").toSnbt());
        assertEquals("1", out.require("selfClearResult").toSnbt());
        assertEquals("1", out.require("clearOne").toSnbt(),
                "按 UUID 清除单个效果时结果为成功移除效果的实体数");
        assertEquals("0", out.require("clearOneAgain").toSnbt(),
                "没有可移除效果时失败并返回 0");
        assertEquals("1", out.require("regivePartial").toSnbt(),
                "只有尚未拥有该效果的猪被计入返回值");
        assertEquals("2", out.require("clearAllPigs").toSnbt(),
                "clear 全部效果返回有任意效果被移除的实体数");
        assertEquals("0", out.require("clearAllPigsAgain").toSnbt());
        assertEquals("0b", out.require("clearItemSuccess").toSnbt(),
                "非生物没有效果可移除，命令失败");
        assertEquals(3, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());

        NbtCompound snapshot = root(run, "t:snap");
        NbtList afterOne = assertInstanceOf(NbtList.class, snapshot.require("pigAfterClearOne"));
        assertEquals(1, afterOne.size());
        assertEquals("minecraft:night_vision",
                ((NbtString) assertInstanceOf(NbtCompound.class, afterOne.get(0)).require("id")).value());
        assertNull(entity(context, "00000001-0000-0002-0000-000300000004").get("active_effects"),
                "无目标的 effect clear 应清除当前执行实体");
        assertNull(entity(context, PIG_UUID).get("active_effects"));
        assertNull(entity(context, "00000009-0000-000a-0000-000b0000000c").get("active_effects"));
        assertNull(entity(context, "0000000d-0000-000e-0000-000f00000010").get("active_effects"));
    }

    @Test
    void effectDurationUsesDefaultsTicksForInstantEffectsAndInfinite() throws IOException {
        MinecraftContext context = context(PIG);
        Run run = run(context, """
                execute store result storage t:o defaultResult int 1 run effect give @e[type=pig] speed
                data modify storage t:snap normal set from entity @e[type=pig,limit=1] active_effects
                effect clear @e[type=pig]
                effect give @e[type=pig] instant_health
                data modify storage t:snap instant set from entity @e[type=pig,limit=1] active_effects
                effect clear @e[type=pig]
                effect give @e[type=pig] saturation 5
                data modify storage t:snap saturation set from entity @e[type=pig,limit=1] active_effects
                effect clear @e[type=pig]
                effect give @e[type=pig] speed infinite
                data modify storage t:snap infinite set from entity @e[type=pig,limit=1] active_effects
                effect clear @e[type=pig]
                effect give @e[type=pig] speed 5 255
                data modify storage t:snap amplifier set from entity @e[type=pig,limit=1] active_effects
                execute store result storage t:o weakerResult int 1 run effect give @e[type=pig] speed 5 254
                """);

        assertEquals("1", root(run, "t:o").require("defaultResult").toSnbt());
        assertEquals("0", root(run, "t:o").require("weakerResult").toSnbt(),
                "amplifier 255 必须按无符号字节读取，254 是更低等级，不能更新");
        assertEquals(1, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        NbtCompound snapshot = root(run, "t:snap");

        NbtCompound normal = assertInstanceOf(NbtCompound.class,
                assertInstanceOf(NbtList.class, snapshot.require("normal")).get(0));
        assertEquals("600", normal.require("duration").toSnbt());
        NbtCompound instant = assertInstanceOf(NbtCompound.class,
                assertInstanceOf(NbtList.class, snapshot.require("instant")).get(0));
        assertEquals("1", instant.require("duration").toSnbt(),
                "瞬间效果省略秒数时默认 1 刻");
        NbtCompound saturation = assertInstanceOf(NbtCompound.class,
                assertInstanceOf(NbtList.class, snapshot.require("saturation")).get(0));
        assertEquals("5", saturation.require("duration").toSnbt(),
                "瞬间效果（含饱和）的 seconds 直接作为刻数");
        NbtCompound infinite = assertInstanceOf(NbtCompound.class,
                assertInstanceOf(NbtList.class, snapshot.require("infinite")).get(0));
        assertEquals("-1", infinite.require("duration").toSnbt());
        NbtCompound amplifier = assertInstanceOf(NbtCompound.class,
                assertInstanceOf(NbtList.class, snapshot.require("amplifier")).get(0));
        assertEquals("100", amplifier.require("duration").toSnbt());
        assertEquals("-1b", amplifier.require("amplifier").toSnbt(),
                "amplifier 255 按无符号字节保存为字节 -1b");
    }

    @Test
    void effectSkipsNonLivingAndImmuneTargets() throws IOException {
        MinecraftContext context = context(PLAYER, PIG,
                "{id:\"minecraft:zombie\",UUID:[I;17,18,19,20]}",
                "{id:\"minecraft:silverfish\",UUID:[I;21,22,23,24]}",
                "{id:\"minecraft:slime\",UUID:[I;25,26,27,28]}",
                ITEM);
        Run run = run(context, """
                execute store result storage t:o allGive int 1 run effect give @e[type=!player] speed 5
                execute store result storage t:o zombiePoison int 1 run effect give @e[type=zombie,limit=1] poison 5
                execute store result storage t:o silverfishInfested int 1 run effect give @e[type=silverfish,limit=1] infested 5
                execute store result storage t:o slimeOozing int 1 run effect give @e[type=slime,limit=1] oozing 5
                execute store result storage t:o itemSpeed int 1 run effect give @e[type=item,limit=1] speed 5
                """);

        NbtCompound out = root(run, "t:o");
        assertEquals("4", out.require("allGive").toSnbt(), "只统计 4 个生物目标，忽略物品实体");
        assertEquals("0", out.require("zombiePoison").toSnbt(), "亡灵免疫中毒");
        assertEquals("0", out.require("silverfishInfested").toSnbt(), "蠹虫免疫寄生");
        assertEquals("0", out.require("slimeOozing").toSnbt(), "史莱姆免疫渗浆");
        assertEquals("0", out.require("itemSpeed").toSnbt());
        assertEquals(4, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());

        NbtList zombie = effects(entity(context, "00000011-0000-0012-0000-001300000014"));
        assertEquals(1, zombie.size());
        assertEquals("minecraft:speed", ((NbtString) assertInstanceOf(NbtCompound.class,
                zombie.get(0)).require("id")).value());
        NbtList silverfish = effects(entity(context, "00000015-0000-0016-0000-001700000018"));
        assertEquals(1, silverfish.size());
        assertEquals("minecraft:speed", ((NbtString) assertInstanceOf(NbtCompound.class,
                silverfish.get(0)).require("id")).value());
        NbtList slime = effects(entity(context, "00000019-0000-001a-0000-001b0000001c"));
        assertEquals(1, slime.size());
        assertEquals("minecraft:speed", ((NbtString) assertInstanceOf(NbtCompound.class,
                slime.get(0)).require("id")).value());
        assertNull(entity(context, "0000000d-0000-000e-0000-000f00000010").get("active_effects"));
    }

    @Test
    void effectIdListMatchesJavaVanillaListFromWiki() {
        Set<String> wikiJavaEffects = Set.of(
                "speed", "slowness", "haste", "mining_fatigue", "strength", "instant_health",
                "instant_damage", "jump_boost", "nausea", "regeneration", "resistance",
                "fire_resistance", "water_breathing", "invisibility", "blindness", "night_vision",
                "hunger", "weakness", "poison", "wither", "health_boost", "absorption", "saturation",
                "glowing", "levitation", "luck", "unluck", "slow_falling", "conduit_power",
                "dolphins_grace", "bad_omen", "hero_of_the_village", "darkness", "trial_omen",
                "raid_omen", "wind_charged", "weaving", "oozing", "infested",
                "breath_of_the_nautilus");

        assertEquals(40, wikiJavaEffects.size(), "维基状态效果列表 Java 版共有 40 个 ID");
        assertEquals(wikiJavaEffects, MobEffectNbt.vanillaEffectIds());
        for (String id : wikiJavaEffects) {
            assertEquals("minecraft:" + id, MobEffectNbt.normalizeEffectId(id));
            assertEquals("minecraft:" + id, MobEffectNbt.normalizeEffectId("minecraft:" + id));
        }
        assertThrows(CommandExecutionException.class,
                () -> MobEffectNbt.normalizeEffectId("fatal_poison"), "fatal_poison 仅基岩版有");
        assertThrows(CommandExecutionException.class,
                () -> MobEffectNbt.normalizeEffectId("freezing"), "freezing 仅基岩版有");
        assertThrows(CommandExecutionException.class,
                () -> MobEffectNbt.normalizeEffectId("#minecraft:speed"), "26.3 不支持效果标签");
    }

    @Test
    void effectHonorsEntityTypeImmunitiesVerifiedOn263() throws IOException {
        MinecraftContext context = context(PLAYER,
                "{id:\"minecraft:pig\",UUID:[I;70,71,72,73]}",
                "{id:\"minecraft:spider\",UUID:[I;74,75,76,77]}",
                "{id:\"minecraft:cave_spider\",UUID:[I;78,79,80,81]}",
                "{id:\"minecraft:nautilus\",UUID:[I;82,83,84,85]}",
                "{id:\"minecraft:zombie_nautilus\",UUID:[I;86,87,88,89]}",
                "{id:\"minecraft:wither_skeleton\",UUID:[I;90,91,92,93]}",
                "{id:\"minecraft:parched\",UUID:[I;94,95,96,97]}",
                "{id:\"minecraft:wither\",UUID:[I;98,99,100,101]}",
                "{id:\"minecraft:ender_dragon\",UUID:[I;102,103,104,105]}");
        Run run = run(context, """
                execute store result storage t:o spiderPoison int 1 run effect give @e[type=spider,limit=1] poison 5
                execute store result storage t:o caveSpiderPoison int 1 run effect give @e[type=cave_spider,limit=1] poison 5
                execute store result storage t:o nautilusPoison int 1 run effect give @e[type=nautilus,limit=1] poison 5
                execute store result storage t:o zombieNautilusPoison int 1 run effect give @e[type=zombie_nautilus,limit=1] poison 5
                execute store result storage t:o witherSkeletonWither int 1 run effect give @e[type=wither_skeleton,limit=1] wither 5
                execute store result storage t:o parchedWeakness int 1 run effect give @e[type=parched,limit=1] weakness 5
                execute store result storage t:o witherSpeed int 1 run effect give @e[type=wither,limit=1] speed 5
                execute store result storage t:o enderDragonSpeed int 1 run effect give @e[type=ender_dragon,limit=1] speed 5
                execute store result storage t:o spiderSpeed int 1 run effect give @e[type=spider,limit=1] speed 5
                execute store result storage t:o nautilusSpeed int 1 run effect give @e[type=nautilus,limit=1] speed 5
                execute store result storage t:o witherSkeletonSpeed int 1 run effect give @e[type=wither_skeleton,limit=1] speed 5
                execute store result storage t:o parchedSpeed int 1 run effect give @e[type=parched,limit=1] speed 5
                execute store result storage t:o pigPoison int 1 run effect give @e[type=pig,limit=1] poison 5
                """);

        NbtCompound out = root(run, "t:o");
        assertEquals("0", out.require("spiderPoison").toSnbt(), "蜘蛛免疫中毒");
        assertEquals("0", out.require("caveSpiderPoison").toSnbt(), "洞穴蜘蛛继承蜘蛛的中毒免疫");
        assertEquals("0", out.require("nautilusPoison").toSnbt(), "鹦鹉螺免疫中毒");
        assertEquals("0", out.require("zombieNautilusPoison").toSnbt(), "僵尸鹦鹉螺继承 AbstractNautilus 的中毒免疫");
        assertEquals("0", out.require("witherSkeletonWither").toSnbt(), "凋灵骷髅免疫凋零");
        assertEquals("0", out.require("parchedWeakness").toSnbt(), "焦骸免疫虚弱");
        assertEquals("0", out.require("witherSpeed").toSnbt(), "凋灵免疫全部效果");
        assertEquals("0", out.require("enderDragonSpeed").toSnbt(), "末影龙免疫全部效果");
        assertEquals("1", out.require("spiderSpeed").toSnbt(), "蜘蛛仍可获得非免疫效果");
        assertEquals("1", out.require("nautilusSpeed").toSnbt(), "鹦鹉螺仍可获得非免疫效果");
        assertEquals("1", out.require("witherSkeletonSpeed").toSnbt(), "凋灵骷髅仍可获得非免疫效果");
        assertEquals("1", out.require("parchedSpeed").toSnbt(), "焦骸仍可获得非免疫效果");
        assertEquals("1", out.require("pigPoison").toSnbt(), "普通生物仍可获得中毒");
        assertEquals(8, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());

        assertEquals("minecraft:speed", ((NbtString) assertInstanceOf(NbtCompound.class,
                effects(entityOfType(context, "minecraft:spider")).get(0)).require("id")).value());
        assertNull(entityOfType(context, "minecraft:cave_spider").get("active_effects"));
        assertEquals("minecraft:speed", ((NbtString) assertInstanceOf(NbtCompound.class,
                effects(entityOfType(context, "minecraft:nautilus")).get(0)).require("id")).value());
        assertNull(entityOfType(context, "minecraft:zombie_nautilus").get("active_effects"));
        assertEquals("minecraft:speed", ((NbtString) assertInstanceOf(NbtCompound.class,
                effects(entityOfType(context, "minecraft:wither_skeleton")).get(0)).require("id")).value());
        assertEquals("minecraft:speed", ((NbtString) assertInstanceOf(NbtCompound.class,
                effects(entityOfType(context, "minecraft:parched")).get(0)).require("id")).value());
        assertNull(entityOfType(context, "minecraft:wither").get("active_effects"));
        assertNull(entityOfType(context, "minecraft:ender_dragon").get("active_effects"));
        assertEquals("minecraft:poison", ((NbtString) assertInstanceOf(NbtCompound.class,
                effects(entityOfType(context, "minecraft:pig")).get(0)).require("id")).value());
    }

    @Test
    void effectRejectsInvalidArguments() throws IOException {
        MinecraftContext context = context(PIG);
        Run run = run(context, """
                effect give @e[type=pig] nope 5
                effect give @e[type=pig] speed 0
                effect give @e[type=pig] speed 1000001
                effect give @e[type=pig] speed -1
                effect give @e[type=pig] speed 5 256
                effect give @e[type=pig] speed 5 -1
                effect give @e[type=pig] speed 5 0 maybe
                effect give @e[type=pig] speed 5 true
                effect give @e[type=pig]
                effect foo @e[type=pig] speed 5
                effect clear @e[type=pig] speed extra
                effect give @e[type=pig] speed 5 0 false extra
                effect
                """);

        assertEquals(13, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertEquals(13, run.recorder().errors.size());
        assertNull(entity(context, PIG_UUID).get("active_effects"));
    }

    @Test
    void effectRefreshesEntityNbtFromServerAfterSuccessfulMirror() throws IOException {
        MinecraftContext context = context(PLAYER, PIG);
        String uuid = PIG_UUID;
        String dataCommand = "data get entity " + uuid;
        String feedback = "Pig has the following entity data: {Pos:[1.0d,2.0d,3.0d],"
                + "active_effects:[{duration:1199,show_icon:0b,amplifier:1b,"
                + "id:\"minecraft:speed\",show_particles:0b}]}";
        Map<String, List<String>> responses = new HashMap<>();
        responses.put(dataCommand, List.of(feedback));
        List<String> mirrored = new ArrayList<>();
        List<String> executed = new ArrayList<>();
        ServerCommandMirror mirror = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
                mirrored.add(command);
            }

            @Override
            public Optional<List<String>> execute(String command) {
                executed.add(command);
                List<String> lines = responses.get(command);
                return lines == null ? Optional.empty() : Optional.of(lines);
            }
        };

        Run run = run(context, "effect give @e[type=pig] speed 60 1 true\n", mirror);

        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertEquals(List.of("effect give @e[type=pig] speed 60 1 true"), mirrored);
        assertEquals(1, mirrored.size());
        assertEquals(List.of(dataCommand), executed);
        NbtCompound pig = entity(context, uuid);
        assertEquals("minecraft:pig",
                ((NbtString) assertInstanceOf(NbtString.class, pig.require("id"))).value(),
                "服务端 data get 不含 id，回读时应保留本地实体类型");
        assertTrue(pig.get("UUID") != null, "服务端 NBT 缺少 UUID 时应保留本地 UUID");
        assertEquals("[1.0d,2.0d,3.0d]", pig.require("Pos").toSnbt());
        NbtCompound speed = effect(effects(pig), "minecraft:speed");
        assertEquals("1199", speed.require("duration").toSnbt(),
                "effect 执行后应使用服务端回读的 active_effects 覆盖本地 NBT");
        assertEquals("0b", speed.require("show_icon").toSnbt());
    }

    @Test
    void effectInsideExecuteIsWrappedForMirrorAndRefreshesEveryTarget() throws IOException {
        MinecraftContext context = context(PLAYER, PIG, PIG2);
        List<String> mirrored = new ArrayList<>();
        List<String> executed = new ArrayList<>();
        ServerCommandMirror mirror = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
                mirrored.add(command);
            }

            @Override
            public Optional<List<String>> execute(String command) {
                executed.add(command);
                return Optional.empty();
            }
        };

        Run run = run(context, "execute as @e[type=pig] run effect give @s speed 5\n", mirror);

        assertEquals(0, run.simulator().getFailedCommandCount(), run.recorder().errors.toString());
        assertEquals(List.of(
                "execute as " + PIG_UUID + " run effect give @s speed 5",
                "execute as 00000009-0000-000a-0000-000b0000000c run effect give @s speed 5"),
                mirrored);
        assertEquals(List.of(
                "data get entity " + PIG_UUID,
                "data get entity 00000009-0000-000a-0000-000b0000000c"), executed);
        NbtCompound pig1 = entity(context, PIG_UUID);
        NbtCompound pig2 = entity(context, "00000009-0000-000a-0000-000b0000000c");
        assertEquals("100", effect(effects(pig1), "minecraft:speed").require("duration").toSnbt());
        assertEquals("100", effect(effects(pig2), "minecraft:speed").require("duration").toSnbt());
    }
}
