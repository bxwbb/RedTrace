package io.github.bxwbb.simulate;

/** 模拟器安全上限，避免递归函数或死循环函数拖垮进程。 */
public record SimulationOptions(int maxFunctionDepth, int maxCommands) {

    public static final int DEFAULT_MAX_FUNCTION_DEPTH = 64;
    public static final int DEFAULT_MAX_COMMANDS = 100_000;

    public SimulationOptions {
        if (maxFunctionDepth < 0) {
            throw new IllegalArgumentException("maxFunctionDepth 不能为负数");
        }
        if (maxCommands <= 0) {
            throw new IllegalArgumentException("maxCommands 必须大于 0");
        }
    }

    public static SimulationOptions defaults() {
        return new SimulationOptions(DEFAULT_MAX_FUNCTION_DEPTH, DEFAULT_MAX_COMMANDS);
    }
}
