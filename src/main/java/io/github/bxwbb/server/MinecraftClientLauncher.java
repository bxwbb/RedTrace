package io.github.bxwbb.server;

import java.io.IOException;
import java.util.function.Consumer;

/** 以离线玩家名启动 Minecraft 客户端并自动加入当前调试服务端。 */
@FunctionalInterface
public interface MinecraftClientLauncher {
    MinecraftClientLaunch launch(String playerName, MinecraftServerSettings settings, String language)
            throws IOException;

    /**
     * 带准备进度的启动入口。默认实现兼容旧启动器，直接调用不带进度的 launch；
     * 实际客户端启动器会报告元数据解析、文件检查、下载与启动阶段。
     */
    default MinecraftClientLaunch launch(String playerName, MinecraftServerSettings settings, String language,
                                         Consumer<MinecraftClientProgress> progress) throws IOException {
        return launch(playerName, settings, language);
    }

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
