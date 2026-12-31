package io.github.bxwbb.editor;

import io.github.bxwbb.server.MinecraftServerStatus;
import io.github.bxwbb.simulate.MinecraftContext;
import io.github.bxwbb.simulate.ScoreboardSyncPlan;
import io.github.bxwbb.simulate.ServerCommandMirror;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerTickCacheTest {

    private static final String PLAYER_UUID = "00000001-0000-0002-0000-000300000004";
    private static final String ENTITY_QUERY = "execute as @e run data get entity @s";
    private static final String SCORE_QUERY = "scoreboard players list " + PLAYER_UUID;

    @TempDir
    Path tempDir;

    @Test
    void refreshesEntitiesOncePerTickAndReadsEachObjectiveOnlyOncePerHolder() throws IOException {
        FakeMinecraftServerLifecycle server = new FakeMinecraftServerLifecycle();
        server.readyOnStart = true;
        server.setStatus(MinecraftServerStatus.RUNNING);
        server.executeOutputLinesByCommand.put(ENTITY_QUERY, List.of(
                "Steve has the following entity data: {id:\"minecraft:player\","
                        + "UUID:[I;1,2,3,4],Tags:[\"from_server\"]}"));
        server.executeOutputLinesByCommand.put(SCORE_QUERY, List.of(
                "Steve has 2 score(s):", "[points]: 10", "[other]: 20"));
        Path file = tempDir.resolve("main.mcfunction");
        Files.writeString(file, "say main\n", StandardCharsets.UTF_8);
        EmacsSession session = new EmacsSession(EditorBuffer.open(file));
        session.setMinecraftServerLifecycle(server);
        try {
            MinecraftContext context = new MinecraftContext();
            context.scoreboard().addObjective("points", "minecraft.mined:minecraft.stone");
            context.scoreboard().addObjective("other", "minecraft.mined:minecraft.stone");
            ServerCommandMirror mirror = session.dataPackServerCommandMirror();
            ScoreboardSyncPlan points = new ScoreboardSyncPlan(
                    Set.of(new ScoreboardSyncPlan.Target(PLAYER_UUID, "points")), Set.of(), false);
            ScoreboardSyncPlan other = new ScoreboardSyncPlan(
                    Set.of(new ScoreboardSyncPlan.Target(PLAYER_UUID, "other")), Set.of(), false);

            mirror.beginTick(context);
            assertEquals(List.of(ENTITY_QUERY), server.executedCommands);
            assertEquals(1, context.entities().size());

            mirror.syncBeforeCommand(context, points);
            mirror.syncBeforeCommand(context, points);
            assertEquals(1, count(server.chatExecutedCommands, SCORE_QUERY),
                    "同一 tick 内对同一持有者重复读取同一计分项不应重复查询");
            assertEquals(Integer.valueOf(10), context.scoreboard().get(PLAYER_UUID, "points"));

            mirror.syncBeforeCommand(context, other);
            assertEquals(2, count(server.chatExecutedCommands, SCORE_QUERY),
                    "读取另一个尚未更新的计分项时才再查询一次");
            assertEquals(Integer.valueOf(20), context.scoreboard().get(PLAYER_UUID, "other"));

            mirror.syncBeforeCommand(context,
                    new ScoreboardSyncPlan(Set.of(), Set.of("points"), false));
            mirror.syncBeforeCommand(context, ScoreboardSyncPlan.full());
            assertEquals(2, count(server.chatExecutedCommands, SCORE_QUERY),
                    "全持有者读取也应复用本 tick 已更新的 points/other");
            assertEquals(List.of(ENTITY_QUERY), server.executedCommands,
                    "同一 tick 的计分板读取不应再次查询实体列表");

            mirror.beginTick(context);
            assertEquals(2, count(server.executedCommands, ENTITY_QUERY),
                    "下一 tick 开始应重新刷新一次实体列表");
            mirror.syncBeforeCommand(context, points);
            assertEquals(3, count(server.chatExecutedCommands, SCORE_QUERY),
                    "下一 tick 的计分项应已重新标记为未更新");
            assertTrue(server.chatExecutedCommands.stream().allMatch(SCORE_QUERY::equals),
                    server.chatExecutedCommands.toString());
        } finally {
            session.close();
        }
    }

    private static int count(List<String> commands, String expected) {
        return (int) commands.stream().filter(expected::equals).count();
    }
}
