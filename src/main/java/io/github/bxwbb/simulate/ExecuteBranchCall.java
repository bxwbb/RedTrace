package io.github.bxwbb.simulate;

/**
 * execute ... run function 中即将调用的一个目标分支。
 *
 * <p>parentCall 是整条 execute 命令的调用信息；index/total 只统计实际会执行到函数调用的分支。
 * callerLabel 是该分支当前的 @s（优先使用 UUID）。</p>
 */
public record ExecuteBranchCall(CommandCall parentCall, int index, int total, String callerLabel) {
    public ExecuteBranchCall {
        if (parentCall == null) {
            throw new IllegalArgumentException("parentCall must not be null");
        }
        if (index < 1 || total < index) {
            throw new IllegalArgumentException("invalid branch index " + index + "/" + total);
        }
        callerLabel = callerLabel == null ? "" : callerLabel;
    }

    public boolean last() {
        return index == total;
    }
}
