package io.github.bxwbb.simulate;

import io.github.bxwbb.storage.NbtByte;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;

import java.util.Map;
import java.util.Set;

/**
 * Java 版 26.3 实体 NBT {@code active_effects} 的模拟：加入、MobEffectInstance.update 合并语义
 * （包括隐藏效果）、清除以及状态效果 ID 和生物类型判断。
 */
final class MobEffectNbt {
    static final String ACTIVE_EFFECTS = "active_effects";
    static final int INFINITE_DURATION = -1;

    /** 26.3 内置的 minecraft:mob_effect 注册项（不含 26.4 才加入的效果标签）。 */
    private static final Set<String> VANILLA_EFFECTS = Set.of(
            "speed", "slowness", "haste", "mining_fatigue", "strength", "instant_health",
            "instant_damage", "jump_boost", "nausea", "regeneration", "resistance",
            "fire_resistance", "water_breathing", "invisibility", "blindness", "night_vision",
            "hunger", "weakness", "poison", "wither", "health_boost", "absorption", "saturation",
            "glowing", "levitation", "luck", "unluck", "slow_falling", "conduit_power",
            "dolphins_grace", "bad_omen", "hero_of_the_village", "darkness", "trial_omen",
            "raid_omen", "wind_charged", "weaving", "oozing", "infested",
            "breath_of_the_nautilus");

    /** 仅这三个效果在 <seconds> 参数中直接使用游戏刻；省略时默认 1 刻。 */
    private static final Set<String> INSTANTANEOUS_EFFECTS = Set.of(
            "instant_health", "instant_damage", "saturation");

    /** 26.3 中 addEffect 直接返回 false 的原版实体类型：免疫全部状态效果。 */
    private static final Set<String> FULLY_IMMUNE_ENTITIES = Set.of(
            "minecraft:wither", "minecraft:ender_dragon");

    /** 26.3 中通过 canBeAffected 覆写免疫特定效果的原版实体类型。 */
    private static final Map<String, Set<String>> ENTITY_EFFECT_IMMUNITIES = Map.of(
            "minecraft:spider", Set.of("minecraft:poison"),
            "minecraft:cave_spider", Set.of("minecraft:poison"),
            "minecraft:nautilus", Set.of("minecraft:poison"),
            "minecraft:zombie_nautilus", Set.of("minecraft:poison"),
            "minecraft:wither_skeleton", Set.of("minecraft:wither"),
            "minecraft:parched", Set.of("minecraft:weakness"));

    /** 不代表生物（LivingEntity）的原版实体类型；effect 会忽略这些目标。 */
    private static final Set<String> NON_LIVING_ENTITIES = Set.of(
            "area_effect_cloud", "arrow", "block_display", "item_display", "text_display",
            "boat", "chest_boat", "bamboo_raft", "bamboo_chest_raft",
            "oak_boat", "oak_chest_boat", "spruce_boat", "spruce_chest_boat",
            "birch_boat", "birch_chest_boat", "jungle_boat", "jungle_chest_boat",
            "acacia_boat", "acacia_chest_boat", "dark_oak_boat", "dark_oak_chest_boat",
            "mangrove_boat", "mangrove_chest_boat", "cherry_boat", "cherry_chest_boat",
            "pale_oak_boat", "pale_oak_chest_boat", "poplar_boat", "poplar_chest_boat",
            "minecart", "chest_minecart", "command_block_minecart", "furnace_minecart",
            "hopper_minecart", "spawner_minecart", "tnt_minecart",
            "breeze_wind_charge", "wind_charge", "dragon_fireball", "fireball",
            "small_fireball", "wither_skull", "llama_spit",
            "egg", "end_crystal", "ender_pearl", "evoker_fangs", "experience_bottle",
            "experience_orb", "eye_of_ender", "firework_rocket", "fishing_bobber",
            "glow_item_frame", "item_frame", "painting", "item", "leash_knot",
            "lightning_bolt", "lingering_potion", "potion", "splash_potion",
            "interaction", "marker", "ominous_item_spawner", "shulker_bullet", "snowball",
            "spectral_arrow", "tnt", "trident", "falling_block", "falling_block_type",
            "cushion");

    private MobEffectNbt() {
    }

    /** 接受可省略 minecraft: 前缀的 26.3 内置效果 ID。 */
    static String normalizeEffectId(String raw) {
        String id = raw == null ? "" : raw.strip();
        if (id.isEmpty()) {
            throw new CommandExecutionException("effect 需要状态效果");
        }
        if (id.indexOf(':') < 0) {
            id = "minecraft:" + id;
        }
        String path = id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : null;
        if (path == null || !VANILLA_EFFECTS.contains(path)) {
            throw new CommandExecutionException("未知的状态效果：" + raw);
        }
        return id;
    }

