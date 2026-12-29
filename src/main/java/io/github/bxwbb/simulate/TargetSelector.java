package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtMatcher;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;

/**
 * 目标选择器（当前实体数据的纯数据子集）。
 *
 * <p>支持 @e、@a、@p、@r、@s；支持 distance、x/y/z、dx/dy/dz、type、tag、nbt、
 * gamemode、team、scores、limit、sort。
 * 名称、谓词、旋转等参数暂不实现并明确拒绝。</p>
 */
public final class TargetSelector {
    public enum Variable {
        ALL_ENTITIES, ALL_PLAYERS, NEAREST_PLAYER, RANDOM_PLAYER, EXECUTOR
    }

    public record Source(String dimension, double x, double y, double z, int executorIndex,
                         double yaw, double pitch) {
        public static final Source ORIGIN = new Source(
                ReferencedBlock.DEFAULT_DIMENSION, 0, 0, 0, -1);

        public Source(double x, double y, double z, int executorIndex) {
            this(ReferencedBlock.DEFAULT_DIMENSION, x, y, z, executorIndex, 0, 0);
        }

        public Source(double x, double y, double z, int executorIndex, double yaw, double pitch) {
            this(ReferencedBlock.DEFAULT_DIMENSION, x, y, z, executorIndex, yaw, pitch);
        }

        public Source(String dimension, double x, double y, double z, int executorIndex) {
            this(dimension, x, y, z, executorIndex, 0, 0);
        }

        public Source withExecutor(int index) {
            return new Source(dimension, x, y, z, index, yaw, pitch);
        }

        public Source withPosition(double newX, double newY, double newZ) {
            return new Source(dimension, newX, newY, newZ, executorIndex, yaw, pitch);
        }

        public Source withDimension(String newDimension) {
            return new Source(ReferencedBlock.normalizeDimension(newDimension),
                    x, y, z, executorIndex, yaw, pitch);
        }

        public Source withRotation(double newYaw, double newPitch) {
            return new Source(dimension, x, y, z, executorIndex, newYaw, newPitch);
        }
    }

    public record Target(int index, NbtCompound entity, double distance) {
    }

    public enum SortOrder {
        ARBITRARY, NEAREST, FURTHEST, RANDOM
    }

    private TargetSelector() {
    }

    public static boolean isSelector(String raw) {
        return raw != null && raw.startsWith("@");
    }

    /**
     * 判断选择器文本是否含有会读取计分板的 {@code scores} 过滤器。
     *
     * <p>当前 {@link #parse(String)} 尚未实现分数筛选，但同步检测需要先识别这个语法位置；
     * 以后实现目标选择器分数过滤时，直接复用本方法即可让相关命令在读取前自动刷新计分板。</p>
     */
    public static boolean usesScoreboard(String raw) {
        if (raw == null) {
            return false;
        }
        String text = raw.strip();
        if (text.length() >= 2) {
            char first = text.charAt(0);
            if ((first == '"' || first == '\'') && first == text.charAt(text.length() - 1)) {
                text = text.substring(1, text.length() - 1).strip();
            }
        }
        if (!text.startsWith("@")) {
            return false;
        }
        int open = text.indexOf('[');
        if (open < 0) {
            return false;
        }
        int square = 0;
        int curly = 0;
        char quote = 0;
        boolean escaped = false;
        int optionStart = open + 1;
        for (int i = open; i < text.length(); i++) {
            char current = text.charAt(i);
            if (quote != 0) {
                if (escaped) {
                    escaped = false;
                } else if (current == '\\') {
                    escaped = true;
                } else if (current == quote) {
                    quote = 0;
                }
                continue;
            }
            if (current == '"' || current == '\'') {
                quote = current;
            } else if (current == '{') {
                curly++;
            } else if (current == '}') {
                curly--;
            } else if (current == '[') {
                square++;
            } else if (current == ']') {
                square--;
                if (square == 0) {
                    return optionReadsScoreboard(text.substring(optionStart, i));
                }
            } else if (current == ',' && square == 1 && curly == 0) {
                if (optionReadsScoreboard(text.substring(optionStart, i))) {
                    return true;
                }
                optionStart = i + 1;
            }
        }
        return false;
    }

