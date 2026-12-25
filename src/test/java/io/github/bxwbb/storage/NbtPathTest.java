package io.github.bxwbb.storage;

import io.github.bxwbb.parser.SnbtParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NbtPathTest {

    private static NbtCompound compound(String snbt) {
        return assertInstanceOf(NbtCompound.class, SnbtParser.parse(snbt));
    }

    @Test
    void readsKeysIndexesNegativeIndexesAndAllElements() {
        NbtCompound root = compound("""
                {a:{b:1,arr:[10,20,30],text:"x"}, matrix:[[1,2],[3,4]], bytes:[B;1b,2b], "a.b":{v:9}}
                """.strip());

        assertEquals(List.of(new NbtInt(1)), NbtPath.parse("a.b").get(root));
        assertEquals(List.of(new NbtInt(30)), NbtPath.parse("a.arr[-1]").get(root));
        assertEquals(List.of(new NbtInt(10), new NbtInt(30)), NbtPath.parse("a.arr[0,2]").get(root));
        assertEquals(List.of(new NbtInt(10), new NbtInt(20), new NbtInt(30)),
                NbtPath.parse("a.arr[]").get(root));
        assertEquals(List.of(new NbtInt(1), new NbtInt(3)), NbtPath.parse("matrix[][0]").get(root));
        assertEquals(List.of(new NbtByte((byte) 1), new NbtByte((byte) 2)),
                NbtPath.parse("bytes[]").get(root));
        assertEquals(List.of(new NbtInt(9)), NbtPath.parse("\"a.b\".v").get(root));
        assertEquals(new NbtInt(30), NbtPath.parse("a.arr[-1]").getOne(root));
        assertEquals(null, NbtPath.parse("a.arr[0,2]").getOne(root));
        assertTrue(NbtPath.parse("a.text").exists(root));
        assertFalse(NbtPath.parse("a.missing").exists(root));
        assertTrue(NbtPath.parse("a.arr[9]").get(root).isEmpty());
        assertTrue(NbtPath.parse("a.text[0]").get(root).isEmpty());
    }

    @Test
    void pathStringParserRejectsMalformedInput() {
        assertThrows(IllegalArgumentException.class, () -> NbtPath.parse(""));
        assertThrows(IllegalArgumentException.class, () -> NbtPath.parse("a..b"));
        assertThrows(IllegalArgumentException.class, () -> NbtPath.parse("a[1"));
        assertThrows(IllegalArgumentException.class, () -> NbtPath.parse("a[1,]"));
        assertThrows(IllegalArgumentException.class, () -> NbtPath.parse("a[99999999999999999999]"));
        assertThrows(IllegalArgumentException.class, () -> NbtPath.parse("\"unterminated"));
    }

    @Test
    void setOverwritesExistingTargetsAndCreatesPlainKeyChains() {
        NbtCompound root = new NbtCompound();
        assertEquals(1, NbtPath.parse("a.b.c").set(root, new NbtInt(5)));
        assertEquals(new NbtInt(5), NbtPath.parse("a.b.c").getOne(root));

        root = compound("{arr:[1,2,3]}");
        assertEquals(2, NbtPath.parse("arr[0,2]").set(root, new NbtInt(9)));
        assertEquals("[9,2,9]", root.require("arr").toSnbt());
        assertEquals(0, NbtPath.parse("arr[9]").set(root, new NbtInt(1)));
        assertEquals(0, NbtPath.parse("missing[0]").set(root, new NbtInt(1)));
        assertEquals(0, NbtPath.parse("arr.text").set(root, new NbtInt(1)));

        NbtCompound wrongParent = compound("{a:1}");
        assertEquals(0, NbtPath.parse("a.b").set(wrongParent, new NbtInt(2)));
        assertEquals("{a:1}", wrongParent.toSnbt());
    }

    @Test
    void setValidatesTypedArraysBeforeChangingAnything() {
        NbtCompound root = compound("{bytes:[B;1b,2b], ints:[I;1,2]}");
        assertThrows(IncorrectOperationException.class,
                () -> NbtPath.parse("bytes[]").set(root, new NbtInt(5)));
        assertEquals("[B;1b,2b]", root.require("bytes").toSnbt());

        assertEquals(2, NbtPath.parse("bytes[]").set(root, new NbtByte((byte) 7)));
        assertEquals("[B;7b,7b]", root.require("bytes").toSnbt());
        assertEquals(1, NbtPath.parse("ints[1]").set(root, new NbtInt(8)));
        assertEquals("[I;1,8]", root.require("ints").toSnbt());
    }

    @Test
    void mergeIsRecursiveAndCopiesIncomingValues() {
        NbtCompound root = compound("{a:{b:1,c:2}, untouched:1}");
        NbtCompound incoming = compound("{b:9,d:{x:1}}");
        NbtCompound incomingNested = assertInstanceOf(NbtCompound.class, incoming.require("d"));

        assertEquals(1, NbtPath.parse("a").merge(root, incoming));
        assertEquals("{a:{b:9,c:2,d:{x:1}},untouched:1}", root.toSnbt());
        incomingNested.put("x", new NbtInt(99));
        assertEquals(new NbtInt(1), NbtPath.parse("a.d.x").getOne(root));

        assertEquals(1, NbtPath.parse("fresh.deep").merge(root, compound("{v:2}")));
        assertEquals(new NbtInt(2), NbtPath.parse("fresh.deep.v").getOne(root));
        assertThrows(IncorrectOperationException.class,
                () -> NbtPath.parse("untouched").merge(root, compound("{v:2}")));
    }

    @Test
    void appendPrependAndInsertAddTheSourceAsOneElementIncludingLists() {
        NbtCompound root = compound("{list:[2,3], bytes:[B;2b,3b]}");
        assertEquals(1, NbtPath.parse("list").append(root, SnbtParser.parse("[4,5]")));
        assertEquals("[2,3,[4,5]]", root.require("list").toSnbt());
        assertEquals(1, NbtPath.parse("list").prepend(root, new NbtInt(1)));
        assertEquals(1, NbtPath.parse("list").insert(root, 1, SnbtParser.parse("[7,8]")));
        assertEquals("[1,[7,8],2,3,[4,5]]", root.require("list").toSnbt());

        assertEquals(1, NbtPath.parse("fresh").append(root, SnbtParser.parse("[1,2]")));
        assertEquals("[[1,2]]", root.require("fresh").toSnbt());
        assertEquals(1, NbtPath.parse("fresh").append(root, SnbtParser.parse("[]")));
        assertEquals("[[1,2],[]]", root.require("fresh").toSnbt());

        assertThrows(IncorrectOperationException.class,
                () -> NbtPath.parse("list").insert(root, 99, new NbtInt(0)));
        assertEquals(5, ((NbtList) root.require("list")).size());
        assertEquals(1, NbtPath.parse("list").insert(root, 5, new NbtInt(9)));
        assertEquals("[1,[7,8],2,3,[4,5],9]", root.require("list").toSnbt());
        NbtCompound notAList = compound("{x:1}");
        assertThrows(IncorrectOperationException.class,
                () -> NbtPath.parse("x").append(notAList, new NbtInt(1)));

        assertThrows(IncorrectOperationException.class,
                () -> NbtPath.parse("bytes").append(root, SnbtParser.parse("[B;4b,5b]")));
        assertEquals("[B;2b,3b]", root.require("bytes").toSnbt());
        assertEquals(1, NbtPath.parse("bytes").append(root, new NbtByte((byte) 4)));
        assertEquals("[B;2b,3b,4b]", root.require("bytes").toSnbt());
        assertThrows(IncorrectOperationException.class,
                () -> NbtPath.parse("bytes").append(root, new NbtInt(9)));
        assertEquals("[B;2b,3b,4b]", root.require("bytes").toSnbt());
    }

    @Test
    void negativePathIndexTargetsTheLastElementForAppend() {
        NbtCompound root = compound("{stack:[[1],[2]]}");
        assertEquals(1, NbtPath.parse("stack[-1]").append(root, SnbtParser.parse("[]")));
        assertEquals("[[1],[2,[]]]", root.require("stack").toSnbt());

        root = compound("{stack:[[1],[]]}");
        assertEquals(1, NbtPath.parse("stack[-1]").append(root, SnbtParser.parse("[]")));
        assertEquals("[[1],[[]]]", root.require("stack").toSnbt());
    }

    @Test
    void computeKeepsTargetNumericTypeAndOps() {
        NbtCompound root = compound("""
                {b:1b,s:2s,i:7,l:8L,f:1.5f,d:2.5d,list:[5,"no"]}
                """.strip());
        assertEquals(1, NbtPath.parse("b").compute(root, "add", new NbtByte((byte) 2)));
        assertEquals(new NbtByte((byte) 3), NbtPath.parse("b").getOne(root));
        assertEquals(1, NbtPath.parse("s").compute(root, "mul", new NbtShort((short) 3)));
        assertEquals(new NbtShort((short) 6), NbtPath.parse("s").getOne(root));
        assertEquals(1, NbtPath.parse("i").compute(root, "sub", new NbtInt(10)));
        assertEquals(new NbtInt(-3), NbtPath.parse("i").getOne(root));
        assertEquals(1, NbtPath.parse("l").compute(root, "div", new NbtLong(2)));
        assertEquals(new NbtLong(4), NbtPath.parse("l").getOne(root));
        assertEquals(1, NbtPath.parse("f").compute(root, "mod", new NbtFloat(1.0f)));
        assertEquals(new NbtFloat(0.5f), NbtPath.parse("f").getOne(root));
        assertEquals(1, NbtPath.parse("d").compute(root, "add", new NbtDouble(0.5)));
        assertEquals(new NbtDouble(3.0), NbtPath.parse("d").getOne(root));
        assertEquals(0, NbtPath.parse("missing").compute(root, "add", new NbtInt(1)));
        assertThrows(IncorrectOperationException.class,
                () -> NbtPath.parse("i").compute(root, "div", new NbtInt(0)));
        assertThrows(IncorrectOperationException.class,
                () -> NbtPath.parse("i").compute(root, "nonsense", new NbtInt(1)));
        assertEquals(new NbtInt(-3), NbtPath.parse("i").getOne(root));

        // list[] 的一个元素不是数字时，整个 compute 不产生部分修改。
        assertThrows(IncorrectOperationException.class,
                () -> NbtPath.parse("list[]").compute(root, "add", new NbtInt(1)));
        assertEquals("[5,\"no\"]", root.require("list").toSnbt());

        NbtCompound decimalRoot = compound("{f:1.0f,d:1.0d}");
        assertThrows(IncorrectOperationException.class,
                () -> NbtPath.parse("f").compute(decimalRoot, "div", new NbtFloat(0.0f)));
        assertThrows(IncorrectOperationException.class,
                () -> NbtPath.parse("d").compute(decimalRoot, "div", new NbtDouble(0.0)));
        assertEquals("{f:1.0f,d:1.0d}", decimalRoot.toSnbt());
    }

    @Test
    void removeHandlesMultipleIndexesAndTypedArrays() {
        NbtCompound root = compound("{a:1,arr:[0,1,2,3],bytes:[B;1b,2b,3b],nested:{x:1,y:2}}");
        assertEquals(3, NbtPath.parse("arr[0,2,-1]").remove(root));
        assertEquals("[1]", root.require("arr").toSnbt());
        assertEquals(1, NbtPath.parse("bytes[1]").remove(root));
        assertEquals("[B;1b,3b]", root.require("bytes").toSnbt());
        assertEquals(2, NbtPath.parse("nested[]").remove(root));
        assertEquals("{}", root.require("nested").toSnbt());
        assertEquals(1, NbtPath.parse("a").remove(root));
        assertFalse(root.contains("a"));
        assertEquals(0, NbtPath.parse("a").remove(root));
    }

    @Test
    void matcherIsSubsetForCompoundsStrictForScalarsAndExactForLists() {
        NbtCompound actual = compound("{user:{level:3,name:\"Steve\"},list:[1,2],flag:1b}");

        assertTrue(NbtMatcher.matches(compound("{user:{level:3}}"), actual));
        assertTrue(NbtMatcher.matches(compound("{flag:1b}"), actual));
        assertFalse(NbtMatcher.matches(compound("{flag:1}"), actual));
        assertFalse(NbtMatcher.matches(compound("{user:{missing:1}}"), actual));
        assertTrue(NbtMatcher.matches(compound("{list:[1,2]}"), actual));
        assertFalse(NbtMatcher.matches(compound("{list:[1]}"), actual));
        assertFalse(NbtMatcher.matches(compound("{list:[2,1]}"), actual));
    }
}