    /** 26.3 的全部内置状态效果 ID（不含 minecraft: 前缀）。 */
    static Set<String> vanillaEffectIds() {
        return VANILLA_EFFECTS;
    }

    static boolean isInstantaneous(String effectId) {
        return effectId.startsWith("minecraft:")
                && INSTANTANEOUS_EFFECTS.contains(effectId.substring("minecraft:".length()));
    }

    /** 把实体 NBT 类型统一为带 minecraft: 的 ID；缺少 id 时返回 null。 */
    static String normalizedEntityType(NbtCompound entity) {
        if (entity.get("id") instanceof NbtString id && !id.value().isBlank()) {
            String value = id.value();
            return value.indexOf(':') < 0 ? "minecraft:" + value : value;
        }
        return null;
    }

    static boolean isLivingEntity(NbtCompound entity) {
        String type = normalizedEntityType(entity);
        if (type == null || !type.startsWith("minecraft:")) {
            return true;
        }
        return !NON_LIVING_ENTITIES.contains(type.substring("minecraft:".length()));
    }

    /** LivingEntity.canBeAffected() 使用的实体类型免疫标签；普通效果返回 null。 */
    static String immunityTag(String effectId) {
        return switch (effectId) {
            case "minecraft:poison", "minecraft:regeneration" ->
                    "minecraft:ignores_poison_and_regen";
            case "minecraft:infested" -> "minecraft:immune_to_infested";
            case "minecraft:oozing" -> "minecraft:immune_to_oozing";
            default -> null;
        };
    }

    /** 实体类型本身带来的免疫（不含实体类型标签规则）；参数为带 minecraft: 的实体类型 ID。 */
    static boolean isImmuneByType(String entityType, String effectId) {
        return FULLY_IMMUNE_ENTITIES.contains(entityType)
                || ENTITY_EFFECT_IMMUNITIES.getOrDefault(entityType, Set.of()).contains(effectId);
    }

    /** 模拟 LivingEntity.addEffect：返回效果是否新加入或实际更新。 */
    static boolean give(NbtCompound entity, String effectId, int duration, int amplifier,
                        boolean hideParticles) {
        NbtList effects = activeEffectsForWrite(entity);
        boolean visible = !hideParticles;
        for (int i = 0; i < effects.size(); i++) {
            if (!(effects.get(i) instanceof NbtCompound entry)) {
                continue;
            }
            String storedId = storedEffectId(entry);
            if (!effectId.equals(storedId)) {
                continue;
            }
            Instance current = Instance.load(entry);
            Instance incoming = Instance.command(duration, amplifier, visible);
            boolean changed = current.update(incoming);
            effects.set(i, current.save(effectId, false));
            return changed;
        }
        effects.addLast(Instance.command(duration, amplifier, visible).save(effectId, false));
        return true;
    }

    static boolean clearAll(NbtCompound entity) {
        NbtTag value = entity.get(ACTIVE_EFFECTS);
        if (!(value instanceof NbtList list) || list.isEmpty()) {
            return false;
        }
        entity.remove(ACTIVE_EFFECTS);
        return true;
    }

    static boolean clear(NbtCompound entity, String effectId) {
        NbtTag value = entity.get(ACTIVE_EFFECTS);
        if (!(value instanceof NbtList list) || list.isEmpty()) {
            return false;
        }
        NbtList remaining = new NbtList();
        boolean removed = false;
        for (int i = 0; i < list.size(); i++) {
            NbtTag entry = list.get(i);
            if (entry instanceof NbtCompound compound && effectId.equals(storedEffectId(compound))) {
                removed = true;
            } else {
                remaining.addLast(entry.copy());
            }
        }
        if (!removed) {
            return false;
        }
        if (remaining.isEmpty()) {
            entity.remove(ACTIVE_EFFECTS);
        } else {
            entity.put(ACTIVE_EFFECTS, remaining);
        }
        return true;
    }

    private static NbtList activeEffectsForWrite(NbtCompound entity) {
        NbtTag value = entity.get(ACTIVE_EFFECTS);
        if (value instanceof NbtList list) {
            return list;
        }
        NbtList list = new NbtList();
        entity.put(ACTIVE_EFFECTS, list);
        return list;
    }

