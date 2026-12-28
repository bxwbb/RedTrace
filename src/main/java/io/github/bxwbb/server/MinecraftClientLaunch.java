package io.github.bxwbb.server;

import java.nio.file.Path;

/** 一次已启动的 Minecraft 客户端进程信息；importedOptionsVersion 非空表示首次导入了该版本的配置。 */
public record MinecraftClientLaunch(String playerName, long pid, String address, Path logFile,
                                    String importedOptionsVersion) {
    public MinecraftClientLaunch(String playerName, long pid, String address, Path logFile) {
        this(playerName, pid, address, logFile, "");
    }
}
