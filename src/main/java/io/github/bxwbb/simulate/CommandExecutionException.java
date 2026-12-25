package io.github.bxwbb.simulate;

/** 命令在当前数据状态下无法完成，例如路径不存在或目标类型不符。 */
public class CommandExecutionException extends RuntimeException {

    public CommandExecutionException(String message) {
        super(message);
    }
}
