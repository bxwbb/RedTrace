package io.github.bxwbb.simulate;

import io.github.bxwbb.storage.NbtStorage;

import java.util.Objects;

/** 模拟运行时的纯内存状态：命令存储（storage）和记分板。 */
public final class MinecraftContext {

    private final NbtStorage storage;
    private final Scoreboard scoreboard = new Scoreboard();
    private SimulationClock clock = SimulationClock.fixedZero();

    public MinecraftContext() {
        this(new NbtStorage());
    }

    public MinecraftContext(NbtStorage storage) {
        this.storage = Objects.requireNonNull(storage, "storage");
    }

    public NbtStorage storage() {
        return storage;
    }

    public Scoreboard scoreboard() {
        return scoreboard;
    }

    public SimulationClock clock() {
        return clock;
    }

    public void clock(SimulationClock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }
}
