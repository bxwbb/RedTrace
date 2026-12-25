package io.github.bxwbb.parser;

import io.github.bxwbb.antlr.McFunctionParser;

/** 一条非空命令及其在源文件中的物理行号。 */
public record ParsedLine(int lineNumber, String text, McFunctionParser.CommandContext command) {
}
