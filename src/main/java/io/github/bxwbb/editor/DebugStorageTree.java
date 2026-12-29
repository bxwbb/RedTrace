package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.storage.NbtArray;
import io.github.bxwbb.storage.NbtByte;
import io.github.bxwbb.storage.NbtByteArray;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtDouble;
import io.github.bxwbb.storage.NbtFloat;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtIntArray;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtLong;
import io.github.bxwbb.storage.NbtLongArray;
import io.github.bxwbb.storage.NbtShort;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;
import io.github.bxwbb.simulate.Scoreboard;
import io.github.bxwbb.simulate.Team;
import io.github.bxwbb.simulate.Teams;
import io.github.bxwbb.simulate.DimensionDefinition;
import io.github.bxwbb.simulate.GameContext;
import io.github.bxwbb.simulate.GameRuleType;
import io.github.bxwbb.simulate.GameRuleValue;
import io.github.bxwbb.simulate.GameRules;
import io.github.bxwbb.simulate.ReferencedBlock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 暂停调试时展示的只读游戏上下文树快照，只包含节点名称和层级。 */
final class DebugStorageTree {

    static final String ROOT_PATH = "$";
    static final String STORAGE_PATH = ROOT_PATH + "/__storage__";
    static final String SCOREBOARD_PATH = ROOT_PATH + "/__scoreboard__";
    static final String TEAMS_PATH = ROOT_PATH + "/__teams__";
    static final String GAME_RULES_PATH = ROOT_PATH + "/__game_rules__";
    static final String ENTITIES_PATH = ROOT_PATH + "/__entities__";
    static final String DIMENSIONS_PATH = ROOT_PATH + "/__dimensions__";
    static final String BLOCKS_PATH = ROOT_PATH + "/__blocks__";

    private static final DebugStorageTree EMPTY = new DebugStorageTree(new Node(
            ROOT_PATH, EditorLocalization.t("Game context"), TagType.COMPOUND, null, List.of()));

    /** NBT 标签类型；界面根据它绘制带颜色和类型字符的小徽标。 */
    enum TagType {
        BYTE, SHORT, INT, LONG, FLOAT, DOUBLE,
        BYTE_ARRAY, INT_ARRAY, LONG_ARRAY, LIST, STRING, COMPOUND
    }

    record Node(String path, String label, TagType type, String valueText, List<Node> children) {
        boolean hasChildren() {
            return !children.isEmpty();
        }
    }

    /** 树中的一行；hasChildren/expanded 决定左侧箭头。 */
    record Row(String path, String label, TagType type, String valueText,
               int depth, boolean hasChildren, boolean expanded, String linkTarget) {
    }

    private final Node root;
    private final Map<String, String> entityTellrawCommands;

    private DebugStorageTree(Node root) {
        this(root, Map.of());
    }

    private DebugStorageTree(Node root, Map<String, String> entityTellrawCommands) {
        this.root = root;
        this.entityTellrawCommands = Map.copyOf(entityTellrawCommands);
    }

    static DebugStorageTree empty() {
        return EMPTY;
    }

    static DebugStorageTree from(NbtStorage storage) {
        return from(storage, null);
    }

    static DebugStorageTree from(NbtStorage storage, Scoreboard scoreboard) {
        List<Node> rootChildren = new ArrayList<>(storageNodes(storage, ROOT_PATH));
        if (scoreboard != null && !scoreboard.objectiveNames().isEmpty()) {
            rootChildren.add(new Node(SCOREBOARD_PATH, EditorLocalization.t("Scoreboard"), TagType.COMPOUND, null,
                    scoreboardNodes(scoreboard, SCOREBOARD_PATH)));
        }
        return new DebugStorageTree(new Node(ROOT_PATH, EditorLocalization.t("Storage"), TagType.COMPOUND, null,
                List.copyOf(rootChildren)));
    }

    /** 调试界面树：游戏上下文 -> 存储 / 计分板 / 游戏规则 / 实体 / 维度 / 引用方块。 */
    static DebugStorageTree from(GameContext context) {
        return from(context, -1);
    }

