package io.github.bxwbb.editor;

import io.github.bxwbb.simulate.FormattedText;

import org.jline.utils.WCWidth;

import java.util.ArrayList;
import java.util.List;

/** 终端显示宽度、制表符展开、控制字符可视化和按列切片。 */
final class DisplayWidth {

    static final int TAB_WIDTH = 8;

    private DisplayWidth() {
    }

    record Glyph(String text, int width, int sourceOffset) {
    }

    static int columnAt(String line, int offset) {
        int column = 0;
        int index = 0;
        while (index < offset && index < line.length()) {
            int codePoint = line.codePointAt(index);
            if (codePoint == '\t') {
                column += TAB_WIDTH - column % TAB_WIDTH;
            } else if (codePoint < 32 || codePoint == 127) {
                column += 2;
            } else {
                int width = WCWidth.wcwidth(codePoint);
                if (width > 0) {
                    column += width;
                }
            }
            index += Character.charCount(codePoint);
        }
        return column;
    }

    static int cursorWidthAt(String line, int offset) {
        if (offset < 0 || offset >= line.length()) {
            return 1;
        }
        int codePoint = line.codePointAt(offset);
        if (codePoint == '\t') {
            return 1;
        }
        if (codePoint < 32 || codePoint == 127) {
            return 2;
        }
        int width = WCWidth.wcwidth(codePoint);
        return Math.max(1, width);
    }

    /** 给定目标显示列，返回不超过它的最右字符边界；适合上下移动时保持列位置。 */
    static int offsetAtVisualColumn(String line, int targetColumn) {
        int best = 0;
        int remaining = Math.max(0, targetColumn);
        int column = 0;
        int index = 0;
        while (index < line.length()) {
            int codePoint = line.codePointAt(index);
            int width;
            if (codePoint == '\t') {
                width = TAB_WIDTH - column % TAB_WIDTH;
            } else if (codePoint < 32 || codePoint == 127) {
                width = 2;
            } else {
                width = Math.max(0, WCWidth.wcwidth(codePoint));
            }
            if (width > remaining) {
                break;
            }
            column += width;
            remaining -= width;
            index += Character.charCount(codePoint);
            best = index;
        }
        return best;
    }

    static List<Glyph> layout(String line) {
        List<Glyph> glyphs = new ArrayList<>();
        int column = 0;
        int index = 0;
        while (index < line.length()) {
            int codePoint = line.codePointAt(index);
            int charCount = Character.charCount(codePoint);
            if (codePoint == '\t') {
                int spaces = TAB_WIDTH - column % TAB_WIDTH;
                for (int i = 0; i < spaces; i++) {
                    glyphs.add(new Glyph(" ", 1, index));
                }
                column += spaces;
            } else if (codePoint < 32 || codePoint == 127) {
                String text = controlText(codePoint);
                glyphs.add(new Glyph(text, 2, index));
                column += 2;
            } else {
                int width = WCWidth.wcwidth(codePoint);
                String text = new String(Character.toChars(codePoint));
                if (width < 0) {
                    text = "?";
                    width = 1;
                }
                if (width == 0 && !glyphs.isEmpty()) {
                    Glyph previous = glyphs.removeLast();
                    glyphs.add(new Glyph(previous.text() + text, previous.width(), previous.sourceOffset()));
                } else {
                    glyphs.add(new Glyph(text, Math.max(1, width), index));
                    column += Math.max(1, width);
                }
            }
            index += charCount;
        }
        return glyphs;
    }

    /** 从 line 的第 leftColumn 个显示格开始，取不超过 width 个显示格并补空格到恰好 width 格。 */
    static String renderRange(String line, int leftColumn, int width) {
        return renderRange(line, leftColumn, width, null);
    }

    /**
     * 同 {@link #renderRange(String, int, int)}，但可带逐字符样式。styles 的下标对应源字符串
     * 的 UTF-16 偏移；样式只影响输出中的 ANSI SGR，不改变显示宽度或补齐的空格数量。
     */
    static String renderRange(String line, int leftColumn, int width, int[] styles) {
        StringBuilder out = new StringBuilder(width);
        int used = 0;
        int column = 0;
        int activeStyle = McFunctionHighlighter.PLAIN;
        for (Glyph glyph : layout(line)) {
            if (column + glyph.width() <= leftColumn) {
                column += glyph.width();
                continue;
            }
            if (column < leftColumn) {
                int remaining = glyph.width() - (leftColumn - column);
                int take = Math.min(remaining, width - used);
                if (take > 0 && activeStyle != McFunctionHighlighter.PLAIN) {
                    out.append(ansiStyle(McFunctionHighlighter.PLAIN));
                    activeStyle = McFunctionHighlighter.PLAIN;
                }
                out.append(" ".repeat(Math.max(0, take)));
                used += Math.max(0, take);
                column += glyph.width();
                continue;
            }
            if (column >= leftColumn + width || used + glyph.width() > width) {
                break;
            }
            int style = styleAt(styles, glyph.sourceOffset());
            if (style != activeStyle) {
                out.append(ansiStyle(style));
                activeStyle = style;
            }
            out.append(glyph.text());
            used += glyph.width();
            column += glyph.width();
        }
        if (used < width) {
            if (activeStyle != McFunctionHighlighter.PLAIN) {
                out.append(ansiStyle(McFunctionHighlighter.PLAIN));
                activeStyle = McFunctionHighlighter.PLAIN;
            }
            out.append(" ".repeat(width - used));
        }
        if (activeStyle != McFunctionHighlighter.PLAIN) {
            out.append(ansiStyle(McFunctionHighlighter.PLAIN));
        }
        return out.toString();
    }

