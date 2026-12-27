package io.github.bxwbb.simulate;

import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.storage.NbtCompound;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/** 模拟运行时的游戏上下文容器：storage、记分板、模拟时间、游戏规则、实体与维度定义，可保存/加载为 GameContext 文件。 */
public final class MinecraftContext {

    private NbtStorage storage;
    private Scoreboard scoreboard;
    private long gameTicks;
    private java.util.Map<String, GameRuleValue> gameRules = GameRules.defaults();
    // -ue 可在模拟线程运行期间替换实体列表；列表本身不可变，只需保证引用可见。
    private volatile List<NbtCompound> entities = List.of();
    private List<DimensionDefinition> dimensions = DimensionDefinitions.vanilla();
    private SimulationClock clock = SimulationClock.fixedZero();

    public MinecraftContext() {
        this(GameContext.blank());
    }

    public MinecraftContext(NbtStorage storage) {
        this(new GameContext(storage, new Scoreboard(), 0));
    }

    public MinecraftContext(GameContext context) {
        Objects.requireNonNull(context, "context");
        this.storage = context.storage();
        this.scoreboard = context.scoreboard();
        this.gameTicks = context.gameTicks();
        this.gameRules = context.gameRules();
        this.entities = context.entities();
        this.dimensions = context.dimensions();
        this.clock = SimulationClock.fromGameTicks(() -> this.gameTicks);
    }

    public NbtStorage storage() {
        return storage;
    }

    public Scoreboard scoreboard() {
        return scoreboard;
    }

    public SimulationClock clock() {
        return clock;
    }

    public void clock(SimulationClock clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public long gameTicks() {
        return gameTicks;
    }

    public GameRuleValue gameRule(String name) {
        return gameRules.get(name);
    }

    /** 当前实体数据列表的只读深拷贝；每项为实体 NBT 复合标签。 */
    public List<NbtCompound> entities() {
        List<NbtCompound> current = entities;
        List<NbtCompound> copies = new ArrayList<>(current.size());
        for (NbtCompound entity : current) copies.add(entity.copy());
        return Collections.unmodifiableList(copies);
    }

    /** 供同一模拟器包内命令读取和原地修改实体 NBT；外部仍通过深拷贝 API 访问。 */
    List<NbtCompound> entityData() {
        return entities;
    }

    /** 替换实体列表（纯数据，不触发任何实体行为）。 */
    public void entities(List<NbtCompound> newEntities) {
        List<NbtCompound> copied = new ArrayList<>();
        if (newEntities != null) {
            for (NbtCompound entity : newEntities) copied.add(Objects.requireNonNull(entity, "entity").copy());
        }
        this.entities = Collections.unmodifiableList(copied);
    }

    /** 当前维度定义列表的深拷贝。 */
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

    /** 替换维度定义列表；传入 null 时恢复原版默认维度。 */
    public void dimensions(List<DimensionDefinition> newDimensions) {
        if (newDimensions == null) {
            this.dimensions = DimensionDefinitions.vanilla();
            return;
        }
        List<DimensionDefinition> copied = new ArrayList<>();
        for (DimensionDefinition dimension : newDimensions) {
            copied.add(Objects.requireNonNull(dimension, "dimension").copy());
        }
        this.dimensions = Collections.unmodifiableList(copied);
    }

    /** 修改当前上下文中一条已知游戏规则的当前值（不进行任何游戏行为模拟）。 */
    public void setGameRule(String name, GameRuleValue value) {
        if (!GameRules.isKnown(name)) throw new CommandExecutionException("未知的游戏规则：" + name);
        GameRules.Definition definition = GameRules.definition(name).orElseThrow();
        if (definition.type() != value.type()) {
            throw new CommandExecutionException(
                    "游戏规则 " + name + " 需要 " + definition.type() + "，实际为 " + value.type());
        }
        java.util.Map<String, GameRuleValue> updated = new java.util.LinkedHashMap<>(gameRules);
        updated.put(name, value);
        this.gameRules = java.util.Collections.unmodifiableMap(updated);
    }

    /** 当前可编辑状态的深拷贝，用于保存/快照。 */
    public GameContext snapshot() {
        return new GameContext(storage.copy(), scoreboard.copy(), gameTicks, gameRules, entities, dimensions);
    }

    /** 用读取到的上下文替换当前游戏状态；storage/scoreboard 的现有引用随即失效。 */
    public void load(GameContext context) {
        Objects.requireNonNull(context, "context");
        this.storage = context.storage();
        this.scoreboard = context.scoreboard();
        this.gameTicks = context.gameTicks();
        this.gameRules = context.gameRules();
        this.entities = context.entities();
        this.dimensions = context.dimensions();
        this.clock = SimulationClock.fromGameTicks(() -> this.gameTicks);
    }
}
