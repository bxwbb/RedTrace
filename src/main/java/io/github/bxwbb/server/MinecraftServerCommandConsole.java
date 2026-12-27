package io.github.bxwbb.server;

import java.io.IOException;

/**
 * 通过 Minecraft 服务端控制台的标准输入/输出执行命令并读取反馈。
 *
 * <p>命令会串行发送。返回值只包含控制台记录的 {@code System chat:} 文本反馈，
 * 不包含结构化的命令返回码；没有文本反馈的命令会等待到超时并返回空输出。</p>
 */
public interface MinecraftServerCommandConsole {
    long DEFAULT_COMMAND_TIMEOUT_MILLIS = 5_000;

    /** 使用默认超时执行命令；命令可带或不带开头的 {@code /}。 */
    MinecraftServerCommandOutput execute(String command) throws IOException;

    /** 使用指定超时执行命令；超时必须大于 0。 */
    MinecraftServerCommandOutput execute(String command, long timeoutMillis) throws IOException;
}
