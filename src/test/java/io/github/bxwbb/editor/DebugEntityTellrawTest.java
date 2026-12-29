package io.github.bxwbb.editor;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.simulate.GameContext;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DebugEntityTellrawTest {
    private static NbtCompound entity(String snbt) {
        return (NbtCompound) SnbtParser.parse(snbt);
    }

    @Test
    void buildsTellrawWithUuidEntityTypeAndPositionReplacements() {
        NbtCompound pig = entity("{id:\"minecraft:pig\",Pos:[1.5d,64.0d,-2.5d],UUID:[I;5,6,7,8]}");
        String expected = "tellraw @a [{\"text\":\"[点击传送至 "
                + "00000005-0000-0006-0000-000700000008]\",\"color\":\"green\",\"underlined\":1b,"
                + "\"click_event\":{\"action\":\"run_command\",\"command\":\"tp 1.5 64 -2.5\"},"
                + "\"hover_event\":{\"action\":\"show_text\",\"value\":["
                + "{\"selector\":\"00000005-0000-0006-0000-000700000008\"},"
                + "{\"text\":\"\\n\"},"
                + "{\"translate\":\"gui.entity_tooltip.type\",\"with\":[{\"translate\":"
                + "\"entity.minecraft.pig\"}]},"
                + "{\"text\":\"\\n00000005-0000-0006-0000-000700000008\"}]}}]";

        assertEquals(expected, DebugEntityTellraw.commandFor(pig));
        DebugStorageTree tree = DebugStorageTree.from(
                GameContext.blank().withEntities(List.of(pig)));
        assertEquals(expected, tree.entityTellrawCommandByPath(DebugStorageTree.ENTITIES_PATH + "/0"));
        assertNull(tree.entityTellrawCommandByPath(DebugStorageTree.ENTITIES_PATH + "/0/Pos"),
                "实体字段节点不应生成传送命令");
        assertNull(tree.entityTellrawCommandByPath(DebugStorageTree.ROOT_PATH));
    }

    @Test
    void supportsUuidMostLeastAndSkipsIncompleteEntities() {
        NbtCompound legacy = entity("{id:\"minecraft:player\",Pos:[0.0d,64.0d,0.0d],"
                + "UUIDMost:1L,UUIDLeast:2L}");
        String command = DebugEntityTellraw.commandFor(legacy);
        assertNotNull(command);
        assertTrue(command.contains(
                "\"text\":\"[点击传送至 00000000-0000-0001-0000-000000000002]\""), command);
        assertTrue(command.contains("\"action\":\"show_text\""), command);
        assertTrue(command.contains("\"translate\":\"entity.minecraft.player\""), command);
        assertTrue(command.contains(
                "\"text\":\"\\n00000000-0000-0001-0000-000000000002\""), command);
        assertTrue(command.contains("\"command\":\"tp 0 64 0\""), command);
        assertTrue(command.contains("\"selector\":\"00000000-0000-0001-0000-000000000002\""), command);
        assertFalse(command.contains("show_entity"),
                "show_entity 悬停在 26.3 默认客户端中不显示，应始终使用 show_text");

        assertNull(DebugEntityTellraw.commandFor(
                entity("{id:\"minecraft:pig\",Pos:[0.0d,0.0d,0.0d]}")));
        assertNull(DebugEntityTellraw.commandFor(
                entity("{Pos:[0.0d,0.0d,0.0d],UUID:[I;1,2,3,4]}")));
        assertNull(DebugEntityTellraw.commandFor(
                entity("{id:\"minecraft:pig\",UUID:[I;1,2,3,4]}")));
        assertNull(DebugEntityTellraw.commandFor(
                entity("{id:\"minecraft:pig\",Pos:[0.0d,0.0d],UUID:[I;1,2,3,4]}")));
    }
}
