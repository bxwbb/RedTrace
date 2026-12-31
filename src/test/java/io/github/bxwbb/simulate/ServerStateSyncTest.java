package io.github.bxwbb.simulate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerStateSyncTest {
    @TempDir
    Path tempDir;

    private static final class Recorder implements SimulationListener {
        final List<CommandResult> results = new ArrayList<>();

        @Override
        public void afterCommand(CommandCall call, CommandResult result) {
            results.add(result);
        }
    }

    @Test
    void syncBeforeCommandRunsOnlyForScoreboardReadersAndFailureOnlyFailsThatCommand() throws IOException {
        Path file = Files.createTempFile(tempDir, "sync-", ".mcfunction");
        Files.writeString(file, """
                scoreboard objectives add pts minecraft.mined:minecraft.stone
                scoreboard players set Alice pts 5
                scoreboard players get Alice pts
                say not-reading
                scoreboard players get Alice pts
                scoreboard players add Alice pts 1
                """, StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        List<String> events = new ArrayList<>();
        List<MinecraftContext> synchronizedContexts = new ArrayList<>();
        int[] syncs = {0};
        ServerCommandMirror mirror = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
                events.add("mirror:" + command);
            }

            @Override
            public void syncBeforeCommand(MinecraftContext synced) throws IOException {
                syncs[0]++;
                synchronizedContexts.add(synced);
                events.add("sync:" + syncs[0]);
                if (syncs[0] == 2) {
                    throw new IOException("server offline");
                }
            }
        };
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults(), mirror);

        simulator.run();

        assertEquals(List.of(
                "mirror:scoreboard objectives add pts minecraft.mined:minecraft.stone",
                "mirror:scoreboard players set Alice pts 5",
                "sync:1", "mirror:scoreboard players get Alice pts",
                "mirror:say not-reading",
                "sync:2",
                "sync:3", "mirror:scoreboard players add Alice pts 1"), events);
        assertEquals(3, synchronizedContexts.size());
        assertSame(context, synchronizedContexts.get(0));
        assertEquals(1, simulator.getFailedCommandCount());
        assertEquals(6, recorder.results.size());
        assertTrue(recorder.results.get(4).error().contains("server offline"),
                recorder.results.get(4).error());
    }

    @Test
    void syncBeforeCommandSkipsCommandsThatOnlyTouchDummyObjectives() throws IOException {
        Path file = Files.createTempFile(tempDir, "sync-dummy-", ".mcfunction");
        Files.writeString(file, """
                scoreboard objectives add break_spawner minecraft.mined:minecraft.stone
                scoreboard objectives add q_aplastante dummy
                execute if predicate {"type":"random_chance","chance":1.0} run scoreboard players add Alice q_aplastante 3
                """, StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        List<String> events = new ArrayList<>();
        int[] syncs = {0};
        ServerCommandMirror mirror = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
                events.add("mirror:" + command);
            }

            @Override
            public void syncBeforeCommand(MinecraftContext synced) {
                syncs[0]++;
                events.add("sync");
            }
        };
        Recorder recorder = new Recorder();
        FunctionSimulator simulator = new FunctionSimulator(context, file, null, recorder,
                SimulationOptions.defaults(), mirror);

        simulator.run();

        assertEquals(0, syncs[0], "dummy 计分项不应触发无关非 dummy 计分项的服务端刷新");
        assertTrue(events.stream().anyMatch(event ->
                        event.contains("scoreboard players add Alice q_aplastante 3")),
                events.toString());
        assertEquals(0, simulator.getFailedCommandCount());
        assertEquals(3, context.scoreboard().get("Alice", "q_aplastante"));
    }

    @Test
    void scoreboardSyncPlanContainsOnlyTheScoresReadByTheCommand() throws IOException {
        Path file = Files.createTempFile(tempDir, "plan-", ".mcfunction");
        Files.writeString(file, """
                scoreboard objectives add pts minecraft.mined:minecraft.stone
                scoreboard objectives add other minecraft.mined:minecraft.stone
                scoreboard objectives add trig trigger
                scoreboard players get Alice pts
                execute if score Alice pts = Bob other
                execute if entity @e[scores={pts=1}]
                scoreboard players add @e other 1
                execute as @e run scoreboard players get @s other
                tellraw @a {"score":{"name":"Alice","objective":"pts"}}
                compute default integer {"type":"score","target":"@s","score":"pts"}
                scoreboard players enable Alice trig
                """, StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        List<ScoreboardSyncPlan> plans = new ArrayList<>();
        ServerCommandMirror mirror = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
            }

            @Override
            public void syncBeforeCommand(MinecraftContext synced) {
                throw new AssertionError("精确计划不应回退到旧的整表同步入口");
            }

            @Override
            public void syncBeforeCommand(MinecraftContext synced, ScoreboardSyncPlan plan) {
                plans.add(plan);
            }
        };
        FunctionSimulator simulator = new FunctionSimulator(context, file, null,
                SimulationListener.NOOP, SimulationOptions.defaults(), mirror);

        simulator.run();

        assertEquals(8, plans.size(), plans.toString());
        assertEquals(Set.of(new ScoreboardSyncPlan.Target("Alice", "pts")), plans.get(0).targets());
        assertTrue(plans.get(0).allHolderObjectives().isEmpty());
        assertEquals(Set.of(
                        new ScoreboardSyncPlan.Target("Alice", "pts"),
                        new ScoreboardSyncPlan.Target("Bob", "other")),
                plans.get(1).targets(), "两个分数条件只查询两对显式分数");
        assertEquals(Set.of("pts"), plans.get(2).allHolderObjectives(),
                "选择器分数过滤只查询涉及的记分项和所有候选持有者");
        assertEquals(Set.of("other"), plans.get(3).allHolderObjectives(),
                "选择器持有者只查询命令涉及的记分项");
        assertEquals(Set.of("other"), plans.get(4).allHolderObjectives(),
                "execute 内的 @s 无法预先确定分支持有者，回退到该记分项的所有持有者");
        assertTrue(plans.get(5).allObjectives(),
                "文本组件中的 score 仍保留整表回退以保持兼容");
        assertTrue(plans.get(6).allObjectives(), "无法从文本拆分的 provider 仍回退整表");
        assertEquals(Set.of(new ScoreboardSyncPlan.Target("Alice", "trig")),
                plans.get(7).targets(), "enable 只需读取目标持有者的 trigger 记分项");
    }

    @Test
    void executeSyncPlansDoNotFallBackToFullTableForDummySelectorsOrInnerFunctionAndTag()
            throws IOException {
        Path pack = tempDir.resolve("plan-pack");
        Path main = pack.resolve("data/demo/function/main.mcfunction");
        Files.createDirectories(main.getParent());
        Files.writeString(main, """
                scoreboard objectives add plain dummy
                scoreboard objectives add points minecraft.mined:minecraft.stone
                execute as @a[scores={plain=1}] run function demo:noop
                execute as @a[scores={points=1}] run function demo:noop
                execute as @a if score @s points > @s points run tag @s add x
                execute as @a run tag @s add y
                """, StandardCharsets.UTF_8);
        Path noop = pack.resolve("data/demo/function/noop.mcfunction");
        Files.writeString(noop, "say noop\n", StandardCharsets.UTF_8);
        MinecraftContext context = new MinecraftContext();
        List<ScoreboardSyncPlan> plans = new ArrayList<>();
        ServerCommandMirror mirror = new ServerCommandMirror() {
            @Override
            public void mirror(String command) {
            }

            @Override
            public void syncBeforeCommand(MinecraftContext synced, ScoreboardSyncPlan plan) {
                plans.add(plan);
            }
        };
        FunctionSimulator simulator = new FunctionSimulator(context, main, pack,
                SimulationListener.NOOP, SimulationOptions.defaults(), mirror);

        simulator.run();

        assertEquals(2, plans.size(), plans.toString());
        for (ScoreboardSyncPlan plan : plans) {
            assertFalse(plan.allObjectives(), plans.toString());
            assertEquals(Set.of("points"), plan.allHolderObjectives(), plans.toString());
        }
    }
}
