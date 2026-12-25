package io.github.bxwbb.antlr;

import io.github.bxwbb.parser.Diagnostic;
import org.antlr.v4.runtime.BaseErrorListener;
import org.antlr.v4.runtime.RecognitionException;
import org.antlr.v4.runtime.Recognizer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 收集词法、语法错误，而不是让 ANTLR 直接打印到标准错误。 */
public class ErrorCollector extends BaseErrorListener {

    private final String fileName;
    private final List<Diagnostic> diagnostics = new ArrayList<>();

    public ErrorCollector(String fileName) {
        this.fileName = fileName;
    }

    @Override
    public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol,
                            int line, int charPositionInLine, String msg, RecognitionException e) {
        diagnostics.add(new Diagnostic(fileName, line, charPositionInLine + 1, msg));
    }

    public int getCount() {
        return diagnostics.size();
    }

    public boolean hasErrors() {
        return !diagnostics.isEmpty();
    }

    public List<Diagnostic> getDiagnostics() {
        return Collections.unmodifiableList(diagnostics);
    }

    public String formatDiagnostics() {
        StringBuilder builder = new StringBuilder();
        for (Diagnostic diagnostic : diagnostics) {
            if (!builder.isEmpty()) {
                builder.append(System.lineSeparator());
            }
            builder.append(diagnostic);
        }
        return builder.toString();
    }
}
