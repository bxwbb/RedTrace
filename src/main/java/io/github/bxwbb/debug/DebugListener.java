package io.github.bxwbb.debug;

/** 调试事件的唯一监听入口，可使用 lambda 或方法引用。 */
@FunctionalInterface
public interface DebugListener {

    DebugListener NOOP = event -> {
    };

    void onEvent(DebugEvent event);
}
