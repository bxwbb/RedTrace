package io.github.bxwbb.simulate;

import java.util.List;

/**
 * execute 命令的一条执行步骤树节点（仅用于调试展示）。
 *
 * <p>{@code linkTarget} 是可选的跳转目标；当前仅 {@code execute as} 的调用者节点
 * 用它保存实体 UUID，调试界面据此提供到实体树条目的超链接。</p>
 */
public record ExecuteTrace(String label, List<ExecuteTrace> children, String linkTarget) {
    public ExecuteTrace {
        children = children == null ? List.of() : List.copyOf(children);
    }

    public ExecuteTrace(String label, List<ExecuteTrace> children) {
        this(label, children, null);
    }

    public static ExecuteTrace leaf(String label) {
        return new ExecuteTrace(label, List.of(), null);
    }
}
