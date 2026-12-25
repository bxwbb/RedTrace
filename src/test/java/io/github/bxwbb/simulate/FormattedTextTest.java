package io.github.bxwbb.simulate;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FormattedTextTest {
    @Test
    void parsesOnlyJavaFormattingCodesAndPreservesBedrockOnlyCodesAsText() {
        FormattedText text = FormattedText.fromLegacy("§cRed §lBold§r Plain §x§1§2§3§4§5§6Hex §r§gGold");
        assertEquals("Red Bold Plain Hex §gGold", text.plain());
        int red = text.plain().indexOf("Red");
        assertEquals(0xFF5555, text.styleAt(red).rgb());
        assertFalse(text.styleAt(red).bold());
        int bold = text.plain().indexOf("Bold");
        assertTrue(text.styleAt(bold).bold());
        assertEquals(0xFF5555, text.styleAt(bold).rgb());
        assertEquals(FormattedText.Style.DEFAULT, text.styleAt(text.plain().indexOf("Plain")));
        assertEquals(0x123456, text.styleAt(text.plain().indexOf("Hex")).rgb());
        assertEquals(FormattedText.Style.DEFAULT, text.styleAt(text.plain().indexOf("§gGold")));
    }

    @Test
    void colorCodesPreserveFormattingAndResetClearsAllStyles() {
        FormattedText text = FormattedText.fromLegacy("§l§aGreen§bItalicWouldReset§oItalic");
        assertEquals("GreenItalicWouldResetItalic", text.plain());
        assertTrue(text.styleAt(text.plain().indexOf("Green")).bold());
        assertTrue(text.styleAt(text.plain().indexOf("ItalicWouldReset")).bold());
        assertEquals(0x55FFFF, text.styleAt(text.plain().indexOf("ItalicWouldReset")).rgb());
        assertTrue(text.styleAt(text.plain().lastIndexOf("Italic")).italic());
        assertEquals(FormattedText.Style.DEFAULT, FormattedText.fromLegacy("§cX§rY").styleAt(1));
    }

    @Test
    void ansiOutputContainsTheVisibleStyleAndLeavesUnformattedTextUntouched() {
        FormattedText styled = FormattedText.fromLegacy("§cRed§l Bold");
        assertEquals("Red Bold", styled.plain());
        String ansi = styled.toAnsi();
        assertTrue(ansi.contains("38;2;255;85;85"));
        assertTrue(ansi.contains(";1"));
        assertEquals("plain text", FormattedText.plain("plain text").toAnsi());
        assertFalse(FormattedText.plain("plain text").toAnsi().contains("\u001b"));
    }
}
