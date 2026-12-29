package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.parser.Diagnostic;
import io.github.bxwbb.parser.FunctionParseException;
import io.github.bxwbb.parser.FunctionParser;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 把解析器与模拟器错误转换为悬浮卡片所需的友好诊断。 */
final class CommandDiagnostics {

    /** RedTrace 当前真正实现的顶层命令；用于拼写建议和“当前支持”提示。 */
    static final List<String> SUPPORTED_COMMANDS = List.of(
            "compute", "data", "effect", "execute", "function", "gamerule", "kill", "random",
            "return", "say", "scoreboard", "summon", "tag", "team", "tellraw", "title");

    /**
     * 原版命令名，仅用于区分“拼写错误”与“当前版本的语法暂不支持”。
     * 不参与执行，也不代表 RedTrace 实现了这些命令。
     */
    private static final Set<String> KNOWN_MINECRAFT_COMMANDS = Set.of(
            "advancement", "attribute", "ban", "ban-ip", "banlist", "bossbar", "clear", "clone",
            "damage", "data", "debug", "defaultgamemode", "deop", "dialog", "difficulty", "effect",
            "enchant", "execute", "experience", "fill", "fillbiome", "forceload", "function",
            "gamemode", "gamerule", "give", "help", "item", "jfr", "kick", "kill", "list", "locate",
            "loot", "me", "msg", "op", "pardon", "pardon-ip", "particle", "perf", "place",
            "playsound", "publish", "raid", "random", "recipe", "reload", "return", "ride", "rotate",
            "save-all", "save-off", "save-on", "say", "schedule", "scoreboard", "seed", "setblock",
            "setidletimeout", "setworldspawn", "spawnpoint", "spectate", "spreadplayers", "stop",
            "summon", "tag", "team", "teammsg", "teleport", "tell", "tellraw", "tick", "time",
            "title", "tm", "tp", "transfer", "trigger", "w", "waypoint", "weather", "whitelist",
            "worldborder", "xp");

    private static final Pattern MISMATCHED_INPUT =
            Pattern.compile("mismatched input '(.+?)' expecting");
    private static final Pattern EXTRANEOUS_INPUT =
            Pattern.compile("extraneous input '(.+?)' expecting");
    private static final Pattern NO_VIABLE_ALTERNATIVE =
            Pattern.compile("no viable alternative at input '(.+?)'");
    private static final Pattern MISSING_TOKEN =
            Pattern.compile("missing '(.+?)' at");
    private static final Pattern TOKEN_RECOGNITION_ERROR =
            Pattern.compile("token recognition error at: '(.+?)'");

    private CommandDiagnostics() {
    }

    /** 对当前缓冲区做严格解析；即使启用“跳过无法解析行”，也收集其中的错误用于卡片。 */
    static List<EditorDiagnostic> parse(EditorBuffer buffer) {
        if (!buffer.isMcFunction()) {
            return List.of();
        }
        String sourceName = buffer.path().map(Path::toString).orElse(buffer.displayName());
        List<Diagnostic> parserDiagnostics;
        try {
            FunctionParser.parse(sourceName, buffer.content(), false);
            return List.of();
        } catch (FunctionParseException exception) {
            parserDiagnostics = exception.getDiagnostics();
        }
        List<EditorDiagnostic> result = new ArrayList<>(parserDiagnostics.size());
        for (Diagnostic diagnostic : parserDiagnostics) {
            int line = Math.max(1, Math.min(diagnostic.line(), buffer.lineCount()));
            String sourceLine = buffer.line(line - 1);
            result.add(parseDiagnostic(sourceLine, line, diagnostic));
        }
        return List.copyOf(result);
    }

