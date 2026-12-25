package io.github.bxwbb.parser;

import java.util.List;

/** 一个函数文件解析后的可执行行，空行和纯注释行已略去。 */
public record ParsedFunction(String sourceName, List<ParsedLine> lines) {
}
