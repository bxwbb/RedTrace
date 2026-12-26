package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeyDecoderTest {

    private static final class QueueSource implements KeyDecoder.KeySource {
        private final Deque<Integer> values = new ArrayDeque<>();

        QueueSource(int... values) {
            for (int value : values) {
                this.values.addLast(value);
            }
        }

        @Override
        public int read() {
            return values.isEmpty() ? KeyDecoder.TIMEOUT : values.removeFirst();
        }

        @Override
        public int read(long timeoutMillis) {
            return read();
        }
    }

    private static KeyEvent decode(int... values) throws IOException {
        return new KeyDecoder(new QueueSource(values)).read();
    }

    @Test
    void decodesCharactersCtrlKeysAndEditingSpecials() throws IOException {
        assertEquals(KeyEvent.character('a'), decode('a'));
        assertEquals(KeyEvent.character('你'), decode('你'));
        assertEquals(KeyEvent.ctrl('x'), decode(24));
        assertEquals(KeyEvent.ctrl('f'), decode(6));
        assertEquals(KeyEvent.ctrl(' '), decode(0));
        assertEquals(KeyEvent.special(KeyEvent.Kind.ENTER), decode(13));
        assertEquals(KeyEvent.special(KeyEvent.Kind.ENTER), decode(10));
        assertEquals(KeyEvent.special(KeyEvent.Kind.BACKSPACE), decode(127));
        assertEquals(KeyEvent.special(KeyEvent.Kind.BACKSPACE), decode(8));
        assertEquals(KeyEvent.character('\t'), decode(9));
    }

    @Test
    void decodesCtrlEnterFromKittyAndXtermModifiedKeySequences() throws IOException {
        assertEquals(KeyEvent.ctrlEnter(), decode(27, '[', '1', '3', ';', '5', 'u'));
        assertEquals(KeyEvent.ctrlEnter(), decode(27, '[', '2', '7', ';', '5', ';', '1', '3', '~'));
    }

    @Test
    void decodesSurrogatePairAsOneCodePoint() throws IOException {
        char[] pair = Character.toChars(0x1F600);
        KeyEvent event = decode(pair[0], pair[1]);
        assertEquals(KeyEvent.Kind.CHARACTER, event.kind());
        assertEquals(0x1F600, event.codePoint());
    }

    @Test
    void decodesDirectionHomeEndAndPageKeysFromCsiAndSs3Sequences() throws IOException {
        assertEquals(KeyEvent.special(KeyEvent.Kind.UP), decode(27, '[', 'A'));
        assertEquals(KeyEvent.special(KeyEvent.Kind.DOWN), decode(27, '[', 'B'));
        assertEquals(KeyEvent.special(KeyEvent.Kind.RIGHT), decode(27, '[', 'C'));
        assertEquals(KeyEvent.special(KeyEvent.Kind.LEFT), decode(27, '[', 'D'));
        assertEquals(KeyEvent.special(KeyEvent.Kind.HOME), decode(27, '[', 'H'));
        assertEquals(KeyEvent.special(KeyEvent.Kind.END), decode(27, '[', 'F'));
        assertEquals(KeyEvent.special(KeyEvent.Kind.HOME), decode(27, 'O', 'H'));
        assertEquals(KeyEvent.special(KeyEvent.Kind.END), decode(27, 'O', 'F'));
        assertEquals(KeyEvent.special(KeyEvent.Kind.PAGE_UP), decode(27, '[', '5', '~'));
        assertEquals(KeyEvent.special(KeyEvent.Kind.PAGE_DOWN), decode(27, '[', '6', '~'));
        assertEquals(KeyEvent.special(KeyEvent.Kind.DELETE), decode(27, '[', '3', '~'));
        assertEquals(KeyEvent.special(KeyEvent.Kind.HOME), decode(27, '[', '1', '~'));
        assertEquals(KeyEvent.special(KeyEvent.Kind.END), decode(27, '[', '4', '~'));
    }

    @Test
    void decodesEscapePrefixMetaAndLoneEscape() throws IOException {
        assertEquals(KeyEvent.meta('b'), decode(27, 'b'));
        assertEquals(KeyEvent.meta('f'), decode(27, 'f'));
        assertEquals(KeyEvent.meta('<'), decode(27, '<'));
        assertEquals(KeyEvent.meta('>'), decode(27, '>'));
        assertEquals(KeyEvent.meta('v'), decode(27, 'v'));
        assertEquals(KeyEvent.special(KeyEvent.Kind.ESCAPE), decode(27));
    }

    @Test
    void pollDistinguishesTimeoutFromEof() throws IOException {
        KeyDecoder empty = new KeyDecoder(new QueueSource());
        assertNull(empty.poll(10));
        assertEquals(KeyEvent.special(KeyEvent.Kind.EOF), new KeyDecoder(new QueueSource(-1)).poll(10));
        KeyEvent event = new KeyDecoder(new QueueSource('x')).poll(10);
        assertTrue(event != null && event.kind() == KeyEvent.Kind.CHARACTER && event.codePoint() == 'x');
    }
}
