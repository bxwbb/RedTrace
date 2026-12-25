package io.github.bxwbb.storage;

public record NbtFloat(float value) implements NbtScalar {

    @Override
    public NbtTag copy() {
        return this;
    }

    @Override
    public String toSnbt() {
        return value + "f";
    }
}
