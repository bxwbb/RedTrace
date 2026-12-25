package io.github.bxwbb.debug;

import io.github.bxwbb.simulate.CommandResult;

/**
 * 调试会话结束时的信息。
 *
 * @param result             正常执行完主函数时的返回值；取消或出错时为 null
 * @param error              非取消失败时的异常；正常结束或主动取消时为 null
 * @param cancelled          是否由 terminate()/close() 主动取消
 * @param executedCommands   已执行命令行数
 * @param failedCommands     返回明确错误的命令行数
 */
public record TerminationInfo(CommandResult result, Throwable error, boolean cancelled,
                              long executedCommands, long failedCommands) {
}
