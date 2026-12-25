package io.github.bxwbb.parser;

/** 一行源代码中的语法诊断。行号和列号均从 1 开始。 */
public record Diagnostic(String source, int line, int column, String message) {

    @Override
    public String toString() {
        return source + ":" + line + ":" + column + ": " + message;
    }
}