    /**
     * 同上；{@code executorIndex} 是当前执行来源在实体列表中的下标，负数表示没有执行者。
     * 只给对应实体的右侧值栏加“执行者”标记，实体 UUID/路径保持不变。
     */
    static DebugStorageTree from(GameContext context, int executorIndex) {
        List<Node> rootChildren = new ArrayList<>();
        rootChildren.add(new Node(STORAGE_PATH, EditorLocalization.t("Storage"), TagType.COMPOUND, null,
                storageNodes(context.storage(), STORAGE_PATH)));
        rootChildren.add(new Node(SCOREBOARD_PATH, EditorLocalization.t("Scoreboard"), TagType.COMPOUND, null,
                scoreboardNodes(context.scoreboard(), SCOREBOARD_PATH)));
        if (context.teams().size() > 0) {
            rootChildren.add(new Node(TEAMS_PATH, EditorLocalization.t("Teams"), TagType.COMPOUND, null,
                    teamNodes(context.teams(), TEAMS_PATH)));
        }
        List<Node> rules = new ArrayList<>();
        for (GameRules.Definition definition : GameRules.definitions()) {
            GameRuleValue value = context.gameRule(definition.name());
            if (value == null) value = definition.defaultValue();
            TagType type = value.type() == GameRuleType.BOOLEAN ? TagType.BYTE : TagType.INT;
            rules.add(new Node(GAME_RULES_PATH + "/" + escapeKey(definition.name()),
                    definition.name(), type, value.toString(), List.of()));
        }
        rootChildren.add(new Node(GAME_RULES_PATH, EditorLocalization.t("Game Rules"), TagType.COMPOUND, null,
                List.copyOf(rules)));
        List<Node> entities = new ArrayList<>();
        Map<String, String> entityTellrawCommands = new LinkedHashMap<>();
        List<NbtCompound> entityList = context.entities();
        for (int i = 0; i < entityList.size(); i++) {
            String path = ENTITIES_PATH + "/" + i;
            NbtCompound entity = entityList.get(i);
            String label = entityLabel(entity, i);
            String marker = i == executorIndex ? EditorLocalization.t("Executor") : null;
            entities.add(new Node(path, label, TagType.COMPOUND, marker, children(path, entity)));
            String tellraw = DebugEntityTellraw.commandFor(entity);
            if (tellraw != null) {
                entityTellrawCommands.put(path, tellraw);
            }
        }
        rootChildren.add(new Node(ENTITIES_PATH, EditorLocalization.t("Entities"), TagType.COMPOUND, null,
                List.copyOf(entities)));
        List<Node> dimensions = new ArrayList<>();
        for (DimensionDefinition dimension : context.dimensions()) {
            String path = DIMENSIONS_PATH + "/" + escapeKey(dimension.id());
            dimensions.add(new Node(path, dimension.id(), TagType.COMPOUND, null,
                    children(path, dimension.definition())));
        }
        rootChildren.add(new Node(DIMENSIONS_PATH, EditorLocalization.t("Dimensions"), TagType.COMPOUND, null,
                List.copyOf(dimensions)));
        List<Node> blocks = new ArrayList<>();
        for (ReferencedBlock block : context.blocks()) {
            String path = BLOCKS_PATH + "/" + escapeKey(block.dimension())
                    + "/" + block.x() + "/" + block.y() + "/" + block.z();
            String label = block.x() + " " + block.y() + " " + block.z();
            blocks.add(new Node(path, label, TagType.COMPOUND, null, blockNodes(path, block)));
        }
        rootChildren.add(new Node(BLOCKS_PATH, EditorLocalization.t("Referenced Blocks"), TagType.COMPOUND, null,
                List.copyOf(blocks)));
        return new DebugStorageTree(new Node(ROOT_PATH, EditorLocalization.t("Game context"), TagType.COMPOUND, null,
                List.copyOf(rootChildren)), entityTellrawCommands);
    }

