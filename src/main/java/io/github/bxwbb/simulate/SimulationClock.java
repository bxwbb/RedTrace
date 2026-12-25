package io.github.bxwbb.simulate;

import java.util.function.LongSupplier;

/**
 * 输出时间戳的模拟时钟接口。未来实现延迟/调度时替换 MinecraftContext 的 clock 即可，
 * 不需要改各输出通道的格式。
 */
@FunctionalInterface
public interface SimulationClock {
    SimulationTimestamp current();

    static SimulationClock fixedZero() {
        return () -> SimulationTimestamp.ZERO;
    }

    static SimulationClock fromGameTicks(LongSupplier gameTicks) {
        return () -> SimulationTimestamp.fromGameTicks(gameTicks.getAsLong());
    }
}
