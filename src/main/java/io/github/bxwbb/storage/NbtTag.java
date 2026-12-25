package io.github.bxwbb.storage;

public sealed interface NbtTag permits NbtScalar, NbtList, NbtCompound, NbtArray {

    NbtTag copy();

    String toSnbt();

}
