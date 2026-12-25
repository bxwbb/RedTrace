package io.github.bxwbb.debug;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageChangeFormatterTest {

    private static StorageMutation only(List<StorageMutation> mutations, String path) {
        List<StorageMutation> matched = mutations.stream().filter(m -> m.path().equals(path)).toList();
        assertEquals(1, matched.size(), "应恰好有一条路径为 " + path + " 的变化：" + mutations);
        return matched.getFirst();
    }

    @Test
    void mutationsCarryTreePathsAndDeepOldNewValuesForModifyAddNestedAndListAppend() {
        NbtStorage before = new NbtStorage();
        NbtCompound demo = before.root("demo:data");
        demo.put("n", new NbtInt(1));
        demo.put("nested", SnbtParser.parse("{a:1,b:2}"));
        demo.put("list", SnbtParser.parse("[1,2]"));
        demo.put("special/key[0]", new NbtString("old"));
        before.root("other:data").put("same", new NbtInt(7));

        NbtStorage after = before.copy();
        NbtCompound changed = after.findRoot("demo:data");
        assertNotNull(changed);
        changed.put("n", new NbtInt(3));
        ((NbtCompound) changed.require("nested")).put("a", new NbtInt(10));
        ((NbtList) changed.require("list")).addLast(new NbtInt(3));
        changed.put("added", SnbtParser.parse("[B;1b,2b]"));
        changed.put("special/key[0]", new NbtString("new"));

        List<StorageMutation> mutations = StorageChangeFormatter.mutations(before, after);
        StorageMutation n = only(mutations, "$/demo:data/n");
        assertEquals(new NbtInt(1), n.oldValue());
        assertEquals(new NbtInt(3), n.newValue());

        StorageMutation nested = only(mutations, "$/demo:data/nested/a");
        assertEquals(new NbtInt(1), nested.oldValue());
        assertEquals(new NbtInt(10), nested.newValue());
        assertTrue(mutations.stream().noneMatch(m -> m.path().equals("$/demo:data/nested")),
                "仅子键变化时不应把父复合标签当成直接变化");

        StorageMutation appended = only(mutations, "$/demo:data/list[2]");
        assertNull(appended.oldValue());
        assertTrue(appended.added());
        assertEquals(new NbtInt(3), appended.newValue());

        StorageMutation added = only(mutations, "$/demo:data/added");
        assertTrue(added.added());
        assertEquals("[B;1b,2b]", added.newValue().toSnbt());

        StorageMutation special = only(mutations, "$/demo:data/special\\/key\\[0\\]");
        assertEquals(new NbtString("old"), special.oldValue());
        assertEquals(new NbtString("new"), special.newValue());

        assertTrue(mutations.stream().noneMatch(m -> m.path().contains("other:data")),
                "未变化的 storage 不应产生 mutation");
        assertFalse(mutations.isEmpty());
    }

    @Test
    void removingAKeyOrListElementAlsoMarksTheRemainingParentWithItsOldAndNewValue() {
        NbtStorage before = new NbtStorage();
        NbtCompound demo = before.root("demo:data");
        demo.put("gone", new NbtInt(9));
        demo.put("keep", new NbtInt(1));
        demo.put("list", SnbtParser.parse("[1,2]"));
        NbtStorage after = before.copy();

        NbtCompound changed = after.findRoot("demo:data");
        changed.remove("gone");
        ((NbtList) changed.require("list")).remove(1);
        List<StorageMutation> mutations = StorageChangeFormatter.mutations(before, after);

        StorageMutation removedLeaf = only(mutations, "$/demo:data/gone");
        assertEquals(new NbtInt(9), removedLeaf.oldValue());
        assertNull(removedLeaf.newValue());
        assertTrue(removedLeaf.removed());

        StorageMutation parent = only(mutations, "$/demo:data");
        assertEquals("{gone:9,keep:1,list:[1,2]}", parent.oldValue().toSnbt());
        assertEquals("{keep:1,list:[1]}", parent.newValue().toSnbt());

        StorageMutation removedListItem = only(mutations, "$/demo:data/list[1]");
        assertEquals(new NbtInt(2), removedListItem.oldValue());
        assertNull(removedListItem.newValue());
        StorageMutation listParent = only(mutations, "$/demo:data/list");
        assertEquals("[1,2]", listParent.oldValue().toSnbt());
        assertEquals("[1]", listParent.newValue().toSnbt());

        List<String> summary = StorageChangeFormatter.summarize(before, after);
        assertTrue(summary.stream().anyMatch(line -> line.contains("删除")), () -> "summary=" + summary);
    }

    @Test
    void newlyCreatedStorageMarksItsAddedTopLevelChildrenAndCopiesValues() {
        NbtStorage before = new NbtStorage();
        NbtStorage after = new NbtStorage();
        NbtCompound root = after.root("new:store");
        root.put("n", new NbtInt(1));
        root.put("nested", SnbtParser.parse("{v:2}"));

        List<StorageMutation> mutations = StorageChangeFormatter.mutations(before, after);
        assertEquals(List.of("$/new:store/n", "$/new:store/nested", "$/new:store/nested/v"),
                mutations.stream().map(StorageMutation::path).toList());
        StorageMutation n = only(mutations, "$/new:store/n");
        assertNull(n.oldValue());
        assertEquals(new NbtInt(1), n.newValue());
        StorageMutation nested = only(mutations, "$/new:store/nested");
        assertTrue(nested.added());
        assertEquals("{v:2}", nested.newValue().toSnbt());
        StorageMutation nestedChild = only(mutations, "$/new:store/nested/v");
        assertTrue(nestedChild.added());
        assertNull(nestedChild.oldValue());
        assertEquals(new NbtInt(2), nestedChild.newValue());

        // StorageMutation 保存深拷贝，外部修改 after 中原始标签不会污染事件数据。
        NbtTag originalN = root.require("n");
        assertEquals(new NbtInt(1), originalN);
        root.put("n", new NbtInt(99));
        assertEquals(new NbtInt(1), n.newValue());
    }

    @Test
    void newlyAddedCompoundMarksItsNestedStringChildAsChangedWithItsOwnValue() {
        NbtStorage before = new NbtStorage();
        before.root("minecraft:__memory__").put("old", new NbtInt(1));
        NbtStorage after = before.copy();
        ((NbtCompound) after.findRoot("minecraft:__memory__")).put("new_class",
                SnbtParser.parse("{class:\"io.github.bxwbb.text.Test\"}"));

        List<StorageMutation> mutations = StorageChangeFormatter.mutations(before, after);
        StorageMutation parent = only(mutations, "$/minecraft:__memory__/new_class");
        assertTrue(parent.added());
        assertEquals("{class:\"io.github.bxwbb.text.Test\"}", parent.newValue().toSnbt());
        StorageMutation child = only(mutations, "$/minecraft:__memory__/new_class/class");
        assertTrue(child.added(), "新加入复合标签里的 class 子标签同样应被当作新增变化");
        assertNull(child.oldValue());
        assertEquals(new NbtString("io.github.bxwbb.text.Test"), child.newValue());
        assertTrue(mutations.stream().noneMatch(m -> m.path().equals("$/minecraft:__memory__/old")),
                "未受影响的 old 标签不应被标为变化");
    }
}
