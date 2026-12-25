package io.github.bxwbb.simulate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 纯内存记分板：仅模拟 dummy 风格的分数读写、关系判断和 operation。 */
public final class Scoreboard {
    private final Map<String, String> objectives = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> scores = new LinkedHashMap<>();

    public boolean hasObjective(String objective) {
        return objectives.containsKey(objective);
    }

    public boolean addObjective(String name, String criteria) {
        return objectives.putIfAbsent(name, criteria) == null;
    }

    public boolean removeObjective(String name) {
        if (objectives.remove(name) == null) return false;
        for (Map<String, Integer> holder : scores.values()) holder.remove(name);
        return true;
    }

    public String criteria(String objective) {
        return objectives.get(objective);
    }

    public List<String> objectiveNames() {
        return new ArrayList<>(objectives.keySet());
    }

    public Integer get(String holder, String objective) {
        if (!objectives.containsKey(objective)) return null;
        Map<String, Integer> byObjective = scores.get(holder);
        return byObjective == null ? null : byObjective.get(objective);
    }

    public void set(String holder, String objective, int value) {
        if (!objectives.containsKey(objective)) {
            throw new CommandExecutionException("记分项 " + objective + " 不存在");
        }
        scores.computeIfAbsent(holder, k -> new LinkedHashMap<>()).put(objective, value);
    }

    public boolean reset(String holder, String objective) {
        Map<String, Integer> byObjective = scores.get(holder);
        return byObjective != null && byObjective.remove(objective) != null;
    }

    public List<String> holders(String objective) {
        List<String> result = new ArrayList<>();
        for (Map.Entry<String, Map<String, Integer>> entry : scores.entrySet()) {
            if (entry.getValue().containsKey(objective)) result.add(entry.getKey());
        }
        return result;
    }

    /** 深拷贝快照，供调试器在暂停时安全读取。 */
    public Scoreboard copy() {
        Scoreboard copy = new Scoreboard();
        copy.objectives.putAll(objectives);
        for (Map.Entry<String, Map<String, Integer>> entry : scores.entrySet()) {
            copy.scores.put(entry.getKey(), new LinkedHashMap<>(entry.getValue()));
        }
        return copy;
    }
}
