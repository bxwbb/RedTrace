package io.github.bxwbb.simulate;

/**
 * 模拟器安全上限与解析设置。
 *
 * <p>{@code skipUnparsableLines} 仅为源码/二进制兼容保留，已经不再允许部分执行含错误命令的函数：
 * 无论取值如何，函数都会整体严格解析，含有无法解析命令的函数不会被识别，也不会执行任何一行。</p>
 */
public record SimulationOptions(int maxFunctionDepth, int maxCommands, boolean skipUnparsableLines) {

    public static final int DEFAULT_MAX_FUNCTION_DEPTH = 64;
    public static final int DEFAULT_MAX_COMMANDS = 100_000;

    public SimulationOptions(int maxFunctionDepth, int maxCommands) {
        this(maxFunctionDepth, maxCommands, false);
    }

    public SimulationOptions {
        if (maxFunctionDepth < 0) {
            throw new IllegalArgumentException("maxFunctionDepth 不能为负数");
        }
        if (maxCommands <= 0) {
            throw new IllegalArgumentException("maxCommands 必须大于 0");
        }
    }

    public static SimulationOptions defaults() {
        return new SimulationOptions(DEFAULT_MAX_FUNCTION_DEPTH, DEFAULT_MAX_COMMANDS, false);
    }

    /**
     * 已废弃：保留方法签名以兼容旧调用方，但不再改变执行语义；含无法解析命令的函数始终整体不执行。
     */
    public SimulationOptions withSkipUnparsableLines(boolean value) {
        return value == skipUnparsableLines
                ? this
                : new SimulationOptions(maxFunctionDepth, maxCommands, value);
    }
}
