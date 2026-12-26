package io.github.bxwbb.editor;

import io.github.bxwbb.simulate.GameContext;
import io.github.bxwbb.simulate.GameRuleValue;
import io.github.bxwbb.simulate.Scoreboard;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.parser.SnbtParser;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameContextTreeTest {
    @Test
    void debugTreeShowsGameContextWithStorageScoreboardAndGameRules() {
        NbtStorage storage = new NbtStorage();
        storage.root("demo:data").put("n", new NbtInt(7));
        Scoreboard scoreboard = new Scoreboard();
        scoreboard.addObjective("points", "dummy");
        scoreboard.set("Alice", "points", 9);
        GameContext context = new GameContext(storage, scoreboard, 0)
                .withGameRule("keep_inventory", GameRuleValue.of(true))
                .withGameRule("random_tick_speed", GameRuleValue.of(5))
                .withEntities(List.of((io.github.bxwbb.storage.NbtCompound) SnbtParser.parse(
                        "{id:\"minecraft:pig\",Pos:[0.0d,64.0d,0.0d],Rotation:[90.0f,0.0f],UUID:[I;1,2,3,4]}")));

        Set<String> expanded = new HashSet<>(List.of(
                DebugStorageTree.ROOT_PATH,
                DebugStorageTree.STORAGE_PATH,
                DebugStorageTree.STORAGE_PATH + "/demo:data",
                DebugStorageTree.SCOREBOARD_PATH,
                DebugStorageTree.SCOREBOARD_PATH + "/points",
                DebugStorageTree.GAME_RULES_PATH,
                DebugStorageTree.ENTITIES_PATH,
                DebugStorageTree.ENTITIES_PATH + "/0"));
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
        assertEquals(59, rules.size());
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
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("[0] minecraft:pig")
                && row.path().equals("$/__entities__/0")));
        assertTrue(rows.stream().anyMatch(row -> row.label().equals("Pos")
                && row.path().equals("$/__entities__/0/Pos")));
    }
}