    private static boolean optionReadsScoreboard(String option) {
        String text = option.strip();
        if (text.startsWith("!")) {
            text = text.substring(1).stripLeading();
        }
        int equals = text.indexOf('=');
        return equals > 0 && text.substring(0, equals).strip().equals("scores");
    }

    public static List<Target> select(String raw, List<NbtCompound> entities, Source source) {
        return select(raw, entities, source, tag -> {
            throw new CommandExecutionException("目标选择器中的实体类型标签需要数据包上下文：#" + tag);
        });
    }

    public static List<Target> select(String raw, List<NbtCompound> entities, Source source,
                                      Function<String, List<String>> entityTypeTagResolver) {
        return select(raw, entities, source, entityTypeTagResolver, null, null);
    }

    public static List<Target> select(String raw, List<NbtCompound> entities, Source source,
                                      Scoreboard scoreboard) {
        return select(raw, entities, source, tag -> List.of(), scoreboard, null);
    }

    public static List<Target> select(String raw, List<NbtCompound> entities, Source source,
                                      Function<String, List<String>> entityTypeTagResolver,
                                      Scoreboard scoreboard) {
        return select(raw, entities, source, entityTypeTagResolver, scoreboard, null);
    }

    public static List<Target> select(String raw, List<NbtCompound> entities, Source source,
                                      Function<String, List<String>> entityTypeTagResolver,
                                      Scoreboard scoreboard, Teams teams) {
        Parsed parsed = parse(raw);
        return parsed.select(entities, source, entityTypeTagResolver, scoreboard, teams);
    }

