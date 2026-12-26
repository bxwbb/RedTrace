package io.github.bxwbb.editor;

/** 解码后的一个按键（或 Ctrl/Meta 组合键）。 */
public record KeyEvent(Kind kind, int codePoint) {

    public enum Kind {
        CHARACTER, CTRL, META, UP, DOWN, LEFT, RIGHT, HOME, END, PAGE_UP, PAGE_DOWN,
        ENTER, CTRL_ENTER, BACKSPACE, DELETE, ESCAPE, EOF, UNKNOWN
    }

    public static KeyEvent character(int codePoint) {
        return new KeyEvent(Kind.CHARACTER, codePoint);
    }

    public static KeyEvent ctrl(char key) {
        return new KeyEvent(Kind.CTRL, Character.toLowerCase(key));
    }

    public static KeyEvent meta(char key) {
        return new KeyEvent(Kind.META, key);
    }

    public static KeyEvent special(Kind kind) {
        return new KeyEvent(kind, 0);
    }

    public static KeyEvent ctrlEnter() {
        return new KeyEvent(Kind.CTRL_ENTER, 0);
    }

    public boolean isCtrl(char key) {
        return kind == Kind.CTRL && codePoint == Character.toLowerCase(key);
    }

    public boolean isMeta(char key) {
        return kind == Kind.META && codePoint == key;
    }

    public String describe() {
        return switch (kind) {
            case CHARACTER -> new String(Character.toChars(codePoint));
            case CTRL -> "C-" + new String(Character.toChars(codePoint));
            case META -> "M-" + new String(Character.toChars(codePoint));
            case UP -> "<up>";
            case DOWN -> "<down>";
            case LEFT -> "<left>";
            case RIGHT -> "<right>";
            case HOME -> "<home>";
            case END -> "<end>";
            case PAGE_UP -> "<prior>";
            case PAGE_DOWN -> "<next>";
            case ENTER -> "RET";
            case CTRL_ENTER -> "C-RET";
            case BACKSPACE -> "DEL";
            case DELETE -> "<delete>";
            case ESCAPE -> "ESC";
            case EOF -> "<eof>";
            case UNKNOWN -> "<unknown>";
        };
    }
}
