package io.github.bxwbb.storage;

public record NbtInt(int value) implements NbtScalar {

    @Override
    public NbtTag copy() {
        return this;
    }

    @Override
    public String toSnbt() {
        return Integer.toString(value);
    }
}
