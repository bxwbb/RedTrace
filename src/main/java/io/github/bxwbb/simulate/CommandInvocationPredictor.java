package io.github.bxwbb.simulate;

import io.github.bxwbb.antlr.McFunctionParser;
import io.github.bxwbb.parser.FunctionParser;
import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtMatcher;
import io.github.bxwbb.storage.NbtPath;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtStrings;
import io.github.bxwbb.storage.NbtTag;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * 只读预判一条命令实际是否会执行函数调用。
 * 用于步进前决定是否弹出“步入 / 步进”询问：execute 的条件或 as/at 目标选择器不成立时
 * 不会询问。预演只读取游戏上下文与数据包，不执行任何命令或函数。
 */
public final class CommandInvocationPredictor {
    private static final Set<String> SIDE_EFFECT_TYPES = Set.of(
            "random_chance", "uniform", "binomial", "weighted_list");

    private enum Outcome {
        NOT_INVOKED, CONDITION_FAILED, NO_CALLERS, INVOKED, UNCERTAIN
    }

    public record Preview(boolean invokesFunction, boolean containsFunctionCondition,
                          List<ExecuteTrace> traces, int functionCallBranches) {
        public Preview(boolean invokesFunction, boolean containsFunctionCondition,
                       List<ExecuteTrace> traces) {
            this(invokesFunction, containsFunctionCondition, traces, 0);
        }
    }

    private CommandInvocationPredictor() {
    }

    public static boolean willInvokeFunction(String line, NbtStorage storage, Scoreboard scoreboard) {
        return willInvokeFunction(line, storage, scoreboard, List.of(), TargetSelector.Source.ORIGIN,
                tag -> List.of(), List.of(), tag -> List.of());
    }

    /** 兼容旧调用：不提供引用方块，方块谓词按信息不足保守处理。 */
    public static boolean willInvokeFunction(String line, NbtStorage storage, Scoreboard scoreboard,
                                             List<NbtCompound> entities, TargetSelector.Source source,
                                             Function<String, List<String>> entityTypeTagResolver) {
        return willInvokeFunction(line, storage, scoreboard, entities, source, entityTypeTagResolver,
                List.of(), tag -> List.of());
    }

    /** 使用当前游戏上下文的实体、引用方块、执行来源和标签解析器预判是否会真正调用函数。 */
    public static boolean willInvokeFunction(String line, NbtStorage storage, Scoreboard scoreboard,
                                             List<NbtCompound> entities,
                                             TargetSelector.Source source,
                                             Function<String, List<String>> entityTypeTagResolver,
                                             List<ReferencedBlock> blocks,
                                             Function<String, List<String>> blockTagResolver) {
        return willInvokeFunction(line, storage, scoreboard, entities, source, entityTypeTagResolver,
                blocks, blockTagResolver, null);
    }

    /** 额外提供数据包谓词解析器，用于预判 execute if/unless predicate <id>。 */
    public static boolean willInvokeFunction(String line, NbtStorage storage, Scoreboard scoreboard,
                                             List<NbtCompound> entities,
                                             TargetSelector.Source source,
                                             Function<String, List<String>> entityTypeTagResolver,
                                             List<ReferencedBlock> blocks,
                                             Function<String, List<String>> blockTagResolver,
                                             Function<String, NbtTag> predicateResolver) {
        return willInvokeFunction(line, storage, scoreboard, entities, source,
                entityTypeTagResolver, blocks, blockTagResolver, predicateResolver, null);
    }

    /** 额外提供团队上下文，用于预判带 team 过滤器的目标选择器。 */
    public static boolean willInvokeFunction(String line, NbtStorage storage, Scoreboard scoreboard,
                                             List<NbtCompound> entities,
                                             TargetSelector.Source source,
                                             Function<String, List<String>> entityTypeTagResolver,
                                             List<ReferencedBlock> blocks,
                                             Function<String, List<String>> blockTagResolver,
                                             Function<String, NbtTag> predicateResolver,
                                             Teams teams) {
        return willInvokeFunction(line, storage, scoreboard, entities, source, entityTypeTagResolver,
                blocks, blockTagResolver, predicateResolver, teams, DimensionDefinitions.vanilla());
    }

    /** 额外提供维度定义，用于预判 execute in 与切换维度后的方块条件。 */
    public static boolean willInvokeFunction(String line, NbtStorage storage, Scoreboard scoreboard,
                                             List<NbtCompound> entities,
                                             TargetSelector.Source source,
                                             Function<String, List<String>> entityTypeTagResolver,
                                             List<ReferencedBlock> blocks,
                                             Function<String, List<String>> blockTagResolver,
                                             Function<String, NbtTag> predicateResolver,
                                             Teams teams,
                                             List<DimensionDefinition> dimensions) {
        return willInvokeFunction(line, storage, scoreboard, entities, source,
                entityTypeTagResolver, blocks, blockTagResolver, predicateResolver,
                teams, dimensions, null);
    }

