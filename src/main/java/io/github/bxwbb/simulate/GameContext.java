package io.github.bxwbb.simulate;

import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.storage.NbtCompound;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 一次函数运行所依赖的游戏状态：storage、记分板、模拟时间（tick）、游戏规则值表、实体数据列表与维度定义列表。 */
public record GameContext(NbtStorage storage, Scoreboard scoreboard, long gameTicks,
                          Map<String, GameRuleValue> gameRules, List<NbtCompound> entities,
                          List<DimensionDefinition> dimensions) {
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
        List<DimensionDefinition> copiedDimensions = new ArrayList<>();
        if (dimensions == null) {
            dimensions = DimensionDefinitions.vanilla();
        } else {
            for (DimensionDefinition dimension : dimensions) {
                copiedDimensions.add(Objects.requireNonNull(dimension, "dimension").copy());
            }
            dimensions = Collections.unmodifiableList(copiedDimensions);
        }
    }

    /** 兼容旧的五参数构造：维度列表使用原版默认维度。 */
    public GameContext(NbtStorage storage, Scoreboard scoreboard, long gameTicks,
                       Map<String, GameRuleValue> gameRules, List<NbtCompound> entities) {
        this(storage, scoreboard, gameTicks, gameRules, entities, DimensionDefinitions.vanilla());
    }

    /** 兼容旧的四参数构造：实体列表为空，维度列表使用原版默认维度。 */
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
        return new GameContext(storage.copy(), scoreboard.copy(), gameTicks, gameRules, entities, dimensions);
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
        return new GameContext(storage, scoreboard, gameTicks, gameRules, newEntities, dimensions);
    }

    /** 当前维度定义列表的深拷贝，按 ID 保持顺序。 */
    @Override
    public List<DimensionDefinition> dimensions() {
        List<DimensionDefinition> copies = new ArrayList<>(dimensions.size());
        for (DimensionDefinition dimension : dimensions) {
            copies.add(dimension.copy());
        }
        return Collections.unmodifiableList(copies);
    }

    /** 按 ID 查找维度定义；不存在时返回 null。 */
    public DimensionDefinition dimension(String id) {
        for (DimensionDefinition dimension : dimensions) {
            if (dimension.id().equals(id)) {
                return dimension.copy();
            }
        }
        return null;
    }

    /** 返回替换了维度列表的新上下文；列表及每个维度定义都会深拷贝。 */
    public GameContext withDimensions(List<DimensionDefinition> newDimensions) {
        return new GameContext(storage, scoreboard, gameTicks, gameRules, entities, newDimensions);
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
        return new GameContext(storage, scoreboard, gameTicks, updated, entities, dimensions);
    }
}
