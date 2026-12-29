package io.github.bxwbb.debug;

import io.github.bxwbb.simulate.GameRuleValue;
import io.github.bxwbb.simulate.Scoreboard;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContextChangeFormatterTest {
    @Test
    void scoreboardDiffReportsScoresObjectivesAndRemovedParent() {
        Scoreboard before = new Scoreboard();
        before.addObjective("pts", "dummy");
        before.addObjective("gone", "dummy");
        before.set("Alice", "pts", 1);
        before.set("Bob", "pts", 2);
        before.set("Alice", "gone", 5);

        Scoreboard after = before.copy();
        after.addObjective("added", "dummy");
        after.set("Alice", "added", 4);
        after.removeObjective("gone");
        after.set("Alice", "pts", 3);
        after.reset("Bob", "pts");
        after.set("Carol", "pts", 7);

        ScoreboardChangeFormatter.Diff diff = ScoreboardChangeFormatter.diff(before, after);

        assertTrue(diff.summary().contains("scoreboard objective added: 新增（dummy）"),
                diff.summary().toString());
        assertTrue(diff.summary().contains("scoreboard objective gone: 删除（原值 dummy）"),
                diff.summary().toString());
        assertTrue(diff.summary().contains("scoreboard pts Alice: 1 → 3"),
                diff.summary().toString());
        assertTrue(diff.summary().contains("scoreboard pts Bob: 删除（原值 2）"),
                diff.summary().toString());
        assertTrue(diff.summary().contains("scoreboard pts Carol: 新增 7"),
                diff.summary().toString());

        ContextMutation addedObjective = only(diff.mutations(), "added");
        assertNull(addedObjective.oldValue());
        assertEquals("dummy", addedObjective.newValue());
        ContextMutation addedScore = only(diff.mutations(), "added/Alice");
        assertNull(addedScore.oldValue());
        assertEquals("4", addedScore.newValue());
        ContextMutation removedObjective = only(diff.mutations(), "");
        assertEquals("gone, pts", removedObjective.oldValue());
        assertEquals("added, pts", removedObjective.newValue());
        ContextMutation removedScore = only(diff.mutations(), "pts/Bob");
        assertEquals("2", removedScore.oldValue());
        assertNull(removedScore.newValue());
        ContextMutation unchangedDeletedObjective = only(diff.mutations(), "gone");
        assertNull(unchangedDeletedObjective, "已删除 objective 自身不在新树中，应只标记父节点");
        ContextMutation parent = diff.mutations().stream()
                .filter(m -> m.path().equals("pts")
                        && m.oldValue() != null && m.oldValue().contains("Bob=2"))
                .findFirst().orElseThrow();
        assertEquals("{Alice=1, Bob=2}", parent.oldValue());
        assertEquals("{Alice=3, Carol=7}", parent.newValue());
    }

    @Test
    void gameRuleDiffReportsBooleanAndIntegerChanges() {
        Map<String, GameRuleValue> before = new LinkedHashMap<>();
        before.put("keep_inventory", GameRuleValue.of(false));
        before.put("random_tick_speed", GameRuleValue.of(3));
        Map<String, GameRuleValue> after = new LinkedHashMap<>();
        after.put("keep_inventory", GameRuleValue.of(true));
        after.put("random_tick_speed", GameRuleValue.of(7));

        GameRuleChangeFormatter.Diff diff = GameRuleChangeFormatter.diff(before, after);

        assertTrue(diff.summary().contains("gamerule keep_inventory: false → true"),
                diff.summary().toString());
        assertTrue(diff.summary().contains("gamerule random_tick_speed: 3 → 7"),
                diff.summary().toString());
        ContextMutation keepInventory = only(diff.mutations(), "keep_inventory");
        assertEquals("false", keepInventory.oldValue());
        assertEquals("true", keepInventory.newValue());
        ContextMutation randomTickSpeed = only(diff.mutations(), "random_tick_speed");
        assertEquals("3", randomTickSpeed.oldValue());
        assertEquals("7", randomTickSpeed.newValue());
    }

    private static ContextMutation only(List<ContextMutation> mutations, String path) {
        List<ContextMutation> matched = mutations.stream()
                .filter(mutation -> mutation.path().equals(path)).toList();
        assertTrue(matched.size() <= 1, "同一路径不应重复：" + matched);
        return matched.isEmpty() ? null : matched.getFirst();
    }
}
