package io.github.bxwbb.simulate;

import io.github.bxwbb.antlr.McFunctionParser;
import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtTag;
import org.antlr.v4.runtime.tree.TerminalNode;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * 判断一条已解析命令在本地求值时是否会读取计分板，用于决定执行前是否从服务器刷新分数。
 *
 * <p>这里是“需要刷新计分板”的集中标记点。新增会读取计分板的命令时，实现 {@link Rule}
 * 并通过 {@link #register(Rule)} 注册；读取计分板的条件/数据由
 * {@link TargetSelector#usesScoreboard(String)}、{@link PredicateEvaluator#usesScoreboard(NbtTag)}、
 * {@code NumericProviderEvaluator.usesScoreboard(NbtTag)} 和
 * {@code TextComponentEvaluator.usesScoreboard(NbtTag)} 分别判断，新增对应语法时在各自
 * {@code usesScoreboard} 中补充即可。</p>
 */
public final class ScoreboardReadDetector {
    /**
     * 命令读取标记接口。返回 true 表示该命令在执行前需要最新的计分板分数；
     * 规则必须是只读的，抛出异常会被忽略（由实际命令执行报告解析/语法错误）。
     */
    @FunctionalInterface
    public interface Rule {
        boolean readsScoreboard(McFunctionParser.CommandContext command);
    }

    private static final List<Rule> RULES = new CopyOnWriteArrayList<>();
    private static final ThreadLocal<Function<String, NbtTag>> PREDICATE_RESOLVER = new ThreadLocal<>();

    static {
        register(ScoreboardReadDetector::readsExecute);
        register(ScoreboardReadDetector::readsScoreboardCommand);
        register(ScoreboardReadDetector::readsReturnRun);
        register(ScoreboardReadDetector::readsProviderCommand);
        register(ScoreboardReadDetector::readsTextOrSelectorCommand);
        register(ScoreboardReadDetector::readsEffect);
    }

    private ScoreboardReadDetector() {
    }

    /** 注册一条读取标记规则；可随时追加，后续命令实现可直接接入。 */
    public static void register(Rule rule) {
        RULES.add(Objects.requireNonNull(rule, "rule"));
    }

    /** 该命令是否会读取本地计分板；无法判断或判断失败时返回 false，不影响实际执行报错。 */
    public static boolean readsScoreboard(McFunctionParser.CommandContext command) {
        return readsScoreboard(command, PREDICATE_RESOLVER.get());
    }

    /** 额外提供数据包谓词解析器，用于识别外部谓词文件中的记分板读取。 */
    public static boolean readsScoreboard(McFunctionParser.CommandContext command,
                                          Function<String, NbtTag> predicateResolver) {
        if (predicateResolver == null) {
            return readsScoreboardInternal(command);
        }
        Function<String, NbtTag> previous = PREDICATE_RESOLVER.get();
        PREDICATE_RESOLVER.set(predicateResolver);
        try {
            return readsScoreboardInternal(command);
        } finally {
            if (previous == null) {
                PREDICATE_RESOLVER.remove();
            } else {
                PREDICATE_RESOLVER.set(previous);
            }
        }
    }

    /**
     * 命令是否会读取至少一个非 dummy 计分项。只有这种读取才需要向服务端刷新；
     * dummy 计分项由本地模拟维护并镜像到服务端，不必因为无关的统计记分项而查询全部实体。
     * 外部谓词、scores 选择器和文本组件等无法直接列出记分项时保守返回 true。
     */
    public static boolean readsNonDummyScoreboard(McFunctionParser.CommandContext command,
                                                   Scoreboard scoreboard,
                                                   Function<String, NbtTag> predicateResolver) {
        if (command == null || scoreboard == null) {
            return false;
        }
        boolean hasNonDummy = false;
        for (String objective : scoreboard.objectiveNames()) {
            if (isNonDummyObjective(scoreboard, objective)) {
                hasNonDummy = true;
                break;
            }
        }
        if (!hasNonDummy) {
            return false;
        }
        return readsNonDummyInternal(command, scoreboard, predicateResolver);
    }

    private static boolean readsNonDummyInternal(McFunctionParser.CommandContext command,
                                                 Scoreboard scoreboard,
                                                 Function<String, NbtTag> predicateResolver) {
        if (command == null) {
            return false;
        }
        if (command.com_execute() != null) {
            return executeReadsNonDummy(command.com_execute(), scoreboard, predicateResolver);
        }
        if (command.com_return() != null && command.com_return().KW_RUN() != null) {
            return readsNonDummyInternal(command.com_return().command(), scoreboard, predicateResolver);
        }
        if (command.com_scoreboard() != null) {
            return scoreboardCommandReadsNonDummy(command.com_scoreboard(), scoreboard);
        }
        if (command.com_tag() != null) {
            return rawTargetReadsNonDummy(rawArgument(command.com_tag().MESSAGE()), scoreboard);
        }
        if (command.com_kill() != null) {
            return rawTargetReadsNonDummy(rawArgument(command.com_kill().MESSAGE()), scoreboard);
        }
        if (command.com_effect() != null) {
            return effectReadsNonDummy(command.com_effect(), scoreboard);
        }
        // 文本组件、数值 provider 等读取的记分项可能藏在 storage/外部数据中，
        // 无法从命令文本确定，按原来的保守策略处理。
        return readsScoreboard(command, predicateResolver);
    }

    private static boolean executeReadsNonDummy(McFunctionParser.Com_executeContext execute,
                                                Scoreboard scoreboard,
                                                Function<String, NbtTag> predicateResolver) {
        for (McFunctionParser.ExecPartContext part : execute.execPart()) {
            if (part.condition() != null && part.condition().KW_FUNCTION() == null
                    && terminalReadsNonDummy(part.condition().terminalCondition(),
                    scoreboard, predicateResolver)) {
                return true;
            }
            McFunctionParser.TargetSelectorContext selector = part.targetSelector();
            if (selector != null && selectorReadsNonDummy(selector.SELECTOR().getText(), scoreboard)) {
                return true;
            }
            if (part.KW_SCORE() != null && part.scoreHolder() != null) {
                McFunctionParser.ScoreHolderContext holder = part.scoreHolder();
                McFunctionParser.ScoreObjectiveContext objective = part.scoreObjective();
                if (holder.STAR() != null) {
                    if (objective != null && isNonDummyObjective(scoreboard, objective.getText())) {
                        return true;
                    }
                } else if (holder.targetSelector() != null
                        && selectorReadsNonDummy(holder.targetSelector().SELECTOR().getText(), scoreboard)) {
                    return true;
                }
            }
        }
        if (execute.finalCondition() != null
                && terminalReadsNonDummy(execute.finalCondition().terminalCondition(),
                scoreboard, predicateResolver)) {
            return true;
        }
        return execute.command() != null
                && readsNonDummyInternal(execute.command(), scoreboard, predicateResolver);
    }

    private static boolean terminalReadsNonDummy(McFunctionParser.TerminalConditionContext condition,
                                                 Scoreboard scoreboard,
                                                 Function<String, NbtTag> predicateResolver) {
        if (condition == null || condition.COM_DATA() != null) {
            return false;
        }
        if (condition.KW_SCORE() != null) {
            for (McFunctionParser.ScoreObjectiveContext objective : condition.scoreObjective()) {
                if (isNonDummyObjective(scoreboard, objective.getText())) {
                    return true;
                }
            }
            for (McFunctionParser.ScoreHolderContext holder : condition.scoreHolder()) {
                if (holder.targetSelector() != null
                        && selectorReadsNonDummy(holder.targetSelector().SELECTOR().getText(), scoreboard)) {
                    return true;
                }
            }
            return false;
        }
        if (condition.KW_PREDICATE() != null) {
            return terminalPredicateReads(condition, predicateResolver);
        }
        if (condition.KW_ENTITY() != null) {
            return selectorReadsNonDummy(condition.targetSelector().SELECTOR().getText(), scoreboard);
        }
        return false;
    }

    private static boolean terminalPredicateReads(McFunctionParser.TerminalConditionContext condition,
                                                  Function<String, NbtTag> predicateResolver) {
        if (condition.predicateId() != null) {
            if (predicateResolver == null) {
                return false;
            }
            try {
                NbtTag predicate = predicateResolver.apply(condition.predicateId().getText());
                return predicate != null && PredicateEvaluator.usesScoreboard(predicate);
            } catch (RuntimeException ignored) {
                return false;
            }
        }
        return condition.snbt() != null && predicateReads(condition.snbt().getText());
    }

    private static boolean scoreboardCommandReadsNonDummy(
            McFunctionParser.Com_scoreboardContext scoreboardContext, Scoreboard scoreboard) {
        if (scoreboardContext == null || scoreboardContext.KW_PLAYERS() == null) {
            return false;
        }
        List<McFunctionParser.ScoreArgContext> args = scoreboardContext.scoreArg();
        if (args.isEmpty()) {
            return false;
        }
        for (int i = 1; i < args.size(); i++) {
            if (selectorReadsNonDummy(args.get(i).getText(), scoreboard)) {
                return true;
            }
        }
        String action = args.get(0).getText();
        boolean reads = action.equals("get") || action.equals("add")
                || action.equals("remove") || action.equals("operation")
                || action.equals("enable")
                || ((action.equals("set") || action.equals("reset"))
                && args.size() >= 2 && args.get(1).getText().equals("*"));
        if (!reads) {
            return false;
        }
        if (action.equals("operation")) {
            return args.size() >= 6
                    && (isNonDummyObjective(scoreboard, args.get(2).getText())
                    || isNonDummyObjective(scoreboard, args.get(5).getText()));
        }
        return args.size() >= 3 && isNonDummyObjective(scoreboard, args.get(2).getText());
    }

    private static boolean isNonDummyObjective(Scoreboard scoreboard, String objective) {
        return scoreboard.hasObjective(objective)
                && !"dummy".equals(scoreboard.criteria(objective));
    }

    private static boolean readsScoreboardInternal(McFunctionParser.CommandContext command) {
        if (command == null) {
            return false;
        }
        for (Rule rule : RULES) {
            try {
                if (rule.readsScoreboard(command)) {
                    return true;
                }
            } catch (RuntimeException ignored) {
                // 检测只决定是否提前刷新；畸形/未知 SNBT 交给实际执行报告错误。
            }
        }
        return false;
    }

    private static boolean readsExecute(McFunctionParser.CommandContext command) {
        McFunctionParser.Com_executeContext execute = command.com_execute();
        if (execute == null) {
            return false;
        }
        for (McFunctionParser.ExecPartContext part : execute.execPart()) {
            if (part.condition() != null && conditionReads(part.condition())) {
                return true;
            }
            McFunctionParser.TargetSelectorContext selector = part.targetSelector();
            if (selector != null && selectorReads(selector.SELECTOR().getText())) {
                return true;
            }
            if (part.KW_SCORE() != null && part.scoreHolder() != null) {
                McFunctionParser.ScoreHolderContext holder = part.scoreHolder();
                if (holder.STAR() != null) {
                    // * 展开为当前所有被追踪的持有者，和 scoreboard players set/reset * 一样依赖持有者集合。
                    return true;
                }
                if (holder.targetSelector() != null
                        && selectorReads(holder.targetSelector().SELECTOR().getText())) {
                    return true;
                }
            }
        }
        if (execute.finalCondition() != null
                && terminalReads(execute.finalCondition().terminalCondition())) {
            return true;
        }
        return execute.command() != null && readsScoreboard(execute.command());
    }

    private static boolean conditionReads(McFunctionParser.ConditionContext condition) {
        // if function 调用的是函数体；函数内每条待执行命令会各自判断，无需在这里提前刷新。
        if (condition.KW_FUNCTION() != null) {
            return false;
        }
        return terminalReads(condition.terminalCondition());
    }

    private static boolean terminalReads(McFunctionParser.TerminalConditionContext condition) {
        if (condition == null || condition.COM_DATA() != null) {
            return false;
        }
        if (condition.KW_SCORE() != null) {
            return true;
        }
        if (condition.KW_PREDICATE() != null) {
            if (condition.predicateId() != null) {
                Function<String, NbtTag> resolver = PREDICATE_RESOLVER.get();
                if (resolver == null) {
                    return false;
                }
                try {
                    NbtTag predicate = resolver.apply(condition.predicateId().getText());
                    return predicate != null && PredicateEvaluator.usesScoreboard(predicate);
                } catch (RuntimeException ignored) {
                    return false;
                }
            }
            return condition.snbt() != null && predicateReads(condition.snbt().getText());
        }
        if (condition.KW_ENTITY() != null) {
            return selectorReads(condition.targetSelector().SELECTOR().getText());
        }
        return false;
    }

    private static boolean readsScoreboardCommand(McFunctionParser.CommandContext command) {
        McFunctionParser.Com_scoreboardContext scoreboard = command.com_scoreboard();
        if (scoreboard == null || scoreboard.KW_PLAYERS() == null) {
            return false;
        }
        List<McFunctionParser.ScoreArgContext> args = scoreboard.scoreArg();
        if (args.isEmpty()) {
            return false;
        }
        for (int i = 1; i < args.size(); i++) {
            if (selectorReads(args.get(i).getText())) {
                return true;
            }
        }
        String action = args.get(0).getText();
        if (action.equals("get") || action.equals("add")
                || action.equals("remove") || action.equals("operation")
                || action.equals("enable")) {
            return true;
        }
        if ((action.equals("set") || action.equals("reset")) && args.size() >= 2) {
            // * 展开为当前所有持有者，读取的是记分板追踪到的持有者集合。
            return args.get(1).getText().equals("*");
        }
        return false;
    }

    private static boolean readsReturnRun(McFunctionParser.CommandContext command) {
        McFunctionParser.Com_returnContext returned = command.com_return();
        return returned != null && returned.KW_RUN() != null && readsScoreboard(returned.command());
    }

    private static boolean readsProviderCommand(McFunctionParser.CommandContext command) {
        if (command.com_compute() != null) {
            return providerReads(command.com_compute().snbt().getText());
        }
        McFunctionParser.Com_dataContext data = command.com_data();
        if (data != null && data.CH_MODIFY() != null && data.dataAction() != null) {
            McFunctionParser.DataSourceContext source = data.dataAction().dataSource();
            if (source != null && source.CH_COMPUTE() != null) {
                return providerReads(source.snbt().getText());
            }
        }
        return false;
    }

    private static boolean readsTextOrSelectorCommand(McFunctionParser.CommandContext command) {
        if (command.com_tag() != null) {
            return rawTargetReads(rawArgument(command.com_tag().MESSAGE()));
        }
        if (command.com_kill() != null) {
            return rawTargetReads(rawArgument(command.com_kill().MESSAGE()));
        }
        if (command.com_tellraw() != null) {
            return tellrawReads(rawArgument(command.com_tellraw().MESSAGE()));
        }
        if (command.com_title() != null) {
            return titleReads(rawArgument(command.com_title().MESSAGE()));
        }
        return false;
    }

    /** effect 的目标选择器可能使用 scores 等计分板过滤条件。 */
    private static boolean readsEffect(McFunctionParser.CommandContext command) {
        McFunctionParser.Com_effectContext effect = command.com_effect();
        if (effect == null) {
            return false;
        }
        String raw = rawArgument(effect.MESSAGE()).stripLeading();
        int actionEnd = FunctionSimulator.targetTokenEnd(raw);
        if (actionEnd <= 0 || actionEnd >= raw.length()) {
            return false;
        }
        String rest = raw.substring(actionEnd).stripLeading();
        int targetEnd = FunctionSimulator.targetTokenEnd(rest);
        return targetEnd > 0 && selectorReads(rest.substring(0, targetEnd));
    }

    private static boolean effectReadsNonDummy(McFunctionParser.Com_effectContext effect,
                                               Scoreboard scoreboard) {
        String raw = rawArgument(effect.MESSAGE()).stripLeading();
        int actionEnd = FunctionSimulator.targetTokenEnd(raw);
        if (actionEnd <= 0 || actionEnd >= raw.length()) {
            return false;
        }
        String rest = raw.substring(actionEnd).stripLeading();
        int targetEnd = FunctionSimulator.targetTokenEnd(rest);
        return targetEnd > 0
                && selectorReadsNonDummy(rest.substring(0, targetEnd), scoreboard);
    }

    private static String rawArgument(TerminalNode message) {
        return message == null ? "" : message.getText().stripLeading();
    }

    private static boolean rawTargetReads(String raw) {
        String text = raw.stripLeading();
        if (text.isEmpty()) {
            return false;
        }
        return selectorReads(text.substring(0, FunctionSimulator.targetTokenEnd(text)));
    }

    private static boolean rawTargetReadsNonDummy(String raw, Scoreboard scoreboard) {
        String text = raw.stripLeading();
        if (text.isEmpty()) {
            return false;
        }
        return selectorReadsNonDummy(
                text.substring(0, FunctionSimulator.targetTokenEnd(text)), scoreboard);
    }

    private static boolean tellrawReads(String raw) {
        String text = raw.stripLeading();
        if (text.isEmpty()) {
            return false;
        }
        int targetEnd = FunctionSimulator.targetTokenEnd(text);
        if (selectorReads(text.substring(0, targetEnd))) {
            return true;
        }
        return componentReads(text.substring(targetEnd).strip());
    }

    private static boolean titleReads(String raw) {
        String text = raw.stripLeading();
        if (text.isEmpty()) {
            return false;
        }
        int targetEnd = FunctionSimulator.targetTokenEnd(text);
        if (selectorReads(text.substring(0, targetEnd))) {
            return true;
        }
        String rest = text.substring(targetEnd).strip();
        if (rest.isEmpty()) {
            return false;
        }
        int actionEnd = FunctionSimulator.targetTokenEnd(rest);
        String action = rest.substring(0, actionEnd);
        if (!action.equals("title") && !action.equals("subtitle") && !action.equals("actionbar")) {
            return false;
        }
        return componentReads(rest.substring(actionEnd).strip());
    }

    private static boolean selectorReads(String raw) {
        return TargetSelector.usesScoreboard(raw);
    }

    private static boolean selectorReadsNonDummy(String raw, Scoreboard scoreboard) {
        if (!TargetSelector.usesScoreboard(raw)) {
            return false;
        }
        try {
            for (String objective : TargetSelector.parse(raw).scoreboardObjectives()) {
                if (isNonDummyObjective(scoreboard, objective)) {
                    return true;
                }
            }
            return false;
        } catch (RuntimeException exception) {
            // 畸形选择器交给实际命令报错；同步判断保守返回 true。
            return true;
        }
    }

    private static boolean predicateReads(String snbt) {
        try {
            return PredicateEvaluator.usesScoreboard(SnbtParser.parse(snbt));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private static boolean providerReads(String snbt) {
        try {
            return NumericProviderEvaluator.usesScoreboard(SnbtParser.parse(snbt));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private static boolean componentReads(String snbt) {
        if (snbt == null || snbt.isBlank()) {
            return false;
        }
        try {
            return TextComponentEvaluator.usesScoreboard(SnbtParser.parse(snbt));
        } catch (RuntimeException exception) {
            return false;
        }
    }
}
