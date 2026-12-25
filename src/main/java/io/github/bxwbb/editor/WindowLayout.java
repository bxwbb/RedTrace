package io.github.bxwbb.editor;

import java.util.ArrayList;
import java.util.List;

/** 不可变的窗口布局树：叶子是窗口，内部节点是带比例的水平/垂直分割。 */
final class WindowLayout {

    /** 拆分后的一个窗口至少要留下的列数，避免侧边窗口窄到无法显示模式徽标。 */
    static final int MINIMUM_WINDOW_COLUMNS = 12;
    /** 相邻窗口之间制表符分隔线的宽度/高度。 */
    static final int SEPARATOR_SIZE = 1;

    enum Orientation {
        /** 上下堆叠（Emacs 的 split-window-below / C-x 2），用横线分隔。 */
        STACKED,
        /** 左右并排（Emacs 的 split-window-right / C-x 3），用竖线分隔。 */
        SIDE_BY_SIDE
    }

    sealed interface Node permits Leaf, Split {
    }

    record Leaf(EditorWindow window) implements Node {
    }

    /**
     * firstFraction 是第一个子节点占用“去掉分隔线后的可用空间”的比例。
     * 默认 0.5；窗口大小调整时只修改路径上的比例，终端尺寸变化时按比例重新分配。
     */
    record Split(Orientation orientation, Node first, Node second, double firstFraction) implements Node {
        Split {
            if (!(firstFraction > 0.0 && firstFraction < 1.0)) {
                throw new IllegalArgumentException("窗口分割比例必须在 0 和 1 之间");
            }
        }

        Split(Orientation orientation, Node first, Node second) {
            this(orientation, first, second, 0.5);
        }
    }

    /**
     * 一个窗口在屏幕上的矩形位置。rows 包含该窗口自己的 mode line，columns 是含断点栏的总宽度；
     * 不包含全局 echo area 和窗口之间的分隔线。
     */
    record Placement(EditorWindow window, int row, int column, int rows, int columns) {
    }

    /** 一条 1 格宽/高的窗口分隔线。vertical=true 时 column 固定、length 是行数；否则这是横线。 */
    record Separator(boolean vertical, int row, int column, int length) {
    }

    record Plan(List<Placement> placements, List<Separator> separators) {
        Plan {
            placements = List.copyOf(placements);
            separators = List.copyOf(separators);
        }
    }

    private WindowLayout() {
    }

    static List<EditorWindow> windows(Node node) {
        List<EditorWindow> result = new ArrayList<>();
        collectWindows(node, result);
        return List.copyOf(result);
    }

    private static void collectWindows(Node node, List<EditorWindow> result) {
        if (node instanceof Leaf leaf) {
            result.add(leaf.window());
        } else if (node instanceof Split split) {
            collectWindows(split.first(), result);
            collectWindows(split.second(), result);
        }
    }

    static boolean contains(Node node, EditorWindow window) {
        if (node instanceof Leaf leaf) {
            return leaf.window() == window;
        }
        Split split = (Split) node;
        return contains(split.first(), window) || contains(split.second(), window);
    }

    /** 把 target 的叶子替换为分割节点，新窗口放在下面或右边；找不到 target 时返回 null。 */
    static Node insertSplit(Node node, EditorWindow target, EditorWindow created, Orientation orientation) {
        if (node instanceof Leaf leaf) {
            if (leaf.window() != target) {
                return null;
            }
            return new Split(orientation, leaf, new Leaf(created));
        }
        Split split = (Split) node;
        Node first = insertSplit(split.first(), target, created, orientation);
        if (first != null) {
            return new Split(split.orientation(), first, split.second(), split.firstFraction());
        }
        Node second = insertSplit(split.second(), target, created, orientation);
        if (second != null) {
            return new Split(split.orientation(), split.first(), second, split.firstFraction());
        }
        return null;
    }

    /** 删除指定窗口并返回新树；删除唯一的窗口时返回 null，找不到目标时返回原树。 */
    static Node remove(Node node, EditorWindow target) {
        if (node instanceof Leaf leaf) {
            return leaf.window() == target ? null : node;
        }
        Split split = (Split) node;
        Node first = remove(split.first(), target);
        if (first != split.first()) {
            return first == null ? split.second()
                    : new Split(split.orientation(), first, split.second(), split.firstFraction());
        }
        Node second = remove(split.second(), target);
        if (second != split.second()) {
            return second == null ? split.first()
                    : new Split(split.orientation(), split.first(), second, split.firstFraction());
        }
        return node;
    }

    /** 递归把每个分割恢复为 50/50。 */
    static Node balance(Node node) {
        if (node instanceof Leaf) {
            return node;
        }
        Split split = (Split) node;
        return new Split(split.orientation(), balance(split.first()), balance(split.second()), 0.5);
    }

    /** 目标窗口的祖先分割中，是否有指定方向的分割（用于区分“没有可调整的拆分”和“已到最小尺寸”）。 */
    static boolean hasSplitFor(Node node, EditorWindow target, Orientation orientation) {
        if (node instanceof Leaf) {
            return false;
        }
        Split split = (Split) node;
        boolean inFirst = contains(split.first(), target);
        boolean inSecond = !inFirst && contains(split.second(), target);
        if (!inFirst && !inSecond) {
            return false;
        }
        return split.orientation() == orientation
                || hasSplitFor(inFirst ? split.first() : split.second(), target, orientation);
    }

