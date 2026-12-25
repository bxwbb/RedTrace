package io.github.bxwbb.storage;

public sealed interface NbtScalar extends NbtTag
        permits NbtByte, NbtShort, NbtInt, NbtLong, NbtFloat, NbtDouble, NbtString {

    default long asLong() {
        return switch (this) {
            case NbtByte tag -> tag.value();
            case NbtShort tag -> tag.value();
            case NbtInt tag -> tag.value();
            case NbtLong tag -> tag.value();
            case NbtFloat tag -> (long) tag.value();
            case NbtDouble tag -> (long) tag.value();
            case NbtString tag -> throw new IncorrectOperationException("字符串不能当作数字使用");
        };
    }

    default double asDouble() {
        return switch (this) {
            case NbtByte tag -> tag.value();
            case NbtShort tag -> tag.value();
            case NbtInt tag -> tag.value();
            case NbtLong tag -> tag.value();
            case NbtFloat tag -> tag.value();
            case NbtDouble tag -> tag.value();
            case NbtString tag -> throw new IncorrectOperationException("字符串不能当作数字使用");
        };
    }

}
