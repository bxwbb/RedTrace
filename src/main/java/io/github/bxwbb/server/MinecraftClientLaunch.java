package io.github.bxwbb.server;

import java.nio.file.Path;

/** 一次已启动的 Minecraft 客户端进程信息。 */
public record MinecraftClientLaunch(String playerName, long pid, String address, Path logFile) {
}
