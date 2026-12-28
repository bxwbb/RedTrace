package io.github.bxwbb.server;

import java.io.IOException;

/** 以离线玩家名启动 Minecraft 客户端并自动加入当前调试服务端。 */
@FunctionalInterface
public interface MinecraftClientLauncher {
    MinecraftClientLaunch launch(String playerName, MinecraftServerSettings settings, String language)
            throws IOException;
}
