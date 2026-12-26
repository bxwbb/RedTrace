package io.github.bxwbb.editor;

import java.util.Arrays;

/** 数据包标签 JSON 的轻量逐行语法高亮：键、字符串、数字、布尔/null 与注释。 */
final class JsonTagHighlighter {
    private JsonTagHighlighter() {
    }

    static int[] highlight(String line) {
        int[] styles = new int[line.length()];
        int index = 0;
        while (index < line.length()) {
            char c = line.charAt(index);
            if (Character.isWhitespace(c)) {
                index++;
                continue;
            }
            if (c == '/' && index + 1 < line.length() && line.charAt(index + 1) == '/') {
                Arrays.fill(styles, index, line.length(), McFunctionHighlighter.COMMENT);
                break;
            }
            if (c == '#' && index == 0) {
                Arrays.fill(styles, index, line.length(), McFunctionHighlighter.COMMENT);
                break;
            }
            if (c == '"' || c == '\'') {
                int end = scanString(line, index, c);
                boolean key = nextNonWhitespace(line, end) == ':';
                Arrays.fill(styles, index, end,
                        key ? McFunctionHighlighter.COMMAND : McFunctionHighlighter.STRING);
                index = end;
                continue;
            }
            if (isNumberStart(line, index)) {
                int end = scanNumber(line, index);
                Arrays.fill(styles, index, end, McFunctionHighlighter.NUMBER);
                index = end;
                continue;
            }
            if (Character.isLetter(c) || c == '_') {
                int end = index + 1;
                while (end < line.length()
                        && (Character.isLetterOrDigit(line.charAt(end))
                        || line.charAt(end) == '_' || line.charAt(end) == '-' || line.charAt(end) == '.')) {
                    end++;
                }
                String word = line.substring(index, end);
                if (word.equals("true") || word.equals("false") || word.equals("null")) {
                    Arrays.fill(styles, index, end, McFunctionHighlighter.KEYWORD);
                } else if (nextNonWhitespace(line, end) == ':') {
                    Arrays.fill(styles, index, end, McFunctionHighlighter.COMMAND);
                }
                index = end;
                continue;
            }
            index++;
        }
        return styles;
    }

    private static int scanString(String line, int start, char quote) {
        int index = start + 1;
        while (index < line.length()) {
            char c = line.charAt(index++);
            if (c == '\\' && index < line.length()) index++;
            else if (c == quote) break;
        }
        return index;
    }

    private static char nextNonWhitespace(String line, int index) {
        while (index < line.length() && Character.isWhitespace(line.charAt(index))) index++;
        return index < line.length() ? line.charAt(index) : '\0';
    }

    private static boolean isNumberStart(String line, int index) {
        char c = line.charAt(index);
        return (Character.isDigit(c) || c == '-' || c == '+')
                && (index == 0 || !Character.isLetterOrDigit(line.charAt(index - 1)));
    }

    private static int scanNumber(String line, int index) {
        int end = index;
        if (end < line.length() && (line.charAt(end) == '-' || line.charAt(end) == '+')) end++;
        boolean digits = false;
        while (end < line.length() && Character.isDigit(line.charAt(end))) {
            end++;
            digits = true;
        }
        if (end < line.length() && line.charAt(end) == '.') {
            end++;
            while (end < line.length() && Character.isDigit(line.charAt(end))) end++;
        }
        if (digits && end < line.length() && (line.charAt(end) == 'e' || line.charAt(end) == 'E')) {
            int exponent = end + 1;
            if (exponent < line.length() && (line.charAt(exponent) == '-' || line.charAt(exponent) == '+')) {
                exponent++;
            }
            int digitsStart = exponent;
            while (exponent < line.length() && Character.isDigit(line.charAt(exponent))) exponent++;
            if (exponent > digitsStart) end = exponent;
        }
        return end;
    }
}