    /** 引用方块的字段层级与上下文 JSON 保持一致，缺失的可选字段不显示。 */
    private static List<Node> blockNodes(String path, ReferencedBlock block) {
        List<Node> children = new ArrayList<>();
        children.add(new Node(path + "/dimension", "dimension", TagType.STRING,
                block.dimension(), List.of()));
        children.add(new Node(path + "/x", "x", TagType.INT,
                String.valueOf(block.x()), List.of()));
        children.add(new Node(path + "/y", "y", TagType.INT,
                String.valueOf(block.y()), List.of()));
        children.add(new Node(path + "/z", "z", TagType.INT,
                String.valueOf(block.z()), List.of()));
        if (block.type() != null) {
            children.add(new Node(path + "/type", "type", TagType.STRING,
                    block.type(), List.of()));
        }
        if (block.states() != null) {
            String statesPath = path + "/states";
            List<Node> states = new ArrayList<>();
            for (Map.Entry<String, String> entry : block.states().entrySet()) {
                states.add(new Node(statesPath + "/" + escapeKey(entry.getKey()),
                        entry.getKey(), TagType.STRING, entry.getValue(), List.of()));
            }
            children.add(new Node(statesPath, "states", TagType.COMPOUND, null,
                    List.copyOf(states)));
        }
        if (!block.typeChecks().isEmpty()) {
            String checksPath = path + "/typeChecks";
            List<Node> checks = new ArrayList<>();
            for (Map.Entry<String, Boolean> entry : block.typeChecks().entrySet()) {
                checks.add(new Node(checksPath + "/" + escapeKey(entry.getKey()), entry.getKey(),
                        TagType.BYTE, entry.getValue() ? "true" : "false", List.of()));
            }
            children.add(new Node(checksPath, "typeChecks", TagType.COMPOUND, null,
                    List.copyOf(checks)));
        }
        if (block.blockEntityState() != ReferencedBlock.BlockEntityState.UNKNOWN) {
            boolean present = block.blockEntityState() == ReferencedBlock.BlockEntityState.PRESENT;
            children.add(new Node(path + "/hasBlockEntity", "hasBlockEntity", TagType.BYTE,
                    present ? "true" : "false", List.of()));
            if (present) {
                String nbtPath = path + "/nbt";
                NbtCompound nbt = block.nbt();
                children.add(new Node(nbtPath, "nbt", TagType.COMPOUND, null,
                        children(nbtPath, nbt)));
            }
        }
        return List.copyOf(children);
    }

    /** 实体节点优先用 UUID 命名；缺少 UUID 时退回实体类型名，再缺少时使用列表下标。 */
    private static String entityLabel(NbtCompound entity, int index) {
        String uuid = entityUuid(entity);
        if (uuid != null) {
            return uuid;
        }
        if (entity.get("id") instanceof NbtString id) {
            return id.value();
        }
        return "[" + index + "]";
    }

    static String entityUuid(NbtCompound entity) {
        if (entity.get("UUID") instanceof NbtIntArray uuid && uuid.size() == 4) {
            long most = ((long) uuid.get(0).value() << 32) | (uuid.get(1).value() & 0xffffffffL);
            long least = ((long) uuid.get(2).value() << 32) | (uuid.get(3).value() & 0xffffffffL);
            return new java.util.UUID(most, least).toString();
        }
        if (entity.get("UUIDMost") instanceof NbtLong most
                && entity.get("UUIDLeast") instanceof NbtLong least) {
            return new java.util.UUID(most.value(), least.value()).toString();
        }
        return null;
    }

    private static List<Node> storageNodes(NbtStorage storage, String parentPath) {
        List<String> ids = new ArrayList<>(storage.ids());
        Collections.sort(ids);
        List<Node> storages = new ArrayList<>(ids.size());
        for (String id : ids) {
            String path = parentPath + "/" + escapeKey(id);
            NbtCompound value = storage.findRoot(id);
            storages.add(new Node(path, id, TagType.COMPOUND, null, children(path, value)));
        }
        return List.copyOf(storages);
    }

