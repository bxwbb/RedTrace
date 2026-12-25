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

    private static String stripBom(String content) {
        return content.startsWith("\uFEFF") ? content.substring(1) : content;
    }
}
