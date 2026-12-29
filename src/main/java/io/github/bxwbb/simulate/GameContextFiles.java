package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtByte;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtLong;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * GameContext 的 JSON 文件读写。storage 的每个根以 SNBT 字符串保存，保留 NBT 类型。
 * 文件包含格式/版本标识，便于未来扩展。
 */
public final class GameContextFiles {
    public static final String FORMAT = "RedTraceGameContext";
    public static final int VERSION = 4;
    public static final String DEFAULT_FILE_NAME = "game_context.json";

    private GameContextFiles() {
    }

    public static void save(Path file, GameContext context) throws IOException {
        String json = toJson(context);
        Path target = file.toAbsolutePath().normalize();
        if (target.getParent() != null) Files.createDirectories(target.getParent());
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(temporary, json, StandardCharsets.UTF_8);
        Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
    }

    public static GameContext load(Path file) throws IOException {
        String json = Files.readString(file.toAbsolutePath().normalize(), StandardCharsets.UTF_8);
        try {
            NbtTag parsed = SnbtParser.parse(json);
            if (!(parsed instanceof NbtCompound root)) throw new IOException("游戏上下文文件根必须是对象");
            String format = stringOrNull(root, "format");
            if (!FORMAT.equals(format)) throw new IOException("不是 RedTrace 游戏上下文文件：缺少 format=" + FORMAT);
            long version = numberOrNull(root, "version") == null ? 0 : numberOrNull(root, "version");
            if (version < 1 || version > VERSION) {
                throw new IOException("不支持的游戏上下文版本：" + version);
            }
            long ticks = numberOrNull(root, "gameTicks") == null ? 0 : numberOrNull(root, "gameTicks");
            java.util.Map<String, GameRuleValue> gameRules = new java.util.LinkedHashMap<>(GameRules.defaults());
            NbtTag rulesValue = root.get("gameRules");
            if (rulesValue instanceof NbtCompound rulesCompound) {
                for (String name : rulesCompound.keys()) {
                    GameRules.Definition definition = GameRules.definition(name).orElse(null);
                    if (definition == null) continue;
                    NbtTag tag = rulesCompound.get(name);
                    if (!(tag instanceof NbtScalar scalar) || scalar instanceof NbtString) continue;
                    try {
                        if (definition.type() == GameRuleType.BOOLEAN) {
                            if (tag instanceof io.github.bxwbb.storage.NbtByte) {
                                gameRules.put(name, GameRuleValue.of(scalar.asLong() != 0));
                            }
                        } else {
                            gameRules.put(name, GameRuleValue.of((int) scalar.asLong()));
                        }
                    } catch (RuntimeException ignored) {
                        // 保持该规则的默认值
                    }
                }
            }
            NbtStorage storage = new NbtStorage();
            NbtTag storageValue = root.get("storage");
            if (storageValue != null) {
                if (!(storageValue instanceof NbtCompound storageCompound)) {
                    throw new IOException("游戏上下文 storage 字段必须是对象");
                }
                for (String id : storageCompound.keys()) {
                    NbtTag serialized = storageCompound.get(id);
                    if (!(serialized instanceof NbtString string)) {
                        throw new IOException("storage " + id + " 必须保存为 SNBT 字符串");
                    }
                    NbtTag loaded = SnbtParser.parse(string.value());
                    if (!(loaded instanceof NbtCompound compound)) {
                        throw new IOException("storage " + id + " 的 SNBT 根必须是复合标签");
                    }
                    NbtCompound target = storage.root(id);
                    for (String key : compound.keys()) target.put(key, compound.get(key).copy());
                }
            }
            Scoreboard scoreboard = new Scoreboard();
            NbtTag scoreboardValue = root.get("scoreboard");
            if (scoreboardValue != null) {
                if (!(scoreboardValue instanceof NbtCompound scoreboardCompound)) {
                    throw new IOException("游戏上下文 scoreboard 字段必须是对象");
                }
                NbtTag objectivesValue = scoreboardCompound.get("objectives");
                if (objectivesValue instanceof NbtCompound objectives) {
                    for (String name : objectives.keys()) {
                        NbtTag criteria = objectives.get(name);
                        if (!(criteria instanceof NbtString string)) {
                            throw new IOException("记分项条件必须是字符串：" + name);
                        }
                        scoreboard.addObjective(name, string.value());
                    }
                }
                NbtTag displayNamesValue = scoreboardCompound.get("displayNames");
                if (displayNamesValue instanceof NbtCompound displayNames) {
                    for (String name : displayNames.keys()) {
                        if (displayNames.get(name) instanceof NbtString string && scoreboard.hasObjective(name)) {
                            scoreboard.setDisplayName(name, string.value());
                        }
                    }
                }
                NbtTag scoresValue = scoreboardCompound.get("scores");
                if (scoresValue instanceof NbtList scores) {
                    for (int i = 0; i < scores.size(); i++) {
                        NbtTag entry = scores.get(i);
                        if (!(entry instanceof NbtCompound score)) continue;
                        String holder = stringOrNull(score, "holder");
                        String objective = stringOrNull(score, "objective");
                        Long value = numberOrNull(score, "value");
                        if (holder == null || objective == null || value == null) continue;
                        if (scoreboard.hasObjective(objective)) {
                            scoreboard.set(holder, objective, value.intValue());
                        }
                    }
                }
                NbtTag triggersValue = scoreboardCompound.get("enabledTriggers");
                if (triggersValue instanceof NbtList triggers) {
                    for (int i = 0; i < triggers.size(); i++) {
                        NbtTag entry = triggers.get(i);
                        if (!(entry instanceof NbtCompound trigger)) continue;
                        String holder = stringOrNull(trigger, "holder");
                        String objective = stringOrNull(trigger, "objective");
                        if (holder == null || objective == null) continue;
                        if (scoreboard.hasObjective(objective)
                                && "trigger".equals(scoreboard.criteria(objective))) {
                            scoreboard.enableTrigger(holder, objective);
                        }
                    }
                }
            }
            Teams teams = new Teams();
            NbtTag teamsValue = root.get("teams");
            if (version >= 4 && teamsValue != null) {
                if (!(teamsValue instanceof NbtList teamList)) {
                    throw new IOException("游戏上下文 teams 字段必须是数组");
                }
                for (int i = 0; i < teamList.size(); i++) {
                    NbtTag entry = teamList.get(i);
                    if (!(entry instanceof NbtCompound teamCompound)) {
                        throw new IOException("团队列表第 " + i + " 项必须是对象");
                    }
                    String name = stringOrNull(teamCompound, "name");
                    if (name == null) {
                        throw new IOException("团队列表第 " + i + " 项缺少字符串 name");
                    }
                    Team team = new Team(name, stringOrNull(teamCompound, "displayName"));
                    applyTeamString(teamCompound, "color", team::setColor);
                    applyTeamString(teamCompound, "nametagVisibility", team::setNametagVisibility);
                    applyTeamString(teamCompound, "deathMessageVisibility", team::setDeathMessageVisibility);
                    applyTeamString(teamCompound, "collisionRule", team::setCollisionRule);
                    applyTeamString(teamCompound, "prefix", team::setPrefix);
                    applyTeamString(teamCompound, "suffix", team::setSuffix);
                    applyTeamString(teamCompound, "displayName", team::setDisplayName);
                    Boolean friendlyFire = booleanOrNull(teamCompound, "friendlyFire");
                    if (friendlyFire != null) {
                        team.setFriendlyFire(friendlyFire);
                    }
                    Boolean seeFriendlyInvisibles = booleanOrNull(teamCompound, "seeFriendlyInvisibles");
                    if (seeFriendlyInvisibles != null) {
                        team.setSeeFriendlyInvisibles(seeFriendlyInvisibles);
                    }
                    NbtTag membersValue = teamCompound.get("members");
                    if (membersValue != null) {
                        if (!(membersValue instanceof NbtList members)) {
                            throw new IOException("团队列表第 " + i + " 项 members 必须是数组");
                        }
                        for (int memberIndex = 0; memberIndex < members.size(); memberIndex++) {
                            NbtTag member = members.get(memberIndex);
                            if (!(member instanceof NbtString holder)) {
                                throw new IOException("团队列表第 " + i + " 项 members 的元素必须是字符串");
                            }
                            team.addMember(holder.value());
                        }
                    }
                    if (!teams.add(team)) {
                        throw new IOException("团队名称重复：" + name);
                    }
                }
            }
            java.util.List<NbtCompound> entities = new java.util.ArrayList<>();
            NbtTag entitiesValue = root.get("entities");
            if (entitiesValue != null) {
                if (!(entitiesValue instanceof NbtList entityList)) {
                    throw new IOException("游戏上下文 entities 字段必须是数组");
                }
                for (int i = 0; i < entityList.size(); i++) {
                    NbtTag entry = entityList.get(i);
                    if (!(entry instanceof NbtString string)) {
                        throw new IOException("实体列表第 " + i + " 项必须是 SNBT 字符串");
                    }
                    NbtTag entity = SnbtParser.parse(string.value());
                    if (!(entity instanceof NbtCompound compound)) {
                        throw new IOException("实体列表第 " + i + " 项的 SNBT 根必须是复合标签");
                    }
                    entities.add(compound);
                }
            }
            List<DimensionDefinition> dimensions = DimensionDefinitions.vanilla();
            NbtTag dimensionsValue = root.get("dimensions");
            if (dimensionsValue != null) {
                if (!(dimensionsValue instanceof NbtList dimensionList)) {
                    throw new IOException("游戏上下文 dimensions 字段必须是数组");
                }
                List<DimensionDefinition> savedDimensions = new java.util.ArrayList<>();
                for (int i = 0; i < dimensionList.size(); i++) {
                    NbtTag entry = dimensionList.get(i);
                    if (!(entry instanceof NbtCompound dimension)) {
                        throw new IOException("维度列表第 " + i + " 项必须是对象");
                    }
                    String id = stringOrNull(dimension, "id");
                    String definition = stringOrNull(dimension, "definition");
                    if (id == null || definition == null) {
                        throw new IOException("维度列表第 " + i + " 项缺少字符串 id 或 definition");
                    }
                    NbtTag parsedDefinition = SnbtParser.parse(definition);
                    if (!(parsedDefinition instanceof NbtCompound compound)) {
                        throw new IOException("维度列表第 " + i + " 项的 definition 根必须是复合标签");
                    }
                    savedDimensions.add(new DimensionDefinition(id, compound));
                }
                dimensions = DimensionDefinitions.merge(dimensions, savedDimensions);
            }
            List<ReferencedBlock> blocks = new ArrayList<>();
            NbtTag blocksValue = root.get("blocks");
            if (blocksValue != null) {
                if (!(blocksValue instanceof NbtList blockList)) {
                    throw new IOException("游戏上下文 blocks 字段必须是数组");
                }
                for (int i = 0; i < blockList.size(); i++) {
                    NbtTag entry = blockList.get(i);
                    if (!(entry instanceof NbtCompound block)) {
                        throw new IOException("引用方块列表第 " + i + " 项必须是对象");
                    }
                    Long x = numberOrNull(block, "x");
                    Long y = numberOrNull(block, "y");
                    Long z = numberOrNull(block, "z");
                    if (x == null || y == null || z == null) {
                        throw new IOException("引用方块列表第 " + i + " 项缺少整数 x、y 或 z");
                    }
                    if (x < Integer.MIN_VALUE || x > Integer.MAX_VALUE
                            || y < Integer.MIN_VALUE || y > Integer.MAX_VALUE
                            || z < Integer.MIN_VALUE || z > Integer.MAX_VALUE) {
                        throw new IOException("引用方块列表第 " + i + " 项的坐标超出 32 位整数范围");
                    }
                    String dimension = null;
                    if (block.get("dimension") != null) {
                        dimension = stringOrNull(block, "dimension");
                        if (dimension == null) {
                            throw new IOException("引用方块列表第 " + i + " 项 dimension 必须是字符串");
                        }
                    }
                    String type = null;
                    if (block.get("type") != null) {
                        type = stringOrNull(block, "type");
                        if (type == null) {
                            throw new IOException("引用方块列表第 " + i + " 项 type 必须是字符串");
                        }
                    }
                    Map<String, String> states = null;
                    NbtTag statesValue = block.get("states");
                    if (statesValue != null) {
                        if (!(statesValue instanceof NbtCompound statesCompound)) {
                            throw new IOException("引用方块列表第 " + i + " 项 states 必须是对象");
                        }
                        states = new LinkedHashMap<>();
                        for (String property : statesCompound.keys()) {
                            NbtTag stateValue = statesCompound.get(property);
                            if (!(stateValue instanceof NbtString stateString)) {
                                throw new IOException("引用方块列表第 " + i + " 项 states 的值必须是字符串："
                                        + property);
                            }
                            states.put(property, stateString.value());
                        }
                    }
                    Map<String, Boolean> typeChecks = new LinkedHashMap<>();
                    NbtTag checksValue = block.get("typeChecks");
                    if (checksValue != null) {
                        if (!(checksValue instanceof NbtCompound checks)) {
                            throw new IOException("引用方块列表第 " + i + " 项 typeChecks 必须是对象");
                        }
                        for (String predicate : checks.keys()) {
                            NbtTag match = checks.get(predicate);
                            if (!(match instanceof NbtByte byteValue)) {
                                throw new IOException("引用方块列表第 " + i + " 项 typeChecks 的值必须是布尔值：" + predicate);
                            }
                            typeChecks.put(predicate, byteValue.value() != 0);
                        }
                    }
                    ReferencedBlock.BlockEntityState entityState =
                            ReferencedBlock.BlockEntityState.UNKNOWN;
                    NbtCompound blockEntityNbt = null;
                    NbtTag hasBlockEntityValue = block.get("hasBlockEntity");
                    if (hasBlockEntityValue != null) {
                        if (!(hasBlockEntityValue instanceof NbtByte hasBlockEntity)) {
                            throw new IOException("引用方块列表第 " + i + " 项 hasBlockEntity 必须是布尔值");
                        }
                        if (hasBlockEntity.value() != 0) {
                            NbtTag nbtValue = block.get("nbt");
                            if (!(nbtValue instanceof NbtString nbtString)) {
                                throw new IOException("引用方块列表第 " + i
                                        + " 项 hasBlockEntity=true 时必须提供字符串 nbt");
                            }
                            NbtTag parsedNbt = SnbtParser.parse(nbtString.value());
                            if (!(parsedNbt instanceof NbtCompound nbtCompound)) {
                                throw new IOException("引用方块列表第 " + i + " 项的 nbt 根必须是复合标签");
                            }
                            entityState = ReferencedBlock.BlockEntityState.PRESENT;
                            blockEntityNbt = nbtCompound;
                        } else {
                            if (block.get("nbt") != null) {
                                throw new IOException("引用方块列表第 " + i
                                        + " 项 hasBlockEntity=false 时不应提供 nbt");
                            }
                            entityState = ReferencedBlock.BlockEntityState.ABSENT;
                        }
                    } else if (block.get("nbt") != null) {
                        throw new IOException("引用方块列表第 " + i
                                + " 项提供 nbt 时必须同时设置 hasBlockEntity=true");
                    }
                    try {
                        blocks.add(new ReferencedBlock(dimension, x.intValue(), y.intValue(),
                                z.intValue(), type, states, typeChecks, entityState, blockEntityNbt));
                    } catch (IllegalArgumentException exception) {
                        throw new IOException("引用方块列表第 " + i + " 项无效："
                                + exception.getMessage(), exception);
                    }
                }
            }
            return new GameContext(storage, scoreboard, ticks, gameRules, entities, dimensions, blocks, teams);
        } catch (IOException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new IOException("游戏上下文文件无效：" + exception.getMessage(), exception);
        }
    }

