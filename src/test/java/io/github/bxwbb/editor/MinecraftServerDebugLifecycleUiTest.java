package io.github.bxwbb.editor;

import io.github.bxwbb.debug.DebugState;
import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.server.MinecraftServerStatus;
import io.github.bxwbb.simulate.GameContext;
import io.github.bxwbb.simulate.GameRuleValue;
import io.github.bxwbb.simulate.GameRules;
import io.github.bxwbb.simulate.FormattedText;
import io.github.bxwbb.simulate.ReferencedBlock;
import io.github.bxwbb.simulate.SimulationOutputLevel;
import io.github.bxwbb.storage.NbtString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class MinecraftServerDebugLifecycleUiTest {
    @TempDir
    Path tempDir;

    @Test
    void debugStartStartsServerTurnsIndicatorYellowThenGreenAndExitStopsAndCleansIt() throws IOException {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            Path file = write("lifecycle.mcfunction", "say one\nsay two\n");
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            EmacsSession session = session(file, server);

            press(session, 'c', 'd');
            press(session, 'c', 'r');

            assertEquals(1, server.startCalls);
            assertEquals(tempDir, server.startedDirectory);
            assertTrue(session.debugSession() != null, "debug session should be created");
            assertEquals(MinecraftServerStatus.STARTING, session.minecraftServerStatus());
            Screen starting = EmacsRenderer.render(session, 24, 80);
            assertTrue(starting.lines().get(22).contains(
                    EmacsRenderer.SERVER_STATUS_STARTING_STYLE + EmacsRenderer.SERVER_STATUS_INDICATOR));

            server.setStatus(MinecraftServerStatus.RUNNING);
            Screen running = EmacsRenderer.render(session, 24, 80);
            assertTrue(running.lines().get(22).contains(
                    EmacsRenderer.SERVER_STATUS_RUNNING_STYLE + EmacsRenderer.SERVER_STATUS_INDICATOR));

            press(session, 'c', 'q');

            assertEquals(1, server.stopCalls);
            assertEquals(1, server.cleanupCalls);
            assertNull(session.debugSession());
            assertEquals(MinecraftServerStatus.STOPPED, session.minecraftServerStatus());
            Screen stopped = EmacsRenderer.render(session, 24, 80);
            assertTrue(stopped.lines().get(22).contains(
                    EmacsRenderer.SERVER_STATUS_STOPPED_STYLE + EmacsRenderer.SERVER_STATUS_INDICATOR));
            assertTrue(session.message().startsWith("Returned to normal mode"), session.message());
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void debugStartSendsFreezeThenEveryContextGameRuleToServer() throws IOException {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            Path file = write("rules.mcfunction", "say one\n");
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            EmacsSession session = session(file, server);
            GameContext context = GameContext.blank()
                    .withGameRule("keep_inventory", GameRuleValue.of(true))
                    .withGameRule("random_tick_speed", GameRuleValue.of(7));
            session.loadGameContext(context);

            press(session, 'c', 'd');
            press(session, 'c', 'r');

            assertEquals(GameRules.definitions().size() + 3, server.readyCommands.size());
            assertEquals("/tick freeze", server.readyCommands.getFirst());
            List<String> expectedRules = new ArrayList<>();
            for (GameRules.Definition definition : GameRules.definitions()) {
                expectedRules.add("gamerule " + definition.name() + " "
                        + context.gameRule(definition.name()));
            }
            assertEquals(expectedRules, server.readyCommands.subList(1, expectedRules.size() + 1));
            assertEquals("execute as @a run data get entity @s UUID",
                    server.readyCommands.get(expectedRules.size() + 1));
            assertEquals("execute as @e run data get entity @s", server.readyCommands.getLast());
            assertTrue(server.readyCommands.contains("gamerule keep_inventory true"));
            assertTrue(server.readyCommands.contains("gamerule random_tick_speed 7"));

            press(session, 'c', 'q');
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void debugSimulationMirrorsSuccessfulFinalCommandsIncludingMacros() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            Path macro = tempDir.resolve("data/demo/function/macro.mcfunction");
            Files.createDirectories(macro.getParent());
            Files.writeString(macro, "$say $(message)\n", StandardCharsets.UTF_8);
            Path file = write("mirror.mcfunction", """
                    scoreboard objectives add pts dummy
                    scoreboard players set Alice pts 10
                    gamerule keep_inventory true
                    function demo:macro {message:"expanded in game"}
                    say done
                    """);
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            EmacsSession session = session(file, server);

            press(session, 'c', 'd');
            press(session, 'c', 'r');
            pumpUntil(session, () -> session.debugSession() == null);

            assertEquals(List.of(
                    "scoreboard objectives add pts dummy",
                    "scoreboard players set Alice pts 10",
                    "gamerule keep_inventory true",
                    "say expanded in game",
                    "say done"), server.sentCommands);
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void debugTagRemoveExecutesOnServerAndRefreshesTagsByUuid() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            String playerUuid = "00000001-0000-0002-0000-000300000004";
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            server.readyOutputLines = List.of(
                    "Steve has the following entity data: {id:\"minecraft:player\","
                            + "UUID:[I;1,2,3,4],Tags:[\"remove_me\",\"keep\"]}");
            server.executeOutputLinesByCommand.put(
                    "tag @a remove remove_me", List.of("Removed tag 'remove_me' from Steve"));
            server.executeOutputLinesByCommand.put(
                    "data get entity " + playerUuid + " Tags",
                    List.of("Steve has the following entity data: [\"from_server\",\"keep\"]"));
            Path file = write("remove-tag.mcfunction", "tag @a remove remove_me\n");
            EmacsSession session = session(file, server);

            press(session, 'c', 'd');
            press(session, 'c', 'r');
            pumpUntil(session, () -> session.debugSession() == null);

            assertEquals(List.of(
                    "tag @a remove remove_me",
                    "data get entity " + playerUuid + " Tags"), server.executedCommands);
            assertEquals(List.of(), server.sentCommands);
            GameContext loaded = session.gameContextSnapshot();
            assertEquals(1, loaded.entities().size());
            String snbt = loaded.entities().getFirst().toSnbt();
            assertTrue(snbt.contains("from_server"), snbt);
            assertTrue(snbt.contains("keep"), snbt);
            assertTrue(!snbt.contains("remove_me"), snbt);
            assertTrue(session.message().startsWith("Debug simulation finished"), session.message());
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void debugObjectiveRemoveExecutesOnServerThenDeletesLocalObjective() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            server.executeOutputLinesByCommand.put(
                    "scoreboard objectives remove vmr.run", List.of("Removed objective vmr.run"));
            Path file = write("remove-objective.mcfunction", """
                    scoreboard objectives add vmr.run dummy
                    scoreboard players set Alice vmr.run 5
                    scoreboard objectives remove vmr.run
                    """);
            EmacsSession session = session(file, server);

            press(session, 'c', 'd');
            press(session, 'c', 'r');
            pumpUntil(session, () -> session.debugSession() == null);

            assertEquals(List.of("scoreboard objectives remove vmr.run"), server.executedCommands);
            assertEquals(List.of(
                    "scoreboard objectives add vmr.run dummy",
                    "scoreboard players set Alice vmr.run 5"), server.sentCommands);
            assertFalse(server.sentCommands.contains("scoreboard objectives remove vmr.run"));
            GameContext loaded = session.gameContextSnapshot();
            assertFalse(loaded.scoreboard().hasObjective("vmr.run"));
            assertTrue(session.message().startsWith("Debug simulation finished: commands=3;"),
                    session.message());
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void debugNonDummyScoresSyncOnlyBeforeScoreboardReadingCommandsAndKeepVirtualHolders()
            throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            String entityQuery = "execute as @e run data get entity @s";
            String playerQuery = "execute as @a run data get entity @s UUID";
            String pigUuid = "00000005-0000-0006-0000-000700000008";
            String scoreQuery = "scoreboard players list " + pigUuid;
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            server.executeOutputLinesByCommand.put(entityQuery, List.of(
                    "Pig has the following entity data: "
                            + "{Pos:[0.0d,64.0d,0.0d],UUID:[I;5,6,7,8]}"));
            server.queueExecuteOutput(scoreQuery, List.of(
                    pigUuid + " has 1 score(s):", "[break_spawner]: 11"));
            server.queueExecuteOutput(scoreQuery, List.of(
                    pigUuid + " has 1 score(s):", "[break_spawner]: 20"));
            Path file = write("sync-non-dummy.mcfunction", """
                    scoreboard objectives add break_spawner minecraft.mined:minecraft.spawner
                    scoreboard objectives add pts dummy
                    scoreboard players set Virtual break_spawner 7
                    scoreboard players set @e break_spawner 1
                    say no-sync
                    scoreboard players add @e break_spawner 1
                    say still-no-sync
                    execute if score %s break_spawner matches 20 run scoreboard players set Marker break_spawner 1
                    """.formatted(pigUuid));
            EmacsSession session = session(file, server);

            press(session, 'c', 'd');
            press(session, 'c', 'r');
            pumpUntil(session, () -> session.debugSession() == null);

            assertEquals(List.of(entityQuery, playerQuery), server.executedCommands,
                    "显式 UUID 的分数读取不应再次查询全部实体");
            assertEquals(List.of(scoreQuery, scoreQuery),
                    server.chatExecutedCommands.stream()
                            .filter(command -> command.startsWith("scoreboard players list "))
                            .toList());
            GameContext loaded = session.gameContextSnapshot();
            assertEquals(Integer.valueOf(20), loaded.scoreboard().get(pigUuid, "break_spawner"),
                    "execute if score 读取前应同步到服务端的最新分数 20");
            assertEquals(Integer.valueOf(7), loaded.scoreboard().get("Virtual", "break_spawner"),
                    "虚拟持有者不随服务端实体分数同步变化");
            assertEquals(Integer.valueOf(1), loaded.scoreboard().get("Marker", "break_spawner"),
                    "execute if score 条件应基于同步后的 20 成立");
            assertTrue(session.message().startsWith("Debug simulation finished"), session.message());
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void debugNonDummySyncDropsScoresTheServerNoLongerHas() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            String entityQuery = "execute as @e run data get entity @s";
            String pigUuid = "00000005-0000-0006-0000-000700000008";
            String scoreQuery = "scoreboard players list " + pigUuid;
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            server.executeOutputLinesByCommand.put(entityQuery, List.of(
                    "Pig has the following entity data: "
                            + "{Pos:[0.0d,64.0d,0.0d],UUID:[I;5,6,7,8]}"));
            server.executeOutputLinesByCommand.put(scoreQuery,
                    List.of(pigUuid + " has no scores to show"));
            Path file = write("sync-no-score.mcfunction", """
                    scoreboard objectives add break_spawner minecraft.mined:minecraft.spawner
                    scoreboard players set @e break_spawner 7
                    scoreboard players set Virtual break_spawner 3
                    say no-sync
                    execute if score %s break_spawner matches 7 run scoreboard players set Marker break_spawner 1
                    say done
                    """.formatted(pigUuid));
            EmacsSession session = session(file, server);

            press(session, 'c', 'd');
            press(session, 'c', 'r');
            pumpUntil(session, () -> session.debugSession() == null);

            assertEquals(List.of(), server.executedCommands,
                    "显式 UUID 的分数读取应只查询该持有者的分数，不查询实体列表");
            assertEquals(List.of(scoreQuery),
                    server.chatExecutedCommands.stream()
                            .filter(command -> command.startsWith("scoreboard players list "))
                            .toList());
            GameContext loaded = session.gameContextSnapshot();
            assertNull(loaded.scoreboard().get(pigUuid, "break_spawner"),
                    "服务端未赋分的实体不应保留旧分数");
            assertEquals(Integer.valueOf(3), loaded.scoreboard().get("Virtual", "break_spawner"));
            assertNull(loaded.scoreboard().get("Marker", "break_spawner"),
                    "旧分数被清除后，execute if score 不应再匹配 7");
            assertTrue(session.message().startsWith("Debug simulation finished"), session.message());
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void debugCompletionStopsAndCleansServer() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            Path file = write("finish.mcfunction", "say one\n");
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            EmacsSession session = session(file, server);

            press(session, 'c', 'd');
            press(session, 'c', 'r');
            assertEquals(1, server.startCalls);
            pumpUntil(session, () -> session.debugSession() == null);

            assertEquals(1, server.stopCalls);
            assertEquals(1, server.cleanupCalls);
            assertEquals(MinecraftServerStatus.STOPPED, server.status());
            assertTrue(session.message().startsWith("Debug simulation finished"), session.message());
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void debugRunReportsUnrecognizedFunctionAndDoesNotExecuteAnyOfItsLines() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            Path functions = tempDir.resolve("data/demo/function");
            Files.createDirectories(functions);
            Files.writeString(functions.resolve("bad.mcfunction"),
                    "say bad-before\nsetblock ~ ~ ~ stone\nsay bad-after\n",
                    StandardCharsets.UTF_8);
            Path file = functions.resolve("main.mcfunction");
            Files.writeString(file, "function demo:bad\nsay after\n", StandardCharsets.UTF_8);
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            EmacsSession session = session(file, server);

            press(session, 'c', 'd');
            press(session, 'c', 'r');
            pumpUntil(session, () -> session.debugSession() == null);

            assertTrue(session.message().startsWith("Debug simulation finished with 1 failed command(s);"),
                    session.message());
            String report = outputText(session);
            assertTrue(report.contains("[错误]"), report);
            assertTrue(report.contains("无法解析"), report);
            assertTrue(report.contains("setblock"), report);
            assertFalse(report.contains("bad-before"), "出错函数一行都不应执行：" + report);
            assertFalse(report.contains("bad-after"), "出错函数一行都不应执行：" + report);
            assertTrue(report.contains("after"), "调用者后续命令应继续执行：" + report);
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void debugWaitsForServerReadyAndLoadsEntitySnapshotBeforeStarting() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            Path file = write("entities.mcfunction", "say ready\n");
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOutputLines = List.of(
                    "\"RT Player\" has the following entity data: [I; 0, 0, 0, 2]",
                    "\"RT Pig\" has the following entity data: "
                            + "{Brain: {memories: {}}, UUID: [I; 0, 0, 0, 1], "
                            + "Tags: [\"rt_probe\"], Pos: [0.5d, 100.5d, 0.5d], attributes: []}",
                    "\"RT Player\" has the following entity data: "
                            + "{UUID: [I; 0, 0, 0, 2], Pos: [1.0d, 100.5d, 2.0d], "
                            + "playerGameType: 0, Inventory: []}");
            EmacsSession session = session(file, server);

            press(session, 'c', 'd');
            press(session, 'c', 'r');

            assertEquals(DebugState.NEW, session.debugSession().getState());
            assertTrue(!session.message().startsWith("Debug simulation finished"), session.message());

            server.ready();
            pumpUntil(session, () -> session.debugSession() == null);

            GameContext loaded = session.gameContextSnapshot();
            assertEquals(2, loaded.entities().size());
            assertTrue(loaded.entities().getFirst().toSnbt().contains("rt_probe"),
                    loaded.entities().getFirst().toSnbt());
            assertTrue(loaded.entities().getFirst().toSnbt().contains("100.5d"),
                    loaded.entities().getFirst().toSnbt());
            assertTrue(loaded.entities().stream().anyMatch(entity ->
                    entity.get("id") instanceof NbtString id
                            && id.value().equals("minecraft:player")
                            && entity.toSnbt().contains("playerGameType")),
                    "启动快照应通过玩家 UUID 查询补回 player 类型");
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void executeAsTraceRendersLinkedCallerUuidsAndJumpsToEntityTreeEntry() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            server.readyOutputLines = List.of(
                    "Pig has the following entity data: {id:\"minecraft:pig\","
                            + "Pos:[0.0d,64.0d,0.0d],UUID:[I;5,6,7,8]}",
                    "Steve has the following entity data: {id:\"minecraft:player\","
                            + "Pos:[1.0d,64.0d,2.0d],UUID:[I;1,2,3,4]}");
            Path file = write("execute-as-trace.mcfunction",
                    "execute as @e if entity @s run say hi\n");
            EmacsSession session = session(file, server);
            session.resize(40, 160);

            press(session, 'c', 'd');
            session.handleKey(KeyEvent.ctrl('x'));
            session.handleKey(KeyEvent.character(' '));
            press(session, 'c', 'r');
            pumpUntil(session, () -> session.debugSession() != null
                    && session.debugSession().getState() == DebugState.PAUSED
                    && session.lineIndex() == 0);

            String pigUuid = "00000005-0000-0006-0000-000700000008";
            Screen screen = EmacsRenderer.render(session, 40, 160);
            int callerRow = -1;
            for (int row = 0; row < screen.lines().size(); row++) {
                if (screen.plainLine(row).contains(pigUuid)) {
                    callerRow = row;
                    break;
                }
            }
            assertTrue(callerRow >= 0, "调试图应显示 as 调用者 UUID");
            assertTrue(screen.lines().get(callerRow).contains(
                            EmacsRenderer.DEBUG_TREE_LINK_STYLE + pigUuid),
                    "调用者 UUID 应渲染为可跳转下划线:" + screen.lines().get(callerRow));

            String callerPath = DebugExecuteTraceTree.ROOT_PATH + "/0/0/0";
            for (int i = 0; i < 20 && !callerPath.equals(session.debugSelectedStorageTreePath()); i++) {
                press(session, 'p');
            }
            assertEquals(callerPath, session.debugSelectedStorageTreePath());
            session.handleKey(KeyEvent.ctrl('c'));
            session.handleKey(KeyEvent.character('g'));

            assertEquals(DebugStorageTree.ENTITIES_PATH + "/0",
                    session.debugSelectedStorageTreePath());
            assertEquals("Jumped to entity: " + pigUuid, session.message());
            Screen jumped = EmacsRenderer.render(session, 40, 160);
            assertTrue(jumped.lines().stream().anyMatch(line ->
                            line.contains(EmacsRenderer.DEBUG_TREE_SELECTED_STYLE) && line.contains(pigUuid)),
                    "跳转后实体树中的对应条目应可见并处于选中状态");
            assertTrue(server.sentCommands.stream()
                            .noneMatch(command -> command.startsWith("tellraw @a")),
                    "从调用者链接跳转只选中实体节点，不应自动发送传送消息：" + server.sentCommands);
            session.handleKey(KeyEvent.ctrl('c'));
            session.handleKey(KeyEvent.character('g'));
            assertTrue(server.sentCommands.stream()
                            .anyMatch(command -> command.startsWith("tellraw @a")),
                    "选中实体节点后按 C-c g 应发送传送消息：" + server.sentCommands);
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void pressingCtrlCGOnSelectedEntityTreeNodeSendsTeleportTellrawToServer() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            server.readyOutputLines = List.of(
                    "Pig has the following entity data: {id:\"minecraft:pig\","
                            + "Pos:[1.5d,64.0d,-2.5d],UUID:[I;5,6,7,8]}",
                    "Steve has the following entity data: {id:\"minecraft:player\","
                            + "Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}");
            Path file = write("entity-tree-tellraw.mcfunction", "say one\n");
            EmacsSession session = session(file, server);
            session.resize(40, 160);
            try {
                press(session, 'c', 'd');
                session.handleKey(KeyEvent.ctrl('x'));
                session.handleKey(KeyEvent.character(' '));
                press(session, 'c', 'r');
                pumpUntil(session, () -> session.debugSession() != null
                        && session.debugSession().getState() == DebugState.PAUSED
                        && session.lineIndex() == 0);

                String pigCommand = expectedTellraw(
                        "00000005-0000-0006-0000-000700000008",
                        "minecraft:pig", "1.5 64 -2.5");
                String playerCommand = expectedTellraw(
                        "00000001-0000-0002-0000-000300000004",
                        "minecraft:player", "0 0 0");
                assertFalse(server.sentCommands.stream()
                                .anyMatch(command -> command.startsWith("tellraw @a")),
                        server.sentCommands.toString());

                session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
                for (int i = 0; i < 4; i++) {
                    press(session, 'n');
                }
                assertEquals(DebugStorageTree.ENTITIES_PATH, session.debugSelectedStorageTreePath());
                session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
                press(session, 'n');
                assertEquals(DebugStorageTree.ENTITIES_PATH + "/0",
                        session.debugSelectedStorageTreePath());
                assertFalse(server.sentCommands.stream()
                                .anyMatch(command -> command.startsWith("tellraw @a")),
                        "仅选中节点不应发送传送消息：" + server.sentCommands);
                session.handleKey(KeyEvent.ctrl('c'));
                session.handleKey(KeyEvent.character('g'));
                assertEquals(1, server.sentCommands.stream().filter(pigCommand::equals).count(),
                        server.sentCommands.toString());

                press(session, 'n');
                assertEquals(DebugStorageTree.ENTITIES_PATH + "/1",
                        session.debugSelectedStorageTreePath());
                assertFalse(server.sentCommands.stream().anyMatch(playerCommand::equals),
                        "移动到另一个实体节点时不应自动发送：" + server.sentCommands);
                session.handleKey(KeyEvent.ctrl('c'));
                session.handleKey(KeyEvent.character('g'));
                assertEquals(1, server.sentCommands.stream().filter(playerCommand::equals).count(),
                        server.sentCommands.toString());
                assertTrue(server.executedCommands.stream()
                                .noneMatch(command -> command.startsWith("tellraw ")),
                        server.executedCommands.toString());
            } finally {
                if (session.debugSession() != null) {
                    session.debugSession().close();
                }
            }
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    private static String expectedTellraw(String uuid, String entityType, String coordinates) {
        return "tellraw @a [{\"text\":\"[点击传送至 " + uuid + "]\",\"color\":\"green\","
                + "\"underlined\":1b,\"click_event\":{\"action\":\"run_command\","
                + "\"command\":\"tp " + coordinates + "\"},"
                + "\"hover_event\":{\"action\":\"show_text\",\"value\":["
                + "{\"selector\":\"" + uuid + "\"},"
                + "{\"text\":\"\\n\"},"
                + "{\"translate\":\"gui.entity_tooltip.type\",\"with\":["
                + "{\"translate\":\"entity." + entityType.replace(':', '.') + "\"}]},"
                + "{\"text\":\"\\n" + uuid + "\"}]}}]";
    }

    @Test
    void debugStepPreviewEvaluatesBlockConditionsFromGameContext() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            Path file = write("if-block-preview.mcfunction",
                    "execute if block 0 64 0 minecraft:stone run function demo:foo\n");
            EmacsSession session = session(file, server);
            session.loadGameContext(GameContext.blank().withBlocks(List.of(new ReferencedBlock(
                    "minecraft:overworld", 0, 64, 0, "minecraft:stone", null, Map.of(),
                    ReferencedBlock.BlockEntityState.UNKNOWN, null))));
            session.resize(40, 160);

            press(session, 'c', 'd');
            session.handleKey(KeyEvent.ctrl('x'));
            session.handleKey(KeyEvent.character(' '));
            press(session, 'c', 'r');
            pumpUntil(session, () -> session.debugSession() != null
                    && session.debugSession().getState() == DebugState.PAUSED
                    && session.lineIndex() == 0);

            press(session, 'c', 's');
            assertTrue(session.message().contains("Next line calls a function"), session.message());
            Screen preview = EmacsRenderer.render(session, 40, 160);
            assertTrue(preview.lines().stream().anyMatch(line ->
                            line.contains("if 子命令：通过")),
                    "步进预演应显示方块条件通过：" + preview.lines());
            assertTrue(preview.lines().stream().anyMatch(line ->
                            line.contains("方块谓词：minecraft:stone")),
                    "步进预演应显示方块谓词：" + preview.lines());
            assertTrue(preview.lines().stream().anyMatch(line -> line.contains("run 子命令")),
                    "方块条件通过后预演应显示 run 子命令：" + preview.lines());
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void debugStepPreviewShowsAsCallersAndLinksFromCurrentContext() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            Path tag = tempDir.resolve("data/demo/tags/entity_type/animals.json");
            Files.createDirectories(tag.getParent());
            Files.writeString(tag, "{\"values\":[\"minecraft:pig\"]}", StandardCharsets.UTF_8);
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            server.readyOutputLines = List.of(
                    "Pig has the following entity data: {id:\"minecraft:pig\","
                            + "Pos:[0.0d,64.0d,0.0d],UUID:[I;5,6,7,8]}");
            Path file = write("execute-as-preview.mcfunction",
                    "execute as @e[type=#demo:animals] if entity @s run function demo:foo\n");
            EmacsSession session = session(file, server);
            session.resize(40, 160);

            press(session, 'c', 'd');
            session.handleKey(KeyEvent.ctrl('x'));
            session.handleKey(KeyEvent.character(' '));
            press(session, 'c', 'r');
            pumpUntil(session, () -> session.debugSession() != null
                    && session.debugSession().getState() == DebugState.PAUSED
                    && session.lineIndex() == 0);

            press(session, 'c', 's');
            assertTrue(session.message().contains("Next line calls a function"), session.message());
            String pigUuid = "00000005-0000-0006-0000-000700000008";
            Screen preview = EmacsRenderer.render(session, 40, 160);
            assertTrue(preview.lines().stream().anyMatch(line ->
                            line.contains(EmacsRenderer.DEBUG_TREE_LINK_STYLE + pigUuid)),
                    "步进预演应显示 as 调用者 UUID 链接：" + preview.lines());
            assertTrue(preview.lines().stream().anyMatch(line ->
                            line.contains("as 子命令：@e[type=#demo:animals]，匹配 1 个实体")),
                    "步进预演应显示 as 子命令及匹配数量：" + preview.lines());
            assertTrue(preview.lines().stream().anyMatch(line -> line.contains("run 子命令")),
                    "匹配到调用者后预演应显示 run 子命令：" + preview.lines());
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void debugExecuteRunMirrorsAsAtContextToServer() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            server.readyOutputLines = List.of(
                    "Pig has the following entity data: {id:\"minecraft:pig\","
                            + "Pos:[0.0d,64.0d,0.0d],UUID:[I;5,6,7,8]}",
                    "Steve has the following entity data: {id:\"minecraft:player\","
                            + "Pos:[10.0d,64.0d,10.0d],UUID:[I;1,2,3,4]}");
            Path file = write("mirror-execute-context.mcfunction",
                    "execute as @e at @s run say hi\n");
            EmacsSession session = session(file, server);

            press(session, 'c', 'd');
            press(session, 'c', 'r');
            pumpUntil(session, () -> session.debugSession() == null);

            assertEquals(List.of(
                    "execute as 00000005-0000-0006-0000-000700000008"
                            + " at 00000005-0000-0006-0000-000700000008 run say hi",
                    "execute as 00000001-0000-0002-0000-000300000004"
                            + " at 00000001-0000-0002-0000-000300000004 run say hi"),
                    server.sentCommands);
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void debugTellrawSendsToServerAndLogsFormattedSimulatedTextAtInfoLevel() throws Exception {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            String command = "tellraw @a {\"text\":\"Hello \",\"color\":\"gold\","
                    + "\"extra\":[{\"text\":\"World\",\"bold\":true}]}";
            Path file = write("tellraw-debug.mcfunction", command + "\n");
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.readyOnStart = true;
            server.readyOutputLines = List.of(
                    "Steve has the following entity data: {id:\"minecraft:player\","
                            + "Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}");
            EmacsSession session = session(file, server);

            press(session, 'c', 'd');
            press(session, 'c', 'r');
            pumpUntil(session, () -> session.debugSession() == null);

            assertEquals(List.of(command), server.sentCommands);
            assertTrue(server.executedCommands.isEmpty(),
                    "tellraw 应发送到服务端，不应等待可能不存在的控制台反馈");
            EditorBuffer report = null;
            for (EditorWindow window : session.windows()) {
                if (window.buffer().displayName().equals("*RedTrace Output*")) {
                    report = window.buffer();
                    break;
                }
            }
            assertNotNull(report);
            int lineIndex = -1;
            for (int i = 0; i < report.lineCount(); i++) {
                if (report.line(i).contains("Hello World")) {
                    lineIndex = i;
                    break;
                }
            }
            assertTrue(lineIndex >= 0, "调试输出应包含模拟的 tellraw 文本");
            FormattedText line = report.formattedLine(lineIndex);
            assertNotNull(line);
            assertEquals(Integer.valueOf(SimulationOutputLevel.INFO.backgroundColor()),
                    line.styleAt(0).bgRgb(), "tellraw 模拟输出应使用信息级时间戳");
            assertEquals(Integer.valueOf(0xFFAA00),
                    line.styleAt(line.plain().indexOf("Hello")).rgb());
            assertTrue(line.styleAt(line.plain().indexOf("World")).bold());
            assertTrue(session.message().startsWith("Debug simulation finished"),
                    session.message());
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    @Test
    void serverStartFailurePreventsDebugAndStillRunsCleanup() throws IOException {
        EditorLocalization.Snapshot snapshot = EditorLocalization.snapshot();
        try {
            EditorLocalization.initialize(tempDir, Locale.US);
            Path file = write("fail.mcfunction", "say one\n");
            FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
            server.startError = "Minecraft server is not installed; download it in server settings first";
            EmacsSession session = session(file, server);

            press(session, 'c', 'd');
            press(session, 'c', 'r');

            assertEquals(1, server.startCalls);
            assertEquals(1, server.stopCalls);
            assertEquals(1, server.cleanupCalls);
            assertNull(session.debugSession());
            assertEquals(MinecraftServerStatus.STOPPED, session.minecraftServerStatus());
            assertTrue(session.message().contains("Minecraft server is not installed"), session.message());
            assertTrue(session.message().startsWith("Debug simulation failed to start:"), session.message());
        } finally {
            EditorLocalization.restore(snapshot);
        }
    }

    private Path write(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private static EmacsSession session(Path file, FakeMinecraftServerLifecycle server) throws IOException {
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.setMinecraftServerLifecycle(server);
        session.resize(24, 80);
        return session;
    }

    private static String outputText(EmacsSession session) {
        for (EditorWindow window : session.windows()) {
            EditorBuffer buffer = window.buffer();
            if (buffer.displayName().equals("*RedTrace Output*")) {
                StringBuilder text = new StringBuilder();
                for (int i = 0; i < buffer.lineCount(); i++) {
                    if (i > 0) {
                        text.append('\n');
                    }
                    text.append(buffer.line(i));
                }
                return text.toString();
            }
        }
        return "";
    }

    private static void press(EmacsSession session, char... keys) {
        for (char key : keys) {
            session.handleKey(KeyEvent.ctrl(key));
        }
    }

    private static void pumpUntil(EmacsSession session, java.util.function.BooleanSupplier condition)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            session.processDebugEvents();
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(5);
        }
        session.processDebugEvents();
        if (!condition.getAsBoolean()) {
            fail("timed out waiting for debug completion; message=" + session.message());
        }
    }
}
