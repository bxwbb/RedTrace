package io.github.bxwbb.parser;

import io.github.bxwbb.antlr.ErrorCollector;
import io.github.bxwbb.antlr.McFunctionLexer;
import io.github.bxwbb.antlr.McFunctionParser;
import org.antlr.v4.runtime.CharStream;
import org.antlr.v4.runtime.CharStreams;
import org.antlr.v4.runtime.CommonTokenStream;

import java.util.ArrayList;
import java.util.List;

/** 将一段 .mcfunction 文本解析为可执行行。 */
public final class FunctionParser {

    private FunctionParser() {
    }

    public static ParsedFunction parse(String sourceName, String content) {
        return parse(sourceName, content, false);
    }

    /**
     * 解析函数文本。
     *
     * @param skipUnparsableLines 为 true 时，无法解析的物理行会被移除，其余行保持原始行号继续解析；
     *                            默认 false 保持严格解析并抛出 {@link FunctionParseException}。
     *                            模拟器和调试始终按 false 调用，含无法解析命令的函数不会被识别或执行。
     */
    public static ParsedFunction parse(String sourceName, String content, boolean skipUnparsableLines) {
        if (!skipUnparsableLines) {
            return parseStrict(sourceName, content);
        }
        try {
            return parseStrict(sourceName, content);
        } catch (FunctionParseException exception) {
            return parseStrict(sourceName, withoutUnparsableLines(sourceName, content));
        }
    }

    private static ParsedFunction parseStrict(String sourceName, String content) {
        String text = stripBom(content);
        ErrorCollector errors = new ErrorCollector(sourceName);
        McFunctionLexer lexer = new McFunctionLexer(CharStreams.fromString(text));
        CommonTokenStream tokens = new CommonTokenStream(lexer);
        McFunctionParser parser = new McFunctionParser(tokens);
        lexer.removeErrorListeners();
        parser.removeErrorListeners();
        lexer.addErrorListener(errors);
        parser.addErrorListener(errors);

        McFunctionParser.FileContext file = parser.file();
        if (errors.hasErrors()) {
            throw new FunctionParseException(errors.getDiagnostics());
        }

        List<String> physicalLines = text.lines().toList();
        List<ParsedLine> lines = new ArrayList<>();
        for (McFunctionParser.LineContext line : file.line()) {
            if (line.command() == null) {
                continue;
            }
            int lineNumber = line.getStart().getLine();
            String lineText = lineNumber <= physicalLines.size()
                    ? physicalLines.get(lineNumber - 1).strip()
                    : line.getText();
            lines.add(new ParsedLine(lineNumber, lineText, line.command()));
        }
        return new ParsedFunction(sourceName, List.copyOf(lines));
    }

    private static String withoutUnparsableLines(String sourceName, String content) {
        StringBuilder sanitized = new StringBuilder(content.length());
        for (String physical : content.split("(?<=\\n)", -1)) {
            int end = physical.length();
            while (end > 0 && (physical.charAt(end - 1) == '\n' || physical.charAt(end - 1) == '\r')) {
                end--;
            }
            String body = physical.substring(0, end);
            String lineEnding = physical.substring(end);
            try {
                parseStrict(sourceName, body + "\n");
                sanitized.append(physical);
            } catch (FunctionParseException ignored) {
                // 用空行保留原始物理行号；其余可解析行继续进入模拟。
                sanitized.append(lineEnding);
            }
        }
        return sanitized.toString();
    }

    private static String stripBom(String content) {
        return content.startsWith("\uFEFF") ? content.substring(1) : content;
    }
}
