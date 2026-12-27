package io.github.bxwbb.simulate;

import io.github.bxwbb.storage.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** Java 26.3 数值提供器的内联求值子集：整数与浮点分开计算。 */
final class NumericProviderEvaluator {
    private static final Random RANDOM = new Random(0x5EED_2026L);

    private NumericProviderEvaluator() {
    }

    /**
     * 判断整数/浮点数值提供器是否会读取计分板：score 提供器，或任意子提供器/条件谓词中
     * 依赖计分板的部分。以后接入 score 提供器或谓词条件时，这里会直接覆盖。
     */
    static boolean usesScoreboard(NbtTag provider) {
        if (provider instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) {
                if (usesScoreboard(list.get(i))) {
                    return true;
                }
            }
            return false;
        }
        if (!(provider instanceof NbtCompound compound)) {
            return false;
        }
        if (compound.get("type") instanceof NbtString type) {
            String normalized = type.value();
            int colon = normalized.indexOf(':');
            if (colon >= 0) {
                normalized = normalized.substring(colon + 1);
            }
            if (normalized.equals("score")) {
                return true;
            }
        }
        if (PredicateEvaluator.usesScoreboard(compound)) {
            return true;
        }
        for (String key : compound.keys()) {
            if (usesScoreboard(compound.get(key))) {
                return true;
            }
        }
        return false;
    }

    static int integer(NbtTag provider, NbtStorage storage) {
        return evalInteger(provider, storage, 0);
    }

    static float floating(NbtTag provider, NbtStorage storage) {
        return evalFloat(provider, storage, 0);
    }

    private static String type(NbtCompound c) {
        NbtTag t = c.get("type");
        if (!(t instanceof NbtString s)) {
            throw new CommandExecutionException("数值提供器缺少字符串字段 type");
        }
        String v = s.value();
        int colon = v.indexOf(':');
        return colon < 0 ? v : v.substring(colon + 1);
    }

    private static NbtTag require(NbtCompound c, String key) {
        NbtTag tag = c.get(key);
        if (tag == null) {
            throw new CommandExecutionException("数值提供器缺少字段 " + key);
        }
        return tag;
    }

    private static List<NbtTag> inputs(NbtCompound c, String key) {
        NbtTag tag = require(c, key);
        List<NbtTag> result = new ArrayList<>();
        if (tag instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) {
                result.add(list.get(i));
            }
        } else {
            result.add(tag);
        }
        return result;
    }

    private static int asInt(NbtTag tag) {
        if (tag instanceof NbtByte b) return b.value();
        if (tag instanceof NbtShort s) return s.value();
        if (tag instanceof NbtInt i) return i.value();
        if (tag instanceof NbtLong l) {
            if (l.value() < Integer.MIN_VALUE || l.value() > Integer.MAX_VALUE) {
                throw new CommandExecutionException("整数数值提供器结果超出 32 位范围");
            }
            return (int) l.value();
        }
        if (tag instanceof NbtFloat || tag instanceof NbtDouble) {
            double d = ((NbtScalar) tag).asDouble();
            if (!Double.isFinite(d) || d < Integer.MIN_VALUE || d > Integer.MAX_VALUE) {
                throw new CommandExecutionException("整数数值提供器结果超出 32 位范围");
            }
            return (int) d;
        }
        throw new CommandExecutionException("整数数值提供器需要整数类型，实际为 " + tag.toSnbt());
    }

    private static float asFloat(NbtTag tag) {
        if (!(tag instanceof NbtScalar scalar) || scalar instanceof NbtString) {
            throw new CommandExecutionException("浮点数值提供器需要数字类型，实际为 " + tag.toSnbt());
        }
        float f = (float) scalar.asDouble();
        if (!Float.isFinite(f)) {
            throw new CommandExecutionException("浮点数值提供器结果不是有限数");
        }
        return f;
    }

    private static int checkedInt(long value) {
        if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            throw new CommandExecutionException("整数数值提供器结果超出 32 位范围：" + value);
        }
        return (int) value;
    }

    private static int evalInteger(NbtTag provider, NbtStorage storage, int depth) {
        if (depth > 64) throw new CommandExecutionException("数值提供器嵌套过深");
        if (provider instanceof NbtByte || provider instanceof NbtShort || provider instanceof NbtInt
                || provider instanceof NbtLong) {
            return asInt(provider);
        }
        if (!(provider instanceof NbtCompound c)) {
            throw new CommandExecutionException("不支持的整数数值提供器：" + provider.toSnbt());
        }
        String type = type(c);
        return switch (type) {
            case "constant" -> asInt(require(c, "value"));
            case "storage" -> storageInteger(c, storage, 0, depth);
            case "add", "mul", "min", "max", "avg" -> aggregateInteger(type, c, storage, depth);
            case "sub" -> checkedInt((long) evalInteger(require(c, "left"), storage, depth + 1)
                    - evalInteger(require(c, "right"), storage, depth + 1));
            case "div", "mod", "floor_div", "floor_mod" -> binaryInteger(type, c, storage, depth);
            case "pow" -> intPow(c, storage, depth);
            case "abs" -> checkedInt(Math.abs((long) evalInteger(require(c, "input"), storage, depth + 1)));
            case "negate" -> checkedInt(-(long) evalInteger(require(c, "input"), storage, depth + 1));
            case "from_float" -> checkedInt((long) (int) evalFloat(require(c, "input"), storage, depth + 1));
            case "conditional", "number_dispatcher" -> dispatchInteger(type, c, storage, depth);
            case "binomial" -> binomial(c, storage, depth);
            case "uniform" -> {
                int min = evalInteger(require(c, "min"), storage, depth + 1);
                int max = evalInteger(require(c, "max"), storage, depth + 1);
                if (min > max) { int t = min; min = max; max = t; }
                long span = (long) max - min + 1;
                yield checkedInt((long) min + (long) Math.floorMod(RANDOM.nextLong(), span));
            }
            case "weighted_list" -> weightedInteger(c, storage, depth);
            default -> throw new CommandExecutionException("不支持的整数数值提供器类型：" + type);
        };
    }

    private static int storageInteger(NbtCompound c, NbtStorage storage, int fallback, int depth) {
        NbtTag storageId = c.get("storage");
        NbtTag path = c.get("path");
        if (storageId instanceof NbtString s && path instanceof NbtString p) {
            NbtCompound root = findStorageRoot(storage, s.value());
            if (root != null) {
                List<NbtTag> values = NbtPath.parse(p.value()).get(root);
                if (values.size() == 1) {
                    try {
                        return asInt(values.getFirst());
                    } catch (RuntimeException ignored) {
                        // fallback below
                    }
                }
            }
        }
        NbtTag fb = c.get("fallback");
        return fb == null ? fallback : evalInteger(fb, storage, depth + 1);
    }

    private static int aggregateInteger(String type, NbtCompound c, NbtStorage storage, int depth) {
        List<NbtTag> items = inputs(c, "inputs");
        if (type.equals("avg") && items.isEmpty()) {
            throw new CommandExecutionException("整数 avg 数值提供器没有输入");
        }
        if (type.equals("min") && items.isEmpty()) return Integer.MAX_VALUE;
        if (type.equals("max") && items.isEmpty()) return Integer.MIN_VALUE;
        long value = switch (type) {
            case "mul" -> 1;
            case "min" -> Integer.MAX_VALUE;
            case "max" -> Integer.MIN_VALUE;
            default -> 0;
        };
        for (NbtTag item : items) {
            int v = evalInteger(item, storage, depth + 1);
            switch (type) {
                case "add", "avg" -> value += v;
                case "mul" -> value *= v;
                case "min" -> value = Math.min(value, v);
                case "max" -> value = Math.max(value, v);
                default -> throw new AssertionError(type);
            }
        }
        if (type.equals("avg")) value /= items.size();
        return checkedInt(value);
    }

    private static int binaryInteger(String type, NbtCompound c, NbtStorage storage, int depth) {
        long left = evalInteger(require(c, "left"), storage, depth + 1);
        long right = evalInteger(require(c, "right"), storage, depth + 1);
        if (right == 0) throw new CommandExecutionException("整数数值提供器的除数不能为 0");
        return switch (type) {
            case "div" -> checkedInt(left / right);
            case "mod" -> checkedInt(left % right);
            case "floor_div" -> checkedInt(Math.floorDiv(left, right));
            case "floor_mod" -> checkedInt(Math.floorMod(left, right));
            default -> throw new AssertionError(type);
        };
    }

    private static int intPow(NbtCompound c, NbtStorage storage, int depth) {
        long base = evalInteger(require(c, "base"), storage, depth + 1);
        long exponent = evalInteger(require(c, "exponent"), storage, depth + 1);
        if (base == 0 && exponent == 0) throw new CommandExecutionException("整数 pow 的 0^0 未定义");
        if (exponent < 0) throw new CommandExecutionException("整数 pow 的指数不能为负数");
        long result = 1;
        for (long i = 0; i < exponent; i++) {
            result *= base;
            if (result < Integer.MIN_VALUE || result > Integer.MAX_VALUE) {
                throw new CommandExecutionException("整数 pow 结果超出 32 位范围");
            }
        }
        return (int) result;
    }

    private static int dispatchInteger(String type, NbtCompound c, NbtStorage storage, int depth) {
        if (type.equals("conditional")) {
            boolean ok = PredicateEvaluator.evaluate(require(c, "condition"), storage);
            NbtTag chosen = ok ? require(c, "on_true") : c.get("on_false");
            return chosen == null ? 0 : evalInteger(chosen, storage, depth + 1);
        }
        NbtTag casesTag = c.get("cases");
        if (casesTag instanceof NbtList cases) {
            for (int i = 0; i < cases.size(); i++) {
                if (cases.get(i) instanceof NbtCompound entry
                        && PredicateEvaluator.evaluate(require(entry, "condition"), storage)) {
                    return evalInteger(require(entry, "value"), storage, depth + 1);
                }
            }
        }
        NbtTag fallback = c.get("default");
        return fallback == null ? 0 : evalInteger(fallback, storage, depth + 1);
    }

    private static int weightedInteger(NbtCompound c, NbtStorage storage, int depth) {
        NbtTag distTag = require(c, "distribution");
        if (!(distTag instanceof NbtList list) || list.isEmpty()) {
            throw new CommandExecutionException("weighted_list 需要非空 distribution");
        }
        long total = 0;
        for (int i = 0; i < list.size(); i++) {
            if (!(list.get(i) instanceof NbtCompound item)) {
                throw new CommandExecutionException("weighted_list 的项必须是复合标签");
            }
            long weight = asInt(require(item, "weight"));
            if (weight <= 0) throw new CommandExecutionException("weighted_list 权重必须为正");
            total += weight;
        }
        long pick = Math.floorMod(RANDOM.nextLong(), total);
        for (int i = 0; i < list.size(); i++) {
            NbtCompound item = (NbtCompound) list.get(i);
            pick -= asInt(require(item, "weight"));
            if (pick < 0) return evalInteger(require(item, "data"), storage, depth + 1);
        }
        throw new AssertionError();
    }

    private static float evalFloat(NbtTag provider, NbtStorage storage, int depth) {
        if (depth > 64) throw new CommandExecutionException("数值提供器嵌套过深");
        if (provider instanceof NbtScalar scalar && !(scalar instanceof NbtString)) {
            return asFloat(provider);
        }
        if (!(provider instanceof NbtCompound c)) {
            throw new CommandExecutionException("不支持的浮点数值提供器：" + provider.toSnbt());
        }
        String type = type(c);
        return switch (type) {
            case "constant" -> asFloat(require(c, "value"));
            case "storage" -> storageFloat(c, storage, depth);
            case "add", "mul", "min", "max", "avg", "length" -> aggregateFloat(type, c, storage, depth);
            case "sub" -> (float) (evalFloat(require(c, "left"), storage, depth + 1)
                    - evalFloat(require(c, "right"), storage, depth + 1));
            case "div", "mod" -> binaryFloat(type, c, storage, depth);
            case "pow" -> floatPow(c, storage, depth);
            case "abs" -> Math.abs(evalFloat(require(c, "input"), storage, depth + 1));
            case "negate" -> -evalFloat(require(c, "input"), storage, depth + 1);
            case "from_int" -> (float) evalInteger(require(c, "input"), storage, depth + 1);
            case "floor" -> (float) Math.floor(evalFloat(require(c, "input"), storage, depth + 1));
            case "ceil" -> (float) Math.ceil(evalFloat(require(c, "input"), storage, depth + 1));
            case "round" -> (float) Math.round(evalFloat(require(c, "input"), storage, depth + 1));
            case "truncate" -> (float) (int) evalFloat(require(c, "input"), storage, depth + 1);
            case "sqrt" -> finiteFloat((float) Math.sqrt(evalFloat(require(c, "input"), storage, depth + 1)));
            case "sin" -> finiteFloat((float) Math.sin(evalFloat(require(c, "input"), storage, depth + 1)));
            case "cos" -> finiteFloat((float) Math.cos(evalFloat(require(c, "input"), storage, depth + 1)));
            case "conditional", "number_dispatcher" -> dispatchFloat(type, c, storage, depth);
            case "weighted_list" -> weightedFloat(c, storage, depth);
            case "uniform" -> {
                float min = evalFloat(require(c, "min"), storage, depth + 1);
                float max = evalFloat(require(c, "max"), storage, depth + 1);
                if (min > max) { float t = min; min = max; max = t; }
                yield finiteFloat(min + RANDOM.nextFloat() * (max - min));
            }
            default -> throw new CommandExecutionException("不支持的浮点数值提供器类型：" + type);
        };
    }

    private static float finiteFloat(float value) {
        if (!Float.isFinite(value)) throw new CommandExecutionException("浮点数值提供器结果不是有限数");
        return value;
    }

    private static float storageFloat(NbtCompound c, NbtStorage storage, int depth) {
        NbtTag storageId = c.get("storage");
        NbtTag path = c.get("path");
        if (storageId instanceof NbtString s && path instanceof NbtString p) {
            NbtCompound root = findStorageRoot(storage, s.value());
            if (root != null) {
                List<NbtTag> values = NbtPath.parse(p.value()).get(root);
                if (values.size() == 1 && values.getFirst() instanceof NbtScalar scalar
                        && !(scalar instanceof NbtString)) {
                    return (float) scalar.asDouble();
                }
            }
        }
        NbtTag fb = c.get("fallback");
        return fb == null ? 0.0f : evalFloat(fb, storage, depth + 1);
    }

    /** 数值提供器中的 storage 是资源位置：省略命名空间时默认补 minecraft:。 */
    private static NbtCompound findStorageRoot(NbtStorage storage, String storageId) {
        NbtCompound root = storage.findRoot(storageId);
        if (root == null && !storageId.contains(":")) {
            root = storage.findRoot("minecraft:" + storageId);
        }
        return root;
    }

    private static float aggregateFloat(String type, NbtCompound c, NbtStorage storage, int depth) {
        List<NbtTag> items = inputs(c, "inputs");
        if (type.equals("avg") && items.isEmpty()) throw new CommandExecutionException("浮点 avg 没有输入");
        if (type.equals("min") && items.isEmpty()) return Float.MAX_VALUE;
        if (type.equals("max") && items.isEmpty()) return -Float.MAX_VALUE;
        if (type.equals("length")) {
            double sum = 0;
            for (NbtTag item : items) {
                double v = evalFloat(item, storage, depth + 1);
                sum += v * v;
            }
            return finiteFloat((float) Math.sqrt(sum));
        }
        double value = switch (type) {
            case "mul" -> 1.0;
            case "min" -> Float.MAX_VALUE;
            case "max" -> -Float.MAX_VALUE;
            default -> 0.0;
        };
        for (NbtTag item : items) {
            float v = evalFloat(item, storage, depth + 1);
            switch (type) {
                case "add", "avg" -> value += v;
                case "mul" -> value *= v;
                case "min" -> value = Math.min(value, v);
                case "max" -> value = Math.max(value, v);
                default -> throw new AssertionError(type);
            }
        }
        if (type.equals("avg")) value /= items.size();
        return (float) value;
    }

    private static float binaryFloat(String type, NbtCompound c, NbtStorage storage, int depth) {
        float left = evalFloat(require(c, "left"), storage, depth + 1);
        float right = evalFloat(require(c, "right"), storage, depth + 1);
        if (right == 0.0f) throw new CommandExecutionException("浮点数值提供器的除数不能为 0");
        return finiteFloat(type.equals("div") ? left / right : left % right);
    }

    private static float floatPow(NbtCompound c, NbtStorage storage, int depth) {
        float base = evalFloat(require(c, "base"), storage, depth + 1);
        float exponent = evalFloat(require(c, "exponent"), storage, depth + 1);
        if (base == 0.0f && exponent == 0.0f) return Float.NaN;
        return finiteFloat((float) Math.pow(base, exponent));
    }

    private static float dispatchFloat(String type, NbtCompound c, NbtStorage storage, int depth) {
        if (type.equals("conditional")) {
            boolean ok = PredicateEvaluator.evaluate(require(c, "condition"), storage);
            NbtTag chosen = ok ? require(c, "on_true") : c.get("on_false");
            return chosen == null ? 0.0f : evalFloat(chosen, storage, depth + 1);
        }
        NbtTag casesTag = c.get("cases");
        if (casesTag instanceof NbtList cases) {
            for (int i = 0; i < cases.size(); i++) {
                if (cases.get(i) instanceof NbtCompound entry
                        && PredicateEvaluator.evaluate(require(entry, "condition"), storage)) {
                    return evalFloat(require(entry, "value"), storage, depth + 1);
                }
            }
        }
        NbtTag fallback = c.get("default");
        return fallback == null ? 0.0f : evalFloat(fallback, storage, depth + 1);
    }

    private static int binomial(NbtCompound c, NbtStorage storage, int depth) {
        int trials = evalInteger(require(c, "n"), storage, depth + 1);
        float probability = evalFloat(require(c, "p"), storage, depth + 1);
        if (trials < 0) throw new CommandExecutionException("binomial 的 n 不能为负数");
        if (trials > 1_000_000) throw new CommandExecutionException("binomial 的 n 过大");
        probability = Math.max(0.0f, Math.min(1.0f, probability));
        int successes = 0;
        for (int i = 0; i < trials; i++) {
            if (RANDOM.nextFloat() < probability) successes++;
        }
        return successes;
    }

    private static float weightedFloat(NbtCompound c, NbtStorage storage, int depth) {
        NbtTag distTag = require(c, "distribution");
        if (!(distTag instanceof NbtList list) || list.isEmpty()) {
            throw new CommandExecutionException("weighted_list 需要非空 distribution");
        }
        long total = 0;
        for (int i = 0; i < list.size(); i++) {
            if (!(list.get(i) instanceof NbtCompound item)) {
                throw new CommandExecutionException("weighted_list 的项必须是复合标签");
            }
            long weight = asInt(require(item, "weight"));
            if (weight <= 0) throw new CommandExecutionException("weighted_list 权重必须为正");
            total += weight;
        }
        long pick = Math.floorMod(RANDOM.nextLong(), total);
        for (int i = 0; i < list.size(); i++) {
            NbtCompound item = (NbtCompound) list.get(i);
            pick -= asInt(require(item, "weight"));
            if (pick < 0) return evalFloat(require(item, "data"), storage, depth + 1);
        }
        throw new AssertionError();
    }

    /** 生成整数提供器的计算步骤树；顶层 result 是本次实际计算结果。 */
    static ExecuteTrace traceInteger(NbtTag provider, NbtStorage storage, int result) {
        return new ExecuteTrace("数值提供器计算树：整数 → " + result,
                List.of(traceProvider(provider, storage, result, true)));
    }

    static ExecuteTrace traceFloat(NbtTag provider, NbtStorage storage, float result) {
        return new ExecuteTrace("数值提供器计算树：浮点 → " + result,
                List.of(traceProvider(provider, storage, result, false)));
    }

    private static ExecuteTrace traceProvider(NbtTag provider, NbtStorage storage, Number knownResult,
                                               boolean integer) {
        if (!(provider instanceof NbtCompound c)) {
            String value = provider.toSnbt();
            return new ExecuteTrace(integer ? "常量：整数" : "常量：浮点", List.of(
                    ExecuteTrace.leaf("值：" + value),
                    ExecuteTrace.leaf("结果：" + (knownResult == null ? "（未计算）" : knownResult))));
        }
        NbtTag typeTag = c.get("type");
        String type = typeTag instanceof NbtString s ? s.value() : "未知";
        int colon = type.indexOf(':');
        if (colon >= 0) type = type.substring(colon + 1);
        String label = typeLabel(type, integer);
        List<ExecuteTrace> children = new ArrayList<>();
        children.add(ExecuteTrace.leaf("类型：" + label));
        boolean random = SIDE_EFFECT_TYPES.contains(type);
        switch (type) {
            case "constant" -> {
                if (c.get("value") != null) children.add(ExecuteTrace.leaf("值：" + c.get("value").toSnbt()));
            }
            case "storage" -> {
                if (c.get("storage") instanceof NbtString s) children.add(ExecuteTrace.leaf("NBT 存储：" + s.value()));
                if (c.get("path") instanceof NbtString p) children.add(ExecuteTrace.leaf("路径：" + p.value()));
                if (c.get("fallback") != null) children.add(traceChild("回退", c.get("fallback"), storage, integer));
            }
            case "add", "mul", "min", "max", "avg" -> addProviderList(children, "inputs", c.get("inputs"), storage, integer);
            case "sub", "div", "mod", "floor_div", "floor_mod" -> {
                addProvider(children, "左操作数", c.get("left"), storage, integer);
                addProvider(children, "右操作数", c.get("right"), storage, integer);
            }
            case "pow" -> {
                addProvider(children, "底数", c.get("base"), storage, integer);
                addProvider(children, "指数", c.get("exponent"), storage, integer);
            }
            case "abs", "negate", "from_float", "from_int", "floor", "ceil", "round", "truncate", "sqrt", "sin", "cos" ->
                    addProvider(children, "输入", c.get("input"), storage, integer);
            case "conditional" -> {
                NbtTag condition = c.get("condition");
                children.add(ExecuteTrace.leaf("条件：" + (condition == null ? "（缺失）" : condition.toSnbt())));
                addProvider(children, "条件成立时", c.get("on_true"), storage, integer);
                addProvider(children, "条件不成立时", c.get("on_false"), storage, integer);
            }
            case "uniform" -> {
                addProvider(children, "最小值", c.get("min"), storage, integer);
                addProvider(children, "最大值", c.get("max"), storage, integer);
                if (knownResult != null) children.add(ExecuteTrace.leaf("本次抽样：" + knownResult));
            }
            case "binomial" -> {
                addProvider(children, "试验次数 n", c.get("n"), storage, integer);
                addProvider(children, "成功概率 p", c.get("p"), storage, integer);
                if (knownResult != null) children.add(ExecuteTrace.leaf("本次抽样：" + knownResult));
            }
            case "weighted_list", "number_dispatcher" -> {
                if (c.get("distribution") != null) children.add(ExecuteTrace.leaf("分布：" + c.get("distribution").toSnbt()));
                if (c.get("cases") != null) children.add(ExecuteTrace.leaf("分支：" + c.get("cases").toSnbt()));
                if (knownResult != null) children.add(ExecuteTrace.leaf("本次结果：" + knownResult));
            }
            default -> {
                if (knownResult != null) children.add(ExecuteTrace.leaf("结果：" + knownResult));
            }
        }
        if (knownResult != null) {
            children.add(ExecuteTrace.leaf("结果：" + knownResult));
        } else if (random) {
            children.add(ExecuteTrace.leaf("结果：（随机提供器不重复抽样）"));
        }
        return new ExecuteTrace(label, children);
    }

    private static void addProviderList(List<ExecuteTrace> children, String field, NbtTag tag, NbtStorage storage,
                                        boolean integer) {
        if (tag != null) {
            List<NbtTag> list = new ArrayList<>();
            if (tag instanceof NbtList values) {
                for (int i = 0; i < values.size(); i++) list.add(values.get(i));
            } else {
                list.add(tag);
            }
            for (int i = 0; i < list.size(); i++) {
                children.add(traceChild("输入 " + (i + 1), list.get(i), storage, integer));
            }
        }
    }

    private static void addProvider(List<ExecuteTrace> children, String label, NbtTag tag, NbtStorage storage,
                                    boolean integer) {
        if (tag != null) children.add(traceChild(label, tag, storage, integer));
    }

    private static ExecuteTrace traceChild(String label, NbtTag tag, NbtStorage storage, boolean integer) {
        Number value = null;
        if (!hasRandomTag(tag)) {
            try {
                value = integer ? (Number) NumericProviderEvaluator.integer(tag, storage)
                        : (Number) NumericProviderEvaluator.floating(tag, storage);
            } catch (RuntimeException ignored) {
                value = null;
            }
        }
        return new ExecuteTrace(label, List.of(traceProvider(tag, storage, value, integer)));
    }

    private static final Set<String> SIDE_EFFECT_TYPES = Set.of("uniform", "binomial", "weighted_list");

    private static boolean hasRandomTag(NbtTag tag) {
        if (tag instanceof NbtCompound compound) {
            NbtTag type = compound.get("type");
            if (type instanceof NbtString s) {
                String value = s.value();
                int colon = value.indexOf(':');
                if (colon >= 0) value = value.substring(colon + 1);
                if (SIDE_EFFECT_TYPES.contains(value)) return true;
            }
            for (String key : compound.keys()) {
                if (hasRandomTag(compound.get(key))) return true;
            }
        } else if (tag instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) if (hasRandomTag(list.get(i))) return true;
        }
        return false;
    }

    private static String typeLabel(String type, boolean integer) {
        return switch (type) {
            case "constant" -> "常量";
            case "storage" -> "NBT 存储";
            case "add" -> integer ? "add：整数求和" : "add：浮点求和";
            case "sub" -> "sub：相减";
            case "mul" -> "mul：相乘";
            case "div" -> "div：相除";
            case "mod" -> "mod：取余";
            case "floor_div" -> "floor_div：向下取整除法";
            case "floor_mod" -> "floor_mod：向下取整取余";
            case "min" -> "min：最小值";
            case "max" -> "max：最大值";
            case "avg" -> "avg：平均值";
            case "abs" -> "abs：绝对值";
            case "negate" -> "negate：取负";
            case "pow" -> "pow：乘方";
            case "conditional" -> "conditional：条件选择";
            case "number_dispatcher" -> "number_dispatcher：条件分派";
            case "uniform" -> "uniform：均匀随机";
            case "binomial" -> "binomial：二项分布";
            case "weighted_list" -> "weighted_list：加权列表";
            case "from_float" -> "from_float：浮点转整数";
            case "from_int" -> "from_int：整数转浮点";
            case "floor" -> "floor：向下取整";
            case "ceil" -> "ceil：向上取整";
            case "round" -> "round：四舍五入";
            case "truncate" -> "truncate：截断";
            case "sqrt" -> "sqrt：平方根";
            case "sin" -> "sin：正弦";
            case "cos" -> "cos：余弦";
            default -> type;
        };
    }
}
