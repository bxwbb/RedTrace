package io.github.bxwbb.debug;

import io.github.bxwbb.simulate.SourceLocation;

import java.util.List;
import java.util.Set;

/**
 * 一次暂停的完整上下文。
 *
 * @param reasons       停止原因集合，至少包含一个原因
 * @param location      当前栈顶位置
 * @param command       当前命令文本
 * @param depth         当前函数调用深度
 * @param stackTrace    栈帧，最内层（栈顶）在前
 * @param breakpointIds 本次命中的断点 id，没有则为空列表
 * @param message       异常停止时的错误文本，否则为 null
 */
public record StopInfo(Set<StopReason> reasons, SourceLocation location, String command, int depth,
                       List<StackFrame> stackTrace, List<Long> breakpointIds, String message) {

    public StopInfo {
        reasons = Set.copyOf(reasons);
        stackTrace = List.copyOf(stackTrace);
        breakpointIds = List.copyOf(breakpointIds);
    }

    /** 当前停止位置是否由断点引起。 */
    public boolean atBreakpoint() {
        return reasons.contains(StopReason.BREAKPOINT);
    }
}
