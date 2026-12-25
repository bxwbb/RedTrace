package io.github.bxwbb.storage;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class NbtList implements NbtTag {

    private final List<NbtTag> elements = new ArrayList<>();

    public int size() {
        return elements.size();
    }

    public boolean isEmpty() {
        return elements.isEmpty();
    }

    public NbtTag get(int index) {
        return elements.get(index);
    }

    public NbtTag set(int index, NbtTag value) {
        return elements.set(index, Objects.requireNonNull(value));
    }

    public void addLast(NbtTag value) {
        elements.add(Objects.requireNonNull(value));
    }

    public void addFirst(NbtTag value) {
        elements.addFirst(Objects.requireNonNull(value));
    }

    public void insert(int index, NbtTag value) {
        elements.add(index, Objects.requireNonNull(value));
    }

    public NbtTag remove(int index) {
        return elements.remove(index);
    }

    @Override
    public NbtList copy() {
        NbtList copy = new NbtList();
        for (NbtTag element : elements) {
            copy.addLast(element.copy());
        }
        return copy;
    }

    @Override
    public String toSnbt() {
        StringBuilder builder = new StringBuilder("[");
        for (int i = 0; i < elements.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(elements.get(i).toSnbt());
        }
        return builder.append(']').toString();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof NbtList list && elements.equals(list.elements);
    }

    @Override
    public int hashCode() {
        return elements.hashCode();
    }

    @Override
    public String toString() {
        return toSnbt();
    }
}
