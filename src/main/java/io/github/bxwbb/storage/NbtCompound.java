package io.github.bxwbb.storage;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class NbtCompound implements NbtTag {

    private final Map<String, NbtTag> entries = new LinkedHashMap<>();

    public int size() {
        return entries.size();
    }

    public boolean contains(String key) {
        return entries.containsKey(key);
    }

    public NbtTag get(String key) {
        return entries.get(key);
    }

    public NbtTag require(String key) {
        NbtTag tag = entries.get(key);
        if (tag == null) {
            throw new DataDoesNotExistException("不存在键 " + key);
        }
        return tag;
    }

    public Set<String> keys() {
        return Collections.unmodifiableSet(entries.keySet());
    }

    public NbtTag put(String key, NbtTag value) {
        return entries.put(Objects.requireNonNull(key), Objects.requireNonNull(value));
    }

    public NbtTag remove(String key) {
        return entries.remove(key);
    }

    public void merge(NbtCompound other) {
        for (Map.Entry<String, NbtTag> entry : other.entries.entrySet()) {
            NbtTag incoming = entry.getValue();
            if (entries.get(entry.getKey()) instanceof NbtCompound current && incoming instanceof NbtCompound compound) {
                current.merge(compound);
            } else {
                entries.put(entry.getKey(), incoming.copy());
            }
        }
    }

    @Override
    public NbtCompound copy() {
        NbtCompound copy = new NbtCompound();
        for (Map.Entry<String, NbtTag> entry : entries.entrySet()) {
            copy.put(entry.getKey(), entry.getValue().copy());
        }
        return copy;
    }

    @Override
    public String toSnbt() {
        if (entries.isEmpty()) {
            return "{}";
        }
        StringBuilder builder = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, NbtTag> entry : entries.entrySet()) {
            if (!first) {
                builder.append(',');
            }
            first = false;
            builder.append(quoted(entry.getKey())).append(':').append(entry.getValue().toSnbt());
        }
        return builder.append('}').toString();
    }

    private static String quoted(String key) {
        return NbtStrings.canBeBare(key) ? key : NbtStrings.quote(key);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof NbtCompound compound && entries.equals(compound.entries);
    }

    @Override
    public int hashCode() {
        return entries.hashCode();
    }

    @Override
    public String toString() {
        return toSnbt();
    }
}
