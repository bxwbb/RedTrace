package io.github.bxwbb.simulate;

import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.storage.NbtCompound;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 一次函数运行所依赖的游戏状态：storage、记分板、模拟时间（tick）、游戏规则值表与实体数据列表。 */
public record GameContext(NbtStorage storage, Scoreboard scoreboard, long gameTicks,
                          Map<String, GameRuleValue> gameRules, List<NbtCompound> entities) {
    public GameContext {
        Objects.requireNonNull(storage, "storage");
        Objects.requireNonNull(scoreboard, "scoreboard");
        if (gameTicks < 0) throw new IllegalArgumentException("gameTicks must be non-negative");
        gameRules = gameRules == null ? GameRules.defaults()
                : Collections.unmodifiableMap(new LinkedHashMap<>(gameRules));
        List<NbtCompound> copiedEntities = new ArrayList<>();
        if (entities != null) {
            for (NbtCompound entity : entities) {
                copiedEntities.add(Objects.requireNonNull(entity, "entity").copy());
            }
        }
        entities = Collections.unmodifiableList(copiedEntities);
    }

    /** 兼容旧的四参数构造：实体列表为空。 */
    public GameContext(NbtStorage storage, Scoreboard scoreboard, long gameTicks,
                       Map<String, GameRuleValue> gameRules) {
        this(storage, scoreboard, gameTicks, gameRules, List.of());
    }

    /** 兼容旧的三参数构造：规则表使用 Java 26.3 默认值。 */
    public GameContext(NbtStorage storage, Scoreboard scoreboard, long gameTicks) {
        this(storage, scoreboard, gameTicks, GameRules.defaults());
    }

    public static GameContext blank() {
        return new GameContext(new NbtStorage(), new Scoreboard(), 0, GameRules.defaults(), List.of());
    }

    public GameContext copy() {
        return new GameContext(storage.copy(), scoreboard.copy(), gameTicks, gameRules, entities);
    }

    /** 每个实体都是 Minecraft Java 版实体 NBT 格式的复合标签（id、Pos、Motion、Rotation、UUID 等）。 */
    @Override
    public List<NbtCompound> entities() {
        List<NbtCompound> copies = new ArrayList<>(entities.size());
        for (NbtCompound entity : entities) copies.add(entity.copy());
        return Collections.unmodifiableList(copies);
    }

    /** 返回替换了实体列表的新上下文；列表及每个实体会深拷贝，不改变原上下文。 */
    public GameContext withEntities(List<NbtCompound> newEntities) {
        return new GameContext(storage, scoreboard, gameTicks, gameRules, newEntities);
    }

    public GameRuleValue gameRule(String name) {
        return gameRules.get(name);
    }

    /** 返回修改了指定规则值的新上下文，不改变原上下文。 */
    public GameContext withGameRule(String name, GameRuleValue value) {
        if (!GameRules.isKnown(name)) throw new IllegalArgumentException("未知的游戏规则：" + name);
        Objects.requireNonNull(value, "value");
        GameRules.Definition definition = GameRules.definition(name).orElseThrow();
        if (definition.type() != value.type()) {
            throw new IllegalArgumentException("游戏规则 " + name + " 需要 " + definition.type() + "，实际为 " + value.type());
        }
        Map<String, GameRuleValue> updated = new LinkedHashMap<>(gameRules);
        updated.put(name, value);
        return new GameContext(storage, scoreboard, gameTicks, updated, entities);
    }
}
