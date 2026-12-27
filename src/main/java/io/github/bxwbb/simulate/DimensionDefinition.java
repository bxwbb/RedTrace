package io.github.bxwbb.simulate;

import io.github.bxwbb.storage.NbtCompound;

import java.util.Objects;

/**
 * 游戏上下文中的一个维度：资源位置 ID 与其原始维度定义数据。
 *
 * <p>定义数据保持 JSON/SNBT 解析后的 NBT 结构，不对 generator、biome_source 等字段做语义改写。</p>
 */
public record DimensionDefinition(String id, NbtCompound definition) {

    public DimensionDefinition {
        id = Objects.requireNonNull(id, "id");
        if (id.isBlank()) {
            throw new IllegalArgumentException("dimension id must not be blank");
        }
        definition = Objects.requireNonNull(definition, "definition").copy();
    }

    /** 返回定义数据的深拷贝，避免调用方修改上下文中的维度。 */
    @Override
    public NbtCompound definition() {
        return definition.copy();
    }

    public DimensionDefinition copy() {
        return new DimensionDefinition(id, definition);
    }
}
