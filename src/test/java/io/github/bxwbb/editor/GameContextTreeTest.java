package io.github.bxwbb.editor;

import io.github.bxwbb.simulate.GameContext;
import io.github.bxwbb.simulate.GameRuleValue;
import io.github.bxwbb.simulate.ReferencedBlock;
import io.github.bxwbb.simulate.Scoreboard;
import io.github.bxwbb.simulate.Team;
import io.github.bxwbb.simulate.Teams;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.parser.SnbtParser;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameContextTreeTest {
    @Test
    void debugTreeShowsTeamSettingsAndMembers() {
        Teams teams = new Teams();
        teams.addTeam("red", "{\"text\":\"Red Team\"}");
        Team red = teams.find("red");
        red.setColor("red");
        red.setFriendlyFire(false);
        red.setSeeFriendlyInvisibles(false);
        red.setNametagVisibility("hideForOtherTeams");
        red.setDeathMessageVisibility("never");
        red.setCollisionRule("pushOtherTeams");
        red.setPrefix("{\"text\":\"[R]\"}");
        red.setSuffix("{\"text\":\"!\"}");
        teams.join("red", List.of("00000001-0000-0002-0000-000300000004", "Alice"));
        GameContext context = GameContext.blank().withTeams(teams);
        Set<String> expanded = new HashSet<>(List.of(
                DebugStorageTree.ROOT_PATH,
                DebugStorageTree.TEAMS_PATH,
                DebugStorageTree.TEAMS_PATH + "/red",
                DebugStorageTree.TEAMS_PATH + "/red/members"));

        List<DebugStorageTree.Row> rows = DebugStorageTree.from(context).visibleRows(expanded);

        DebugStorageTree.Row teamsRow = rows.stream()
                .filter(row -> row.path().equals(DebugStorageTree.TEAMS_PATH))
                .findFirst().orElseThrow();
        assertEquals("Teams", teamsRow.label());
        DebugStorageTree.Row redRow = rows.stream()
                .filter(row -> row.path().equals(DebugStorageTree.TEAMS_PATH + "/red"))
                .findFirst().orElseThrow();
        assertEquals("red", redRow.label());
        assertEquals("{\"text\":\"Red Team\"}", redRow.valueText());
        assertTrue(rows.stream().anyMatch(row -> row.path().equals(
                DebugStorageTree.TEAMS_PATH + "/red/friendlyFire")
                && row.valueText().equals("false")));
        assertTrue(rows.stream().anyMatch(row -> row.path().equals(
                DebugStorageTree.TEAMS_PATH + "/red/color")
                && row.valueText().equals("red")));
        assertTrue(rows.stream().anyMatch(row -> row.path().equals(
                DebugStorageTree.TEAMS_PATH + "/red/members/1")
                && row.label().equals("Alice")));
        assertTrue(DebugStorageTree.from(GameContext.blank())
                .visibleRows(Set.of(DebugStorageTree.ROOT_PATH)).stream()
                .noneMatch(row -> row.label().equals("Teams")));
    }

    @Test
    void debugTreeShowsGameContextWithStorageScoreboardAndGameRules() {
        NbtStorage storage = new NbtStorage();
        storage.root("demo:data").put("n", new NbtInt(7));
        Scoreboard scoreboard = new Scoreboard();
        scoreboard.addObjective("points", "dummy");
        scoreboard.set("Alice", "points", 9);
        Map<String, Boolean> typeChecks = new LinkedHashMap<>();
        typeChecks.put("#minecraft:beds", false);
        typeChecks.put("minecraft:chest", true);
        Map<String, String> states = new LinkedHashMap<>();
        states.put("facing", "north");
        states.put("type", "single");
        states.put("waterlogged", "false");
        GameContext context = new GameContext(storage, scoreboard, 0)
                .withGameRule("keep_inventory", GameRuleValue.of(true))
                .withGameRule("random_tick_speed", GameRuleValue.of(5))
                .withEntities(List.of((io.github.bxwbb.storage.NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:pig\",Pos:[0.0d,64.0d,0.0d],Rotation:[90.0f,0.0f],UUID:[I;1,2,3,4]}")))
                .withBlocks(List.of(new ReferencedBlock("minecraft:overworld", 27, 12, -20,
                        "minecraft:chest", states, typeChecks,
                        ReferencedBlock.BlockEntityState.PRESENT,
                        (NbtCompound) SnbtParser.parse(
                                "{id:\"minecraft:chest\",Items:[],LootTable:\"minecraft:chests/simple_dungeon\"}"))));
        String blockPath = DebugStorageTree.BLOCKS_PATH + "/minecraft:overworld/27/12/-20";

        Set<String> expanded = new HashSet<>(List.of(
                DebugStorageTree.ROOT_PATH,
                DebugStorageTree.STORAGE_PATH,
                DebugStorageTree.STORAGE_PATH + "/demo:data",
                DebugStorageTree.SCOREBOARD_PATH,
                DebugStorageTree.SCOREBOARD_PATH + "/points",
                DebugStorageTree.GAME_RULES_PATH,
                DebugStorageTree.ENTITIES_PATH,
                DebugStorageTree.ENTITIES_PATH + "/0",
                DebugStorageTree.DIMENSIONS_PATH,
                DebugStorageTree.DIMENSIONS_PATH + "/minecraft:overworld",
                DebugStorageTree.BLOCKS_PATH,
                blockPath,
                blockPath + "/states",
                blockPath + "/typeChecks",
                blockPath + "/nbt"));
        List<DebugStorageTree.Row> rows = DebugStorageTree.from(context).visibleRows(expanded);
        assertEquals(List.of("Game context", "Storage", "demo:data", "n", "Scoreboard", "points [dummy]", "Alice",
                        "Game Rules"),
                rows.subList(0, 8).stream().map(DebugStorageTree.Row::label).toList());
        assertEquals("$/__storage__/demo:data/n",
                rows.stream().filter(row -> row.label().equals("n")).findFirst().orElseThrow().path());
        assertEquals("7", rows.stream().filter(row -> row.label().equals("n")).findFirst().orElseThrow().valueText());
        assertEquals("9", rows.stream().filter(row -> row.label().equals("Alice")).findFirst().orElseThrow().valueText());
        List<DebugStorageTree.Row> rules = rows.stream()
                .filter(row -> row.path().startsWith(DebugStorageTree.GAME_RULES_PATH + "/")).toList();
        assertEquals(58, rules.size());
        DebugStorageTree.Row keep = rules.stream().filter(row -> row.label().equals("keep_inventory"))
                .findFirst().orElseThrow();
        assertEquals("true", keep.valueText());
        DebugStorageTree.Row tick = rules.stream().filter(row -> row.label().equals("random_tick_speed"))
                .findFirst().orElseThrow();
        assertEquals("5", tick.valueText());
        assertTrue(keep.path().startsWith(DebugStorageTree.GAME_RULES_PATH + "/"));
        DebugStorageTree.Row entities = rows.stream().filter(row -> row.label().equals("Entities"))
                .findFirst().orElseThrow();
        assertEquals("$/__entities__", entities.path());
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("00000001-0000-0002-0000-000300000004")
                && row.path().equals("$/__entities__/0")));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("Pos")
                && row.path().equals("$/__entities__/0/Pos")));
        DebugStorageTree.Row dimensions = rows.stream().filter(row -> row.label().equals("Dimensions"))
                .findFirst().orElseThrow();
        assertEquals("$/__dimensions__", dimensions.path());
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("minecraft:overworld")
                && row.path().equals("$/__dimensions__/minecraft:overworld")));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("generator")
                && row.path().equals("$/__dimensions__/minecraft:overworld/generator")));
        DebugStorageTree.Row blocks = rows.stream().filter(row -> row.label().equals("Referenced Blocks"))
                .findFirst().orElseThrow();
        assertEquals("$/__blocks__", blocks.path());
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("27 12 -20")
                && row.path().equals(blockPath)));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("dimension")
                && row.path().equals(blockPath + "/dimension")
                && row.valueText().equals("minecraft:overworld")));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("type")
                && row.path().equals(blockPath + "/type")
                && row.valueText().equals("minecraft:chest")));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("states")
                && row.path().equals(blockPath + "/states")));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("facing")
                && row.path().equals(blockPath + "/states/facing")
                && row.valueText().equals("north")));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("waterlogged")
                && row.path().equals(blockPath + "/states/waterlogged")
                && row.valueText().equals("false")));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("#minecraft:beds")
                && row.path().equals(blockPath + "/typeChecks/#minecraft:beds")
                && row.valueText().equals("false")));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("hasBlockEntity")
                && row.path().equals(blockPath + "/hasBlockEntity")
                && row.valueText().equals("true")));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("id")
                && row.path().equals(blockPath + "/nbt/id")
                && row.valueText().contains("minecraft:chest")));
    }

    @Test
    void entityLabelsPreferUuidThenTypeNameThenIndex() {
        GameContext context = GameContext.blank().withEntities(List.of(
                (io.github.bxwbb.storage.NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:pig\",UUID:[I;0,0,0,1]}"),
                (io.github.bxwbb.storage.NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:block_display\"}"),
                (io.github.bxwbb.storage.NbtCompound) SnbtParser.parse("{Tags:[\"x\"]}")));
        Set<String> expanded = new HashSet<>(List.of(
                DebugStorageTree.ROOT_PATH,
                DebugStorageTree.ENTITIES_PATH,
                DebugStorageTree.ENTITIES_PATH + "/0",
                DebugStorageTree.ENTITIES_PATH + "/1",
                DebugStorageTree.ENTITIES_PATH + "/2"));

        List<DebugStorageTree.Row> rows = DebugStorageTree.from(context).visibleRows(expanded);

        assertTrue(rows.stream().anyMatch(row -> row.label().equals("00000000-0000-0000-0000-000000000001")
                && row.path().equals(DebugStorageTree.ENTITIES_PATH + "/0")));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("minecraft:block_display")
                && row.path().equals(DebugStorageTree.ENTITIES_PATH + "/1")));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("[2]")
                && row.path().equals(DebugStorageTree.ENTITIES_PATH + "/2")));
    }

    @Test
    void debugTreeMarksExecutorWithoutChangingEntityLabelOrPath() {
        String firstUuid = "00000001-0000-0002-0000-000300000004";
        String secondUuid = "00000005-0000-0006-0000-000700000008";
        GameContext context = GameContext.blank().withEntities(List.of(
                (io.github.bxwbb.storage.NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:player\",UUID:[I;1,2,3,4]}"),
                (io.github.bxwbb.storage.NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:pig\",UUID:[I;5,6,7,8]}")));
        Set<String> expanded = new HashSet<>(List.of(
                DebugStorageTree.ROOT_PATH,
                DebugStorageTree.ENTITIES_PATH));

        DebugStorageTree marked = DebugStorageTree.from(context, 1);
        List<DebugStorageTree.Row> rows = marked.visibleRows(expanded);

        DebugStorageTree.Row executor = rows.stream()
                .filter(row -> row.path().equals(DebugStorageTree.ENTITIES_PATH + "/1"))
                .findFirst().orElseThrow();
        assertEquals(secondUuid, executor.label(), "执行者标记不能改写 UUID 标签");
        assertEquals("Executor", executor.valueText());
        assertEquals(DebugStorageTree.ENTITIES_PATH + "/1", marked.entityPathByUuid(secondUuid));

        DebugStorageTree.Row other = rows.stream()
                .filter(row -> row.path().equals(DebugStorageTree.ENTITIES_PATH + "/0"))
                .findFirst().orElseThrow();
        assertEquals(firstUuid, other.label());
        assertNull(other.valueText(), "非执行者不应带标记");

        assertTrue(DebugStorageTree.from(context, -1).visibleRows(expanded).stream()
                        .allMatch(row -> row.valueText() == null),
                "没有执行者时实体行不应有标记");
    }
}
