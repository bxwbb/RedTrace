package io.github.bxwbb.storage;

public final class NbtOperations {

    private NbtOperations() {
    }

    public static void append(NbtTag target, NbtTag value) {
        switch (target) {
            case NbtList list -> list.addLast(value);
            case NbtArray array -> array.addLast(value);
            case NbtCompound compound -> throw unsupported("append", compound);
            case NbtScalar scalar -> throw unsupported("append", scalar);
        }
    }

    public static void prepend(NbtTag target, NbtTag value) {
        switch (target) {
            case NbtList list -> list.addFirst(value);
            case NbtArray array -> array.addFirst(value);
            case NbtCompound compound -> throw unsupported("prepend", compound);
            case NbtScalar scalar -> throw unsupported("prepend", scalar);
        }
    }

    public static void insert(NbtTag target, int index, NbtTag value) {
        switch (target) {
            case NbtList list -> list.insert(index, value);
            case NbtArray array -> array.insert(index, value);
            case NbtCompound compound -> throw unsupported("insert", compound);
            case NbtScalar scalar -> throw unsupported("insert", scalar);
        }
    }

    public static void merge(NbtTag target, NbtTag value) {
        if (target instanceof NbtCompound compound && value instanceof NbtCompound incoming) {
            compound.merge(incoming);
            return;
        }
        throw unsupported("merge", target);
    }

    public static NbtTag compute(NbtTag target, String operator, NbtTag argument) {
        if (!(target instanceof NbtScalar scalar) || !(argument instanceof NbtScalar other)) {
            throw unsupported(operator, target);
        }
        return switch (scalar) {
            case NbtByte tag -> new NbtByte((byte) integer(operator, tag.value(), other.asLong()));
            case NbtShort tag -> new NbtShort((short) integer(operator, tag.value(), other.asLong()));
            case NbtInt tag -> new NbtInt((int) integer(operator, tag.value(), other.asLong()));
            case NbtLong tag -> new NbtLong(integer(operator, tag.value(), other.asLong()));
            case NbtFloat tag -> {
                float value = (float) decimal(operator, tag.value(), other.asDouble());
                if (!Float.isFinite(value)) {
                    throw new IncorrectOperationException("运算结果超出有限浮点数范围");
                }
                yield new NbtFloat(value);
            }
            case NbtDouble tag -> new NbtDouble(decimal(operator, tag.value(), other.asDouble()));
            case NbtString tag -> throw unsupported(operator, tag);
        };
    }

    private static long integer(String operator, long left, long right) {
        return switch (operator) {
            case "add" -> left + right;
            case "sub" -> left - right;
            case "mul" -> left * right;
            case "div" -> left / right;
            case "mod" -> left % right;
            default -> throw new IncorrectOperationException("不支持的运算 " + operator);
        };
    }

    private static double decimal(String operator, double left, double right) {
        double result = switch (operator) {
            case "add" -> left + right;
            case "sub" -> left - right;
            case "mul" -> left * right;
            case "div" -> left / right;
            case "mod" -> left % right;
            default -> throw new IncorrectOperationException("不支持的运算 " + operator);
        };
        if (!Double.isFinite(result)) {
            throw new IncorrectOperationException("运算结果不是有限数");
        }
        return result;
    }

    private static IncorrectOperationException unsupported(String operation, NbtTag target) {
        return new IncorrectOperationException(
                "不能对 " + target.getClass().getSimpleName() + " 类型进行 " + operation + " 操作");
    }
}
