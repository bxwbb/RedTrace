package io.github.bxwbb.debug;

import io.github.bxwbb.storage.NbtArray;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.storage.NbtTag;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;

/** 总结一条命令执行前后 storage 的变化，供调试器的内联执行摘要使用。 */
final class StorageChangeFormatter {

    private static final int MAX_LINES = 6;
    private static final int MAX_VALUE_LENGTH = 72;

    private StorageChangeFormatter() {
    }

    static List<String> summarize(NbtStorage before, NbtStorage after) {
        List<String> lines = new ArrayList<>();
        TreeSet<String> ids = new TreeSet<>();
        ids.addAll(before.ids());
        ids.addAll(after.ids());
        for (String id : ids) {
            NbtCompound previous = before.findRoot(id);
            NbtCompound current = after.findRoot(id);
            if (previous == null && current != null) {
                if (current.size() == 0) {
                    lines.add("storage " + id + ": 新建空 storage");
                } else {
                    add(lines, id, "", current, true);
                }
            } else if (previous != null && current == null) {
                lines.add("storage " + id + ": 删除（原值 " + shorten(previous.toSnbt()) + "）");
            } else if (previous != null) {
                diffCompound(lines, id, "", previous, current);
            }
        }
        if (lines.size() > MAX_LINES) {
            int remaining = lines.size() - (MAX_LINES - 1);
            List<String> shortened = new ArrayList<>(lines.subList(0, MAX_LINES - 1));
            shortened.add("… 还有 " + remaining + " 项数据变化");
            return List.copyOf(shortened);
        }
        return List.copyOf(lines);
    }

    /** 生成与调试界面树节点路径一致的逐项变化；不受摘要最多 6 行的截断限制。 */
    static List<StorageMutation> mutations(NbtStorage before, NbtStorage after) {
        List<StorageMutation> mutations = new ArrayList<>();
        TreeSet<String> ids = new TreeSet<>();
        ids.addAll(before.ids());
        ids.addAll(after.ids());
        for (String id : ids) {
            NbtCompound previous = before.findRoot(id);
            NbtCompound current = after.findRoot(id);
            String storagePath = "$/" + escapeKey(id);
            if (previous == null && current != null) {
                if (current.size() == 0) {
                    mutations.add(new StorageMutation(storagePath, null, current));
                } else {
                    for (String key : current.keys()) {
                        addAddedSubtree(mutations, childPath(storagePath, key), current.get(key));
                    }
                }
            } else if (previous != null && current == null) {
                mutations.add(new StorageMutation(storagePath, previous, null));
            } else if (previous != null) {
                diffCompoundMutations(mutations, storagePath, previous, current);
            }
        }
        return List.copyOf(mutations);
    }

    private static void diffCompoundMutations(List<StorageMutation> mutations, String path,
                                              NbtCompound before, NbtCompound after) {
        TreeSet<String> keys = new TreeSet<>();
        keys.addAll(before.keys());
        keys.addAll(after.keys());
        boolean removedAny = false;
        for (String key : keys) {
            NbtTag previous = before.get(key);
            NbtTag current = after.get(key);
            String childPath = childPath(path, key);
            if (previous == null && current != null) {
                addAddedSubtree(mutations, childPath, current);
            } else if (previous != null && current == null) {
                removedAny = true;
                mutations.add(new StorageMutation(childPath, previous, null));
            } else if (previous != null) {
                diffTagMutations(mutations, childPath, previous, current);
            }
        }
        if (removedAny) {
            // 被删节点已不在执行后的树里；父节点仍然存在，用父节点的旧值→新值标记删除。
            mutations.add(new StorageMutation(path, before, after));
        }
    }

