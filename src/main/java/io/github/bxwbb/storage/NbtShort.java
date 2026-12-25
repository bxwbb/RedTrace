package io.github.bxwbb.storage;

public record NbtShort(short value) implements NbtScalar {

    @Override
    public NbtTag copy() {
        return this;
    }

    @Override
    public String toSnbt() {
        return value + "s";
    }
}
