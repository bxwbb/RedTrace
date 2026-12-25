package io.github.bxwbb.editor;

import java.util.Objects;

/**
 * Emacs 意义上的 window（窗口/窗格）：它是缓冲区的视口，不是操作系统窗口。
 *
 * <p>每个窗口独立保存光标、目标列、垂直滚动和水平滚动位置，但可以与其他窗口共享同一个
 * {@link EditorBuffer}。修改共享缓冲区的内容会在所有显示它的窗口中立刻可见。</p>
 */
public final class EditorWindow {

    EditorBuffer buffer;
    int lineIndex;
    int charOffset;
    int topLine;
    int leftColumn;
    int goalColumn = -1;

    /** 渲染时分配的内容区域大小；不包含本窗口的 mode line。 */
    int viewportRows = 1;
    int viewportColumns = 80;

    EditorWindow(EditorBuffer buffer) {
        this.buffer = Objects.requireNonNull(buffer, "buffer");
        this.lineIndex = buffer.initialCursorLine();
    }

    /** 拆出新窗口时，新窗口沿用同一个缓冲区、光标和滚动位置。 */
    EditorWindow copyForSplit() {
        EditorWindow copy = new EditorWindow(buffer);
        copy.lineIndex = lineIndex;
        copy.charOffset = charOffset;
        copy.topLine = topLine;
        copy.leftColumn = leftColumn;
        copy.goalColumn = goalColumn;
        return copy;
    }

    public EditorBuffer buffer() {
        return buffer;
    }

    public int lineIndex() {
        return lineIndex;
    }

    public int charOffset() {
        return charOffset;
    }

    public int topLine() {
        return topLine;
    }

    public int leftColumn() {
        return leftColumn;
    }

    public int viewportRows() {
        return viewportRows;
    }

    /** 可显示文本的列数，不包含 .mcfunction 的断点栏。 */
    public int viewportColumns() {
        return viewportColumns;
    }
}
