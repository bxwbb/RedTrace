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
    static final int SELECTOR = 8;
    static final int OBJECTIVE = 9;
    static final int CRITERIA = 10;
    static final int GAME_RULE = 11;
    static final int TAG_NAME = 12;
    static final int BLOCK_ID = 13;
    static final int BLOCK_STATE = 14;
    static final int ENTITY_ID = 15;

    private static final Set<String> COMMANDS = Set.of("say", "tellraw", "title", "data", "function", "execute", "return", "random",
    "scoreboard", "gamerule", "tag", "summon");
    private static final Set<String> KEYWORDS = Set.of(
            "modify", "remove", "get", "storage", "append", "prepend", "insert", "set", "merge",
            "from", "value", "compute", "run", "if", "unless", "predicate", "with", "store",
            "result", "success", "add", "sub", "mul", "div", "mod", "fail", "roll", "reset",
            "score", "objectives", "players", "matches", "operation", "display", "string", "default", "integer",
            "byte", "short", "int", "long", "float", "double", "true", "false",
            "as", "at", "positioned", "entity", "block");

    private static final Pattern NUMBER_PATTERN = Pattern.compile(
            "[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?[bBsSlLfFdD]?");
    private static final Pattern RANGE_PATTERN = Pattern.compile(
            "[+-]?\\d+\\.\\.[+-]?\\d+|[+-]?\\d+\\.\\.|\\.\\.[+-]?\\d+|\\.\\.");
    private static final Pattern COORDINATE_PATTERN = Pattern.compile(
            "~[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)?|[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)");
    private static final Pattern SELECTOR_TYPE_TAG = Pattern.compile(
            "[\\[,]\\s*type\\s*=\\s*!?(#[A-Za-z0-9_.-]+:[A-Za-z0-9_./-]+)");

    private McFunctionHighlighter() {
    }

    /** 返回与 line.length() 等长的样式数组。 */
    static int[] highlight(String line) {
        int[] styles = new int[line.length()];
        if (highlightScoreboardObjectiveAdd(line, styles)) return styles;
        if (highlightScoreboardObjectiveRemove(line, styles)) return styles;
        if (highlightScoreboardPlayersSet(line, styles)) return styles;
        int length = line.length();
        int index = 0;
        boolean atCommandStart = true;
        boolean inExecute = false;
        boolean afterRun = false;
        boolean expectFunctionName = false;
        boolean expectConditionKeyword = false;
        boolean expectGameRuleName = false;
        boolean expectTagTarget = false;
        boolean expectTagAction = false;
        boolean expectTagName = false;
        boolean firstCommand = true;

        while (index < length) {
            char c = line.charAt(index);
            if (c == ' ' || c == '\t') {
                index++;
                continue;
            }
            if (expectTagName) {
                if (c == '"' || c == '\'') {
                    expectTagName = false;
                } else if (!(c == '$' && index + 1 < length && line.charAt(index + 1) == '(')) {
                    int end = index;
                    while (end < length && !Character.isWhitespace(line.charAt(end))) {
                        end++;
                    }
                    Arrays.fill(styles, index, end, TAG_NAME);
                    index = end;
                    expectTagName = false;
                    atCommandStart = false;
                    firstCommand = false;
                    continue;
                }
            }
            if (expectGameRuleName) {
                expectGameRuleName = false;
                if (isWordChar(c)) {
                    int end = index;
                    while (end < length && isWordChar(line.charAt(end))) {
                        end++;
                    }
                    Arrays.fill(styles, index, end, GAME_RULE);
                    index = end;
                    continue;
                }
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
            if (c == '@' && index + 1 < length && "aeprs".indexOf(line.charAt(index + 1)) >= 0) {
                int end = scanSelector(line, index);
                if (expectTagTarget) {
                    expectTagTarget = false;
                    expectTagAction = true;
                }
                Arrays.fill(styles, index, end, SELECTOR);
                Matcher typeTagMatcher = SELECTOR_TYPE_TAG.matcher(line);
                typeTagMatcher.region(index, end);
                while (typeTagMatcher.find()) {
                    Arrays.fill(styles, typeTagMatcher.start(1), typeTagMatcher.end(1), FUNCTION_NAME);
                }
                index = end;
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
                    if (expectTagTarget) {
                        expectTagTarget = false;
                        expectTagAction = true;
                    } else if (expectTagAction) {
                        expectTagAction = false;
                    } else if (expectTagName) {
                        expectTagName = false;
                    }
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
                if (expectTagTarget) {
                    expectTagTarget = false;
                    expectTagAction = true;
                    atCommandStart = false;
                    firstCommand = false;
                    continue;
                }
                if (expectTagAction) {
                    expectTagAction = false;
                    if (word.equals("add") || word.equals("remove")) {
                        Arrays.fill(styles, start, index, KEYWORD);
                        expectTagName = true;
                        continue;
                    }
                }
                if (word.equals("summon") && (atCommandStart || (inExecute && !afterRun))) {
                    Arrays.fill(styles, start, index, COMMAND);
                    atCommandStart = false;
                    firstCommand = false;
                    index = highlightSummonArguments(line, styles, index);
                    continue;
                }
                if (atCommandStart && COMMANDS.contains(word)) {
                    boolean first = firstCommand;
                    firstCommand = false;
                    atCommandStart = false;
                    Arrays.fill(styles, start, index, COMMAND);
                    if (word.equals("function")) {
                        expectFunctionName = true;
                    } else if (word.equals("gamerule")) {
                        expectGameRuleName = true;
                    } else if (word.equals("tag")) {
                        expectTagTarget = true;
                    } else if (word.equals("execute") || word.equals("return")) {
                        inExecute = true;
                        afterRun = false;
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
                    afterRun = true;
                    expectConditionKeyword = false;
                    Arrays.fill(styles, start, index, KEYWORD);
                    continue;
                }
                boolean startsCommandWord = atCommandStart;
                atCommandStart = false;
                firstCommand = false;
                if ((inExecute || startsCommandWord) && (word.equals("if") || word.equals("unless"))) {
                    expectConditionKeyword = true;
                    Arrays.fill(styles, start, index, KEYWORD);
                    continue;
                }
                if (expectConditionKeyword) {
                    expectConditionKeyword = false;
                    if (word.equals("function")) {
                        Arrays.fill(styles, start, index, COMMAND);
                        expectFunctionName = true;
                        continue;
                    }
                    if (word.equals("block")) {
                        Arrays.fill(styles, start, index, KEYWORD);
                        index = highlightBlockPredicate(line, styles, index);
                        continue;
                    }
                }
                if (COMMANDS.contains(word)) {
                    Arrays.fill(styles, start, index, COMMAND);
                    if (word.equals("gamerule")) {
                        expectGameRuleName = true;
                    } else if (word.equals("tag")) {
                        expectTagTarget = true;
                    }
                } else if (KEYWORDS.contains(word)) {
                    Arrays.fill(styles, start, index, KEYWORD);
                    if (word.equals("positioned") && inExecute && !afterRun) {
                        index = highlightCoordinates(line, styles, index);
                    }
                }
                continue;
            }
            index++;
        }
        return styles;
    }

    /** `if/unless block <pos> <block_predicate>` 的坐标、方块 ID/标签、方块状态与方块 NBT。 */
    private static int highlightBlockPredicate(String line, int[] styles, int afterKeyword) {
        int cursor = afterKeyword;
        for (int coordinate = 0; coordinate < 3; coordinate++) {
            cursor = skipSpaces(line, cursor);
            int end = scanCoordinate(line, cursor);
            if (end == cursor) {
                return afterKeyword;
            }
            Arrays.fill(styles, cursor, end, NUMBER);
            cursor = end;
        }
        cursor = skipSpaces(line, cursor);
        int identifierStart = cursor;
        int identifierEnd = scanBlockIdentifier(line, identifierStart);
        if (identifierEnd == identifierStart) {
            return afterKeyword;
        }
        boolean macro = scanMacro(line, identifierStart) == identifierEnd;
        Arrays.fill(styles, identifierStart, identifierEnd, macro ? MACRO : BLOCK_ID);
        cursor = identifierEnd;

        int statesStart = skipSpaces(line, cursor);
        if (statesStart < line.length() && line.charAt(statesStart) == '[') {
            int statesEnd = highlightBlockStates(line, styles, statesStart);
            if (statesEnd > statesStart) {
                cursor = statesEnd;
            }
        }

        int nbtStart = skipSpaces(line, cursor);
        if (nbtStart < line.length() && line.charAt(nbtStart) == '{') {
            int nbtEnd = scanMatching(line, nbtStart, '{', '}');
            if (nbtEnd > nbtStart) {
                highlightSnbtTokens(line, styles, nbtStart, nbtEnd);
                cursor = nbtEnd;
            }
        }
        return cursor;
    }

    /** `summon <entity> [<pos>] [<nbt>]` 与 `execute summon <entity>` 的实体类型、可选坐标和 NBT。 */
    private static int highlightSummonArguments(String line, int[] styles, int afterCommand) {
        int cursor = skipSpaces(line, afterCommand);
        int identifierStart = cursor;
        int identifierEnd = scanBlockIdentifier(line, identifierStart);
        if (identifierEnd == identifierStart) {
            return afterCommand;
        }
        boolean macro = scanMacro(line, identifierStart) == identifierEnd;
        Arrays.fill(styles, identifierStart, identifierEnd, macro ? MACRO : ENTITY_ID);
        cursor = identifierEnd;

        int coordinatesEnd = highlightCoordinates(line, styles, cursor);
        if (coordinatesEnd > cursor) {
            cursor = coordinatesEnd;
        }
        int nbtStart = skipSpaces(line, cursor);
        if (nbtStart < line.length() && line.charAt(nbtStart) == '{') {
            int nbtEnd = scanMatching(line, nbtStart, '{', '}');
            if (nbtEnd > nbtStart) {
                highlightSnbtTokens(line, styles, nbtStart, nbtEnd);
                cursor = nbtEnd;
            }
        }
        return cursor;
    }

    /** 扫描连续的三个坐标 token；不足三个时不修改样式并返回 start。 */
    private static int highlightCoordinates(String line, int[] styles, int start) {
        int[] starts = new int[3];
        int[] ends = new int[3];
        int cursor = start;
        for (int coordinate = 0; coordinate < 3; coordinate++) {
            cursor = skipSpaces(line, cursor);
            int end = scanCoordinate(line, cursor);
            if (end == cursor) {
                return start;
            }
            starts[coordinate] = cursor;
            ends[coordinate] = end;
            cursor = end;
        }
        for (int coordinate = 0; coordinate < 3; coordinate++) {
            Arrays.fill(styles, starts[coordinate], ends[coordinate], NUMBER);
        }
        return cursor;
    }

    /** 扫描一个坐标 token；不匹配坐标语法时返回 start。 */
    private static int scanCoordinate(String line, int start) {
        if (start >= line.length()) return start;
        Matcher matcher = COORDINATE_PATTERN.matcher(line);
        matcher.region(start, line.length());
        if (!matcher.lookingAt()) return start;
        int end = matcher.end();
        if (end < line.length() && isWordChar(line.charAt(end))) return start;
        return end;
    }

    private static int scanBlockIdentifier(String line, int start) {
        int end = start;
        while (end < line.length()) {
            char c = line.charAt(end);
            if (Character.isWhitespace(c) || c == '[' || c == '{' || c == ']' || c == '}' || c == ',') {
                break;
            }
            end++;
        }
        return end;
    }

    /** 扫描并着色方块状态方括号；返回闭合 `]` 之后的位置。 */
    private static int highlightBlockStates(String line, int[] styles, int start) {
        int end = scanMatching(line, start, '[', ']');
        if (end <= start) return start;
        int limit = end - 1;
        int index = start + 1;
        while (index < limit) {
            index = skipSpaces(line, index);
            if (index >= limit) break;
            if (line.charAt(index) == ',') {
                index++;
                continue;
            }
            int nameStart = index;
            char first = line.charAt(index);
            if (first == '"' || first == '\'') {
                index = Math.min(scanString(line, index, first), limit);
            } else {
                while (index < limit) {
                    char c = line.charAt(index);
                    if (Character.isWhitespace(c) || c == '=' || c == ',') break;
                    index++;
                }
            }
            if (index == nameStart) {
                index++;
                continue;
            }
            Arrays.fill(styles, nameStart, index, BLOCK_STATE);
            int equals = skipSpaces(line, index);
            if (equals < limit && line.charAt(equals) == '=') {
                int valueStart = skipSpaces(line, equals + 1);
                int valueEnd = scanBlockStateValueEnd(line, valueStart, limit);
                highlightSnbtTokens(line, styles, valueStart, valueEnd);
                index = valueEnd;
            } else {
                index = equals;
            }
            index = skipSpaces(line, index);
            if (index < limit && line.charAt(index) == ',') {
                index++;
            }
        }
        return end;
    }

    private static int scanBlockStateValueEnd(String line, int start, int limit) {
        int depth = 0;
        int index = start;
        while (index < limit) {
            char c = line.charAt(index);
            if (c == '"' || c == '\'') {
                index = Math.min(scanString(line, index, c), limit);
                continue;
            }
            if (c == '{' || c == '[') {
                depth++;
            } else if (c == '}' || c == ']') {
                depth = Math.max(0, depth - 1);
            } else if (c == ',' && depth == 0) {
                return index;
            }
            index++;
        }
        return limit;
    }

    /** 扫描括号并跳过引号中的括号；未闭合时返回到行尾。 */
    private static int scanMatching(String line, int start, char open, char close) {
        int depth = 0;
        int index = start;
        while (index < line.length()) {
            char c = line.charAt(index);
            if (c == '"' || c == '\'') {
                index = scanString(line, index, c);
                continue;
            }
            if (c == open) {
                depth++;
            } else if (c == close) {
                depth--;
                if (depth == 0) return index + 1;
            }
            index++;
        }
        return line.length();
    }

    /** 对 SNBT 片段着色：字符串绿、数字桃、布尔紫、宏淡黄；裸名称按字符串处理。 */
    private static void highlightSnbtTokens(String line, int[] styles, int start, int end) {
        int index = start;
        while (index < end) {
            char c = line.charAt(index);
            if (c == '"' || c == '\'') {
                int stop = Math.min(scanString(line, index, c), end);
                Arrays.fill(styles, index, stop, STRING);
                index = stop;
                continue;
            }
            if (c == '$' && index + 1 < end && line.charAt(index + 1) == '(') {
                int stop = scanMacro(line, index);
                if (stop > index && stop <= end) {
                    Arrays.fill(styles, index, stop, MACRO);
                    index = stop;
                    continue;
                }
            }
            if (isNumberStart(line, index)
                    && (index == start || !isWordChar(line.charAt(index - 1)))) {
                Matcher matcher = NUMBER_PATTERN.matcher(line);
                matcher.region(index, end);
                if (matcher.lookingAt()) {
                    int stop = matcher.end();
                    if (stop == end || !isWordChar(line.charAt(stop))) {
                        Arrays.fill(styles, index, stop, NUMBER);
                        index = stop;
                        continue;
                    }
                }
            }
            if (isWordChar(c)) {
                int stop = index;
                while (stop < end && isWordChar(line.charAt(stop))) stop++;
                String word = line.substring(index, stop);
                int lookahead = skipSpaces(line, stop);
                boolean key = lookahead < end && line.charAt(lookahead) == ':';
                Arrays.fill(styles, index, stop,
                        key ? BLOCK_STATE
                                : word.equals("true") || word.equals("false") ? KEYWORD : STRING);
                index = stop;
                continue;
            }
            index++;
        }
    }

    /** `scoreboard objectives add <objective> <criteria> [<displayName>]` 使用专属着色。 */
    private static boolean highlightScoreboardObjectiveAdd(String line, int[] styles) {
        int index = skipSpaces(line, 0);
        int start = index;
        while (index < line.length() && isWordChar(line.charAt(index))) index++;
        if (!line.substring(start, index).equals("scoreboard")) return false;
        int commandEnd = index;
        index = skipSpaces(line, index);
        start = index;
        while (index < line.length() && isWordChar(line.charAt(index))) index++;
        if (!line.substring(start, index).equals("objectives")) return false;
        int objectivesEnd = index;
        index = skipSpaces(line, index);
        start = index;
        while (index < line.length() && isWordChar(line.charAt(index))) index++;
        if (!line.substring(start, index).equals("add")) return false;
        int addEnd = index;
        Arrays.fill(styles, 0, commandEnd, COMMAND);
        Arrays.fill(styles, skipSpaces(line, commandEnd), objectivesEnd, KEYWORD);
        Arrays.fill(styles, skipSpaces(line, objectivesEnd), addEnd, KEYWORD);
        index = skipSpaces(line, addEnd);
        int objectiveStart = index;
        while (index < line.length() && !Character.isWhitespace(line.charAt(index))) index++;
        if (index == objectiveStart) return false;
        Arrays.fill(styles, objectiveStart, index, OBJECTIVE);
        index = skipSpaces(line, index);
        int criteriaStart = index;
        while (index < line.length() && !Character.isWhitespace(line.charAt(index))) index++;
        if (index == criteriaStart) return true;
        Arrays.fill(styles, criteriaStart, index, CRITERIA);
        index = skipSpaces(line, index);
        if (index < line.length()) {
            int[] componentStyles = JsonTagHighlighter.highlight(line.substring(index));
            System.arraycopy(componentStyles, 0, styles, index, componentStyles.length);
        }
        return true;
    }

    /** `scoreboard objectives remove <objective>` 使用与 add 相同的命令、子命令和 objective 配色。 */
    private static boolean highlightScoreboardObjectiveRemove(String line, int[] styles) {
        int index = skipSpaces(line, 0);
        int start = index;
        while (index < line.length() && isWordChar(line.charAt(index))) index++;
        if (!line.substring(start, index).equals("scoreboard")) return false;
        int commandEnd = index;
        index = skipSpaces(line, index);
        start = index;
        while (index < line.length() && isWordChar(line.charAt(index))) index++;
        if (!line.substring(start, index).equals("objectives")) return false;
        int objectivesEnd = index;
        index = skipSpaces(line, index);
        start = index;
        while (index < line.length() && isWordChar(line.charAt(index))) index++;
        if (!line.substring(start, index).equals("remove")) return false;
        int removeEnd = index;
        Arrays.fill(styles, 0, commandEnd, COMMAND);
        Arrays.fill(styles, skipSpaces(line, commandEnd), objectivesEnd, KEYWORD);
        Arrays.fill(styles, skipSpaces(line, objectivesEnd), removeEnd, KEYWORD);
        index = skipSpaces(line, removeEnd);
        int objectiveStart = index;
        while (index < line.length() && !Character.isWhitespace(line.charAt(index))) index++;
        if (index == objectiveStart) return false;
        Arrays.fill(styles, objectiveStart, index, OBJECTIVE);
        return true;
    }

    private static int skipSpaces(String line, int index) {
        while (index < line.length() && Character.isWhitespace(line.charAt(index))) index++;
        return index;
    }

    /** `scoreboard players set <targets> <objective> <score>` 的专属着色。 */
    private static boolean highlightScoreboardPlayersSet(String line, int[] styles) {
        int index = skipSpaces(line, 0);
        int start = index;
        while (index < line.length() && isWordChar(line.charAt(index))) index++;
        if (!line.substring(start, index).equals("scoreboard")) return false;
        int commandEnd = index;
        index = skipSpaces(line, index);
        start = index;
        while (index < line.length() && isWordChar(line.charAt(index))) index++;
        if (!line.substring(start, index).equals("players")) return false;
        int playersEnd = index;
        index = skipSpaces(line, index);
        start = index;
        while (index < line.length() && isWordChar(line.charAt(index))) index++;
        if (!line.substring(start, index).equals("set")) return false;
        int setEnd = index;
        Arrays.fill(styles, 0, commandEnd, COMMAND);
        Arrays.fill(styles, skipSpaces(line, commandEnd), playersEnd, KEYWORD);
        Arrays.fill(styles, skipSpaces(line, playersEnd), setEnd, KEYWORD);
        index = skipSpaces(line, setEnd);
        int targetStart = index;
        while (index < line.length() && !Character.isWhitespace(line.charAt(index))) index++;
        if (index == targetStart) return false;
        String target = line.substring(targetStart, index);
        Arrays.fill(styles, targetStart, index, target.startsWith("@") ? SELECTOR : OBJECTIVE);
        index = skipSpaces(line, index);
        int objectiveStart = index;
        while (index < line.length() && !Character.isWhitespace(line.charAt(index))) index++;
        if (index == objectiveStart) return true;
        Arrays.fill(styles, objectiveStart, index, OBJECTIVE);
        index = skipSpaces(line, index);
        int scoreStart = index;
        while (index < line.length() && !Character.isWhitespace(line.charAt(index))) index++;
        if (index > scoreStart) Arrays.fill(styles, scoreStart, index, NUMBER);
        return true;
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

    /** 识别 @e[...] 选择器 token（括号内可嵌套 NBT 列表、复合标签和引号）。 */
    private static int scanSelector(String line, int start) {
        int length = line.length();
        int index = start + 2;
        if (index >= length) return length;
        if (line.charAt(index) != '[') {
            while (index < length && !Character.isWhitespace(line.charAt(index))) index++;
            return index;
        }
        int depth = 0;
        char quote = 0;
        boolean escaped = false;
        while (index < length) {
            char c = line.charAt(index++);
            if (quote != 0) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '[') {
                depth++;
            } else if (c == ']') {
                depth--;
                if (depth == 0) return index;
            }
        }
        return length;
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
