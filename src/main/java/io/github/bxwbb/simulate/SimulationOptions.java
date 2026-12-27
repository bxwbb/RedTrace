package io.github.bxwbb.simulate;

/** 模拟器安全上限与解析容错设置。 */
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

    /** 打开后，语法无法解析的物理行会被跳过，其余行继续执行；默认关闭。 */
    public SimulationOptions withSkipUnparsableLines(boolean value) {
        return value == skipUnparsableLines
                ? this
                : new SimulationOptions(maxFunctionDepth, maxCommands, value);
    }
}
