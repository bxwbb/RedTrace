package io.github.bxwbb.server;

/**
 * Minecraft 客户端准备进度快照；后台线程写入、编辑器线程轮询。
 * PREPARING 用于解析版本元数据，CHECKING 用于检查已有文件，DOWNLOADING 用于下载缺失文件。
 */
public record MinecraftClientProgress(Stage stage, int completedFiles, int totalFiles,
                                      long completedBytes, long totalBytes) {
    public enum Stage {
        PREPARING,
        CHECKING,
        DOWNLOADING,
        STARTING
    }
}
