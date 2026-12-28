package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.simulate.Scoreboard;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DebugStorageTreeTest {

    @TempDir
    Path tempDir;

    private EditorLocalization.Snapshot localizationSnapshot;

    @BeforeEach
    void setUp() {
        localizationSnapshot = EditorLocalization.snapshot();
        EditorLocalization.initialize(tempDir, Locale.SIMPLIFIED_CHINESE);
    }

    @AfterEach
    void tearDown() {
        EditorLocalization.restore(localizationSnapshot);
    }

    private static List<String> labels(DebugStorageTree tree, Set<String> expanded) {
        return tree.visibleRows(expanded).stream().map(DebugStorageTree.Row::label).toList();
    }

    @Test
    void snapshotsStoragesCompoundsListsAndArraysWithStableNamesAndExpansionState() {
        NbtStorage storage = new NbtStorage();
        NbtCompound memory = storage.root("minecraft:__memory__");
        memory.put("stack", SnbtParser.parse("[[],{x:1}]"));
        memory.put("flag", new NbtInt(2));
        storage.root("alpha:data").put("count", new NbtInt(3));

        DebugStorageTree tree = DebugStorageTree.from(storage);
        assertEquals(List.of("存储"), labels(tree, Set.of()));
        DebugStorageTree.Row collapsedRoot = tree.visibleRows(Set.of()).getFirst();
        assertTrue(collapsedRoot.hasChildren());
        assertFalse(collapsedRoot.expanded());

        Set<String> expanded = new HashSet<>();
        expanded.add(DebugStorageTree.ROOT_PATH);
        List<DebugStorageTree.Row> rootExpanded = tree.visibleRows(expanded);
        assertEquals(List.of("存储", "alpha:data", "minecraft:__memory__"),
                rootExpanded.stream().map(DebugStorageTree.Row::label).toList());
        assertTrue(rootExpanded.getFirst().expanded());
        assertEquals(List.of(0, 1, 1), rootExpanded.stream().map(DebugStorageTree.Row::depth).toList());
        assertTrue(rootExpanded.get(1).hasChildren());
        assertTrue(rootExpanded.get(2).hasChildren());

        expanded.add("$/minecraft:__memory__");
        List<DebugStorageTree.Row> memoryExpanded = tree.visibleRows(expanded);
        assertEquals(List.of("存储", "alpha:data", "minecraft:__memory__", "stack", "flag"),
                memoryExpanded.stream().map(DebugStorageTree.Row::label).toList());
        assertEquals(List.of(0, 1, 1, 2, 2), memoryExpanded.stream().map(DebugStorageTree.Row::depth).toList());
        assertTrue(memoryExpanded.get(3).hasChildren());
        assertFalse(memoryExpanded.get(4).hasChildren());
        assertEquals("$/minecraft:__memory__/flag", memoryExpanded.get(4).path());

        expanded.add("$/minecraft:__memory__/stack");
        List<DebugStorageTree.Row> stackExpanded = tree.visibleRows(expanded);
        assertEquals(List.of("存储", "alpha:data", "minecraft:__memory__", "stack", "[0]", "[1]", "flag"),
                stackExpanded.stream().map(DebugStorageTree.Row::label).toList());
        assertEquals(List.of(0, 1, 1, 2, 3, 3, 2),
                stackExpanded.stream().map(DebugStorageTree.Row::depth).toList());
        assertFalse(stackExpanded.get(4).hasChildren());
        assertTrue(stackExpanded.get(5).hasChildren());

        expanded.add("$/minecraft:__memory__/stack[1]");
        List<DebugStorageTree.Row> nestedExpanded = tree.visibleRows(expanded);
        assertEquals(List.of("存储", "alpha:data", "minecraft:__memory__", "stack", "[0]", "[1]", "x", "flag"),
                nestedExpanded.stream().map(DebugStorageTree.Row::label).toList());
        assertEquals(List.of(0, 1, 1, 2, 3, 3, 4, 2),
                nestedExpanded.stream().map(DebugStorageTree.Row::depth).toList());
        assertFalse(nestedExpanded.get(6).hasChildren());
        assertEquals("$/minecraft:__memory__/stack[1]/x", nestedExpanded.get(6).path());

        expanded.remove("$/minecraft:__memory__/stack");
        List<String> collapsedStack = labels(tree, expanded);
        assertEquals(List.of("存储", "alpha:data", "minecraft:__memory__", "stack", "flag"), collapsedStack);
    }

    @Test
    void emptyStorageStillHasSelectableRootAndSpecialKeysRoundTripAsExpansionIds() {
        DebugStorageTree empty = DebugStorageTree.from(new NbtStorage());
        assertEquals(List.of("存储"), labels(empty, Set.of()));
        assertFalse(empty.visibleRows(Set.of()).getFirst().hasChildren());

        NbtStorage storage = new NbtStorage();
        NbtCompound root = storage.root("demo:data");
        root.put("a/b[c]", SnbtParser.parse("{v:1}"));
        DebugStorageTree tree = DebugStorageTree.from(storage);
        Set<String> expanded = new HashSet<>();
        expanded.add(DebugStorageTree.ROOT_PATH);
        expanded.add("$/demo:data");
        DebugStorageTree.Row escaped = tree.visibleRows(expanded).stream()
                .filter(row -> row.label().equals("a/b[c]")).findFirst().orElseThrow();
        assertTrue(escaped.hasChildren());
        assertEquals("$/demo:data/a\\/b\\[c\\]", escaped.path());
        expanded.add(escaped.path());
        assertTrue(tree.visibleRows(expanded).stream().anyMatch(row -> row.label().equals("v")));
    }

    @Test
    void assignsAllTwelveNbtTagTypesIncludingStorageRootsAndTypedArrays() {
        NbtStorage storage = new NbtStorage();
        NbtCompound types = storage.root("types:all");
        types.put("myByte", SnbtParser.parse("1b"));
        types.put("myShort", SnbtParser.parse("2s"));
        types.put("myInt", SnbtParser.parse("3"));
        types.put("myLong", SnbtParser.parse("4L"));
        types.put("myFloat", SnbtParser.parse("1.5"));
        types.put("myDouble", SnbtParser.parse("2.5d"));
        types.put("myByteArray", SnbtParser.parse("[B;1b,2b]"));
        types.put("myIntArray", SnbtParser.parse("[I;1,2]"));
        types.put("myLongArray", SnbtParser.parse("[L;1L,2L]"));
        types.put("myList", SnbtParser.parse("[1,\"x\"]"));
        types.put("myString", SnbtParser.parse("\"hi\""));
        types.put("myCompound", SnbtParser.parse("{child:1}"));

        DebugStorageTree tree = DebugStorageTree.from(storage);
        Set<String> expanded = new HashSet<>();
        expanded.add(DebugStorageTree.ROOT_PATH);
        expanded.add("$/types:all");
        List<DebugStorageTree.Row> rows = tree.visibleRows(expanded);
        DebugStorageTree.Row root = rows.getFirst();
        assertEquals("存储", root.label());
        assertEquals(DebugStorageTree.TagType.COMPOUND, root.type());
        DebugStorageTree.Row storageRow = rows.get(1);
        assertEquals("types:all", storageRow.label());
        assertEquals(DebugStorageTree.TagType.COMPOUND, storageRow.type());

        var expected = new java.util.LinkedHashMap<String, DebugStorageTree.TagType>();
        expected.put("myByte", DebugStorageTree.TagType.BYTE);
        expected.put("myShort", DebugStorageTree.TagType.SHORT);
        expected.put("myInt", DebugStorageTree.TagType.INT);
        expected.put("myLong", DebugStorageTree.TagType.LONG);
        expected.put("myFloat", DebugStorageTree.TagType.FLOAT);
        expected.put("myDouble", DebugStorageTree.TagType.DOUBLE);
        expected.put("myByteArray", DebugStorageTree.TagType.BYTE_ARRAY);
        expected.put("myIntArray", DebugStorageTree.TagType.INT_ARRAY);
        expected.put("myLongArray", DebugStorageTree.TagType.LONG_ARRAY);
        expected.put("myList", DebugStorageTree.TagType.LIST);
        expected.put("myString", DebugStorageTree.TagType.STRING);
        expected.put("myCompound", DebugStorageTree.TagType.COMPOUND);
        List<DebugStorageTree.Row> children = rows.subList(2, rows.size());
        assertEquals(List.copyOf(expected.keySet()), children.stream().map(DebugStorageTree.Row::label).toList());
        for (int i = 0; i < children.size(); i++) {
            assertEquals(expected.get(children.get(i).label()), children.get(i).type(),
                    "类型不匹配：" + children.get(i).label());
        }
    }

    @Test
    void scoreboardNodeShowsObjectivesHoldersAndScoresUnderRoot() {
        NbtStorage storage = new NbtStorage();
        storage.root("t:d").put("n", new NbtInt(1));
        Scoreboard scoreboard = new Scoreboard();
        scoreboard.addObjective("pts", "dummy");
        scoreboard.addObjective("empty", "dummy");
        scoreboard.set("Bob", "pts", 3);
        scoreboard.set("Alice", "pts", 12);

        DebugStorageTree tree = DebugStorageTree.from(storage, scoreboard);
        Set<String> expanded = new HashSet<>(Set.of(
                DebugStorageTree.ROOT_PATH,
                DebugStorageTree.SCOREBOARD_PATH,
                DebugStorageTree.SCOREBOARD_PATH + "/pts",
                DebugStorageTree.SCOREBOARD_PATH + "/empty"));
        List<DebugStorageTree.Row> rows = tree.visibleRows(expanded);
        assertEquals(List.of("存储", "t:d", "计分板", "pts [dummy]", "Alice", "Bob", "empty [dummy]"),
                rows.stream().map(DebugStorageTree.Row::label).toList());
        assertEquals(DebugStorageTree.TagType.COMPOUND, rows.get(2).type());
        assertEquals(1, rows.get(2).depth());
        assertEquals(2, rows.get(3).depth());
        assertEquals(DebugStorageTree.TagType.INT, rows.get(4).type());
        assertEquals("12", rows.get(4).valueText());
        assertEquals("3", rows.get(5).valueText());
        assertTrue(rows.get(6).hasChildren() == false);
        assertFalse(DebugStorageTree.from(storage).visibleRows(expanded).stream()
                .anyMatch(row -> row.label().equals("计分板")));
    }
}
