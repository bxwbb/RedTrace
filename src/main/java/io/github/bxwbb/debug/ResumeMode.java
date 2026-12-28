package io.github.bxwbb.debug;

/** 调试会话从暂停状态恢复时采用的动作。 */
public enum ResumeMode {
    CONTINUE,
    STEP_OVER,
    STEP_INTO,
    STEP_BRANCHES,
    STEP_OUT
}