    public static Parsed parse(String raw) {
        if (raw == null) throw new CommandExecutionException("目标选择器不能为空");
        String text = raw.trim();
        if (text.length() < 2 || text.charAt(0) != '@') {
            throw new CommandExecutionException("无效的目标选择器：" + raw);
        }
        Variable variable = switch (text.charAt(1)) {
            case 'e' -> Variable.ALL_ENTITIES;
            case 'a' -> Variable.ALL_PLAYERS;
            case 'p' -> Variable.NEAREST_PLAYER;
            case 'r' -> Variable.RANDOM_PLAYER;
            case 's' -> Variable.EXECUTOR;
            default -> throw new CommandExecutionException("不支持的目标选择器变量：" + text.substring(0, 2));
        };
        Parsed parsed = new Parsed(variable);
        if (text.length() == 2) return parsed;
        if (text.charAt(2) != '[') throw new CommandExecutionException("目标选择器参数必须放在 [] 中：" + raw);
        int close = matchingClose(text, 2, '[', ']');
        if (close < 0 || close != text.length() - 1) {
            throw new CommandExecutionException("目标选择器缺少匹配的 ]：" + raw);
        }
        String body = text.substring(3, close);
        if (body.isBlank()) return parsed;
        for (String piece : splitTopLevel(body)) {
            String item = piece.trim();
            if (item.isEmpty()) continue;
            int eq = item.indexOf('=');
            if (eq <= 0) throw new CommandExecutionException("目标选择器参数必须是 key=value：" + item);
            String key = item.substring(0, eq).trim().toLowerCase(Locale.ROOT);
            String value = item.substring(eq + 1).trim();
            switch (key) {
                case "distance" -> parsed.distance = parseRange(value);
                case "x" -> parsed.x = value;
                case "y" -> parsed.y = value;
                case "z" -> parsed.z = value;
                case "dx" -> parsed.dx = parseDouble(value, "dx");
                case "dy" -> parsed.dy = parseDouble(value, "dy");
                case "dz" -> parsed.dz = parseDouble(value, "dz");
                case "type" -> {
                    boolean negated = value.startsWith("!");
                    String id = negated ? value.substring(1) : value;
                    if (id.isBlank() || id.contains(" ")) throw new CommandExecutionException("type 需要实体类型 ID：" + value);
                    boolean typeIsTag = id.startsWith("#");
                    parsed.typeFilters.add(new TypeFilter(
                            typeIsTag ? id.substring(1) : normalizeId(id), negated, typeIsTag));
                }
                case "tag" -> {
                    boolean negated = value.startsWith("!");
                    String tag = negated ? value.substring(1) : value;
                    if (tag.isBlank() || tag.contains(" ")) {
                        throw new CommandExecutionException("tag 需要实体标签名：" + value);
                    }
                    parsed.tagFilters.add(new TagFilter(tag, negated));
                }
                case "nbt" -> {
                    boolean negated = value.startsWith("!");
                    String snbt = negated ? value.substring(1) : value;
                    NbtTag pattern;
                    try {
                        pattern = SnbtParser.parse(snbt);
                    } catch (RuntimeException exception) {
                        throw new CommandExecutionException("nbt 选择器参数不是有效的 SNBT：" + value);
                    }
                    if (!(pattern instanceof NbtCompound compound)) {
                        throw new CommandExecutionException("nbt 选择器参数必须是复合标签：" + value);
                    }
                    parsed.nbtFilters.add(new NbtFilter(compound, negated));
                }
                case "gamemode" -> {
                    boolean negated = value.startsWith("!");
                    String modeName = negated ? value.substring(1) : value;
                    int mode = switch (modeName) {
                        case "survival" -> 0;
                        case "creative" -> 1;
                        case "adventure" -> 2;
                        case "spectator" -> 3;
                        default -> throw new CommandExecutionException(
                                "gamemode 只能是 survival、creative、adventure 或 spectator：" + value);
                    };
                    parsed.gameModeFilters.add(new GameModeFilter(mode, negated));
                }
                case "team" -> {
                    boolean negated = value.startsWith("!");
                    String team = (negated ? value.substring(1) : value).trim();
                    if (!Team.isValidName(team)) {
                        throw new CommandExecutionException("team 需要有效的团队名称：" + value);
                    }
                    parsed.teamFilters.add(new TeamFilter(team, negated));
                }
                case "scores" -> {
                    if (parsed.scoresOptionSeen) {
                        throw new CommandExecutionException(
                                "目标选择器的 scores 参数只能出现一次，多个记分项请写在同一个 {…} 中");
                    }
                    parsed.scoresOptionSeen = true;
                    parseScoreFilters(value, parsed.scoreFilters);
                }
                case "limit" -> {
                    int limit;
                    try {
                        limit = Integer.parseInt(value);
                    } catch (NumberFormatException exception) {
                        throw new CommandExecutionException("limit 必须是正整数：" + value);
                    }
                    if (limit <= 0) throw new CommandExecutionException("limit 必须是正整数：" + value);
                    parsed.limit = limit;
                }
                case "sort" -> parsed.sort = switch (value) {
                    case "nearest" -> SortOrder.NEAREST;
                    case "furthest" -> SortOrder.FURTHEST;
                    case "random" -> SortOrder.RANDOM;
                    case "arbitrary" -> SortOrder.ARBITRARY;
                    default -> throw new CommandExecutionException("sort 只能是 nearest、furthest、random 或 arbitrary：" + value);
                };
                default -> throw new CommandExecutionException(
                        "目标选择器参数尚未实现：" + key
                                + "（当前支持 distance、x/y/z、dx/dy/dz、type、tag、nbt、gamemode、team、scores、limit、sort）");
            }
        }
        return parsed;
    }

    private static CommandExecutionException unsupported(String key) {
        return new CommandExecutionException("目标选择器参数尚未实现：" + key + "（标签选择器暂不支持）");
    }

