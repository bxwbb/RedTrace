package io.github.bxwbb.editor;

/** 调试树中某个仍存在的节点在当前命令前后的显示值；null 表示新增前/删除后的缺失。 */
record DebugTreeChange(String path, String oldValue, String newValue) {
}
