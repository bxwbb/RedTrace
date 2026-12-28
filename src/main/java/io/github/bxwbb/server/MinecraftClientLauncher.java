package io.github.bxwbb.server;

import java.io.IOException;

/** 以离线玩家名启动 Minecraft 客户端并自动加入当前调试服务端。 */
@FunctionalInterface
public interface MinecraftClientLauncher {
    MinecraftClientLaunch launch(String playerName, MinecraftServerSettings settings, String language)
            throws IOException;

    /**
     * 等待客户端完成短暂启动检查；默认不等待。由启动器对刚启动的进程执行，
     * 会话可在此之前记录启动信息，以便立即处理玩家离开和清理请求。
     */
    default void verifyStartup(MinecraftClientLaunch launch) throws IOException {
    }

    /** 关闭由本启动器启动并仍在跟踪的客户端；未跟踪的启动记录直接忽略。 */
    default void close(MinecraftClientLaunch launch) {
    }
}