    public static final class Parsed {
        final Variable variable;
        Range distance;
        String x, y, z;
        Double dx, dy, dz;
        final List<TypeFilter> typeFilters = new ArrayList<>();
        final List<TagFilter> tagFilters = new ArrayList<>();
        final List<NbtFilter> nbtFilters = new ArrayList<>();
        final List<GameModeFilter> gameModeFilters = new ArrayList<>();
        final List<TeamFilter> teamFilters = new ArrayList<>();
        final List<ScoreFilter> scoreFilters = new ArrayList<>();
        boolean scoresOptionSeen;
        Integer limit;
        SortOrder sort;

        private Parsed(Variable variable) {
            this.variable = variable;
        }

        public Variable variable() {
            return variable;
        }

        /** 该选择器的 scores 过滤器会读取的记分项名称（按出现顺序去重）。 */
        public List<String> scoreboardObjectives() {
            List<String> objectives = new ArrayList<>();
            for (ScoreFilter filter : scoreFilters) {
                if (!objectives.contains(filter.objective())) {
                    objectives.add(filter.objective());
                }
            }
            return List.copyOf(objectives);
        }

        /** 该选择器最多允许选中的实体数量；记分板等只接受单个持有者的参数用它判断。 */
        public int maxResults() {
            return limit != null ? limit
                    : (variable == Variable.NEAREST_PLAYER || variable == Variable.RANDOM_PLAYER
                    || variable == Variable.EXECUTOR
                    ? 1 : Integer.MAX_VALUE);
        }

        public List<Target> select(List<NbtCompound> entities, Source source) {
            return select(entities, source, tag -> List.of(), null, null);
        }

        public List<Target> select(List<NbtCompound> entities, Source source,
                                   Function<String, List<String>> entityTypeTagResolver) {
            return select(entities, source, entityTypeTagResolver, null, null);
        }

        public List<Target> select(List<NbtCompound> entities, Source source,
                                   Function<String, List<String>> entityTypeTagResolver,
                                   Scoreboard scoreboard) {
            return select(entities, source, entityTypeTagResolver, scoreboard, null);
        }

