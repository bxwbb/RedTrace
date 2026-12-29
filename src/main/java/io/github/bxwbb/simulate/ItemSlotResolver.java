package io.github.bxwbb.simulate;

import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtTag;

import java.util.ArrayList;
import java.util.List;

/** 从实体或方块实体的 NBT 中读取命名槽位/槽位区间内的物品。 */
final class ItemSlotResolver {
    private static final List<String> WEAPON_SLOTS = List.of("mainhand", "offhand");
    private static final List<String> ARMOR_SLOTS =
            List.of("head", "chest", "legs", "feet", "body");

    record Result(List<NbtCompound> stacks, boolean valid) {
    }

    private ItemSlotResolver() {
    }

    static Result collect(NbtCompound root, String slotText, boolean block) {
        if (root == null || slotText == null || slotText.isBlank()) {
            return invalid();
        }
        String slot = slotText.strip();
        if (slot.equals("weapon")) {
            return block ? invalid() : equipment(root, List.of("mainhand"));
        }
        if (slot.equals("weapon.*")) {
            return block ? invalid() : equipment(root, WEAPON_SLOTS);
        }
        if (slot.startsWith("weapon.")) {
            return equipmentSlot(root, slot.substring("weapon.".length()), block);
        }
        if (slot.equals("armor.*")) {
            return block ? invalid() : equipment(root, ARMOR_SLOTS);
        }
        if (slot.startsWith("armor.")) {
            return equipmentSlot(root, slot.substring("armor.".length()), block);
        }
        if (slot.equals("saddle")) {
            return block ? invalid() : equipment(root, List.of("saddle"));
        }
        if (slot.equals("contents")) {
            return inventoryLike(root, List.of(0), List.of("Inventory", "Items"));
        }
        if (slot.equals("container.*")) {
            return inventoryLike(root, range(0, 53), List.of("Items", "Inventory"));
        }
        if (slot.startsWith("container.")) {
            Integer index = parseIndex(slot.substring("container.".length()), 0, 53);
            return index == null ? invalid()
                    : inventoryLike(root, List.of(index), List.of("Items", "Inventory"));
        }
        if (slot.equals("hotbar.*")) {
            return block ? invalid() : playerInventory(root, range(0, 8), 0);
        }
        if (slot.startsWith("hotbar.")) {
            Integer index = parseIndex(slot.substring("hotbar.".length()), 0, 8);
            return block || index == null ? invalid() : playerInventory(root, List.of(index), 0);
        }
        if (slot.equals("inventory.*")) {
            return block ? invalid() : playerInventory(root, range(0, 26), 9);
        }
        if (slot.startsWith("inventory.")) {
            Integer index = parseIndex(slot.substring("inventory.".length()), 0, 26);
            return block || index == null ? invalid() : playerInventory(root, List.of(index), 9);
        }
        if (slot.equals("enderchest.*")) {
            return block ? invalid() : listSlots(root, "EnderItems", range(0, 26));
        }
        if (slot.startsWith("enderchest.")) {
            Integer index = parseIndex(slot.substring("enderchest.".length()), 0, 26);
            return block || index == null ? invalid()
                    : listSlots(root, "EnderItems", List.of(index));
        }
        if (slot.equals("mob.inventory.*")) {
            return block ? invalid()
                    : inventoryLike(root, range(0, 7), List.of("Inventory", "Items"));
        }
        if (slot.startsWith("mob.inventory.")) {
            Integer index = parseIndex(slot.substring("mob.inventory.".length()), 0, 7);
            return block || index == null ? invalid()
                    : inventoryLike(root, List.of(index), List.of("Inventory", "Items"));
        }
        if (slot.equals("horse.chest")) {
            return block ? invalid() : new Result(List.of(), true);
        }
        if (slot.equals("horse.*")) {
            return block ? invalid()
                    : inventoryLike(root, range(0, 14), List.of("Items", "Inventory"));
        }
        if (slot.startsWith("horse.")) {
            Integer index = parseIndex(slot.substring("horse.".length()), 0, 14);
            return block || index == null ? invalid()
                    : inventoryLike(root, List.of(index), List.of("Items", "Inventory"));
        }
        if (slot.equals("player.cursor")) {
            return block ? invalid() : new Result(List.of(), true);
        }
        if (slot.equals("player.crafting.*") || slot.startsWith("player.crafting.")) {
            if (block) {
                return invalid();
            }
            if (!slot.equals("player.crafting.*")) {
                if (parseIndex(slot.substring("player.crafting.".length()), 0, 3) == null) {
                    return invalid();
                }
            }
            // 玩家当前合成格不保存在实体 NBT 中，离线上下文只能确认槽位有效但没有物品。
            return new Result(List.of(), true);
        }
        throw new CommandExecutionException("不支持的槽位源：" + slot);
    }

    private static Result equipmentSlot(NbtCompound root, String key, boolean block) {
        if (block) {
            return invalid();
        }
        if (!key.equals("mainhand") && !key.equals("offhand")
                && !ARMOR_SLOTS.contains(key)) {
            return invalid();
        }
        return equipment(root, List.of(key));
    }

    private static Result equipment(NbtCompound root, List<String> keys) {
        List<NbtCompound> stacks = new ArrayList<>();
        if (root.get("equipment") instanceof NbtCompound equipment) {
            for (String key : keys) {
                if (equipment.get(key) instanceof NbtCompound stack) {
                    stacks.add(stack);
                }
            }
        }
        return new Result(List.copyOf(stacks), true);
    }

    private static Result playerInventory(NbtCompound root, List<Integer> slots, int offset) {
        List<Integer> actual = new ArrayList<>();
        for (int slot : slots) {
            actual.add(slot + offset);
        }
        return listSlots(root, "Inventory", actual);
    }

    private static Result inventoryLike(NbtCompound root, List<Integer> slots, List<String> keys) {
        for (String key : keys) {
            if (root.get(key) instanceof NbtList list) {
                return listSlots(list, slots);
            }
        }
        return new Result(List.of(), true);
    }

    private static Result listSlots(NbtCompound root, String key, List<Integer> slots) {
        if (root.get(key) instanceof NbtList list) {
            return listSlots(list, slots);
        }
        return new Result(List.of(), true);
    }

    private static Result listSlots(NbtList list, List<Integer> slots) {
        List<NbtCompound> stacks = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            if (!(list.get(i) instanceof NbtCompound stack)) {
                continue;
            }
            Integer slot = slotOf(stack);
            if (slot != null && slots.contains(slot)) {
                stacks.add(stack);
            }
        }
        return new Result(List.copyOf(stacks), true);
    }

    private static Integer slotOf(NbtCompound stack) {
        NbtTag tag = stack.get("Slot");
        if (tag instanceof NbtScalar scalar) {
            return (int) scalar.asLong();
        }
        return null;
    }

    private static Integer parseIndex(String raw, int min, int max) {
        try {
            int value = Integer.parseInt(raw);
            return value >= min && value <= max ? value : null;
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static List<Integer> range(int from, int to) {
        List<Integer> values = new ArrayList<>();
        for (int value = from; value <= to; value++) {
            values.add(value);
        }
        return List.copyOf(values);
    }

    private static Result invalid() {
        return new Result(List.of(), false);
    }
}
