package io.github.bxwbb.simulate;

/** 函数递归或总命令数超过模拟器配置的上限，执行被中止。 */
public class SimulationLimitException extends RuntimeException {

    public SimulationLimitException(String message) {
        super(message);
    }
}
