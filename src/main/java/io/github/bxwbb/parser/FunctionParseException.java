package io.github.bxwbb.parser;

import java.util.List;

/** 函数文件无法解析时抛出，包含所有收集到的诊断信息。 */
public class FunctionParseException extends RuntimeException {

    private final List<Diagnostic> diagnostics;

    public FunctionParseException(List<Diagnostic> diagnostics) {
        super(format(diagnostics));
        this.diagnostics = List.copyOf(diagnostics);
    }

    public List<Diagnostic> getDiagnostics() {
        return diagnostics;
    }

    private static String format(List<Diagnostic> diagnostics) {
        StringBuilder builder = new StringBuilder("语法错误：");
        for (int i = 0; i < diagnostics.size(); i++) {
            if (i > 0) {
                builder.append(System.lineSeparator());
            }
            builder.append(diagnostics.get(i));
        }
        return builder.toString();
    }
}
