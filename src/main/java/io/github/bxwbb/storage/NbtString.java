package io.github.bxwbb.storage;

public record NbtString(String value) implements NbtScalar {

    @Override
    public NbtTag copy() {
        return this;
    }

    @Override
    public String toSnbt() {
        return NbtStrings.quote(value);
    }
}
