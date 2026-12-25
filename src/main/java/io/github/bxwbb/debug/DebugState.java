package io.github.bxwbb.debug;

/** 调试会话的生命周期状态。 */
public enum DebugState {
    NEW,
    RUNNING,
    PAUSED,
    TERMINATED
}
