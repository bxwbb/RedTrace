package io.github.bxwbb.debug;

/** 调试器停下来的原因；一次停止可以同时具有多个原因。 */
public enum StopReason {
    /** 配置了 stopOnEntry，停在第一条命令执行前。 */
    ENTRY,
    /** 命中了启用的断点且条件成立。 */
    BREAKPOINT,
    /** 命中了单步操作。 */
    STEP,
    /** 外部调用了 pause()。 */
    PAUSE,
    /** execute 的某个函数调用分支正在等待选择步入还是步进。 */
    BRANCH_CALL,
    /** 一条命令执行失败，且启用了 stopOnCommandError。 */
    EXCEPTION
}
