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
import io.github.bxwbb.storage.NbtTag;

import java.util.Set;
import java.util.ArrayList;
import java.util.List;

/**
 * 只读预判一条命令实际是否会执行函数调用。
 * 用于步进前决定是否弹出“步入 / 步进”询问：execute 的条件不成立时不会询问。
 */
public final class CommandInvocationPredictor {
    private static final Set<String> SIDE_EFFECT_TYPES = Set.of(
            "random_chance", "uniform", "binomial", "weighted_list");
    public record Preview(boolean invokesFunction, boolean containsFunctionCondition, List<ExecuteTrace> traces) {
    }

    private CommandInvocationPredictor() {
    }

    public static boolean willInvokeFunction(String line, NbtStorage storage, Scoreboard scoreboard) {
        if (line == null || line.strip().isEmpty() || line.stripLeading().startsWith("#")) {
            return false;
        }
        try {
            var parsed = FunctionParser.parse("predict", line + "\n");
            if (parsed.lines().isEmpty()) return false;
            return invokes(parsed.lines().getFirst().command(), storage, scoreboard);
        } catch (RuntimeException exception) {
            return false;
        }
    }

    /**
     * 对下一条 execute 命令做只读预演：构造 if/unless 条件步骤树，并判断是否会走到 run function。
     * 含 if function 或随机条件时 containsFunctionCondition=true（调用方继续使用执行前询问）。
     */
    public static Preview preview(String line, NbtStorage storage, Scoreboard scoreboard) {
        if (line == null || line.strip().isEmpty() || line.stripLeading().startsWith("#")) {
            return new Preview(false, false, List.of());
        }
        try {
            var parsed = FunctionParser.parse("predict", line + "\n");
            if (parsed.lines().isEmpty()) return new Preview(false, false, List.of());
            McFunctionParser.CommandContext command = parsed.lines().getFirst().command();
            if (command.com_execute() == null) {
                boolean direct = invokes(command, storage, scoreboard);
                String label = direct ? "即将执行函数调用" : "命令不调用函数";
                return new Preview(direct, false, List.of(ExecuteTrace.leaf(label)));
            }
            McFunctionParser.Com_executeContext execute = command.com_execute();
            List<ExecuteTrace> children = new ArrayList<>();
            for (McFunctionParser.ExecPartContext part : execute.execPart()) {
                if (part.KW_STORE() != null) {
                    children.add(ExecuteTrace.leaf("store 子命令：记录写入位置（" + part.ID().getFirst().getText() + "）"));
                    continue;
                }
                if (part.condition() == null) continue;
                boolean unless = part.KW_UNLESS() != null;
                if (part.condition().KW_FUNCTION() != null) {
                    children.add(ExecuteTrace.leaf((unless ? "unless" : "if") + " 子命令：function 条件（无法只读预演）"));
                    return new Preview(true, true, List.of());
                }
                McFunctionParser.TerminalConditionContext terminal = part.condition().terminalCondition();
                List<ExecuteTrace> details = new ArrayList<>();
                Boolean matched = evaluateWithDetails(terminal, storage, scoreboard, details);
                if (matched == null) {
                    return new Preview(true, true, List.of());
                }
                boolean holds = unless ? !matched : matched;
                children.add(new ExecuteTrace((unless ? "unless" : "if") + " 子命令：" + (holds ? "通过" : "不通过"), details));
                if (!holds) {
                    children.add(ExecuteTrace.leaf("分支执行中断：后续子命令不执行"));
                    return new Preview(false, false,
                            List.of(new ExecuteTrace("execute 执行结果：条件不通过，执行预演", children)));
                }
            }
            boolean calls = invokes(execute.command(), storage, scoreboard);
            if (calls) {
                children.add(new ExecuteTrace("run 子命令", List.of(
                        ExecuteTrace.leaf("待执行命令：" + FunctionSimulator.originalCommandText(line, execute.command())),
                        ExecuteTrace.leaf("条件已通过，等待选择：i 步入 / s 步进"))));
            }
            return new Preview(calls, false,
                    List.of(new ExecuteTrace("execute 执行结果：条件预演（尚未执行 run）", children)));
        } catch (RuntimeException exception) {
            return new Preview(false, false, List.of());
        }
    }

