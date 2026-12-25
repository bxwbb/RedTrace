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

    /** rgb/bgRgb 为 null 表示终端默认颜色；布尔字段是 Java 版 §k–§o 对应的样式。 */
    public record Style(Integer rgb, Integer bgRgb, boolean bold, boolean italic, boolean underlined,
                        boolean strikethrough, boolean obfuscated) {
        public static final Style DEFAULT = new Style(null, null, false, false, false, false, false);

        public Style(Integer rgb, boolean bold, boolean italic, boolean underlined,
                     boolean strikethrough, boolean obfuscated) {
            this(rgb, null, bold, italic, underlined, strikethrough, obfuscated);
        }

        public boolean isDefault() {
            return this.equals(DEFAULT);
        }

        public String ansiSequence() {
            if (isDefault()) return "\u001b[0m";
            StringBuilder sgr = new StringBuilder("\u001b[0");
            if (rgb != null) sgr.append(";38;2;").append((rgb >> 16) & 0xFF)
                    .append(';').append((rgb >> 8) & 0xFF).append(';').append(rgb & 0xFF);
            if (bgRgb != null) sgr.append(";48;2;").append((bgRgb >> 16) & 0xFF)
                    .append(';').append((bgRgb >> 8) & 0xFF).append(';').append(bgRgb & 0xFF);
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
        return fromLegacy(raw, Style.DEFAULT);
    }

    /** 以 initial 作为初始样式解析传统格式码；JSON 组件的样式可通过它作为基础样式继承。 */
    public static FormattedText fromLegacy(String raw, Style initial) {
        if (raw == null || raw.isEmpty()) return plain("");
        StringBuilder text = new StringBuilder(raw.length());
        List<StyleSpan> spans = new ArrayList<>();
        Style current = initial == null ? Style.DEFAULT : initial;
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
        // Java 版颜色码会清除此前生效的粗体/斜体等格式；需要同时带格式时先写颜色码，例如 §a§l。
        return new Style(rgb, current.bgRgb(), false, false, false, false, false);
    }

    private static Style with(Style source, Integer rgb, boolean bold, boolean italic,
                              boolean underlined, boolean strikethrough, boolean obfuscated) {
        return new Style(rgb, source.bgRgb(), bold, italic, underlined, strikethrough, obfuscated);
    }

    /** 给整行（含默认前景色的字符）铺上背景色，同时保留原有前景色和字体样式。 */
    public FormattedText withBackground(Integer backgroundRgb) {
        if (backgroundRgb == null || plain.isEmpty()) return this;
        List<StyleSpan> backgrounds = new ArrayList<>();
        int start = 0;
        while (start < plain.length()) {
            Style previous = styleAt(start);
            int end = start + 1;
            while (end < plain.length() && styleAt(end).equals(previous)) end++;
            Style styled = new Style(previous.rgb(), backgroundRgb, previous.bold(), previous.italic(),
                    previous.underlined(), previous.strikethrough(), previous.obfuscated());
            backgrounds.add(new StyleSpan(start, end, styled));
            start = end;
        }
        return new FormattedText(plain, backgrounds);
    }

    /** 在输出前加信息级日志时间戳“[时:分:秒#刻] ”，后接一个空格。 */
    public FormattedText withTimestamp(SimulationTimestamp timestamp) {
        return withTimestamp(timestamp, SimulationOutputLevel.INFO);
    }

    /** 在输出前加日志式时间戳“[时:分:秒#刻] ”，背景色和文字色由级别决定。 */
    public FormattedText withTimestamp(SimulationTimestamp timestamp, SimulationOutputLevel level) {
        SimulationOutputLevel effective = level == null ? SimulationOutputLevel.INFO : level;
        FormattedText.Style stampStyle = new FormattedText.Style(
                effective.foregroundColor(), effective.backgroundColor(), true, false, false, false, false);
        return FormattedText.fromLegacy("[" + timestamp + "]", stampStyle)
                .concat(FormattedText.plain(" "))
                .concat(this);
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

    public FormattedText concat(FormattedText other) {
        if (other == null || other.plain().isEmpty()) return this;
        if (plain.isEmpty()) return other;
        List<StyleSpan> combined = new ArrayList<>(spans.size() + other.spans().size());
        combined.addAll(spans);
        for (StyleSpan span : other.spans()) {
            combined.add(new StyleSpan(span.start() + plain.length(), span.end() + plain.length(), span.style()));
        }
        return new FormattedText(plain + other.plain(), combined);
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
