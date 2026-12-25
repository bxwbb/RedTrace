package io.github.bxwbb.storage;

public record NbtByte(byte value) implements NbtScalar {

    @Override
    public NbtTag copy() {
        return this;
    }

    @Override
    public String toSnbt() {
        return value + "b";
    }
}
