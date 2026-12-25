package io.github.bxwbb.storage;

public record NbtDouble(double value) implements NbtScalar {

    @Override
    public NbtTag copy() {
        return this;
    }

    @Override
    public String toSnbt() {
        return value + "d";
    }
}
