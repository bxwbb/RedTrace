package io.github.bxwbb.simulate;

import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtMatcher;
import io.github.bxwbb.storage.NbtPath;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 求值 {@code execute if predicate} 使用的内联谓词。
 *
 * <p>同一套求值规则也被调试器的条件断点和 watch 表达式复用。</p>
 */
public final class PredicateEvaluator {
    private static final Random RANDOM = new Random(0x5EED_2026L);
    private static final ThreadLocal<TraceCollector> TRACE = new ThreadLocal<>();

    /** 带步骤树的谓词求值结果。 */
    public record PredicateTrace(boolean passed, ExecuteTrace trace) {
    }

    private PredicateEvaluator() {
    }

    public static boolean evaluate(NbtTag predicate, NbtStorage storage) {
        return evaluate(predicate, storage, null);
    }

    public static boolean evaluate(NbtTag predicate, NbtStorage storage, Scoreboard scoreboard) {
        TraceCollector collector = TRACE.get();
        TraceFrame frame = null;
        if (collector != null) {
            frame = new TraceFrame(predicateLabel(predicate), collector.current);
            if (collector.current != null) {
                collector.current.children.add(frame);
            } else {
                collector.root = frame;
            }
            collector.current = frame;
        }
        boolean result = false;
        try {
            result = evaluateCore(predicate, storage, scoreboard);
            return result;
        } finally {
            if (frame != null) {
                frame.label = frame.label + (result ? "：通过" : "：不通过");
                collector.current = frame.parent;
            }
        }
    }

    public static PredicateTrace evaluateDetailed(NbtTag predicate, NbtStorage storage, Scoreboard scoreboard) {
        TraceCollector previous = TRACE.get();
        TraceCollector collector = new TraceCollector();
        TRACE.set(collector);
        try {
            boolean passed = evaluate(predicate, storage, scoreboard);
            ExecuteTrace trace = collector.root == null ? ExecuteTrace.leaf("谓词求值") : collector.root.toTrace();
            return new PredicateTrace(passed, trace);
        } finally {
            if (previous == null) TRACE.remove();
            else TRACE.set(previous);
        }
    }

