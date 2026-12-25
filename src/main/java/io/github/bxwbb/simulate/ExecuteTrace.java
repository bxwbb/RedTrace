package io.github.bxwbb.simulate;

import java.util.List;

/** execute 命令的一条执行步骤树节点（仅用于调试展示）。 */
public record ExecuteTrace(String label, List<ExecuteTrace> children) {
    public ExecuteTrace {
        children = children == null ? List.of() : List.copyOf(children);
    }

    public static ExecuteTrace leaf(String label) {
        return new ExecuteTrace(label, List.of());
    }
}
