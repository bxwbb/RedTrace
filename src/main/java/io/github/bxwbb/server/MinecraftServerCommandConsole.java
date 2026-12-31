package io.github.bxwbb.server;

import java.io.IOException;
import java.util.List;

/**
 * 通过 Minecraft 服务端控制台的标准输入/输出执行命令并读取反馈。
 *
 * <p>命令会串行发送。普通执行的返回值只包含控制台记录的 {@code System chat:} 文本反馈；
 * {@link #executeWithChat(List, long)} 还可以收集聊天广播行；支持完成标记的实现可以用
 * {@link #executeWithCompletionMarker(List, long)} 在收到唯一标记后立即返回，不必等待静默窗口。
 * 这里不包含结构化的命令返回码，没有文本反馈且不支持标记的命令会等待到超时并返回空输出。</p>
 */
public interface MinecraftServerCommandConsole {
    long DEFAULT_COMMAND_TIMEOUT_MILLIS = 5_000;

    /** 使用默认超时执行命令；命令可带或不带开头的 {@code /}。 */
    MinecraftServerCommandOutput execute(String command) throws IOException;

    /** 使用指定超时执行命令；超时必须大于 0。 */
    MinecraftServerCommandOutput execute(String command, long timeoutMillis) throws IOException;

    /**
     * 按顺序执行一批命令，并额外收集玩家可见的聊天广播（例如实体作为执行者执行 {@code /say}
     * 时控制台输出的 {@code [Pig] ...}）。返回的聊天行已经去掉日志前缀和
     * {@code [Not Secure]} 标记。
     *
     * <p>默认实现只执行命令并返回常规的 {@code System chat:} 反馈；不支持收割聊天的实现
     * 会忽略聊天行，不会伪造结果。</p>
     */
    default MinecraftServerCommandOutput executeWithChat(List<String> commands, long timeoutMillis)
            throws IOException {
        return execute(String.join("\n", commands), timeoutMillis);
    }

    /**
     * 执行一批命令，并在返回前等待一条唯一的服务端反馈完成标记，而不是等待固定静默窗口。
     * 返回结果不包含标记行；默认实现退化为普通执行，以兼容测试替身和不支持标记的通道。
     */
    default MinecraftServerCommandOutput executeWithCompletionMarker(
            List<String> commands, long timeoutMillis) throws IOException {
        if (commands.size() == 1) {
            return execute(commands.getFirst(), timeoutMillis);
        }
        return executeWithChat(commands, timeoutMillis);
    }

    /** 与 {@link #executeWithCompletionMarker} 相同，但同时收集聊天广播行。 */
    default MinecraftServerCommandOutput executeWithChatAndCompletionMarker(
            List<String> commands, long timeoutMillis) throws IOException {
        return executeWithChat(commands, timeoutMillis);
    }

    /**
     * 不等待命令反馈地发送一条命令，并与 {@link #execute(String)} 保持串行顺序。
     *
     * <p>如果服务端尚未就绪，会等待其进入 {@code RUNNING} 状态后再写入；服务端进程退出、
     * 被停止或等待被中断时抛出 {@link IOException}。本方法只保证命令已按顺序写入控制台，
     * 不收集该命令的文本反馈。</p>
     */
    void send(String command) throws IOException;
}