    /**
     * 调整目标窗口的父级分割比例，让窗口沿 vertical 方向增大/缩小 delta 格（delta 可为负）。
     * 优先尝试最近的匹配祖先；如果受最小尺寸限制，则尝试更高层的同方向祖先。
     * 没有可行调整时返回 null。
     */
    static Node resizeWindow(Node root, EditorWindow target, boolean vertical, int delta, int rows, int columns) {
        if (delta == 0 || rows < 2 || columns < 1) {
            return null;
        }
        Orientation orientation = vertical ? Orientation.STACKED : Orientation.SIDE_BY_SIDE;
        return tryResize(root, target, orientation, delta, rows, columns);
    }

    private static Node tryResize(Node node, EditorWindow target, Orientation orientation, int delta,
                                  int rows, int columns) {
        if (node instanceof Leaf) {
            return null;
        }
        Split split = (Split) node;
        boolean inFirst = contains(split.first(), target);
        boolean inSecond = !inFirst && contains(split.second(), target);
        if (!inFirst && !inSecond) {
            return null;
        }

        int firstRows = rows;
        int secondRows = rows;
        int firstColumns = columns;
        int secondColumns = columns;
        if (split.orientation() == Orientation.STACKED) {
            int usable = rows - SEPARATOR_SIZE;
            if (usable < 2) {
                return null;
            }
            firstRows = firstSize(usable, split.firstFraction());
            secondRows = usable - firstRows;
        } else {
            int usable = columns - SEPARATOR_SIZE;
            if (usable < 1) {
                return null;
            }
            firstColumns = firstSize(usable, split.firstFraction());
            secondColumns = usable - firstColumns;
        }

        Node targetChild = inFirst ? split.first() : split.second();
        int childRows = inFirst ? firstRows : secondRows;
        int childColumns = inFirst ? firstColumns : secondColumns;
        Node changedChild = tryResize(targetChild, target, orientation, delta, childRows, childColumns);
        if (changedChild != null) {
            Node wrapped = new Split(split.orientation(),
                    inFirst ? changedChild : split.first(),
                    inFirst ? split.second() : changedChild,
                    split.firstFraction());
            if (plan(wrapped, rows, columns) != null) {
                return wrapped;
            }
        }

        if (split.orientation() != orientation) {
            return null;
        }
        int usable = orientation == Orientation.STACKED ? rows - SEPARATOR_SIZE : columns - SEPARATOR_SIZE;
        if (usable < 1) {
            return null;
        }
        int currentFirst = firstSize(usable, split.firstFraction());
        int newFirst = currentFirst + (inFirst ? delta : -delta);
        if (newFirst < 1 || newFirst > usable - 1) {
            return null;
        }
        double newFraction = (double) newFirst / usable;
        if (!(newFraction > 0.0 && newFraction < 1.0)) {
            return null;
        }
        Split candidate = new Split(split.orientation(), split.first(), split.second(), newFraction);
        return plan(candidate, rows, columns) == null ? null : candidate;
    }

    static List<Placement> place(Node root, int rows, int columns) {
        Plan plan = plan(root, rows, columns);
        return plan == null ? null : plan.placements();
    }

    /**
     * 给窗口树分配屏幕矩形并生成窗口之间的制表符分隔线；空间不足以满足最小窗口尺寸时返回 null。
     * rows 只包括窗口区域（含各窗口 mode line 和横向分隔线），不包括全局 echo area。
     */
    static Plan plan(Node root, int rows, int columns) {
        if (rows < 2 || columns < 1) {
            return null;
        }
        List<Placement> placements = new ArrayList<>();
        List<Separator> separators = new ArrayList<>();
        if (!planNode(root, 0, 0, rows, columns, placements, separators)) {
            return null;
        }
        return new Plan(placements, separators);
    }

    private static boolean planNode(Node node, int row, int column, int rows, int columns,
                                    List<Placement> placements, List<Separator> separators) {
        if (node instanceof Leaf leaf) {
            if (rows < 2 || columns < 1) {
                return false;
            }
            placements.add(new Placement(leaf.window(), row, column, rows, columns));
            return true;
        }
        Split split = (Split) node;
        if (split.orientation() == Orientation.STACKED) {
            if (rows < 2 * 2 + SEPARATOR_SIZE) {
                return false;
            }
            int usable = rows - SEPARATOR_SIZE;
            int firstRows = firstSize(usable, split.firstFraction());
            int secondRows = usable - firstRows;
            if (firstRows < 2 || secondRows < 2) {
                return false;
            }
            int separatorRow = row + firstRows;
            if (!planNode(split.first(), row, column, firstRows, columns, placements, separators)
                    || !planNode(split.second(), separatorRow + SEPARATOR_SIZE, column, secondRows, columns,
                    placements, separators)) {
                return false;
            }
            separators.add(new Separator(false, separatorRow, column, columns));
            return true;
        }
        if (columns < 2 * MINIMUM_WINDOW_COLUMNS + SEPARATOR_SIZE) {
            return false;
        }
        int usable = columns - SEPARATOR_SIZE;
        int firstColumns = firstSize(usable, split.firstFraction());
        int secondColumns = usable - firstColumns;
        if (firstColumns < MINIMUM_WINDOW_COLUMNS || secondColumns < MINIMUM_WINDOW_COLUMNS) {
            return false;
        }
        int separatorColumn = column + firstColumns;
        if (!planNode(split.first(), row, column, rows, firstColumns, placements, separators)
                || !planNode(split.second(), row, separatorColumn + SEPARATOR_SIZE, rows, secondColumns,
                placements, separators)) {
            return false;
        }
        separators.add(new Separator(true, row, separatorColumn, rows));
        return true;
    }

    /** 按比例取第一个子节点的格数。默认 50% 时余数给第二个子节点。 */
    private static int firstSize(int usable, double fraction) {
        return (int) Math.floor(fraction * usable + 1e-9);
    }
}
