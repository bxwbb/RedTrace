package io.github.bxwbb.simulate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 纯内存记分板：模拟分数读写、关系判断、operation 和 trigger 记分项的启用状态。 */
public final class Scoreboard {
    private final Map<String, String> objectives = new LinkedHashMap<>();
    private final Map<String, String> displayNames = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> scores = new LinkedHashMap<>();
    private final Set<TriggerKey> enabledTriggers = new LinkedHashSet<>();

    private record TriggerKey(String holder, String objective) {
    }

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
        enabledTriggers.removeIf(trigger -> trigger.objective().equals(name));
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
        if (byObjective == null || byObjective.remove(objective) == null) {
            return false;
        }
        enabledTriggers.remove(new TriggerKey(holder, objective));
        return true;
    }

    /** 该持有者在 trigger 记分项上是否已启用。 */
    public boolean isTriggerEnabled(String holder, String objective) {
        return enabledTriggers.contains(new TriggerKey(holder, objective));
    }

    /**
     * 启用 trigger 记分项；分数不存在时先建立为 0。
     *
     * @return 是否由禁用变为启用；已经启用时返回 false 且不修改分数
     */
    public boolean enableTrigger(String holder, String objective) {
        if (!"trigger".equals(objectives.get(objective))) {
            throw new CommandExecutionException(
                    "scoreboard players enable 只能用于 trigger 类型记分项：" + objective);
        }
        if (get(holder, objective) == null) {
            set(holder, objective, 0);
        }
        return enabledTriggers.add(new TriggerKey(holder, objective));
    }

    /** 再次禁用 trigger 记分项；成功执行 /trigger 后也应由调用方调用此方法。 */
    public boolean disableTrigger(String holder, String objective) {
        return enabledTriggers.remove(new TriggerKey(holder, objective));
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
        copy.enabledTriggers.addAll(enabledTriggers);
        return copy;
    }
}
