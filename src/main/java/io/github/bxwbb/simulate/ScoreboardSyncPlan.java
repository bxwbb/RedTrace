package io.github.bxwbb.simulate;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 一条命令执行前真正需要从服务端同步的计分板读取集合。
 *
 * <p>{@code targets} 是能直接确定持有者的分数；{@code allHolderObjectives} 是持有者取决于
 * 选择器或 {@code *} 时，需要按当前实体集合查询所涉及的记分项；{@code allObjectives} 是无法
 * 从命令文本拆出具体记分项的保守回退（文本组件、谓词、数值 provider 等）。</p>
 */
public record ScoreboardSyncPlan(Set<Target> targets, Set<String> allHolderObjectives,
                                 boolean allObjectives) {

    public record Target(String holder, String objective) {
    }

    public ScoreboardSyncPlan {
        targets = Set.copyOf(targets);
        allHolderObjectives = Set.copyOf(allHolderObjectives);
    }

    public static ScoreboardSyncPlan full() {
        return new ScoreboardSyncPlan(Set.of(), Set.of(), true);
    }

    public static ScoreboardSyncPlan none() {
        return new ScoreboardSyncPlan(Set.of(), Set.of(), false);
    }

    public boolean isEmpty() {
        return !allObjectives && targets.isEmpty() && allHolderObjectives.isEmpty();
    }

    public Set<String> objectives() {
        Set<String> objectives = new LinkedHashSet<>(allHolderObjectives);
        for (Target target : targets) {
            objectives.add(target.objective());
        }
        return Set.copyOf(objectives);
    }

    /** 按持有者聚合需要读取的记分项，供服务端批量查询使用。 */
    public java.util.Map<String, Set<String>> objectivesByHolder() {
        java.util.Map<String, Set<String>> result = new java.util.LinkedHashMap<>();
        for (Target target : targets) {
            result.computeIfAbsent(target.holder(), ignored -> new LinkedHashSet<>())
                    .add(target.objective());
        }
        return result;
    }
}
