package io.github.bxwbb.debug;

import java.util.Objects;

/**
 * 一条已执行命令对某个非 storage 游戏上下文状态造成的显示差异。
 *
 * <p>{@code path} 相对于该领域的调试树根节点；领域由 {@code domain} 决定。记分板为空路径时
 * 表示记分板根节点，游戏规则路径为规则名。{@code oldValue}/{@code newValue} 为 null 分别表示
 * 新增前的缺失和删除后的缺失。</p>
 */
public record ContextMutation(String domain, String path, String oldValue, String newValue) {
    public static final String SCOREBOARD = "scoreboard";
    public static final String GAME_RULE = "game_rule";

    public ContextMutation {
        Objects.requireNonNull(domain, "domain");
        Objects.requireNonNull(path, "path");
        if (domain.isBlank()) {
            throw new IllegalArgumentException("context mutation domain must not be blank");
        }
    }
}
