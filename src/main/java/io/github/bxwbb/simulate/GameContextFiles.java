package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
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
import java.util.List;

/**
 * GameContext 的 JSON 文件读写。storage 的每个根以 SNBT 字符串保存，保留 NBT 类型。
 * 文件包含格式/版本标识，便于未来扩展。
 */
public final class GameContextFiles {
    public static final String FORMAT = "RedTraceGameContext";
    public static final int VERSION = 1;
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
            if (version != VERSION) throw new IOException("不支持的游戏上下文版本：" + version);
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
            return new GameContext(storage, scoreboard, ticks, gameRules, entities, dimensions);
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
        json.append("]\n");
        json.append("  }\n}\n");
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
}