    private static int styleAt(int[] styles, int sourceOffset) {
        if (styles == null || sourceOffset < 0 || sourceOffset >= styles.length) {
            return McFunctionHighlighter.PLAIN;
        }
        return styles[sourceOffset];
    }

    private static String ansiStyle(int style) {
        if (style == McFunctionHighlighter.PLAIN) {
            return "\u001b[0m";
        }
        String code = switch (style) {
            // Catppuccin Mocha 风格的柔和配色（24-bit SGR，由 JLine 按终端能力降级）。
            case McFunctionHighlighter.COMMAND -> "\u001b[1;38;2;137;180;250m"; // 柔和蓝 #89B4FA
            case McFunctionHighlighter.KEYWORD -> "\u001b[38;2;203;166;247m";   // 淡紫 #CBA6F7
            case McFunctionHighlighter.STRING -> "\u001b[38;2;166;227;161m";    // 柔和绿 #A6E3A1
            case McFunctionHighlighter.NUMBER -> "\u001b[38;2;250;179;135m";    // 桃色 #FAB387
            case McFunctionHighlighter.COMMENT -> "\u001b[38;2;127;132;156m";   // 灰紫 #7F849C
            // 宏符号反色：淡黄背景、黑色文字。
            case McFunctionHighlighter.MACRO -> "\u001b[30;48;2;249;226;175m";
            case McFunctionHighlighter.FUNCTION_NAME -> "\u001b[1;4;38;2;116;199;236m"; // 亮青 #74C7EC + 下划线
            case McFunctionHighlighter.SELECTOR -> "\u001b[38;2;148;226;213m"; // 青绿 #94E2D5
            case McFunctionHighlighter.OBJECTIVE -> "\u001b[1;38;2;137;220;235m"; // 亮天蓝 #89DCEB
            case McFunctionHighlighter.CRITERIA -> "\u001b[38;2;250;179;135m";    // 桃色 #FAB387
            case McFunctionHighlighter.GAME_RULE -> "\u001b[1;38;2;137;220;235m"; // 亮天蓝 #89DCEB
            case McFunctionHighlighter.TAG_NAME -> "\u001b[1;38;2;137;220;235m"; // 亮天蓝 #89DCEB
            case McFunctionHighlighter.BLOCK_ID -> "\u001b[38;2;148;226;213m"; // 青绿 #94E2D5
            case McFunctionHighlighter.BLOCK_STATE -> "\u001b[1;38;2;137;220;235m"; // 亮天蓝 #89DCEB
            case McFunctionHighlighter.ENTITY_ID -> "\u001b[38;2;245;194;231m"; // 粉色 #F5C2E7
            case McFunctionHighlighter.SELECTOR_KEY -> "\u001b[38;2;203;166;247m"; // 淡紫 #CBA6F7
            case McFunctionHighlighter.SELECTOR_VALUE -> "\u001b[38;2;166;227;161m"; // 柔和绿 #A6E3A1
            default -> "";
        };
        return "\u001b[0m" + code;
    }

    /** 渲染带 Java 格式码样式的只读报告行，按显示宽度截断或补齐。 */
    static String renderFormatted(FormattedText line, int width) {
        if (width <= 0) return "";
        if (line.spans().isEmpty()) return renderRange(line.plain(), 0, width);
        StringBuilder out = new StringBuilder(width);
        FormattedText.Style active = FormattedText.Style.DEFAULT;
        int used = 0;
        for (Glyph glyph : layout(line.plain())) {
            if (used + glyph.width() > width) break;
            FormattedText.Style style = line.styleAt(glyph.sourceOffset());
            if (!style.equals(active)) {
                out.append(style.ansiSequence());
                active = style;
            }
            out.append(glyph.text());
            used += glyph.width();
        }
        if (!active.isDefault()) out.append(FormattedText.Style.DEFAULT.ansiSequence());
        if (used < width) out.append(" ".repeat(width - used));
        return out.toString();
    }

    /** 不带 ANSI 的纯文本，按显示宽度截断或补空格到 width。 */
    static String fitWidth(String line, int width) {
        if (width <= 0) {
            return "";
        }
        return renderRange(sanitizeSingleLine(line), 0, width);
    }

    static int widthOf(String text) {
        return columnAt(text, text.length());
    }

    static String sanitizeSingleLine(String text) {
        return text == null ? "" : text.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ');
    }

    private static String controlText(int codePoint) {
        if (codePoint == 127) {
            return "^?";
        }
        if (codePoint < 32) {
            return "^" + (char) (codePoint + '@');
        }
        return "^?";
    }
}
