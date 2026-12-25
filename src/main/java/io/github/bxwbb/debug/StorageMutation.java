package io.github.bxwbb.debug;

import io.github.bxwbb.storage.NbtTag;

import java.util.Objects;

/**
 * 一条已执行命令对 storage 中某个标签造成的结构化变化。
 *
 * <p>{@code path} 与调试界面存储树的节点路径一致（例如 {@code $/demo:data/n}、{@code $/demo:data/list[1]}）。
 * {@code oldValue}/{@code newValue} 在新增/删除时为 null，其他情况下是执行前后标签的深拷贝。</p>
 */
public record StorageMutation(String path, NbtTag oldValue, NbtTag newValue) {
    public StorageMutation {
        Objects.requireNonNull(path, "path");
        oldValue = oldValue == null ? null : oldValue.copy();
        newValue = newValue == null ? null : newValue.copy();
    }

    public boolean added() {
        return oldValue == null;
    }

    public boolean removed() {
        return newValue == null;
    }
}
