package io.github.bxwbb.simulate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 纯内存记分板：仅模拟 dummy 风格的分数读写、关系判断和 operation。 */
public final class Scoreboard {
    private final Map<String, String> objectives = new LinkedHashMap<>();
    private final Map<String, String> displayNames = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> scores = new LinkedHashMap<>();

    public boolean hasObjective(String objective) {
        return objectives.containsKey(objective);
    }

    public boolean addObjective(String name, String criteria) {
        return addObjective(name, criteria, null);
    }

    public boolean addObjective(String name, String criteria, String displayName) {
        if (objectives.putIfAbsent(name, criteria) != null) return false;
        if (displayName != null) displayNames.put(name, displayName);
        return true;
    }

    public boolean removeObjective(String name) {
        if (objectives.remove(name) == null) return false;
        displayNames.remove(name);
        for (Map<String, Integer> holder : scores.values()) holder.remove(name);
        return true;
    }

    public String criteria(String objective) {
        return objectives.get(objective);
    }

    /** 可选文本组件显示名（保存原始组件文本）；未设置时为 null。 */
    public String displayName(String objective) {
        return displayNames.get(objective);
    }

    public void setDisplayName(String objective, String displayName) {
        if (!objectives.containsKey(objective)) {
            throw new CommandExecutionException("记分项 " + objective + " 不存在");
        }
        if (displayName == null) displayNames.remove(objective);
        else displayNames.put(objective, displayName);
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

    /** 当前记分板追踪的全部分数持有者（至少拥有一个分数记录，按首次出现顺序）。 */
    public List<String> allHolders() {
        List<String> result = new ArrayList<>();
        for (Map.Entry<String, Map<String, Integer>> entry : scores.entrySet()) {
            if (!entry.getValue().isEmpty()) result.add(entry.getKey());
        }
        return result;
    }

    /** 深拷贝快照，供调试器在暂停时安全读取。 */
    public Scoreboard copy() {
        Scoreboard copy = new Scoreboard();
        copy.objectives.putAll(objectives);
        copy.displayNames.putAll(displayNames);
        for (Map.Entry<String, Map<String, Integer>> entry : scores.entrySet()) {
            copy.scores.put(entry.getKey(), new LinkedHashMap<>(entry.getValue()));
        }
        return copy;
    }
}
