package io.github.bxwbb.simulate;

import java.io.IOException;

/**
 * 把模拟执行成功的最终命令同步到真实 Minecraft 服务端。
 *
 * <p>本地解释器仍决定函数调用、宏展开、条件分支和执行顺序；它实际执行成功且不是
 * {@code execute}/{@code function}/{@code return} 这些调度容器的命令，会按执行顺序逐条
 * 回调。宏函数传入的是已经替换参数后的命令文本。回调抛出的异常会作为该命令的执行错误上报。</p>
 */
@FunctionalInterface
public interface ServerCommandMirror {
    ServerCommandMirror NOOP = command -> { };

    /**
     * 同步一条已经过宏展开、保留原始空白的最终命令文本（不含开头的 {@code /}）。
     *
     * @throws IOException 服务端不可用、命令写入失败或等待服务端就绪时被中断
     */
    void mirror(String command) throws IOException;
}
