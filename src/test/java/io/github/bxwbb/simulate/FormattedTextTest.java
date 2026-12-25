package io.github.bxwbb.simulate;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FormattedTextTest {
    @Test
    void simulationTimestampFormatsTicksAndCanBeInjectedThroughPrefix() {
        assertEquals("0:0:0#0", SimulationTimestamp.fromGameTicks(0).toString());
        assertEquals("0:0:1#1", SimulationTimestamp.fromGameTicks(21).toString());
        assertEquals("1:2:3#4", new SimulationTimestamp(1, 2, 3, 4).toString());
        FormattedText stamped = FormattedText.plain("hello").withTimestamp(new SimulationTimestamp(1, 2, 3, 4));
        assertEquals("[1:2:3#4] hello", stamped.plain());
        assertEquals(0x1565C0, stamped.styleAt(0).bgRgb());
        assertTrue(stamped.toAnsi().contains("48;2;21;101;192"));
        FormattedText warning = FormattedText.plain("hello").withTimestamp(
                new SimulationTimestamp(1, 2, 3, 4), SimulationOutputLevel.WARNING);
        assertEquals(0xF9E2AF, warning.styleAt(0).bgRgb());
        assertTrue(warning.toAnsi().contains("48;2;249;226;175"));
        FormattedText error = FormattedText.plain("hello").withTimestamp(
                new SimulationTimestamp(1, 2, 3, 4), SimulationOutputLevel.ERROR);
        assertEquals(0xB71C1C, error.styleAt(0).bgRgb());
        assertTrue(error.toAnsi().contains("48;2;183;28;28"));
    }

    @Test
    void jsonColorsAndStylesInheritAcrossTextAndTranslateComponents() {
        MinecraftContext context = new MinecraftContext();
        FormattedText translated = TextComponentEvaluator.evaluate(
                io.github.bxwbb.parser.SnbtParser.parse(
                        "{\"translate\":\"§l§o<!>§r§f v1.0.17\",\"color\":\"#FBBDFF\"}"),
                context.storage(), context.scoreboard());
        assertEquals("<!> v1.0.17", translated.plain());
        assertEquals(0xFBBDFF, translated.styleAt(0).rgb());
        assertTrue(translated.styleAt(0).bold());
        assertTrue(translated.styleAt(0).italic());
        assertEquals(0xFFFFFF, translated.styleAt(4).rgb());
        assertFalse(translated.styleAt(4).bold());

        FormattedText inherited = TextComponentEvaluator.evaluate(
                io.github.bxwbb.parser.SnbtParser.parse(
                        "{text:\"A\",color:\"red\",bold:true,extra:[{text:\"B\"},{text:\"C\",italic:true}]}"),
                context.storage(), context.scoreboard());
        assertEquals("ABC", inherited.plain());
        assertEquals(0xFF5555, inherited.styleAt(1).rgb());
        assertTrue(inherited.styleAt(1).bold());
        assertTrue(inherited.styleAt(2).italic());
        assertTrue(inherited.styleAt(2).bold());
    }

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
    void colorCodesResetEarlierFormattingAndResetClearsAllStyles() {
        FormattedText text = FormattedText.fromLegacy("§a§lGreen§bItalicWouldReset§oItalic");
        assertEquals("GreenItalicWouldResetItalic", text.plain());
        assertTrue(text.styleAt(text.plain().indexOf("Green")).bold());
        assertFalse(text.styleAt(text.plain().indexOf("ItalicWouldReset")).bold());
        assertEquals(0x55FFFF, text.styleAt(text.plain().indexOf("ItalicWouldReset")).rgb());
        assertTrue(text.styleAt(text.plain().lastIndexOf("Italic")).italic());
        FormattedText reversed = FormattedText.fromLegacy("§lX§cY");
        assertTrue(reversed.styleAt(0).bold());
        assertFalse(reversed.styleAt(1).bold());
        assertEquals(0xFF5555, reversed.styleAt(1).rgb());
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
