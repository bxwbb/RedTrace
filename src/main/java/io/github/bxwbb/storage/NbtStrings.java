package io.github.bxwbb.storage;

/** SNBT 字符串的转义与反转义工具。 */
public final class NbtStrings {

    private NbtStrings() {
    }

    public static String quote(String value) {
        StringBuilder builder = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> builder.append("\\\\");
                case '"' -> builder.append("\\\"");
                case '\n' -> builder.append("\\n");
                case '\r' -> builder.append("\\r");
                case '\t' -> builder.append("\\t");
                case '\b' -> builder.append("\\b");
                case '\f' -> builder.append("\\f");
                default -> {
                    if (c < 0x20) {
                        builder.append(String.format("\\u%04x", (int) c));
                    } else {
                        builder.append(c);
                    }
                }
            }
        }
        return builder.append('"').toString();
    }

    /** 转发义后的字面量；引号可以是单引号或双引号。 */
    public static String unquote(String literal) {
        if (literal.length() < 2) {
            throw new IllegalArgumentException("字符串缺少引号");
        }
        char quote = literal.charAt(0);
        if ((quote != '"' && quote != '\'') || literal.charAt(literal.length() - 1) != quote) {
            throw new IllegalArgumentException("字符串引号不匹配");
        }
        StringBuilder builder = new StringBuilder(literal.length() - 2);
        for (int i = 1; i < literal.length() - 1; i++) {
            char c = literal.charAt(i);
            if (c != '\\') {
                builder.append(c);
                continue;
            }
            if (++i >= literal.length() - 1) {
                throw new IllegalArgumentException("字符串以未完成的转义符结尾");
            }
            char escaped = literal.charAt(i);
            switch (escaped) {
                case '\\' -> builder.append('\\');
                case '"' -> builder.append('"');
                case '\'' -> builder.append('\'');
                case 'n' -> builder.append('\n');
                case 'r' -> builder.append('\r');
                case 't' -> builder.append('\t');
                case 'b' -> builder.append('\b');
                case 'f' -> builder.append('\f');
                case 'u' -> {
                    if (i + 4 >= literal.length() - 1) {
                        throw new IllegalArgumentException("\\u 后面需要四位十六进制数");
                    }
                    String hex = literal.substring(i + 1, i + 5);
                    try {
                        builder.append((char) Integer.parseInt(hex, 16));
                    } catch (NumberFormatException exception) {
                        throw new IllegalArgumentException("无效的 Unicode 转义 \\u" + hex);
                    }
                    i += 4;
                }
                default -> throw new IllegalArgumentException("不支持的转义序列 \\" + escaped);
            }
        }
        return builder.toString();
    }

    /** 能直接作为 SNBT 未加引号单词或键名的字符串。 */
    public static boolean canBeBare(String value) {
        if (value.isEmpty() || value.equals("true") || value.equals("false")) {
            return false;
        }
        char first = value.charAt(0);
        if (!(first == '_' || isAsciiLetter(first))) {
            return false;
        }
        for (int i = 1; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!(c == '_' || c == '+' || c == '-' || isAsciiLetter(c)
                    || (c >= '0' && c <= '9'))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAsciiLetter(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }
}