    private static String storedEffectId(NbtCompound entry) {
        if (entry.get("id") instanceof NbtString id) {
            String value = id.value();
            return value.indexOf(':') < 0 ? "minecraft:" + value : value;
        }
        return null;
    }

    /** MobEffectInstance 的可变内存模型；hidden 对应 NBT 中不带 id 的 hidden_effect。 */
    private static final class Instance {
        private int amplifier;
        private int duration;
        private boolean ambient;
        private boolean visible;
        private boolean showIcon;
        private Instance hidden;

        private static Instance command(int duration, int amplifier, boolean visible) {
            Instance instance = new Instance();
            instance.duration = duration;
            instance.amplifier = amplifier;
            instance.visible = visible;
            instance.showIcon = visible;
            return instance;
        }

        private static Instance load(NbtCompound entry) {
            Instance instance = new Instance();
            instance.amplifier = readAmplifier(entry.get("amplifier"));
            instance.duration = readInt(entry.get("duration"), 0);
            instance.ambient = readBoolean(entry.get("ambient"), false);
            instance.visible = readBoolean(entry.get("show_particles"), true);
            instance.showIcon = readBoolean(entry.get("show_icon"), instance.visible);
            if (entry.get("hidden_effect") instanceof NbtCompound hiddenEffect) {
                instance.hidden = load(hiddenEffect);
            }
            return instance;
        }

        private Instance copy() {
            Instance copy = new Instance();
            copy.amplifier = amplifier;
            copy.duration = duration;
            copy.ambient = ambient;
            copy.visible = visible;
            copy.showIcon = showIcon;
            copy.hidden = hidden == null ? null : hidden.copy();
            return copy;
        }

        /** 与 MobEffectInstance.update 相同的合并、隐藏效果和更新标志逻辑。 */
        private boolean update(Instance incoming) {
            boolean changed = false;
            if (incoming.amplifier > amplifier) {
                if (incoming.isShorterDurationThan(this)) {
                    Instance oldHidden = hidden;
                    hidden = copy();
                    hidden.hidden = oldHidden;
                }
                amplifier = incoming.amplifier;
                duration = incoming.duration;
                changed = true;
            } else if (isShorterDurationThan(incoming)) {
                if (incoming.amplifier == amplifier) {
                    duration = incoming.duration;
                    changed = true;
                } else if (hidden == null) {
                    hidden = incoming.copy();
                } else {
                    hidden.update(incoming);
                }
            }
            if ((!incoming.ambient && ambient) || changed) {
                ambient = incoming.ambient;
                changed = true;
            }
            if (incoming.visible != visible) {
                visible = incoming.visible;
                changed = true;
            }
            if (incoming.showIcon != showIcon) {
                showIcon = incoming.showIcon;
                changed = true;
            }
            return changed;
        }

        private boolean isShorterDurationThan(Instance other) {
            if (duration == INFINITE_DURATION) {
                return false;
            }
            if (duration < other.duration) {
                return true;
            }
            return other.duration == INFINITE_DURATION;
        }

        private NbtCompound save(String effectId, boolean hiddenEffect) {
            NbtCompound compound = new NbtCompound();
            if (duration != 0) {
                compound.put("duration", new NbtInt(duration));
            }
            compound.put("show_icon", new NbtByte((byte) (showIcon ? 1 : 0)));
            if (hidden != null) {
                compound.put("hidden_effect", hidden.save(null, true));
            }
            if (amplifier != 0) {
                compound.put("amplifier", new NbtByte((byte) amplifier));
            }
            if (!hiddenEffect && effectId != null) {
                compound.put("id", new NbtString(effectId));
            }
            if (!visible) {
                compound.put("show_particles", new NbtByte((byte) 0));
            }
            if (ambient) {
                compound.put("ambient", new NbtByte((byte) 1));
            }
            return compound;
        }

        private static int readAmplifier(NbtTag tag) {
            if (tag instanceof NbtByte value) {
                return value.value() & 0xff;
            }
            return readInt(tag, 0);
        }

        private static int readInt(NbtTag tag, int fallback) {
            if (tag instanceof NbtScalar scalar && !(tag instanceof NbtString)) {
                long value = scalar.asLong();
                if (value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE) {
                    return (int) value;
                }
            }
            return fallback;
        }

        private static boolean readBoolean(NbtTag tag, boolean fallback) {
            if (tag instanceof NbtScalar scalar && !(tag instanceof NbtString)) {
                return scalar.asLong() != 0;
            }
            return fallback;
        }
    }
}
