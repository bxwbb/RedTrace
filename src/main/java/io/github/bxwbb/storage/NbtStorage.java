package io.github.bxwbb.storage;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public final class NbtStorage {

    private final Map<String, NbtCompound> roots = new HashMap<>();

    public NbtCompound root(String id) {
        return roots.computeIfAbsent(id, ignored -> new NbtCompound());
    }

    /** 只查找不创建；读取和条件判断不应顺手创建空 storage。 */
    public NbtCompound findRoot(String id) {
        return roots.get(id);
    }

    public boolean contains(String id) {
        return roots.containsKey(id);
    }

    public NbtCompound remove(String id) {
        return roots.remove(id);
    }

    public Set<String> ids() {
        return Collections.unmodifiableSet(roots.keySet());
    }

    public void clear() {
        roots.clear();
    }

    public NbtStorage copy() {
        NbtStorage copy = new NbtStorage();
        for (Map.Entry<String, NbtCompound> entry : roots.entrySet()) {
            copy.roots.put(entry.getKey(), entry.getValue().copy());
        }
        return copy;
    }
}
