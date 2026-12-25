package io.github.bxwbb.debug;

import io.github.bxwbb.simulate.SourceLocation;

/**
 * 暂停时的一个函数栈帧。
 *
 * @param depth   主文件为 0，每进入一层函数调用加 1
 * @param source  函数 id（被调函数）或主文件绝对路径
 * @param line    当前帧停留的物理行号（调用者为调用那一行）
 * @param command 当前帧正在执行或调用的命令文本
 */
public record StackFrame(int depth, String source, int line, String command) {

    public SourceLocation location() {
        return new SourceLocation(source, line);
    }
}
