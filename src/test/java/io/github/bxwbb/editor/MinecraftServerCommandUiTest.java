package io.github.bxwbb.editor;

import io.github.bxwbb.debug.DebugState;
import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.server.MinecraftClientLaunch;
import io.github.bxwbb.server.MinecraftClientLauncher;
import io.github.bxwbb.server.MinecraftServerSettings;
import io.github.bxwbb.server.MinecraftServerStatus;
import io.github.bxwbb.simulate.FunctionSimulator;
import io.github.bxwbb.simulate.GameContext;
import io.github.bxwbb.simulate.ReferencedBlock;
import io.github.bxwbb.simulate.Scoreboard;
import io.github.bxwbb.simulate.TargetSelector;
import io.github.bxwbb.storage.NbtString;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class MinecraftServerCommandUiTest {
    private static final String USAGE =
            "Usage: mts -c \"<command>\" | mts -u (update_all) | mts -ue (update_entity) | mts -us (update_scoreboard) | mts -j \"<player>\" (join_client) | mts -s [-Xms<size> -Xmx<size>] (start_server) | mts -rs [-Xms<size> -Xmx<size>] (reset_start_server)";
    private static final String ENTITY_QUERY = "execute as @e run data get entity @s";
    private static final String PLAYER_UUID_QUERY = "execute as @a run data get entity @s UUID";
    private static final String PLAYER_ENTITY = """
            {id:"minecraft:player",Pos:[1.0d,64.0d,2.0d],UUID:[I;1,2,3,4]}
            """.strip();
    private static final String PIG_ENTITY = """
            {id:"minecraft:pig",Pos:[0.0d,64.0d,0.0d],UUID:[I;5,6,7,8]}
            """.strip();
    private static final String ARMOR_STAND_ENTITY = """
            {id:"minecraft:armor_stand",Pos:[2.0d,64.0d,2.0d],UUID:[I;9,10,11,12]}
            """.strip();
    private static final String PLAYER_ENTITY_WITHOUT_ID = """
            {Pos:[1.0d,64.0d,2.0d],UUID:[I;1,2,3,4],playerGameType:0,Inventory:[],foodLevel:20}
            """.strip();
    private static final String PIG_ENTITY_WITHOUT_ID = """
            {Pos:[0.0d,64.0d,0.0d],UUID:[I;5,6,7,8]}
            """.strip();

    @TempDir
    Path tempDir;

    private EditorLocalization.Snapshot localizationSnapshot;
    private EmacsSession session;

    @BeforeEach
    void setUp() {
        localizationSnapshot = EditorLocalization.snapshot();
        EditorLocalization.initialize(tempDir, Locale.US);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        EditorLocalization.restore(localizationSnapshot);
    }

    @Test
    void bareMtsOnlyShowsUsageWithoutOpeningPromptOrExecutingServerCommand() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        session = session(write("bare.mcfunction", "say first\n"), server);

        invokeExtendedCommand("mts");
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals("", session.prompt());
        assertEquals("", session.minibuffer());
        assertEquals(USAGE, session.message());
        assertTrue(server.executedCommands.isEmpty());

        invokeExtendedCommand("minecraft_test_server");
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals("", session.prompt());
        assertEquals(USAGE, session.message());
        assertTrue(server.executedCommands.isEmpty());
    }

    @Test
    void quotedCommandIsSentAndResponseShownWithoutReopeningThePrompt() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session = session(write("quoted.mcfunction", "say first\nsay second\n"), server);
        startDebugAndPauseAtFirstBreakpoint();

        server.executeOutputLines = List.of("The game is frozen");
        invokeExtendedCommand("mts -c \"say \\\"hello\\\"\"");

        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals("", session.prompt());
        assertEquals("", session.minibuffer());
        pumpUntil(() -> session.message().equals("The game is frozen"));
        assertEquals(List.of("say \"hello\""), server.executedCommands);
        assertTrue(outputText().contains("Minecraft server command: say \"hello\""));
        assertTrue(outputText().contains("The game is frozen"));
        assertEquals(DebugState.PAUSED, session.debugSession().getState());
    }

    @Test
    void escapedBackslashMultilineSummaryAndRepeatedCommandWork() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session = session(write("backslash.mcfunction", "say first\n"), server);
        startDebugAndPauseAtFirstBreakpoint();

        server.executeOutputLines = List.of("Line one", "Line two");
        invokeExtendedCommand("mts -c \"say C:\\\\temp\"");
        pumpUntil(() -> session.message().equals("Line one | Line two"));
        assertEquals(List.of("say C:\\temp"), server.executedCommands);

        server.executeOutputLines = List.of("Repeated response");
        invokeExtendedCommand("");
        pumpUntil(() -> session.message().equals("Repeated response"));
        assertEquals(List.of("say C:\\temp", "say C:\\temp"), server.executedCommands);
    }

    @Test
    void commandErrorsNoFeedbackAndTimeoutsAreStillReported() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session = session(write("responses.mcfunction", "say first\n"), server);
        startDebugAndPauseAtFirstBreakpoint();

        server.executeError = "server offline";
        invokeExtendedCommand("mts -c \"fail-me\"");
        pumpUntil(() -> session.message()
                .equals("Minecraft server command failed: server offline"));
        assertTrue(outputText().contains("[错误] server offline"));

        server.executeError = "";
        server.executeOutputLines = List.of();
        server.executeTimedOut = true;
        invokeExtendedCommand("mts -c \"silent\"");
        pumpUntil(() -> session.message().equals("Minecraft server command timed out"));

        server.executeTimedOut = false;
        invokeExtendedCommand("mts -c \"no-feedback\"");
        pumpUntil(() -> session.message()
                .equals("Minecraft server command returned no text feedback"));
        assertEquals(List.of("fail-me", "silent", "no-feedback"), server.executedCommands);
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
    }

    @Test
    void missingTargetSelectorIsShownAsWarningWithoutFailingTheDebugRun() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session = session(write("no-target.mcfunction",
                "tag @e[tag=missing] remove missing\n"), server);
        startDebugAndPauseAtFirstBreakpoint();

        assertTrue(outputText().contains("[警告] 没有找到匹配目标选择器的实体：@e[tag=missing]"),
                outputText());
        assertFalse(outputText().contains("[错误] 没有找到匹配目标选择器的实体：@e[tag=missing]"));

        press(session, 'c', 'n');
        pumpUntil(() -> session.debugSession() == null
                && session.message().startsWith("Debug simulation finished"));
        assertTrue(session.message().startsWith("Debug simulation finished: commands=1;"),
                session.message());
    }

    @Test
    void pausedFunctionNameUnderlineDoesNotExtendIntoLinePadding() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        Path helper = tempDir.resolve("data/demo/function/lib/helper.mcfunction");
        Files.createDirectories(helper.getParent());
        Files.writeString(helper, "say helper\n", StandardCharsets.UTF_8);
        session = session(write("function-call.mcfunction", """
                say start
                function demo:lib/helper
                say end
                """), server);

        press(session, 'c', 'd');
        press(session, 'n');
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character(' '));
        session.handleKey(KeyEvent.meta('<'));
        press(session, 'c', 'r');
        pumpUntil(() -> session.debugSession() != null
                && session.debugSession().getState() == DebugState.PAUSED
                && session.lineIndex() == 1);

        Screen screen = EmacsRenderer.render(session, 24, 120);
        int row = -1;
        for (int i = 0; i < screen.lines().size(); i++) {
            if (screen.plainLine(i).contains("function demo:lib/helper")) {
                row = i;
                break;
            }
        }
        assertTrue(row >= 0, "应渲染暂停的函数调用行");
        String rawRow = screen.lines().get(row);
        assertTrue(rawRow.contains(EmacsRenderer.DEBUG_COMMAND_STYLE + "function"),
                "暂停行仍应保留命令名语法高亮：" + rawRow);
        String functionSegment = EmacsRenderer.DEBUG_FUNCTION_NAME_STYLE + "demo:lib/helper";
        int segment = rawRow.indexOf(functionSegment);
        assertTrue(segment >= 0, rawRow);
        int afterFunction = segment + functionSegment.length();
        assertTrue(rawRow.startsWith("\u001b[0m" + EmacsRenderer.DEBUG_LINE_HIGHLIGHT_STYLE, afterFunction),
                "函数名之后应先重置终端属性，再切回暂停行样式，避免下划线延伸到行尾：" + rawRow);
    }

    @Test
    void updateEntityRefreshesContextAndKeepsPlayers() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.readyOutputLines = List.of(entityLine("Old", PIG_ENTITY));
        session = session(write("update-entity.mcfunction", "say first\n"), server);
        startDebugAndPauseAtFirstBreakpoint();
        assertEquals(List.of("minecraft:pig"), entityIds(session.gameContextSnapshot()));

        server.executeOutputLines = List.of(
                entityLine("Steve", PLAYER_ENTITY),
                entityLine("Stand", ARMOR_STAND_ENTITY));
        invokeExtendedCommand("mts -ue");
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
        assertEquals("", session.prompt());
        pumpUntil(() -> session.message()
                .equals("Refreshed 2 Minecraft entities (including players)"));

        assertEquals(List.of(ENTITY_QUERY), server.executedCommands);
        assertEquals(List.of("minecraft:player", "minecraft:armor_stand"),
                entityIds(session.gameContextSnapshot()));
        assertTrue(outputText().contains("Minecraft server command: " + ENTITY_QUERY));
        assertTrue(outputText().contains("Refreshed 2 Minecraft entities (including players)"));

        server.executeOutputLines = List.of(entityLine("Pig", PIG_ENTITY));
        invokeExtendedCommand("mts -ue");
        pumpUntil(() -> session.message()
                .equals("Refreshed 1 Minecraft entities (including players)"));
        assertEquals(List.of(ENTITY_QUERY, ENTITY_QUERY), server.executedCommands);
        assertEquals(List.of("minecraft:pig"), entityIds(session.gameContextSnapshot()));

        server.executeError = "server offline";
        invokeExtendedCommand("mts -ue");
        pumpUntil(() -> session.message()
                .equals("Minecraft server entity refresh failed: server offline"));
        assertEquals(List.of("minecraft:pig"), entityIds(session.gameContextSnapshot()),
                "实体查询失败时不应清空原实体列表");
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
    }

    @Test
    void updateEntityRestoresPlayerTypesSoAllScoreboardSelectorsWork() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.readyOutputLines = List.of(
                entityLine("Steve", PLAYER_ENTITY_WITHOUT_ID),
                entityLine("Pig", PIG_ENTITY_WITHOUT_ID));
        session = session(write("selectors.mcfunction", """
                scoreboard objectives add vmr.run dummy
                scoreboard objectives add vmr.e dummy
                scoreboard objectives add vmr.p dummy
                scoreboard objectives add vmr.r dummy
                scoreboard players set @a vmr.run 0
                scoreboard players set @e vmr.e 1
                scoreboard players set @p vmr.p 2
                scoreboard players set @r vmr.r 3
                """), server);
        startDebugAndPauseAtFirstBreakpoint();
        assertFalse(entityIds(session.gameContextSnapshot()).contains("minecraft:player"),
                "复现服务端 data get 缺少 id 的上下文");

        server.executeOutputLinesByCommand.put(ENTITY_QUERY, List.of(
                entityLine("Steve", PLAYER_ENTITY_WITHOUT_ID),
                entityLine("Pig", PIG_ENTITY_WITHOUT_ID)));
        server.executeOutputLinesByCommand.put(PLAYER_UUID_QUERY,
                List.of(entityLine("Steve", "[I;1,2,3,4]")));
        invokeExtendedCommand("mts -ue");
        pumpUntil(() -> session.message()
                .equals("Refreshed 2 Minecraft entities (including players)"));
        assertEquals(List.of(ENTITY_QUERY, PLAYER_UUID_QUERY), server.executedCommands);

        GameContext refreshed = session.gameContextSnapshot();
        List<TargetSelector.Target> all = TargetSelector.select(
                "@e", refreshed.entities(), TargetSelector.Source.ORIGIN);
        List<TargetSelector.Target> players = TargetSelector.select(
                "@a", refreshed.entities(), TargetSelector.Source.ORIGIN);
        assertEquals(2, all.size(), "@e 应匹配玩家和猪");
        assertEquals(1, players.size(), "@a 应只匹配玩家");
        assertTrue(players.getFirst().entity().get("id") instanceof NbtString id
                && id.value().equals("minecraft:player"));
        assertEquals(players.getFirst().index(),
                TargetSelector.select("@p", refreshed.entities(), TargetSelector.Source.ORIGIN)
                        .getFirst().index());
        assertEquals(players.getFirst().index(),
                TargetSelector.select("@r", refreshed.entities(), TargetSelector.Source.ORIGIN)
                        .getFirst().index());

        press(session, 'c', 'n');
        pumpUntil(() -> session.debugSession() == null
                && session.message().startsWith("Debug simulation finished"));
        assertTrue(session.message().startsWith("Debug simulation finished: commands=8;"),
                session.message());

        GameContext finished = session.gameContextSnapshot();
        Scoreboard board = finished.scoreboard();
        List<TargetSelector.Target> finishedPlayers = TargetSelector.select(
                "@a", finished.entities(), TargetSelector.Source.ORIGIN);
        List<TargetSelector.Target> finishedAll = TargetSelector.select(
                "@e", finished.entities(), TargetSelector.Source.ORIGIN);
        String playerHolder = FunctionSimulator.scoreHolderKey(finishedPlayers.getFirst());
        String pigHolder = finishedAll.stream()
                .filter(target -> target.entity().get("id") == null)
                .map(FunctionSimulator::scoreHolderKey)
                .findFirst().orElseThrow();

        assertEquals(0, board.get(playerHolder, "vmr.run"));
        assertEquals(1, board.get(playerHolder, "vmr.e"));
        assertEquals(1, board.get(pigHolder, "vmr.e"));
        assertEquals(2, board.get(playerHolder, "vmr.p"));
        assertEquals(3, board.get(playerHolder, "vmr.r"));
        assertNull(board.get(pigHolder, "vmr.run"));
        assertNull(board.get(pigHolder, "vmr.p"));
        assertNull(board.get(pigHolder, "vmr.r"));
    }

    @Test
    void startupAndEntityRefreshUseEntityDataIdsWithoutSayTypeProbe() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.readyOutputLines = List.of(entityLine("Arrow",
                "{id:\"minecraft:arrow\",Pos:[0.0d,64.0d,0.0d],UUID:[I;13,14,15,16]}"));
        session = session(write("entity-type.mcfunction", "say first\n"), server);

        startDebugAndPauseAtFirstBreakpoint();
        assertEquals(List.of("minecraft:arrow"), entityIds(session.gameContextSnapshot()));
        assertTrue(server.chatExecutedCommands.isEmpty(),
                "启动快照应直接使用 data get 返回的 id，不应发送 say 类型探测：" + server.chatExecutedCommands);

        server.executeOutputLinesByCommand.put(ENTITY_QUERY, List.of(entityLine("Pig",
                "{id:\"minecraft:pig\",Pos:[0.0d,64.0d,0.0d],UUID:[I;5,6,7,8]}")));
        invokeExtendedCommand("mts -ue");
        pumpUntil(() -> session.message()
                .equals("Refreshed 1 Minecraft entities (including players)"));
        assertEquals(List.of("minecraft:pig"), entityIds(session.gameContextSnapshot()));
        assertEquals(List.of(ENTITY_QUERY), server.executedCommands);
        assertTrue(server.chatExecutedCommands.isEmpty(),
                "刷新实体不应发送 say 类型探测：" + server.chatExecutedCommands);

        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY_WITHOUT_ID)));
        server.executeOutputLinesByCommand.put(PLAYER_UUID_QUERY, List.of());
        invokeExtendedCommand("mts -ue");
        pumpUntil(() -> server.executedCommands.contains(PLAYER_UUID_QUERY)
                && session.message()
                .equals("Refreshed 1 Minecraft entities (including players)"));
        GameContext withoutId = session.gameContextSnapshot();
        assertEquals(1, withoutId.entities().size());
        assertNull(withoutId.entities().getFirst().get("id"),
                "缺少 id 的实体保持原样，不应再通过显示名或 say 推测类型");
        assertEquals(List.of(ENTITY_QUERY, ENTITY_QUERY, PLAYER_UUID_QUERY),
                server.executedCommands);
        assertTrue(server.chatExecutedCommands.isEmpty(),
                "缺少 id 的实体刷新也不应调用 say：" + server.chatExecutedCommands);
    }

    @Test
    void updateScoreboardCommandRefreshesAllObjectivesIncludingDummyAndLeavesVirtualHolders()
            throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        String pigUuid = "00000005-0000-0006-0000-000700000008";
        String listQuery = "scoreboard players list " + pigUuid;
        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY)));
        server.executeOutputLinesByCommand.put(listQuery,
                List.of(pigUuid + " has 2 score(s):", "[break_spawner]: 42", "[pts]: 9"));
        session = session(write("update-scoreboard.mcfunction", """
                scoreboard objectives add break_spawner minecraft.mined:minecraft.spawner
                scoreboard objectives add pts dummy
                scoreboard players set Virtual break_spawner 7
                scoreboard players set Virtual pts 5
                say paused
                say after
                """), server);

        press(session, 'n');
        press(session, 'n');
        press(session, 'n');
        press(session, 'n');
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character(' '));
        press(session, 'c', 'd');
        press(session, 'c', 'r');
        pumpUntil(() -> session.debugSession() != null
                && session.debugSession().getState() == DebugState.PAUSED
                && session.lineIndex() == 4);

        invokeExtendedCommand("mts -us");
        pumpUntil(() -> session.message()
                .equals("Refreshed Minecraft server scoreboard: 1 entities, 2 objectives, 2 scores"));

        assertEquals(List.of(ENTITY_QUERY), server.executedCommands);
        assertEquals(List.of(listQuery), server.chatExecutedCommands);
        GameContext loaded = session.gameContextSnapshot();
        assertEquals(Integer.valueOf(42), loaded.scoreboard().get(pigUuid, "break_spawner"));
        assertEquals(Integer.valueOf(9), loaded.scoreboard().get(pigUuid, "pts"));
        assertEquals(Integer.valueOf(7), loaded.scoreboard().get("Virtual", "break_spawner"));
        assertEquals(Integer.valueOf(5), loaded.scoreboard().get("Virtual", "pts"));
        assertEquals(DebugState.PAUSED, session.debugSession().getState());

        server.executeError = "server offline";
        invokeExtendedCommand("mts -us");
        pumpUntil(() -> session.message()
                .equals("Minecraft server scoreboard refresh failed: server offline"));
    }

    @Test
    void updateScoreboardWithoutObjectivesOnlyReportsNothingToUpdate() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session = session(write("update-scoreboard-empty.mcfunction", "say paused\n"), server);
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character(' '));
        press(session, 'c', 'd');
        press(session, 'c', 'r');
        pumpUntil(() -> session.debugSession() != null
                && session.debugSession().getState() == DebugState.PAUSED
                && session.lineIndex() == 0);

        invokeExtendedCommand("mts -us");

        assertEquals("No scoreboard objectives to update", session.message());
        assertTrue(server.executedCommands.isEmpty());
        assertEquals(DebugState.PAUSED, session.debugSession().getState());
    }

    @Test
    void updateAllRefreshesEntitiesAndAllScoreboardObjectives() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        String pigUuid = "00000005-0000-0006-0000-000700000008";
        String listQuery = "scoreboard players list " + pigUuid;
        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY)));
        server.executeOutputLinesByCommand.put(listQuery,
                List.of(pigUuid + " has 2 score(s):", "[break_spawner]: 42", "[pts]: 9"));
        session = session(write("update-all.mcfunction", "say paused\n"), server);
        GameContext context = GameContext.blank();
        context.scoreboard().addObjective("break_spawner", "minecraft.mined:minecraft.spawner");
        context.scoreboard().addObjective("pts", "dummy");
        session.loadGameContext(context);
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character(' '));
        press(session, 'c', 'd');
        press(session, 'c', 'r');
        pumpUntil(() -> session.debugSession() != null
                && session.debugSession().getState() == DebugState.PAUSED
                && session.lineIndex() == 0);

        invokeExtendedCommand("mts -u");
        pumpUntil(() -> session.message()
                .equals("Refreshed all Minecraft server state: 1 entities, 2 objectives, 2 scores"));

        assertEquals(List.of(ENTITY_QUERY), server.executedCommands);
        assertEquals(List.of(listQuery), server.chatExecutedCommands);
        GameContext loaded = session.gameContextSnapshot();
        assertEquals(List.of("minecraft:pig"), entityIds(loaded));
        assertEquals(Integer.valueOf(42), loaded.scoreboard().get(pigUuid, "break_spawner"));
        assertEquals(Integer.valueOf(9), loaded.scoreboard().get(pigUuid, "pts"));
        assertEquals(DebugState.PAUSED, session.debugSession().getState());
    }

    @Test
    void updateAllParsesBatchedScoreboardListsAndClearsMissingObjectives() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        String pigUuid = "00000005-0000-0006-0000-000700000008";
        String sheepUuid = "00000009-0000-000a-0000-000b0000000c";
        String sheepEntity = """
                {id:"minecraft:sheep",Pos:[1.0d,64.0d,0.0d],UUID:[I;9,10,11,12]}
                """.strip();
        String pigList = "scoreboard players list " + pigUuid;
        String sheepList = "scoreboard players list " + sheepUuid;
        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY), entityLine("Sheep", sheepEntity)));
        server.executeOutputLinesByCommand.put(pigList,
                List.of(pigUuid + " has 2 score(s):", "[break_spawner]: 42", "[pts]: 9"));
        server.executeOutputLinesByCommand.put(sheepList,
                List.of(sheepUuid + " has 1 score(s):", "[break_spawner]: 7"));
        session = session(write("update-all-multiple.mcfunction", "say paused\n"), server);
        GameContext context = GameContext.blank();
        context.scoreboard().addObjective("break_spawner", "minecraft.mined:minecraft.spawner");
        context.scoreboard().addObjective("pts", "dummy");
        context.scoreboard().set(sheepUuid, "pts", 5);
        session.loadGameContext(context);
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character(' '));
        press(session, 'c', 'd');
        press(session, 'c', 'r');
        pumpUntil(() -> session.debugSession() != null
                && session.debugSession().getState() == DebugState.PAUSED
                && session.lineIndex() == 0);

        invokeExtendedCommand("mts -u");
        pumpUntil(() -> session.message()
                .equals("Refreshed all Minecraft server state: 2 entities, 2 objectives, 3 scores"));

        assertEquals(List.of(ENTITY_QUERY), server.executedCommands);
        assertEquals(List.of(pigList, sheepList), server.chatExecutedCommands);
        GameContext loaded = session.gameContextSnapshot();
        assertEquals(Integer.valueOf(42), loaded.scoreboard().get(pigUuid, "break_spawner"));
        assertEquals(Integer.valueOf(9), loaded.scoreboard().get(pigUuid, "pts"));
        assertEquals(Integer.valueOf(7), loaded.scoreboard().get(sheepUuid, "break_spawner"));
        assertNull(loaded.scoreboard().get(sheepUuid, "pts"),
                "服务端分数列表中缺少的计分项应清除本地旧分数");
    }

    @Test
    void updateAllMapsPlayerNameScoreboardHeadersBackToUuid() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        String playerUuid = "00000001-0000-0002-0000-000300000004";
        String playerList = "scoreboard players list " + playerUuid;
        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Steve", PLAYER_ENTITY)));
        server.executeOutputLinesByCommand.put(playerList,
                List.of("Steve has 1 score(s):", "[pts]: 8"));
        session = session(write("update-all-player.mcfunction", "say paused\n"), server);
        GameContext context = GameContext.blank();
        context.scoreboard().addObjective("pts", "dummy");
        session.loadGameContext(context);
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character(' '));
        press(session, 'c', 'd');
        press(session, 'c', 'r');
        pumpUntil(() -> session.debugSession() != null
                && session.debugSession().getState() == DebugState.PAUSED
                && session.lineIndex() == 0);

        invokeExtendedCommand("mts -u");
        pumpUntil(() -> session.message()
                .equals("Refreshed all Minecraft server state: 1 entities, 1 objectives, 1 scores"));

        assertEquals(List.of(ENTITY_QUERY), server.executedCommands);
        assertEquals(List.of(playerList), server.chatExecutedCommands);
        assertEquals(Integer.valueOf(8),
                session.gameContextSnapshot().scoreboard().get(playerUuid, "pts"),
                "玩家分数头使用玩家名时也应映射回实体 UUID");
    }

    @Test
    void playerJoinAutomaticallyRefreshesEntitiesAndAllScoreboardObjectives() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        String pigUuid = "00000005-0000-0006-0000-000700000008";
        String listQuery = "scoreboard players list " + pigUuid;
        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY)));
        server.executeOutputLinesByCommand.put(listQuery,
                List.of(pigUuid + " has 2 score(s):", "[break_spawner]: 42", "[pts]: 9"));
        session = session(write("player-join-update.mcfunction", "say paused\n"), server);
        GameContext context = GameContext.blank();
        context.scoreboard().addObjective("break_spawner", "minecraft.mined:minecraft.spawner");
        context.scoreboard().addObjective("pts", "dummy");
        session.loadGameContext(context);
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character(' '));
        press(session, 'c', 'd');
        press(session, 'c', 'r');
        pumpUntil(() -> session.debugSession() != null
                && session.debugSession().getState() == DebugState.PAUSED
                && session.lineIndex() == 0);

        server.emitOutputLine("[12:00:00] [Server thread/INFO]: Steve joined the game");
        pumpUntil(() -> session.message()
                .equals("Refreshed all Minecraft server state: 1 entities, 2 objectives, 2 scores"));

        assertEquals(List.of(ENTITY_QUERY), server.executedCommands);
        assertEquals(List.of(listQuery), server.chatExecutedCommands);
        GameContext loaded = session.gameContextSnapshot();
        assertEquals(List.of("minecraft:pig"), entityIds(loaded));
        assertEquals(Integer.valueOf(42), loaded.scoreboard().get(pigUuid, "break_spawner"));
        assertEquals(Integer.valueOf(9), loaded.scoreboard().get(pigUuid, "pts"));
        assertEquals(DebugState.PAUSED, session.debugSession().getState());
        assertTrue(EmacsSession.isMinecraftPlayerJoinLine(
                "[12:00:00] [Server thread/INFO]: Steve joined the game"));
        assertFalse(EmacsSession.isMinecraftPlayerJoinLine(
                "[12:00:01] [Server thread/INFO]: <Steve> joined the game"));
        assertFalse(EmacsSession.isMinecraftPlayerJoinLine(
                "[12:00:02] [Server thread/INFO]: [Server] joined the game"));
    }

    @Test
    void systemChatPlayerJoinIn263FormatRefreshesAllEntities() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY)));
        session = session(write("player-join-263.mcfunction", "say paused\n"), server);
        startDebugAndPauseAtFirstBreakpoint();

        String join = "[00:13:04] [Server thread/INFO]: System chat: BXWBB joined the game";
        server.emitOutputLine(join);
        pumpUntil(() -> session.message()
                .equals("Refreshed all Minecraft server state: 1 entities, 0 objectives, 0 scores"));

        assertTrue(server.executedCommands.contains(ENTITY_QUERY), server.executedCommands.toString());
        assertTrue(EmacsSession.isMinecraftPlayerJoinLine(join));
        assertFalse(EmacsSession.isMinecraftPlayerJoinLine(
                "[00:13:04] [Server thread/INFO]: System chat: <Steve> joined the game"));
        assertFalse(EmacsSession.isMinecraftPlayerJoinLine(
                "[00:13:04] [Server thread/INFO]: System chat: [Server] joined the game"));
        assertTrue(EmacsSession.isMinecraftPlayerLeaveLine(
                "[00:13:04] [Server thread/INFO]: System chat: BXWBB left the game"));
        assertTrue(EmacsSession.isMinecraftPlayerLeaveLine(
                "[00:13:04] [Server thread/INFO]: BXWBB lost connection: Disconnected"));
        assertFalse(EmacsSession.isMinecraftPlayerLeaveLine(
                "[00:13:04] [Server thread/INFO]: <BXWBB> left the game"));
        assertEquals(List.of("minecraft:pig"), entityIds(session.gameContextSnapshot()));
    }

    @Test
    void updateAllWithoutObjectivesStillRefreshesEntities() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY)));
        session = session(write("update-all-no-objectives.mcfunction", "say paused\n"), server);
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character(' '));
        press(session, 'c', 'd');
        press(session, 'c', 'r');
        pumpUntil(() -> session.debugSession() != null
                && session.debugSession().getState() == DebugState.PAUSED
                && session.lineIndex() == 0);

        invokeExtendedCommand("mts -u");
        pumpUntil(() -> session.message()
                .equals("Refreshed all Minecraft server state: 1 entities, 0 objectives, 0 scores"));

        assertEquals(List.of(ENTITY_QUERY), server.executedCommands);
        assertEquals(List.of("minecraft:pig"), entityIds(session.gameContextSnapshot()));
    }

    @Test
    void normalRunLoadsReferencedBlockAndProbesServerBlockPredicate() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.executeOutputLinesByCommand.put("data get block 5 6 7", List.of(
                "Chest has the following block data: {id:\"minecraft:chest\",Items:[]}"));
        server.executeOutputLinesByCommand.put("scoreboard players get #rtbp rt_blk_probe",
                List.of("#rtbp has 1 [rt_blk_probe]"));
        session = session(write("block-condition-server.mcfunction",
                "execute if block 5 6 7 minecraft:chest run say found\n"), server);

        press(session, 'c', 'r');
        pumpUntil(() -> session.message().startsWith("Simulation finished"));

        assertTrue(server.executedCommands.contains("data get block 5 6 7"),
                server.executedCommands.toString());
        assertTrue(server.executedCommands.contains("scoreboard players get #rtbp rt_blk_probe"),
                server.executedCommands.toString());
        assertTrue(server.sentCommands.contains("scoreboard objectives add rt_blk_probe dummy"),
                server.sentCommands.toString());
        assertTrue(server.sentCommands.stream().anyMatch(command ->
                        command.startsWith("execute if block 5 6 7 minecraft:chest"
                                + " run scoreboard players set #rtbp rt_blk_probe 1")),
                server.sentCommands.toString());
        assertTrue(server.sentCommands.contains("scoreboard objectives remove rt_blk_probe"),
                server.sentCommands.toString());
        assertTrue(server.sentCommands.contains("say found"), server.sentCommands.toString());
        ReferencedBlock loaded = session.gameContextSnapshot()
                .block("minecraft:overworld", 5, 6, 7);
        assertNotNull(loaded);
        assertEquals("minecraft:chest", loaded.type());
        assertEquals(Boolean.TRUE, loaded.typeChecks().get("minecraft:chest"));
        assertEquals(ReferencedBlock.BlockEntityState.PRESENT, loaded.blockEntityState());
        assertTrue(loaded.nbt() != null && loaded.nbt().get("Items") != null);
    }

    @Test
    void debugRunReusesManualServerAndLeavesItRunning() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY)));
        session = session(write("reuse-debug.mcfunction", "say debug on manual server\n"), server);

        invokeExtendedCommand("mts -s");
        assertEquals(List.of("/tick freeze"), server.readyCommands,
                "手动启动完成后应在就绪时冻结");
        press(session, 'c', 'd');
        press(session, 'c', 'r');
        pumpUntil(() -> session.message().startsWith("Debug simulation finished"));

        assertEquals(1, server.startCalls);
        assertEquals(0, server.stopCalls);
        assertEquals(0, server.cleanupCalls);
        assertEquals(MinecraftServerStatus.RUNNING, server.status());
        assertTrue(server.chatExecutedCommands.contains("/tick freeze"),
                server.chatExecutedCommands.toString());
        assertFalse(server.sentCommands.contains("tick unfreeze"),
                "调试结束不应解冻手动服务端：" + server.sentCommands);
        assertNull(session.debugSession());
    }

    @Test
    void manualServerStartsFrozenAndStaysFrozenAfterDebug() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY)));
        session = session(write("reuse-debug-frozen.mcfunction", "say debug\n"), server);

        invokeExtendedCommand("mts -s");
        assertEquals(List.of("/tick freeze"), server.readyCommands);
        press(session, 'c', 'd');
        press(session, 'c', 'r');
        pumpUntil(() -> session.message().startsWith("Debug simulation finished"));

        assertFalse(server.sentCommands.contains("tick unfreeze"),
                "手动服务端在调试结束后应保持冻结：" + server.sentCommands);
        assertEquals(MinecraftServerStatus.RUNNING, server.status());
        assertEquals(0, server.stopCalls);
    }

    @Test
    void normalRunReusesManualServerAndLeavesItRunning() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY)));
        session = session(write("reuse-normal.mcfunction", "say normal on manual server\n"), server);

        invokeExtendedCommand("mts -s");
        press(session, 'c', 'r');
        pumpUntil(() -> session.message().startsWith("Simulation finished"));

        assertEquals(1, server.startCalls);
        assertEquals(0, server.stopCalls);
        assertEquals(0, server.cleanupCalls);
        assertEquals(MinecraftServerStatus.RUNNING, server.status());
        assertTrue(server.chatExecutedCommands.contains("/tick freeze"),
                server.chatExecutedCommands.toString());
        assertFalse(server.sentCommands.contains("tick unfreeze"),
                "普通模拟结束不应解冻手动服务端：" + server.sentCommands);
        assertFalse(session.isDebugMode());
    }

    @Test
    void cancellingDebugReleasesManualServerWithoutStoppingIt() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY)));
        session = session(write("reuse-debug-cancel.mcfunction", "say first\nsay second\n"), server);

        invokeExtendedCommand("mts -s");
        startDebugAndPauseAtFirstBreakpoint();
        press(session, 'c', 'q');

        assertEquals(1, server.startCalls);
        assertEquals(0, server.stopCalls);
        assertEquals(0, server.cleanupCalls);
        assertEquals(MinecraftServerStatus.RUNNING, server.status());
        assertFalse(server.sentCommands.contains("tick unfreeze"),
                "取消调试不应解冻手动服务端：" + server.sentCommands);
        assertFalse(session.isDebugMode());
        assertNull(session.debugSession());
    }

    @Test
    void debugRunWaitsForStartingManualServerAndReusesIt() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY)));
        session = session(write("reuse-debug-starting.mcfunction", "say starting\n"), server);

        invokeExtendedCommand("mts -s");
        assertEquals(MinecraftServerStatus.STARTING, server.status());
        press(session, 'c', 'd');
        press(session, 'c', 'r');
        assertEquals(1, server.startCalls);
        server.ready();
        pumpUntil(() -> session.message().startsWith("Debug simulation finished"));

        assertEquals(1, server.startCalls);
        assertEquals(0, server.stopCalls);
        assertEquals(0, server.cleanupCalls);
        assertEquals(MinecraftServerStatus.RUNNING, server.status());
        assertTrue(server.chatExecutedCommands.contains("/tick freeze"),
                server.chatExecutedCommands.toString());
        assertFalse(server.sentCommands.contains("tick unfreeze"),
                "等待启动中的手动服务端完成后，调试结束仍不应解冻：" + server.sentCommands);
    }

    @Test
    void normalRunUsesServerMirrorWithoutDebugModeAndStopsServer() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        String pigUuid = "00000005-0000-0006-0000-000700000008";
        String scoreQuery = "scoreboard players list " + pigUuid;
        server.readyOutputLines = List.of(
                entityLine("Steve", PLAYER_ENTITY),
                entityLine("Pig", PIG_ENTITY));
        server.executeOutputLinesByCommand.put(ENTITY_QUERY, List.of(
                entityLine("Steve", PLAYER_ENTITY),
                entityLine("Pig", PIG_ENTITY)));
        server.executeOutputLinesByCommand.put(scoreQuery,
                List.of(pigUuid + " has 1 score(s):", "[break_spawner]: 42"));
        String tellraw = "tellraw @a {\"text\":\"normal server run\",\"color\":\"gold\"}";
        session = session(write("normal-server.mcfunction", """
                scoreboard objectives add break_spawner minecraft.mined:minecraft.spawner
                execute if score %s break_spawner matches 42 run scoreboard players set Marker break_spawner 1
                %s
                """.formatted(pigUuid, tellraw)), server);

        press(session, 'c', 'r');
        assertEquals("Simulation waiting for Minecraft server...", session.message());
        pumpUntil(() -> session.message().startsWith("Simulation finished"));

        assertEquals(1, server.startCalls);
        assertEquals(1, server.stopCalls);
        assertEquals(1, server.cleanupCalls);
        assertFalse(session.isDebugMode());
        assertNull(session.debugSession());
        assertFalse(server.executedCommands.contains(ENTITY_QUERY),
                "显式 UUID 的分数读取只查询该持有者，不应再刷新全部实体："
                        + server.executedCommands);
        assertTrue(server.chatExecutedCommands.contains(scoreQuery),
                server.chatExecutedCommands.toString());
        assertTrue(server.sentCommands.contains(tellraw), server.sentCommands.toString());
        assertEquals(1, server.sentCommands.stream().filter(tellraw::equals).count(),
                "tellraw 在普通运行中也应先发送一次，不能再走通用的成功后镜像");
        GameContext loaded = session.gameContextSnapshot();
        assertEquals(Integer.valueOf(42), loaded.scoreboard().get(pigUuid, "break_spawner"));
        assertEquals(Integer.valueOf(1), loaded.scoreboard().get("Marker", "break_spawner"));
        String report = outputText();
        assertTrue(report.startsWith("RedTrace simulation run\n"), report);
        assertTrue(report.contains("normal server run"), report);
        assertFalse(report.contains("RedTrace debug simulation"), report);
    }

    @Test
    void normalRunFallsBackToLocalSimulationWhenServerCannotStart() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.startError = "server offline";
        session = session(write("fallback.mcfunction", "say local fallback\n"), server);

        press(session, 'c', 'r');

        assertTrue(session.message().startsWith("Simulation finished"), session.message());
        assertTrue(session.message().contains("Minecraft server unavailable; simulated locally: server offline"),
                session.message());
        assertEquals(1, server.startCalls);
        assertEquals(1, server.stopCalls);
        assertEquals(1, server.cleanupCalls);
        assertTrue(outputText().contains("local fallback"), outputText());
        assertFalse(session.isDebugMode());
    }

    @Test
    void normalRunFallsBackWhenServerStopsBeforeItIsReady() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        session = session(write("fallback-before-ready.mcfunction", "say async fallback\n"), server);

        press(session, 'c', 'r');
        assertEquals("Simulation waiting for Minecraft server...", session.message());
        assertEquals(1, server.startCalls);
        server.setStatus(MinecraftServerStatus.STOPPED);
        session.tickMinecraftServer();

        assertTrue(session.message().startsWith("Simulation finished"), session.message());
        assertTrue(session.message().contains(
                "Minecraft server stopped before the simulation started"), session.message());
        assertEquals(1, server.stopCalls);
        assertEquals(1, server.cleanupCalls);
        assertTrue(outputText().contains("async fallback"), outputText());
        assertFalse(session.isDebugMode());
    }

    @Test
    void minecraftTestServerAliasSupportsCommandAndUpdateEntity() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session = session(write("alias.mcfunction", "say first\n"), server);
        startDebugAndPauseAtFirstBreakpoint();

        server.executeOutputLines = List.of("ok");
        invokeExtendedCommand("minecraft_test_server -c \"list\"");
        pumpUntil(() -> session.message().equals("ok"));
        assertEquals(List.of("list"), server.executedCommands);

        server.executeOutputLines = List.of(entityLine("Steve", PLAYER_ENTITY));
        invokeExtendedCommand("minecraft_test_server -ue");
        pumpUntil(() -> session.message()
                .equals("Refreshed 1 Minecraft entities (including players)"));
        assertEquals(List.of("list", ENTITY_QUERY), server.executedCommands);
        assertEquals(List.of("minecraft:player"), entityIds(session.gameContextSnapshot()));
    }

    @Test
    void invalidArgumentsOnlyShowUsageAndNeverSubmitARequest() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        session = session(write("invalid.mcfunction", "say first\n"), server);

        List<String> invalidInvocations = List.of(
                "mts -c",
                "mts -c hello",
                "mts -c \"say hi",
                "mts -c \"say hi\" extra",
                "mts -c \"\"",
                "mts -c \"   \"",
                "mts -c \"say \\\"",
                "mts -u extra",
                "mts -ue extra",
                "mts -us extra",
                "mts -j",
                "mts -j BXWBB",
                "mts -j \"BX\"",
                "mts -j \"\"",
                "mts -j \"bad name\"",
                "mts -j \"BXWBB\" extra",
                "mts -s -Xms",
                "mts -s -Xmx2G -Xmx3G",
                "mts -s -Xms 512M",
                "mts -rs --min",
                "mts -s -Xmx2G extra",
                "mts -x");
        for (String invocation : invalidInvocations) {
            invokeExtendedCommand(invocation);
            assertEquals(USAGE, session.message(), invocation);
            assertEquals(EmacsSession.InputMode.NORMAL, session.mode(), invocation);
            assertEquals("", session.prompt(), invocation);
            assertEquals("", session.minibuffer(), invocation);
            assertTrue(server.executedCommands.isEmpty(), invocation);
        }
    }

    @Test
    void manualStartUsesJvmMemoryOptionsAndAllowsCommandsOutsideDebug() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        String pigUuid = "00000005-0000-0006-0000-000700000008";
        String listQuery = "scoreboard players list " + pigUuid;
        session = session(write("manual-commands.mcfunction", "say first\n"), server);

        invokeExtendedCommand("mts -s -Xmx2G -Xms512M");
        assertEquals(1, server.startCalls);
        assertFalse(server.startedOptions.resetGeneratedFiles());
        assertEquals("512M", server.startedOptions.initialMemory());
        assertEquals("2G", server.startedOptions.maximumMemory());
        assertEquals(MinecraftServerStatus.RUNNING, server.status());
        assertEquals(List.of("/tick freeze"), server.readyCommands);
        assertEquals("Manual Minecraft server started", session.message());
        assertFalse(session.isDebugMode());
        assertNull(session.debugSession());

        server.executeOutputLines = List.of("manual command ok");
        invokeExtendedCommand("mts -c \"list\"");
        pumpUntil(() -> session.message().equals("manual command ok"));

        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY)));
        server.executeOutputLinesByCommand.put(listQuery,
                List.of(pigUuid + " has 1 score(s):", "[break_spawner]: 42"));
        GameContext context = GameContext.blank();
        context.scoreboard().addObjective("break_spawner", "minecraft.mined:minecraft.spawner");
        session.loadGameContext(context);
        invokeExtendedCommand("mts -ue");
        pumpUntil(() -> session.message()
                .equals("Refreshed 1 Minecraft entities (including players)"));
        invokeExtendedCommand("mts -us");
        pumpUntil(() -> session.message().startsWith("Refreshed Minecraft server scoreboard:"));
        assertEquals(Integer.valueOf(42),
                session.gameContextSnapshot().scoreboard().get(pigUuid, "break_spawner"));
        invokeExtendedCommand("mts -u");
        pumpUntil(() -> session.message().startsWith("Refreshed all Minecraft server state:"));

        List<String> names = new java.util.concurrent.CopyOnWriteArrayList<>();
        session.setMinecraftClientLauncher((name, settings, language) -> {
            names.add(name);
            return new MinecraftClientLaunch(name, 4242L, "127.0.0.1:25565",
                    tempDir.resolve("manual-client.log"));
        });
        invokeExtendedCommand("mts -j \"BXWBB\"");
        pumpUntil(() -> names.equals(List.of("BXWBB")));
        assertTrue(server.executedCommands.contains("list"));
        assertTrue(server.executedCommands.contains(ENTITY_QUERY));
        assertTrue(server.chatExecutedCommands.contains(listQuery));
        assertEquals(MinecraftServerStatus.RUNNING, server.status());
        assertEquals(1, server.startCalls);
    }

    @Test
    void manualStartFailureReportsErrorWithoutCleaningGeneratedFiles() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.startError = "server offline";
        session = session(write("manual-start-failure.mcfunction", "say first\n"), server);

        invokeExtendedCommand("mts -s");

        assertEquals("Minecraft server failed to start: server offline", session.message());
        assertEquals(1, server.startCalls);
        assertEquals(0, server.stopCalls);
        assertEquals(0, server.cleanupCalls);
        assertEquals(MinecraftServerStatus.STOPPED, server.status());
    }

    @Test
    void resetManualStartRequestsCleanupAndOnlyOneServerMayRun() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session = session(write("manual-reset.mcfunction", "say first\n"), server);

        invokeExtendedCommand("mts -rs -Xms256M -Xmx1G");
        assertTrue(server.startedOptions.resetGeneratedFiles());
        assertEquals("256M", server.startedOptions.initialMemory());
        assertEquals("1G", server.startedOptions.maximumMemory());
        assertEquals(1, server.startCalls);
        assertEquals(List.of("/tick freeze"), server.readyCommands);

        invokeExtendedCommand("mts -s");
        assertEquals("Minecraft server is already running", session.message());
        invokeExtendedCommand("mts -rs -Xmx512M");
        assertEquals("Minecraft server is already running", session.message());
        assertEquals(1, server.startCalls);
        assertEquals("256M", server.startedOptions.initialMemory());
        assertEquals("1G", server.startedOptions.maximumMemory());
    }

    @Test
    void manualStartIsRejectedWhileDebugRunIsActive() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session = session(write("manual-during-debug.mcfunction", "say first\n"), server);
        startDebugAndPauseAtFirstBreakpoint();

        invokeExtendedCommand("mts -s");
        assertEquals(
                "Stop the active debug or simulation run before starting a manual Minecraft server",
                session.message());
        assertEquals(1, server.startCalls);
        assertNotNull(session.debugSession());
    }

    @Test
    void sessionCloseStopsManualServerWithoutCleaningGeneratedFiles() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session = session(write("manual-close.mcfunction", "say first\n"), server);
        invokeExtendedCommand("mts -s");

        session.close();

        assertEquals(1, server.stopCalls);
        assertEquals(0, server.cleanupCalls);
        assertEquals(MinecraftServerStatus.STOPPED, server.status());
        assertFalse(session.isDebugMode());
    }

    @Test
    void validArgumentsRequireDebugModeActiveRunAndReadyServer() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        session = session(write("requirements.mcfunction", "say first\nsay second\n"), server);

        invokeExtendedCommand("mts -c \"tick freeze\"");
        assertEquals("Start a debug run or start a manual Minecraft server with mts -s before using Minecraft server commands",
                session.message());
        invokeExtendedCommand("mts -u");
        assertEquals("Start a debug run or start a manual Minecraft server with mts -s before using Minecraft server commands",
                session.message());
        invokeExtendedCommand("mts -ue");
        assertEquals("Start a debug run or start a manual Minecraft server with mts -s before using Minecraft server commands",
                session.message());
        invokeExtendedCommand("mts -us");
        assertEquals("Start a debug run or start a manual Minecraft server with mts -s before using Minecraft server commands",
                session.message());
        invokeExtendedCommand("mts -j \"BXWBB\"");
        assertEquals("Start a debug run or start a manual Minecraft server with mts -s before using Minecraft server commands",
                session.message());
        assertTrue(server.executedCommands.isEmpty());
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());

        press(session, 'c', 'd');
        invokeExtendedCommand("mts -u");
        assertEquals("Start a debug run before using Minecraft server commands", session.message());
        invokeExtendedCommand("mts -ue");
        assertEquals("Start a debug run before using Minecraft server commands", session.message());
        invokeExtendedCommand("mts -us");
        assertEquals("Start a debug run before using Minecraft server commands", session.message());
        invokeExtendedCommand("mts -j \"BXWBB\"");
        assertEquals("Start a debug run before using Minecraft server commands", session.message());
        assertTrue(server.executedCommands.isEmpty());

        press(session, 'c', 'r');
        assertEquals(MinecraftServerStatus.STARTING, server.status());
        invokeExtendedCommand("mts -c \"tick freeze\"");
        assertEquals("Minecraft server is still starting", session.message());
        invokeExtendedCommand("mts -u");
        assertEquals("Minecraft server is still starting", session.message());
        invokeExtendedCommand("mts -ue");
        assertEquals("Minecraft server is still starting", session.message());
        invokeExtendedCommand("mts -us");
        assertEquals("Minecraft server is still starting", session.message());
        invokeExtendedCommand("mts -j \"BXWBB\"");
        assertEquals("Minecraft server is still starting", session.message());
        assertTrue(server.executedCommands.isEmpty());
        assertEquals(EmacsSession.InputMode.NORMAL, session.mode());
    }

    @Test
    void joinClientLaunchesWithPlayerNameAndCurrentServerAddress() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session = session(write("join-client.mcfunction", "say first\n"), server);
        startDebugAndPauseAtFirstBreakpoint();
        List<String> names = new ArrayList<>();
        List<String> languages = new ArrayList<>();
        List<MinecraftServerSettings> settingsSeen = new ArrayList<>();
        session.setMinecraftClientLauncher((name, settings, language) -> {
            names.add(name);
            languages.add(language);
            settingsSeen.add(settings);
            return new MinecraftClientLaunch(name, 4242L, "127.0.0.1:25565",
                    tempDir.resolve("client.log"), "26.2-snapshot-5");
        });

        invokeExtendedCommand("mts -j \"BXWBB\"");

        pumpUntil(() -> session.message().equals(
                "Started Minecraft client BXWBB (pid=4242), joining 127.0.0.1:25565"));
        assertEquals(List.of("BXWBB"), names);
        assertEquals("127.0.0.1", settingsSeen.getFirst().ip());
        assertEquals(25565, settingsSeen.getFirst().port());
        assertEquals("en_us", languages.getFirst());
        assertTrue(outputText().contains(
                "Started Minecraft client BXWBB (pid=4242), joining 127.0.0.1:25565"));
        assertTrue(outputText().contains("log: " + tempDir.resolve("client.log")));
        assertTrue(outputText().contains(
                "Imported Minecraft client options from version 26.2-snapshot-5"));
        assertEquals(DebugState.PAUSED, session.debugSession().getState());

        MinecraftServerSettings.load(tempDir).withClientDirectory("client-cache").save(tempDir);
        invokeExtendedCommand("minecraft_test_server -j \"Alex_2\"");
        pumpUntil(() -> names.size() == 2);
        assertEquals(List.of("BXWBB", "Alex_2"), names);
        assertEquals(List.of("en_us", "en_us"), languages);
        assertEquals("client-cache", settingsSeen.get(1).clientDirectory(),
                "启动客户端时应使用当前保存的客户端目录设置");
    }

    @Test
    void joinClientLaunchFailureIsShownInTheDebugOutput() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session = session(write("join-client-failure.mcfunction", "say first\n"), server);
        startDebugAndPauseAtFirstBreakpoint();
        session.setMinecraftClientLauncher((name, settings, language) -> {
            throw new IOException("client offline");
        });

        invokeExtendedCommand("mts -j \"BXWBB\"");

        pumpUntil(() -> session.message()
                .equals("Minecraft client launch failed: client offline"));
        assertTrue(outputText().contains("[错误] Minecraft client launch failed: client offline"));
        assertEquals(DebugState.PAUSED, session.debugSession().getState());
    }

    @Test
    void joiningCommandLaunchedClientReceivesOperatorButOtherPlayersDoNot() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session = session(write("join-client-op.mcfunction", "say first\n"), server);
        startDebugAndPauseAtFirstBreakpoint();
        session.setMinecraftClientLauncher((name, settings, language) ->
                new MinecraftClientLaunch(name, 4242L, "127.0.0.1:25565",
                        tempDir.resolve("client.log")));

        invokeExtendedCommand("mts -j \"Alex_2\"");
        pumpUntil(() -> session.message().startsWith("Started Minecraft client Alex_2"));
        server.emitOutputLine("[00:13:04] [Server thread/INFO]: System chat: Steve joined the game");
        server.emitOutputLine("[00:13:04] [Server thread/INFO]: System chat: alex_2 joined the game");
        pumpUntil(() -> server.sentCommands.contains("op Alex_2"));

        assertFalse(server.sentCommands.contains("op Steve"), server.sentCommands.toString());
        assertEquals(1, server.sentCommands.stream().filter("op Alex_2"::equals).count());
    }

    @Test
    void commandLaunchedClientsCloseWhenPlayersLeaveAndWhenDebugStops() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        session = session(write("join-client-close.mcfunction", "say first\n"), server);
        startDebugAndPauseAtFirstBreakpoint();
        List<MinecraftClientLaunch> launched = new ArrayList<>();
        List<MinecraftClientLaunch> closed = new ArrayList<>();
        session.setMinecraftClientLauncher(new MinecraftClientLauncher() {
            @Override
            public MinecraftClientLaunch launch(String playerName, MinecraftServerSettings settings,
                                                String language) {
                MinecraftClientLaunch launch = new MinecraftClientLaunch(playerName,
                        4242L + launched.size(), "127.0.0.1:25565",
                        tempDir.resolve(playerName + ".log"));
                launched.add(launch);
                return launch;
            }

            @Override
            public void close(MinecraftClientLaunch launch) {
                closed.add(launch);
            }
        });

        invokeExtendedCommand("mts -j \"BXWBB\"");
        pumpUntil(() -> session.message().equals(
                "Started Minecraft client BXWBB (pid=4242), joining 127.0.0.1:25565"));
        invokeExtendedCommand("mts -j \"Alex_2\"");
        pumpUntil(() -> session.message().equals(
                "Started Minecraft client Alex_2 (pid=4243), joining 127.0.0.1:25565"));
        server.emitOutputLine("[00:13:04] [Server thread/INFO]: System chat: Steve left the game");
        session.tickMinecraftServer();
        assertTrue(closed.isEmpty(), "外部玩家离开不应关闭命令启动的客户端");

        server.emitOutputLine("[00:13:04] [Server thread/INFO]: BXWBB lost connection: Disconnected");
        pumpUntil(() -> closed.size() == 1);
        assertEquals("BXWBB", closed.getFirst().playerName());
        server.emitOutputLine("[00:13:04] [Server thread/INFO]: System chat: BXWBB left the game");
        session.tickMinecraftServer();
        assertEquals(1, closed.size(), "同一次退出产生的两条离开日志不应重复关闭");

        press(session, 'c', 'q');
        assertEquals(2, closed.size());
        assertEquals(List.of("BXWBB", "Alex_2"),
                closed.stream().map(MinecraftClientLaunch::playerName).toList());
    }

    @Test
    void manualServerClientsSurviveDebugAndNormalRunsUntilServerStops() throws Exception {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.executeOutputLinesByCommand.put(ENTITY_QUERY,
                List.of(entityLine("Pig", PIG_ENTITY)));
        session = session(write("manual-client-lifecycle.mcfunction", "say run\n"), server);
        List<MinecraftClientLaunch> closed =
                new java.util.concurrent.CopyOnWriteArrayList<>();
        session.setMinecraftClientLauncher(new MinecraftClientLauncher() {
            @Override
            public MinecraftClientLaunch launch(String playerName, MinecraftServerSettings settings,
                                                String language) {
                return new MinecraftClientLaunch(playerName, 4242L,
                        "127.0.0.1:25565", tempDir.resolve(playerName + ".log"));
            }

            @Override
            public void close(MinecraftClientLaunch launch) {
                closed.add(launch);
            }
        });

        invokeExtendedCommand("mts -s");
        invokeExtendedCommand("mts -j \"BXWBB\"");
        pumpUntil(() -> session.message().equals(
                "Started Minecraft client BXWBB (pid=4242), joining 127.0.0.1:25565"));

        press(session, 'c', 'd');
        press(session, 'c', 'r');
        pumpUntil(() -> session.message().startsWith("Debug simulation finished"));
        assertTrue(closed.isEmpty(), "复用手动服务端时开始和结束调试不应关闭客户端");

        press(session, 'c', 'q');
        assertTrue(closed.isEmpty(), "退出调试模式不应关闭手动服务端的客户端");
        press(session, 'c', 'r');
        pumpUntil(() -> session.message().startsWith("Simulation finished"));
        assertTrue(closed.isEmpty(), "复用手动服务端的普通模拟不应关闭客户端");
        assertEquals(1, server.startCalls, "调试和普通模拟都应复用同一个手动服务端");

        server.setStatus(MinecraftServerStatus.STOPPED);
        session.tickMinecraftServer();
        assertEquals(1, closed.size(), "服务端进程关闭后才应关闭 RedTrace 启动的客户端");
        assertEquals("BXWBB", closed.getFirst().playerName());
    }

    private void startDebugAndPauseAtFirstBreakpoint() throws InterruptedException {
        press(session, 'c', 'd');
        session.handleKey(KeyEvent.ctrl('x'));
        session.handleKey(KeyEvent.character(' '));
        press(session, 'c', 'r');
        pumpUntil(() -> session.debugSession() != null
                && session.debugSession().getState() == DebugState.PAUSED);
    }

    private void invokeExtendedCommand(String input) {
        session.handleKey(KeyEvent.meta('x'));
        type(input);
        enter();
    }

    private Path write(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    private EmacsSession session(Path file, FakeMinecraftServerLifecycle server) throws IOException {
        EmacsSession created = new EmacsSession(EditorBuffer.open(file));
        created.setMinecraftServerLifecycle(server);
        created.resize(24, 100);
        return created;
    }

    private static void press(EmacsSession session, char... keys) {
        for (char key : keys) {
            session.handleKey(KeyEvent.ctrl(key));
        }
    }

    private void type(String text) {
        for (int i = 0; i < text.length(); i++) {
            session.handleKey(KeyEvent.character(text.charAt(i)));
        }
    }

    private void enter() {
        session.handleKey(KeyEvent.special(KeyEvent.Kind.ENTER));
    }

    private void pumpUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (System.nanoTime() < deadline) {
            session.processDebugEvents();
            session.tickMinecraftServer();
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(5);
        }
        session.processDebugEvents();
        session.tickMinecraftServer();
        if (!condition.getAsBoolean()) {
            fail("timed out waiting for condition; message=" + session.message());
        }
    }

    private String outputText() {
        for (EditorWindow window : session.windows()) {
            if (!window.buffer().displayName().equals("*RedTrace Output*")) {
                continue;
            }
            EditorBuffer buffer = window.buffer();
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < buffer.lineCount(); i++) {
                if (i > 0) {
                    text.append('\n');
                }
                text.append(buffer.line(i));
            }
            return text.toString();
        }
        return "";
    }

    private static String entityLine(String owner, String snbt) {
        return owner + " has the following entity data: " + snbt;
    }

    private static List<String> entityIds(GameContext context) {
        return context.entities().stream()
                .map(entity -> entity.get("id"))
                .map(tag -> tag instanceof NbtString value ? value.value() : null)
                .toList();
    }
}