    private static Boolean evaluateWithDetails(McFunctionParser.TerminalConditionContext condition,
                                               NbtStorage storage, Scoreboard scoreboard,
                                               List<ExecuteTrace> details) {
        if (condition.KW_PREDICATE() != null) {
            NbtTag predicate = SnbtParser.build(condition.snbt());
            if (hasSideEffectType(predicate)) return null;
            try {
                var evaluated = PredicateEvaluator.evaluateDetailed(predicate, storage, scoreboard);
                details.add(evaluated.trace());
                return evaluated.passed();
            } catch (RuntimeException exception) {
                return false;
            }
        }
        Boolean result = evaluateTerminal(condition, storage, scoreboard);
        if (condition.COM_DATA() != null) {
            details.add(ExecuteTrace.leaf("NBT 存储：" + condition.resourceLocation().getText()));
            details.add(ExecuteTrace.leaf(condition.nbt_expr() != null
                    ? "路径：" + condition.nbt_expr().getText() : "匹配模式：" + condition.snbt().getText()));
        } else if (condition.KW_SCORE() != null) {
            var names = condition.name();
            details.add(ExecuteTrace.leaf("记分板：" + names.get(0).getText() + " " + names.get(1).getText()
                    + (names.size() > 2 ? " " + condition.scoreComparator().getText() + " "
                    + names.get(2).getText() + " " + names.get(3).getText()
                    : " matches " + condition.randomRange().getText())));
        }
        return result;
    }

    private static boolean invokes(McFunctionParser.CommandContext command, NbtStorage storage,
                                   Scoreboard scoreboard) {
        if (command == null) return false;
        if (command.com_function() != null) return true;
        if (command.com_return() != null && command.com_return().KW_RUN() != null) {
            return invokes(command.com_return().command(), storage, scoreboard);
        }
        if (command.com_execute() == null) return false;
        McFunctionParser.Com_executeContext execute = command.com_execute();
        for (McFunctionParser.ExecPartContext part : execute.execPart()) {
            if (part.condition() == null) continue;
            Boolean result = evaluate(part.condition(), storage, scoreboard);
            if (result == null) {
                // 条件包含函数调用或随机提供器：不在这里产生副作用，保守地认为可能调用函数。
                return true;
            }
            boolean holds = part.KW_UNLESS() == null ? result : !result;
            if (!holds) return false;
        }
        if (execute.finalCondition() != null) {
            Boolean result = evaluateTerminal(execute.finalCondition().terminalCondition(), storage, scoreboard);
            if (result == null) return true;
            boolean holds = execute.finalCondition().KW_UNLESS() == null ? result : !result;
            if (!holds) return false;
        }
        return invokes(execute.command(), storage, scoreboard);
    }

    /** 返回 null 表示不能无副作用地预判。 */
    private static Boolean evaluate(McFunctionParser.ConditionContext condition, NbtStorage storage,
                                    Scoreboard scoreboard) {
        if (condition.KW_FUNCTION() != null) return null;
        return evaluateTerminal(condition.terminalCondition(), storage, scoreboard);
    }

    private static Boolean evaluateTerminal(McFunctionParser.TerminalConditionContext condition,
                                            NbtStorage storage, Scoreboard scoreboard) {
        if (condition.COM_DATA() != null) {
            NbtCompound root = storage.findRoot(condition.resourceLocation().getText());
            if (condition.nbt_expr() != null) {
                return root != null && !NbtPath.parse(condition.nbt_expr().getText()).get(root).isEmpty();
            }
            return root != null && NbtMatcher.matches(SnbtParser.build(condition.snbt()), root);
        }
        if (condition.KW_PREDICATE() != null) {
            NbtTag predicate = SnbtParser.build(condition.snbt());
            if (hasSideEffectType(predicate)) return null;
            try {
                return PredicateEvaluator.evaluate(predicate, storage, scoreboard);
            } catch (RuntimeException exception) {
                return false;
            }
        }
        if (condition.KW_SCORE() != null) {
            var names = condition.name();
            String holder = names.get(0).getText();
            String objective = names.get(1).getText();
            Integer left = scoreboard == null || holder.equals("*") ? null : scoreboard.get(holder, objective);
            if (left == null) return false;
            if (condition.scoreComparator() != null) {
                Integer right = names.get(2).getText().equals("*") ? null
                        : scoreboard.get(names.get(2).getText(), names.get(3).getText());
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
                String text = condition.randomRange().getText();
                int min = Integer.MIN_VALUE;
                int max = Integer.MAX_VALUE;
                if (condition.randomRange().INT_RANGE() != null) {
                    if (!text.equals("..")) {
                        int sep = text.indexOf("..");
                        if (!text.startsWith("..")) min = Integer.parseInt(text.substring(0, sep));
                        if (!text.endsWith("..")) max = Integer.parseInt(text.substring(sep + 2));
                    }
                } else {
                    min = Integer.parseInt(text);
                    max = min;
                }
                return left >= min && left <= max;
            }
        }
        return false;
    }

    private static boolean hasSideEffectType(NbtTag tag) {
        if (tag instanceof NbtCompound compound) {
            NbtTag type = compound.get("type");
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
