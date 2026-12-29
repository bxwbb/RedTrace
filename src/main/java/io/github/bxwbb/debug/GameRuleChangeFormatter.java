package io.github.bxwbb.debug;

import io.github.bxwbb.simulate.GameRuleValue;
import io.github.bxwbb.simulate.GameRules;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 生成两条游戏规则快照之间的变化摘要和调试树变化节点。 */
final class GameRuleChangeFormatter {
    private static final int MAX_LINES = 6;

    record Diff(List<String> summary, List<ContextMutation> mutations) {
    }

    private GameRuleChangeFormatter() {
    }

    static Diff diff(Map<String, GameRuleValue> before, Map<String, GameRuleValue> after) {
        List<String> lines = new ArrayList<>();
        List<ContextMutation> mutations = new ArrayList<>();
        for (GameRules.Definition definition : GameRules.definitions()) {
            String name = definition.name();
            GameRuleValue previous = before.get(name);
            GameRuleValue current = after.get(name);
            if (Objects.equals(previous, current)) {
                continue;
            }
            lines.add("gamerule " + name + ": " + previous + " → " + current);
            mutations.add(new ContextMutation(ContextMutation.GAME_RULE, name,
                    previous == null ? null : previous.toString(),
                    current == null ? null : current.toString()));
        }
        if (lines.size() > MAX_LINES) {
            int remaining = lines.size() - (MAX_LINES - 1);
            List<String> shortened = new ArrayList<>(lines.subList(0, MAX_LINES - 1));
            shortened.add("… 还有 " + remaining + " 项 gamerule 变化");
            return new Diff(List.copyOf(shortened), List.copyOf(mutations));
        }
        return new Diff(List.copyOf(lines), List.copyOf(mutations));
    }
}
