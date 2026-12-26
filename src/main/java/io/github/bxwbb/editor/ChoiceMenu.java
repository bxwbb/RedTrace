package io.github.bxwbb.editor;

import java.util.List;
import java.util.Objects;

/** 可复用的字符按钮菜单模型：一列选项、上下循环选择、Enter 由调用方处理。 */
public final class ChoiceMenu {
    public record Item(String id, String label) {
        public Item {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(label, "label");
        }
    }

    private final String title;
    private final String subtitle;
    private final String hint;
    private final List<Item> items;
    private int selectedIndex;

    public ChoiceMenu(String title, String subtitle, String hint, List<Item> items) {
        this.title = Objects.requireNonNull(title, "title");
        this.subtitle = Objects.requireNonNull(subtitle, "subtitle");
        this.hint = Objects.requireNonNull(hint, "hint");
        this.items = List.copyOf(items);
        if (this.items.isEmpty()) throw new IllegalArgumentException("菜单至少需要一个选项");
    }

    public String title() {
        return title;
    }

    public String subtitle() {
        return subtitle;
    }

    public String hint() {
        return hint;
    }

    public List<Item> items() {
        return items;
    }

    public int selectedIndex() {
        return selectedIndex;
    }

    public Item selected() {
        return items.get(selectedIndex);
    }

    public void select(int index) {
        if (index < 0 || index >= items.size()) throw new IndexOutOfBoundsException(index);
        selectedIndex = index;
    }

    /** 上下循环移动选择。 */
    public void move(int delta) {
        if (items.size() <= 1) return;
        selectedIndex = Math.floorMod(selectedIndex + delta, items.size());
    }
}