    private static List<Node> scoreboardNodes(Scoreboard scoreboard, String parentPath) {
        List<Node> objectives = new ArrayList<>();
        for (String objective : scoreboard.objectiveNames()) {
            String objectivePath = parentPath + "/" + escapeKey(objective);
            List<String> holders = new ArrayList<>(scoreboard.holders(objective));
            Collections.sort(holders);
            List<Node> scores = new ArrayList<>(holders.size());
            for (String holder : holders) {
                scores.add(new Node(objectivePath + "/" + escapeKey(holder), holder,
                        TagType.INT, String.valueOf(scoreboard.get(holder, objective)), List.of()));
            }
            String criteria = scoreboard.criteria(objective);
            String label = criteria == null || criteria.isBlank()
                    ? objective : objective + " [" + criteria + "]";
            objectives.add(new Node(objectivePath, label, TagType.COMPOUND, null, List.copyOf(scores)));
        }
        return List.copyOf(objectives);
    }

    private static List<Node> teamNodes(Teams teams, String parentPath) {
        List<Node> result = new ArrayList<>();
        for (Team team : teams.all()) {
            String path = parentPath + "/" + escapeKey(team.name());
            List<Node> fields = new ArrayList<>();
            fields.add(new Node(path + "/displayName", "displayName", TagType.STRING,
                    team.displayName(), List.of()));
            fields.add(new Node(path + "/color", "color", TagType.STRING,
                    team.color(), List.of()));
            fields.add(new Node(path + "/friendlyFire", "friendlyFire", TagType.BYTE,
                    String.valueOf(team.friendlyFire()), List.of()));
            fields.add(new Node(path + "/seeFriendlyInvisibles", "seeFriendlyInvisibles",
                    TagType.BYTE, String.valueOf(team.seeFriendlyInvisibles()), List.of()));
            fields.add(new Node(path + "/nametagVisibility", "nametagVisibility", TagType.STRING,
                    team.nametagVisibility(), List.of()));
            fields.add(new Node(path + "/deathMessageVisibility", "deathMessageVisibility",
                    TagType.STRING, team.deathMessageVisibility(), List.of()));
            fields.add(new Node(path + "/collisionRule", "collisionRule", TagType.STRING,
                    team.collisionRule(), List.of()));
            fields.add(new Node(path + "/prefix", "prefix", TagType.STRING,
                    team.prefix(), List.of()));
            fields.add(new Node(path + "/suffix", "suffix", TagType.STRING,
                    team.suffix(), List.of()));
            List<Node> members = new ArrayList<>();
            List<String> memberKeys = team.members();
            for (int i = 0; i < memberKeys.size(); i++) {
                String member = memberKeys.get(i);
                members.add(new Node(path + "/members/" + i, member, TagType.STRING,
                        member, List.of()));
            }
            fields.add(new Node(path + "/members", "members", TagType.COMPOUND, null,
                    List.copyOf(members)));
            result.add(new Node(path, team.name(), TagType.COMPOUND, team.displayName(),
                    List.copyOf(fields)));
        }
        return List.copyOf(result);
    }

    /** 按当前展开集合展开为前序可见行，折叠节点的整棵子树不会出现。 */
    List<Row> visibleRows(Set<String> expandedPaths) {
        List<Row> rows = new ArrayList<>();
        appendVisible(rows, root, 0, expandedPaths);
        return List.copyOf(rows);
    }

    /** 从根到目标节点的路径；目标不存在时返回空列表。 */
    List<String> pathFromRoot(String targetPath) {
        List<String> path = new ArrayList<>();
        return collectPath(root, targetPath, path) ? List.copyOf(path) : List.of();
    }

    /** 按 UUID 查找当前实体树中的条目路径；找不到时返回 null。 */
    String entityPathByUuid(String uuid) {
        if (uuid == null || uuid.isBlank()) {
            return null;
        }
        Node entities = findNode(root, ENTITIES_PATH);
        if (entities == null) {
            return null;
        }
        for (Node child : entities.children()) {
            if (child.label().equals(uuid)) {
                return child.path();
            }
        }
        return null;
    }

