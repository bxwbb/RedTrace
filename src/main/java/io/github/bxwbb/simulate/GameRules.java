package io.github.bxwbb.simulate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Minecraft Java 版 26.3 的游戏规则默认表。max_command_sequence_length 仅实现函数执行链限制，
 * max_command_forks 仅在函数标签多目标调用中建模；其余规则当前均未实现。命令方块链、
 * execute as/at 等实体上下文分叉未实现。
 * 名称使用 26.x 蛇形命名；不包含基岩版独有规则。
 */
public final class GameRules {
    public record Definition(String name, String category, GameRuleType type, GameRuleValue defaultValue) {
        public String displayDefault() {
            return defaultValue.toString();
        }
    }

    private static final List<Definition> DEFINITIONS;
    private static final Map<String, Definition> BY_NAME;
    private static final Map<String, GameRuleValue> DEFAULTS;

    static {
        List<Definition> definitions = new ArrayList<>();
        // Chat
        bool(definitions, "Chat", "command_block_output", true); // 未实现（仅登记，不生效）
        bool(definitions, "Chat", "log_admin_commands", true); // 未实现（仅登记，不生效）
        bool(definitions, "Chat", "send_command_feedback", true); // 未实现（仅登记，不生效）
        bool(definitions, "Chat", "show_advancement_messages", true); // 未实现（仅登记，不生效）
        bool(definitions, "Chat", "show_death_messages", true); // 未实现（仅登记，不生效）
        // Drops
        bool(definitions, "Drops", "block_drops", true); // 未实现（仅登记，不生效）
        bool(definitions, "Drops", "block_explosion_drop_decay", true); // 未实现（仅登记，不生效）
        bool(definitions, "Drops", "entity_drops", true); // 未实现（仅登记，不生效）
        bool(definitions, "Drops", "mob_drops", true); // 未实现（仅登记，不生效）
        bool(definitions, "Drops", "mob_explosion_drop_decay", true); // 未实现（仅登记，不生效）
        bool(definitions, "Drops", "projectiles_can_break_blocks", true); // 未实现（仅登记，不生效）
        bool(definitions, "Drops", "tnt_explosion_drop_decay", false); // 未实现（仅登记，不生效）
        // Miscellaneous
        bool(definitions, "Miscellaneous", "command_blocks_work", true); // 未实现（仅登记，不生效）
        bool(definitions, "Miscellaneous", "global_sound_events", true); // 未实现（仅登记，不生效）
        integer(definitions, "Miscellaneous", "max_block_modifications", 32768); // 未实现（仅登记，不生效）
        integer(definitions, "Miscellaneous", "max_command_forks", 65536); // 仅实现函数标签多目标调用的上下文计数（execute as 等未实现）
        integer(definitions, "Miscellaneous", "max_command_sequence_length", 65536); // 仅实现函数执行链限制（命令方块链未实现）
        integer(definitions, "Miscellaneous", "max_minecart_speed", 8); // 未实现（仅登记，不生效）
        bool(definitions, "Miscellaneous", "reduced_debug_info", false); // 未实现（仅登记，不生效）
        bool(definitions, "Miscellaneous", "tnt_explodes", true); // 未实现（仅登记，不生效）
        // Mobs
        bool(definitions, "Mobs", "forgive_dead_players", true); // 未实现（仅登记，不生效）
        integer(definitions, "Mobs", "max_entity_cramming", 24); // 未实现（仅登记，不生效）
        bool(definitions, "Mobs", "mob_griefing", true); // 未实现（仅登记，不生效）
        bool(definitions, "Mobs", "raids", true); // 未实现（仅登记，不生效）
        bool(definitions, "Mobs", "universal_anger", false); // 未实现（仅登记，不生效）
        // Player
        bool(definitions, "Player", "allow_entering_nether_using_portals", true); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "drowning_damage", true); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "elytra_movement_check", true); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "ender_pearls_vanish_on_death", true); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "fall_damage", true); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "fire_damage", true); // 未实现（仅登记，不生效）
        integer(definitions, "Player", "fire_spread_radius_around_player", 128); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "freeze_damage", true); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "immediate_respawn", false); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "keep_inventory", false); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "limited_crafting", false); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "locator_bar", true); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "natural_health_regeneration", true); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "player_movement_check", true); // 未实现（仅登记，不生效）
        integer(definitions, "Player", "players_nether_portal_creative_delay", 0); // 未实现（仅登记，不生效）
        integer(definitions, "Player", "players_nether_portal_default_delay", 80); // 未实现（仅登记，不生效）
        integer(definitions, "Player", "players_sleeping_percentage", 100); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "pvp", true); // 未实现（仅登记，不生效）
        integer(definitions, "Player", "respawn_radius", 10); // 未实现（仅登记，不生效）
        bool(definitions, "Player", "spectators_generate_chunks", true); // 未实现（仅登记，不生效）
        // Spawning
        bool(definitions, "Spawning", "spawn_mobs", true); // 未实现（仅登记，不生效）
        bool(definitions, "Spawning", "spawn_monsters", true); // 未实现（仅登记，不生效）
        bool(definitions, "Spawning", "spawn_patrols", true); // 未实现（仅登记，不生效）
        bool(definitions, "Spawning", "spawn_phantoms", true); // 未实现（仅登记，不生效）
        bool(definitions, "Spawning", "spawn_wandering_traders", true); // 未实现（仅登记，不生效）
        bool(definitions, "Spawning", "spawn_wardens", true); // 未实现（仅登记，不生效）
        bool(definitions, "Spawning", "spawner_blocks_work", true); // 未实现（仅登记，不生效）
        // World Updates
        bool(definitions, "World Updates", "advance_time", true); // 未实现（仅登记，不生效）
        bool(definitions, "World Updates", "advance_weather", true); // 未实现（仅登记，不生效）
        bool(definitions, "World Updates", "lava_source_conversion", false); // 未实现（仅登记，不生效）
        integer(definitions, "World Updates", "max_snow_accumulation_height", 1); // 未实现（仅登记，不生效）
        integer(definitions, "World Updates", "random_tick_speed", 3); // 未实现（仅登记，不生效）
        bool(definitions, "World Updates", "spread_vines", true); // 未实现（仅登记，不生效）
        bool(definitions, "World Updates", "water_source_conversion", true); // 未实现（仅登记，不生效）
        DEFINITIONS = List.copyOf(definitions);
        Map<String, Definition> byName = new LinkedHashMap<>();
        Map<String, GameRuleValue> defaults = new LinkedHashMap<>();
        for (Definition definition : DEFINITIONS) {
            byName.put(definition.name(), definition);
            defaults.put(definition.name(), definition.defaultValue());
        }
        BY_NAME = Collections.unmodifiableMap(byName);
        DEFAULTS = Collections.unmodifiableMap(defaults);
    }

    private GameRules() {
    }

    private static void bool(List<Definition> target, String category, String name, boolean defaultValue) {
        target.add(new Definition(name, category, GameRuleType.BOOLEAN, GameRuleValue.of(defaultValue)));
    }

    private static void integer(List<Definition> target, String category, String name, int defaultValue) {
        target.add(new Definition(name, category, GameRuleType.INTEGER, GameRuleValue.of(defaultValue)));
    }

    /** 全部 Java 版 26.3 游戏规则定义（名称、分类、类型、默认值）。 */
    public static List<Definition> definitions() {
        return DEFINITIONS;
    }

    public static Optional<Definition> definition(String name) {
        return Optional.ofNullable(BY_NAME.get(name));
    }

    /** 全部规则的默认当前值，按规则表顺序。 */
    public static Map<String, GameRuleValue> defaults() {
        return DEFAULTS;
    }

    public static boolean isKnown(String name) {
        return BY_NAME.containsKey(name);
    }
}
