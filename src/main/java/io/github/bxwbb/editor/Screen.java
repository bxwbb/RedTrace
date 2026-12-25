package io.github.bxwbb.editor;

import org.jline.utils.AttributedString;

import java.util.List;

/** 一帧要交给终端渲染的屏幕内容。行字符串可能带 ANSI SGR 序列。 */
public record Screen(List<String> lines, int cursorRow, int cursorColumn) {

    public Screen {
        lines = List.copyOf(lines);
    }

    /** 去掉样式后的纯文本行，便于测试和调试。 */
    public String plainLine(int row) {
        return AttributedString.stripAnsi(lines.get(row));
    }

    /** JLine Display.update 使用的光标绝对位置：每个逻辑行槽宽为 columns + 1。 */
    public int jlineCursorPosition(int columns) {
        return cursorRow * (columns + 1) + cursorColumn;
    }
}