    /** 顶层实体节点预生成的点击传送 tellraw 命令；其他节点或字段不完整时返回 null。 */
    String entityTellrawCommandByPath(String path) {
        return entityTellrawCommands.get(path);
    }

    private static Node findNode(Node node, String targetPath) {
        if (node.path().equals(targetPath)) {
            return node;
        }
        for (Node child : node.children()) {
            Node found = findNode(child, targetPath);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static boolean collectPath(Node node, String targetPath, List<String> path) {
        path.add(node.path());
        if (node.path().equals(targetPath)) {
            return true;
        }
        for (Node child : node.children()) {
            if (collectPath(child, targetPath, path)) {
                return true;
            }
        }
        path.removeLast();
        return false;
    }

    private static void appendVisible(List<Row> rows, Node node, int depth, Set<String> expandedPaths) {
        boolean hasChildren = node.hasChildren();
        boolean expanded = hasChildren && expandedPaths.contains(node.path());
        rows.add(new Row(node.path(), node.label(), node.type(), node.valueText(),
                depth, hasChildren, expanded, null));
        if (expanded) {
            for (Node child : node.children()) {
                appendVisible(rows, child, depth + 1, expandedPaths);
            }
        }
    }

    private static List<Node> children(String parentPath, NbtTag tag) {
        if (tag == null) {
            return List.of();
        }
        List<Node> children = new ArrayList<>();
        if (tag instanceof NbtCompound compound) {
            for (String key : compound.keys()) {
                String path = parentPath + "/" + escapeKey(key);
                NbtTag value = compound.get(key);
                children.add(new Node(path, key, typeOf(value), valueText(value), children(path, value)));
            }
        } else if (tag instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) {
                String label = "[" + i + "]";
                String path = parentPath + label;
                NbtTag value = list.get(i);
                children.add(new Node(path, label, typeOf(value), valueText(value), children(path, value)));
            }
        } else if (tag instanceof NbtArray array) {
            for (int i = 0; i < array.size(); i++) {
                String label = "[" + i + "]";
                String path = parentPath + label;
                NbtTag value = array.get(i);
                children.add(new Node(path, label, typeOf(value), valueText(value), children(path, value)));
            }
        }
        return List.copyOf(children);
    }

    private static TagType typeOf(NbtTag tag) {
        if (tag instanceof NbtByte) {
            return TagType.BYTE;
        } else if (tag instanceof NbtShort) {
            return TagType.SHORT;
        } else if (tag instanceof NbtInt) {
            return TagType.INT;
        } else if (tag instanceof NbtLong) {
            return TagType.LONG;
        } else if (tag instanceof NbtFloat) {
            return TagType.FLOAT;
        } else if (tag instanceof NbtDouble) {
            return TagType.DOUBLE;
        } else if (tag instanceof NbtByteArray) {
            return TagType.BYTE_ARRAY;
        } else if (tag instanceof NbtIntArray) {
            return TagType.INT_ARRAY;
        } else if (tag instanceof NbtLongArray) {
            return TagType.LONG_ARRAY;
        } else if (tag instanceof NbtList) {
            return TagType.LIST;
        } else if (tag instanceof NbtString) {
            return TagType.STRING;
        } else if (tag instanceof NbtCompound) {
            return TagType.COMPOUND;
        }
        throw new IllegalArgumentException("未知的 NBT 标签类型：" + tag.getClass().getName());
    }

    /** 复合标签和列表用子节点展示结构，不在本行重复整个值；其他类型（含数组、字符串、数字）显示当前值。 */
    private static String valueText(NbtTag tag) {
        if (tag instanceof NbtCompound || tag instanceof NbtList) {
            return null;
        }
        return tag.toSnbt();
    }

    /** 路径只用作展开状态键，转义后避免普通键名与列表下标路径冲突。 */
    private static String escapeKey(String key) {
        StringBuilder escaped = new StringBuilder(key.length());
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            switch (c) {
                case '\\' -> escaped.append("\\\\");
                case '/', '[', ']' -> escaped.append('\\').append(c);
                default -> escaped.append(c);
            }
        }
        return escaped.toString();
    }
}
