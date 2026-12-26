package io.github.bxwbb.editor;

import java.util.Arrays;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 简单的 .mcfunction 行内语法着色：只计算每个 UTF-16 位置的样式编号，不改变文本。 */
final class McFunctionHighlighter {

    static final int PLAIN = 0;
    static final int COMMAND = 1;
    static final int KEYWORD = 2;
    static final int STRING = 3;
    static final int NUMBER = 4;
    static final int COMMENT = 5;
    static final int MACRO = 6;
    static final int FUNCTION_NAME = 7;

    private static final Set<String> COMMANDS = Set.of("say", "tellraw", "title", "data", "function", "execute", "return", "random",
    "scoreboard", "gamerule");
    private static final Set<String> KEYWORDS = Set.of(
            "modify", "remove", "get", "storage", "append", "prepend", "insert", "set", "merge",
            "from", "value", "compute", "run", "if", "unless", "predicate", "with", "store",
            "result", "success", "add", "sub", "mul", "div", "mod", "fail", "roll", "reset",
            "score", "objectives", "players", "matches", "operation", "display", "string", "default", "integer",
            "byte", "short", "int", "long", "float", "double", "true", "false");

    private static final Pattern NUMBER_PATTERN = Pattern.compile(
            "[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?[bBsSlLfFdD]?");
    private static final Pattern RANGE_PATTERN = Pattern.compile(
            "[+-]?\\d+\\.\\.[+-]?\\d+|[+-]?\\d+\\.\\.|\\.\\.[+-]?\\d+|\\.\\.");

    private McFunctionHighlighter() {
    }

    /** 返回与 line.length() 等长的样式数组。 */
    static int[] highlight(String line) {
        int[] styles = new int[line.length()];
        int length = line.length();
        int index = 0;
        boolean atCommandStart = true;
        boolean inExecute = false;
        boolean expectFunctionName = false;
        boolean expectConditionFunctionKeyword = false;
        boolean firstCommand = true;

        while (index < length) {
            char c = line.charAt(index);
            if (c == ' ' || c == '\t') {
                index++;
                continue;
            }
            if (expectFunctionName) {
                int end = index;
                while (end < length && !Character.isWhitespace(line.charAt(end))) {
                    end++;
                }
                Arrays.fill(styles, index, end, FUNCTION_NAME);
                index = end;
                expectFunctionName = false;
                atCommandStart = false;
                continue;
            }
            // 注释只允许以行首第一个字符的 # 开始；行中/前导空白后的 # 不是注释。
            if (c == '#') {
                // 注释只允许以行首第一个字符的 # 开始；其余 # 之后按普通文本显示，不吞成注释。
                Arrays.fill(styles, index, length, index == 0 ? COMMENT : PLAIN);
                break;
            }
            if (c == '"' || c == '\'') {
                int end = scanString(line, index, c);
                Arrays.fill(styles, index, end, STRING);
                index = end;
                continue;
            }
            if (c == '$' && index + 1 < length && line.charAt(index + 1) == '(') {
                int end = scanMacro(line, index);
                if (end > index) {
                    Arrays.fill(styles, index, end, MACRO);
                    index = end;
                    continue;
                }
            }
            if (index == 0 || !isWordChar(line.charAt(index - 1))) {
                Matcher rangeMatcher = RANGE_PATTERN.matcher(line);
                rangeMatcher.region(index, length);
                if (rangeMatcher.lookingAt()) {
                    int end = rangeMatcher.end();
                    if (end == length || !isWordChar(line.charAt(end))) {
                        Arrays.fill(styles, index, end, NUMBER);
                        index = end;
                        continue;
                    }
                }
            }
            if (isNumberStart(line, index)
                    && (index == 0 || !isWordChar(line.charAt(index - 1)))) {
                Matcher matcher = NUMBER_PATTERN.matcher(line);
                matcher.region(index, length);
                if (matcher.lookingAt()) {
                    int end = matcher.end();
                    if (end == length || !isWordChar(line.charAt(end))) {
                        Arrays.fill(styles, index, end, NUMBER);
                        index = end;
                        continue;
                    }
                }
            }
            if (isWordChar(c)) {
                int start = index;
                while (index < length && isWordChar(line.charAt(index))) {
                    index++;
                }
                String word = line.substring(start, index);
                if (atCommandStart && COMMANDS.contains(word)) {
                    boolean first = firstCommand;
                    firstCommand = false;
                    atCommandStart = false;
                    Arrays.fill(styles, start, index, COMMAND);
                    if (word.equals("function")) {
                        expectFunctionName = true;
                    } else if (word.equals("execute") || word.equals("return")) {
                        inExecute = true;
                    } else if (first && (word.equals("say") || word.equals("tellraw"))) {
                        // say/tellraw 的剩余整行都是消息，其中 # 和关键字不应被当作注释/关键字。
                        if (index < length) {
                            Arrays.fill(styles, index, length, STRING);
                        }
                        break;
                    }
                    continue;
                }
                if (word.equals("run") && inExecute) {
                    atCommandStart = true;
                    expectConditionFunctionKeyword = false;
                    Arrays.fill(styles, start, index, KEYWORD);
                    continue;
                }
                atCommandStart = false;
                firstCommand = false;
                if (inExecute && (word.equals("if") || word.equals("unless"))) {
                    expectConditionFunctionKeyword = true;
                    Arrays.fill(styles, start, index, KEYWORD);
                    continue;
                }
                if (expectConditionFunctionKeyword) {
                    expectConditionFunctionKeyword = false;
                    if (word.equals("function")) {
                        Arrays.fill(styles, start, index, COMMAND);
                        expectFunctionName = true;
                        continue;
                    }
                }
                if (COMMANDS.contains(word)) {
                    Arrays.fill(styles, start, index, COMMAND);
                } else if (KEYWORDS.contains(word)) {
                    Arrays.fill(styles, start, index, KEYWORD);
                }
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
            if (c == '\\' && index < line.length()) {
                index++;
            } else if (c == quote) {
                break;
            }
        }
        return index;
    }

    /** 识别 $(key) 宏占位符；格式不合法时返回 start。 */
    private static int scanMacro(String line, int start) {
        int index = start + 2;
        int keyStart = index;
        while (index < line.length()) {
            char c = line.charAt(index);
            if (c == ')') {
                return index > keyStart ? index + 1 : start;
            }
            if (!(c == '_' || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z'
                    || c >= '0' && c <= '9')) {
                return start;
            }
            index++;
        }
        return start;
    }

    private static boolean isNumberStart(String line, int index) {
        char c = line.charAt(index);
        if (c >= '0' && c <= '9') {
            return true;
        }
        if (c == '.') {
            return index + 1 < line.length() && Character.isDigit(line.charAt(index + 1));
        }
        if (c == '+' || c == '-') {
            if (index + 1 >= line.length()) {
                return false;
            }
            char next = line.charAt(index + 1);
            return Character.isDigit(next) || next == '.' && index + 2 < line.length()
                    && Character.isDigit(line.charAt(index + 2));
        }
        return false;
    }

    private static boolean isWordChar(char c) {
        return c == '_' || c == '+' || c == '-'
                || c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9';
    }
}
