package io.github.bxwbb.simulate;

import io.github.bxwbb.antlr.McFunctionParser;
import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtByte;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtMatcher;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtStrings;
import io.github.bxwbb.storage.NbtTag;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Java 版 {@code if/unless block} 的方块谓词：方块 ID 或方块标签、可选方块状态和方块实体 NBT。
 *
 * <p>匹配结果使用三态：true、false 或 null（现有引用方块信息不足）。null 不是不匹配：
 * 调用方决定是保守询问、查询服务端还是把未加载位置当作条件失败。</p>
 */
public record BlockPredicate(String id, boolean tag, Map<String, String> states, NbtCompound nbt) {

    public BlockPredicate {
        Objects.requireNonNull(id, "id");
        if (id.contains(":") == false) {
            id = "minecraft:" + id;
        }
        Map<String, String> copied = new LinkedHashMap<>();
        if (states != null) {
            for (Map.Entry<String, String> entry : states.entrySet()) {
                copied.put(entry.getKey(), entry.getValue());
            }
        }
        states = Collections.unmodifiableMap(copied);
        nbt = nbt == null ? null : nbt.copy();
    }

    public static BlockPredicate from(McFunctionParser.BlockPredicateContext context) {
        String rawId = context.blockIdentifier().getText().strip();
        boolean tag = rawId.startsWith("#");
        String id = tag ? rawId.substring(1) : rawId;
        if (id.indexOf(':') < 0) {
            id = "minecraft:" + id;
        }
        Map<String, String> states = new LinkedHashMap<>();
        if (context.blockStates() != null) {
            for (McFunctionParser.BlockStateEntryContext entry : context.blockStates().blockStateEntry()) {
                String property = entry.name() != null
                        ? entry.name().getText()
                        : NbtStrings.unquote(entry.STRING().getText());
                states.put(property, stateValue(SnbtParser.build(entry.snbt())));
            }
        }
        NbtCompound nbt = null;
        if (context.blockNbt() != null) {
            nbt = new NbtCompound();
            for (McFunctionParser.SnbtPairContext pair : context.blockNbt().snbtPair()) {
                String key = pair.getChild(0).getText();
                if (pair.STRING() != null) {
                    key = NbtStrings.unquote(key);
                }
                nbt.put(key, SnbtParser.build(pair.snbt()));
            }
        }
        return new BlockPredicate(id, tag, states, nbt);
    }

    /** 用于方块引用缓存和调试展示的规范化谓词文本。 */
    public String cacheKey() {
        StringBuilder key = new StringBuilder();
        if (tag) key.append('#');
        key.append(id);
        if (!states.isEmpty()) {
            key.append('[');
            List<String> names = new ArrayList<>(states.keySet());
            names.sort(String::compareTo);
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) key.append(',');
                String name = names.get(i);
                key.append(name).append('=').append(states.get(name));
            }
            key.append(']');
        }
        if (nbt != null) key.append(nbt.toSnbt());
        return key.toString();
    }

    /**
     * 对引用方块求值；返回 null 表示现有类型、状态或 NBT 信息不足，不能确定结果。
     * 已缓存的完整谓词结果优先于现有信息。
     */
    public Boolean matches(ReferencedBlock block,
                           Function<String, List<String>> blockTagResolver) {
        Boolean cached = block.typeChecks().get(cacheKey());
        if (cached != null) {
            return cached;
        }
        Boolean typeMatch = null;
        if (block.type() != null) {
            if (tag) {
                typeMatch = blockTagResolver.apply(id).contains(block.type());
            } else {
                typeMatch = block.type().equals(id);
            }
        }
        Boolean stateMatch = null;
        if (states.isEmpty()) {
            stateMatch = true;
        } else if (block.states() != null) {
            boolean matches = true;
            for (Map.Entry<String, String> entry : states.entrySet()) {
                if (!entry.getValue().equals(block.states().get(entry.getKey()))) {
                    matches = false;
                    break;
                }
            }
            stateMatch = matches;
        }
        Boolean nbtMatch = null;
        if (nbt == null) {
            nbtMatch = true;
        } else if (block.blockEntityState() == ReferencedBlock.BlockEntityState.ABSENT) {
            nbtMatch = false;
        } else if (block.blockEntityState() == ReferencedBlock.BlockEntityState.PRESENT) {
            nbtMatch = block.nbt() != null && NbtMatcher.matches(nbt, block.nbt());
        }
        if (Boolean.FALSE.equals(typeMatch) || Boolean.FALSE.equals(stateMatch)
                || Boolean.FALSE.equals(nbtMatch)) {
            return false;
        }
        if (Boolean.TRUE.equals(typeMatch) && Boolean.TRUE.equals(stateMatch)
                && Boolean.TRUE.equals(nbtMatch)) {
            return true;
        }
        return null;
    }

    /** 把方块状态谓词的值转成与 states 映射一致的字符串，例如 north / true / 1。 */
    private static String stateValue(NbtTag value) {
        if (value instanceof NbtString string) {
            return string.value();
        }
        if (value instanceof NbtByte byteValue) {
            return byteValue.value() != 0 ? "true" : "false";
        }
        if (value instanceof NbtScalar scalar) {
            return scalar.toSnbt();
        }
        return value.toSnbt();
    }
}
