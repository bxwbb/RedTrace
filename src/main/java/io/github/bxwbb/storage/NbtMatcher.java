package io.github.bxwbb.storage;

/**
 * NBT 条件匹配。
 *
 * <p>复合标签按“模式是实际的子集”匹配，列表和数组要求长度一致并按顺序递归匹配，
 * 标量按 NBT 类型和值严格比较（例如 1b 与 1 不相等）。</p>
 */
public final class NbtMatcher {

    private NbtMatcher() {
    }

    public static boolean matches(NbtTag pattern, NbtTag actual) {
        if (pattern instanceof NbtCompound expected) {
            if (!(actual instanceof NbtCompound compound)) {
                return false;
            }
            for (String key : expected.keys()) {
                if (!compound.contains(key) || !matches(expected.require(key), compound.require(key))) {
                    return false;
                }
            }
            return true;
        }
        if (pattern instanceof NbtList expected) {
            if (!(actual instanceof NbtList list) || expected.size() != list.size()) {
                return false;
            }
            for (int i = 0; i < expected.size(); i++) {
                if (!matches(expected.get(i), list.get(i))) {
                    return false;
                }
            }
            return true;
        }
        if (pattern instanceof NbtArray expected) {
            if (!(actual instanceof NbtArray array)
                    || expected.getClass() != array.getClass()
                    || expected.size() != array.size()) {
                return false;
            }
            for (int i = 0; i < expected.size(); i++) {
                if (!matches(expected.get(i), array.get(i))) {
                    return false;
                }
            }
            return true;
        }
        return pattern.equals(actual);
    }
}