        public List<Target> select(List<NbtCompound> entities, Source source,
                                   Function<String, List<String>> entityTypeTagResolver,
                                   Scoreboard scoreboard, Teams teams) {
            double originX = source.x();
            double originY = source.y();
            double originZ = source.z();
            if (x != null) originX = coordinate(x, originX, "x");
            if (y != null) originY = coordinate(y, originY, "y");
            if (z != null) originZ = coordinate(z, originZ, "z");
            boolean boxActive = x != null || y != null || z != null || dx != null || dy != null || dz != null;
            double ddx = dx == null ? 0 : dx;
            double ddy = dy == null ? 0 : dy;
            double ddz = dz == null ? 0 : dz;
            List<Target> candidates = new ArrayList<>();
            if (variable == Variable.EXECUTOR) {
                if (source.executorIndex() < 0 || source.executorIndex() >= entities.size()) return List.of();
                NbtCompound entity = entities.get(source.executorIndex());
                candidates.add(new Target(source.executorIndex(), entity, distance(entity, originX, originY, originZ)));
            } else {
                for (int i = 0; i < entities.size(); i++) {
                    NbtCompound entity = entities.get(i);
                    boolean player = isPlayer(entity);
                    if (variable == Variable.ALL_PLAYERS || variable == Variable.NEAREST_PLAYER
                            || variable == Variable.RANDOM_PLAYER) {
                        if (!player) continue;
                    }
                    candidates.add(new Target(i, entity, distance(entity, originX, originY, originZ)));
                }
            }
            List<Target> result = new ArrayList<>();
            for (Target target : candidates) {
                NbtCompound entity = target.entity();
                double[] pos = position(entity);
                if (distance != null && !distance.contains(target.distance())) continue;
                if (boxActive) {
                    double minX = Math.min(originX, originX + ddx), maxX = Math.max(originX, originX + ddx);
                    double minY = Math.min(originY, originY + ddy), maxY = Math.max(originY, originY + ddy);
                    double minZ = Math.min(originZ, originZ + ddz), maxZ = Math.max(originZ, originZ + ddz);
                    if (pos[0] < minX || pos[0] > maxX || pos[1] < minY || pos[1] > maxY
                            || pos[2] < minZ || pos[2] > maxZ) continue;
                }
                String actualType = normalizeId(entity.get("id") instanceof NbtString id ? id.value() : "");
                boolean accepted = true;
                for (TypeFilter filter : typeFilters) {
                    boolean typeMatch;
                    if (filter.tag()) {
                        List<String> tagTypes = entityTypeTagResolver.apply(filter.id());
                        typeMatch = tagTypes != null && tagTypes.stream().map(TargetSelector::normalizeId)
                                .anyMatch(actualType::equals);
                    } else {
                        typeMatch = actualType.equals(filter.id());
                    }
                    if (typeMatch == filter.negated()) {
                        accepted = false;
                        break;
                    }
                }
                if (!accepted) continue;
                for (TagFilter filter : tagFilters) {
                    if (hasTag(entity, filter.tag()) == filter.negated()) {
                        accepted = false;
                        break;
                    }
                }
                if (!accepted) continue;
                for (NbtFilter filter : nbtFilters) {
                    if (NbtMatcher.matches(filter.pattern(), entity) == filter.negated()) {
                        accepted = false;
                        break;
                    }
                }
                if (!accepted) continue;
                if (!gameModeFilters.isEmpty()) {
                    if (!isPlayer(entity)) continue;
                    int gameMode = playerGameMode(entity);
                    if (gameMode < 0) continue;
                    for (GameModeFilter filter : gameModeFilters) {
                        if ((gameMode == filter.mode()) == filter.negated()) {
                            accepted = false;
                            break;
                        }
                    }
                    if (!accepted) continue;
                }
                if (!teamFilters.isEmpty()) {
                    if (teams == null) {
                        throw new CommandExecutionException(
                                "目标选择器的 team 参数需要团队上下文");
                    }
                    String currentTeam = teams.teamNameOf(FunctionSimulator.scoreHolderKey(target));
                    for (TeamFilter filter : teamFilters) {
                        if (filter.team().equals(currentTeam) == filter.negated()) {
                            accepted = false;
                            break;
                        }
                    }
                    if (!accepted) continue;
                }
                if (!scoreFilters.isEmpty()) {
                    if (scoreboard == null) {
                        throw new CommandExecutionException(
                                "目标选择器的 scores 参数需要计分板上下文");
                    }
                    String holder = FunctionSimulator.scoreHolderKey(target);
                    for (ScoreFilter filter : scoreFilters) {
                        Integer value = scoreboard.get(holder, filter.objective());
                        if (value == null || !filter.matches(value)) {
                            accepted = false;
                            break;
                        }
                    }
                    if (!accepted) continue;
                }
                result.add(target);
            }
            SortOrder order = sort != null ? sort : switch (variable) {
                case NEAREST_PLAYER -> SortOrder.NEAREST;
                case RANDOM_PLAYER -> SortOrder.RANDOM;
                default -> SortOrder.ARBITRARY;
            };
            if (order == SortOrder.NEAREST || order == SortOrder.FURTHEST) {
                result.sort(Comparator.comparingDouble(Target::distance));
                if (order == SortOrder.FURTHEST) Collections.reverse(result);
            } else if (order == SortOrder.RANDOM) {
                Collections.shuffle(result, new Random(0x5EEDL ^ variable.ordinal()));
            }
            int max = maxResults();
            return result.size() > max ? List.copyOf(result.subList(0, max)) : List.copyOf(result);
        }
    }

    private record Range(double min, double max) {
        boolean contains(double value) {
            return value >= min && value <= max;
        }
    }

    private record TypeFilter(String id, boolean negated, boolean tag) {
    }

