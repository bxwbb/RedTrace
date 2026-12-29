package io.github.bxwbb.simulate;

import io.github.bxwbb.storage.NbtCompound;

import java.util.Objects;

/**
 * 游戏上下文中的一个维度：资源位置 ID、原始维度定义数据，以及由维度类型
 * {@code type} 解析出的坐标缩放值 {@code coordinate_scale}。
 *
 * <p>定义数据保持 JSON/SNBT 解析后的 NBT 结构，不对 generator、biome_source 等字段做语义改写。</p>
 */
public record DimensionDefinition(String id, NbtCompound definition, double coordinateScale) {

    public DimensionDefinition {
        id = Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("dimension id must not be blank");
        }
        definition = Objects.requireNonNull(definition, "definition").copy();
        if (!Double.isFinite(coordinateScale) || coordinateScale <= 0.0) {
            throw new IllegalArgumentException(
                    "dimension coordinate scale must be finite and positive: " + coordinateScale);
        }
    }

    /** 兼容旧构造：按定义中的 {@code type} 取原版 coordinate_scale，未知类型视为 1.0。 */
    public DimensionDefinition(String id, NbtCompound definition) {
        this(id, definition, DimensionDefinitions.builtInCoordinateScale(definition));
    }

    /** 返回定义数据的深拷贝，避免调用方修改上下文中的维度。 */
    @Override
    public NbtCompound definition() {
        return definition.copy();
    }

    public DimensionDefinition copy() {
        return new DimensionDefinition(id, definition, coordinateScale);
    }
}
