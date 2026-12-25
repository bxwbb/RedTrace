package io.github.bxwbb.simulate;

/**
 * 一条命令的结果：是否成功、整数结果值、可选失败原因，以及是否存在 success/result 输出。
 * hasResult=false 表示 Void（没有返回结果），通常来自没有执行 return 的函数。
 */
public record CommandResult(boolean success, int result, String error, boolean hasResult,
                            boolean conditionFalseResult) {

    public CommandResult {
        if (success && error != null) {
            throw new IllegalArgumentException("成功的命令不能带有错误信息");
        }
        if (!hasResult && (result != 0 || error != null)) {
            throw new IllegalArgumentException("Void 结果不能带有返回值或错误信息");
        }
        if (conditionFalseResult && (success || result != 0 || error != null || !hasResult)) {
            throw new IllegalArgumentException("条件不成立的结果必须是无错误的失败 0 且有输出结构");
        }
    }

    /** 兼容旧的三参数构造：默认该结果有输出值。 */
    public CommandResult(boolean success, int result, String error) {
        this(success, result, error, true, false);
    }

    public static CommandResult success(int result) {
        return new CommandResult(true, result, null, true, false);
    }

    public static CommandResult failure(String error) {
        return new CommandResult(false, 0,
                error == null || error.isBlank() ? "命令执行失败" : error, true, false);
    }

    /** execute 的条件不成立：不是错误，也没有执行内部命令。 */
    public static CommandResult conditionFalse() {
        return new CommandResult(false, 0, null, true, true);
    }

    /** 命令明确失败但不应显示错误：例如 return fail、return run 一个 Void 函数。 */
    public static CommandResult failed() {
        return new CommandResult(false, 0, null, true, false);
    }

    /** 没有 success/result 输出的 Void 结果。 */
    public static CommandResult voidResult() {
        return new CommandResult(true, 0, null, false, false);
    }
}
