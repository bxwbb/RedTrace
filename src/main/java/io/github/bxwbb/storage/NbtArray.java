package io.github.bxwbb.storage;

public sealed interface NbtArray extends NbtTag permits NbtByteArray, NbtIntArray, NbtLongArray {

    int size();

    NbtTag get(int index);

    NbtTag set(int index, NbtTag value);

    void addLast(NbtTag value);

    void addFirst(NbtTag value);

    void insert(int index, NbtTag value);

    NbtTag remove(int index);

}