    private static void diffTagMutations(List<StorageMutation> mutations, String path,
                                         NbtTag before, NbtTag after) {
        if (Objects.equals(before, after)) {
            return;
        }
        if (before instanceof NbtCompound previous && after instanceof NbtCompound current) {
            diffCompoundMutations(mutations, path, previous, current);
            return;
        }
        if (before instanceof NbtList previous && after instanceof NbtList current) {
            int common = Math.min(previous.size(), current.size());
            for (int i = 0; i < common; i++) {
                diffTagMutations(mutations, path + "[" + i + "]", previous.get(i), current.get(i));
            }
            for (int i = common; i < previous.size(); i++) {
                mutations.add(new StorageMutation(path + "[" + i + "]", previous.get(i), null));
            }
            for (int i = common; i < current.size(); i++) {
                addAddedSubtree(mutations, path + "[" + i + "]", current.get(i));
            }
            if (previous.size() > current.size()) {
                mutations.add(new StorageMutation(path, previous, current));
            }
            return;
        }
        mutations.add(new StorageMutation(path, before, after));
    }

    /** 新加入的复合标签/列表/数组本身是变化节点，它的每个后代也同样是“新增”变化。 */
    private static void addAddedSubtree(List<StorageMutation> mutations, String path, NbtTag added) {
        mutations.add(new StorageMutation(path, null, added));
        if (added instanceof NbtCompound compound) {
            for (String key : compound.keys()) {
                addAddedSubtree(mutations, childPath(path, key), compound.get(key));
            }
        } else if (added instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) {
                addAddedSubtree(mutations, path + "[" + i + "]", list.get(i));
            }
        } else if (added instanceof NbtArray array) {
            for (int i = 0; i < array.size(); i++) {
                addAddedSubtree(mutations, path + "[" + i + "]", array.get(i));
            }
        }
    }

    private static String childPath(String parentPath, String key) {
        return parentPath + "/" + escapeKey(key);
    }

    private static String escapeKey(String key) {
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

    private static void diffCompound(List<String> lines, String id, String path,
                                     NbtCompound before, NbtCompound after) {
        TreeSet<String> keys = new TreeSet<>();
        keys.addAll(before.keys());
        keys.addAll(after.keys());
        for (String key : keys) {
            NbtTag previous = before.get(key);
            NbtTag current = after.get(key);
            String childPath = path.isEmpty() ? key : path + "." + key;
            if (previous == null && current != null) {
                add(lines, id, childPath, current, false);
            } else if (previous != null && current == null) {
                lines.add(prefix(id, childPath) + "删除（原值 " + shorten(previous.toSnbt()) + "）");
            } else if (previous != null) {
                diffTag(lines, id, childPath, previous, current);
            }
        }
    }

    private static void diffTag(List<String> lines, String id, String path, NbtTag before, NbtTag after) {
        if (Objects.equals(before, after)) {
            return;
        }
        if (before instanceof NbtCompound previous && after instanceof NbtCompound current) {
            diffCompound(lines, id, path, previous, current);
            return;
        }
        if (before instanceof NbtList previous && after instanceof NbtList current) {
            int common = Math.min(previous.size(), current.size());
            for (int i = 0; i < common; i++) {
                diffTag(lines, id, path + "[" + i + "]", previous.get(i), current.get(i));
            }
            for (int i = common; i < previous.size(); i++) {
                lines.add(prefix(id, path + "[" + i + "]") + "删除（原值 "
                        + shorten(previous.get(i).toSnbt()) + "）");
            }
            for (int i = common; i < current.size(); i++) {
                lines.add(prefix(id, path + "[" + i + "]") + "新增 "
                        + shorten(current.get(i).toSnbt()));
            }
            return;
        }
        lines.add(prefix(id, path) + shorten(before.toSnbt()) + " → " + shorten(after.toSnbt()));
    }

    private static void add(List<String> lines, String id, String path, NbtTag value, boolean rootCreated) {
        String label = rootCreated ? "storage " + id + " 新增 " : prefix(id, path) + "新增 ";
        lines.add(label + shorten(value.toSnbt()));
    }

    private static String prefix(String id, String path) {
        return "storage " + id + (path.isEmpty() ? "" : " " + path) + ": ";
    }

    private static String shorten(String text) {
        return text.length() <= MAX_VALUE_LENGTH ? text : text.substring(0, MAX_VALUE_LENGTH - 1) + "…";
    }
}