    /** 额外提供物品标签解析器，用于预判 execute if/unless items 的 #物品标签谓词。 */
    public static boolean willInvokeFunction(String line, NbtStorage storage, Scoreboard scoreboard,
                                             List<NbtCompound> entities,
                                             TargetSelector.Source source,
                                             Function<String, List<String>> entityTypeTagResolver,
                                             List<ReferencedBlock> blocks,
                                             Function<String, List<String>> blockTagResolver,
                                             Function<String, NbtTag> predicateResolver,
                                             Teams teams,
                                             List<DimensionDefinition> dimensions,
                                             Function<String, List<String>> itemTagResolver) {
        if (line == null || line.strip().isEmpty() || line.stripLeading().startsWith("#")) {
            return false;
        }
        try {
            var parsed = FunctionParser.parse("predict", line + "\n");
            if (parsed.lines().isEmpty()) return false;
            McFunctionParser.CommandContext command = parsed.lines().getFirst().command();
            Outcome outcome = invocationOutcome(command,
                    storage, scoreboard, teams, entities, source, entityTypeTagResolver,
                    blocks, blockTagResolver, predicateResolver, dimensions, itemTagResolver);
            return outcome == Outcome.INVOKED
                    || (outcome == Outcome.UNCERTAIN
                    && FunctionSimulator.invokesFunction(command));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    /**
     * 对下一条 execute 命令做只读预演：构造 if/unless、as/at 与调用者步骤树，并判断是否会走到
     * run function。含 if function 或随机条件时 containsFunctionCondition=true（调用方继续
     * 使用执行前询问）。
     */
    public static Preview preview(String line, NbtStorage storage, Scoreboard scoreboard) {
        return preview(line, storage, scoreboard, List.of(), TargetSelector.Source.ORIGIN,
                tag -> List.of(), List.of(), tag -> List.of());
    }

    /** 兼容旧调用：不提供引用方块，方块谓词按信息不足保守处理。 */
    public static Preview preview(String line, NbtStorage storage, Scoreboard scoreboard,
                                  List<NbtCompound> entities, TargetSelector.Source source,
                                  Function<String, List<String>> entityTypeTagResolver) {
        return preview(line, storage, scoreboard, entities, source, entityTypeTagResolver,
                List.of(), tag -> List.of());
    }

    /** 使用当前游戏上下文的实体、引用方块、执行来源和标签解析器生成完整预演树。 */
    public static Preview preview(String line, NbtStorage storage, Scoreboard scoreboard,
                                  List<NbtCompound> entities, TargetSelector.Source source,
                                  Function<String, List<String>> entityTypeTagResolver,
                                  List<ReferencedBlock> blocks,
                                  Function<String, List<String>> blockTagResolver) {
        return preview(line, storage, scoreboard, entities, source, entityTypeTagResolver,
                blocks, blockTagResolver, null);
    }

    /** 额外提供数据包谓词解析器，用于预判 execute if/unless predicate <id>。 */
    public static Preview preview(String line, NbtStorage storage, Scoreboard scoreboard,
                                  List<NbtCompound> entities, TargetSelector.Source source,
                                  Function<String, List<String>> entityTypeTagResolver,
                                  List<ReferencedBlock> blocks,
                                  Function<String, List<String>> blockTagResolver,
                                  Function<String, NbtTag> predicateResolver) {
        return preview(line, storage, scoreboard, entities, source, entityTypeTagResolver,
                blocks, blockTagResolver, predicateResolver, null);
    }

    /** 额外提供团队上下文，用于预判带 team 过滤器的目标选择器。 */
    public static Preview preview(String line, NbtStorage storage, Scoreboard scoreboard,
                                  List<NbtCompound> entities, TargetSelector.Source source,
                                  Function<String, List<String>> entityTypeTagResolver,
                                  List<ReferencedBlock> blocks,
                                  Function<String, List<String>> blockTagResolver,
                                  Function<String, NbtTag> predicateResolver,
                                  Teams teams) {
        return preview(line, storage, scoreboard, entities, source, entityTypeTagResolver,
                blocks, blockTagResolver, predicateResolver, teams, DimensionDefinitions.vanilla());
    }

    /** 额外提供维度定义，用于预判 execute in 与切换维度后的方块条件。 */
    public static Preview preview(String line, NbtStorage storage, Scoreboard scoreboard,
                                  List<NbtCompound> entities, TargetSelector.Source source,
                                  Function<String, List<String>> entityTypeTagResolver,
                                  List<ReferencedBlock> blocks,
                                  Function<String, List<String>> blockTagResolver,
                                  Function<String, NbtTag> predicateResolver,
                                  Teams teams,
                                  List<DimensionDefinition> dimensions) {
        return preview(line, storage, scoreboard, entities, source, entityTypeTagResolver,
                blocks, blockTagResolver, predicateResolver, teams, dimensions, null);
    }

    /** 额外提供物品标签解析器，用于预演 execute if/unless items 的 #物品标签谓词。 */
    public static Preview preview(String line, NbtStorage storage, Scoreboard scoreboard,
                                  List<NbtCompound> entities, TargetSelector.Source source,
                                  Function<String, List<String>> entityTypeTagResolver,
                                  List<ReferencedBlock> blocks,
                                  Function<String, List<String>> blockTagResolver,
                                  Function<String, NbtTag> predicateResolver,
                                  Teams teams,
                                  List<DimensionDefinition> dimensions,
                                  Function<String, List<String>> itemTagResolver) {
        if (line == null || line.strip().isEmpty() || line.stripLeading().startsWith("#")) {
            return new Preview(false, false, List.of(), 0);
        }
        try {
            var parsed = FunctionParser.parse("predict", line + "\n");
            if (parsed.lines().isEmpty()) return new Preview(false, false, List.of(), 0);
            McFunctionParser.CommandContext command = parsed.lines().getFirst().command();
            if (command.com_execute() == null) {
                Outcome outcome = invocationOutcome(command, storage, scoreboard, teams, entities, source,
                        entityTypeTagResolver, blocks, blockTagResolver, predicateResolver, dimensions,
                        itemTagResolver);
                if (outcome == Outcome.UNCERTAIN) {
                    boolean possible = FunctionSimulator.invokesFunction(command);
                    return new Preview(possible, possible, List.of(), 0);
                }
                boolean direct = outcome == Outcome.INVOKED;
                String label = direct ? "即将执行函数调用" : "命令不调用函数";
                return new Preview(direct, false, List.of(ExecuteTrace.leaf(label)), 0);
            }
            List<ExecuteTrace> children = new ArrayList<>();
            int[] functionCallBranches = new int[1];
            Outcome outcome = planExecuteParts(command.com_execute(), 0, storage, scoreboard, teams,
                    entities, source, entityTypeTagResolver, blocks, blockTagResolver, line, children,
                    functionCallBranches, predicateResolver, dimensions, itemTagResolver);
            if (outcome == Outcome.UNCERTAIN) {
                boolean possible = FunctionSimulator.invokesFunction(command);
                return new Preview(possible, possible, List.of(), 0);
            }
            String label = switch (outcome) {
                case CONDITION_FAILED -> "execute 执行结果：条件不通过，执行预演";
                case NO_CALLERS -> "execute 执行结果：没有匹配的调用者，执行预演";
                default -> "execute 执行结果：条件预演（尚未执行 run）";
            };
            return new Preview(outcome == Outcome.INVOKED, false,
                    List.of(new ExecuteTrace(label, children)), functionCallBranches[0]);
        } catch (RuntimeException exception) {
            return new Preview(false, false, List.of(), 0);
        }
    }

    private static Outcome invocationOutcome(McFunctionParser.CommandContext command,
                                             NbtStorage storage, Scoreboard scoreboard, Teams teams,
                                             List<NbtCompound> entities, TargetSelector.Source source,
                                             Function<String, List<String>> entityTypeTagResolver,
                                             List<ReferencedBlock> blocks,
                                             Function<String, List<String>> blockTagResolver,
                                             Function<String, NbtTag> predicateResolver,
                                             List<DimensionDefinition> dimensions,
                                             Function<String, List<String>> itemTagResolver) {
        return invocationOutcome(command, storage, scoreboard, teams, entities, source,
                entityTypeTagResolver, blocks, blockTagResolver, null, predicateResolver, dimensions,
                itemTagResolver);
    }

    private static Outcome invocationOutcome(McFunctionParser.CommandContext command,
                                             NbtStorage storage, Scoreboard scoreboard, Teams teams,
                                             List<NbtCompound> entities, TargetSelector.Source source,
                                             Function<String, List<String>> entityTypeTagResolver,
                                             List<ReferencedBlock> blocks,
                                             Function<String, List<String>> blockTagResolver,
                                             int[] functionCallBranches,
                                             Function<String, NbtTag> predicateResolver,
                                             List<DimensionDefinition> dimensions,
                                             Function<String, List<String>> itemTagResolver) {
        if (command == null) return Outcome.NOT_INVOKED;
        if (command.com_function() != null) return Outcome.INVOKED;
        if (command.com_return() != null && command.com_return().KW_RUN() != null) {
            return invocationOutcome(command.com_return().command(), storage, scoreboard, teams, entities,
                    source, entityTypeTagResolver, blocks, blockTagResolver, functionCallBranches,
                    predicateResolver, dimensions, itemTagResolver);
        }
        if (command.com_execute() != null) {
            return planExecuteParts(command.com_execute(), 0, storage, scoreboard, teams, entities, source,
                    entityTypeTagResolver, blocks, blockTagResolver, "", new ArrayList<>(),
                    functionCallBranches, predicateResolver, dimensions, itemTagResolver);
        }
        return Outcome.NOT_INVOKED;
    }

    private static Outcome planExecuteParts(McFunctionParser.Com_executeContext execute, int start,
                                             NbtStorage storage, Scoreboard scoreboard, Teams teams,
                                             List<NbtCompound> entities, TargetSelector.Source source,
                                             Function<String, List<String>> entityTypeTagResolver,
                                             List<ReferencedBlock> blocks,
                                             Function<String, List<String>> blockTagResolver,
                                             String sourceLine, List<ExecuteTrace> out,
                                             int[] functionCallBranches,
                                             Function<String, NbtTag> predicateResolver,
                                             List<DimensionDefinition> dimensions,
                                             Function<String, List<String>> itemTagResolver) {
        List<McFunctionParser.ExecPartContext> parts = execute.execPart();
        for (int i = start; i < parts.size(); i++) {
            McFunctionParser.ExecPartContext part = parts.get(i);
            if (part.condition() != null) {
                boolean unless = part.KW_UNLESS() != null;
                if (part.condition().KW_FUNCTION() != null) {
                    return Outcome.UNCERTAIN;
                }
                McFunctionParser.TerminalConditionContext terminal = part.condition().terminalCondition();
                List<ExecuteTrace> details = new ArrayList<>();
                Boolean matched = evaluateWithDetails(terminal, storage, scoreboard, teams, entities, source,
                        entityTypeTagResolver, blocks, blockTagResolver, details, predicateResolver,
                        itemTagResolver);
                if (matched == null) {
                    return Outcome.UNCERTAIN;
                }
                boolean holds = unless ? !matched : matched;
                out.add(new ExecuteTrace((unless ? "unless" : "if") + " 子命令："
                        + (holds ? "通过" : "不通过"), details));
                if (!holds) {
                    out.add(ExecuteTrace.leaf("分支执行中断：后续子命令不执行"));
                    return Outcome.CONDITION_FAILED;
                }
            } else if (part.KW_STORE() != null) {
                out.add(ExecuteTrace.leaf("store 子命令：记录写入位置（"
                        + part.ID().getFirst().getText() + "）"));
            } else if ((part.KW_AS() != null || part.KW_AT() != null)
                    && part.KW_POSITIONED() == null) {
                boolean at = part.KW_AS() == null;
                String raw = part.targetSelector().getText();
                List<TargetSelector.Target> targets = selectTargets(raw, entities, source,
                        entityTypeTagResolver, scoreboard, teams);
                if (targets.isEmpty()) {
                    if (at) {
                        out.add(ExecuteTrace.leaf("at 子命令：" + raw + "，匹配 0 个实体"));
                        out.add(ExecuteTrace.leaf("分支执行中断：后续子命令不执行"));
                    } else {
                        out.add(new ExecuteTrace("as 子命令：" + raw + "，匹配 0 个实体",
                                List.of(ExecuteTrace.leaf("分支执行中断：后续子命令不执行"))));
                    }
                    return Outcome.NO_CALLERS;
                }
                if (at) {
                    out.add(ExecuteTrace.leaf("at 子命令：" + raw + "，匹配 " + targets.size()
                            + " 个实体"));
                    Outcome combined = Outcome.NOT_INVOKED;
                    for (TargetSelector.Target target : targets) {
                        double[] position = TargetSelector.position(target.entity());
                        Outcome branch = planExecuteParts(execute, i + 1, storage, scoreboard, teams,
                                entities, source.withPosition(position[0], position[1], position[2]),
                                entityTypeTagResolver, blocks, blockTagResolver, sourceLine, out,
                                functionCallBranches, predicateResolver, dimensions, itemTagResolver);
                        if (branch == Outcome.UNCERTAIN) return Outcome.UNCERTAIN;
                        combined = combineOutcomes(combined, branch);
                    }
                    return combined;
                }
                List<ExecuteTrace> callers = new ArrayList<>();
                Outcome combined = Outcome.NOT_INVOKED;
                for (TargetSelector.Target target : targets) {
                    List<ExecuteTrace> branchTrace = new ArrayList<>();
                    Outcome branch = planExecuteParts(execute, i + 1, storage, scoreboard, teams, entities,
                            source.withExecutor(target.index()), entityTypeTagResolver, blocks,
                            blockTagResolver, sourceLine, branchTrace, functionCallBranches,
                            predicateResolver, dimensions, itemTagResolver);
                    if (branch == Outcome.UNCERTAIN) return Outcome.UNCERTAIN;
                    String uuid = callerUuid(target);
                    callers.add(new ExecuteTrace(callerLabel(target, uuid), branchTrace, uuid));
                    combined = combineOutcomes(combined, branch);
                }
                out.add(new ExecuteTrace("as 子命令：" + raw + "，匹配 " + targets.size()
                        + " 个实体", callers));
                return combined;
            } else if (part.KW_POSITIONED() != null) {
                if (part.position() != null) {
                    List<McFunctionParser.CoordinateContext> coordinates = part.position().coordinate();
                    double x = resolveCoordinate(coordinates.get(0), source.x());
                    double y = resolveCoordinate(coordinates.get(1), source.y());
                    double z = resolveCoordinate(coordinates.get(2), source.z());
                    source = source.withPosition(x, y, z);
                    out.add(ExecuteTrace.leaf("positioned 子命令："
                            + FunctionSimulator.originalCommandText(sourceLine, part.position())));
                } else {
                    String raw = part.targetSelector().getText();
                    List<TargetSelector.Target> targets = selectTargets(raw, entities, source,
                            entityTypeTagResolver, scoreboard, teams);
                    if (targets.isEmpty()) {
                        out.add(ExecuteTrace.leaf(
                                "positioned as 子命令：" + raw + "，匹配 0 个实体"));
                        out.add(ExecuteTrace.leaf("分支执行中断：后续子命令不执行"));
                        return Outcome.NO_CALLERS;
                    }
                    out.add(ExecuteTrace.leaf("positioned as 子命令：" + raw
                            + "，匹配 " + targets.size() + " 个实体"));
                    Outcome combined = Outcome.NOT_INVOKED;
                    for (TargetSelector.Target target : targets) {
                        double[] position = TargetSelector.position(target.entity());
                        Outcome branch = planExecuteParts(execute, i + 1, storage, scoreboard, teams,
                                entities,
                                source.withPosition(position[0], position[1], position[2]),
                                entityTypeTagResolver, blocks, blockTagResolver, sourceLine, out,
                                functionCallBranches, predicateResolver, dimensions, itemTagResolver);
                        if (branch == Outcome.UNCERTAIN) return Outcome.UNCERTAIN;
                        combined = combineOutcomes(combined, branch);
                    }
                    return combined;
                }
            } else if (part.KW_IN() != null) {
                String targetId = ReferencedBlock.normalizeDimension(part.dimensionId().getText());
                DimensionDefinition target = DimensionDefinitions.findDimension(dimensions, targetId);
                if (target == null) {
                    out.add(ExecuteTrace.leaf("in 子命令：" + targetId + "，未知维度"));
                    return Outcome.NOT_INVOKED;
                }
                double currentScale = DimensionDefinitions.coordinateScaleOf(dimensions, source.dimension());
                double scale = currentScale / target.coordinateScale();
                double x = source.x() * scale;
                double z = source.z() * scale;
                source = source.withDimension(targetId).withPosition(x, source.y(), z);
                out.add(ExecuteTrace.leaf("in 子命令：" + targetId
                        + "，坐标缩放 " + FunctionSimulator.coordinateText(scale)));
            } else if (part.COM_SUMMON() != null) {
                out.add(ExecuteTrace.leaf("summon 子命令：" + part.entityType().getText()
                        + "，需要实际生成实体后才能继续预演"));
                return Outcome.UNCERTAIN;
            }
        }
        if (execute.command() != null) {
            Outcome inner = invocationOutcome(execute.command(), storage, scoreboard, teams, entities, source,
                    entityTypeTagResolver, blocks, blockTagResolver, functionCallBranches,
                    predicateResolver, dimensions, itemTagResolver);
            if (inner == Outcome.UNCERTAIN) return Outcome.UNCERTAIN;
            if (inner == Outcome.INVOKED) {
                if (execute.command().com_function() != null && functionCallBranches != null) {
                    functionCallBranches[0]++;
                }
                out.add(new ExecuteTrace("run 子命令", List.of(
                        ExecuteTrace.leaf("待执行命令："
                                + FunctionSimulator.originalCommandText(sourceLine, execute.command())),
                        ExecuteTrace.leaf("条件已通过，等待选择：i 步入 / s 步进"))));
                return Outcome.INVOKED;
            }
            return Outcome.NOT_INVOKED;
        }
        return Outcome.NOT_INVOKED;
    }

    private static Outcome combineOutcomes(Outcome left, Outcome right) {
        if (left == Outcome.UNCERTAIN || right == Outcome.UNCERTAIN) return Outcome.UNCERTAIN;
        if (left == Outcome.INVOKED || right == Outcome.INVOKED) return Outcome.INVOKED;
        if (left == Outcome.CONDITION_FAILED || right == Outcome.CONDITION_FAILED) {
            return Outcome.CONDITION_FAILED;
        }
        if (left == Outcome.NO_CALLERS || right == Outcome.NO_CALLERS) return Outcome.NO_CALLERS;
        return Outcome.NOT_INVOKED;
    }

    private static List<TargetSelector.Target> selectTargets(String raw, List<NbtCompound> entities,
                                                              TargetSelector.Source source,
                                                              Function<String, List<String>> entityTypeTagResolver,
                                                              Scoreboard scoreboard, Teams teams) {
        List<NbtCompound> entityList = entities == null ? List.of() : entities;
        TargetSelector.Source origin = source == null ? TargetSelector.Source.ORIGIN : source;
        Function<String, List<String>> resolver = entityTypeTagResolver == null
                ? tag -> List.of() : entityTypeTagResolver;
        return TargetSelector.select(raw, entityList, origin, resolver, scoreboard, teams);
    }

    private static String callerUuid(TargetSelector.Target target) {
        String key = FunctionSimulator.scoreHolderKey(target);
        return key.startsWith("@e[") ? null : key;
    }

    private static String callerLabel(TargetSelector.Target target, String uuid) {
        if (uuid != null) return uuid;
        if (target.entity().get("id") instanceof NbtString id) return id.value();
        return "[" + target.index() + "]";
    }

    private static Boolean evaluateWithDetails(McFunctionParser.TerminalConditionContext condition,
                                               NbtStorage storage, Scoreboard scoreboard, Teams teams,
                                               List<NbtCompound> entities, TargetSelector.Source source,
                                               Function<String, List<String>> entityTypeTagResolver,
                                               List<ReferencedBlock> blocks,
                                               Function<String, List<String>> blockTagResolver,
                                               List<ExecuteTrace> details,
                                               Function<String, NbtTag> predicateResolver,
                                               Function<String, List<String>> itemTagResolver) {
        if (condition.KW_PREDICATE() != null) {
            NbtTag predicate = resolvePredicate(condition, predicateResolver);
            if (predicate == null) return null;
            if (hasSideEffectType(predicate)) return null;
            try {
                var evaluated = PredicateEvaluator.evaluateDetailed(predicate, storage, scoreboard);
                details.add(evaluated.trace());
                return evaluated.passed();
            } catch (RuntimeException exception) {
                return false;
            }
        }
        Boolean result = evaluateTerminal(condition, storage, scoreboard, teams, entities, source,
                entityTypeTagResolver, blocks, blockTagResolver, predicateResolver,
                itemTagResolver);
        if (condition.COM_DATA() != null) {
            details.add(ExecuteTrace.leaf("NBT 存储：" + condition.resourceLocation().getText()));
            details.add(ExecuteTrace.leaf(condition.nbt_expr() != null
                    ? "路径：" + condition.nbt_expr().getText() : "匹配模式：" + condition.snbt().getText()));
        } else if (condition.KW_SCORE() != null) {
            var holders = condition.scoreHolder();
            var objectives = condition.scoreObjective();
            details.add(ExecuteTrace.leaf("记分板：" + holders.get(0).getText() + " "
                    + objectives.get(0).getText()
                    + (holders.size() > 1 ? " " + condition.scoreComparator().getText() + " "
                    + holders.get(1).getText() + " " + objectives.get(1).getText()
                    : " matches " + condition.randomRange().getText())));
        } else if (condition.KW_ENTITY() != null) {
            String raw = condition.targetSelector().getText();
            details.add(ExecuteTrace.leaf("实体选择器：" + raw));
            int count = selectTargets(raw, entities, source, entityTypeTagResolver, scoreboard, teams).size();
            details.add(ExecuteTrace.leaf("匹配结果：result=" + count));
        } else if (condition.KW_BLOCK() != null) {
            int[] position = resolveBlockPosition(condition.position(), source);
            details.add(ExecuteTrace.leaf("执行维度：" + source.dimension()));
            details.add(ExecuteTrace.leaf("方块位置：" + position[0] + " "
                    + position[1] + " " + position[2]));
            details.add(ExecuteTrace.leaf("方块谓词：" + condition.blockPredicate().getText()));
            if (result != null) {
                details.add(ExecuteTrace.leaf("匹配结果：result=" + (result ? 1 : 0)));
            }
        } else if (condition.itemsCondition() != null) {
            McFunctionParser.ItemsConditionContext items = condition.itemsCondition();
            if (items.KW_BLOCK() != null) {
                int[] position = resolveBlockPosition(items.position(), source);
                details.add(ExecuteTrace.leaf("方块位置：" + position[0] + " "
                        + position[1] + " " + position[2]));
            } else {
                details.add(ExecuteTrace.leaf("实体选择器："
                        + items.targetSelector().getText()));
            }
            details.add(ExecuteTrace.leaf("槽位：" + items.slotRange().getText()));
            details.add(ExecuteTrace.leaf("物品谓词："
                    + items.itemPredicate().getText()));
            if (result != null) {
                details.add(ExecuteTrace.leaf("匹配结果：result=" + (result ? 1 : 0)));
            }
        }
        return result;
    }

    private static Boolean evaluateItemsTerminal(McFunctionParser.ItemsConditionContext items,
                                                 List<NbtCompound> entities,
                                                 TargetSelector.Source source,
                                                 Function<String, List<String>> entityTypeTagResolver,
                                                 Scoreboard scoreboard, Teams teams,
                                                 List<ReferencedBlock> blocks,
                                                 Function<String, List<String>> itemTagResolver) {
        ItemPredicateMatcher predicate;
        try {
            predicate = ItemPredicateMatcher.from(items.itemPredicate());
        } catch (RuntimeException exception) {
            return null;
        }
        if (predicate.usesItemTag() && itemTagResolver == null) {
            return null;
        }
        String slot = items.slotRange().getText();
        try {
            if (items.KW_BLOCK() != null) {
                int[] position = resolveBlockPosition(items.position(), source);
                ReferencedBlock block = null;
                if (blocks != null) {
                    for (ReferencedBlock candidate : blocks) {
                        if (candidate.dimension().equals(source.dimension())
                                && candidate.x() == position[0] && candidate.y() == position[1]
                                && candidate.z() == position[2]) {
                            block = candidate;
                            break;
                        }
                    }
                }
                if (block == null || block.blockEntityState()
                        == ReferencedBlock.BlockEntityState.UNKNOWN) {
                    return null;
                }
                if (block.blockEntityState() != ReferencedBlock.BlockEntityState.PRESENT) {
                    return false;
                }
                ItemSlotResolver.Result slots = ItemSlotResolver.collect(block.nbt(), slot, true);
                if (!slots.valid()) {
                    return false;
                }
                return matchesAnyItem(slots.stacks(), predicate, itemTagResolver);
            }
            List<TargetSelector.Target> selected = selectTargets(
                    items.targetSelector().getText(), entities, source,
                    entityTypeTagResolver, scoreboard, teams);
            for (TargetSelector.Target target : selected) {
                ItemSlotResolver.Result slots = ItemSlotResolver.collect(
                        target.entity(), slot, false);
                if (!slots.valid()) {
                    return false;
                }
                if (matchesAnyItem(slots.stacks(), predicate, itemTagResolver)) {
                    return true;
                }
            }
            return false;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static boolean matchesAnyItem(List<NbtCompound> stacks,
                                          ItemPredicateMatcher predicate,
                                          Function<String, List<String>> itemTagResolver) {
        for (NbtCompound stack : stacks) {
            if (predicate.matches(stack, itemTagResolver)) {
                return true;
            }
        }
        return false;
    }

    private static Boolean evaluateTerminal(McFunctionParser.TerminalConditionContext condition,
                                            NbtStorage storage, Scoreboard scoreboard, Teams teams,
                                            List<NbtCompound> entities, TargetSelector.Source source,
                                            Function<String, List<String>> entityTypeTagResolver,
                                            List<ReferencedBlock> blocks,
                                            Function<String, List<String>> blockTagResolver,
                                            Function<String, NbtTag> predicateResolver,
                                            Function<String, List<String>> itemTagResolver) {
        if (condition.itemsCondition() != null) {
            return evaluateItemsTerminal(condition.itemsCondition(), entities, source,
                    entityTypeTagResolver, scoreboard, teams, blocks, itemTagResolver);
        }
        if (condition.KW_BLOCK() != null) {
            BlockPredicate predicate = BlockPredicate.from(condition.blockPredicate());
            int[] position = resolveBlockPosition(condition.position(), source);
            ReferencedBlock block = null;
            if (blocks != null) {
                for (ReferencedBlock candidate : blocks) {
                    if (candidate.dimension().equals(source.dimension())
                            && candidate.x() == position[0] && candidate.y() == position[1]
                            && candidate.z() == position[2]) {
                        block = candidate;
                        break;
                    }
                }
            }
            if (block == null) {
                return null;
            }
            Function<String, List<String>> resolver = blockTagResolver == null
                    ? tag -> List.of() : blockTagResolver;
            return predicate.matches(block, resolver);
        }
        if (condition.COM_DATA() != null) {
            NbtCompound root = storage.findRoot(condition.resourceLocation().getText());
            if (condition.nbt_expr() != null) {
                return root != null && !NbtPath.parse(condition.nbt_expr().getText()).get(root).isEmpty();
            }
            return root != null && NbtMatcher.matches(SnbtParser.build(condition.snbt()), root);
        }
        if (condition.KW_PREDICATE() != null) {
            NbtTag predicate = resolvePredicate(condition, predicateResolver);
            if (predicate == null) return null;
            if (hasSideEffectType(predicate)) return null;
            try {
                return PredicateEvaluator.evaluate(predicate, storage, scoreboard);
            } catch (RuntimeException exception) {
                return false;
            }
        }
        if (condition.KW_ENTITY() != null) {
            return !selectTargets(condition.targetSelector().getText(), entities, source,
                    entityTypeTagResolver, scoreboard, teams).isEmpty();
        }
        if (condition.KW_SCORE() != null) {
            var holders = condition.scoreHolder();
            var objectives = condition.scoreObjective();
            String objective = objectives.get(0).getText();
            if (scoreboard == null || !scoreboard.hasObjective(objective)) return false;
            String holder = resolveScoreConditionHolder(holders.get(0), entities, source,
                    entityTypeTagResolver, scoreboard, teams);
            Integer left = holder == null ? null : scoreboard.get(holder, objective);
            if (left == null) return false;
            if (condition.scoreComparator() != null) {
                String sourceObjective = objectives.get(1).getText();
                if (!scoreboard.hasObjective(sourceObjective)) return false;
                String sourceHolder = resolveScoreConditionHolder(holders.get(1), entities, source,
                        entityTypeTagResolver, scoreboard, teams);
                Integer right = sourceHolder == null ? null
                        : scoreboard.get(sourceHolder, sourceObjective);
                if (right == null) return false;
                int compare = Integer.compare(left, right);
                return switch (condition.scoreComparator().getText()) {
                    case "=" -> compare == 0;
                    case "<" -> compare < 0;
                    case "<=" -> compare <= 0;
                    case ">" -> compare > 0;
                    case ">=" -> compare >= 0;
                    default -> false;
                };
            }
            if (condition.KW_MATCHES() != null) {
                int[] range;
                try {
                    range = FunctionSimulator.parseScoreConditionRange(condition.randomRange());
                } catch (RuntimeException exception) {
                    return false;
                }
                return left >= range[0] && left <= range[1];
            }
        }
        return false;
    }

    private static String resolveScoreConditionHolder(McFunctionParser.ScoreHolderContext holder,
                                                      List<NbtCompound> entities,
                                                      TargetSelector.Source source,
                                                      Function<String, List<String>> entityTypeTagResolver,
                                                      Scoreboard scoreboard, Teams teams) {
        String raw = holder.getText();
        if (holder.STRING() != null) {
            raw = NbtStrings.unquote(raw);
        }
        if (raw.equals("*")) return null;
        if (!TargetSelector.isSelector(raw)) return raw;
        TargetSelector.Parsed parsed = TargetSelector.parse(raw);
        if (parsed.maxResults() > 1) {
            throw new CommandExecutionException("execute score 的目标选择器必须最多选中一个实体：" + raw);
        }
        List<TargetSelector.Target> selected = selectTargets(raw, entities, source,
                entityTypeTagResolver, scoreboard, teams);
        if (selected.isEmpty()) return null;
        if (selected.size() != 1) {
            throw new CommandExecutionException("execute score 的目标选择器必须恰好选中一个实体：" + raw);
        }
        return FunctionSimulator.scoreHolderKey(selected.getFirst());
    }

    private static NbtTag resolvePredicate(McFunctionParser.TerminalConditionContext condition,
                                           Function<String, NbtTag> predicateResolver) {
        if (condition.predicateId() != null) {
            if (predicateResolver == null) return null;
            try {
                return predicateResolver.apply(condition.predicateId().getText());
            } catch (RuntimeException exception) {
                return null;
            }
        }
        return SnbtParser.build(condition.snbt());
    }

    private static double resolveCoordinate(McFunctionParser.CoordinateContext coordinate, double current) {
        if (coordinate.TILDE() != null) {
            if (coordinate.NUMBER() == null) return current;
            return current + parseCoordinateNumber(coordinate.NUMBER().getText());
        }
        return parseCoordinateNumber(coordinate.getText());
    }

    private static int[] resolveBlockPosition(McFunctionParser.PositionContext position,
                                              TargetSelector.Source source) {
        List<McFunctionParser.CoordinateContext> coordinates = position.coordinate();
        double x = resolveCoordinate(coordinates.get(0), source.x());
        double y = resolveCoordinate(coordinates.get(1), source.y());
        double z = resolveCoordinate(coordinates.get(2), source.z());
        return new int[]{blockCoordinate(x), blockCoordinate(y), blockCoordinate(z)};
    }

    private static int blockCoordinate(double value) {
        double floored = Math.floor(value);
        if (floored < Integer.MIN_VALUE || floored > Integer.MAX_VALUE) {
            throw new CommandExecutionException("方块坐标超出 32 位整数范围：" + value);
        }
        return (int) floored;
    }

    private static double parseCoordinateNumber(String text) {
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException exception) {
            throw new CommandExecutionException("execute positioned 的坐标无效：" + text);
        }
    }

    private static boolean hasSideEffectType(NbtTag tag) {
        if (tag instanceof NbtCompound compound) {
            NbtTag type = compound.get("type");
            if (type == null) {
                type = compound.get("condition");
            }
            if (type instanceof NbtString string) {
                String value = string.value();
                int colon = value.indexOf(':');
                if (colon >= 0) value = value.substring(colon + 1);
                if (SIDE_EFFECT_TYPES.contains(value)) return true;
            }
            for (String key : compound.keys()) {
                if (hasSideEffectType(compound.get(key))) return true;
            }
        } else if (tag instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) {
                if (hasSideEffectType(list.get(i))) return true;
            }
        }
        return false;
    }
}