    static EditorDiagnostic parseDiagnostic(String sourceLine, int line, Diagnostic diagnostic) {
        String raw = diagnostic.message() == null ? "" : diagnostic.message();
        int column = Math.max(1, diagnostic.column());
        String mismatched = tokenAfter(MISMATCHED_INPUT, raw);
        String extraneous = tokenAfter(EXTRANEOUS_INPUT, raw);
        String noViable = tokenAfter(NO_VIABLE_ALTERNATIVE, raw);
        String missing = tokenAfter(MISSING_TOKEN, raw);
        String badCharacter = tokenAfter(TOKEN_RECOGNITION_ERROR, raw);

        String offending = mismatched != null ? mismatched
                : extraneous != null ? extraneous
                : noViable != null ? noViable : null;

        if (offending != null && !offending.equals("<EOF>")
                && offending.matches("[A-Za-z0-9_.:/-]+")
                && isCommandPosition(sourceLine, column)) {
            String lower = offending.toLowerCase(Locale.ROOT);
            if (!SUPPORTED_COMMANDS.contains(lower)) {
                if (KNOWN_MINECRAFT_COMMANDS.contains(lower)) {
                    return new EditorDiagnostic(EditorDiagnostic.Kind.UNSUPPORTED, line, column,
                            sourceLine,
                            EditorLocalization.t("RedTrace does not support the command \"%s\" yet", offending),
                            null, supportedCommandsHint());
                }
                if (mismatched != null || extraneous != null || noViable != null) {
                    String closest = closestSupported(lower);
                    String suggestion = closest == null
                            ? null : EditorLocalization.t("Did you mean \"%s\"?", closest);
                    String hint = closest == null
                            ? EditorLocalization.t(
                            "Check the spelling, or RedTrace may not support this command yet.")
                            : null;
                    return new EditorDiagnostic(EditorDiagnostic.Kind.PARSE_ERROR, line, column,
                            sourceLine, EditorLocalization.t("Unknown command \"%s\"", offending),
                            suggestion, hint);
                }
            }
        }

        String message;
        String hint = EditorLocalization.t("Check the syntax and argument order on this line.");
        if (offending != null && offending.equals("<EOF>")) {
            message = EditorLocalization.t("Command is incomplete.");
        } else if (missing != null) {
            message = EditorLocalization.t("Command is missing a required part: %s", missing);
        } else if (badCharacter != null) {
            message = EditorLocalization.t("Unrecognized character: %s", badCharacter);
        } else if (mismatched != null || extraneous != null) {
            message = EditorLocalization.t("Unexpected \"%s\" here.", offending);
        } else if (noViable != null) {
            message = EditorLocalization.t("This line cannot be parsed near \"%s\".", noViable);
        } else {
            message = EditorLocalization.t("This line cannot be parsed: %s", raw);
            hint = null;
        }
        return new EditorDiagnostic(EditorDiagnostic.Kind.PARSE_ERROR, line, column,
                sourceLine, message, null, hint);
    }

    /** 模拟阶段产生的错误；column 只尝试从“不支持…”错误文本中提取，提取不到时不在卡片里伪造列号。 */
    static EditorDiagnostic runtime(String sourceLine, int line, String error) {
        String text = error == null || error.isBlank()
                ? EditorLocalization.t("Command execution failed") : error;
        boolean unsupported = isUnsupportedMessage(text);
        EditorDiagnostic.Kind kind = unsupported
                ? EditorDiagnostic.Kind.UNSUPPORTED : EditorDiagnostic.Kind.RUNTIME_ERROR;
        int column = unsupported ? runtimeColumn(sourceLine, text) : 0;
        String hint = unsupported
                ? EditorLocalization.t("This command or syntax is not implemented in RedTrace yet.") : null;
        return new EditorDiagnostic(kind, line, column, sourceLine, text, null, hint);
    }

    static boolean isUnsupportedMessage(String message) {
        String lower = message.toLowerCase(Locale.ROOT);
        return message.contains("不支持") || message.contains("尚未实现")
                || message.contains("尚未支持") || lower.contains("not supported")
                || lower.contains("unsupported");
    }

    private static int runtimeColumn(String sourceLine, String message) {
        int separator = Math.max(message.lastIndexOf('：'), message.lastIndexOf(':'));
        if (separator < 0 || separator + 1 >= message.length()) {
            return 0;
        }
        String token = message.substring(separator + 1).strip();
        if (token.isEmpty() || token.length() > 120) {
            return 0;
        }
        int index = sourceLine.indexOf(token);
        if (index < 0) {
            return 0;
        }
        return sourceLine.codePointCount(0, index) + 1;
    }

    private static boolean isCommandPosition(String sourceLine, int column) {
        int index = charIndexAtColumn(sourceLine, column);
        while (index > 0 && Character.isWhitespace(sourceLine.charAt(index - 1))) {
            index--;
        }
        if (index == 0) {
            return true;
        }
        int end = index;
        while (index > 0 && !Character.isWhitespace(sourceLine.charAt(index - 1))) {
            index--;
        }
        return sourceLine.substring(index, end).equals("run");
    }

    private static int charIndexAtColumn(String text, int column) {
        int target = Math.max(0, column - 1);
        int index = 0;
        int seen = 0;
        while (index < text.length() && seen < target) {
            index += Character.charCount(text.codePointAt(index));
            seen++;
        }
        return index;
    }

    private static String supportedCommandsHint() {
        return EditorLocalization.t("Current version supports: %s",
                String.join(", ", SUPPORTED_COMMANDS));
    }

    private static String tokenAfter(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    /** 只在足够接近时建议一个已实现的命令；过远的候选只会制造误导。 */
    private static String closestSupported(String command) {
        String best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (String candidate : SUPPORTED_COMMANDS) {
            int distance = editDistance(command, candidate);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        int limit = command.length() <= 4 ? 1 : command.length() <= 7 ? 2 : 3;
        return bestDistance <= limit ? best : null;
    }

    private static int editDistance(String left, String right) {
        int[] previous = new int[right.length() + 1];
        int[] current = new int[right.length() + 1];
        for (int j = 0; j <= right.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= left.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= right.length(); j++) {
                int substitution = previous[j - 1]
                        + (left.charAt(i - 1) == right.charAt(j - 1) ? 0 : 1);
                current[j] = Math.min(Math.min(previous[j] + 1, current[j - 1] + 1), substitution);
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[right.length()];
    }
}
