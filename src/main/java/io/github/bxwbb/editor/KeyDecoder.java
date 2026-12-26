package io.github.bxwbb.editor;

import java.io.IOException;

/**
 * 把终端字符流解码为按键事件。
 *
 * <p>支持 Ctrl 字母、Alt/Meta（ESC 前缀）、方向键、Home/End、PageUp/PageDown、Delete。
 * 只实现本编辑器用到的终端序列，不尝试覆盖所有键盘协议。</p>
 */
public final class KeyDecoder {

    /** 与 JLine NonBlockingReader 的 READ_EXPIRED / EOF 保持一致。 */
    public static final int TIMEOUT = -2;
    public static final int EOF = -1;

    // Emacs 的 Meta 前缀 ESC 是两次按键，要给人工操作留出足够间隔；C-g 仍可立即取消。
    private static final long META_TIMEOUT_MILLIS = 1000;

    public interface KeySource {
        int read() throws IOException;

        int read(long timeoutMillis) throws IOException;
    }

    private final KeySource source;

    public KeyDecoder(KeySource source) {
        this.source = source;
    }

    /** 轮询一个按键；超时返回 null。 */
    public KeyEvent poll(long timeoutMillis) throws IOException {
        int first = source.read(timeoutMillis);
        if (first == TIMEOUT) {
            return null;
        }
        if (first == EOF) {
            return KeyEvent.special(KeyEvent.Kind.EOF);
        }
        return decodeFirst(first);
    }

    /** 阻塞读取一个按键。 */
    public KeyEvent read() throws IOException {
        int first = source.read();
        if (first == TIMEOUT) {
            return null;
        }
        if (first == EOF) {
            return KeyEvent.special(KeyEvent.Kind.EOF);
        }
        return decodeFirst(first);
    }

    private KeyEvent decodeFirst(int first) throws IOException {
        return switch (first) {
            case 27 -> decodeEscape();
            case 9 -> KeyEvent.character('\t');
            case 10, 13 -> KeyEvent.special(KeyEvent.Kind.ENTER);
            case 127, 8 -> KeyEvent.special(KeyEvent.Kind.BACKSPACE);
            case 0 -> KeyEvent.ctrl(' ');
            default -> {
                if (first >= 1 && first <= 26) {
                    yield KeyEvent.ctrl((char) ('a' + first - 1));
                }
                if (first < 32) {
                    yield KeyEvent.special(KeyEvent.Kind.UNKNOWN);
                }
                yield KeyEvent.character(readCodePoint(first));
            }
        };
    }

    private int readCodePoint(int first) throws IOException {
        if (Character.isHighSurrogate((char) first)) {
            int second = source.read(50);
            if (second >= 0 && Character.isLowSurrogate((char) second)) {
                return Character.toCodePoint((char) first, (char) second);
            }
            if (second >= 0) {
                // 极少数情况下不是合法代理对，退回单字符。第二个字符留待下次读取会更好，
                // 但这里只为方向/字符输入服务，不引入额外缓冲区。
            }
        }
        return first;
    }

    private KeyEvent decodeEscape() throws IOException {
        int next = source.read(META_TIMEOUT_MILLIS);
        if (next < 0) {
            return KeyEvent.special(KeyEvent.Kind.ESCAPE);
        }
        if (next == '[') {
            return decodeCsi();
        }
        if (next == 'O') {
            int third = source.read(META_TIMEOUT_MILLIS);
            if (third < 0) {
                return KeyEvent.special(KeyEvent.Kind.UNKNOWN);
            }
            return switch (third) {
                case 'A' -> KeyEvent.special(KeyEvent.Kind.UP);
                case 'B' -> KeyEvent.special(KeyEvent.Kind.DOWN);
                case 'C' -> KeyEvent.special(KeyEvent.Kind.RIGHT);
                case 'D' -> KeyEvent.special(KeyEvent.Kind.LEFT);
                case 'H' -> KeyEvent.special(KeyEvent.Kind.HOME);
                case 'F' -> KeyEvent.special(KeyEvent.Kind.END);
                default -> KeyEvent.special(KeyEvent.Kind.UNKNOWN);
            };
        }
        if (next >= 32 && next <= 126) {
            return KeyEvent.meta((char) next);
        }
        return KeyEvent.special(KeyEvent.Kind.UNKNOWN);
    }

    private KeyEvent decodeCsi() throws IOException {
        StringBuilder parameters = new StringBuilder();
        int finalCharacter = -1;
        while (parameters.length() < 32) {
            int next = source.read(META_TIMEOUT_MILLIS);
            if (next < 0) {
                return KeyEvent.special(KeyEvent.Kind.UNKNOWN);
            }
            if (next >= 0x40 && next <= 0x7E) {
                finalCharacter = next;
                break;
            }
            parameters.append((char) next);
        }
        if (finalCharacter < 0) {
            return KeyEvent.special(KeyEvent.Kind.UNKNOWN);
        }
        return switch (finalCharacter) {
            case 'A' -> KeyEvent.special(KeyEvent.Kind.UP);
            case 'B' -> KeyEvent.special(KeyEvent.Kind.DOWN);
            case 'C' -> KeyEvent.special(KeyEvent.Kind.RIGHT);
            case 'D' -> KeyEvent.special(KeyEvent.Kind.LEFT);
            case 'H' -> KeyEvent.special(KeyEvent.Kind.HOME);
            case 'F' -> KeyEvent.special(KeyEvent.Kind.END);
            case '~' -> decodeTilde(parameters.toString());
            case 'u' -> decodeCsiU(parameters.toString());
            default -> KeyEvent.special(KeyEvent.Kind.UNKNOWN);
        };
    }

    /** Kitty/xterm 扩展键：Ctrl+Enter 常见编码为 CSI 13;5u。 */
    private static KeyEvent decodeCsiU(String parameters) {
        String[] parts = parameters.split(";");
        try {
            int key = Integer.parseInt(parts[0]);
            int modifier = parts.length > 1 ? Integer.parseInt(parts[1]) : 1;
            if (key == 13 && (modifier & 4) != 0) return KeyEvent.ctrlEnter();
        } catch (NumberFormatException ignored) {
            // fall through to unknown
        }
        return KeyEvent.special(KeyEvent.Kind.UNKNOWN);
    }

    private static KeyEvent decodeTilde(String parameters) {
        String[] parts = parameters.split(";");
        if (parts.length >= 3) {
            try {
                int key = Integer.parseInt(parts[2]);
                int modifier = Integer.parseInt(parts[1]);
                if (key == 13 && (modifier & 4) != 0) return KeyEvent.ctrlEnter();
            } catch (NumberFormatException ignored) {
                // fall through to legacy mapping
            }
        }
        int separator = parameters.indexOf(';');
        String primary = separator >= 0 ? parameters.substring(0, separator) : parameters;
        int number;
        try {
            number = Integer.parseInt(primary);
        } catch (NumberFormatException exception) {
            return KeyEvent.special(KeyEvent.Kind.UNKNOWN);
        }
        return switch (number) {
            case 1, 7 -> KeyEvent.special(KeyEvent.Kind.HOME);
            case 4, 8 -> KeyEvent.special(KeyEvent.Kind.END);
            case 5 -> KeyEvent.special(KeyEvent.Kind.PAGE_UP);
            case 6 -> KeyEvent.special(KeyEvent.Kind.PAGE_DOWN);
            case 3 -> KeyEvent.special(KeyEvent.Kind.DELETE);
            default -> KeyEvent.special(KeyEvent.Kind.UNKNOWN);
        };
    }
}
