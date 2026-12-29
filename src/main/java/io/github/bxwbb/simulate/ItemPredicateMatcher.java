package io.github.bxwbb.simulate;

import io.github.bxwbb.antlr.McFunctionParser;
import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtMatcher;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Java 版 26.3 物品谓词的本地匹配。
 *
 * <p>支持物品 ID、物品标签、{@code *} 任意物品、{@code count} 以及
 * {@code [component=value]} / {@code [component~predicate]} 组件测试。 enchantments 与
 * stored_enchantments 使用原版谓词列表格式；custom_data 与其他组件使用 NBT 子集/相等匹配。</p>
 */
final class ItemPredicateMatcher {
    private static final String COUNT_COMPONENT = "minecraft:count";
    private static final String ENCHANTMENTS_COMPONENT = "minecraft:enchantments";
    private static final String STORED_ENCHANTMENTS_COMPONENT = "minecraft:stored_enchantments";

    private record ComponentTest(String component, boolean partial, boolean existenceOnly,
                                 NbtTag value) {
    }

    private final String itemId;
    private final boolean itemTag;
    private final List<ComponentTest> components;

    private ItemPredicateMatcher(String itemId, boolean itemTag, List<ComponentTest> components) {
        this.itemId = itemId;
        this.itemTag = itemTag;
        this.components = List.copyOf(components);
    }

    static ItemPredicateMatcher from(McFunctionParser.ItemPredicateContext context) {
        String identifier = null;
        boolean tag = false;
        if (context.STAR() == null && context.itemIdentifier() != null) {
            String raw = context.itemIdentifier().getText();
            tag = raw.startsWith("#");
            identifier = tag ? raw.substring(1) : normalizeId(raw);
        }
        List<ComponentTest> tests = new ArrayList<>();
        if (context.itemComponentTests() != null) {
            for (McFunctionParser.ItemComponentTestContext test
                    : context.itemComponentTests().itemComponentTest()) {
                String component = test.resourceLocation() != null
                        ? test.resourceLocation().getText() : test.name().getText();
                component = normalizeId(component);
                boolean partial = test.TILDE() != null;
                boolean existenceOnly = test.OP_SET() == null && test.TILDE() == null;
                NbtTag value = test.snbt() == null ? null : SnbtParser.build(test.snbt());
                tests.add(new ComponentTest(component, partial, existenceOnly, value));
            }
        }
        return new ItemPredicateMatcher(identifier, tag, tests);
    }

    boolean usesItemTag() {
        return itemTag;
    }

    boolean matches(NbtCompound stack, Function<String, List<String>> itemTagResolver) {
        String actualId = itemId(stack);
        if (actualId == null) {
            return false;
        }
        if (itemId != null) {
            if (itemTag) {
                if (itemTagResolver == null
                        || !itemTagResolver.apply(itemId).contains(actualId)) {
                    return false;
                }
            } else if (!itemId.equals(actualId)) {
                return false;
            }
        }
        for (ComponentTest test : components) {
            if (!matchesComponent(stack, test, itemTagResolver)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesComponent(NbtCompound stack, ComponentTest test,
                                            Function<String, List<String>> itemTagResolver) {
        if (COUNT_COMPONENT.equals(test.component())) {
            return test.existenceOnly() || matchesIntegerPredicate(test.value(), itemCount(stack));
        }
        NbtTag actual = component(stack, test.component());
        if (test.existenceOnly()) {
            return actual != null;
        }
        if (actual == null) {
            return false;
        }
        if (!test.partial()) {
            return test.value().equals(actual);
        }
        if ((ENCHANTMENTS_COMPONENT.equals(test.component())
                || STORED_ENCHANTMENTS_COMPONENT.equals(test.component()))
                && test.value() instanceof NbtList enchantments) {
            return matchesEnchantments(enchantments, actual);
        }
        return NbtMatcher.matches(test.value(), actual);
    }

    private static boolean matchesEnchantments(NbtList expected, NbtTag actual) {
        if (!(actual instanceof NbtCompound actualCompound)) {
            return false;
        }
        NbtCompound levels = actualCompound.get("levels") instanceof NbtCompound nested
                ? nested : actualCompound;
        for (int i = 0; i < expected.size(); i++) {
            if (!(expected.get(i) instanceof NbtCompound entry)) {
                return false;
            }
            NbtTag requested = entry.get("enchantments");
            NbtTag bounds = entry.get("levels");
            boolean matched = false;
            if (requested == null) {
                for (String id : levels.keys()) {
                    if (levelMatches(levels.get(id), bounds)) {
                        matched = true;
                        break;
                    }
                }
            } else {
                for (String id : enchantmentIds(requested)) {
                    if (id.startsWith("#")) {
                        continue;
                    }
                    NbtTag level = findLevel(levels, normalizeId(id));
                    if (levelMatches(level, bounds)) {
                        matched = true;
                        break;
                    }
                }
            }
            if (!matched) {
                return false;
            }
        }
        return true;
    }

    private static List<String> enchantmentIds(NbtTag requested) {
        List<String> ids = new ArrayList<>();
        if (requested instanceof NbtString string) {
            ids.add(string.value());
        } else if (requested instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i) instanceof NbtString string) {
                    ids.add(string.value());
                }
            }
        }
        return ids;
    }

    private static NbtTag findLevel(NbtCompound levels, String id) {
        NbtTag direct = levels.get(id);
        if (direct != null) {
            return direct;
        }
        return id.startsWith("minecraft:") ? levels.get(id.substring("minecraft:".length())) : null;
    }

    private static boolean levelMatches(NbtTag level, NbtTag bounds) {
        if (level == null) {
            return false;
        }
        return bounds == null || matchesIntegerPredicate(bounds, integerValue(level));
    }

    private static boolean matchesIntegerPredicate(NbtTag predicate, int actual) {
        if (predicate instanceof NbtCompound compound) {
            Integer minimum = integerOrNull(compound.get("min"));
            Integer maximum = integerOrNull(compound.get("max"));
            return (minimum == null || actual >= minimum)
                    && (maximum == null || actual <= maximum);
        }
        if (predicate instanceof NbtScalar scalar && !(predicate instanceof NbtString)) {
            return actual == (int) scalar.asLong();
        }
        return false;
    }

    private static int integerValue(NbtTag tag) {
        return tag instanceof NbtScalar scalar ? (int) scalar.asLong() : Integer.MIN_VALUE;
    }

    private static Integer integerOrNull(NbtTag tag) {
        if (tag instanceof NbtScalar scalar && !(tag instanceof NbtString)) {
            return (int) scalar.asLong();
        }
        return null;
    }

    private static NbtTag component(NbtCompound stack, String component) {
        if (!(stack.get("components") instanceof NbtCompound components)) {
            return null;
        }
        NbtTag direct = components.get(component);
        if (direct != null) {
            return direct;
        }
        return component.startsWith("minecraft:")
                ? components.get(component.substring("minecraft:".length())) : null;
    }

    private static String itemId(NbtCompound stack) {
        if (itemCount(stack) <= 0) {
            return null;
        }
        return stack.get("id") instanceof NbtString id ? normalizeId(id.value()) : null;
    }

    static int itemCount(NbtCompound stack) {
        NbtTag count = stack.get("count");
        if (count instanceof NbtScalar scalar && !(count instanceof NbtString)) {
            long value = scalar.asLong();
            return value <= 0 ? 0 : (int) Math.min(Integer.MAX_VALUE, value);
        }
        return 1;
    }

    private static String normalizeId(String raw) {
        String id = raw == null ? "" : raw.strip();
        return id.indexOf(':') < 0 ? "minecraft:" + id : id;
    }
}