    private record TagFilter(String tag, boolean negated) {
    }

    private record NbtFilter(NbtCompound pattern, boolean negated) {
    }

    private record GameModeFilter(int mode, boolean negated) {
    }

    private record TeamFilter(String team, boolean negated) {
    }

    private record ScoreFilter(String objective, int min, int max) {
        boolean matches(int value) {
            return value >= min && value <= max;
        }
    }

    /** 玩家 NBT 的 playerGameType：0 生存、1 创造、2 冒险、3 旁观；缺失按生存处理。 */
    private static int playerGameMode(NbtCompound entity) {
        NbtTag tag = entity.get("playerGameType");
        if (tag == null) return 0;
        if (!(tag instanceof NbtScalar scalar) || tag instanceof NbtString) return -1;
        long value = scalar.asLong();
        return value >= 0 && value <= 3 ? (int) value : -1;
    }

    private static void parseScoreFilters(String raw, List<ScoreFilter> filters) {
        String value = raw.trim();
        if (!value.startsWith("{") || !value.endsWith("}")
                || matchingClose(value, 0, '{', '}') != value.length() - 1) {
            throw new CommandExecutionException("scores 参数需要 {...} 记分项范围列表：" + value);
        }
        String body = value.substring(1, value.length() - 1).trim();
        if (body.isEmpty()) {
            return;
        }
        for (String piece : splitTopLevel(body)) {
            String item = piece.trim();
            if (item.isEmpty()) {
                throw new CommandExecutionException("scores 的记分项条目不能为空：" + value);
            }
            int equals = item.indexOf('=');
            if (equals <= 0) {
                throw new CommandExecutionException("scores 的记分项条目必须是 <objective>=<range>：" + item);
            }
            String objective = item.substring(0, equals).trim();
            String range = item.substring(equals + 1).trim();
            if (!objective.matches("[-+._A-Za-z0-9]+")) {
                throw new CommandExecutionException(
                        "scores 的记分项名称只能包含 -、+、.、_、A-Z、a-z、0-9：" + objective);
            }
            int[] bounds = parseScoreSelectorRange(range);
            filters.add(new ScoreFilter(objective, bounds[0], bounds[1]));
        }
    }

    private static int[] parseScoreSelectorRange(String raw) {
        String value = raw.trim();
        if (value.startsWith("!")) {
            throw new CommandExecutionException(
                    "scores 的分数范围不支持取反（! 仅适用于基岩版）：" + raw);
        }
        if (value.contains("..")) {
            int separator = value.indexOf("..");
            String left = value.substring(0, separator).trim();
            String right = value.substring(separator + 2).trim();
            int min = left.isEmpty() ? Integer.MIN_VALUE : parseScoreSelectorBound(left, raw);
            int max = right.isEmpty() ? Integer.MAX_VALUE : parseScoreSelectorBound(right, raw);
            if (min > max) {
                throw new CommandExecutionException("scores 范围最小值不能大于最大值：" + raw);
            }
            return new int[]{min, max};
        }
        int exact = parseScoreSelectorBound(value, raw);
        return new int[]{exact, exact};
    }

    private static int parseScoreSelectorBound(String bound, String fullRange) {
        if (!bound.matches("[+-]?[0-9]+")) {
            throw new CommandExecutionException("scores 范围必须是 32 位整数或整数范围：" + fullRange);
        }
        try {
            return Integer.parseInt(bound);
        } catch (NumberFormatException exception) {
            throw new CommandExecutionException("scores 范围超出 32 位整数范围：" + fullRange);
        }
    }

