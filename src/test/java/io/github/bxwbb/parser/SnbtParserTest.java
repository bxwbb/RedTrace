package io.github.bxwbb.parser;

import io.github.bxwbb.storage.NbtByte;
import io.github.bxwbb.storage.NbtByteArray;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtDouble;
import io.github.bxwbb.storage.NbtFloat;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtIntArray;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtLong;
import io.github.bxwbb.storage.NbtLongArray;
import io.github.bxwbb.storage.NbtShort;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnbtParserTest {

    @Test
    void parsesEveryScalarTypeAndNestedContainers() {
        NbtTag parsed = SnbtParser.parse("""
                {byte:1b,short:2s,int:3,long:4L,float:1.5f,double:2.5d,
                 string:"a\\n\\"b",single:'c\\'d',bare:hello,flag:true,off:false,
                 list:[1,2b,"x"],nested:{k:v}}
                """.strip());

        NbtCompound compound = assertInstanceOf(NbtCompound.class, parsed);
        assertEquals(new NbtByte((byte) 1), compound.require("byte"));
        assertEquals(new NbtShort((short) 2), compound.require("short"));
        assertEquals(new NbtInt(3), compound.require("int"));
        assertEquals(new NbtLong(4L), compound.require("long"));
        assertEquals(new NbtFloat(1.5f), compound.require("float"));
        assertEquals(new NbtDouble(2.5), compound.require("double"));
        assertEquals(new NbtString("a\n\"b"), compound.require("string"));
        assertEquals(new NbtString("c'd"), compound.require("single"));
        assertEquals(new NbtString("hello"), compound.require("bare"));
        assertEquals(new NbtByte((byte) 1), compound.require("flag"));
        assertEquals(new NbtByte((byte) 0), compound.require("off"));

        NbtList list = assertInstanceOf(NbtList.class, compound.require("list"));
        assertEquals(3, list.size());
        assertEquals(new NbtInt(1), list.get(0));
        assertEquals(new NbtByte((byte) 2), list.get(1));
        assertEquals(new NbtString("x"), list.get(2));

        NbtCompound nested = assertInstanceOf(NbtCompound.class, compound.require("nested"));
        assertEquals(new NbtString("v"), nested.require("k"));
    }

    @Test
    void parsesTypedArrays() {
        assertEquals("[B;1b,2b]", SnbtParser.parse("[B;1b, 2b]").toSnbt());
        assertEquals("[I;1,2]", SnbtParser.parse("[I;1, 2]").toSnbt());
        assertEquals("[L;1L,2L]", SnbtParser.parse("[L;1L, 2L]").toSnbt());
        assertInstanceOf(NbtByteArray.class, SnbtParser.parse("[B;1b]"));
        assertInstanceOf(NbtIntArray.class, SnbtParser.parse("[I;1]"));
        assertInstanceOf(NbtLongArray.class, SnbtParser.parse("[L;1L]"));
        assertEquals("[B;]", SnbtParser.parse("[B;]").toSnbt());
    }

    @Test
    void unsuffixedIntegersDefaultToIntAndUnsuffixedDecimalsDefaultToFloat() {
        assertInstanceOf(NbtInt.class, SnbtParser.parse("42"));
        assertEquals(new NbtInt(42), SnbtParser.parse("42"));
        assertEquals(new NbtInt(-7), SnbtParser.parse("-7"));
        assertInstanceOf(NbtFloat.class, SnbtParser.parse("1.5"));
        assertEquals(new NbtFloat(1.5f), SnbtParser.parse("1.5"));
        assertEquals(new NbtFloat(-0.25f), SnbtParser.parse("-0.25"));
        assertEquals(new NbtFloat(1500.0f), SnbtParser.parse("1.5e3"));
        assertEquals(new NbtDouble(1e40), SnbtParser.parse("1e40d"));

        assertEquals(new NbtByte((byte) 1), SnbtParser.parse("1b"));
        assertEquals(new NbtShort((short) 2), SnbtParser.parse("2s"));
        assertEquals(new NbtLong(4L), SnbtParser.parse("4L"));
        assertEquals(new NbtFloat(1.5f), SnbtParser.parse("1.5f"));
        assertEquals(new NbtDouble(2.5), SnbtParser.parse("2.5d"));
        assertThrows(IllegalArgumentException.class, () -> SnbtParser.parse("2147483648"));
        assertThrows(IllegalArgumentException.class, () -> SnbtParser.parse("1e40"));
    }

    @Test
    void rejectsMismatchedTypedArrayElements() {
        assertThrows(IllegalArgumentException.class, () -> SnbtParser.parse("[B;1]"));
        assertThrows(IllegalArgumentException.class, () -> SnbtParser.parse("[I;1b]"));
        assertThrows(IllegalArgumentException.class, () -> SnbtParser.parse("[L;1]"));
        assertThrows(IllegalArgumentException.class, () -> SnbtParser.parse("[X;1]"));
    }

    @Test
    void rejectsOutOfRangeAndMalformedNumbers() {
        assertThrows(IllegalArgumentException.class, () -> SnbtParser.parse("300b"));
        assertThrows(IllegalArgumentException.class, () -> SnbtParser.parse("40000s"));
        assertThrows(IllegalArgumentException.class, () -> SnbtParser.parse("999999999999999999999"));
        assertThrows(IllegalArgumentException.class, () -> SnbtParser.parse("1.0z"));
        assertThrows(IllegalArgumentException.class, () -> SnbtParser.parse("{a:1,}"));
        assertThrows(IllegalArgumentException.class, () -> SnbtParser.parse("\"unterminated"));
    }

    @Test
    void toSnbtRoundTripsQuotingEscapesAndUnicodeKeys() {
        NbtCompound original = new NbtCompound();
        original.put("hello world", new NbtString("line1\nline2\t\"quoted\" \\ \u0001"));
        original.put("中文键", new NbtString("值"));
        original.put("true", new NbtInt(1));
        original.put("a.b", new NbtDouble(-0.5));
        NbtList list = new NbtList();
        list.addLast(new NbtString(""));
        list.addLast(new NbtByte((byte) -2));
        original.put("list", list);

        String snbt = original.toSnbt();
        assertTrue(snbt.contains("\"中文键\":\"值\""));
        assertTrue(snbt.contains("\"true\":1"));
        assertTrue(snbt.contains("\"a.b\":-0.5d"));
        assertEquals(original, SnbtParser.parse(snbt));
    }

    @Test
    void parsesMessageCommandWordsAsSnbtKeys() {
        NbtCompound root = assertInstanceOf(NbtCompound.class,
                SnbtParser.parse("{Inventory:[{Slot:-106b,tag:{kalcifer:1}}]}"));
        NbtList inventory = assertInstanceOf(NbtList.class, root.require("Inventory"));
        NbtCompound item = assertInstanceOf(NbtCompound.class, inventory.get(0));
        assertEquals(new NbtByte((byte) -106), item.require("Slot"));
        NbtCompound tag = assertInstanceOf(NbtCompound.class, item.require("tag"));
        assertEquals(new NbtInt(1), tag.require("kalcifer"));

        NbtCompound keywords = assertInstanceOf(NbtCompound.class,
                SnbtParser.parse("{tag:1,say:2,tellraw:3,title:4}"));
        assertEquals(new NbtInt(1), keywords.require("tag"));
        assertEquals(new NbtInt(2), keywords.require("say"));
        assertEquals(new NbtInt(3), keywords.require("tellraw"));
        assertEquals(new NbtInt(4), keywords.require("title"));
    }
}
