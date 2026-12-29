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
    static final int SELECTOR_KEY = 16;
    static final int SELECTOR_VALUE = 17;

    private static final Set<String> COMMANDS = Set.of("say", "tellraw", "title", "data", "function", "execute", "return", "random",
            "scoreboard", "gamerule", "tag", "team", "effect", "kill", "summon", "tp", "teleport");
    private static final Set<String> KEYWORDS = Set.of(
            "modify", "remove", "get", "storage", "append", "prepend", "insert", "set", "merge",
            "from", "value", "compute", "run", "if", "unless", "predicate", "with", "store",
            "result", "success", "add", "sub", "mul", "div", "mod", "fail", "roll", "reset",
            "score", "objectives", "players", "matches", "operation", "display", "string", "default", "integer",
            "byte", "short", "int", "long", "float", "double", "true", "false",
            "as", "at", "positioned", "entity", "block", "items", "facing", "eyes", "feet");

    private static final Pattern NUMBER_PATTERN = Pattern.compile(
            "[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?[bBsSlLfFdD]?");
    private static final Pattern RANGE_PATTERN = Pattern.compile(
            "[+-]?\\d+\\.\\.[+-]?\\d+|[+-]?\\d+\\.\\.|\\.\\.[+-]?\\d+|\\.\\.");
    private static final Pattern COORDINATE_PATTERN = Pattern.compile(
            "~[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)?|[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)");
    private static final Pattern SELECTOR_TYPE_TAG_VALUE = Pattern.compile(
            "#[A-Za-z0-9_.-]+:[A-Za-z0-9_./-]+");
    private static final Pattern DATA_COMMAND = Pattern.compile(
            "\\bdata\\s+(get|remove|merge|modify|storage)\\b");
    private static final Pattern PREDICATE_ID = Pattern.compile(
            "[A-Za-z0-9_.-]+:[A-Za-z0-9_./+-]+");

    private McFunctionHighlighter() {
    }

    /** 返回与 line.length() 等长的样式数组。 */
    static int[] highlight(String line) {
        int[] styles = new int[line.length()];
        if (highlightScoreboardObjectiveAdd(line, styles)) return styles;
        if (highlightScoreboardObjectiveRemove(line, styles)) return styles;
        if (highlightScoreboardPlayersModify(line, styles)) return styles;
        if (highlightScoreboardPlayersOperation(line, styles)) return styles;
        int length = line.length();
        int index = 0;
        boolean atCommandStart = true;
        boolean inExecute = false;
        boolean afterRun = false;
        boolean expectFunctionName = false;
        boolean expectFunctionArguments = false;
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
            if (atCommandStart && firstCommand && c == '$') {
                // 宏行开头的 $ 标记（去掉它后才是实际命令）。
                Arrays.fill(styles, index, index + 1, MACRO);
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
                boolean highlightArguments = expectFunctionArguments;
                expectFunctionName = false;
                expectFunctionArguments = false;
                atCommandStart = false;
                if (highlightArguments) {
                    int argumentsEnd = highlightFunctionArguments(line, styles, index);
                    if (argumentsEnd > index) {
                        index = argumentsEnd;
                    }
                }
                continue;
            }
            if (isSelectorStart(line, index)) {
                int end = scanSelector(line, index);
                if (expectTagTarget) {
                    expectTagTarget = false;
                    expectTagAction = true;
                }
                highlightSelector(line, styles, index, end);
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
                if (word.equals("effect") && (atCommandStart || (inExecute && !afterRun))) {
                    Arrays.fill(styles, start, index, COMMAND);
                    atCommandStart = false;
                    firstCommand = false;
                    index = highlightEffectArguments(line, styles, index);
                    continue;
                }
                if (atCommandStart && (word.equals("tp") || word.equals("teleport"))) {
                    Arrays.fill(styles, start, index, COMMAND);
                    atCommandStart = false;
                    firstCommand = false;
                    index = highlightTeleportArguments(line, styles, index);
                    continue;
                }
                if (atCommandStart && word.equals("scoreboard")
                        && (highlightScoreboardObjectiveAdd(line, styles, start)
                        || highlightScoreboardObjectiveRemove(line, styles, start)
                        || highlightScoreboardPlayersModify(line, styles, start)
                        || highlightScoreboardPlayersOperation(line, styles, start))) {
                    index = length;
                    atCommandStart = false;
                    firstCommand = false;
                    continue;
                }
                if (atCommandStart && COMMANDS.contains(word)) {
                    boolean first = firstCommand;
                    firstCommand = false;
                    atCommandStart = false;
                    Arrays.fill(styles, start, index, COMMAND);
                    if (word.equals("function")) {
                        expectFunctionName = true;
                        expectFunctionArguments = true;
                    } else if (word.equals("gamerule")) {
                        expectGameRuleName = true;
                    } else if (word.equals("tag")) {
                        expectTagTarget = true;
                    } else if (word.equals("execute") || word.equals("return")) {
                        inExecute = true;
                        afterRun = false;
                    } else if (first && word.equals("say")) {
                        // say 的剩余整行都是消息，其中 # 和关键字不应被当作注释/关键字。
                        if (index < length) {
                            Arrays.fill(styles, index, length, STRING);
                        }
                        break;
                    } else if ((first || afterRun) && word.equals("tellraw")) {
                        highlightTellrawArguments(line, styles, index);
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
                        expectFunctionArguments = false;
                        continue;
                    }
                    if (word.equals("block")) {
                        Arrays.fill(styles, start, index, KEYWORD);
                        index = highlightBlockPredicate(line, styles, index);
                        continue;
                    }
                    if (word.equals("items")) {
                        Arrays.fill(styles, start, index, KEYWORD);
                        index = highlightItemsCondition(line, styles, index);
                        continue;
                    }
                    if (word.equals("score")) {
                        Arrays.fill(styles, start, index, KEYWORD);
                        index = highlightExecuteScoreCondition(line, styles, index);
                        continue;
                    }
                }
                if (word.equals("in") && inExecute && !afterRun) {
                    Arrays.fill(styles, start, index, KEYWORD);
                    index = highlightDimensionId(line, styles, index);
                    continue;
                }
                if (COMMANDS.contains(word)) {
                    Arrays.fill(styles, start, index, COMMAND);
                    if (word.equals("gamerule")) {
                        expectGameRuleName = true;
                    } else if (word.equals("tag")) {
                        expectTagTarget = true;
                    } else if (word.equals("effect")) {
                        index = highlightEffectArguments(line, styles, index);
                    }
                } else if (KEYWORDS.contains(word)) {
                    Arrays.fill(styles, start, index, KEYWORD);
                    if (word.equals("positioned") && inExecute && !afterRun) {
                        index = highlightCoordinates(line, styles, index);
                    } else if (word.equals("store") && inExecute && !afterRun) {
                        index = highlightExecuteStoreTarget(line, styles, index);
                    } else if (word.equals("predicate") && inExecute && !afterRun) {
                        index = highlightPredicateArgument(line, styles, index);
                    }
                }
                continue;
            }
            index++;
        }
        highlightDataCommands(line, styles);
        highlightMacroPlaceholders(line, styles);
        return styles;
    }

    /** `function <id> with storage|entity ... [<path>]` 或直接 SNBT 宏参数。 */
    private static int highlightFunctionArguments(String line, int[] styles, int start) {
        int cursor = skipSpaces(line, start);
        if (cursor >= line.length()) return start;
        if (line.charAt(cursor) == '{') {
            int end = highlightDataSnbt(line, styles, cursor);
            return end > cursor ? end : start;
        }
        int wordEnd = scanDataWord(line, cursor);
        if (wordEnd == cursor || !line.substring(cursor, wordEnd).equals("with")) {
            return start;
        }
        Arrays.fill(styles, cursor, wordEnd, KEYWORD);
        int sourceStart = skipSpaces(line, wordEnd);
        int sourceEnd = scanDataWord(line, sourceStart);
        if (sourceEnd == sourceStart) {
            return wordEnd;
        }
        String source = line.substring(sourceStart, sourceEnd);
        if (!source.equals("storage") && !source.equals("entity")) {
            return wordEnd;
        }
        Arrays.fill(styles, sourceStart, sourceEnd, KEYWORD);
        if (source.equals("entity")) {
            int targetStart = skipSpaces(line, sourceEnd);
            int targetEnd;
            if (isSelectorStart(line, targetStart)) {
                targetEnd = scanSelector(line, targetStart);
                highlightSelector(line, styles, targetStart, targetEnd);
            } else {
                targetEnd = highlightDataEntityTarget(line, styles, sourceEnd);
            }
            int pathEnd = highlightDataPath(line, styles, targetEnd);
            return pathEnd > targetEnd ? pathEnd : targetEnd;
        }
        int idEnd = highlightDataStorageId(line, styles, sourceEnd);
        int pathEnd = highlightDataPath(line, styles, idEnd);
        return pathEnd > idEnd ? pathEnd : idEnd;
    }

    /** `tellraw <targets> <text component>`：目标使用选择器/实体目标配色，组件按 JSON 语法着色。 */
    private static void highlightTellrawArguments(String line, int[] styles, int start) {
        int targetStart = skipSpaces(line, start);
        if (targetStart >= line.length()) return;
        int targetEnd;
        if (isSelectorStart(line, targetStart)) {
            targetEnd = scanSelector(line, targetStart);
            highlightSelector(line, styles, targetStart, targetEnd);
        } else {
            targetEnd = highlightDataEntityTarget(line, styles, targetStart);
        }
        int componentStart = skipSpaces(line, targetEnd);
        if (componentStart >= line.length()) return;
        int[] componentStyles = JsonTagHighlighter.highlight(line.substring(componentStart));
        System.arraycopy(componentStyles, 0, styles, componentStart, componentStyles.length);
    }

    /** 所有有效的 {@code $(key)} 宏占位符统一使用宏样式，包括字符串消息中的占位符。 */
    private static void highlightMacroPlaceholders(String line, int[] styles) {
        for (int index = 0; index + 1 < line.length(); index++) {
            if (line.charAt(index) != '$' || line.charAt(index + 1) != '(') continue;
            if (styles[index] == COMMENT) continue;
            int end = scanMacro(line, index);
            if (end <= index) continue;
            Arrays.fill(styles, index, end, MACRO);
            index = end - 1;
        }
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
        boolean blockTagLink = !macro && line.charAt(identifierStart) == '#'
                && identifierEnd > identifierStart + 1
                && line.substring(identifierStart, identifierEnd).indexOf("$(") < 0;
        Arrays.fill(styles, identifierStart, identifierEnd,
                macro ? MACRO : blockTagLink ? FUNCTION_NAME : BLOCK_ID);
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

    /** `if/unless items block|entity <source> <slots> <item_predicate>`。 */
    private static int highlightItemsCondition(String line, int[] styles, int afterKeyword) {
        int cursor = skipSpaces(line, afterKeyword);
        int sourceEnd = scanArgumentUntilWhitespace(line, cursor);
        if (sourceEnd == cursor) {
            return afterKeyword;
        }
        String source = line.substring(cursor, sourceEnd);
        if (!source.equals("block") && !source.equals("entity")) {
            return afterKeyword;
        }
        Arrays.fill(styles, cursor, sourceEnd, KEYWORD);
        cursor = sourceEnd;
        if (source.equals("block")) {
            cursor = highlightCoordinates(line, styles, cursor);
        } else {
            cursor = skipSpaces(line, cursor);
            if (cursor < line.length() && isSelectorStart(line, cursor)) {
                int end = scanSelector(line, cursor);
                highlightSelector(line, styles, cursor, end);
                cursor = end;
            } else {
                int end = scanArgumentUntilWhitespace(line, cursor);
                if (end > cursor) {
                    Arrays.fill(styles, cursor, end, SELECTOR);
                    cursor = end;
                }
            }
        }
        cursor = skipSpaces(line, cursor);
        int slotEnd = scanArgumentUntilWhitespace(line, cursor);
        if (slotEnd == cursor) {
            return cursor;
        }
        Arrays.fill(styles, cursor, slotEnd, BLOCK_STATE);
        cursor = slotEnd;
        cursor = skipSpaces(line, cursor);
        int predicateEnd = scanArgumentUntilWhitespace(line, cursor);
        if (predicateEnd > cursor) {
            highlightItemPredicateToken(line, styles, cursor, predicateEnd);
        }
        return Math.max(predicateEnd, cursor);
    }

    /** 扫描一个以空白结束、但允许在方括号/花括号和字符串内部包含空白的命令参数。 */
    private static int scanArgumentUntilWhitespace(String line, int start) {
        int depth = 0;
        char quote = 0;
        boolean escaped = false;
        int index = start;
        while (index < line.length()) {
            char c = line.charAt(index);
            if (quote != 0) {
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == quote) {
                    quote = 0;
                }
                index++;
                continue;
            }
            if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '[' || c == '{') {
                depth++;
            } else if (c == ']' || c == '}') {
                if (depth > 0) depth--;
            } else if (Character.isWhitespace(c) && depth == 0) {
                break;
            }
            index++;
        }
        return index;
    }

    private static void highlightItemPredicateToken(String line, int[] styles,
                                                     int start, int end) {
        int identifierEnd = start;
        while (identifierEnd < end && line.charAt(identifierEnd) != '[') {
            identifierEnd++;
        }
        if (identifierEnd > start) {
            char first = line.charAt(start);
            int style = first == '#' ? TAG_NAME : first == '*' ? NUMBER : BLOCK_ID;
            Arrays.fill(styles, start, identifierEnd, style);
        }
        if (identifierEnd >= end || line.charAt(identifierEnd) != '[') {
            return;
        }
        Arrays.fill(styles, identifierEnd, identifierEnd + 1, KEYWORD);
        int cursor = identifierEnd + 1;
        while (cursor < end) {
            cursor = skipSpaces(line, cursor);
            if (cursor >= end || line.charAt(cursor) == ']') {
                break;
            }
            int componentStart = cursor;
            while (cursor < end) {
                char c = line.charAt(cursor);
                if (c == '=' || c == '~' || c == ',' || c == ']') break;
                cursor++;
            }
            if (cursor > componentStart) {
                Arrays.fill(styles, componentStart, cursor, OBJECTIVE);
            }
            cursor = skipSpaces(line, cursor);
            if (cursor < end && (line.charAt(cursor) == '=' || line.charAt(cursor) == '~')) {
                Arrays.fill(styles, cursor, cursor + 1, KEYWORD);
                cursor++;
            }
            cursor = skipSpaces(line, cursor);
            int valueStart = cursor;
            if (cursor < end) {
                char first = line.charAt(cursor);
                if (first == '{' || first == '[') {
                    int valueEnd = scanMatching(line, cursor, first, first == '{' ? '}' : ']');
                    if (valueEnd > cursor) {
                        highlightSnbtTokens(line, styles, cursor, valueEnd);
                        cursor = valueEnd;
                    }
                } else if (first == '"' || first == '\'') {
                    int valueEnd = scanString(line, cursor, first);
                    Arrays.fill(styles, cursor, valueEnd, STRING);
                    cursor = valueEnd;
                } else {
                    while (cursor < end) {
                        char c = line.charAt(cursor);
                        if (c == ',' || c == ']') break;
                        cursor++;
                    }
                    if (cursor > valueStart) {
                        highlightSnbtTokens(line, styles, valueStart, cursor);
                    }
                }
            }
            cursor = skipSpaces(line, cursor);
            if (cursor < end && line.charAt(cursor) == ',') {
                Arrays.fill(styles, cursor, cursor + 1, KEYWORD);
                cursor++;
            }
        }
        if (cursor < end && line.charAt(cursor) == ']') {
            Arrays.fill(styles, cursor, cursor + 1, KEYWORD);
        }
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

    /** `tp|teleport <destination|targets|location>` 以及 rotation、facing 参数。 */
    private static int highlightTeleportArguments(String line, int[] styles, int afterCommand) {
        int firstStart = skipSpaces(line, afterCommand);
        if (firstStart >= line.length()) return afterCommand;
        if (looksLikePosition(line, firstStart)) {
            int locationEnd = highlightCoordinates(line, styles, firstStart);
            return locationEnd > firstStart ? locationEnd : afterCommand;
        }
        int firstEnd = highlightTeleportEntityTarget(line, styles, firstStart);
        if (firstEnd <= firstStart) return afterCommand;
        int next = skipSpaces(line, firstEnd);
        if (next >= line.length()) return firstEnd;
        if (looksLikePosition(line, next)) {
            int locationEnd = highlightCoordinates(line, styles, next);
            if (locationEnd <= next) return firstEnd;
            return highlightTeleportTail(line, styles, locationEnd);
        }
        int destinationEnd = highlightTeleportEntityTarget(line, styles, next);
        return destinationEnd > next ? destinationEnd : firstEnd;
    }

    /** 命令专属高亮会跳过通用扫描，因此选择器目标需要在这里完成选择器配色。 */
    private static int highlightTeleportEntityTarget(String line, int[] styles, int start) {
        int targetStart = skipSpaces(line, start);
        if (targetStart < line.length() && isSelectorStart(line, targetStart)) {
            int targetEnd = scanSelector(line, targetStart);
            highlightSelector(line, styles, targetStart, targetEnd);
            return targetEnd;
        }
        return highlightDataEntityTarget(line, styles, start);
    }

    /** 连续三个坐标 token 才按 location 处理，避免把 UUID/数字名称误当成坐标。 */
    private static boolean looksLikePosition(String line, int start) {
        int cursor = start;
        for (int coordinate = 0; coordinate < 3; coordinate++) {
            cursor = skipSpaces(line, cursor);
            int end = scanCoordinate(line, cursor);
            if (end == cursor) return false;
            cursor = end;
        }
        return true;
    }

    private static int highlightTeleportTail(String line, int[] styles, int afterLocation) {
        int cursor = skipSpaces(line, afterLocation);
        if (cursor >= line.length()) return afterLocation;
        int wordEnd = scanDataWord(line, cursor);
        if (wordEnd > cursor && line.substring(cursor, wordEnd).equals("facing")) {
            Arrays.fill(styles, cursor, wordEnd, KEYWORD);
            int next = skipSpaces(line, wordEnd);
            int nextEnd = scanDataWord(line, next);
            if (nextEnd > next && line.substring(next, nextEnd).equals("entity")) {
                Arrays.fill(styles, next, nextEnd, KEYWORD);
                int targetStart = skipSpaces(line, nextEnd);
                int targetEnd = highlightTeleportEntityTarget(line, styles, targetStart);
                int anchorStart = skipSpaces(line, targetEnd);
                int anchorEnd = scanDataWord(line, anchorStart);
                if (anchorEnd > anchorStart) {
                    String anchor = line.substring(anchorStart, anchorEnd);
                    if (anchor.equals("eyes") || anchor.equals("feet")) {
                        Arrays.fill(styles, anchorStart, anchorEnd, KEYWORD);
                        return anchorEnd;
                    }
                }
                return targetEnd;
            }
            int facingEnd = highlightCoordinates(line, styles, next);
            return facingEnd > next ? facingEnd : wordEnd;
        }
        int rotationEnd = highlightTeleportRotation(line, styles, cursor);
        return rotationEnd > cursor ? rotationEnd : afterLocation;
    }

    private static int highlightTeleportRotation(String line, int[] styles, int start) {
        int first = highlightDataNumber(line, styles, start);
        if (first == start) return start;
        int second = highlightDataNumber(line, styles, first);
        return second > first ? second : first;
    }

    /** `effect give|clear <targets> ...` 的子命令、目标、效果 ID、持续时间和放大器。 */
    private static int highlightEffectArguments(String line, int[] styles, int afterCommand) {
        int cursor = skipSpaces(line, afterCommand);
        int actionStart = cursor;
        int actionEnd = scanDataWord(line, actionStart);
        if (actionEnd == actionStart) {
            return afterCommand;
        }
        String action = line.substring(actionStart, actionEnd);
        if (!action.equals("give") && !action.equals("clear")) {
            return afterCommand;
        }
        Arrays.fill(styles, actionStart, actionEnd, KEYWORD);
        cursor = highlightEffectTarget(line, styles, actionEnd);
        if (action.equals("clear")) {
            int effectStart = skipSpaces(line, cursor);
            int effectEnd = scanEffectIdentifier(line, effectStart);
            if (effectEnd > effectStart) {
                Arrays.fill(styles, effectStart, effectEnd, ENTITY_ID);
                return effectEnd;
            }
            return cursor;
        }
        int effectStart = skipSpaces(line, cursor);
        int effectEnd = scanEffectIdentifier(line, effectStart);
        if (effectEnd == effectStart) {
            return cursor;
        }
        Arrays.fill(styles, effectStart, effectEnd, ENTITY_ID);
        cursor = effectEnd;

        int secondsStart = skipSpaces(line, cursor);
        int secondsEnd = scanDataWord(line, secondsStart);
        if (secondsEnd > secondsStart
                && line.substring(secondsStart, secondsEnd).equals("infinite")) {
            Arrays.fill(styles, secondsStart, secondsEnd, KEYWORD);
            cursor = secondsEnd;
        } else {
            int numberEnd = highlightDataNumber(line, styles, cursor);
            if (numberEnd > cursor) {
                cursor = numberEnd;
            }
        }
        int amplifierEnd = highlightDataNumber(line, styles, cursor);
        if (amplifierEnd > cursor) {
            cursor = amplifierEnd;
        }
        int hideStart = skipSpaces(line, cursor);
        int hideEnd = scanDataWord(line, hideStart);
        if (hideEnd > hideStart) {
            String hide = line.substring(hideStart, hideEnd);
            if (hide.equals("true") || hide.equals("false")) {
                Arrays.fill(styles, hideStart, hideEnd, KEYWORD);
                cursor = hideEnd;
            }
        }
        return cursor;
    }

    private static int highlightEffectTarget(String line, int[] styles, int start) {
        int targetStart = skipSpaces(line, start);
        if (targetStart < line.length() && isSelectorStart(line, targetStart)) {
            int targetEnd = scanSelector(line, targetStart);
            highlightSelector(line, styles, targetStart, targetEnd);
            return targetEnd;
        }
        return highlightDataEntityTarget(line, styles, start);
    }

    /** 状态效果 ID（可带 minecraft: 命名空间）或宏参数 token。 */
    private static int scanEffectIdentifier(String line, int start) {
        if (start >= line.length()) {
            return start;
        }
        if (line.charAt(start) == '$' && start + 1 < line.length()
                && line.charAt(start + 1) == '(') {
            return scanMacro(line, start);
        }
        int end = start;
        while (end < line.length() && !Character.isWhitespace(line.charAt(end))) {
            end++;
        }
        return end;
    }

    /** `execute ... in <dimension>` 的维度 ID（可带命名空间）或宏参数 token。 */
    private static int highlightDimensionId(String line, int[] styles, int afterKeyword) {
        int start = skipSpaces(line, afterKeyword);
        int end = scanEffectIdentifier(line, start);
        if (end == start) {
            return afterKeyword;
        }
        boolean macro = scanMacro(line, start) == end;
        Arrays.fill(styles, start, end, macro ? MACRO : ENTITY_ID);
        return end;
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

    /**
     * 对 data get/remove/merge/modify 及其 execute if/unless data 条件做专属着色。
     * 通用扫描先完成命令、字符串、数字、宏和注释识别，这里只覆盖 data 参数中需要更精确语义的 token。
     */
    private static void highlightDataCommands(String line, int[] styles) {
        Matcher matcher = DATA_COMMAND.matcher(line);
        while (matcher.find()) {
            if (styles[matcher.start()] != COMMAND
                    || !isDataCommandPosition(line, matcher.start())) {
                continue;
            }
            int subcommandStart = matcher.start(1);
            int subcommandEnd = matcher.end(1);
            Arrays.fill(styles, subcommandStart, subcommandEnd, KEYWORD);
            highlightDataArguments(line, styles, matcher.group(1), subcommandEnd,
                    isDataCondition(line, matcher.start()));
        }
    }

    /** data 必须是行首命令，或 execute/return 链中 run、if、unless 后面的命令。 */
    private static boolean isDataCommandPosition(String line, int start) {
        int index = start - 1;
        while (index >= 0 && Character.isWhitespace(line.charAt(index))) index--;
        if (index < 0) return true;
        if (line.charAt(index) == '$') {
            // 行首宏标记后的 data 命令。
            int marker = index - 1;
            while (marker >= 0 && Character.isWhitespace(line.charAt(marker))) marker--;
            return marker < 0;
        }
        int end = index + 1;
        while (index >= 0 && isWordChar(line.charAt(index))) index--;
        String previous = line.substring(index + 1, end);
        return previous.equals("run") || previous.equals("if") || previous.equals("unless");
    }

    private static boolean isDataCondition(String line, int dataStart) {
        int index = dataStart - 1;
        while (index >= 0 && Character.isWhitespace(line.charAt(index))) index--;
        if (index < 0) return false;
        int end = index + 1;
        while (index >= 0 && isWordChar(line.charAt(index))) index--;
        String previous = line.substring(index + 1, end);
        return previous.equals("if") || previous.equals("unless");
    }

    private static void highlightDataArguments(String line, int[] styles, String subcommand,
                                               int afterSubcommand, boolean condition) {
        int cursor = skipSpaces(line, afterSubcommand);
        switch (subcommand) {
            case "storage" -> {
                // execute if/unless data storage <source> <path>：没有 get 子命令。
                cursor = highlightDataStorageId(line, styles, cursor);
                highlightDataPathOrSnbt(line, styles, cursor, condition);
            }
            case "get" -> {
                int targetStart = cursor;
                int targetEnd = scanDataWord(line, targetStart);
                if (targetEnd == targetStart) return;
                String target = line.substring(targetStart, targetEnd);
                if (!target.equals("block") && !target.equals("entity")
                        && !target.equals("storage")) {
                    return;
                }
                Arrays.fill(styles, targetStart, targetEnd, KEYWORD);
                cursor = targetEnd;
                if (target.equals("block")) {
                    int coordinatesEnd = highlightCoordinates(line, styles, cursor);
                    if (coordinatesEnd > cursor) cursor = coordinatesEnd;
                } else if (target.equals("entity")) {
                    cursor = highlightDataEntityTarget(line, styles, cursor);
                } else {
                    cursor = highlightDataStorageId(line, styles, cursor);
                }
                cursor = highlightDataPathOrSnbt(line, styles, cursor, condition);
                if (!condition) {
                    highlightDataNumber(line, styles, cursor);
                }
            }
            case "remove" -> {
                int targetStart = cursor;
                int targetEnd = scanDataWord(line, targetStart);
                if (targetEnd == targetStart) return;
                String target = line.substring(targetStart, targetEnd);
                if (!target.equals("block") && !target.equals("entity")
                        && !target.equals("storage")) {
                    return;
                }
                Arrays.fill(styles, targetStart, targetEnd, KEYWORD);
                cursor = targetEnd;
                if (target.equals("block")) {
                    int coordinatesEnd = highlightCoordinates(line, styles, cursor);
                    if (coordinatesEnd > cursor) cursor = coordinatesEnd;
                } else if (target.equals("entity")) {
                    cursor = highlightDataEntityTarget(line, styles, cursor);
                } else {
                    cursor = highlightDataStorageId(line, styles, cursor);
                }
                highlightDataPath(line, styles, cursor);
            }
            case "merge" -> {
                int targetStart = skipSpaces(line, cursor);
                int targetEnd = scanDataWord(line, targetStart);
                if (targetEnd == targetStart) return;
                String target = line.substring(targetStart, targetEnd);
                if (!target.equals("block") && !target.equals("entity")
                        && !target.equals("storage")) {
                    return;
                }
                Arrays.fill(styles, targetStart, targetEnd, KEYWORD);
                cursor = targetEnd;
                if (target.equals("block")) {
                    int coordinatesEnd = highlightCoordinates(line, styles, cursor);
                    if (coordinatesEnd > cursor) cursor = coordinatesEnd;
                } else if (target.equals("entity")) {
                    cursor = highlightDataEntityTarget(line, styles, cursor);
                } else {
                    cursor = highlightDataStorageId(line, styles, cursor);
                }
                highlightDataSnbt(line, styles, cursor);
            }
            case "modify" -> {
                int targetStart = skipSpaces(line, cursor);
                int targetEnd = scanDataWord(line, targetStart);
                if (targetEnd == targetStart) return;
                String target = line.substring(targetStart, targetEnd);
                if (!target.equals("block") && !target.equals("entity")
                        && !target.equals("storage")) {
                    return;
                }
                Arrays.fill(styles, targetStart, targetEnd, KEYWORD);
                cursor = targetEnd;
                if (target.equals("block")) {
                    int coordinatesEnd = highlightCoordinates(line, styles, cursor);
                    if (coordinatesEnd > cursor) cursor = coordinatesEnd;
                } else if (target.equals("entity")) {
                    cursor = highlightDataEntityTarget(line, styles, cursor);
                } else {
                    cursor = highlightDataStorageId(line, styles, cursor);
                }
                cursor = highlightDataPath(line, styles, cursor);
                highlightDataAction(line, styles, cursor);
            }
            default -> {
            }
        }
    }

    private static int highlightDataAction(String line, int[] styles, int start) {
        int actionStart = skipSpaces(line, start);
        int actionEnd = scanDataWord(line, actionStart);
        if (actionEnd == actionStart) return start;
        String action = line.substring(actionStart, actionEnd);
        if (!action.equals("set") && !action.equals("merge") && !action.equals("append")
                && !action.equals("prepend") && !action.equals("insert")
                && !action.equals("compute")) {
            return start;
        }
        Arrays.fill(styles, actionStart, actionEnd, KEYWORD);
        if (!action.equals("insert") && !action.equals("compute")) {
            return highlightDataSource(line, styles, actionEnd);
        }
        if (action.equals("insert")) {
            int indexEnd = highlightDataNumber(line, styles, actionEnd);
            if (indexEnd == actionEnd) return actionEnd;
            return highlightDataSource(line, styles, indexEnd);
        }
        int operatorStart = skipSpaces(line, actionEnd);
        int operatorEnd = scanDataWord(line, operatorStart);
        if (operatorEnd == operatorStart) return actionEnd;
        Arrays.fill(styles, operatorStart, operatorEnd, KEYWORD);
        return highlightDataSource(line, styles, operatorEnd);
    }

    private static int highlightDataSource(String line, int[] styles, int start) {
        int keywordStart = skipSpaces(line, start);
        int keywordEnd = scanDataWord(line, keywordStart);
        if (keywordEnd == keywordStart) return start;
        String keyword = line.substring(keywordStart, keywordEnd);
        switch (keyword) {
            case "value" -> {
                Arrays.fill(styles, keywordStart, keywordEnd, KEYWORD);
                return highlightDataSnbt(line, styles, keywordEnd);
            }
            case "from" -> {
                Arrays.fill(styles, keywordStart, keywordEnd, KEYWORD);
                int cursor = highlightDataSourceTarget(line, styles, keywordEnd);
                if (cursor < 0) return keywordEnd;
                return highlightDataPath(line, styles, cursor);
            }
            case "string" -> {
                Arrays.fill(styles, keywordStart, keywordEnd, KEYWORD);
                int cursor = highlightDataSourceTarget(line, styles, keywordEnd);
                if (cursor < 0) return keywordEnd;
                int afterTarget = cursor;
                cursor = highlightDataPath(line, styles, cursor);
                if (cursor == afterTarget) return cursor;
                for (int part = 0; part < 2; part++) {
                    int numberEnd = highlightDataNumber(line, styles, cursor);
                    if (numberEnd == cursor) break;
                    cursor = numberEnd;
                }
                return cursor;
            }
            case "compute" -> {
                Arrays.fill(styles, keywordStart, keywordEnd, KEYWORD);
                int cursor = highlightDataComputeTarget(line, styles, keywordEnd);
                if (cursor < 0) return keywordEnd;
                int kindStart = skipSpaces(line, cursor);
                int kindEnd = scanDataWord(line, kindStart);
                if (kindEnd > kindStart) {
                    Arrays.fill(styles, kindStart, kindEnd, KEYWORD);
                    cursor = kindEnd;
                }
                return highlightDataSnbt(line, styles, cursor);
            }
            default -> {
                return start;
            }
        }
    }

    /** from/string 的数据来源目标：storage <id>、block <坐标> 或 entity <目标>。 */
    private static int highlightDataSourceTarget(String line, int[] styles, int start) {
        int keywordStart = skipSpaces(line, start);
        int keywordEnd = scanDataWord(line, keywordStart);
        if (keywordEnd == keywordStart) return -1;
        String keyword = line.substring(keywordStart, keywordEnd);
        switch (keyword) {
            case "storage" -> {
                Arrays.fill(styles, keywordStart, keywordEnd, KEYWORD);
                return highlightDataStorageId(line, styles, keywordEnd);
            }
            case "block" -> {
                Arrays.fill(styles, keywordStart, keywordEnd, KEYWORD);
                int coordinatesEnd = highlightCoordinates(line, styles, keywordEnd);
                return coordinatesEnd > keywordEnd ? coordinatesEnd : keywordEnd;
            }
            case "entity" -> {
                Arrays.fill(styles, keywordStart, keywordEnd, KEYWORD);
                return highlightDataEntityTarget(line, styles, keywordEnd);
            }
            default -> {
                return -1;
            }
        }
    }

    /** compute 来源的计算上下文目标：default、block <坐标> 或 entity <目标>。 */
    private static int highlightDataComputeTarget(String line, int[] styles, int start) {
        int keywordStart = skipSpaces(line, start);
        int keywordEnd = scanDataWord(line, keywordStart);
        if (keywordEnd == keywordStart) return -1;
        String keyword = line.substring(keywordStart, keywordEnd);
        switch (keyword) {
            case "default" -> {
                Arrays.fill(styles, keywordStart, keywordEnd, KEYWORD);
                return keywordEnd;
            }
            case "block" -> {
                Arrays.fill(styles, keywordStart, keywordEnd, KEYWORD);
                int coordinatesEnd = highlightCoordinates(line, styles, keywordEnd);
                return coordinatesEnd > keywordEnd ? coordinatesEnd : keywordEnd;
            }
            case "entity" -> {
                Arrays.fill(styles, keywordStart, keywordEnd, KEYWORD);
                return highlightDataEntityTarget(line, styles, keywordEnd);
            }
            default -> {
                return -1;
            }
        }
    }

    private static int highlightDataKeyword(String line, int[] styles, int start,
                                            String expected) {
        int keywordStart = skipSpaces(line, start);
        int keywordEnd = scanDataWord(line, keywordStart);
        if (keywordEnd == keywordStart
                || !line.substring(keywordStart, keywordEnd).equals(expected)) {
            return -1;
        }
        Arrays.fill(styles, keywordStart, keywordEnd, KEYWORD);
        return keywordEnd;
    }

    private static int highlightDataStorageId(String line, int[] styles, int start) {
        int identifierStart = skipSpaces(line, start);
        if (identifierStart >= line.length()) return identifierStart;
        char first = line.charAt(identifierStart);
        if (first == '"' || first == '\'') {
            int end = scanString(line, identifierStart, first);
            Arrays.fill(styles, identifierStart, end, STRING);
            return end;
        }
        if (first == '$' && identifierStart + 1 < line.length()
                && line.charAt(identifierStart + 1) == '(') {
            int end = scanMacro(line, identifierStart);
            if (end > identifierStart) {
                Arrays.fill(styles, identifierStart, end, MACRO);
                return end;
            }
        }
        int identifierEnd = identifierStart;
        while (identifierEnd < line.length()
                && !Character.isWhitespace(line.charAt(identifierEnd))) {
            identifierEnd++;
        }
        if (identifierEnd == identifierStart) return identifierStart;
        Arrays.fill(styles, identifierStart, identifierEnd, OBJECTIVE);
        return identifierEnd;
    }

    private static int highlightDataEntityTarget(String line, int[] styles, int start) {
        int targetStart = skipSpaces(line, start);
        if (targetStart >= line.length()) return targetStart;
        char first = line.charAt(targetStart);
        if (first == '@' && targetStart + 1 < line.length()
                && "aeprs".indexOf(line.charAt(targetStart + 1)) >= 0) {
            // 选择器及其 type=#... 标签已由通用扫描着色，保留其中额外的函数链接样式。
            return scanSelector(line, targetStart);
        }
        if (first == '"' || first == '\'') {
            int end = scanString(line, targetStart, first);
            Arrays.fill(styles, targetStart, end, STRING);
            return end;
        }
        if (first == '$' && targetStart + 1 < line.length()
                && line.charAt(targetStart + 1) == '(') {
            int end = scanMacro(line, targetStart);
            if (end > targetStart) {
                Arrays.fill(styles, targetStart, end, MACRO);
                return end;
            }
        }
        int targetEnd = targetStart;
        while (targetEnd < line.length()
                && !Character.isWhitespace(line.charAt(targetEnd))) {
            targetEnd++;
        }
        if (targetEnd == targetStart) return targetStart;
        Arrays.fill(styles, targetStart, targetEnd, SELECTOR);
        return targetEnd;
    }

    private static int highlightDataPathOrSnbt(String line, int[] styles, int start,
                                               boolean condition) {
        int argumentStart = skipSpaces(line, start);
        if (argumentStart >= line.length()) return start;
        char first = line.charAt(argumentStart);
        if (condition && (first == '{' || first == '[')) {
            return highlightDataSnbt(line, styles, argumentStart);
        }
        return highlightDataPath(line, styles, argumentStart);
    }

    /**
     * 给 NBT 路径着色：普通键名粗体亮天蓝，下标数字桃色，引号键绿色，宏淡黄。
     * 返回路径 token 的结束位置；不构成路径时返回 start。
     */
    private static int highlightDataPath(String line, int[] styles, int start) {
        int pathStart = skipSpaces(line, start);
        if (pathStart >= line.length()) return start;
        char first = line.charAt(pathStart);
        if (!(first == '"' || first == '\'' || isWordChar(first)
                || first == '$' && pathStart + 1 < line.length()
                && line.charAt(pathStart + 1) == '(')) {
            return start;
        }
        int index = pathStart;
        boolean inIndex = false;
        while (index < line.length()) {
            char c = line.charAt(index);
            if (c == '"' || c == '\'') {
                int end = scanString(line, index, c);
                Arrays.fill(styles, index, end, STRING);
                index = end;
                continue;
            }
            if (c == '$' && index + 1 < line.length() && line.charAt(index + 1) == '(') {
                int end = scanMacro(line, index);
                if (end > index) {
                    Arrays.fill(styles, index, end, MACRO);
                    index = end;
                    continue;
                }
            }
            if (Character.isWhitespace(c) && !inIndex) break;
            if (c == '[') {
                inIndex = true;
                index++;
                continue;
            }
            if (c == ']') {
                inIndex = false;
                index++;
                continue;
            }
            if (inIndex) {
                if (isNumberStart(line, index)) {
                    Matcher matcher = NUMBER_PATTERN.matcher(line);
                    matcher.region(index, line.length());
                    if (matcher.lookingAt()) {
                        int end = matcher.end();
                        Arrays.fill(styles, index, end, NUMBER);
                        index = end;
                        continue;
                    }
                }
                index++;
                continue;
            }
            if (isWordChar(c)) {
                int end = index;
                while (end < line.length() && isWordChar(line.charAt(end))) end++;
                Arrays.fill(styles, index, end, BLOCK_STATE);
                index = end;
                continue;
            }
            index++;
        }
        return index;
    }

    private static int highlightDataSnbt(String line, int[] styles, int start) {
        int valueStart = skipSpaces(line, start);
        if (valueStart >= line.length()) return start;
        char first = line.charAt(valueStart);
        int valueEnd;
        if (first == '{' || first == '[') {
            valueEnd = scanMatching(line, valueStart, first, first == '{' ? '}' : ']');
        } else if (first == '"' || first == '\'') {
            valueEnd = scanString(line, valueStart, first);
        } else {
            valueEnd = valueStart;
            while (valueEnd < line.length()
                    && !Character.isWhitespace(line.charAt(valueEnd))) {
                valueEnd++;
            }
            if (valueEnd == valueStart) return start;
        }
        highlightSnbtTokens(line, styles, valueStart, valueEnd);
        return valueEnd;
    }

    private static int highlightDataNumber(String line, int[] styles, int start) {
        int numberStart = skipSpaces(line, start);
        if (numberStart >= line.length() || !isNumberStart(line, numberStart)) return start;
        Matcher matcher = NUMBER_PATTERN.matcher(line);
        matcher.region(numberStart, line.length());
        if (!matcher.lookingAt()) return start;
        int end = matcher.end();
        if (end < line.length() && isWordChar(line.charAt(end))) return start;
        Arrays.fill(styles, numberStart, end, NUMBER);
        return end;
    }

    private static int scanDataWord(String line, int start) {
        int end = start;
        while (end < line.length() && isWordChar(line.charAt(end))) end++;
        return end;
    }

    /** `execute store result|success (score|storage|entity) ...` 的专属着色。 */
    private static int highlightExecuteStoreTarget(String line, int[] styles, int afterStore) {
        int modeStart = skipSpaces(line, afterStore);
        int modeEnd = scanDataWord(line, modeStart);
        if (modeEnd == modeStart) return afterStore;
        String mode = line.substring(modeStart, modeEnd);
        if (!mode.equals("result") && !mode.equals("success")) return afterStore;
        Arrays.fill(styles, modeStart, modeEnd, KEYWORD);

        int kindStart = skipSpaces(line, modeEnd);
        int kindEnd = scanDataWord(line, kindStart);
        if (kindEnd == kindStart) {
            return modeEnd;
        }
        String kind = line.substring(kindStart, kindEnd);
        if (!kind.equals("score") && !kind.equals("storage") && !kind.equals("entity")) {
            return modeEnd;
        }
        Arrays.fill(styles, kindStart, kindEnd, KEYWORD);
        if (kind.equals("score")) {
            return highlightStoreScoreArguments(line, styles, kindEnd);
        }
        if (kind.equals("storage")) {
            return highlightStoreStorageArguments(line, styles, kindEnd);
        }
        return highlightStoreEntityArguments(line, styles, kindEnd);
    }

    /** `execute store result|success storage <storage-id> <path> <type> <scale>`。 */
    private static int highlightStoreStorageArguments(String line, int[] styles,
                                                      int afterStorage) {
        int cursor = highlightDataStorageId(line, styles, afterStorage);
        cursor = highlightDataPath(line, styles, cursor);
        return highlightStoreTypeAndScale(line, styles, cursor);
    }

    /** `execute store result|success entity <target> <path> <type> <scale>`。 */
    private static int highlightStoreEntityArguments(String line, int[] styles, int afterEntity) {
        int cursor = highlightTeleportEntityTarget(line, styles, afterEntity);
        cursor = highlightDataPath(line, styles, cursor);
        return highlightStoreTypeAndScale(line, styles, cursor);
    }

    private static int highlightStoreTypeAndScale(String line, int[] styles, int afterPath) {
        int cursor = skipSpaces(line, afterPath);
        int typeStart = cursor;
        int typeEnd = scanDataWord(line, typeStart);
        if (typeEnd > typeStart) {
            String type = line.substring(typeStart, typeEnd);
            if (type.equals("byte") || type.equals("short") || type.equals("int")
                    || type.equals("long") || type.equals("float") || type.equals("double")) {
                Arrays.fill(styles, typeStart, typeEnd, KEYWORD);
            }
            cursor = typeEnd;
        }
        int numberEnd = highlightDataNumber(line, styles, cursor);
        return numberEnd > cursor ? numberEnd : cursor;
    }

    /**
     * `execute if/unless score <target> <objective> <comparator> <source> <objective>`
     * 或 `execute if/unless score <target> <objective> matches <range>`。
     */
    private static int highlightExecuteScoreCondition(String line, int[] styles, int afterScore) {
        int cursor = highlightScoreConditionHolder(line, styles, afterScore);
        if (cursor < 0) return afterScore;
        cursor = highlightScoreConditionObjective(line, styles, cursor);
        if (cursor < 0) return afterScore;
        int operatorStart = skipSpaces(line, cursor);
        if (operatorStart >= line.length()) return cursor;
        int operatorEnd = operatorStart;
        while (operatorEnd < line.length() && !Character.isWhitespace(line.charAt(operatorEnd))) {
            operatorEnd++;
        }
        String operator = line.substring(operatorStart, operatorEnd);
        if (operator.equals("matches")) {
            Arrays.fill(styles, operatorStart, operatorEnd, KEYWORD);
            return highlightScoreConditionRange(line, styles, operatorEnd);
        }
        if (!operator.equals("=") && !operator.equals("<") && !operator.equals("<=")
                && !operator.equals(">") && !operator.equals(">=")) {
            return cursor;
        }
        Arrays.fill(styles, operatorStart, operatorEnd, KEYWORD);
        int sourceEnd = highlightScoreConditionHolder(line, styles, operatorEnd);
        if (sourceEnd < 0) return operatorEnd;
        int objectiveEnd = highlightScoreConditionObjective(line, styles, sourceEnd);
        return objectiveEnd < 0 ? sourceEnd : objectiveEnd;
    }

    private static int highlightScoreConditionHolder(String line, int[] styles, int start) {
        start = skipSpaces(line, start);
        if (start >= line.length()) return -1;
        if (isSelectorStart(line, start)) {
            int end = scanSelector(line, start);
            highlightSelector(line, styles, start, end);
            return end;
        }
        if (line.charAt(start) == '"' || line.charAt(start) == '\'') {
            int end = scanString(line, start, line.charAt(start));
            Arrays.fill(styles, start, end, OBJECTIVE);
            return end;
        }
        return highlightStoreScoreToken(line, styles, start);
    }

    private static int highlightScoreConditionObjective(String line, int[] styles, int start) {
        start = skipSpaces(line, start);
        if (start >= line.length()) return -1;
        return highlightStoreScoreToken(line, styles, start);
    }

    private static int highlightScoreConditionRange(String line, int[] styles, int start) {
        start = skipSpaces(line, start);
        if (start >= line.length()) return start;
        int end = start;
        while (end < line.length() && !Character.isWhitespace(line.charAt(end))) end++;
        String token = line.substring(start, end);
        if (RANGE_PATTERN.matcher(token).matches() || NUMBER_PATTERN.matcher(token).matches()) {
            Arrays.fill(styles, start, end, NUMBER);
        } else if (token.startsWith("$(")) {
            int macroEnd = scanMacro(line, start);
            if (macroEnd > start) Arrays.fill(styles, start, macroEnd, MACRO);
        }
        return end;
    }

    private static int highlightStoreScoreArguments(String line, int[] styles, int afterScore) {
        int targetStart = skipSpaces(line, afterScore);
        if (targetStart >= line.length()) return targetStart;
        int targetEnd;
        if (isSelectorStart(line, targetStart)) {
            targetEnd = scanSelector(line, targetStart);
            highlightSelector(line, styles, targetStart, targetEnd);
        } else if (line.charAt(targetStart) == '"' || line.charAt(targetStart) == '\'') {
            targetEnd = scanString(line, targetStart, line.charAt(targetStart));
            Arrays.fill(styles, targetStart, targetEnd, OBJECTIVE);
        } else {
            targetEnd = highlightStoreScoreToken(line, styles, targetStart);
        }

        int objectiveStart = skipSpaces(line, targetEnd);
        if (objectiveStart >= line.length()) return objectiveStart;
        return highlightStoreScoreToken(line, styles, objectiveStart);
    }

    /** 存储目标/记分项名称：宏占位符用宏色，其余整个 token 使用记分项亮天蓝。 */
    private static int highlightStoreScoreToken(String line, int[] styles, int start) {
        if (line.charAt(start) == '$' && start + 1 < line.length()
                && line.charAt(start + 1) == '(') {
            int macroEnd = scanMacro(line, start);
            if (macroEnd > start) {
                Arrays.fill(styles, start, macroEnd, MACRO);
                return macroEnd;
            }
        }
        int end = start;
        while (end < line.length() && !Character.isWhitespace(line.charAt(end))) end++;
        Arrays.fill(styles, start, end, OBJECTIVE);
        return end;
    }

    /** `execute if/unless predicate <namespace:path>` 的外部谓词 ID 使用超链接样式。 */
    private static int highlightPredicateArgument(String line, int[] styles, int afterPredicate) {
        int start = skipSpaces(line, afterPredicate);
        if (start >= line.length()) return afterPredicate;
        int end = start;
        while (end < line.length() && !Character.isWhitespace(line.charAt(end))) end++;
        if (!PREDICATE_ID.matcher(line.substring(start, end)).matches()) {
            return afterPredicate;
        }
        Arrays.fill(styles, start, end, FUNCTION_NAME);
        return end;
    }

    /** `scoreboard objectives add <objective> <criteria> [<displayName>]` 使用专属着色。 */
    private static boolean highlightScoreboardObjectiveAdd(String line, int[] styles) {
        return highlightScoreboardObjectiveAdd(line, styles, skipSpaces(line, 0));
    }

    private static boolean highlightScoreboardObjectiveAdd(String line, int[] styles, int startIndex) {
        int index = startIndex;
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
        Arrays.fill(styles, startIndex, commandEnd, COMMAND);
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
        return highlightScoreboardObjectiveRemove(line, styles, skipSpaces(line, 0));
    }

    private static boolean highlightScoreboardObjectiveRemove(String line, int[] styles, int startIndex) {
        int index = startIndex;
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
        Arrays.fill(styles, startIndex, commandEnd, COMMAND);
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

    /** `scoreboard players set|add|remove|get|reset|enable` 的专属着色。 */
    private static boolean highlightScoreboardPlayersModify(String line, int[] styles) {
        return highlightScoreboardPlayersModify(line, styles, skipSpaces(line, 0));
    }

    private static boolean highlightScoreboardPlayersModify(String line, int[] styles, int startIndex) {
        int index = startIndex;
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
        String action = line.substring(start, index);
        if (!action.equals("set") && !action.equals("add") && !action.equals("remove")
                && !action.equals("get") && !action.equals("reset")
                && !action.equals("enable")) {
            return false;
        }
        int actionEnd = index;
        Arrays.fill(styles, startIndex, commandEnd, COMMAND);
        Arrays.fill(styles, skipSpaces(line, commandEnd), playersEnd, KEYWORD);
        Arrays.fill(styles, skipSpaces(line, playersEnd), actionEnd, KEYWORD);
        index = skipSpaces(line, actionEnd);
        int targetStart = index;
        if (isSelectorStart(line, targetStart)) {
            index = scanSelector(line, targetStart);
            highlightSelector(line, styles, targetStart, index);
        } else {
            while (index < line.length() && !Character.isWhitespace(line.charAt(index))) index++;
            if (index == targetStart) return false;
            Arrays.fill(styles, targetStart, index, OBJECTIVE);
        }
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

    /** `scoreboard players operation <targets> <targetObjective> <operation> <source> <sourceObjective>`。 */
    private static boolean highlightScoreboardPlayersOperation(String line, int[] styles) {
        return highlightScoreboardPlayersOperation(line, styles, skipSpaces(line, 0));
    }

    private static boolean highlightScoreboardPlayersOperation(String line, int[] styles,
                                                               int startIndex) {
        int index = startIndex;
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
        if (!line.substring(start, index).equals("operation")) return false;
        int actionEnd = index;

        Arrays.fill(styles, startIndex, commandEnd, COMMAND);
        Arrays.fill(styles, skipSpaces(line, commandEnd), playersEnd, KEYWORD);
        Arrays.fill(styles, skipSpaces(line, playersEnd), actionEnd, KEYWORD);

        index = skipSpaces(line, actionEnd);
        index = highlightScoreboardOperationHolder(line, styles, index);
        index = skipSpaces(line, index);
        index = highlightScoreboardOperationToken(line, styles, index, OBJECTIVE);
        index = skipSpaces(line, index);
        index = highlightScoreboardOperationToken(line, styles, index, KEYWORD);
        index = skipSpaces(line, index);
        index = highlightScoreboardOperationHolder(line, styles, index);
        index = skipSpaces(line, index);
        highlightScoreboardOperationToken(line, styles, index, OBJECTIVE);
        return true;
    }

    private static int highlightScoreboardOperationHolder(String line, int[] styles, int index) {
        if (index >= line.length()) return index;
        if (isSelectorStart(line, index)) {
            int end = scanSelector(line, index);
            highlightSelector(line, styles, index, end);
            return end;
        }
        int start = index;
        while (index < line.length() && !Character.isWhitespace(line.charAt(index))) index++;
        if (index > start) Arrays.fill(styles, start, index, OBJECTIVE);
        return index;
    }

    private static int highlightScoreboardOperationToken(String line, int[] styles,
                                                         int index, int style) {
        if (index >= line.length()) return index;
        int start = index;
        while (index < line.length() && !Character.isWhitespace(line.charAt(index))) index++;
        if (index > start) Arrays.fill(styles, start, index, style);
        return index;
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

    private static boolean isSelectorStart(String line, int index) {
        return index + 1 < line.length() && line.charAt(index) == '@'
                && "aeprs".indexOf(line.charAt(index + 1)) >= 0;
    }

    /**
     * 为选择器着色：@e 等变量一种颜色，[key=value] 中的键、值分别着色。
     * 括号、逗号、等号保持普通文本；type=#... 的实体类型标签继续使用函数链接样式。
     */
    private static void highlightSelector(String line, int[] styles, int start, int end) {
        Arrays.fill(styles, start, end, PLAIN);
        int bracket = -1;
        for (int index = start; index < end; index++) {
            if (line.charAt(index) == '[') {
                bracket = index;
                break;
            }
        }
        if (bracket < 0) {
            Arrays.fill(styles, start, end, SELECTOR);
            return;
        }
        Arrays.fill(styles, start, bracket, SELECTOR);
        int limit = end;
        if (end > bracket && line.charAt(end - 1) == ']') limit = end - 1;
        int index = bracket + 1;
        while (index < limit) {
            index = skipSpaces(line, index);
            if (index >= limit) break;
            if (line.charAt(index) == ',') {
                index++;
                continue;
            }
            int keyStart = index;
            while (index < limit && isWordChar(line.charAt(index))) index++;
            int keyEnd = index;
            int equals = skipSpaces(line, keyEnd);
            if (keyEnd == keyStart || equals >= limit || line.charAt(equals) != '=') {
                index = Math.max(index, keyStart + 1);
                continue;
            }
            Arrays.fill(styles, keyStart, keyEnd, SELECTOR_KEY);
            boolean typeKey = keyEnd - keyStart == 4
                    && line.regionMatches(true, keyStart, "type", 0, 4);
            boolean scoresKey = keyEnd - keyStart == 6
                    && line.regionMatches(true, keyStart, "scores", 0, 6);
            int valueStart = skipSpaces(line, equals + 1);
            int valueEnd = scanSelectorValueEnd(line, valueStart, limit);
            int trimmedEnd = valueEnd;
            while (trimmedEnd > valueStart
                    && Character.isWhitespace(line.charAt(trimmedEnd - 1))) {
                trimmedEnd--;
            }
            if (trimmedEnd > valueStart) {
                if (scoresKey && line.charAt(valueStart) == '{') {
                    highlightScoresSelectorValue(line, styles, valueStart, trimmedEnd);
                } else {
                    Arrays.fill(styles, valueStart, trimmedEnd, SELECTOR_VALUE);
                    if (typeKey) {
                        int tagStart = valueStart;
                        if (line.charAt(tagStart) == '!') tagStart++;
                        Matcher tagMatcher = SELECTOR_TYPE_TAG_VALUE.matcher(line);
                        tagMatcher.region(tagStart, trimmedEnd);
                        if (tagMatcher.lookingAt() && tagMatcher.end() == trimmedEnd) {
                            Arrays.fill(styles, tagStart, trimmedEnd, FUNCTION_NAME);
                        }
                    }
                }
            }
            index = valueEnd;
        }
    }

    /** 扫描选择器中的一个参数值，遇到顶层逗号或外层 ] 为止。 */
    private static int scanSelectorValueEnd(String line, int start, int limit) {
        int square = 0;
        int curly = 0;
        int paren = 0;
        char quote = 0;
        boolean escaped = false;
        int index = start;
        while (index < limit) {
            char c = line.charAt(index);
            if (quote != 0) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == quote) quote = 0;
                index++;
                continue;
            }
            if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '[') {
                square++;
            } else if (c == ']') {
                if (square == 0 && curly == 0 && paren == 0) break;
                if (square > 0) square--;
            } else if (c == '{') {
                curly++;
            } else if (c == '}') {
                if (curly > 0) curly--;
            } else if (c == '(') {
                paren++;
            } else if (c == ')') {
                if (paren > 0) paren--;
            } else if (c == ',' && square == 0 && curly == 0 && paren == 0) {
                break;
            }
            index++;
        }
        return index;
    }

    /** 选择器 scores={objective=range,...}：记分项亮天蓝，整数范围为桃色。 */
    private static void highlightScoresSelectorValue(String line, int[] styles, int start, int end) {
        Arrays.fill(styles, start, end, PLAIN);
        if (start >= end || line.charAt(start) != '{' || line.charAt(end - 1) != '}') return;
        int index = start + 1;
        int limit = end - 1;
        while (index < limit) {
            while (index < limit && (Character.isWhitespace(line.charAt(index))
                    || line.charAt(index) == ',')) {
                index++;
            }
            int objectiveStart = index;
            while (index < limit && line.charAt(index) != '='
                    && line.charAt(index) != ',' && !Character.isWhitespace(line.charAt(index))) {
                index++;
            }
            int objectiveEnd = index;
            index = skipSpaces(line, index);
            if (objectiveEnd == objectiveStart || index >= limit || line.charAt(index) != '=') {
                while (index < limit && line.charAt(index) != ',') index++;
                continue;
            }
            Arrays.fill(styles, objectiveStart, objectiveEnd, OBJECTIVE);
            int rangeStart = skipSpaces(line, index + 1);
            int rangeEnd = rangeStart;
            while (rangeEnd < limit && line.charAt(rangeEnd) != ',') rangeEnd++;
            int trimmedEnd = rangeEnd;
            while (trimmedEnd > rangeStart
                    && Character.isWhitespace(line.charAt(trimmedEnd - 1))) {
                trimmedEnd--;
            }
            if (trimmedEnd > rangeStart) {
                String range = line.substring(rangeStart, trimmedEnd);
                if (RANGE_PATTERN.matcher(range).matches()
                        || NUMBER_PATTERN.matcher(range).matches()) {
                    Arrays.fill(styles, rangeStart, trimmedEnd, NUMBER);
                }
            }
            index = rangeEnd;
        }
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
