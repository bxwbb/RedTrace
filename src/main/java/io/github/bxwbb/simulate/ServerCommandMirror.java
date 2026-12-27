package io.github.bxwbb.simulate;

import java.io.IOException;

/**
 * 把模拟执行成功的服务端命令同步到真实 Minecraft 服务端。
 *
 * <p>只有本地执行成功且需要服务端保持一致的命令（目前为 {@code scoreboard} 和
 * {@code gamerule}）才会调用；回调抛出的异常会作为该命令的执行错误上报。</p>
 */
@FunctionalInterface
public interface ServerCommandMirror {
    ServerCommandMirror NOOP = command -> { };

    /**
     * 同步一条已经过宏展开、保留原始空白的命令文本（不含开头的 {@code /}）。
     *
     * @throws IOException 服务端不可用、命令写入失败或等待服务端就绪时被中断
     */
    void mirror(String command) throws IOException;
}
