package io.github.bxwbb.storage;

import java.util.ArrayList;
import java.util.List;

public final class NbtLongArray implements NbtArray {

    private final List<NbtLong> elements = new ArrayList<>();

    @Override
    public int size() {
        return elements.size();
    }

    @Override
    public NbtLong get(int index) {
        return elements.get(index);
    }

    @Override
    public NbtLong set(int index, NbtTag value) {
        return elements.set(index, element(value));
    }

    @Override
    public void addLast(NbtTag value) {
        elements.add(element(value));
    }

    @Override
    public void addFirst(NbtTag value) {
        elements.addFirst(element(value));
    }

    @Override
    public void insert(int index, NbtTag value) {
        elements.add(index, element(value));
    }

    @Override
    public NbtLong remove(int index) {
        return elements.remove(index);
    }

    @Override
    public NbtLongArray copy() {
        NbtLongArray copy = new NbtLongArray();
        copy.elements.addAll(elements);
        return copy;
    }

    @Override
    public String toSnbt() {
        StringBuilder builder = new StringBuilder("[L;");
        for (int i = 0; i < elements.size(); i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(elements.get(i).toSnbt());
        }
        return builder.append(']').toString();
    }

    private static NbtLong element(NbtTag value) {
        if (value instanceof NbtLong element) {
            return element;
        }
        throw new IncorrectOperationException("长整型数组只能存放长整型，实际为 " + value.getClass().getSimpleName());
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof NbtLongArray array && elements.equals(array.elements);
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
