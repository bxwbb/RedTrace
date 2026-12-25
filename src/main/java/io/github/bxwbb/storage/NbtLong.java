package io.github.bxwbb.storage;

public record NbtLong(long value) implements NbtScalar {

    @Override
    public NbtTag copy() {
        return this;
    }

    @Override
    public String toSnbt() {
        return value + "L";
    }
}
