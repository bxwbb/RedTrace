package io.github.bxwbb.simulate;

/**
 * 即将执行（或刚执行完）的一行命令。depth 为主文件 0、第一层函数调用 1，依此类推。
 * invokesFunction 表示这行命令（包括 execute ... run function）实际包含函数调用。
 */
public record CommandCall(SourceLocation location, String command, int depth, boolean invokesFunction) {
    public CommandCall(SourceLocation location, String command, int depth) {
        this(location, command, depth, false);
    }
}
