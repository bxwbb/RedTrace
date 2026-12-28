package io.github.bxwbb.simulate;

import io.github.bxwbb.storage.NbtCompound;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 游戏上下文中的“引用方块”快照：只记录命令实际引用到的方块。
 *
 * <p>{@code type} 是已经确定的精确方块 ID；无法确定时可以为 null。{@code typeChecks}
 * 保存对 {@code execute if block} 之类方块谓词进行探测后得到的真假结果，因此即使不知道
 * 精确类型，也能回答“是否符合某个类型或标签”。{@code nbt} 只保存方块实体数据，
 * 不能作为方块类型的权威来源。</p>
 */
public record ReferencedBlock(String dimension, int x, int y, int z,
                              String type,
                              Map<String, Boolean> typeChecks,
                              BlockEntityState blockEntityState,
                              NbtCompound nbt) {
    public static final String DEFAULT_DIMENSION = "minecraft:overworld";

    /** 方块实体数据的三态：尚未查询、确认没有、确认存在。 */
    public enum BlockEntityState {
        UNKNOWN, ABSENT, PRESENT
    }

    public ReferencedBlock {
        dimension = normalizeDimension(dimension);
        if (type != null) {
            String stripped = type.strip();
            if (stripped.isEmpty()) {
                throw new IllegalArgumentException("方块类型 ID 不能为空");
            }
            if (stripped.startsWith("#")) {
                throw new IllegalArgumentException("type 必须是具体方块 ID，不能是标签：" + type);
            }
            type = normalizeId(stripped);
        }
        Map<String, Boolean> copiedChecks = new LinkedHashMap<>();
        if (typeChecks != null) {
            for (Map.Entry<String, Boolean> entry : typeChecks.entrySet()) {
                String predicate = entry.getKey() == null ? "" : entry.getKey().strip();
                if (predicate.isEmpty()) {
                    throw new IllegalArgumentException("方块类型检查谓词不能为空");
                }
                copiedChecks.put(predicate, Objects.requireNonNull(entry.getValue(), "matches"));
            }
        }
        typeChecks = Collections.unmodifiableMap(copiedChecks);
        blockEntityState = blockEntityState == null ? BlockEntityState.UNKNOWN : blockEntityState;
        if (blockEntityState == BlockEntityState.PRESENT) {
            nbt = Objects.requireNonNull(nbt, "有方块实体时 nbt 不能为空").copy();
        } else {
            nbt = null;
        }
    }

    public static String normalizeDimension(String dimension) {
        if (dimension == null || dimension.isBlank()) {
            return DEFAULT_DIMENSION;
        }
        return normalizeId(dimension.strip());
    }

    private static String normalizeId(String id) {
        return id.indexOf(':') < 0 ? "minecraft:" + id : id;
    }

    public ReferencedBlock copy() {
        return new ReferencedBlock(dimension, x, y, z, type, typeChecks, blockEntityState, nbt);
    }

    /** 方块实体 NBT 的深拷贝；没有方块实体数据时返回 null。 */
    @Override
    public NbtCompound nbt() {
        return nbt == null ? null : nbt.copy();
    }
}
