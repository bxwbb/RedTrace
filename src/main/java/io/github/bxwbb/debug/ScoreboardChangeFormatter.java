package io.github.bxwbb.debug;

import io.github.bxwbb.simulate.Scoreboard;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/** 生成一条命令执行前后的记分板变化摘要和调试树变化节点。 */
final class ScoreboardChangeFormatter {
    private static final int MAX_LINES = 6;
    private static final int MAX_VALUE_LENGTH = 72;

    record Diff(List<String> summary, List<ContextMutation> mutations) {
    }

    private ScoreboardChangeFormatter() {
    }

    static Diff diff(Scoreboard before, Scoreboard after) {
        List<String> lines = new ArrayList<>();
        List<ContextMutation> mutations = new ArrayList<>();
        Set<String> objectives = new TreeSet<>();
        objectives.addAll(before.objectiveNames());
        objectives.addAll(after.objectiveNames());
        for (String objective : objectives) {
            boolean hadObjective = before.hasObjective(objective);
            boolean hasObjective = after.hasObjective(objective);
            if (!hadObjective && hasObjective) {
                String criteria = after.criteria(objective);
                lines.add("scoreboard objective " + objective + ": 新增（" + criteria + "）");
                mutations.add(new ContextMutation(ContextMutation.SCOREBOARD,
                        escape(objective), null, shorten(criteria)));
                addScores(lines, mutations, objective, before, after);
                continue;
            }
            if (hadObjective && !hasObjective) {
                lines.add("scoreboard objective " + objective + ": 删除（原值 "
                        + shorten(before.criteria(objective)) + "）");
                mutations.add(new ContextMutation(ContextMutation.SCOREBOARD, "",
                        objectiveList(before), objectiveList(after)));
                continue;
            }
            if (!hadObjective) {
                continue;
            }
            if (!Objects.equals(before.criteria(objective), after.criteria(objective))) {
                lines.add("scoreboard objective " + objective + " criteria: "
                        + shorten(before.criteria(objective)) + " → "
                        + shorten(after.criteria(objective)));
                mutations.add(new ContextMutation(ContextMutation.SCOREBOARD,
                        escape(objective), shorten(before.criteria(objective)),
                        shorten(after.criteria(objective))));
            }
            addScores(lines, mutations, objective, before, after);
        }
        return new Diff(limit(lines, "scoreboard"), List.copyOf(mutations));
    }

    private static void addScores(List<String> lines, List<ContextMutation> mutations,
                                  String objective, Scoreboard before, Scoreboard after) {
        Set<String> holders = new TreeSet<>();
        holders.addAll(before.holders(objective));
        holders.addAll(after.holders(objective));
        boolean removedAny = false;
        for (String holder : holders) {
            Integer previous = before.get(holder, objective);
            Integer current = after.get(holder, objective);
            if (Objects.equals(previous, current)) {
                continue;
            }
            String path = escape(objective) + "/" + escape(holder);
            if (previous == null && current != null) {
                lines.add("scoreboard " + objective + " " + holder + ": 新增 " + current);
                mutations.add(new ContextMutation(ContextMutation.SCOREBOARD,
                        path, null, String.valueOf(current)));
            } else if (previous != null && current == null) {
                lines.add("scoreboard " + objective + " " + holder + ": 删除（原值 "
                        + previous + "）");
                mutations.add(new ContextMutation(ContextMutation.SCOREBOARD,
                        path, String.valueOf(previous), null));
                removedAny = true;
            } else {
                lines.add("scoreboard " + objective + " " + holder + ": "
                        + previous + " → " + current);
                mutations.add(new ContextMutation(ContextMutation.SCOREBOARD,
                        path, String.valueOf(previous), String.valueOf(current)));
            }
        }
        if (removedAny) {
            // 与 storage 删除子节点一致：已删除的分数持有者不在新树中，改为标记仍存在的父记分项。
            mutations.add(new ContextMutation(ContextMutation.SCOREBOARD, escape(objective),
                    scoreMap(before, objective), scoreMap(after, objective)));
        }
    }

    private static String scoreMap(Scoreboard scoreboard, String objective) {
        Set<String> holders = new TreeSet<>(scoreboard.holders(objective));
        List<String> values = new ArrayList<>();
        for (String holder : holders) {
            Integer score = scoreboard.get(holder, objective);
            if (score != null) {
                values.add(holder + "=" + score);
            }
        }
        return values.isEmpty() ? "{}" : "{" + String.join(", ", values) + "}";
    }

    private static String objectiveList(Scoreboard scoreboard) {
        List<String> names = new ArrayList<>(new TreeSet<>(scoreboard.objectiveNames()));
        return names.isEmpty() ? "（无）" : String.join(", ", names);
    }

    private static List<String> limit(List<String> lines, String domain) {
        if (lines.size() <= MAX_LINES) {
            return List.copyOf(lines);
        }
        int remaining = lines.size() - (MAX_LINES - 1);
        List<String> shortened = new ArrayList<>(lines.subList(0, MAX_LINES - 1));
        shortened.add("… 还有 " + remaining + " 项 " + domain + " 变化");
        return List.copyOf(shortened);
    }

    private static String shorten(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= MAX_VALUE_LENGTH
                ? text : text.substring(0, MAX_VALUE_LENGTH - 1) + "…";
    }

    private static String escape(String key) {
        StringBuilder escaped = new StringBuilder(key.length());
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            switch (c) {
                case '\\' -> escaped.append("\\\\");
                case '/', '[', ']' -> escaped.append('\\').append(c);
                default -> escaped.append(c);
            }
        }
        return escaped.toString();
    }
}
