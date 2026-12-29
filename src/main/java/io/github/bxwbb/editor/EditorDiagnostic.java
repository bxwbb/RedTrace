package io.github.bxwbb.editor;

import java.util.Objects;

/**
 * 供编辑器悬浮卡片显示的诊断。line 与 column 均从 1 开始；column 为 0 表示运行期错误无法精确定位到列。
 *
 * @param command   出错的物理源码行
 * @param message   卡片正文中的主要原因
 * @param suggestion 可选的修复建议，例如“是否想输入 execute？”
 * @param hint      可选的补充说明
 */
record EditorDiagnostic(Kind kind, int line, int column, String command, String message,
                        String suggestion, String hint) {

    enum Kind {
        PARSE_ERROR,
        INVALID_ARGUMENT,
        UNSUPPORTED,
        RUNTIME_ERROR
    }

    EditorDiagnostic {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(message, "message");
        command = command.replace("\r", "").replace("\n", "");
        suggestion = suggestion == null || suggestion.isBlank() ? null : suggestion;
        hint = hint == null || hint.isBlank() ? null : hint;
    }
}
