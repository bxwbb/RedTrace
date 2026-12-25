package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DisplayWidthTest {

    @Test
    void tabsExpandToTheNextEightColumnStop() {
        assertEquals(0, DisplayWidth.columnAt("\tx", 0));
        assertEquals(8, DisplayWidth.columnAt("\tx", 1));
        assertEquals(9, DisplayWidth.columnAt("\tx", 2));
        assertEquals("        x ", DisplayWidth.renderRange("\tx", 0, 10));
    }

    @Test
    void verticalOffsetUsesVisualColumnsAndTabBoundaries() {
        String line = "a\tb";
        assertEquals(0, DisplayWidth.offsetAtVisualColumn(line, 0));
        assertEquals(1, DisplayWidth.offsetAtVisualColumn(line, 1));
        assertEquals(1, DisplayWidth.offsetAtVisualColumn(line, 4));
        assertEquals(2, DisplayWidth.offsetAtVisualColumn(line, 8));
        assertEquals(3, DisplayWidth.offsetAtVisualColumn(line, 999));
    }

    @Test
    void cjkCharactersCountAsTwoCellsWhileColumnOffsetsStayOnCodePointBoundaries() {
        String line = "你好x";
        assertEquals(0, DisplayWidth.columnAt(line, 0));
        assertEquals(2, DisplayWidth.columnAt(line, 1));
        assertEquals(4, DisplayWidth.columnAt(line, 2));
        assertEquals(5, DisplayWidth.columnAt(line, 3));
        assertEquals(2, DisplayWidth.cursorWidthAt(line, 0));
        assertEquals(1, DisplayWidth.cursorWidthAt(line, 2));
        assertEquals(1, DisplayWidth.cursorWidthAt(line, 3));

        assertEquals(0, DisplayWidth.offsetAtVisualColumn(line, 0));
        assertEquals(0, DisplayWidth.offsetAtVisualColumn(line, 1));
        assertEquals(1, DisplayWidth.offsetAtVisualColumn(line, 2));
        assertEquals(2, DisplayWidth.offsetAtVisualColumn(line, 4));
        assertEquals(3, DisplayWidth.offsetAtVisualColumn(line, 5));
        assertEquals(" 好x ", DisplayWidth.renderRange(line, 1, 5));
        assertEquals("你 ", DisplayWidth.fitWidth("你", 3));
    }

    @Test
    void controlCharactersAreRenderedVisiblyAndNeverEmittedRaw() {
        String dangerous = "\u001b[31mred";
        String rendered = DisplayWidth.renderRange(dangerous, 0, 12);
        assertFalse(rendered.indexOf('\u001b') >= 0);
        assertTrue(rendered.startsWith("^[[31mred"));
        assertEquals(2, DisplayWidth.columnAt(dangerous, 1));
        assertEquals("^A", DisplayWidth.renderRange("\u0001", 0, 2));
        assertEquals("^?", DisplayWidth.renderRange("\u007f", 0, 2));
    }

    @Test
    void combiningMarksStayAttachedAndWideGlyphsAreNotSplit() {
        String combined = "e\u0301x";
        assertEquals(2, DisplayWidth.columnAt(combined, combined.length()));
        assertEquals(combined, DisplayWidth.renderRange(combined, 0, 4).stripTrailing());
        assertEquals(2, DisplayWidth.offsetAtVisualColumn(combined, 1));

        // 从宽字符中间开始切片时，用空格填补截断的半步，不能输出半个宽字符。
        assertEquals(" 好", DisplayWidth.renderRange("你好", 1, 3));
    }
}