    private static String toJson(GameContext context) {
        StringBuilder json = new StringBuilder();
        json.append("{\n");
        json.append("  \"format\": \"").append(FORMAT).append("\",\n");
        json.append("  \"version\": ").append(VERSION).append(",\n");
        json.append("  \"gameTicks\": ").append(context.gameTicks()).append(",\n");
        json.append("  \"gameRules\": {");
        java.util.List<String> ruleNames = new java.util.ArrayList<>(context.gameRules().keySet());
        for (int i = 0; i < ruleNames.size(); i++) {
            String name = ruleNames.get(i);
            GameRuleValue value = context.gameRules().get(name);
            if (value == null) continue;
            if (i > 0) json.append(',');
            json.append("\n    ").append(quote(name)).append(": ").append(value);
        }
        if (!ruleNames.isEmpty()) json.append("\n  ");
        json.append("},\n");
        json.append("  \"entities\": [");
        List<NbtCompound> entities = context.entities();
        for (int i = 0; i < entities.size(); i++) {
            json.append(i == 0 ? "\n" : ",\n");
            json.append("    ").append(quote(entities.get(i).toSnbt()));
        }
        if (!entities.isEmpty()) json.append('\n');
        json.append("  ],\n");
        json.append("  \"dimensions\": [");
        List<DimensionDefinition> dimensions = context.dimensions();
        for (int i = 0; i < dimensions.size(); i++) {
            json.append(i == 0 ? "\n" : ",\n");
            DimensionDefinition dimension = dimensions.get(i);
            json.append("    {\"id\": ").append(quote(dimension.id()))
                    .append(", \"definition\": ").append(quote(dimension.definition().toSnbt())).append('}');
        }
        if (!dimensions.isEmpty()) json.append('\n');
        json.append("  ],\n");
        json.append("  \"blocks\": [");
        List<ReferencedBlock> blocks = context.blocks();
        for (int i = 0; i < blocks.size(); i++) {
            json.append(i == 0 ? "\n" : ",\n");
            ReferencedBlock block = blocks.get(i);
            List<String> fields = new ArrayList<>();
            fields.add("\"dimension\": " + quote(block.dimension()));
            fields.add("\"x\": " + block.x());
            fields.add("\"y\": " + block.y());
            fields.add("\"z\": " + block.z());
            if (block.type() != null) {
                fields.add("\"type\": " + quote(block.type()));
            }
            if (block.states() != null) {
                StringBuilder states = new StringBuilder("\"states\": {");
                boolean firstState = true;
                for (Map.Entry<String, String> entry : block.states().entrySet()) {
                    if (!firstState) states.append(", ");
                    firstState = false;
                    states.append(quote(entry.getKey())).append(": ").append(quote(entry.getValue()));
                }
                states.append('}');
                fields.add(states.toString());
            }
            if (!block.typeChecks().isEmpty()) {
                StringBuilder checks = new StringBuilder("\"typeChecks\": {");
                boolean firstCheck = true;
                for (Map.Entry<String, Boolean> entry : block.typeChecks().entrySet()) {
                    if (!firstCheck) checks.append(", ");
                    firstCheck = false;
                    checks.append(quote(entry.getKey())).append(": ").append(entry.getValue());
                }
                checks.append('}');
                fields.add(checks.toString());
            }
            if (block.blockEntityState() != ReferencedBlock.BlockEntityState.UNKNOWN) {
                boolean present = block.blockEntityState()
                        == ReferencedBlock.BlockEntityState.PRESENT;
                fields.add("\"hasBlockEntity\": " + present);
                if (present) {
                    fields.add("\"nbt\": " + quote(block.nbt().toSnbt()));
                }
            }
            json.append("    {\n");
            for (int fieldIndex = 0; fieldIndex < fields.size(); fieldIndex++) {
                json.append("      ").append(fields.get(fieldIndex));
                if (fieldIndex + 1 < fields.size()) json.append(',');
                json.append('\n');
            }
            json.append("    }");
        }
        if (!blocks.isEmpty()) json.append('\n');
        json.append("  ],\n");
        json.append("  \"storage\": {");
        List<String> ids = context.storage().ids().stream().sorted().toList();
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            NbtCompound root = context.storage().findRoot(id);
            json.append(i == 0 ? "\n" : ",\n");
            json.append("    ").append(quote(id)).append(": ").append(quote(root.toSnbt()));
        }
        if (!ids.isEmpty()) json.append('\n');
        json.append("  },\n");
        json.append("  \"scoreboard\": {\n");
        json.append("    \"objectives\": {");
        List<String> objectives = context.scoreboard().objectiveNames();
        for (int i = 0; i < objectives.size(); i++) {
            String objective = objectives.get(i);
            json.append(i == 0 ? "\n" : ",\n");
            json.append("      ").append(quote(objective)).append(": ")
                    .append(quote(String.valueOf(context.scoreboard().criteria(objective))));
        }
        if (!objectives.isEmpty()) json.append("\n    ");
        json.append("},\n");
        json.append("    \"displayNames\": {");
        boolean firstDisplayName = true;
        for (String objective : objectives) {
            String displayName = context.scoreboard().displayName(objective);
            if (displayName == null) continue;
            json.append(firstDisplayName ? "\n" : ",\n");
            firstDisplayName = false;
            json.append("      ").append(quote(objective)).append(": ").append(quote(displayName));
        }
        if (!firstDisplayName) json.append("\n    ");
        json.append("},\n");
        json.append("    \"scores\": [");
        boolean first = true;
        for (String objective : objectives) {
            for (String holder : context.scoreboard().holders(objective)) {
                Integer value = context.scoreboard().get(holder, objective);
                if (value == null) continue;
                json.append(first ? "\n" : ",\n");
                first = false;
                json.append("      {\"holder\": ").append(quote(holder))
                        .append(", \"objective\": ").append(quote(objective))
                        .append(", \"value\": ").append(value).append('}');
            }
        }
        if (!first) json.append("\n    ");
        json.append("],\n");
        json.append("    \"enabledTriggers\": [");
        boolean firstTrigger = true;
        for (String objective : objectives) {
            for (String holder : context.scoreboard().holders(objective)) {
                if (!context.scoreboard().isTriggerEnabled(holder, objective)) continue;
                json.append(firstTrigger ? "\n" : ",\n");
                firstTrigger = false;
                json.append("      {\"holder\": ").append(quote(holder))
                        .append(", \"objective\": ").append(quote(objective)).append('}');
            }
        }
        if (!firstTrigger) json.append("\n    ");
        json.append("]\n");
        json.append("  },\n");
        json.append("  \"teams\": [");
        List<Team> teams = context.teams().all();
        for (int i = 0; i < teams.size(); i++) {
            Team team = teams.get(i);
            json.append(i == 0 ? "\n" : ",\n");
            json.append("    {\n");
            json.append("      \"name\": ").append(quote(team.name())).append(",\n");
            json.append("      \"displayName\": ").append(quote(team.displayName())).append(",\n");
            json.append("      \"color\": ").append(quote(team.color())).append(",\n");
            json.append("      \"friendlyFire\": ").append(team.friendlyFire()).append(",\n");
            json.append("      \"seeFriendlyInvisibles\": ").append(team.seeFriendlyInvisibles()).append(",\n");
            json.append("      \"nametagVisibility\": ").append(quote(team.nametagVisibility())).append(",\n");
            json.append("      \"deathMessageVisibility\": ").append(quote(team.deathMessageVisibility()))
                    .append(",\n");
            json.append("      \"collisionRule\": ").append(quote(team.collisionRule())).append(",\n");
            json.append("      \"prefix\": ").append(quote(team.prefix())).append(",\n");
            json.append("      \"suffix\": ").append(quote(team.suffix())).append(",\n");
            json.append("      \"members\": [");
            List<String> members = team.members();
            for (int memberIndex = 0; memberIndex < members.size(); memberIndex++) {
                if (memberIndex > 0) json.append(", ");
                json.append(quote(members.get(memberIndex)));
            }
            json.append("]\n");
            json.append("    }");
        }
        if (!teams.isEmpty()) json.append('\n');
        json.append("  ]\n}\n");
        return json.toString();
    }

    private static String quote(String value) {
        if (value == null) return "null";
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.append('"').toString();
    }

    private static String stringOrNull(NbtCompound compound, String key) {
        return compound.get(key) instanceof NbtString string ? string.value() : null;
    }

    private static Long numberOrNull(NbtCompound compound, String key) {
        NbtTag value = compound.get(key);
        if (value instanceof NbtScalar scalar && !(value instanceof NbtString)) return scalar.asLong();
        return null;
    }

    private static void applyTeamString(NbtCompound compound, String key,
                                        java.util.function.Consumer<String> setter) throws IOException {
        NbtTag value = compound.get(key);
        if (value == null) {
            return;
        }
        if (!(value instanceof NbtString string)) {
            throw new IOException("团队字段 " + key + " 必须是字符串");
        }
        setter.accept(string.value());
    }

    private static Boolean booleanOrNull(NbtCompound compound, String key) throws IOException {
        NbtTag value = compound.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof NbtByte byteValue)) {
            throw new IOException("团队字段 " + key + " 必须是布尔值");
        }
        return byteValue.value() != 0;
    }
}