    private static Range parseRange(String raw) {
        String value = raw.trim();
        try {
            if (value.contains("..")) {
                int split = value.indexOf("..");
                String left = value.substring(0, split);
                String right = value.substring(split + 2);
                double min = left.isEmpty() ? -Double.MAX_VALUE : Double.parseDouble(left);
                double max = right.isEmpty() ? Double.MAX_VALUE : Double.parseDouble(right);
                if (min > max) throw new CommandExecutionException("distance 范围最小值不能大于最大值：" + raw);
                return new Range(min, max);
            }
            double exact = Double.parseDouble(value);
            if (exact < 0) throw new CommandExecutionException("distance 不能为负数：" + raw);
            return new Range(exact, exact);
        } catch (NumberFormatException exception) {
            throw new CommandExecutionException("distance 范围无效：" + raw);
        }
    }

    private static double coordinate(String raw, double origin, String name) {
        try {
            if (raw.startsWith("~")) {
                String offset = raw.substring(1);
                return offset.isEmpty() ? origin : origin + Double.parseDouble(offset);
            }
            return Double.parseDouble(raw);
        } catch (NumberFormatException exception) {
            throw new CommandExecutionException(name + " 坐标无效：" + raw);
        }
    }

    private static double parseDouble(String raw, String name) {
        try {
            return Double.parseDouble(raw);
        } catch (NumberFormatException exception) {
            throw new CommandExecutionException(name + " 必须是数字：" + raw);
        }
    }

    public static double[] position(NbtCompound entity) {
        if (entity.get("Pos") instanceof NbtList pos && pos.size() >= 3
                && pos.get(0) instanceof NbtScalar x && pos.get(1) instanceof NbtScalar y
                && pos.get(2) instanceof NbtScalar z) {
            return new double[]{x.asDouble(), y.asDouble(), z.asDouble()};
        }
        return new double[]{0, 0, 0};
    }

    /** 实体 NBT 的 Rotation（yaw、pitch）；缺失时按 0、0 处理。 */
    public static double[] rotation(NbtCompound entity) {
        if (entity.get("Rotation") instanceof NbtList rotation && rotation.size() >= 2
                && rotation.get(0) instanceof NbtScalar yaw
                && rotation.get(1) instanceof NbtScalar pitch) {
            return new double[]{yaw.asDouble(), pitch.asDouble()};
        }
        return new double[]{0, 0};
    }

    private static double distance(NbtCompound entity, double x, double y, double z) {
        double[] pos = position(entity);
        double dx0 = pos[0] - x;
        double dy0 = pos[1] - y;
        double dz0 = pos[2] - z;
        return Math.sqrt(dx0 * dx0 + dy0 * dy0 + dz0 * dz0);
    }

    private static boolean isPlayer(NbtCompound entity) {
        return entity.get("id") instanceof NbtString id && normalizeId(id.value()).equals("minecraft:player");
    }

    private static boolean hasTag(NbtCompound entity, String tag) {
        if (!(entity.get("Tags") instanceof NbtList tags)) return false;
        for (int i = 0; i < tags.size(); i++) {
            if (tags.get(i) instanceof NbtString value && value.value().equals(tag)) return true;
        }
        return false;
    }

    private static String normalizeId(String id) {
        return id.contains(":") ? id : "minecraft:" + id;
    }

    private static int matchingClose(String text, int open, char openChar, char closeChar) {
        int depth = 0;
        char quote = 0;
        boolean escaped = false;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != 0) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == quote) quote = 0;
                continue;
            }
            if (c == '"' || c == '\'') quote = c;
            else if (c == openChar) depth++;
            else if (c == closeChar) {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }

    private static List<String> splitTopLevel(String body) {
        List<String> parts = new ArrayList<>();
        int square = 0, curly = 0, paren = 0;
        char quote = 0;
        boolean escaped = false;
        int start = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (quote != 0) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == quote) quote = 0;
                continue;
            }
            if (c == '"' || c == '\'') quote = c;
            else if (c == '[') square++;
            else if (c == ']') square--;
            else if (c == '{') curly++;
            else if (c == '}') curly--;
            else if (c == '(') paren++;
            else if (c == ')') paren--;
            else if (c == ',' && square == 0 && curly == 0 && paren == 0) {
                parts.add(body.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(body.substring(start));
        return parts;
    }
}