    /**
     * 判断谓词求值是否会读取计分板。当前包括 entity_scores，以及在条件中嵌套的数值提供器。
     * 以后新增读取计分板的谓词类型时，在这里登记对应的字段/子结构即可。
     */
    public static boolean usesScoreboard(NbtTag predicate) {
        if (predicate instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) {
                if (usesScoreboard(list.get(i))) {
                    return true;
                }
            }
            return false;
        }
        if (!(predicate instanceof NbtCompound compound)) {
            return false;
        }
        String type = detectorString(compound, "type");
        if (type == null) {
            // 原版 JSON 也使用 condition 字段；同时识别，便于以后接入原版谓词文件。
            type = detectorString(compound, "condition");
        }
        if (type == null) {
            return false;
        }
        int colon = type.indexOf(':');
        if (colon >= 0) {
            type = type.substring(colon + 1);
        }
        return switch (type) {
            case "entity_scores" -> true;
            case "all_of", "any_of" -> usesScoreboard(compound.get("terms"));
            case "inverted" -> usesScoreboard(compound.get("term"));
            case "int_value_check", "float_value_check" ->
                    NumericProviderEvaluator.usesScoreboard(compound.get("value"))
                            || NumericProviderEvaluator.usesScoreboard(compound.get("test"));
            case "random_chance" -> NumericProviderEvaluator.usesScoreboard(compound.get("chance"));
            default -> false;
        };
    }

    private static String detectorString(NbtCompound compound, String key) {
        return compound.get(key) instanceof NbtString string ? string.value() : null;
    }

    private static boolean evaluateCore(NbtTag predicate, NbtStorage storage, Scoreboard scoreboard) {
        if (predicate instanceof NbtScalar scalar && !(scalar instanceof NbtString)) {
            return scalar.asDouble() != 0.0d;
        }
        if (!(predicate instanceof NbtCompound compound)) {
            throw new CommandExecutionException("谓词必须是 true/false 或带 type 的复合标签，实际为 "
                    + predicate.toSnbt());
        }
        String type = requirePredicateType(compound);
        int separator = type.indexOf(':');
        if (separator >= 0) {
            type = type.substring(separator + 1);
        }
        return switch (type) {
            case "all_of", "any_of" -> {
                NbtTag termsTag = compound.get("terms");
                boolean all = type.equals("all_of");
                if (termsTag == null) {
                    throw new CommandExecutionException("谓词 " + type + " 需要字段 terms");
                }
                if (!(termsTag instanceof NbtList terms)) {
                    yield evaluate(termsTag, storage, scoreboard);
                }
                for (int i = 0; i < terms.size(); i++) {
                    boolean value = evaluate(terms.get(i), storage, scoreboard);
                    if (all && !value) {
                        yield false;
                    }
                    if (!all && value) {
                        yield true;
                    }
                }
                yield all;
            }
            case "inverted" -> {
                NbtTag term = compound.get("term");
                if (term == null) {
                    throw new CommandExecutionException("谓词 inverted 需要字段 term");
                }
                yield !evaluate(term, storage, scoreboard);
            }
            case "int_value_check" -> {
                NbtTag valueTag = compound.get("value");
                NbtTag testTag = compound.get("test");
                if (valueTag == null || testTag == null) {
                    throw new CommandExecutionException("int_value_check 需要 value 和 test 字段");
                }
                int value = NumericProviderEvaluator.integer(valueTag, storage);
                traceDetail(new ExecuteTrace("检查值", List.of(providerTrace(valueTag, storage, true))));
                traceDetail(testTrace(testTag, storage, true));
                if (testTag instanceof NbtCompound test
                        && (test.contains("min") || test.contains("max"))) {
                    if (test.get("min") != null
                            && value < NumericProviderEvaluator.integer(test.get("min"), storage)) {
                        yield false;
                    }
                    if (test.get("max") != null
                            && value > NumericProviderEvaluator.integer(test.get("max"), storage)) {
                        yield false;
                    }
                    yield true;
                }
                yield value == NumericProviderEvaluator.integer(testTag, storage);
            }
            case "float_value_check" -> {
                NbtTag valueTag = compound.get("value");
                NbtTag testTag = compound.get("test");
                if (valueTag == null || testTag == null) {
                    throw new CommandExecutionException("float_value_check 需要 value 和 test 字段");
                }
                float value = NumericProviderEvaluator.floating(valueTag, storage);
                traceDetail(new ExecuteTrace("检查值", List.of(providerTrace(valueTag, storage, false))));
                traceDetail(testTrace(testTag, storage, false));
                if (testTag instanceof NbtCompound test && (test.contains("min") || test.contains("max"))) {
                    if (test.get("min") != null
                            && value < NumericProviderEvaluator.floating(test.get("min"), storage)) yield false;
                    if (test.get("max") != null
                            && value > NumericProviderEvaluator.floating(test.get("max"), storage)) yield false;
                    yield true;
                }
                yield value == NumericProviderEvaluator.floating(testTag, storage);
            }
            case "random_chance" -> {
                NbtTag chanceTag = compound.get("chance");
                if (chanceTag == null) throw new CommandExecutionException("random_chance 需要 chance 字段");
                float chance = NumericProviderEvaluator.floating(chanceTag, storage);
                traceDetail(new ExecuteTrace("概率", List.of(providerTrace(chanceTag, storage, false),
                        ExecuteTrace.leaf("概率值：" + chance))));
                yield RANDOM.nextFloat() < chance;
            }
            case "entity_scores" -> {
                if (scoreboard == null) yield false;
                String entity = requireString(compound, "entity");
                String holder = entity.equals("this") || entity.equals("@s") ? "@s" : entity;
                NbtTag scoresTag = compound.get("scores");
                if (!(scoresTag instanceof NbtCompound scores) || scores.size() == 0) {
                    throw new CommandExecutionException("entity_scores 需要非空的 scores 复合标签");
                }
                boolean all = true;
                List<ExecuteTrace> scoreDetails = new ArrayList<>();
                scoreDetails.add(ExecuteTrace.leaf("实体：" + holder));
                for (String objective : scores.keys()) {
                    Integer score = scoreboard.get(holder, objective);
                    scoreDetails.add(ExecuteTrace.leaf(objective + " = " + (score == null ? "（未设置）" : score)));
                    if (score == null) { all = false; break; }
                    if (!matchesIntegerTest(score, scores.get(objective), storage)) { all = false; break; }
                }
                traceDetail(new ExecuteTrace("检查分数", scoreDetails));
                yield all;
            }
            case "weather_check" -> {
                // 没有天气状态模型：模拟世界默认晴朗。
                traceDetail(ExecuteTrace.leaf("当前天气：晴朗（raining=false, thundering=false）"));
                yield !truthy(compound.get("raining")) && !truthy(compound.get("thundering"));
            }
            case "storage" -> {
                String storageId = requireString(compound, "storage");
                String pathText = requireString(compound, "path");
                traceDetail(new ExecuteTrace("检查存储", List.of(ExecuteTrace.leaf("NBT 存储：" + storageId),
                        ExecuteTrace.leaf("路径：" + pathText),
                        ExecuteTrace.leaf("匹配模式：" + (compound.get("match") == null ? "仅检查存在"
                                : compound.get("match").toSnbt())))));
                NbtCompound root = storage.findRoot(storageId);
                if (root == null) {
                    yield false;
                }
                NbtPath path;
                try {
                    path = NbtPath.parse(pathText);
                } catch (IllegalArgumentException exception) {
                    throw new CommandExecutionException("storage 谓词中的路径无效：" + pathText);
                }
                java.util.List<NbtTag> values = path.get(root);
                if (values.isEmpty()) {
                    yield false;
                }
                NbtTag match = compound.get("match");
                if (match == null) {
                    yield true;
                }
                boolean matched = false;
                for (NbtTag value : values) {
                    if (NbtMatcher.matches(match, value)) {
                        matched = true;
                        break;
                    }
                }
                yield matched;
            }
            default -> throw new CommandExecutionException("不支持的谓词类型：" + type);
        };
    }

    private static String requireString(NbtCompound compound, String key) {
        NbtTag tag = compound.get(key);
        if (!(tag instanceof NbtString string)) {
            throw new CommandExecutionException("谓词字段 " + key + " 必须是字符串");
        }
        return string.value();
    }

    /** 数据包谓词 JSON 使用 condition 字段，RedTrace 内联谓词使用 type 字段。 */
    private static String requirePredicateType(NbtCompound compound) {
        NbtTag tag = compound.get("type");
        if (tag == null) {
            tag = compound.get("condition");
        }
        if (!(tag instanceof NbtString string)) {
            throw new CommandExecutionException("谓词需要字符串字段 type 或 condition");
        }
        return string.value();
    }

    private static boolean matchesIntegerTest(int value, NbtTag test, NbtStorage storage) {
        if (test instanceof NbtCompound range && (range.contains("min") || range.contains("max"))) {
            if (range.get("min") != null && value < NumericProviderEvaluator.integer(range.get("min"), storage)) {
                return false;
            }
            if (range.get("max") != null && value > NumericProviderEvaluator.integer(range.get("max"), storage)) {
                return false;
            }
            return true;
        }
        return value == NumericProviderEvaluator.integer(test, storage);
    }

    private static boolean truthy(NbtTag tag) {
        if (tag == null) return false;
        if (tag instanceof NbtScalar scalar && !(scalar instanceof NbtString)) return scalar.asDouble() != 0.0d;
        throw new CommandExecutionException("谓词布尔字段必须是 true 或 false");
    }

    private static String predicateLabel(NbtTag predicate) {
        if (!(predicate instanceof NbtCompound compound)) {
            return "常量检查（" + predicate.toSnbt() + "）";
        }
        NbtTag typeTag = compound.get("type");
        if (typeTag == null) {
            typeTag = compound.get("condition");
        }
        String type = typeTag instanceof NbtString s ? s.value() : "未知谓词";
        int colon = type.indexOf(':');
        if (colon >= 0) type = type.substring(colon + 1);
        return switch (type) {
            case "all_of" -> "all_of：全部通过";
            case "any_of" -> "any_of：任一通过";
            case "inverted" -> "inverted：取反";
            case "int_value_check" -> "int_value_check：整型检查";
            case "float_value_check" -> "float_value_check：浮点检查";
            case "random_chance" -> "random_chance：概率检查";
            case "entity_scores" -> "entity_scores：记分板检查";
            case "weather_check" -> "weather_check：天气检查";
            case "storage" -> "storage：NBT 存储检查";
            default -> type;
        };
    }

    private static ExecuteTrace testTrace(NbtTag testTag, NbtStorage storage, boolean integer) {
        if (testTag instanceof NbtCompound test && (test.contains("min") || test.contains("max"))) {
            List<ExecuteTrace> bounds = new ArrayList<>();
            if (test.get("min") != null) {
                bounds.add(new ExecuteTrace("最小值", List.of(providerTrace(test.get("min"), storage, integer))));
            }
            if (test.get("max") != null) {
                bounds.add(new ExecuteTrace("最大值", List.of(providerTrace(test.get("max"), storage, integer))));
            }
            return new ExecuteTrace("测试范围", bounds);
        }
        return new ExecuteTrace("测试相等", List.of(providerTrace(testTag, storage, integer)));
    }

    private static ExecuteTrace providerTrace(NbtTag provider, NbtStorage storage, boolean integer) {
        String result = "求值失败";
        TraceCollector previous = TRACE.get();
        TRACE.set(null);
        try {
            result = integer ? Integer.toString(NumericProviderEvaluator.integer(provider, storage))
                    : Float.toString(NumericProviderEvaluator.floating(provider, storage));
        } catch (RuntimeException ignored) {
            // 保留“求值失败”
        } finally {
            if (previous == null) TRACE.remove();
            else TRACE.set(previous);
        }
        if (!(provider instanceof NbtCompound c)) {
            return new ExecuteTrace("常量", List.of(ExecuteTrace.leaf("值：" + provider.toSnbt()),
                    ExecuteTrace.leaf("结果：" + result)));
        }
        NbtTag typeTag = c.get("type");
        String type = typeTag instanceof NbtString s ? s.value() : "未知";
        int colon = type.indexOf(':');
        if (colon >= 0) type = type.substring(colon + 1);
        String label = switch (type) {
            case "constant" -> "常量";
            case "storage" -> "NBT 存储";
            case "add" -> "add：求和";
            case "mul" -> "mul：乘积";
            case "sub" -> "sub：相减";
            case "div" -> "div：除法";
            case "mod" -> "mod：取余";
            case "min" -> "min：最小值";
            case "max" -> "max：最大值";
            case "avg" -> "avg：平均值";
            case "abs" -> "abs：绝对值";
            case "negate" -> "negate：取负";
            case "conditional" -> "conditional：条件选择";
            default -> type;
        };
        List<ExecuteTrace> children = new ArrayList<>();
        children.add(ExecuteTrace.leaf("类型：" + switch (type) {
            case "constant" -> "常量";
            case "storage" -> "NBT 存储";
            default -> type;
        }));
        switch (type) {
            case "constant" -> {
                if (c.get("value") != null) children.add(ExecuteTrace.leaf("值：" + c.get("value").toSnbt()));
            }
            case "storage" -> {
                if (c.get("storage") instanceof NbtString s) children.add(ExecuteTrace.leaf("NBT 存储：" + s.value()));
                if (c.get("path") instanceof NbtString p) children.add(ExecuteTrace.leaf("路径：" + p.value()));
                if (c.get("fallback") != null) {
                    children.add(new ExecuteTrace("回退", List.of(providerTrace(c.get("fallback"), storage, integer))));
                }
            }
            default -> {
                if (c.get("inputs") instanceof NbtList list) {
                    for (int i = 0; i < list.size(); i++) {
                        children.add(new ExecuteTrace("输入 " + (i + 1),
                                List.of(providerTrace(list.get(i), storage, integer))));
                    }
                }
                for (String field : List.of("left", "right", "base", "exponent", "input")) {
                    if (c.get(field) != null) {
                        children.add(new ExecuteTrace(field, List.of(providerTrace(c.get(field), storage, integer))));
                    }
                }
            }
        }
        children.add(ExecuteTrace.leaf("结果：" + result));
        return new ExecuteTrace(label, children);
    }

    private static void traceDetail(ExecuteTrace node) {
        TraceCollector collector = TRACE.get();
        if (collector != null && collector.current != null) {
            collector.current.children.add(node);
        }
    }

    private static final class TraceCollector {
        private TraceFrame root;
        private TraceFrame current;
    }

    private static final class TraceFrame {
        private String label;
        private final TraceFrame parent;
        private final List<Object> children = new ArrayList<>();

        private TraceFrame(String label, TraceFrame parent) {
            this.label = label;
            this.parent = parent;
        }

        private ExecuteTrace toTrace() {
            List<ExecuteTrace> result = new ArrayList<>();
            for (Object child : children) {
                result.add(child instanceof TraceFrame frame ? frame.toTrace() : (ExecuteTrace) child);
            }
            return new ExecuteTrace(label, result);
        }
    }
}
