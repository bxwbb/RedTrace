package io.github.bxwbb.simulate;

import io.github.bxwbb.storage.NbtTag;

/** 模拟过程的事件钩子。CLI 用它在终端展示结果，库调用者也可以用它收集日志。 */
public interface SimulationListener {

    SimulationListener NOOP = new SimulationListener() {
    };

    /** 即将执行一行命令时调用。单步调试可以在这里等待用户输入。 */
    default void beforeCommand(CommandCall call) {
    }

    /** 一行命令执行完后调用；条件不成立的 execute 也会回调，成功标志为 false 但没有 error。 */
    default void afterCommand(CommandCall call, CommandResult result) {
    }

    /** 带 execute 执行步骤树的版本；默认退化为旧回调。 */
    default void afterCommand(CommandCall call, CommandResult result, java.util.List<ExecuteTrace> traces) {
        afterCommand(call, result);
    }

    /**
     * execute ... run function 的每个目标分支在真正调用函数前触发。
     * 调试器可以在这里暂停，按分支询问步入还是步进；普通模拟监听器无需处理。
     */
    default void beforeExecuteBranch(ExecuteBranchCall call) {
    }

    /**
     * 带当前 execute 执行树快照的版本；快照包含已完成分支的执行结果和当前等待选择的分支。
     * 默认退化为旧回调。
     */
    default void beforeExecuteBranch(ExecuteBranchCall call,
                                     java.util.List<ExecuteTrace> traces) {
        beforeExecuteBranch(call);
    }

    default void onSay(String message, SourceLocation location) {
    }

    /** 带 Java 版 § 格式码样式的聊天文本；默认退化为可见纯文本。 */
    default void onFormattedSay(FormattedText message, SourceLocation location) {
        onSay(message.plain(), location);
    }

    /** 独立的标题事件行（与普通聊天输出样式区分）；默认仍是可被输出句柄捕获的格式化消息。 */
    default void onFormattedEvent(FormattedText message, SourceLocation location) {
        onFormattedSay(message, location);
    }

    /** tellraw 的文本组件被提取为纯文本后的输出；默认与 say 共用聊天输出。 */
    default void onTellraw(String targets, String message, SourceLocation location) {
        onSay(message, location);
    }

    default void onFormattedTellraw(String targets, FormattedText message, SourceLocation location) {
        onFormattedSay(message, location);
    }

    default void onData(String path, NbtTag value, SourceLocation location) {
    }

    /** 非命令错误的警告（例如目标选择器没有匹配实体）；默认不输出。 */
    default void onWarning(String message, SourceLocation location) {
    }

    /**
     * 一个函数因为文件无法加载或含有无法解析/不支持的命令而整体无法识别，因此一行都不会执行。
     * 目前入口函数标签会通过此回调报告；被调用函数仍把错误归到调用它的那一行。
     */
    default void onError(String message, SourceLocation location) {
    }
}
