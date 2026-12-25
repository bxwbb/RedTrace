package io.github.bxwbb.simulate;

import java.util.ArrayList;
import java.util.List;

/**
 * 带 Java 版 Minecraft 传统格式化代码样式的可见文本。
 * plain 不含 § 代码；spans 使用 UTF-16 下标描述非默认样式区间。
 */
public record FormattedText(String plain, List<StyleSpan> spans) {
    private static final int[] LEGACY_COLORS = {
            0x000000, 0x0000AA, 0x00AA00, 0x00AAAA,
            0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF,
            0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF};

    public FormattedText {
        plain = plain == null ? "" : plain;
        spans = spans == null ? List.of() : List.copyOf(spans);
    }

    public record StyleSpan(int start, int end, Style style) {
        public StyleSpan {
            if (start < 0 || end < start) throw new IllegalArgumentException("无效的样式区间");
            style = style == null ? Style.DEFAULT : style;
        }
    }

    /** rgb 为 null 表示终端默认前景色；布尔字段是 Java 版 §k–§o 对应的样式。 */
    public record Style(Integer rgb, boolean bold, boolean italic, boolean underlined,
                        boolean strikethrough, boolean obfuscated) {
        public static final Style DEFAULT = new Style(null, false, false, false, false, false);

        public boolean isDefault() {
            return this.equals(DEFAULT);
        }

        public String ansiSequence() {
            if (isDefault()) return "\u001b[0m";
            StringBuilder sgr = new StringBuilder("\u001b[0");
            if (rgb != null) sgr.append(";38;2;").append((rgb >> 16) & 0xFF)
                    .append(';').append((rgb >> 8) & 0xFF).append(';').append(rgb & 0xFF);
            if (bold) sgr.append(";1");
            if (italic) sgr.append(";3");
            if (underlined) sgr.append(";4");
            if (obfuscated) sgr.append(";5");
            if (strikethrough) sgr.append(";9");
            return sgr.append('m').toString();
        }
    }

    public static FormattedText plain(String text) {
        return new FormattedText(text == null ? "" : text, List.of());
    }

    /** 解析 Java 版传统格式码：§0–§9/§a–§f、§k–§o、§r，以及 §x 六位 RGB 序列。 */
    public static FormattedText fromLegacy(String raw) {
        if (raw == null || raw.isEmpty()) return plain("");
        StringBuilder text = new StringBuilder(raw.length());
        List<StyleSpan> spans = new ArrayList<>();
        Style current = Style.DEFAULT;
        int runStart = 0;
        int i = 0;
        while (i < raw.length()) {
            char c = raw.charAt(i);
            if (c != '§' || i + 1 >= raw.length()) {
                text.append(c);
                i++;
                continue;
            }
            char code = Character.toLowerCase(raw.charAt(i + 1));
            Style next = current;
            int consumed = 2;
            if (code >= '0' && code <= '9') {
                next = color(current, LEGACY_COLORS[code - '0']);
            } else if (code >= 'a' && code <= 'f') {
                next = color(current, LEGACY_COLORS[code - 'a' + 10]);
            } else if (code == 'k' || code == 'l' || code == 'm' || code == 'n' || code == 'o') {
                next = switch (code) {
                    case 'k' -> with(current, current.rgb(), current.bold(), current.italic(),
                            current.underlined(), current.strikethrough(), true);
                    case 'l' -> with(current, current.rgb(), true, current.italic(),
                            current.underlined(), current.strikethrough(), current.obfuscated());
                    case 'm' -> with(current, current.rgb(), current.bold(), current.italic(),
                            current.underlined(), true, current.obfuscated());
                    case 'n' -> with(current, current.rgb(), current.bold(), current.italic(),
                            true, current.strikethrough(), current.obfuscated());
                    default -> with(current, current.rgb(), current.bold(), true,
                            current.underlined(), current.strikethrough(), current.obfuscated());
                };
            } else if (code == 'r') {
                next = Style.DEFAULT;
            } else if (code == 'x') {
                int rgb = 0;
                int cursor = i + 2;
                boolean valid = true;
                for (int digit = 0; digit < 6; digit++) {
                    if (cursor + 1 >= raw.length() || raw.charAt(cursor) != '§'
                            || Character.digit(raw.charAt(cursor + 1), 16) < 0) {
                        valid = false;
                        break;
                    }
                    rgb = (rgb << 4) | Character.digit(raw.charAt(cursor + 1), 16);
                    cursor += 2;
                }
                if (!valid) {
                    text.append('§');
                    i++;
                    continue;
                }
                next = color(current, rgb);
                consumed = cursor - i;
            } else {
                // Java 版没有这个格式码：保留原字符，不把它当作基岩版扩展解释。
                text.append('§');
                i++;
                continue;
            }
            if (!current.isDefault() && text.length() > runStart) {
                spans.add(new StyleSpan(runStart, text.length(), current));
            }
            current = next;
            runStart = text.length();
            i += consumed;
        }
        if (!current.isDefault() && text.length() > runStart) {
            spans.add(new StyleSpan(runStart, text.length(), current));
        }
        return new FormattedText(text.toString(), spans);
    }

    private static Style color(Style current, int rgb) {
        // Java 版颜色码只改颜色，不会清除已有的粗体/斜体等格式；只有 §r 才重置全部格式。
        return new Style(rgb, current.bold(), current.italic(), current.underlined(),
                current.strikethrough(), current.obfuscated());
    }

    private static Style with(Style source, Integer rgb, boolean bold, boolean italic,
                              boolean underlined, boolean strikethrough, boolean obfuscated) {
        return new Style(rgb, bold, italic, underlined, strikethrough, obfuscated);
    }

    public Style styleAt(int offset) {
        for (StyleSpan span : spans) {
            if (offset >= span.start() && offset < span.end()) return span.style();
        }
        return Style.DEFAULT;
    }

    public FormattedText prefix(String prefix) {
        if (prefix == null || prefix.isEmpty()) return this;
        List<StyleSpan> shifted = new ArrayList<>(spans.size());
        for (StyleSpan span : spans) {
            shifted.add(new StyleSpan(span.start() + prefix.length(), span.end() + prefix.length(), span.style()));
        }
        return new FormattedText(prefix + plain, shifted);
    }

    public FormattedText substring(int start, int end) {
        int from = Math.max(0, Math.min(start, plain.length()));
        int to = Math.max(from, Math.min(end, plain.length()));
        List<StyleSpan> sliced = new ArrayList<>();
        for (StyleSpan span : spans) {
            int a = Math.max(from, span.start());
            int b = Math.min(to, span.end());
            if (a < b) sliced.add(new StyleSpan(a - from, b - from, span.style()));
        }
        return new FormattedText(plain.substring(from, to), sliced);
    }

    /** 批量 CLI 使用的 ANSI 表示；没有格式码时原样返回可见文本。 */
    public String toAnsi() {
        if (spans.isEmpty()) return plain;
        StringBuilder out = new StringBuilder(plain.length() + spans.size() * 24);
        Style active = Style.DEFAULT;
        for (int i = 0; i < plain.length(); i++) {
            Style style = styleAt(i);
            if (!style.equals(active)) {
                out.append(style.ansiSequence());
                active = style;
            }
            out.append(plain.charAt(i));
        }
        if (!active.isDefault()) out.append(Style.DEFAULT.ansiSequence());
        return out.toString();
    }
}
