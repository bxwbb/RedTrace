package io.github.bxwbb.server;

import java.util.List;
import java.util.Objects;

/**
 * 通过服务端控制台执行命令后捕获到的文本反馈。
 *
 * <p>普通执行只包含服务端记录的 {@code System chat:} 输出；通过
 * {@link MinecraftServerCommandConsole#executeWithChat(List, long)} 执行时还可以包含
 * 聊天广播行。这里不包含 Minecraft 内部的整数命令结果。</p>
 */
public record MinecraftServerCommandOutput(String command, List<String> lines, boolean timedOut) {

    public MinecraftServerCommandOutput {
        command = Objects.requireNonNull(command, "command");
        lines = List.copyOf(Objects.requireNonNull(lines, "lines"));
    }

    /** 按行拼接后的纯文本。 */
    public String text() {
        return String.join("\n", lines);
    }

    public boolean hasOutput() {
        return !lines.isEmpty();
    }
}
