package io.github.bxwbb.editor;

import io.github.bxwbb.server.MinecraftServerStatus;
import io.github.bxwbb.simulate.GameContext;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.simulate.Scoreboard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DataPackRunUiTest {

    @TempDir
    Path tempDir;

    private Path write(String relative, String content) throws IOException {
        Path file = tempDir.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private Path datapackMain() throws IOException {
        write("pack/data/minecraft/tags/function/load.json",
                "{\"values\":[\"demo:load\"]}\n");
        write("pack/data/minecraft/tags/function/tick.json",
                "{\"values\":[\"demo:tick\"]}\n");
        write("pack/data/demo/function/load.mcfunction", """
                scoreboard objectives add rt_load dummy
                scoreboard players set loaded rt_load 1
                say loaded
                """);
        write("pack/data/demo/function/tick.mcfunction", """
                scoreboard players add counter rt_load 1
                execute if score counter rt_load matches 3 run say three
                """);
        return write("pack/data/demo/function/main.mcfunction", "say main\n");
    }

    private static void type(EmacsSession session, String text) {
        text.codePoints().forEach(codePoint -> session.handleKey(KeyEvent.character(codePoint)));
    }

    private static void invokeExtended(EmacsSession session, String input) {
        session.handleKey(KeyEvent.meta('x'));
        type(session, input);
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
    }

    private static void press(EmacsSession session, char... keys) {
        for (char key : keys) {
            session.handleKey(KeyEvent.ctrl(key));
        }
    }

    private static void pumpUntil(EmacsSession session, BooleanSupplier condition,
                                  String description) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            session.tickDataPackRun();
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(5);
        }
        session.tickDataPackRun();
        throw new AssertionError("Timed out waiting for " + description
                + "; message=" + session.message()
                + "; ticks=" + (session.dataPackRun() == null ? "-" : session.dataPackRun().ticks()));
    }

    private static String text(EditorBuffer buffer) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < buffer.lineCount(); i++) {
            if (i > 0) {
                builder.append('\n');
            }
            builder.append(buffer.line(i));
        }
        return builder.toString();
    }

    private static String report(EmacsSession session) {
        return session.windows().stream()
                .map(window -> window.buffer)
                .filter(buffer -> buffer.displayName().equals(SimulationRunner.OUTPUT_BUFFER_NAME))
                .findFirst()
                .map(DataPackRunUiTest::text)
                .orElse("");
    }

    @Test
    void runCommandExecutesLoadOnceThenKeepsTickingAndAdvancesClockAndOutput() throws Exception {
        Path main = datapackMain();
        EmacsSession session = new EmacsSession(EditorBuffer.open(main));
        session.loadGameContext(new GameContext(new NbtStorage(), new Scoreboard(), 19));
        session.resize(24, 100);
        try {
            invokeExtended(session, "run");

            assertTrue(session.dataPackRunActive());
            assertEquals(2, session.windowCount());
            assertNotNull(session.dataPackRun());
            assertFalse(session.dataPackRun().serverBacked());
            assertTrue(session.message().startsWith("Datapack run started"), session.message());

            pumpUntil(session, () -> session.dataPackRun() != null
                            && session.dataPackRun().ticks() >= 3,
                    "three automatic data pack ticks");
            session.tickDataPackRun();

            String report = report(session);
            assertTrue(report.startsWith("RedTrace datapack run\n"), report);
            assertTrue(report.contains("Status: running"), report);
            assertTrue(report.contains("Data pack:"), report);
            assertTrue(report.contains("[0:0:0#19] [Unknow] loaded"), report);
            assertEquals(1, report.split("loaded", -1).length - 1,
                    "load 标签只能在启动时执行一次：" + report);
            assertTrue(report.contains("[0:0:1#1] [Unknow] three"),
                    "第 3 次 tick 应发生在内部时钟推进 3 格后，并正确换算出 20 tick = 1 秒：" + report);
            assertTrue(report.contains("Time: 0:0:1#"), report);
            assertFalse(report.contains("tick step"), "本地运行不应发送服务端命令");
            assertTrue(session.gameTicks() >= 22);

            type(session, "X");
            assertFalse(session.buffer().isModified(), "运行期间应拒绝编辑源文件");
            assertEquals("Cannot edit while a simulation is running", session.message());
            invokeExtended(session, "run");
            assertEquals("A simulation is already running", session.message());

            press(session, 'c', 'q');
            pumpUntil(session, () -> !session.dataPackRunActive()
                            && session.message().startsWith("Datapack run stopped"),
                    "stopping the data pack run");
            long stoppedTicks = session.gameTicks();
            String stoppedReport = report(session);
            assertTrue(stoppedReport.contains("Status: stopped"), stoppedReport);
            assertTrue(stoppedReport.contains("Ticks:"), stoppedReport);

            Thread.sleep(150);
            session.tickDataPackRun();
            assertEquals(stoppedTicks, session.gameTicks(),
                    "C-c C-q 后后台线程不应继续推进时钟");
        } finally {
            session.close();
        }
    }

    @Test
    void datapackOutputAutoScrollFollowsTailAndCqToggleControlsIt() throws Exception {
        StringBuilder load = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            load.append("say load-").append(i).append('\n');
        }
        write("autoscroll-pack/data/minecraft/tags/function/load.json",
                "{\"values\":[\"demo:load\"]}\n");
        write("autoscroll-pack/data/minecraft/tags/function/tick.json",
                "{\"values\":[\"demo:tick\"]}\n");
        write("autoscroll-pack/data/demo/function/load.mcfunction", load.toString());
        write("autoscroll-pack/data/demo/function/tick.mcfunction", "say tick\n");
        Path main = write("autoscroll-pack/data/demo/function/main.mcfunction", "say main\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(main));
        session.resize(12, 80);
        try {
            invokeExtended(session, "run");
            pumpUntil(session, () -> session.dataPackRun() != null
                            && session.dataPackRun().ticks() >= 1,
                    "autoscroll output");
            session.tickDataPackRun();
            EditorWindow output = session.windows().stream()
                    .filter(window -> window.buffer.displayName()
                            .equals(SimulationRunner.OUTPUT_BUFFER_NAME))
                    .findFirst().orElseThrow();
            assertTrue(output.buffer.lineCount() > output.viewportRows,
                    "测试输出应超过输出窗口高度");
            assertEquals(output.buffer.lineCount() - 1, output.lineIndex);
            assertEquals(Math.max(0, output.buffer.lineCount() - output.viewportRows),
                    output.topLine);

            session.handleKey(KeyEvent.ctrl('c'));
            session.handleKey(KeyEvent.character('a'));
            assertTrue(session.message().contains("auto-scroll disabled"), session.message());
            output.topLine = 0;
            output.lineIndex = 0;
            output.charOffset = 0;
            final long nextTickDisabled = session.dataPackRun().ticks() + 1;
            pumpUntil(session, () -> session.dataPackRun() != null
                            && session.dataPackRun().ticks() >= nextTickDisabled,
                    "another tick with auto-scroll disabled");
            session.tickDataPackRun();
            assertEquals(0, output.topLine);
            assertEquals(0, output.lineIndex,
                    "关闭自动滚动后应保留手动查看位置");

            session.handleKey(KeyEvent.ctrl('c'));
            session.handleKey(KeyEvent.character('a'));
            assertTrue(session.message().contains("auto-scroll enabled"), session.message());
            final long nextTickEnabled = session.dataPackRun().ticks() + 1;
            pumpUntil(session, () -> session.dataPackRun() != null
                            && session.dataPackRun().ticks() >= nextTickEnabled,
                    "another tick with auto-scroll enabled");
            session.tickDataPackRun();
            assertEquals(output.buffer.lineCount() - 1, output.lineIndex);
            assertEquals(Math.max(0, output.buffer.lineCount() - output.viewportRows),
                    output.topLine);
        } finally {
            session.close();
        }
    }

    @Test
    void runReportsCalledFunctionWithUnsupportedCommandAndSkipsItsWholeBody() throws Exception {
        write("badcall/data/minecraft/tags/function/load.json",
                "{\"values\":[\"demo:load\"]}\n");
        write("badcall/data/minecraft/tags/function/tick.json",
                "{\"values\":[\"demo:tick\"]}\n");
        write("badcall/data/demo/function/load.mcfunction", "say loaded\n");
        write("badcall/data/demo/function/tick.mcfunction",
                "function demo:bad\nsay after-tick\n");
        write("badcall/data/demo/function/bad.mcfunction",
                "say bad-before\nloot spawn ~ ~ ~ mine ~ ~ ~ mainhand\nsay bad-after\n");
        Path main = write("badcall/data/demo/function/main.mcfunction", "say main\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(main));
        session.resize(24, 100);
        try {
            invokeExtended(session, "run");
            pumpUntil(session, () -> session.dataPackRun() != null
                            && session.dataPackRun().ticks() >= 1,
                    "bad function tick");
            session.tickDataPackRun();

            String report = report(session);
            assertTrue(report.contains("[错误]"), report);
            assertTrue(report.contains("无法解析"), report);
            assertTrue(report.contains("loot"), report);
            assertFalse(report.contains("bad-before"), "出错函数一行都不应执行：" + report);
            assertFalse(report.contains("bad-after"), "出错函数一行都不应执行：" + report);
            assertTrue(report.contains("after-tick"), "调用者后续命令应继续执行：" + report);
            assertTrue(session.dataPackRunActive(), "单个函数出错不应停止持续运行");
        } finally {
            session.close();
        }
    }

    @Test
    void runReportsInvalidEntryTargetAndContinuesOtherTargetsAndTicks() throws Exception {
        write("badentry/data/minecraft/tags/function/load.json",
                "{\"values\":[\"demo:load\"]}\n");
        write("badentry/data/minecraft/tags/function/tick.json",
                "{\"values\":[\"demo:good\",\"demo:bad\"]}\n");
        write("badentry/data/demo/function/load.mcfunction", "say loaded\n");
        write("badentry/data/demo/function/good.mcfunction", "say good-tick\n");
        write("badentry/data/demo/function/bad.mcfunction",
                "say bad-before\nsetblock ~ ~ ~ stone\nsay bad-after\n");
        Path main = write("badentry/data/demo/function/main.mcfunction", "say main\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(main));
        session.resize(24, 100);
        try {
            invokeExtended(session, "run");
            pumpUntil(session, () -> session.dataPackRun() != null
                            && session.dataPackRun().ticks() >= 1,
                    "invalid entry target tick");
            session.tickDataPackRun();

            String report = report(session);
            assertTrue(report.contains("[错误]"), report);
            assertTrue(report.contains("无法解析"), report);
            assertTrue(report.contains("setblock"), report);
            assertFalse(report.contains("bad-before"), "出错函数一行都不应执行：" + report);
            assertFalse(report.contains("bad-after"), "出错函数一行都不应执行：" + report);
            assertTrue(report.contains("good-tick"), "同一标签中的其他目标应继续执行：" + report);
            assertTrue(session.dataPackRunActive(), "无效入口目标不应终止整轮持续运行");
            assertFalse(session.dataPackRun().finished(), "持续运行应继续 tick");
            assertTrue(session.dataPackRun().failedCommands() >= 1,
                    "无效目标应计为失败");
        } finally {
            session.close();
        }
    }

    @Test
    void automaticServerReceivesOneTickStepPerTickAndIsStoppedAndCleaned() throws Exception {
        Path main = datapackMain();
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        EmacsSession session = new EmacsSession(EditorBuffer.open(main));
        session.setMinecraftServerLifecycle(server);
        session.resize(24, 100);
        try {
            invokeExtended(session, "run");
            pumpUntil(session, () -> session.dataPackRun() != null
                            && session.dataPackRun().serverBacked()
                            && session.dataPackRun().ticks() >= 3
                            && server.sentCommands.stream()
                            .filter("tick step 1"::equals).count() >= 3,
                    "server-backed data pack ticks");
            session.tickDataPackRun();

            assertEquals(1, server.startCalls);
            assertEquals(tempDir.resolve("pack").toAbsolutePath().normalize(), server.dataPackRoot,
                    "持续运行应把数据包根目录交给服务端启动流程");
            assertTrue(server.readyCommands.contains("/tick freeze"),
                    server.readyCommands.toString());
            long sentAtStop = server.sentCommands.stream().filter("tick step 1"::equals).count();
            assertTrue(sentAtStop >= 3, "每个 tick 都应发送一次 tick step 1：" + server.sentCommands);
            String report = report(session);
            assertTrue(report.contains("Status: running"), report);

            press(session, 'c', 'q');
            pumpUntil(session, () -> !session.dataPackRunActive()
                            && session.message().startsWith("Datapack run stopped"),
                    "stopping server-backed run");
            assertEquals(1, server.stopCalls);
            assertEquals(1, server.cleanupCalls);
            assertEquals(MinecraftServerStatus.STOPPED, server.status());
            long stoppedSent = server.sentCommands.stream().filter("tick step 1"::equals).count();
            Thread.sleep(150);
            session.tickDataPackRun();
            assertEquals(stoppedSent, server.sentCommands.stream()
                    .filter("tick step 1"::equals).count(), "停止后不应继续发送 tick step 1");
        } finally {
            session.close();
        }
    }

    @Test
    void runCommandRefreshesEntitiesEachTickButOnlyQueriesTheExplicitScoreRead() throws Exception {
        Path main = write("pack/data/demo/function/main.mcfunction", "say main\n");
        write("pack/data/minecraft/tags/function/load.json",
                "{\"values\":[\"demo:score_load\"]}\n");
        write("pack/data/minecraft/tags/function/tick.json",
                "{\"values\":[\"demo:score_tick\"]}\n");
        write("pack/data/demo/function/score_load.mcfunction",
                "scoreboard objectives add points minecraft.mined:minecraft.stone\n");
        write("pack/data/demo/function/score_tick.mcfunction",
                "scoreboard players get Alice points\n");
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.executeOutputLinesByCommand.put("scoreboard players list Alice",
                List.of("Alice has 2 score(s):", "[points]: 10", "[other]: 99"));
        EmacsSession session = new EmacsSession(EditorBuffer.open(main));
        GameContext initial = GameContext.blank();
        initial.scoreboard().addObjective("other", "minecraft.mined:minecraft.stone");
        initial.scoreboard().set("Alice", "other", 5);
        session.loadGameContext(initial);
        session.setMinecraftServerLifecycle(server);
        session.resize(24, 100);
        try {
            invokeExtended(session, "run");
            pumpUntil(session, () -> session.dataPackRun() != null
                            && session.dataPackRun().ticks() >= 2,
                    "targeted score sync ticks");
            session.tickDataPackRun();

            assertTrue(server.chatExecutedCommands.stream()
                            .anyMatch("scoreboard players list Alice"::equals),
                    "应直接读取 Alice 的分数：" + server.chatExecutedCommands);
            assertTrue(server.chatExecutedCommands.stream()
                            .allMatch("scoreboard players list Alice"::equals),
                    "不应查询其他持有者：" + server.chatExecutedCommands);
            assertTrue(server.executedCommands.stream()
                            .allMatch("execute as @e run data get entity @s"::equals),
                    "每 tick 只应在 tick 开始时查询一次实体列表：" + server.executedCommands);
            assertTrue(server.executedCommands.size() >= 2,
                    "两个 tick 各应刷新一次实体列表：" + server.executedCommands);
            assertEquals(Integer.valueOf(10),
                    session.gameContextSnapshot().scoreboard().get("Alice", "points"),
                    "本次命令读取的 points 应更新为服务端值");
            assertEquals(Integer.valueOf(5),
                    session.gameContextSnapshot().scoreboard().get("Alice", "other"),
                    "未被本命令读取的 other 不应被服务端值覆盖");

            press(session, 'c', 'q');
            pumpUntil(session, () -> !session.dataPackRunActive()
                            && session.message().startsWith("Datapack run stopped"),
                    "stopping targeted score sync run");
        } finally {
            session.close();
        }
    }

    @Test
    void manualServerIsReusedFrozenAndKeptAliveAfterStoppingTheRun() throws Exception {
        Path main = datapackMain();
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        EmacsSession session = new EmacsSession(EditorBuffer.open(main));
        session.setMinecraftServerLifecycle(server);
        session.resize(24, 100);
        try {
            invokeExtended(session, "mts -s");
            assertTrue(session.message().startsWith("Manual Minecraft server started"),
                    session.message());
            assertEquals(1, server.startCalls);

            invokeExtended(session, "run");
            pumpUntil(session, () -> session.dataPackRun() != null
                            && session.dataPackRun().serverBacked()
                            && session.dataPackRun().ticks() >= 2
                            && server.sentCommands.stream()
                            .filter("tick step 1"::equals).count() >= 2,
                    "manual-server data pack ticks");
            assertEquals(1, server.startCalls, "复用手动服务端时不应启动第二个进程");
            assertTrue(server.readyCommands.contains("/tick freeze"),
                    "复用前应保持冻结：" + server.readyCommands);

            press(session, 'c', 'q');
            pumpUntil(session, () -> !session.dataPackRunActive()
                            && session.message().startsWith("Datapack run stopped"),
                    "stopping manual-server run");
            assertEquals(0, server.stopCalls);
            assertEquals(0, server.cleanupCalls);
            assertEquals(MinecraftServerStatus.RUNNING, server.status());
            assertFalse(server.sentCommands.contains("tick unfreeze"),
                    "结束运行不应解冻手动服务端：" + server.sentCommands);
        } finally {
            session.close();
        }
    }

    @Test
    void missingEntryTagsStillAdvanceTheClockWithoutStoppingTheLoop() throws Exception {
        Path main = write("pack/data/demo/function/main.mcfunction", "say main\n");
        EmacsSession session = new EmacsSession(EditorBuffer.open(main));
        session.resize(24, 100);
        try {
            invokeExtended(session, "run");
            pumpUntil(session, () -> session.dataPackRun() != null
                            && session.dataPackRun().ticks() >= 2,
                    "ticks without minecraft load/tick tags");
            assertTrue(session.dataPackRunActive());
            assertTrue(session.gameTicks() >= 2);
            session.tickDataPackRun();
            String report = report(session);
            assertTrue(report.contains("Status: running"), report);
            assertTrue(report.contains("Time: 0:0:0#"), report);

            press(session, 'c', 'q');
            pumpUntil(session, () -> !session.dataPackRunActive()
                            && session.message().startsWith("Datapack run stopped"),
                    "stopping run without entry tags");
        } finally {
            session.close();
        }
    }

    @Test
    void failedServerStartFallsBackToLocalRunWithoutSendingTickSteps() throws Exception {
        Path main = datapackMain();
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.startError = "start failed";
        EmacsSession session = new EmacsSession(EditorBuffer.open(main));
        session.setMinecraftServerLifecycle(server);
        session.resize(24, 100);
        try {
            invokeExtended(session, "run");
            pumpUntil(session, () -> session.dataPackRun() != null
                            && session.dataPackRun().ticks() >= 2,
                    "local fallback ticks");
            assertFalse(session.dataPackRun().serverBacked());
            assertTrue(session.message().contains("simulated locally"), session.message());
            assertTrue(server.sentCommands.isEmpty(), server.sentCommands.toString());
            assertTrue(session.gameTicks() >= 2);

            press(session, 'c', 'q');
            pumpUntil(session, () -> !session.dataPackRunActive()
                            && session.message().startsWith("Datapack run stopped"),
                    "stopping fallback run");
            assertTrue(session.message().contains("simulated locally"), session.message());
            assertTrue(server.sentCommands.isEmpty(), server.sentCommands.toString());
        } finally {
            session.close();
        }
    }
}
