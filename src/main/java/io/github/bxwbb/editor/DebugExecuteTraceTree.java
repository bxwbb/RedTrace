package io.github.bxwbb.editor;

import io.github.bxwbb.simulate.ExecuteTrace;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 把 execute 执行步骤树转换为调试器通用的树行（复用存储树的渲染与导航）。 */
final class DebugExecuteTraceTree {
    static final String ROOT_PATH = "$/__execute_trace__";

    private DebugExecuteTraceTree() {
    }

    static List<DebugStorageTree.Row> visibleRows(List<ExecuteTrace> traces, Set<String> expandedPaths) {
        List<DebugStorageTree.Row> rows = new ArrayList<>();
        for (int i = 0; i < traces.size(); i++) {
            append(rows, traces.get(i), ROOT_PATH + "/" + i, 0, expandedPaths);
        }
        return List.copyOf(rows);
    }

    static List<String> allPaths(List<ExecuteTrace> traces) {
        List<String> paths = new ArrayList<>();
        for (int i = 0; i < traces.size(); i++) {
            collect(traces.get(i), ROOT_PATH + "/" + i, paths);
        }
        return paths;
    }

    private static void collect(ExecuteTrace node, String path, List<String> paths) {
        paths.add(path);
        for (int i = 0; i < node.children().size(); i++) {
            collect(node.children().get(i), path + "/" + i, paths);
        }
    }

    private static void append(List<DebugStorageTree.Row> rows, ExecuteTrace node, String path, int depth,
                               Set<String> expandedPaths) {
        boolean hasChildren = !node.children().isEmpty();
        boolean expanded = hasChildren && expandedPaths.contains(path);
        rows.add(new DebugStorageTree.Row(path, node.label(),
                hasChildren ? DebugStorageTree.TagType.COMPOUND : DebugStorageTree.TagType.STRING,
                null, depth, hasChildren, expanded, node.linkTarget()));
        if (expanded) {
            for (int i = 0; i < node.children().size(); i++) {
                append(rows, node.children().get(i), path + "/" + i, depth + 1, expandedPaths);
            }
        }
    }
}
