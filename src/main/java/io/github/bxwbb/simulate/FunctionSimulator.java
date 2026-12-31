package io.github.bxwbb.simulate;

import io.github.bxwbb.antlr.McFunctionParser;
import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.parser.FunctionParseException;
import io.github.bxwbb.parser.FunctionParser;
import io.github.bxwbb.parser.ParsedFunction;
import io.github.bxwbb.parser.ParsedLine;
import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.simulate.FunctionRepository.LoadedFunction;
import io.github.bxwbb.storage.DataDoesNotExistException;
import io.github.bxwbb.storage.IncorrectOperationException;
import io.github.bxwbb.storage.NbtArray;
import io.github.bxwbb.storage.NbtByte;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtDouble;
import io.github.bxwbb.storage.NbtFloat;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtIntArray;
import io.github.bxwbb.storage.NbtLong;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtPath;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtShort;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtStrings;
import io.github.bxwbb.storage.NbtTag;
import io.github.bxwbb.storage.NbtMatcher;
import org.antlr.v4.runtime.tree.TerminalNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 执行 .mcfunction 文件的核心模拟器。
 *
 * <p>一个实例保存一份 storage。重复调用 {@link #run()} 会从主文件重新执行，但不会清空已有数据。</p>
 */
public final class FunctionSimulator {

    private static final Pattern MACRO_PLACEHOLDER = Pattern.compile("\\$\\(([A-Za-z0-9_]+)\\)");
    private static final String ENTITY_DATA_MARKER = " has the following entity data: ";
    private static final String SERVER_ENTITY_NOT_FOUND = "no entity was found";
    private static final String SERVER_NO_TAGS_ELEMENTS = "found no elements matching tags";
    private static final Pattern OBJECTIVE_NAME_PATTERN = Pattern.compile("[-+._A-Za-z0-9]+");
    private static final int MACRO_PARSE_CACHE_LIMIT = 512;
    private static final Pattern STATS_CRITERIA_PATTERN = Pattern.compile(
            "[A-Za-z0-9_+-]+(?:\\.[A-Za-z0-9_+-]+)+:[A-Za-z0-9_./-]+");
    private static final Pattern TEAM_CRITERIA_PATTERN = Pattern.compile(
            "(?:teamkill|killedByTeam)\\.(?:black|dark_blue|dark_green|dark_aqua|dark_red|dark_purple|gold|gray|dark_gray|blue|green|aqua|red|light_purple|yellow|white)");
    private static final Set<String> SIMPLE_CRITERIA = Set.of(
            "dummy", "trigger", "deathCount", "playerKillCount", "totalKillCount",
            "health", "xp", "level", "food", "air", "armor");
    /** RedTrace 没有真实世界种子，用一个固定的模拟世界种子让 includeWorldSeed 参数有可重复的效果。 */
    private static final long SIMULATED_WORLD_SEED = 0x5245445452414345L;

    private record TypeTagEntry(String id, boolean required) {
    }

    /** effect 命令的本地结果，以及需要在服务端执行后回读 NBT 的目标 UUID。 */
    private record EffectOutcome(CommandResult result, List<UUID> refreshTargets) {
    }

    private record TeleportLocation(double x, double y, double z) {
    }

    /**
     * teleport 的 eyes 锚点需要的实体眼部高度。上下文只保存实体 NBT，
     * 不含实体类型尺寸；这里为常用实体提供与原版一致的高度，未知类型按脚部处理。
     */
    private static final Map<String, Double> TELEPORT_EYE_HEIGHTS = Map.ofEntries(
            Map.entry("minecraft:player", 1.62),
            Map.entry("minecraft:armor_stand", 1.7775),
            Map.entry("minecraft:pig", 0.765),
            Map.entry("minecraft:cow", 1.3),
            Map.entry("minecraft:sheep", 1.235),
            Map.entry("minecraft:chicken", 0.644),
            Map.entry("minecraft:zombie", 1.74),
            Map.entry("minecraft:skeleton", 1.74),
            Map.entry("minecraft:creeper", 1.62),
            Map.entry("minecraft:spider", 0.65),
            Map.entry("minecraft:enderman", 2.55),
            Map.entry("minecraft:villager", 1.62),
            Map.entry("minecraft:iron_golem", 2.7));

    private record TypeTagDefinition(List<TypeTagEntry> entries, boolean replace) {
    }

    private final MinecraftContext context;
    private final FunctionRepository repository;
    private final SimulationListener listener;
    private final SimulationOptions options;
    private final ServerCommandMirror serverCommandMirror;
    private final Random worldRandom = new Random(0x5EED_2026L);
    private final Map<String, RandomSequence> randomSequences = new LinkedHashMap<>();
    private final Map<String, List<String>> entityTypeTagCache = new HashMap<>();
    private final Map<String, List<String>> blockTagCache = new HashMap<>();
    private final Map<String, List<String>> itemTagCache = new HashMap<>();
    /** 非宏函数按函数 id + 原文缓存解析结果；同一个模拟器内重复调用不再重新解析。 */
    private final Map<LoadedFunction, ParsedFunction> parsedFunctions = new HashMap<>();
    /** 宏函数解析结果取决于展开后的文本，按函数内容 + 宏参数缓存，并限制条目数避免无限增长。 */
    private final Map<MacroParseKey, ParsedFunction> parsedMacroFunctions =
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<MacroParseKey, ParsedFunction> eldest) {
                    return size() > MACRO_PARSE_CACHE_LIMIT;
                }
            };
    private record MacroParseKey(LoadedFunction function, String arguments) {
    }
    /** 最近一次调用的宏函数参数，按函数文件路径索引，供编辑器悬停展开宏行。 */
    private final Map<Path, NbtCompound> lastMacroArgumentsByFile = new ConcurrentHashMap<>();
    private long randomDefaultSeed;
    private boolean randomDefaultIncludeWorldSeed = true;
    private boolean randomDefaultIncludeSequenceId = true;
    /** return run 直接执行的 function 命令遇到首个非 Void 返回值时停止后续标签函数。 */
    private boolean stopFunctionSequenceAtFirstResult;
    /** 当前正在执行命令的 execute 步骤收集器；嵌套函数命令会临时替换再恢复。 */
    private List<ExecuteTrace> activeTraceNodes;
    private static final int[] DEFAULT_TITLE_TIMES = {10, 70, 20};
    private static final int TITLE_EVENT_BACKGROUND = 0x3B2E5A;
    private final Map<String, int[]> titleTimes = new HashMap<>();
    /** 当前命令行可创建的剩余命令上下文数；在 function #tag 与 execute as/at 分支中消耗。 */
    private int commandForkBudget = Integer.MAX_VALUE;
    private int commandForkLimit = Integer.MAX_VALUE;
    /** 当前命令执行来源：默认世界原点、无执行实体；execute as/at/positioned 会派生新来源。 */
    private TargetSelector.Source source = TargetSelector.Source.ORIGIN;
    /** 当前 execute 命令的执行上下文深度；大于 0 时镜像叶子命令需要补回 as/at/positioned。 */
    private int executeContextDepth;
    /** 当前 execute 上下文中最近一次 at 提供的坐标实体下标；-1 表示没有。 */
    private int executeAtEntityIndex = -1;
    /** 当前 execute 上下文的坐标是否被 positioned 覆盖，而不是直接使用 at 实体的位置。 */
    private boolean executePositionOverridden;
    /** runFunctionTag 持续运行期间只加载一次数据包维度定义，避免每个 tick 重复读文件。 */
    private boolean datapackDimensionsLoaded;

    private volatile long executedCommands;
    private volatile long failedCommands;

    public FunctionSimulator(Path mainFile) {
        this(new MinecraftContext(), mainFile, null, SimulationListener.NOOP, SimulationOptions.defaults());
    }

    public FunctionSimulator(MinecraftContext context, Path mainFile) {
        this(context, mainFile, null, SimulationListener.NOOP, SimulationOptions.defaults());
    }

    public FunctionSimulator(MinecraftContext context, Path mainFile, Path packRoot,
                             SimulationListener listener, SimulationOptions options) {
        this(context, mainFile, packRoot, listener, options, ServerCommandMirror.NOOP);
    }

    public FunctionSimulator(MinecraftContext context, Path mainFile, Path packRoot,
                             SimulationListener listener, SimulationOptions options,
                             ServerCommandMirror serverCommandMirror) {
        this.context = Objects.requireNonNull(context, "context");
        this.repository = new FunctionRepository(Objects.requireNonNull(mainFile, "mainFile"), packRoot);
        this.listener = Objects.requireNonNull(listener, "listener");
        this.options = Objects.requireNonNull(options, "options");
        this.serverCommandMirror = Objects.requireNonNull(serverCommandMirror, "serverCommandMirror");
    }

    /** 执行主函数。主文件语法错误直接抛出 FunctionParseException，危险递归则抛出 SimulationLimitException。 */
    public CommandResult run() {
        executedCommands = 0;
        failedCommands = 0;
        initializeDatapackContext();
        LoadedFunction main;
        try {
            main = repository.loadMain();
        } catch (IOException exception) {
            throw new UncheckedIOException("无法读取主函数文件：" + messageOf(exception), exception);
        }
        ParsedFunction parsed = prepare(main, null);
        return executeParsed(parsed, 0);
    }

    /**
     * 以数据包入口方式执行一个函数标签（例如 minecraft:load 或 minecraft:tick）。
     * 每个目标函数作为顶层入口（深度 0）执行；标签文件缺省时视为空。每次调用重置本次命令计数，
     * 但保留同一个实例中的 storage、记分板、随机序列和函数缓存，便于持续 tick。
     */
    public CommandResult runFunctionTag(String tagId) {
        executedCommands = 0;
        failedCommands = 0;
        if (datapackDimensionsLoaded) {
            source = defaultSource(context.entities());
        } else {
            initializeDatapackContext();
        }
        List<String> targets = resolveEntryTagTargets(tagId);
        CommandCall entry = new CommandCall(new SourceLocation("#" + tagId, 0),
                "#" + tagId, -1, false);
        for (String target : targets) {
            try {
                invokeFunction(target, null, entry);
            } catch (FunctionRecognitionException exception) {
                failedCommands++;
                listener.onError(exception.getMessage(), exception.location());
            }
        }
        return CommandResult.voidResult();
    }

    private void initializeDatapackContext() {
        try {
            context.dimensions(DimensionDefinitions.withDatapack(repository.packRoot(), context.dimensions()));
        } catch (IOException exception) {
            throw new UncheckedIOException("无法读取数据包维度：" + messageOf(exception), exception);
        }
        datapackDimensionsLoaded = true;
        source = defaultSource(context.entities());
    }

    /** 已执行的命令行数（包括被调用的函数中的行）。 */
    public long getExecutedCommandCount() {
        return executedCommands;
    }

    /** 当前执行来源（执行者下标与位置）的只读快照，供步进预演评估目标选择器。 */
    public TargetSelector.Source currentSource() {
        return source;
    }

    /** 执行过程中返回明确错误的命令行数；条件不成立的 execute 不计入。 */
    public long getFailedCommandCount() {
        return failedCommands;
    }

    public Path getPackRoot() {
        return repository.packRoot();
    }

    /** 按主函数路径推断数据包根目录，供服务端复制非函数数据包内容使用。 */
    public static Path inferPackRoot(Path mainFile) {
        return FunctionRepository.inferPackRoot(Objects.requireNonNull(mainFile, "mainFile"));
    }

    /** 本次执行中最近一次调用的宏函数参数快照，按函数文件路径索引。 */
    public Map<Path, NbtCompound> lastMacroArguments() {
        Map<Path, NbtCompound> snapshot = new LinkedHashMap<>();
        for (Map.Entry<Path, NbtCompound> entry : lastMacroArgumentsByFile.entrySet()) {
            snapshot.put(entry.getKey(), entry.getValue().copy());
        }
        return Map.copyOf(snapshot);
    }

    /** 读取数据包谓词文件；找不到或文件无效时抛出命令执行错误。 */
    public NbtTag resolvePredicate(String id) {
        try {
            return repository.loadPredicate(id);
        } catch (IOException exception) {
            throw new CommandExecutionException("无法读取谓词 " + id + "：" + messageOf(exception));
        }
    }

    /** 包内可见以便测试直接验证解析结果复用；外部调用仍通过 run/runFunctionTag。 */
    ParsedFunction prepare(LoadedFunction function, NbtCompound macroArguments) {
        String content = function.content();
        if (!hasMacroLines(content)) {
            // 非宏函数即使被传入了参数复合标签也直接忽略参数。
            ParsedFunction cached = parsedFunctions.get(function);
            if (cached != null) {
                return cached;
            }
            // 函数必须整体识别：任意一行无法解析时整个函数都不会执行，不能只跳过该行。
            ParsedFunction parsed = FunctionParser.parse(function.id(), content);
            parsedFunctions.put(function, parsed);
            return parsed;
        }
        if (macroArguments == null) {
            throw new CommandExecutionException("宏函数 " + function.id() + " 必须提供参数复合标签");
        }
        MacroParseKey cacheKey = new MacroParseKey(function, macroArguments.toSnbt());
        ParsedFunction cached = parsedMacroFunctions.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        StringBuilder expanded = new StringBuilder(content.length());
        for (String line : content.split("(?<=\\n)", -1)) {
            int end = line.length();
            while (end > 0 && (line.charAt(end - 1) == '\n' || line.charAt(end - 1) == '\r')) {
                end--;
            }
            String body = line.substring(0, end);
            String lineEnding = line.substring(end);
            expanded.append(expandMacroLine(function.id(), body, macroArguments)).append(lineEnding);
        }
        // 宏替换后同样整体严格解析；任何一行无法解析都会让本次调用的整个函数不被识别。
        ParsedFunction parsed = FunctionParser.parse(function.id(), expanded.toString());
        parsedMacroFunctions.put(cacheKey, parsed);
        return parsed;
    }

    /**
     * 展开一条不含换行的宏行（允许前导空白）；非宏行原样返回。
     * 参数缺失或无有效 {@code $(key)} 占位符时抛出命令执行错误，供执行与编辑器悬停预览共用。
     */
    public static String expandMacroLine(String functionId, String line, NbtCompound macroArguments) {
        int prefix = 0;
        while (prefix < line.length() && (line.charAt(prefix) == ' ' || line.charAt(prefix) == '\t')) {
            prefix++;
        }
        if (prefix >= line.length() || line.charAt(prefix) != '$') {
            return line;
        }
        if (macroArguments == null) {
            throw new CommandExecutionException("宏函数 " + functionId + " 必须提供参数复合标签");
        }
        // 只有以 $ 开头（允许前导空白）的行是宏命令；只替换这些行里的占位符。
        String macroLine = line.substring(0, prefix) + line.substring(prefix + 1);
        Matcher matcher = MACRO_PLACEHOLDER.matcher(macroLine);
        StringBuilder replaced = new StringBuilder(macroLine.length());
        boolean hasPlaceholder = false;
        while (matcher.find()) {
            hasPlaceholder = true;
            String key = matcher.group(1);
            if (!macroArguments.contains(key)) {
                throw new CommandExecutionException(
                        "宏函数 " + functionId + " 缺少参数 $(" + key + ")");
            }
            matcher.appendReplacement(replaced,
                    Matcher.quoteReplacement(macroArgumentText(macroArguments.require(key))));
        }
        matcher.appendTail(replaced);
        if (!hasPlaceholder) {
            throw new CommandExecutionException(
                    "宏函数 " + functionId + " 的宏行缺少有效的 $(参数) 占位符：" + line.strip());
        }
        return replaced.toString();
    }

    private static boolean hasMacroLines(String content) {
        for (String line : content.split("\\R", -1)) {
            int prefix = 0;
            while (prefix < line.length() && (line.charAt(prefix) == ' ' || line.charAt(prefix) == '\t')) {
                prefix++;
            }
            if (prefix < line.length() && line.charAt(prefix) == '$') {
                return true;
            }
        }
        return false;
    }

    /**
     * 宏参数替换文本：字符串使用不带引号的原始值，数字不带类型后缀并转为普通十进制文本，
     * 列表/复合标签/数组使用 SNBT。见 Minecraft Wiki Java版函数#宏。
     */
    private static String macroArgumentText(NbtTag tag) {
        if (tag instanceof NbtString string) {
            return string.value();
        }
        if (tag instanceof NbtByte value) {
            return Byte.toString(value.value());
        }
        if (tag instanceof NbtShort value) {
            return Short.toString(value.value());
        }
        if (tag instanceof NbtInt value) {
            return Integer.toString(value.value());
        }
        if (tag instanceof NbtLong value) {
            return Long.toString(value.value());
        }
        if (tag instanceof NbtFloat value) {
            return macroDecimalText(new BigDecimal(Float.toString(value.value())));
        }
        if (tag instanceof NbtDouble value) {
            return macroDecimalText(BigDecimal.valueOf(value.value()));
        }
        return tag.toSnbt();
    }

    private static String macroDecimalText(BigDecimal value) {
        if (value.compareTo(BigDecimal.ZERO) == 0) {
            return "0";
        }
        BigDecimal plain = value.stripTrailingZeros();
        if (plain.scale() > 15) {
            plain = plain.setScale(15, RoundingMode.HALF_UP).stripTrailingZeros();
        }
        return plain.toPlainString();
    }

    private CommandResult executeParsed(ParsedFunction function, int depth) {
        for (ParsedLine line : function.lines()) {
            int gameRuleLimit = options.maxCommands();
            GameRuleValue ruleValue = context.gameRule("max_command_sequence_length");
            if (ruleValue != null && ruleValue.type() == GameRuleType.INTEGER) {
                gameRuleLimit = Math.min(options.maxCommands(), Math.max(0, ruleValue.asInteger()));
            }
            if (executedCommands >= gameRuleLimit) {
                if (gameRuleLimit < options.maxCommands()) {
                    throw new SimulationLimitException(
                            "函数执行链超过 max_command_sequence_length 上限 " + gameRuleLimit
                                    + "（仅实现函数执行链；命令方块链未实现）");
                }
                throw new SimulationLimitException(
                        "命令执行数超过上限 " + options.maxCommands() + "，可能出现了无限递归或死循环");
            }
            executedCommands++;
            CommandCall call = new CommandCall(
                    new SourceLocation(function.sourceName(), line.lineNumber()), line.text(), depth,
                    invokesFunction(line.command()));
            listener.beforeCommand(call);
            List<ExecuteTrace> previousTraceNodes = activeTraceNodes;
            activeTraceNodes = new ArrayList<>();
            int previousForkBudget = commandForkBudget;
            int previousForkLimit = commandForkLimit;
            GameRuleValue forkRule = context.gameRule("max_command_forks");
            if (forkRule != null && forkRule.type() == GameRuleType.INTEGER) {
                commandForkLimit = Math.max(0, forkRule.asInteger());
                commandForkBudget = commandForkLimit;
            } else {
                commandForkLimit = Integer.MAX_VALUE;
                commandForkBudget = Integer.MAX_VALUE;
            }
            try {
                CommandResult result;
                ReturnSignal returned = null;
                try {
                    syncExternalStateBeforeCommand();
                    if (ScoreboardReadDetector.readsNonDummyScoreboard(
                            line.command(), context.scoreboard(), this::resolvePredicate)) {
                        ScoreboardSyncPlan plan = buildScoreboardSyncPlan(line.command());
                        if (plan == null || plan.isEmpty()) {
                            // 文本组件、谓词、数值 provider 等无法拆分时保持整表刷新。
                            plan = ScoreboardSyncPlan.full();
                        }
                        syncScoreboardBeforeCommand(plan);
                    }
                    result = executeCommand(line.command(), call);
                } catch (ReturnSignal signal) {
                    returned = signal;
                    result = signal.result;
                } catch (TargetSelectionWarning ignored) {
                    result = CommandResult.failed();
                } catch (CommandExecutionException | IncorrectOperationException
                         | DataDoesNotExistException | IllegalArgumentException exception) {
                    result = CommandResult.failure(messageOf(exception));
                }
                if (result.error() != null) {
                    failedCommands++;
                }
                List<ExecuteTrace> commandTrace = List.copyOf(activeTraceNodes);
                if (!commandTrace.isEmpty() && line.command().com_execute() != null) {
                    commandTrace = List.of(new ExecuteTrace("execute 执行结果：" + resultSummary(result),
                            commandTrace));
                }
                listener.afterCommand(call, result, commandTrace);
                if (returned != null) {
                    return result;
                }
            } finally {
                activeTraceNodes = previousTraceNodes;
                commandForkBudget = previousForkBudget;
                commandForkLimit = previousForkLimit;
            }
        }
        // 函数正常执行到末尾但没有执行过 return：这是没有 success/result 输出的 Void 结果。
        return CommandResult.voidResult();
    }

    private void syncScoreboardBeforeCommand(ScoreboardSyncPlan plan) {
        try {
            serverCommandMirror.syncBeforeCommand(context, plan);
        } catch (IOException exception) {
            throw new CommandExecutionException(EditorLocalization.t(
                    "Failed to sync game state from Minecraft server: %s", messageOf(exception)));
        }
    }

    /**
     * 从已解析命令中提取本次执行真正会读取的分数。返回 null 表示该命令形态不适合精确拆分，
     * 调用方应回退到整表同步；返回空计划表示只有 dummy/不读计分板的内容（调用方通常不会走到这里）。
     */
    private ScoreboardSyncPlan buildScoreboardSyncPlan(McFunctionParser.CommandContext command) {
        SyncPlanBuilder builder = new SyncPlanBuilder();
        if (!collectScoreboardSyncPlan(command, builder, false)) {
            return null;
        }
        return builder.build();
    }

    private boolean collectScoreboardSyncPlan(McFunctionParser.CommandContext command,
                                              SyncPlanBuilder builder, boolean insideExecute) {
        if (command == null) {
            return true;
        }
        if (command.com_execute() != null) {
            return collectExecuteSyncPlan(command.com_execute(), builder);
        }
        if (command.com_return() != null) {
            return command.com_return().command() == null
                    || collectScoreboardSyncPlan(command.com_return().command(), builder, insideExecute);
        }
        if (command.com_scoreboard() != null) {
            return collectScoreboardCommandSyncPlan(command.com_scoreboard(), builder);
        }
        // 函数体中的每条命令会在真正执行前自行同步；这里的 function 命令只做调度。
        if (command.com_function() != null) {
            return true;
        }
        if (command.com_tag() != null) {
            collectRawTargetObjectives(builder, command.com_tag().MESSAGE());
            return true;
        }
        if (command.com_kill() != null) {
            collectRawTargetObjectives(builder, command.com_kill().MESSAGE());
            return true;
        }
        if (command.com_effect() != null) {
            collectEffectTargetObjectives(builder, command.com_effect().MESSAGE());
            return true;
        }
        // 文本组件、谓词、数值 provider 及其他命令保持保守的整表回退。
        return false;
    }

    private void collectRawTargetObjectives(SyncPlanBuilder builder, TerminalNode message) {
        String raw = message == null ? "" : message.getText().stripLeading();
        if (raw.isEmpty()) {
            return;
        }
        String target = raw.substring(0, Math.min(raw.length(), targetTokenEnd(raw)));
        collectSelectorObjectives(builder, target);
    }

    private void collectEffectTargetObjectives(SyncPlanBuilder builder, TerminalNode message) {
        String raw = message == null ? "" : message.getText().stripLeading();
        int actionEnd = targetTokenEnd(raw);
        if (actionEnd <= 0 || actionEnd >= raw.length()) {
            return;
        }
        String rest = raw.substring(actionEnd).stripLeading();
        int targetEnd = targetTokenEnd(rest);
        if (targetEnd > 0) {
            collectSelectorObjectives(builder, rest.substring(0, Math.min(rest.length(), targetEnd)));
        }
    }

    private boolean collectExecuteSyncPlan(McFunctionParser.Com_executeContext execute,
                                           SyncPlanBuilder builder) {
        for (McFunctionParser.ExecPartContext part : execute.execPart()) {
            if (part.targetSelector() != null) {
                collectSelectorObjectives(builder, part.targetSelector().getText());
            }
            if (part.condition() != null) {
                if (part.condition().terminalCondition() != null) {
                    collectTerminalSyncPlan(part.condition().terminalCondition(), builder);
                }
            }
            if (part.KW_STORE() != null && part.KW_SCORE() != null
                    && part.scoreHolder() != null && part.scoreObjective() != null) {
                String holder = part.scoreHolder().getText();
                String objective = part.scoreObjective().getText();
                if (TargetSelector.isSelector(holder)) {
                    collectSelectorObjectives(builder, holder);
                }
                if ("*".equals(holder) && isNonDummyObjective(objective)) {
                    builder.allHolderObjectives.add(objective);
                }
            }
        }
        if (execute.finalCondition() != null) {
            collectTerminalSyncPlan(execute.finalCondition().terminalCondition(), builder);
        }
        return execute.command() == null
                || collectScoreboardSyncPlan(execute.command(), builder, true);
    }

    private void collectTerminalSyncPlan(McFunctionParser.TerminalConditionContext condition,
                                         SyncPlanBuilder builder) {
        if (condition == null) {
            return;
        }
        if (condition.KW_SCORE() != null) {
            List<McFunctionParser.ScoreHolderContext> holders = condition.scoreHolder();
            List<McFunctionParser.ScoreObjectiveContext> objectives = condition.scoreObjective();
            int pairs = Math.min(holders.size(), objectives.size());
            for (int i = 0; i < pairs; i++) {
                addScoreReadTarget(builder, holders.get(i).getText(), objectives.get(i).getText(), true);
            }
            return;
        }
        if (condition.KW_ENTITY() != null && condition.targetSelector() != null) {
            collectSelectorObjectives(builder, condition.targetSelector().getText());
            return;
        }
        if (condition.KW_PREDICATE() != null && predicateReadsScoreboard(condition)) {
            builder.allObjectives = true;
        }
    }

    private boolean predicateReadsScoreboard(McFunctionParser.TerminalConditionContext condition) {
        try {
            NbtTag predicate;
            if (condition.predicateId() != null) {
                predicate = resolvePredicate(condition.predicateId().getText());
            } else if (condition.snbt() != null) {
                predicate = SnbtParser.parse(condition.snbt().getText());
            } else {
                return false;
            }
            return predicate != null && PredicateEvaluator.usesScoreboard(predicate);
        } catch (RuntimeException exception) {
            // 无法确定的谓词按可能读取计分板处理，交给实际执行报告真正的解析错误。
            return true;
        }
    }

    private boolean collectScoreboardCommandSyncPlan(McFunctionParser.Com_scoreboardContext context,
                                                    SyncPlanBuilder builder) {
        if (context.KW_PLAYERS() == null) {
            return true;
        }
        List<String> args = new ArrayList<>();
        for (McFunctionParser.ScoreArgContext arg : context.scoreArg()) {
            String text = arg.getText();
            args.add(text);
            if (TargetSelector.isSelector(text)) {
                collectSelectorObjectives(builder, text);
            }
        }
        if (args.isEmpty()) {
            return true;
        }
        String action = args.getFirst();
        if (action.equals("operation")) {
            if (args.size() < 6) {
                return false;
            }
            String targetObjective = args.get(2);
            String sourceObjective = args.get(5);
            if (isNonDummyObjective(targetObjective)) {
                addScoreReadTarget(builder, args.get(1), targetObjective, false);
            }
            if (isNonDummyObjective(sourceObjective)) {
                addScoreReadTarget(builder, args.get(4), sourceObjective, false);
            }
            return true;
        }
        if (action.equals("get") || action.equals("add") || action.equals("remove")
                || action.equals("enable")) {
            if (args.size() < 3) {
                return false;
            }
            String objective = args.get(2);
            if (isNonDummyObjective(objective)) {
                addScoreReadTarget(builder, args.get(1), objective, false);
            }
            return true;
        }
        if (action.equals("set") || action.equals("reset")) {
            if (args.size() >= 3 && "*".equals(args.get(1))
                    && isNonDummyObjective(args.get(2))) {
                builder.allHolderObjectives.add(args.get(2));
            }
            return true;
        }
        return false;
    }

    private void addScoreReadTarget(SyncPlanBuilder builder, String holderRaw, String objective,
                                    boolean insideExecute) {
        if (!isNonDummyObjective(objective)) {
            return;
        }
        if ("*".equals(holderRaw)) {
            builder.allHolderObjectives.add(objective);
            return;
        }
        if (!TargetSelector.isSelector(holderRaw)) {
            builder.targets.add(new ScoreboardSyncPlan.Target(holderRaw, objective));
            return;
        }
        collectSelectorObjectives(builder, holderRaw);
        if (!insideExecute && holderRaw.equals("@s")) {
            String holder = currentExecutorHolderKey();
            if (holder != null && !holder.startsWith("@e[")) {
                builder.targets.add(new ScoreboardSyncPlan.Target(holder, objective));
                return;
            }
        }
        builder.allHolderObjectives.add(objective);
    }

    private void collectSelectorObjectives(SyncPlanBuilder builder, String selector) {
        if (!TargetSelector.isSelector(selector) || !TargetSelector.usesScoreboard(selector)) {
            return;
        }
        try {
            for (String objective : TargetSelector.parse(selector).scoreboardObjectives()) {
                if (isNonDummyObjective(objective)) {
                    builder.allHolderObjectives.add(objective);
                }
            }
        } catch (RuntimeException exception) {
            // 选择器语法错误交给命令本身报告；保守回退整表刷新。
            builder.allObjectives = true;
        }
    }

    private boolean isNonDummyObjective(String objective) {
        return context.scoreboard().hasObjective(objective)
                && !"dummy".equals(context.scoreboard().criteria(objective));
    }

    private static final class SyncPlanBuilder {
        final Set<ScoreboardSyncPlan.Target> targets = new LinkedHashSet<>();
        final Set<String> allHolderObjectives = new LinkedHashSet<>();
        boolean allObjectives;

        ScoreboardSyncPlan build() {
            return new ScoreboardSyncPlan(targets, allHolderObjectives, allObjectives);
        }
    }

    private void syncExternalStateBeforeCommand() {
        try {
            serverCommandMirror.syncAtCommandBoundary(context);
        } catch (IOException exception) {
            throw new CommandExecutionException(EditorLocalization.t(
                    "Failed to sync game state from Minecraft server: %s", messageOf(exception)));
        }
    }

    private static String messageOf(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isBlank() ? throwable.getClass().getSimpleName() : message;
    }

    private CommandResult executeCommand(McFunctionParser.CommandContext command, CommandCall call) {
        if (command.com_tag() != null) {
            String raw = command.com_tag().MESSAGE() == null
                    ? "" : command.com_tag().MESSAGE().getText().stripLeading();
            TagOperation operation = splitTagOperation(raw);
            if ("remove".equals(operation.action())) {
                String tagName = tagName(operation);
                String serverCommand = originalCommandText(call.command(), command);
                try {
                    Optional<List<String>> serverOutput = serverCommandMirror.execute(
                            mirroredServerCommand(serverCommand));
                    if (serverOutput.isPresent()) {
                        return executeServerTagRemove(operation, tagName, call);
                    }
                } catch (IOException exception) {
                    return CommandResult.failure(EditorLocalization.t(
                            "Failed to sync command to Minecraft server: %s", messageOf(exception)));
                }
            }
        }
        if (command.com_scoreboard() != null) {
            String objectiveName = scoreboardObjectiveRemoveName(command.com_scoreboard());
            if (objectiveName != null) {
                String serverCommand = originalCommandText(call.command(), command);
                try {
                    Optional<List<String>> serverOutput = serverCommandMirror.execute(
                            mirroredServerCommand(serverCommand));
                    if (serverOutput.isPresent()) {
                        return removeLocalScoreboardObjective(objectiveName);
                    }
                } catch (IOException exception) {
                    return CommandResult.failure(EditorLocalization.t(
                            "Failed to sync command to Minecraft server: %s", messageOf(exception)));
                }
            }
        }
        if (command.com_tellraw() != null) {
            // tellraw 没有需要回读的服务端结果；先按顺序发送完整命令，再用本地模拟结果输出格式化日志。
            String serverCommand = originalCommandText(call.command(), command);
            try {
                serverCommandMirror.mirror(mirroredServerCommand(serverCommand));
            } catch (IOException exception) {
                return CommandResult.failure(EditorLocalization.t(
                        "Failed to sync command to Minecraft server: %s", messageOf(exception)));
            }
            return executeTellraw(command.com_tellraw(), call);
        }
        if (command.com_kill() != null) {
            // 镜像命令要在移除本地实体之前生成，否则 kill @s 会丢失 as <执行者UUID> 上下文。
            String serverCommand = mirroredKillServerCommand(command.com_kill(), command, call);
            CommandResult result = executeKill(command.com_kill(), call);
            if (result.success() && result.error() == null) {
                try {
                    serverCommandMirror.mirror(serverCommand);
                } catch (IOException exception) {
                    return CommandResult.failure(EditorLocalization.t(
                            "Failed to sync command to Minecraft server: %s", messageOf(exception)));
                }
            }
            return result;
        }
        EffectOutcome effectOutcome;
        CommandResult result;
        if (command.com_effect() != null) {
            effectOutcome = executeEffect(command.com_effect(), call);
            result = effectOutcome.result();
        } else {
            effectOutcome = null;
            result = dispatchCommand(command, call);
        }
        if (result.success() && result.error() == null
                && !isCommandContainer(command) && command.com_summon() == null) {
            // summon 在本地已经通过 execute summon + data 命令在服务端生成并回读实体，不能再次发送原始命令。
            try {
                String serverCommand = originalCommandText(call.command(), command);
                serverCommandMirror.mirror(command.com_tp() != null
                        ? mirroredTeleportServerCommand(serverCommand)
                        : mirroredServerCommand(serverCommand));
            } catch (IOException exception) {
                return CommandResult.failure(EditorLocalization.t(
                        "Failed to sync command to Minecraft server: %s", messageOf(exception)));
            }
            if (effectOutcome != null) {
                refreshEffectEntitiesFromServer(effectOutcome.refreshTargets());
            }
        }
        return result;
    }

    /**
     * 为 execute ... run 中的叶子命令补回当前执行上下文：执行者 UUID、at 提供的坐标实体 UUID、
     * 非主世界执行维度，以及在 at 之后由 positioned 覆盖时的最终绝对坐标。顶层普通命令与不在
     * execute 上下文中的函数命令保持原样发送。
     */
    private String mirroredServerCommand(String command) {
        if (executeContextDepth <= 0) {
            return command;
        }
        List<NbtCompound> entities = context.entities();
        StringBuilder prefix = new StringBuilder("execute");
        String executor = entityTarget(source.executorIndex(), entities);
        if (executor != null) {
            prefix.append(" as ").append(executor);
        }
        String atTarget = entityTarget(executeAtEntityIndex, entities);
        if (atTarget != null) {
            prefix.append(" at ").append(atTarget);
        }
        String dimension = ReferencedBlock.normalizeDimension(source.dimension());
        if (!ReferencedBlock.DEFAULT_DIMENSION.equals(dimension)) {
            prefix.append(" in ").append(dimension);
        }
        boolean positioned = executePositionOverridden
                || (executeAtEntityIndex >= 0 && atTarget == null);
        if (positioned) {
            prefix.append(" positioned ").append(coordinateText(source.x()))
                    .append(' ').append(coordinateText(source.y()))
                    .append(' ').append(coordinateText(source.z()));
        }
        if (prefix.length() == "execute".length()) {
            return command;
        }
        return prefix.append(" run ").append(command).toString();
    }

    /** 返回可作为单个实体目标写入服务端命令的 UUID；实体不存在或缺少 UUID 时返回 null。 */
    private static String entityTarget(int index, List<NbtCompound> entities) {
        if (index < 0 || index >= entities.size()) {
            return null;
        }
        UUID uuid = entityUuid(entities.get(index));
        return uuid == null ? null : uuid.toString();
    }

    /** 当前上下文中指定下标的实体 UUID 文本；越界或缺少 UUID 时返回 null。 */
    private String entityUuidTextAt(int index) {
        List<NbtCompound> entities = context.entityData();
        if (index < 0 || index >= entities.size()) {
            return null;
        }
        UUID uuid = entityUuid(entities.get(index));
        return uuid == null ? null : uuid.toString();
    }

    /** 用 UUID 重新定位已计划分支的执行者；实体已被 kill 等移除时变为无执行者。 */
    private TargetSelector.Source rebindSource(TargetSelector.Source planned, String executorUuid) {
        if (planned.executorIndex() < 0 || executorUuid == null) {
            return planned;
        }
        UUID uuid = parseUuid(executorUuid);
        int index = uuid == null ? -1 : findEntityIndexByUuid(context.entityData(), uuid);
        return planned.withExecutor(index);
    }

    /** 用 UUID 重新定位已计划分支的 at 坐标实体；实体已被移除时返回 -1。 */
    private int rebindEntityIndex(String uuidText, int fallback) {
        if (uuidText == null) {
            return fallback;
        }
        UUID uuid = parseUuid(uuidText);
        if (uuid == null) {
            return fallback;
        }
        int index = findEntityIndexByUuid(context.entityData(), uuid);
        return index < 0 ? -1 : index;
    }

    static String coordinateText(double value) {
        if (!Double.isFinite(value)) {
            return Double.toString(value);
        }
        return macroDecimalText(BigDecimal.valueOf(value));
    }

    /** execute/function/return 只调度或包装内层命令；内层真正执行到的命令由 executeCommand 各自镜像。 */
    private static boolean isCommandContainer(McFunctionParser.CommandContext command) {
        return command.com_execute() != null || command.com_function() != null || command.com_return() != null;
    }

    private CommandResult dispatchCommand(McFunctionParser.CommandContext command, CommandCall call) {
        if (command.com_tp() != null) {
            return executeTeleport(command.com_tp(), call);
        }
        if (command.com_summon() != null) {
            return executeSummon(command.com_summon());
        }
        if (command.com_say() != null) {
            return executeSay(command.com_say(), call);
        }
        if (command.com_tellraw() != null) {
            return executeTellraw(command.com_tellraw(), call);
        }
        if (command.com_title() != null) {
            return executeTitle(command.com_title(), call);
        }
        if (command.com_gamerule() != null) {
            return executeGamerule(command.com_gamerule(), call);
        }
        if (command.com_tag() != null) {
            return executeTag(command.com_tag(), call);
        }
        if (command.com_team() != null) {
            return executeTeam(command.com_team(), call);
        }
        if (command.com_effect() != null) {
            return executeEffect(command.com_effect(), call).result();
        }
        if (command.com_kill() != null) {
            return executeKill(command.com_kill(), call);
        }
        if (command.com_data() != null) {
            return executeData(command.com_data(), call);
        }
        if (command.com_function() != null) {
            return executeFunction(command.com_function(), call);
        }
        if (command.com_execute() != null) {
            return executeExecute(command.com_execute(), call);
        }
        if (command.com_return() != null) {
            return executeReturn(command.com_return(), call);
        }
        if (command.com_random() != null) {
            return executeRandom(command.com_random());
        }
        if (command.com_compute() != null) {
            return executeCompute(command.com_compute());
        }
        if (command.com_scoreboard() != null) {
            return executeScoreboard(command.com_scoreboard(), call);
        }
        throw new CommandExecutionException("不支持的命令：" + command.getText());
    }

    /** 包含 function 命令本身、execute if/unless function，或嵌套在 execute/return run 链里的 function。 */
    static boolean invokesFunction(McFunctionParser.CommandContext command) {
        if (command.com_function() != null) {
            return true;
        }
        if (command.com_execute() != null) {
            McFunctionParser.Com_executeContext execute = command.com_execute();
            for (McFunctionParser.ExecPartContext part : execute.execPart()) {
                if (part.condition() != null && part.condition().KW_FUNCTION() != null) {
                    return true;
                }
            }
            return execute.command() != null && invokesFunction(execute.command());
        }
        if (command.com_return() != null && command.com_return().KW_RUN() != null) {
            return invokesFunction(command.com_return().command());
        }
        return false;
    }

    /**
     * return run <command> / return <int> / return fail：立即结束当前函数。
     * 函数成败标志和返回值等于这条 return 自身的 success/result 输出。
     */
    private CommandResult executeReturn(McFunctionParser.Com_returnContext ret, CommandCall call) {
        CommandResult result;
        if (ret.KW_FAIL() != null) {
            // return fail 是明确的命令失败，但不是语法/执行错误，不应输出 [错误]。
            result = CommandResult.failed();
        } else if (ret.NUMBER() != null) {
            try {
                result = CommandResult.success(Integer.parseInt(ret.NUMBER().getText()));
            } catch (NumberFormatException exception) {
                throw new CommandExecutionException("return 的数值无效：" + ret.NUMBER().getText());
            }
        } else {
            boolean previousStopMode = stopFunctionSequenceAtFirstResult;
            stopFunctionSequenceAtFirstResult = true;
            try {
                result = executeCommand(ret.command(), call);
            } catch (TargetSelectionWarning warning) {
                // 选择器没有匹配属于失败 0 而不是错误；return run 仍须立即结束当前函数。
                result = CommandResult.failed();
            } catch (CommandExecutionException | IncorrectOperationException
                     | DataDoesNotExistException | IllegalArgumentException exception) {
                // 内层命令抛出失败也必须由 return 结束当前函数，不能退回普通命令错误后继续下行。
                result = CommandResult.failure(messageOf(exception));
            } finally {
                stopFunctionSequenceAtFirstResult = previousStopMode;
            }
            if (!result.hasResult()) {
                // return run 一个没有返回值的 Void 函数：return run 自身执行失败，输出 0。
                result = CommandResult.failed();
            }
        }
        throw new ReturnSignal(result);
    }

    /**
     * random value|roll <int_range> [<sequence>]：使用世界默认随机源或指定随机序列抽取整数。
     * value 与 roll 的数值/结果相同，区别仅在于聊天栏提示的接收者；本模拟器不模拟玩家提示接收者。
     */
    private CommandResult executeRandom(McFunctionParser.Com_randomContext randomContext) {
        if (randomContext.KW_RESET() != null) {
            return executeRandomReset(randomContext);
        }
        RandomRange range = parseRandomRange(randomContext.randomRange());
        if (range == null) {
            // range 格式合法但可能值个数不在 2..2147483646：执行失败，输出 success=0、result=0。
            return CommandResult.failed();
        }
        Random rng;
        if (randomContext.resourceLocation() != null) {
            String id = randomContext.resourceLocation().getText();
            RandomSequence sequence = randomSequences.get(id);
            if (sequence == null) {
                sequence = new RandomSequence(id, randomDefaultSeed, randomDefaultIncludeWorldSeed,
                        randomDefaultIncludeSequenceId);
                randomSequences.put(id, sequence);
            }
            rng = sequence.random;
        } else {
            rng = worldRandom;
        }
        int value = sampleRandom(rng, range.min(), range.count());
        return CommandResult.success(value);
    }

    /** 对 2..2^32 个可能值做无偏均匀抽样；较大范围用 32 位拒绝采样避免 int bound 溢出。 */
    private static int sampleRandom(Random rng, int min, long count) {
        if (count <= Integer.MAX_VALUE) {
            return (int) (min + (long) rng.nextInt((int) count));
        }
        long limit = (1L << 32) - ((1L << 32) % count);
        long sample;
        do {
            sample = rng.nextLong() & 0xFFFFFFFFL;
        } while (sample >= limit);
        return (int) ((long) min + sample % count);
    }

    private CommandResult executeRandomReset(McFunctionParser.Com_randomContext randomContext) {
        McFunctionParser.RandomResetOptionsContext options = randomContext.randomResetOptions();
        long seed = randomDefaultSeed;
        boolean includeWorldSeed = randomDefaultIncludeWorldSeed;
        boolean includeSequenceId = randomDefaultIncludeSequenceId;
        if (options != null) {
            seed = parseRandomSeed(options.NUMBER().getText());
            List<Boolean> flags = new ArrayList<>();
            for (int i = 0; i < options.getChildCount(); i++) {
                String token = options.getChild(i).getText();
                if (token.equals("true")) {
                    flags.add(true);
                } else if (token.equals("false")) {
                    flags.add(false);
                }
            }
            if (!flags.isEmpty()) {
                includeWorldSeed = flags.get(0);
            }
            if (flags.size() > 1) {
                includeSequenceId = flags.get(1);
            }
        }

        McFunctionParser.ResetTargetContext target = randomContext.resetTarget();
        if (target.STAR() != null) {
            int resetCount = randomSequences.size();
            randomSequences.clear();
            if (options != null) {
                // reset * 带参数时同时更新 random_sequences.dat 的默认生成参数，供以后现场创建序列使用。
                randomDefaultSeed = seed;
                randomDefaultIncludeWorldSeed = includeWorldSeed;
                randomDefaultIncludeSequenceId = includeSequenceId;
            }
            return CommandResult.success(resetCount);
        }
        String id = target.resourceLocation().getText();
        randomSequences.put(id, new RandomSequence(id, seed, includeWorldSeed, includeSequenceId));
        return CommandResult.success(1);
    }

    /** 解析 int_range；返回 null 表示可能值少于 2 个（如单值或 min>max），属于命令执行失败。 */
    private static RandomRange parseRandomRange(McFunctionParser.RandomRangeContext rangeContext) {
        int[] bounds = parseIntRangeBounds(rangeContext, "random");
        long count = (long) bounds[1] - bounds[0] + 1;
        if (count < 2) {
            return null;
        }
        return new RandomRange(bounds[0], bounds[1], count);
    }

    /** 解析给定 int_range 的上下界；不拒绝单值或反向范围，由调用方按各自语义处理。 */
    private static int[] parseIntRangeBounds(McFunctionParser.RandomRangeContext rangeContext,
                                             String subject) {
        String text = rangeContext.getText();
        int min;
        int max;
        if (rangeContext.INT_RANGE() == null) {
            min = parseIntRangeBound(text, text, subject);
            max = min;
        } else if (text.equals("..")) {
            min = Integer.MIN_VALUE;
            max = Integer.MAX_VALUE;
        } else if (text.startsWith("..")) {
            min = Integer.MIN_VALUE;
            max = parseIntRangeBound(text.substring(2), text, subject);
        } else if (text.endsWith("..")) {
            min = parseIntRangeBound(text.substring(0, text.length() - 2), text, subject);
            max = Integer.MAX_VALUE;
        } else {
            int separator = text.indexOf("..");
            min = parseIntRangeBound(text.substring(0, separator), text, subject);
            max = parseIntRangeBound(text.substring(separator + 2), text, subject);
        }
        return new int[]{min, max};
    }

    private static int parseIntRangeBound(String bound, String fullRange, String subject) {
        if (!bound.matches("[+-]?[0-9]+")) {
            throw new CommandExecutionException(subject + " 的 <range> 必须是 32 位整数范围：" + fullRange);
        }
        try {
            return Integer.parseInt(bound);
        } catch (NumberFormatException exception) {
            throw new CommandExecutionException(subject + " 的 <range> 超出 32 位整数范围：" + fullRange);
        }
    }

    /** execute if/unless score matches 的范围；与 random 不同，单值有效且 min>max 是错误。 */
    static int[] parseScoreConditionRange(McFunctionParser.RandomRangeContext rangeContext) {
        int[] bounds = parseIntRangeBounds(rangeContext, "execute score");
        if (bounds[0] > bounds[1]) {
            throw new CommandExecutionException(
                    "execute score 的 <range> 最小值不能大于最大值：" + rangeContext.getText());
        }
        return bounds;
    }

    private static long parseRandomSeed(String text) {
        if (!text.matches("[+-]?[0-9]+")) {
            throw new CommandExecutionException("random reset 的 <seed> 必须是 32 位整数：" + text);
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException exception) {
            throw new CommandExecutionException("random reset 的 <seed> 超出 32 位整数范围：" + text);
        }
    }

    private record RandomRange(int min, int max, long count) {
    }

    private static final class RandomSequence {
        private final Random random;

        private RandomSequence(String id, long seed, boolean includeWorldSeed, boolean includeSequenceId) {
            this.random = new Random(deriveSequenceSeed(id, seed, includeWorldSeed, includeSequenceId));
        }
    }

    private static long deriveSequenceSeed(String id, long seed, boolean includeWorldSeed,
                                           boolean includeSequenceId) {
        long value = mix64(seed ^ 0x9E3779B97F4A7C15L);
        if (includeSequenceId) {
            long idHash = 0xCBF29CE484222325L;
            for (int i = 0; i < id.length(); i++) {
                idHash ^= id.charAt(i);
                idHash *= 0x100000001B3L;
            }
            value = mix64(value ^ idHash);
        }
        if (includeWorldSeed) {
            value = mix64(value ^ SIMULATED_WORLD_SEED);
        }
        return mix64(value);
    }

    private static long mix64(long value) {
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        return value ^ (value >>> 31);
    }

    /** 只用于在同一函数内提前返回；被调函数自己的 executeParsed 会捕获它并返回普通 CommandResult。 */
    private static final class ReturnSignal extends RuntimeException {
        private final CommandResult result;

        private ReturnSignal(CommandResult result) {
            super(null, null, false, false);
            this.result = result;
        }
    }

    /** 目标选择器没有匹配实体：属于警告而不是命令错误，已通过 listener.onWarning 报告。 */
    private static final class TargetSelectionWarning extends RuntimeException {
        private TargetSelectionWarning() {
            super(null, null, false, false);
        }
    }

    /** 函数文件无法加载或含有无法解析的命令，因此整个函数都不会被识别和执行。 */
    private static final class FunctionRecognitionException extends CommandExecutionException {
        private final SourceLocation location;

        private FunctionRecognitionException(String message, SourceLocation location) {
            super(message);
            this.location = location;
        }

        private SourceLocation location() {
            return location;
        }
    }

    private CommandResult executeSay(McFunctionParser.Com_sayContext say, CommandCall call) {
        String message = say.MESSAGE() == null ? "" : say.MESSAGE().getText().stripLeading();
        // Java 版 /say 使用 [%sender] %content；没有执行者模型时按约定使用 Unknow。
        // § 格式码由客户端处理，而 JSON 文本组件不会被 /say 解析，按普通文本显示。
        listener.onFormattedSay(timestamped(FormattedText.fromLegacy("[Unknow] " + message)), call.location());
        return CommandResult.success(1);
    }

    /** 解析并求值当前来源下的目标选择器。 */
    private List<TargetSelector.Target> selectTargets(String raw, CommandCall call) {
        return TargetSelector.select(raw, context.entityData(), source,
                this::resolveEntityTypeTag, context.scoreboard(), context.teams());
    }

    /** 从数据包 tags/entity_type 读取实体类型标签并展开嵌套标签，结果按实体类型 ID 去重。 */
    public List<String> resolveEntityTypeTag(String rawId) {
        return resolveTypeTag(rawId, List.of("entity_type", "entity_types"),
                entityTypeTagCache, "实体类型", new LinkedHashSet<>());
    }

    /** 从数据包 tags/block 读取方块标签并展开嵌套标签，结果按方块 ID 去重。 */
    public List<String> resolveBlockTag(String rawId) {
        return resolveTypeTag(rawId, List.of("block", "blocks"), blockTagCache, "方块",
                new LinkedHashSet<>());
    }

    /** 从数据包 tags/item 与内置原版物品标签读取物品标签并展开嵌套标签。 */
    public List<String> resolveItemTag(String rawId) {
        return resolveTypeTag(rawId, List.of("item", "items"), itemTagCache, "物品",
                new LinkedHashSet<>());
    }

    private List<String> resolveTypeTag(String rawId, List<String> kinds,
                                        Map<String, List<String>> cache, String label,
                                        Set<String> visiting) {
        String id = rawId.contains(":") ? rawId : "minecraft:" + rawId;
        List<String> cached = cache.get(id);
        if (cached != null) return cached;
        if (!visiting.add(id)) {
            throw new CommandExecutionException(label + "标签循环引用：#" + id);
        }
        try {
            int separator = id.indexOf(':');
            String namespace = id.substring(0, separator);
            String pathName = id.substring(separator + 1);
            Path packRoot = repository.packRoot();
            List<Path> candidates = new ArrayList<>();
            for (String dataRoot : List.of("data", "")) {
                for (String kind : kinds) {
                    Path base = dataRoot.isEmpty() ? packRoot : packRoot.resolve(dataRoot);
                    candidates.add(base.resolve(namespace).resolve("tags").resolve(kind)
                            .resolve(pathName + ".json"));
                }
            }
            Path file = null;
            for (Path candidate : candidates) {
                Path normalized = candidate.normalize();
                if (normalized.startsWith(packRoot) && Files.isRegularFile(normalized)) {
                    file = normalized;
                    break;
                }
            }
            TypeTagDefinition packTag = file == null
                    ? null : readTypeTagFile(file, id, label);
            TypeTagDefinition vanillaTag = kinds.contains("entity_type")
                    ? readBundledEntityTypeTag(namespace, pathName, id, label)
                    : kinds.contains("item")
                    ? readBundledItemTag(namespace, pathName, id, label) : null;
            if (packTag == null && vanillaTag == null) {
                throw new CommandExecutionException("找不到" + label + "标签：#" + id);
            }
            List<TypeTagEntry> entries = new ArrayList<>();
            // 原版标签默认与数据包中同 ID 的标签合并；数据包设置 replace:true 时才整体替换。
            if (vanillaTag != null && (packTag == null || !packTag.replace())) {
                entries.addAll(vanillaTag.entries());
            }
            if (packTag != null) {
                entries.addAll(packTag.entries());
            }
            LinkedHashSet<String> result = new LinkedHashSet<>();
            for (TypeTagEntry entry : entries) {
                try {
                    if (entry.id().startsWith("#")) {
                        result.addAll(resolveTypeTag(entry.id().substring(1), kinds, cache, label,
                                visiting));
                    } else {
                        result.add(entry.id().contains(":")
                                ? entry.id() : "minecraft:" + entry.id());
                    }
                } catch (CommandExecutionException exception) {
                    if (entry.required()) throw exception;
                }
            }
            List<String> resolved = List.copyOf(result);
            cache.put(id, resolved);
            return resolved;
        } finally {
            visiting.remove(id);
        }
    }

    private TypeTagDefinition readTypeTagFile(Path file, String id, String label) {
        NbtTag parsed;
        try {
            String text = Files.readString(file, java.nio.charset.StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) text = text.substring(1);
            parsed = SnbtParser.parse(text);
        } catch (IOException | RuntimeException exception) {
            throw new CommandExecutionException("读取" + label + "标签 #" + id + " 失败："
                    + messageOf(exception));
        }
        return parseTypeTagDefinition(parsed, id, label);
    }

    private TypeTagDefinition readBundledEntityTypeTag(String namespace, String pathName,
                                                       String id, String label) {
        try {
            Optional<String> text = VanillaTags.loadEntityType(namespace, pathName);
            if (text.isEmpty()) return null;
            return parseTypeTagDefinition(SnbtParser.parse(text.get()), id, label);
        } catch (IOException | RuntimeException exception) {
            throw new CommandExecutionException("读取内置原版" + label + "标签 #" + id + " 失败："
                    + messageOf(exception));
        }
    }

    private TypeTagDefinition readBundledItemTag(String namespace, String pathName,
                                                 String id, String label) {
        try {
            Optional<String> text = VanillaTags.loadItem(namespace, pathName);
            if (text.isEmpty()) return null;
            return parseTypeTagDefinition(SnbtParser.parse(text.get()), id, label);
        } catch (IOException | RuntimeException exception) {
            throw new CommandExecutionException("读取内置原版" + label + "标签 #" + id + " 失败："
                    + messageOf(exception));
        }
    }

    private TypeTagDefinition parseTypeTagDefinition(NbtTag parsed, String id, String label) {
        if (!(parsed instanceof NbtCompound compound)
                || !(compound.get("values") instanceof NbtList values)) {
            throw new CommandExecutionException(label + "标签 #" + id
                    + " 必须是含 values 列表的 JSON 对象");
        }
        boolean replace = false;
        NbtTag replaceTag = compound.get("replace");
        if (replaceTag != null) {
            if (!(replaceTag instanceof NbtScalar scalar) || scalar instanceof NbtString) {
                throw new CommandExecutionException(label + "标签 #" + id + " 的 replace 必须是布尔值");
            }
            replace = scalar.asLong() != 0;
        }
        List<TypeTagEntry> entries = new ArrayList<>();
        for (int i = 0; i < values.size(); i++) {
            NbtTag value = values.get(i);
            String entryId;
            boolean required = true;
            if (value instanceof NbtString string) {
                entryId = string.value();
            } else if (value instanceof NbtCompound object
                    && object.get("id") instanceof NbtString idText) {
                entryId = idText.value();
                if (object.get("required") instanceof NbtScalar scalar
                        && !(scalar instanceof NbtString)) {
                    required = scalar.asLong() != 0;
                }
            } else {
                throw new CommandExecutionException(label + "标签 #" + id + " 的 values 元素无效");
            }
            entries.add(new TypeTagEntry(entryId, required));
        }
        return new TypeTagDefinition(List.copyOf(entries), replace);
    }

    private List<TargetSelector.Target> requireTargets(String raw, CommandCall call) {
        List<TargetSelector.Target> selected = selectTargets(raw, call);
        if (selected.isEmpty()) {
            String message = "没有找到匹配目标选择器的实体：" + raw;
            listener.onWarning(message, call.location());
            throw new TargetSelectionWarning();
        }
        return selected;
    }

    /** 顶层命令默认执行者：实体列表中的第一个玩家；没有玩家时为世界原点、无执行实体。 */
    private static TargetSelector.Source defaultSource(List<NbtCompound> entities) {
        for (int i = 0; i < entities.size(); i++) {
            NbtCompound entity = entities.get(i);
            if (entity.get("id") instanceof NbtString id
                    && (id.value().equals("minecraft:player") || id.value().equals("player"))) {
                double[] position = TargetSelector.position(entity);
                double[] rotation = TargetSelector.rotation(entity);
                return new TargetSelector.Source(position[0], position[1], position[2], i,
                        rotation[0], rotation[1]);
            }
        }
        return TargetSelector.Source.ORIGIN;
    }

    /** tellraw：先用目标选择器解析接收者，再把文本组件提取为纯文本输出。 */
    private CommandResult executeTellraw(McFunctionParser.Com_tellrawContext tellraw, CommandCall call) {
        String raw = tellraw.MESSAGE() == null ? "" : tellraw.MESSAGE().getText().stripLeading();
        if (raw.isBlank()) {
            throw new CommandExecutionException("tellraw 需要目标选择器和 JSON 文本组件");
        }
        int index = 0;
        String targets;
        if (raw.charAt(0) == '"') {
            int end = 1;
            while (end < raw.length()) {
                char current = raw.charAt(end);
                if (current == '\\') {
                    end += 2;
                } else if (current == '"') {
                    end++;
                    break;
                } else {
                    end++;
                }
            }
            if (end > raw.length() || raw.charAt(end - 1) != '"') {
                throw new CommandExecutionException("tellraw 的目标选择器缺少结束引号");
            }
            targets = raw.substring(1, end - 1);
            index = end;
        } else {
            index = targetTokenEnd(raw);
            targets = raw.substring(0, index);
        }
        while (index < raw.length() && Character.isWhitespace(raw.charAt(index))) {
            index++;
        }
        String json = raw.substring(index).strip();
        if (targets.isEmpty() || json.isEmpty()) {
            throw new CommandExecutionException("tellraw 需要目标选择器和 JSON 文本组件");
        }
        NbtTag component;
        try {
            component = SnbtParser.parse(json);
        } catch (IllegalArgumentException exception) {
            throw new CommandExecutionException("tellraw 的 JSON 文本组件无效：" + messageOf(exception));
        }
        int targetCount = 1;
        if (TargetSelector.isSelector(targets)) {
            targetCount = requireTargets(targets, call).size();
        }
        FormattedText simulated = TextComponentEvaluator.evaluate(
                component, context.storage(), context.scoreboard());
        listener.onFormattedTellraw(targets,
                simulated.withTimestamp(context.clock().current(), SimulationOutputLevel.INFO),
                call.location());
        return CommandResult.success(targetCount);
    }

    /** /title <targets> title|subtitle|actionbar <component> | times <in> <stay> <out> | clear | reset */
    private CommandResult executeTitle(McFunctionParser.Com_titleContext title, CommandCall call) {
        String raw = title.MESSAGE() == null ? "" : title.MESSAGE().getText().stripLeading();
        if (raw.isBlank()) throw new CommandExecutionException("title 需要目标选择器、类型和参数");
        int index = 0;
        String targets;
        if (raw.charAt(0) == '"' || raw.charAt(0) == '\'') {
            char quote = raw.charAt(0);
            index = 1;
            StringBuilder builder = new StringBuilder();
            boolean closed = false;
            while (index < raw.length()) {
                char c = raw.charAt(index++);
                if (c == '\\' && index < raw.length()) {
                    builder.append(raw.charAt(index++));
                } else if (c == quote) {
                    closed = true;
                    break;
                } else {
                    builder.append(c);
                }
            }
            if (!closed) throw new CommandExecutionException("title 的目标选择器缺少结束引号");
            targets = builder.toString();
        } else {
            int start = index;
            index = targetTokenEnd(raw);
            targets = raw.substring(start, index);
        }
        while (index < raw.length() && Character.isWhitespace(raw.charAt(index))) index++;
        int actionStart = index;
        while (index < raw.length() && !Character.isWhitespace(raw.charAt(index))) index++;
        String action = raw.substring(actionStart, index);
        String rest = raw.substring(index).strip();
        if (targets.isEmpty() || action.isEmpty()) {
            throw new CommandExecutionException("title 需要目标选择器和类型");
        }
        int targetCount = 1;
        if (TargetSelector.isSelector(targets)) {
            targetCount = requireTargets(targets, call).size();
        }
        int[] times = titleTimes.getOrDefault(targets, DEFAULT_TITLE_TIMES);
        switch (action) {
            case "title", "subtitle", "actionbar" -> {
                if (rest.isEmpty()) throw new CommandExecutionException("title 的 " + action + " 类型需要文本组件");
                FormattedText text = parseTitleComponent(rest);
                long total = (long) times[0] + times[1] + times[2];
                String metadata = "发送标题（类型=" + action + "，目标=" + targets
                        + "，淡入=" + times[0] + "，停留=" + times[1] + "，淡出=" + times[2]
                        + "，持续时间=" + total + " tick）";
                listener.onFormattedEvent(titleEventLine(metadata, text), call.location());
                return CommandResult.success(targetCount);
            }
            case "times" -> {
                String[] parts = rest.split("\\s+");
                if (parts.length != 3) {
                    throw new CommandExecutionException("title times 需要 fadeIn、stay、fadeOut 三个整数");
                }
                int[] updated = new int[3];
                try {
                    for (int i = 0; i < 3; i++) {
                        updated[i] = Integer.parseInt(parts[i]);
                        if (updated[i] < 0) throw new NumberFormatException("negative");
                    }
                } catch (NumberFormatException exception) {
                    throw new CommandExecutionException("title times 的参数必须是非负整数");
                }
                titleTimes.put(targets, updated);
                long total = (long) updated[0] + updated[1] + updated[2];
                String metadata = "设置标题时间（目标=" + targets + "，淡入=" + updated[0]
                        + "，停留=" + updated[1] + "，淡出=" + updated[2]
                        + "，持续时间=" + total + " tick）";
                listener.onFormattedEvent(titleEventLine(metadata, null), call.location());
                return CommandResult.success(targetCount);
            }
            case "clear" -> {
                if (!rest.isEmpty()) throw new CommandExecutionException("title clear 不接受额外参数");
                listener.onFormattedEvent(titleEventLine("清除标题（目标=" + targets + "）", null), call.location());
                return CommandResult.success(targetCount);
            }
            case "reset" -> {
                if (!rest.isEmpty()) throw new CommandExecutionException("title reset 不接受额外参数");
                titleTimes.remove(targets);
                listener.onFormattedEvent(titleEventLine("重置标题与时间（目标=" + targets + "）", null), call.location());
                return CommandResult.success(targetCount);
            }
            default -> throw new CommandExecutionException("不支持的 title 类型：" + action);
        }
    }

    private FormattedText parseTitleComponent(String rest) {
        try {
            NbtTag component = SnbtParser.parse(rest);
            return TextComponentEvaluator.evaluate(component, context.storage(), context.scoreboard());
        } catch (RuntimeException exception) {
            if (rest.startsWith("{") || rest.startsWith("[") || rest.startsWith("\"") || rest.startsWith("'")) {
                throw new CommandExecutionException("title 的文本组件无效：" + messageOf(exception));
            }
            return FormattedText.fromLegacy(rest);
        }
    }

    /** Java 版 /tag <targets> add|remove|list [<name>]，直接修改当前上下文中实体的 Tags 列表。 */
    private CommandResult executeTag(McFunctionParser.Com_tagContext tag, CommandCall call) {
        String raw = tag.MESSAGE() == null ? "" : tag.MESSAGE().getText().stripLeading();
        TagOperation operation = splitTagOperation(raw);
        List<TargetSelector.Target> targets = requireTargets(operation.targets(), call);
        String action = operation.action();
        if (action.equals("list")) {
            if (!operation.rest().isEmpty()) throw new CommandExecutionException("tag list 不接受额外参数");
            int total = 0;
            for (TargetSelector.Target target : targets) {
                List<String> tags = tagStrings(target.entity());
                if (tags.isEmpty()) continue;
                total += tags.size();
                String label = entityTagLabel(target);
                listener.onFormattedSay(timestamped(FormattedText.fromLegacy(
                        label + " has the following tags: " + String.join(", ", tags))), call.location());
            }
            return total > 0 ? CommandResult.success(total) : CommandResult.failed();
        }
        if (!action.equals("add") && !action.equals("remove")) {
            throw new CommandExecutionException("不支持的 tag 子命令：" + action);
        }
        String tagName = tagName(operation);
        int changed = 0;
        for (TargetSelector.Target target : targets) {
            NbtCompound entity = target.entity();
            NbtTag existing = entity.get("Tags");
            if (existing != null && !(existing instanceof NbtList)) {
                throw new CommandExecutionException("实体 Tags 必须是字符串列表");
            }
            NbtList tags = existing instanceof NbtList list ? list : null;
            if (action.equals("add")) {
                if (tags == null) {
                    tags = new NbtList();
                    entity.put("Tags", tags);
                }
                if (tags.size() >= 1024) continue;
                boolean present = false;
                for (int i = 0; i < tags.size(); i++) {
                    if (tags.get(i) instanceof NbtString value && value.value().equals(tagName)) {
                        present = true;
                        break;
                    }
                }
                if (present) continue;
                tags.addLast(new NbtString(tagName));
                changed++;
            } else if (tags != null) {
                int found = -1;
                for (int i = 0; i < tags.size(); i++) {
                    if (tags.get(i) instanceof NbtString value && value.value().equals(tagName)) {
                        found = i;
                        break;
                    }
                }
                if (found >= 0) {
                    tags.remove(found);
                    changed++;
                    if (tags.isEmpty()) entity.remove("Tags");
                }
            }
        }
        return changed > 0 ? CommandResult.success(changed) : CommandResult.failed();
    }

    /** Java 版 /team add|remove|empty|modify|join|leave|list。 */
    private CommandResult executeTeam(McFunctionParser.Com_teamContext teamContext, CommandCall call) {
        String raw = teamContext.MESSAGE() == null ? "" : teamContext.MESSAGE().getText().stripLeading();
        TeamArgs args = new TeamArgs(raw);
        String action = args.nextWord();
        if (action.isEmpty()) {
            throw new CommandExecutionException(
                    "team 需要子命令：add、remove、empty、modify、join、leave 或 list");
        }
        return switch (action) {
            case "add" -> {
                String teamName = args.nextWord();
                requireTeamName(teamName, "team add");
                String displayName = args.rest();
                if (displayName.isEmpty()) {
                    displayName = teamName;
                } else {
                    validateTeamComponent(displayName, "team add 的显示名");
                }
                if (!context.teams().addTeam(teamName, displayName)) {
                    throw new CommandExecutionException("团队 " + teamName + " 已存在");
                }
                yield CommandResult.success(context.teams().size());
            }
            case "remove" -> {
                String teamName = args.nextWord();
                requireTeamName(teamName, "team remove");
                requireNoTeamExtraArguments(args, "team remove");
                requireTeam(teamName);
                context.teams().remove(teamName);
                yield CommandResult.success(context.teams().size());
            }
            case "empty" -> {
                String teamName = args.nextWord();
                requireTeamName(teamName, "team empty");
                requireNoTeamExtraArguments(args, "team empty");
                requireTeam(teamName);
                yield CommandResult.success(context.teams().empty(teamName));
            }
            case "modify" -> {
                String teamName = args.nextWord();
                requireTeamName(teamName, "team modify");
                String option = args.nextWord();
                String value = args.rest();
                if (option.isEmpty() || value.isEmpty()) {
                    throw new CommandExecutionException(
                            "team modify 需要 <team> <option> <value>");
                }
                Team team = requireTeam(teamName);
                modifyTeam(team, option, value);
                yield CommandResult.success(0);
            }
            case "join" -> {
                String teamName = args.nextWord();
                requireTeamName(teamName, "team join");
                Team team = requireTeam(teamName);
                String membersRaw = args.rest();
                List<String> holders;
                if (membersRaw.isEmpty()) {
                    String executor = currentExecutorHolderKey();
                    if (executor == null) {
                        throw new CommandExecutionException(
                                "team join 需要成员，或命令来源必须有执行实体");
                    }
                    holders = List.of(executor);
                } else {
                    holders = resolveScoreHolders(membersRaw, call);
                }
                yield CommandResult.success(context.teams().join(team.name(), holders));
            }
            case "leave" -> {
                String membersRaw = args.rest();
                if (membersRaw.isEmpty()) {
                    throw new CommandExecutionException("team leave 需要要离开的成员");
                }
                List<String> holders = resolveScoreHolders(membersRaw, call);
                yield CommandResult.success(context.teams().leave(holders));
            }
            case "list" -> {
                String teamName = args.nextWord();
                if (teamName.isEmpty()) {
                    listener.onData("teams",
                            new NbtString(String.join(", ", context.teams().names())),
                            call.location());
                    yield CommandResult.success(context.teams().size());
                }
                requireTeamName(teamName, "team list");
                requireNoTeamExtraArguments(args, "team list");
                Team team = requireTeam(teamName);
                listener.onData("team " + team.name(),
                        new NbtString(String.join(", ", team.members())),
                        call.location());
                yield CommandResult.success(team.memberCount());
            }
            default -> throw new CommandExecutionException("不支持的 team 子命令：" + action);
        };
    }

    private Team requireTeam(String teamName) {
        Team team = context.teams().find(teamName);
        if (team == null) {
            throw new CommandExecutionException("团队 " + teamName + " 不存在");
        }
        return team;
    }

    private static void requireTeamName(String teamName, String command) {
        if (!Team.isValidName(teamName)) {
            throw new CommandExecutionException(
                    command + " 的团队名称只能包含 -、+、.、_、A-Z、a-z、0-9：" + teamName);
        }
    }

    private static void requireNoTeamExtraArguments(TeamArgs args, String command) {
        if (!args.rest().isEmpty()) {
            throw new CommandExecutionException(command + " 不接受额外参数");
        }
    }

    private static void validateTeamComponent(String value, String label) {
        try {
            SnbtParser.parse(value);
        } catch (RuntimeException exception) {
            throw new CommandExecutionException(label + " 不是有效的文本组件：" + value);
        }
    }

    private static void modifyTeam(Team team, String option, String value) {
        switch (option) {
            case "color" -> {
                if (!Team.COLORS.contains(value)) {
                    throw new CommandExecutionException("无效的团队颜色：" + value);
                }
                team.setColor(value);
            }
            case "friendlyFire" -> team.setFriendlyFire(parseTeamBoolean(value, option));
            case "seeFriendlyInvisibles" ->
                    team.setSeeFriendlyInvisibles(parseTeamBoolean(value, option));
            case "nametagVisibility" -> {
                if (!Team.VISIBILITIES.contains(value)) {
                    throw new CommandExecutionException("无效的团队名牌可见性：" + value);
                }
                team.setNametagVisibility(value);
            }
            case "deathMessageVisibility" -> {
                if (!Team.VISIBILITIES.contains(value)) {
                    throw new CommandExecutionException("无效的团队死亡消息可见性：" + value);
                }
                team.setDeathMessageVisibility(value);
            }
            case "collisionRule" -> {
                if (!Team.COLLISION_RULES.contains(value)) {
                    throw new CommandExecutionException("无效的团队碰撞规则：" + value);
                }
                team.setCollisionRule(value);
            }
            case "prefix" -> {
                validateTeamComponent(value, "团队前缀");
                team.setPrefix(value);
            }
            case "suffix" -> {
                validateTeamComponent(value, "团队后缀");
                team.setSuffix(value);
            }
            case "displayName" -> {
                validateTeamComponent(value, "团队显示名");
                team.setDisplayName(value);
            }
            default -> throw new CommandExecutionException("不支持的团队设置项：" + option);
        }
    }

    private static boolean parseTeamBoolean(String value, String option) {
        return switch (value) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new CommandExecutionException(
                    "team modify 的 " + option + " 必须是 true 或 false：" + value);
        };
    }

    private String currentExecutorHolderKey() {
        List<NbtCompound> entities = context.entityData();
        if (source.executorIndex() < 0 || source.executorIndex() >= entities.size()) {
            return null;
        }
        return scoreHolderKey(new TargetSelector.Target(
                source.executorIndex(), entities.get(source.executorIndex()), 0));
    }

    private static final class TeamArgs {
        private final String text;
        private int index;

        TeamArgs(String text) {
            this.text = text;
        }

        String nextWord() {
            skipSpaces();
            int start = index;
            while (index < text.length() && !Character.isWhitespace(text.charAt(index))) {
                index++;
            }
            return text.substring(start, index);
        }

        String rest() {
            skipSpaces();
            String value = text.substring(index).strip();
            index = text.length();
            return value;
        }

        private void skipSpaces() {
            while (index < text.length() && Character.isWhitespace(text.charAt(index))) {
                index++;
            }
        }
    }

    private EffectOutcome executeEffect(McFunctionParser.Com_effectContext effect, CommandCall call) {
        String raw = effect.MESSAGE() == null ? "" : effect.MESSAGE().getText().stripLeading();
        EffectArgs args = new EffectArgs(raw);
        String action = args.nextToken();
        if (action.isEmpty()) {
            throw new CommandExecutionException("effect 需要 give 或 clear 子命令");
        }
        return switch (action) {
            case "give" -> executeEffectGive(args, call);
            case "clear" -> executeEffectClear(args, call);
            default -> throw new CommandExecutionException("不支持的 effect 子命令：" + action);
        };
    }

    private EffectOutcome executeEffectGive(EffectArgs args, CommandCall call) {
        List<String> tokens = args.remainingTokens();
        if (tokens.size() < 2) {
            throw new CommandExecutionException(
                    "effect give 需要 <targets> <effect> [<seconds>] [<amplifier>] [<hideParticles>]");
        }
        if (tokens.size() > 5) {
            throw new CommandExecutionException("effect give 的参数过多");
        }
        String effectId = MobEffectNbt.normalizeEffectId(tokens.get(1));
        int duration = effectDuration(effectId, tokens.size() >= 3 ? tokens.get(2) : null);
        int amplifier = tokens.size() >= 4
                ? parseEffectInt(tokens.get(3), 0, 255, "effect 的 amplifier") : 0;
        boolean hideParticles = false;
        if (tokens.size() >= 5) {
            String hide = tokens.get(4);
            if (!hide.equals("true") && !hide.equals("false")) {
                throw new CommandExecutionException(
                        "effect 的 hideParticles 必须是 true 或 false：" + hide);
            }
            hideParticles = hide.equals("true");
        }
        List<TargetSelector.Target> targets = resolveEffectTargets(tokens.get(0), call);
        int changed = 0;
        for (TargetSelector.Target target : targets) {
            NbtCompound entity = target.entity();
            if (!MobEffectNbt.isLivingEntity(entity) || effectImmune(entity, effectId)) {
                continue;
            }
            if (MobEffectNbt.give(entity, effectId, duration, amplifier, hideParticles)) {
                changed++;
            }
        }
        if (changed == 0) {
            throw new CommandExecutionException(
                    "无法施加状态效果：目标不是生物、对该效果免疫，或已有相同或更强的效果");
        }
        return new EffectOutcome(CommandResult.success(changed), effectRefreshTargets(targets));
    }

    private EffectOutcome executeEffectClear(EffectArgs args, CommandCall call) {
        List<String> tokens = args.remainingTokens();
        if (tokens.size() > 2) {
            throw new CommandExecutionException("effect clear 最多接受 <targets> 和 <effect> 两个参数");
        }
        List<TargetSelector.Target> targets;
        String effectId = null;
        if (tokens.isEmpty()) {
            targets = List.of(currentExecutorEffectTarget());
        } else {
            targets = resolveEffectTargets(tokens.get(0), call);
            if (tokens.size() == 2) {
                effectId = MobEffectNbt.normalizeEffectId(tokens.get(1));
            }
        }
        int changed = 0;
        for (TargetSelector.Target target : targets) {
            NbtCompound entity = target.entity();
            if (!MobEffectNbt.isLivingEntity(entity)) {
                continue;
            }
            boolean removed = effectId == null
                    ? MobEffectNbt.clearAll(entity) : MobEffectNbt.clear(entity, effectId);
            if (removed) {
                changed++;
            }
        }
        if (changed == 0) {
            throw new CommandExecutionException("目标没有可移除的状态效果");
        }
        return new EffectOutcome(CommandResult.success(changed), effectRefreshTargets(targets));
    }

    private TargetSelector.Target currentExecutorEffectTarget() {
        List<NbtCompound> entities = context.entityData();
        int index = source.executorIndex();
        if (index < 0 || index >= entities.size()) {
            throw new CommandExecutionException("effect clear 需要目标，或命令来源必须有执行实体");
        }
        return new TargetSelector.Target(index, entities.get(index), 0);
    }

    private static int effectDuration(String effectId, String secondsToken) {
        boolean instantaneous = MobEffectNbt.isInstantaneous(effectId);
        if (secondsToken == null) {
            return instantaneous ? 1 : 600;
        }
        if (secondsToken.equals("infinite")) {
            return MobEffectNbt.INFINITE_DURATION;
        }
        int seconds = parseEffectInt(secondsToken, 1, 1_000_000, "effect 的 seconds");
        return instantaneous ? seconds : seconds * 20;
    }

    private static int parseEffectInt(String token, int min, int max, String label) {
        int value;
        try {
            value = Integer.parseInt(token);
        } catch (NumberFormatException exception) {
            throw new CommandExecutionException(label + " 必须是整数：" + token);
        }
        if (value < min || value > max) {
            throw new CommandExecutionException(
                    label + " 必须在 " + min + " 到 " + max + " 之间：" + token);
        }
        return value;
    }

    private List<TargetSelector.Target> resolveEffectTargets(String raw, CommandCall call) {
        return resolveNamedTargets(raw, "effect", call);
    }

    /** 解析目标选择器、玩家名、实体名、UUID 或离线玩家名；command 仅用于错误消息。 */
    private List<TargetSelector.Target> resolveNamedTargets(String raw, String command,
                                                            CommandCall call) {
        if (TargetSelector.isSelector(raw)) {
            List<TargetSelector.Target> selected = selectTargets(raw, call);
            if (selected.isEmpty()) {
                listener.onWarning("没有找到匹配目标选择器的实体：" + raw, call.location());
                throw new TargetSelectionWarning();
            }
            return selected;
        }
        String name = raw;
        if (raw.length() >= 2
                && (raw.charAt(0) == '"' || raw.charAt(0) == '\'')
                && raw.charAt(raw.length() - 1) == raw.charAt(0)) {
            try {
                name = NbtStrings.unquote(raw);
            } catch (RuntimeException exception) {
                throw new CommandExecutionException(command + " 的目标字符串无效：" + raw);
            }
        }
        List<NbtCompound> entities = context.entityData();
        int found = -1;
        UUID uuid = parseUuid(name);
        if (uuid != null) {
            found = findEntityIndexByUuid(entities, uuid);
        }
        if (found < 0) {
            UUID offline = offlinePlayerUuid(name);
            if (offline != null) {
                found = findEntityIndexByUuid(entities, offline);
            }
        }
        if (found < 0) {
            List<Integer> named = new ArrayList<>();
            for (int i = 0; i < entities.size(); i++) {
                if (entityMatchesName(entities.get(i), name)) {
                    named.add(i);
                }
            }
            if (named.size() > 1) {
                throw new CommandExecutionException(command + " 目标名称不唯一：" + raw);
            }
            if (named.size() == 1) {
                found = named.getFirst();
            }
        }
        if (found < 0) {
            throw reportEntityNotFound(raw, call);
        }
        return List.of(new TargetSelector.Target(found, entities.get(found), 0));
    }

    /** kill [<targets>]：移除目标实体并返回实际移除数量；无执行者或无匹配返回失败 0。 */
    private CommandResult executeKill(McFunctionParser.Com_killContext kill, CommandCall call) {
        String raw = kill.MESSAGE() == null ? "" : kill.MESSAGE().getText().stripLeading();
        List<String> tokens = new EffectArgs(raw).remainingTokens();
        if (tokens.size() > 1) {
            throw new CommandExecutionException("kill 只需要一个目标参数");
        }
        List<TargetSelector.Target> targets;
        if (tokens.isEmpty()) {
            List<NbtCompound> entities = context.entityData();
            int index = source.executorIndex();
            if (index < 0 || index >= entities.size()) {
                return CommandResult.failed();
            }
            targets = List.of(new TargetSelector.Target(index, entities.get(index), 0));
        } else {
            targets = resolveNamedTargets(tokens.getFirst(), "kill", call);
        }
        Set<Integer> indices = new LinkedHashSet<>();
        for (TargetSelector.Target target : targets) {
            indices.add(target.index());
        }
        if (indices.isEmpty()) {
            return CommandResult.failed();
        }
        removeEntitiesAtIndices(indices);
        return CommandResult.success(indices.size());
    }

    /** kill 的服务端镜像：顶层无目标或 @s 目标时补回默认执行者，其他情况沿用 execute 上下文前缀。 */
    private String mirroredKillServerCommand(McFunctionParser.Com_killContext kill,
                                             McFunctionParser.CommandContext command,
                                             CommandCall call) {
        String original = originalCommandText(call.command(), command);
        if (executeContextDepth > 0) {
            return mirroredServerCommand(original);
        }
        String raw = kill.MESSAGE() == null ? "" : kill.MESSAGE().getText().stripLeading();
        String target = new EffectArgs(raw).nextToken();
        if (!target.isEmpty() && !target.startsWith("@s")) {
            return original;
        }
        String executor = entityTarget(source.executorIndex(), context.entityData());
        return executor == null ? original : "execute as " + executor + " run " + original;
    }

    /** 删除给定下标对应的实体，并同步修正当前执行者与 at 坐标实体的下标。 */
    private void removeEntitiesAtIndices(Set<Integer> indices) {
        if (indices.isEmpty()) {
            return;
        }
        List<NbtCompound> current = context.entityData();
        int oldExecutor = source.executorIndex();
        int oldAt = executeAtEntityIndex;
        boolean executorRemoved = indices.contains(oldExecutor);
        boolean atRemoved = indices.contains(oldAt);
        List<NbtCompound> remaining = new ArrayList<>(current.size());
        int newExecutor = oldExecutor;
        int newAt = oldAt;
        for (int i = 0; i < current.size(); i++) {
            if (indices.contains(i)) {
                continue;
            }
            int newIndex = remaining.size();
            remaining.add(current.get(i));
            if (i == oldExecutor) {
                newExecutor = newIndex;
            }
            if (i == oldAt) {
                newAt = newIndex;
            }
        }
        context.entities(remaining);
        source = source.withExecutor(executorRemoved || oldExecutor < 0 ? -1 : newExecutor);
        executeAtEntityIndex = atRemoved || oldAt < 0 ? -1 : newAt;
        if (atRemoved) {
            executePositionOverridden = true;
        }
    }

    private static int findEntityIndexByUuid(List<NbtCompound> entities, UUID uuid) {
        for (int i = 0; i < entities.size(); i++) {
            if (uuid.equals(entityUuid(entities.get(i)))) {
                return i;
            }
        }
        return -1;
    }

    private boolean effectImmune(NbtCompound entity, String effectId) {
        String type = MobEffectNbt.normalizedEntityType(entity);
        if (type == null) {
            return false;
        }
        if (MobEffectNbt.isImmuneByType(type, effectId)) {
            return true;
        }
        String tag = MobEffectNbt.immunityTag(effectId);
        return tag != null && resolveEntityTypeTag(tag).contains(type);
    }

    private static List<UUID> effectRefreshTargets(List<TargetSelector.Target> targets) {
        LinkedHashSet<UUID> uuids = new LinkedHashSet<>();
        for (TargetSelector.Target target : targets) {
            NbtCompound entity = target.entity();
            if (!MobEffectNbt.isLivingEntity(entity)) {
                continue;
            }
            UUID uuid = entityUuid(entity);
            if (uuid != null) {
                uuids.add(uuid);
            }
        }
        return List.copyOf(uuids);
    }

    /** 在调试服务端成功执行 effect 后按 UUID 回读受影响的生物实体 NBT。 */
    private void refreshEffectEntitiesFromServer(List<UUID> uuids) {
        if (uuids.isEmpty()) {
            return;
        }
        List<UUID> missing = new ArrayList<>();
        for (UUID uuid : uuids) {
            Optional<List<String>> feedback;
            try {
                feedback = serverCommandMirror.execute("data get entity " + uuid);
            } catch (IOException exception) {
                throw new CommandExecutionException(EditorLocalization.t(
                        "Failed to sync game state from Minecraft server: %s", messageOf(exception)));
            }
            if (feedback.isEmpty()) {
                continue;
            }
            List<String> lines = feedback.get();
            if (lines.isEmpty()) {
                continue;
            }
            if (entityNotFound(lines)) {
                missing.add(uuid);
                continue;
            }
            NbtCompound serverEntity = parseEntityNbtFeedback(lines);
            if (serverEntity != null) {
                replaceEntityNbt(uuid, serverEntity);
            }
        }
        if (!missing.isEmpty()) {
            removeEntitiesByUuid(missing);
        }
    }

    private static NbtCompound parseEntityNbtFeedback(List<String> feedback) {
        for (String line : feedback) {
            int marker = line.indexOf(ENTITY_DATA_MARKER);
            if (marker < 0) {
                continue;
            }
            String snbt = line.substring(marker + ENTITY_DATA_MARKER.length()).strip();
            NbtTag parsed;
            try {
                parsed = SnbtParser.parse(snbt);
            } catch (RuntimeException exception) {
                throw new CommandExecutionException(
                        "无法解析服务端返回的实体 NBT：" + messageOf(exception));
            }
            if (!(parsed instanceof NbtCompound entity)) {
                throw new CommandExecutionException("服务端返回的实体 NBT 不是复合标签：" + snbt);
            }
            return entity;
        }
        return null;
    }

    private void replaceEntityNbt(UUID uuid, NbtCompound replacement) {
        List<NbtCompound> entities = context.entityData();
        for (int i = 0; i < entities.size(); i++) {
            NbtCompound entity = entities.get(i);
            if (!uuid.equals(entityUuid(entity))) {
                continue;
            }
            if (replacement.get("id") == null && entity.get("id") != null) {
                replacement.put("id", entity.get("id").copy());
            }
            if (replacement.get("UUID") == null && entity.get("UUID") != null) {
                replacement.put("UUID", entity.get("UUID").copy());
            }
            List<NbtCompound> updated = new ArrayList<>(entities);
            updated.set(i, replacement);
            context.entities(updated);
            return;
        }
    }

    private void removeEntitiesByUuid(List<UUID> uuids) {
        List<NbtCompound> remaining = new ArrayList<>();
        for (NbtCompound entity : context.entityData()) {
            UUID uuid = entityUuid(entity);
            if (uuid == null || !uuids.contains(uuid)) {
                remaining.add(entity);
            }
        }
        if (remaining.size() != context.entityData().size()) {
            context.entities(remaining);
        }
    }

    /** effect 的原始参数分词；选择器方括号/花括号与带引号名称中的空白不会拆分 token。 */
    private static final class EffectArgs {
        private final String text;
        private int index;

        EffectArgs(String text) {
            this.text = text;
        }

        String nextToken() {
            while (index < text.length() && Character.isWhitespace(text.charAt(index))) {
                index++;
            }
            if (index >= text.length()) {
                return "";
            }
            int end = index + targetTokenEnd(text.substring(index));
            String token = text.substring(index, end);
            index = end;
            return token;
        }

        List<String> remainingTokens() {
            List<String> tokens = new ArrayList<>();
            for (String token = nextToken(); !token.isEmpty(); token = nextToken()) {
                tokens.add(token);
            }
            return tokens;
        }
    }

    private record TagOperation(String targets, String action, String rest) {
    }

    private static TagOperation splitTagOperation(String raw) {
        if (raw.isBlank()) {
            throw new CommandExecutionException("tag 需要目标选择器和 add/remove/list 操作");
        }
        int targetEnd = targetTokenEnd(raw);
        String targetText = raw.substring(0, targetEnd);
        int index = targetEnd;
        while (index < raw.length() && Character.isWhitespace(raw.charAt(index))) index++;
        int actionStart = index;
        while (index < raw.length() && !Character.isWhitespace(raw.charAt(index))) index++;
        String action = raw.substring(actionStart, index);
        if (targetText.isEmpty() || action.isEmpty()) {
            throw new CommandExecutionException("tag 需要目标选择器和 add/remove/list 操作");
        }
        return new TagOperation(targetText, action, raw.substring(index).strip());
    }

    private static String tagName(TagOperation operation) {
        String rest = operation.rest();
        if (rest.isEmpty()) {
            throw new CommandExecutionException("tag " + operation.action() + " 需要标签名称");
        }
        if (rest.codePoints().anyMatch(Character::isWhitespace)) {
            throw new CommandExecutionException("tag 名称不能包含空白：" + rest);
        }
        return rest;
    }

    /**
     * 调试服务端模式下的 tag remove：完整命令已经先发送到服务端。此处按本地执行来源选择目标，
     * 再逐个用 UUID 回读服务端的 Tags，并以服务端结果覆盖上下文；UUID 已不存在时删除该实体。
     * 后续命令适配器也应复用这种“查不到实体就从上下文移除”的处理约定。
     */
    private CommandResult executeServerTagRemove(TagOperation operation, String tagName, CommandCall call)
            throws IOException {
        List<TargetSelector.Target> targets = requireTargets(operation.targets(), call);
        int changed = 0;
        List<UUID> uuids = new ArrayList<>(targets.size());
        for (TargetSelector.Target target : targets) {
            if (containsTag(target.entity(), tagName)) {
                changed++;
            }
            UUID uuid = entityUuid(target.entity());
            if (uuid == null) {
                throw new CommandExecutionException("实体缺少 UUID，无法从服务端回读 Tags");
            }
            uuids.add(uuid);
        }
        List<Integer> missingIndices = new ArrayList<>();
        for (int i = 0; i < targets.size(); i++) {
            TargetSelector.Target target = targets.get(i);
            UUID uuid = uuids.get(i);
            List<String> feedback = serverCommandMirror.execute("data get entity " + uuid + " Tags")
                    .orElseThrow(() -> new IOException("Minecraft server command execution is unavailable"));
            TagQueryResult result = parseTagQueryFeedback(feedback);
            if (result.entityMissing()) {
                missingIndices.add(target.index());
            } else if (result.tags() != null) {
                if (result.tags().isEmpty()) {
                    target.entity().remove("Tags");
                } else {
                    target.entity().put("Tags", result.tags().copy());
                }
            } else {
                throw new CommandExecutionException(result.error());
            }
        }
        if (!missingIndices.isEmpty()) {
            Set<Integer> missing = new LinkedHashSet<>(missingIndices);
            List<NbtCompound> remaining = new ArrayList<>();
            List<NbtCompound> current = context.entityData();
            for (int i = 0; i < current.size(); i++) {
                if (!missing.contains(i)) {
                    remaining.add(current.get(i));
                }
            }
            context.entities(remaining);
        }
        return changed > 0 ? CommandResult.success(changed) : CommandResult.failed();
    }

    private static boolean containsTag(NbtCompound entity, String tagName) {
        if (!(entity.get("Tags") instanceof NbtList tags)) {
            return false;
        }
        for (int i = 0; i < tags.size(); i++) {
            if (tags.get(i) instanceof NbtString value && value.value().equals(tagName)) {
                return true;
            }
        }
        return false;
    }

    private static UUID entityUuid(NbtCompound entity) {
        if (entity.get("UUID") instanceof NbtArray array && array.size() == 4
                && array.get(0) instanceof NbtScalar u0 && array.get(1) instanceof NbtScalar u1
                && array.get(2) instanceof NbtScalar u2 && array.get(3) instanceof NbtScalar u3) {
            long most = (u0.asLong() << 32) | (u1.asLong() & 0xffffffffL);
            long least = (u2.asLong() << 32) | (u3.asLong() & 0xffffffffL);
            return new UUID(most, least);
        }
        return null;
    }

    private record TagQueryResult(boolean entityMissing, NbtList tags, String error) {
    }

    private static TagQueryResult parseTagQueryFeedback(List<String> feedback) {
        for (String line : feedback) {
            if (line.toLowerCase(java.util.Locale.ROOT).contains(SERVER_ENTITY_NOT_FOUND)) {
                return new TagQueryResult(true, null, null);
            }
        }
        for (String line : feedback) {
            if (line.toLowerCase(java.util.Locale.ROOT).contains(SERVER_NO_TAGS_ELEMENTS)) {
                return new TagQueryResult(false, new NbtList(), null);
            }
        }
        for (String line : feedback) {
            int marker = line.indexOf(ENTITY_DATA_MARKER);
            if (marker < 0) {
                continue;
            }
            String snbt = line.substring(marker + ENTITY_DATA_MARKER.length()).strip();
            NbtTag parsed;
            try {
                parsed = SnbtParser.parse(snbt);
            } catch (RuntimeException exception) {
                return new TagQueryResult(false, null,
                        "无法解析服务端返回的实体 Tags：" + messageOf(exception));
            }
            if (!(parsed instanceof NbtList list)) {
                return new TagQueryResult(false, null, "服务端返回的实体 Tags 不是字符串列表：" + snbt);
            }
            for (int i = 0; i < list.size(); i++) {
                if (!(list.get(i) instanceof NbtString)) {
                    return new TagQueryResult(false, null, "服务端返回的实体 Tags 含非字符串项：" + snbt);
                }
            }
            return new TagQueryResult(false, list, null);
        }
        return new TagQueryResult(false, null, "无法读取服务端实体 Tags：没有可识别的反馈");
    }

    private static List<String> tagStrings(NbtCompound entity) {
        if (!(entity.get("Tags") instanceof NbtList tags)) return List.of();
        List<String> result = new ArrayList<>();
        for (int i = 0; i < tags.size(); i++) {
            if (tags.get(i) instanceof NbtString value) result.add(value.value());
        }
        return result;
    }

    private static String entityTagLabel(TargetSelector.Target target) {
        NbtCompound entity = target.entity();
        if (entity.get("CustomName") instanceof NbtString custom && !custom.value().isBlank()) {
            return custom.value();
        }
        return "@e[" + target.index() + "]";
    }

    /** 读取 tellraw/title 的第一个目标参数；允许选择器的 NBT 参数内部包含空格。 */
    /** 命令行中第一个参数（支持选择器方括号、NBT 花括号和引号）结束的位置；供命令解析与读取检测共用。 */
    static int targetTokenEnd(String raw) {
        int square = 0;
        int curly = 0;
        char quote = 0;
        boolean escaped = false;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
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
            else if (Character.isWhitespace(c) && square <= 0 && curly <= 0) return i;
        }
        return raw.length();
    }

    private FormattedText titleEventLine(String metadata, FormattedText titleText) {
        // 事件行使用独特的深紫背景；[事件] 用黄色粗体强调，与普通聊天输出区分。
        FormattedText.Style markStyle = new FormattedText.Style(0xF9E2AF, null, true, false, false, false, false);
        FormattedText.Style metaStyle = new FormattedText.Style(0xCDD6F4, null, false, false, false, false, false);
        FormattedText line = FormattedText.fromLegacy("[事件]", markStyle)
                .concat(FormattedText.fromLegacy(" " + metadata, metaStyle));
        if (titleText != null) {
            line = line.concat(FormattedText.fromLegacy(" ", metaStyle)).concat(titleText);
        }
        return line.withBackground(TITLE_EVENT_BACKGROUND).withTimestamp(context.clock().current());
    }

    private FormattedText timestamped(FormattedText text) {
        return text.withTimestamp(context.clock().current());
    }

    /** Java 版 /summon <entity> [<pos>] [<nbt>]：在服务端生成实体，再把最终实体 NBT 写回游戏上下文。 */
    private CommandResult executeSummon(McFunctionParser.Com_summonContext summon) {
        String entityType = normalizedEntityType(summon.entityType().getText());
        double x = source.x();
        double y = source.y();
        double z = source.z();
        if (summon.position() != null) {
            List<McFunctionParser.CoordinateContext> coordinates = summon.position().coordinate();
            x = resolveCoordinate(coordinates.get(0), x);
            y = resolveCoordinate(coordinates.get(1), y);
            z = resolveCoordinate(coordinates.get(2), z);
        }
        NbtCompound nbt = null;
        String nbtText = null;
        if (summon.snbt() != null) {
            NbtTag value = SnbtParser.build(summon.snbt());
            if (!(value instanceof NbtCompound compound)) {
                throw new CommandExecutionException("summon 的 NBT 必须是复合标签：" + value.toSnbt());
            }
            nbt = compound;
            nbtText = summon.snbt().getText();
        }
        summonEntity(entityType, x, y, z, nbt, nbtText);
        return CommandResult.success(1);
    }

    /**
     * 按约定流程生成实体：执行 `execute positioned <pos> summon <entity> run data get entity @s` 取得初始
     * NBT 与 UUID；有 NBT 时对 UUID 发送 `data merge entity`，再以 `data get entity <uuid>` 读取最终 NBT。
     * 没有同步执行通道时退化为本地生成的实体 NBT，供无服务端的普通模拟使用。
     */
    private int summonEntity(String entityType, double x, double y, double z,
                             NbtCompound nbt, String nbtText) {
        String query = summonServerQuery(entityType, x, y, z);
        Optional<List<String>> initialFeedback = executeSummonServerCommand(query);
        NbtCompound entity;
        if (initialFeedback.isPresent()) {
            entity = parseSummonedEntity(initialFeedback.get(), entityType);
            UUID uuid = entityUuid(entity);
            if (uuid == null) {
                throw new CommandExecutionException("服务端返回的新实体缺少 UUID：" + entity.toSnbt());
            }
            if (nbt != null) {
                entity = mergeSummonNbtAndReadEntity(uuid, nbtText, x, z, entityType);
            }
        } else {
            entity = localSummonedEntity(entityType, x, y, z);
            if (nbt != null) {
                UUID uuid = entityUuid(entity);
                entity.merge(nbt.copy());
                // /data merge 不能改写实体已经生成的 UUID，本地退化路径与真实服务端保持一致。
                if (uuid != null) entity.put("UUID", uuidIntArray(uuid));
                entity.put("id", new NbtString(entityType));
            }
        }
        List<NbtCompound> entities = new ArrayList<>(context.entityData());
        entities.add(entity);
        context.entities(entities);
        return entities.size() - 1;
    }

    /**
     * 按 UUID 应用 summon 的 NBT 并回读最终实体。若生成位置所在区块尚未加载，服务端会返回
     * No entity was found；此时通过 forceload query 确认区块没有被其他来源强制加载后，
     * 临时 forceload add，重新应用 NBT 并回读，最后恢复为未强制加载。
     */
    private NbtCompound mergeSummonNbtAndReadEntity(UUID uuid, String nbtText,
                                                     double x, double z, String entityType) {
        String mergeCommand = "data merge entity " + uuid + " " + nbtText;
        sendSummonServerCommand(mergeCommand);
        Optional<List<String>> finalFeedback = executeSummonServerCommand("data get entity " + uuid);
        if (finalFeedback.isEmpty()) {
            throw new CommandExecutionException("Minecraft server command execution is unavailable");
        }
        List<String> feedback = finalFeedback.get();
        if (entityNotFound(feedback)) {
            int blockX = summonBlockCoordinate(x);
            int blockZ = summonBlockCoordinate(z);
            Boolean forceLoaded = summonChunkForceLoaded(blockX, blockZ);
            if (Boolean.FALSE.equals(forceLoaded)) {
                boolean addedForceLoad = false;
                try {
                    executeSummonServerCommand(summonDimensionCommand(
                            "forceload add " + blockX + " " + blockZ));
                    addedForceLoad = true;
                    // 区块加载前发送的 data merge 因找不到实体而失效；等实体重新可读取后必须重新应用。
                    boolean accessible = false;
                    for (int attempt = 0; attempt < 10; attempt++) {
                        finalFeedback = executeSummonServerCommand("data get entity " + uuid);
                        if (finalFeedback.isEmpty()) {
                            throw new CommandExecutionException(
                                    "Minecraft server command execution is unavailable");
                        }
                        feedback = finalFeedback.get();
                        if (containsEntityData(feedback)) {
                            accessible = true;
                            break;
                        }
                    }
                    if (accessible) {
                        sendSummonServerCommand(mergeCommand);
                        finalFeedback = executeSummonServerCommand("data get entity " + uuid);
                        if (finalFeedback.isEmpty()) {
                            throw new CommandExecutionException(
                                    "Minecraft server command execution is unavailable");
                        }
                        feedback = finalFeedback.get();
                    }
                } finally {
                    if (addedForceLoad) {
                        try {
                            serverCommandMirror.mirror(summonDimensionCommand(
                                    "forceload remove " + blockX + " " + blockZ));
                        } catch (IOException ignored) {
                            // 清理失败不应覆盖已经取得的结果或原始错误。
                        }
                    }
                }
            }
        }
        return parseSummonedEntity(feedback, entityType);
    }

    private void sendSummonServerCommand(String command) {
        try {
            serverCommandMirror.mirror(command);
        } catch (IOException exception) {
            throw new CommandExecutionException(EditorLocalization.t(
                    "Failed to sync command to Minecraft server: %s", messageOf(exception)));
        }
    }

    private Optional<List<String>> executeSummonServerCommand(String command) {
        try {
            return serverCommandMirror.execute(command);
        } catch (IOException exception) {
            throw new CommandExecutionException(EditorLocalization.t(
                    "Failed to sync command to Minecraft server: %s", messageOf(exception)));
        }
    }

    private Boolean summonChunkForceLoaded(int blockX, int blockZ) {
        Optional<List<String>> feedback = executeSummonServerCommand(
                summonDimensionCommand("forceload query " + blockX + " " + blockZ));
        if (feedback.isEmpty()) {
            return null;
        }
        for (String line : feedback.get()) {
            String lower = line.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("not marked for force loading")) {
                return false;
            }
            if (lower.contains("marked for force loading")) {
                return true;
            }
        }
        return null;
    }

    private static boolean containsEntityData(List<String> feedback) {
        for (String line : feedback) {
            if (line.contains(ENTITY_DATA_MARKER)) {
                return true;
            }
        }
        return false;
    }

    private static boolean entityNotFound(List<String> feedback) {
        for (String line : feedback) {
            if (line.toLowerCase(java.util.Locale.ROOT).contains(SERVER_ENTITY_NOT_FOUND)) {
                return true;
            }
        }
        return false;
    }

    private static int summonBlockCoordinate(double value) {
        if (!Double.isFinite(value)) {
            throw new CommandExecutionException("无法为无效坐标加载区块：" + value);
        }
        double floor = Math.floor(value);
        if (floor < Integer.MIN_VALUE || floor > Integer.MAX_VALUE) {
            throw new CommandExecutionException("无法为越界坐标加载区块：" + value);
        }
        return (int) floor;
    }

    private String summonServerQuery(String entityType, double x, double y, double z) {
        StringBuilder command = new StringBuilder(summonDimensionCommand("execute"));
        return command.append(" positioned ").append(coordinateText(x))
                .append(' ').append(coordinateText(y))
                .append(' ').append(coordinateText(z))
                .append(" summon ").append(entityType)
                .append(" run data get entity @s").toString();
    }

    private String summonDimensionCommand(String command) {
        String dimension = ReferencedBlock.normalizeDimension(source.dimension());
        return ReferencedBlock.DEFAULT_DIMENSION.equals(dimension)
                ? command : "execute in " + dimension + " run " + command;
    }

    private static String normalizedEntityType(String id) {
        String stripped = id.strip();
        if (stripped.isEmpty()) {
            throw new CommandExecutionException("summon 需要实体类型");
        }
        return stripped.indexOf(':') < 0 ? "minecraft:" + stripped : stripped;
    }

    private static NbtCompound parseSummonedEntity(List<String> feedback, String entityType) {
        for (String line : feedback) {
            int marker = line.indexOf(ENTITY_DATA_MARKER);
            if (marker < 0) {
                continue;
            }
            String snbt = line.substring(marker + ENTITY_DATA_MARKER.length()).strip();
            NbtTag parsed;
            try {
                parsed = SnbtParser.parse(snbt);
            } catch (RuntimeException exception) {
                throw new CommandExecutionException("无法解析服务端返回的实体 NBT：" + messageOf(exception));
            }
            if (!(parsed instanceof NbtCompound entity)) {
                throw new CommandExecutionException("服务端返回的新实体 NBT 不是复合标签：" + snbt);
            }
            entity.put("id", new NbtString(entityType));
            return entity;
        }
        String detail = feedback == null || feedback.isEmpty()
                ? "没有收到服务端反馈" : String.join(" | ", feedback);
        throw new CommandExecutionException("无法从服务端获取新实体的 NBT：" + detail);
    }

    /** 没有同步服务端执行通道时合成最小实体 NBT：类型、位置、UUID 与基础运动/朝向字段。 */
    private static NbtCompound localSummonedEntity(String entityType, double x, double y, double z) {
        NbtCompound entity = new NbtCompound();
        entity.put("id", new NbtString(entityType));
        NbtList position = new NbtList();
        position.addLast(new NbtDouble(x));
        position.addLast(new NbtDouble(y));
        position.addLast(new NbtDouble(z));
        entity.put("Pos", position);
        NbtList motion = new NbtList();
        motion.addLast(new NbtDouble(0.0));
        motion.addLast(new NbtDouble(0.0));
        motion.addLast(new NbtDouble(0.0));
        entity.put("Motion", motion);
        NbtList rotation = new NbtList();
        rotation.addLast(new NbtFloat(0.0f));
        rotation.addLast(new NbtFloat(0.0f));
        entity.put("Rotation", rotation);
        entity.put("UUID", uuidIntArray(UUID.randomUUID()));
        return entity;
    }

    /** tp/teleport 的全部参数形式；成功结果是实际传送的实体数量。 */
    private CommandResult executeTeleport(McFunctionParser.Com_tpContext command, CommandCall call) {
        McFunctionParser.TpArgumentsContext arguments = command.tpArguments();
        if (arguments instanceof McFunctionParser.TpDestinationContext form) {
            TargetSelector.Target target = teleportExecutorTarget("teleport");
            NbtCompound destination = resolveSingleEntityTarget(
                    form.entityTarget(), "teleport", call);
            teleportToEntity(target.entity(), destination);
            return CommandResult.success(1);
        }
        if (arguments instanceof McFunctionParser.TpTargetsDestinationContext form) {
            List<TargetSelector.Target> targets = resolveTeleportTargets(form.entityTarget(0), call);
            NbtCompound destination = resolveSingleEntityTarget(
                    form.entityTarget(1), "teleport", call);
            for (TargetSelector.Target target : targets) {
                teleportToEntity(target.entity(), destination);
            }
            return CommandResult.success(targets.size());
        }
        if (arguments instanceof McFunctionParser.TpLocationContext form) {
            TargetSelector.Target target = teleportExecutorTarget("teleport");
            TeleportLocation location = resolveTeleportLocation(form.position());
            teleportEntity(target.entity(), location, (float) source.yaw(), (float) source.pitch());
            return CommandResult.success(1);
        }
        if (arguments instanceof McFunctionParser.TpTargetsLocationContext form) {
            List<TargetSelector.Target> targets = resolveTeleportTargets(form.entityTarget(), call);
            TeleportLocation location = resolveTeleportLocation(form.position());
            for (TargetSelector.Target target : targets) {
                setTeleportPosition(target.entity(), location.x(), location.y(), location.z());
            }
            return CommandResult.success(targets.size());
        }
        if (arguments instanceof McFunctionParser.TpTargetsLocationRotationContext form) {
            List<TargetSelector.Target> targets = resolveTeleportTargets(form.entityTarget(), call);
            TeleportLocation location = resolveTeleportLocation(form.position());
            float yaw = teleportRotation(form.rotation().NUMBER(0).getText(), "yaw");
            float pitch = teleportRotation(form.rotation().NUMBER(1).getText(), "pitch");
            for (TargetSelector.Target target : targets) {
                teleportEntity(target.entity(), location, yaw, pitch);
            }
            return CommandResult.success(targets.size());
        }
        if (arguments instanceof McFunctionParser.TpTargetsLocationFacingLocationContext form) {
            List<TargetSelector.Target> targets = resolveTeleportTargets(form.entityTarget(), call);
            TeleportLocation location = resolveTeleportLocation(form.position(0));
            TeleportLocation facing = resolveTeleportLocation(form.position(1));
            float[] rotation = facingRotation(location.x(), location.y(), location.z(),
                    facing.x(), facing.y(), facing.z());
            for (TargetSelector.Target target : targets) {
                teleportEntity(target.entity(), location, rotation[0], rotation[1]);
            }
            return CommandResult.success(targets.size());
        }
        if (arguments instanceof McFunctionParser.TpTargetsLocationFacingEntityContext form) {
            List<TargetSelector.Target> targets = resolveTeleportTargets(form.entityTarget(0), call);
            TeleportLocation location = resolveTeleportLocation(form.position());
            NbtCompound facingEntity = resolveSingleEntityTarget(
                    form.entityTarget(1), "teleport", call);
            boolean eyes = form.facingAnchor() != null && form.facingAnchor().KW_EYES() != null;
            for (TargetSelector.Target target : targets) {
                setTeleportPosition(target.entity(), location.x(), location.y(), location.z());
                double[] facing = facingEntityPosition(facingEntity, eyes);
                float[] rotation = facingRotation(location.x(), location.y(), location.z(),
                        facing[0], facing[1], facing[2]);
                setTeleportRotation(target.entity(), rotation[0], rotation[1]);
            }
            return CommandResult.success(targets.size());
        }
        throw new CommandExecutionException("不支持的 teleport 参数形式");
    }

    /** 单参数 teleport 目标只能是当前执行者实体。 */
    private TargetSelector.Target teleportExecutorTarget(String command) {
        List<NbtCompound> entities = context.entityData();
        int index = source.executorIndex();
        if (index < 0 || index >= entities.size()) {
            throw new CommandExecutionException(command + " 需要执行实体");
        }
        return new TargetSelector.Target(index, entities.get(index), 0);
    }

    /** tp 的 targets 参数：选择器可多选，名称/UUID 等按单个实体解析。 */
    private List<TargetSelector.Target> resolveTeleportTargets(
            McFunctionParser.EntityTargetContext target, CommandCall call) {
        String raw = target.getText();
        if (TargetSelector.isSelector(raw)) {
            return requireTargets(raw, call);
        }
        NbtCompound entity = resolveSingleEntityTarget(target, "teleport", call);
        List<NbtCompound> entities = context.entityData();
        for (int index = 0; index < entities.size(); index++) {
            if (entities.get(index) == entity) {
                return List.of(new TargetSelector.Target(index, entity, 0));
            }
        }
        UUID uuid = entityUuid(entity);
        int index = uuid == null ? -1 : findEntityIndexByUuid(entities, uuid);
        if (index >= 0) {
            return List.of(new TargetSelector.Target(index, entities.get(index), 0));
        }
        throw new CommandExecutionException("teleport 无法定位目标实体：" + raw);
    }

    private TeleportLocation resolveTeleportLocation(McFunctionParser.PositionContext position) {
        List<McFunctionParser.CoordinateContext> coordinates = position.coordinate();
        return new TeleportLocation(
                resolveCoordinate(coordinates.get(0), source.x()),
                resolveCoordinate(coordinates.get(1), source.y()),
                resolveCoordinate(coordinates.get(2), source.z()));
    }

    private static void teleportToEntity(NbtCompound target, NbtCompound destination) {
        double[] position = TargetSelector.position(destination);
        double[] rotation = TargetSelector.rotation(destination);
        teleportEntity(target, new TeleportLocation(position[0], position[1], position[2]),
                (float) rotation[0], (float) rotation[1]);
    }

    private static void teleportEntity(NbtCompound entity, TeleportLocation location,
                                       float yaw, float pitch) {
        setTeleportPosition(entity, location.x(), location.y(), location.z());
        setTeleportRotation(entity, yaw, pitch);
    }

    private static void setTeleportPosition(NbtCompound entity, double x, double y, double z) {
        NbtList position = new NbtList();
        position.addLast(new NbtDouble(x));
        position.addLast(new NbtDouble(y));
        position.addLast(new NbtDouble(z));
        entity.put("Pos", position);
    }

    private static void setTeleportRotation(NbtCompound entity, float yaw, float pitch) {
        NbtList rotation = new NbtList();
        rotation.addLast(new NbtFloat(wrapTeleportDegrees(yaw)));
        rotation.addLast(new NbtFloat(wrapTeleportDegrees(pitch)));
        entity.put("Rotation", rotation);
    }

    private static float teleportRotation(String raw, String label) {
        try {
            return (float) Double.parseDouble(raw);
        } catch (NumberFormatException exception) {
            throw new CommandExecutionException("teleport 的旋转 " + label + " 无效：" + raw);
        }
    }

    private static float wrapTeleportDegrees(float value) {
        float wrapped = value % 360.0f;
        if (wrapped >= 180.0f) wrapped -= 360.0f;
        if (wrapped < -180.0f) wrapped += 360.0f;
        return wrapped;
    }

    /** facing 计算：以传送后实体脚部为起点，目标点为 facing 坐标或实体锚点。 */
    private static float[] facingRotation(double originX, double originY, double originZ,
                                          double targetX, double targetY, double targetZ) {
        double dx = targetX - originX;
        double dy = targetY - originY;
        double dz = targetZ - originZ;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float pitch = wrapTeleportDegrees(
                (float) (-(Math.atan2(dy, horizontal) * 180.0 / Math.PI)));
        float yaw = wrapTeleportDegrees(
                (float) (Math.atan2(dz, dx) * 180.0 / Math.PI - 90.0));
        return new float[]{yaw, pitch};
    }

    private static double[] facingEntityPosition(NbtCompound entity, boolean eyes) {
        double[] position = TargetSelector.position(entity);
        if (!eyes) {
            return position;
        }
        double eyeHeight = 0.0;
        if (entity.get("id") instanceof NbtString id) {
            String type = id.value().indexOf(':') < 0
                    ? "minecraft:" + id.value() : id.value();
            eyeHeight = TELEPORT_EYE_HEIGHTS.getOrDefault(type, 0.0);
        }
        return new double[]{position[0], position[1] + eyeHeight, position[2]};
    }

    /**
     * tp/teleport 的服务端镜像：显式重建本地执行来源的位置、旋转与维度。
     * 这样相对坐标、面向和 teleport 单参数形式不依赖服务端控制台的默认上下文。
     */
    private String mirroredTeleportServerCommand(String command) {
        List<NbtCompound> entities = context.entityData();
        String executor = entityTarget(source.executorIndex(), entities);
        StringBuilder prefix = new StringBuilder("execute");
        if (executor != null) {
            prefix.append(" as ").append(executor);
        }
        String dimension = ReferencedBlock.normalizeDimension(source.dimension());
        if (!ReferencedBlock.DEFAULT_DIMENSION.equals(dimension)) {
            prefix.append(" in ").append(dimension);
        }
        prefix.append(" positioned ").append(coordinateText(source.x()))
                .append(' ').append(coordinateText(source.y()))
                .append(' ').append(coordinateText(source.z()))
                .append(" rotated ").append(coordinateText(source.yaw()))
                .append(' ').append(coordinateText(source.pitch()));
        return prefix.append(" run ").append(command).toString();
    }

    private static NbtIntArray uuidIntArray(UUID uuid) {
        long most = uuid.getMostSignificantBits();
        long least = uuid.getLeastSignificantBits();
        NbtIntArray array = new NbtIntArray();
        array.addLast(new NbtInt((int) (most >>> 32)));
        array.addLast(new NbtInt((int) most));
        array.addLast(new NbtInt((int) (least >>> 32)));
        array.addLast(new NbtInt((int) least));
        return array;
    }

    /** Java 版 /gamerule <rule> [<value>]：查询或设置当前上下文中的游戏规则值。 */
    private CommandResult executeGamerule(McFunctionParser.Com_gameruleContext gameRule, CommandCall call) {
        String name = gameRule.ID(0).getText();
        GameRules.Definition definition = GameRules.definition(name).orElseThrow(() ->
                new CommandExecutionException(EditorLocalization.t("Unknown game rule: %s", name)));
        String rawValue = null;
        if (gameRule.ID().size() > 1) rawValue = gameRule.ID(1).getText();
        else if (gameRule.NUMBER() != null) rawValue = gameRule.NUMBER().getText();
        else if (gameRule.KW_TRUE() != null) rawValue = "true";
        else if (gameRule.KW_FALSE() != null) rawValue = "false";
        if (rawValue == null) {
            GameRuleValue current = context.gameRule(name);
            String feedback = EditorLocalization.t("Gamerule %s is currently set to: %s", name, current);
            listener.onFormattedSay(timestamped(FormattedText.fromLegacy(feedback)), call.location());
            return CommandResult.success(1);
        }
        GameRuleValue parsed;
        if (definition.type() == GameRuleType.BOOLEAN) {
            if (!rawValue.equals("true") && !rawValue.equals("false")) {
                throw new CommandExecutionException(EditorLocalization.t(
                        "Game rule %s expects a boolean value (true or false)", name));
            }
            parsed = GameRuleValue.of(rawValue.equals("true"));
        } else {
            try {
                parsed = GameRuleValue.of(Integer.parseInt(rawValue));
            } catch (NumberFormatException exception) {
                throw new CommandExecutionException(EditorLocalization.t(
                        "Game rule %s expects a 32-bit integer value", name));
            }
        }
        context.setGameRule(name, parsed);
        String feedback = EditorLocalization.t("Gamerule %s is now set to: %s", name, parsed);
        listener.onFormattedSay(timestamped(FormattedText.fromLegacy(feedback)), call.location());
        return CommandResult.success(1);
    }

    private CommandResult executeData(McFunctionParser.Com_dataContext data, CommandCall call) {
        if (data.CH_GET() != null) {
            return executeDataGet(data, call);
        }

        if (data.CH_MERGE() != null) {
            return executeDataMerge(data, call);
        }

        if (data.CH_REMOVE() != null) {
            NbtPath path = NbtPath.parse(data.nbt_expr().getText());
            if (data.KW_BLOCK() != null) {
                DataBlockTarget target = resolveDataBlock(data.position());
                int[] position = target.coordinates();
                String coordinates = position[0] + " " + position[1] + " " + position[2];
                ReferencedBlock block = target.block();
                if (block.blockEntityState() == ReferencedBlock.BlockEntityState.ABSENT) {
                    throw new CommandExecutionException("方块 " + coordinates + " 不是方块实体");
                }
                if (block.blockEntityState() != ReferencedBlock.BlockEntityState.PRESENT
                        || block.nbt() == null) {
                    throw new CommandExecutionException("无法读取方块 " + coordinates + " 的方块实体 NBT");
                }
                NbtCompound root = block.nbt();
                if (path.remove(root) == 0) {
                    throw new CommandExecutionException(
                            "无法删除方块 " + coordinates + " 的路径 " + path.describe() + "：目标不存在");
                }
                context.putBlock(new ReferencedBlock(block.dimension(), block.x(), block.y(), block.z(),
                        block.type(), block.states(), Map.of(),
                        ReferencedBlock.BlockEntityState.PRESENT, root));
                return CommandResult.success(1);
            }
            if (data.KW_ENTITY() != null) {
                NbtCompound entity = resolveSingleEntityTarget(
                        data.entityTarget(), "data remove entity", call);
                UUID uuid = entityUuid(entity);
                NbtTag id = entity.get("id");
                int removed = path.remove(entity);
                restoreEntityIdentity(entity, uuid, id);
                if (removed == 0) {
                    throw new CommandExecutionException(
                            "无法删除 entity " + data.entityTarget().getText() + " 的路径 "
                                    + path.describe() + "：目标不存在");
                }
                return CommandResult.success(1);
            }
            String storageId = data.resourceLocation().getText();
            NbtCompound root = context.storage().findRoot(storageId);
            if (root == null) {
                throw new CommandExecutionException("storage " + storageId + " 不存在");
            }
            int removed = path.remove(root);
            if (removed == 0) {
                throw new CommandExecutionException(
                        "无法删除 storage " + storageId + " 的路径 " + path.describe() + "：目标不存在");
            }
            return CommandResult.success(1);
        }

        if (data.CH_MODIFY() != null) {
            return executeDataModify(data, call);
        }

        throw new CommandExecutionException("不支持的 data 子命令");
    }

    /** data modify (block|entity|storage) <target> <path> <action> <source>。 */
    private CommandResult executeDataModify(McFunctionParser.Com_dataContext data, CommandCall call) {
        NbtPath path = NbtPath.parse(data.nbt_expr().getText());
        McFunctionParser.DataActionContext action = data.dataAction();
        NbtTag value = resolveDataSource(action.dataSource(), call);

        if (data.KW_BLOCK() != null) {
            DataBlockTarget target = resolveDataBlock(data.position());
            int[] position = target.coordinates();
            String coordinates = position[0] + " " + position[1] + " " + position[2];
            ReferencedBlock block = target.block();
            if (block.blockEntityState() == ReferencedBlock.BlockEntityState.ABSENT) {
                throw new CommandExecutionException("方块 " + coordinates + " 不是方块实体");
            }
            if (block.blockEntityState() != ReferencedBlock.BlockEntityState.PRESENT
                    || block.nbt() == null) {
                throw new CommandExecutionException("无法读取方块 " + coordinates + " 的方块实体 NBT");
            }
            NbtCompound root = block.nbt();
            int changed = applyDataAction(path, root, action, value);
            if (changed == 0) {
                throw dataModifyPathError("方块 " + coordinates, path);
            }
            context.putBlock(new ReferencedBlock(block.dimension(), block.x(), block.y(), block.z(),
                    block.type(), block.states(), Map.of(),
                    ReferencedBlock.BlockEntityState.PRESENT, root));
            return CommandResult.success(changed);
        }

        if (data.KW_ENTITY() != null) {
            NbtCompound entity = resolveSingleEntityTarget(
                    data.entityTarget(), "data modify entity", call);
            UUID uuid = entityUuid(entity);
            NbtTag id = entity.get("id");
            int changed = applyDataAction(path, entity, action, value);
            restoreEntityIdentity(entity, uuid, id);
            if (changed == 0) {
                throw dataModifyPathError("entity " + data.entityTarget().getText(), path);
            }
            return CommandResult.success(changed);
        }

        String storageId = data.resourceLocation().getText();
        NbtCompound root = context.storage().root(storageId);
        int changed = applyDataAction(path, root, action, value);
        if (changed == 0) {
            throw dataModifyPathError("storage " + storageId, path);
        }
        return CommandResult.success(changed);
    }

    private static int applyDataAction(NbtPath path, NbtCompound root,
                                       McFunctionParser.DataActionContext action, NbtTag value) {
        if (action.CH_SET() != null) {
            return path.set(root, value);
        }
        if (action.CH_MERGE() != null) {
            if (!(value instanceof NbtCompound compound)) {
                throw new CommandExecutionException(
                        "merge 的数据源必须是复合标签，实际为 " + value.toSnbt());
            }
            return path.merge(root, compound);
        }
        if (action.CH_APPEND() != null) {
            return path.append(root, value);
        }
        if (action.CH_PREPEND() != null) {
            return path.prepend(root, value);
        }
        if (action.CH_INSERT() != null) {
            int index;
            try {
                index = Integer.parseInt(action.NUMBER().getText());
            } catch (NumberFormatException exception) {
                throw new CommandExecutionException("insert 的下标无效：" + action.NUMBER().getText());
            }
            return path.insert(root, index, value);
        }
        if (action.CH_COMPUTE() != null) {
            if (!(value instanceof NbtScalar scalar)) {
                throw new CommandExecutionException(
                        "compute 的数据源必须是数字，实际为 " + value.toSnbt());
            }
            return path.compute(root, action.ID().getText(), scalar);
        }
        throw new CommandExecutionException("不支持的 data modify 操作");
    }

    private static CommandExecutionException dataModifyPathError(String target, NbtPath path) {
        return new CommandExecutionException(
                "无法修改 " + target + " 的路径 " + path.describe()
                        + "：目标不存在、类型不符、下标越界，或操作没有改变任何数据");
    }

    /** data merge (block|entity|storage) <target> <nbt>。 */
    private CommandResult executeDataMerge(McFunctionParser.Com_dataContext data, CommandCall call) {
        NbtTag value = SnbtParser.build(data.snbt());
        if (!(value instanceof NbtCompound compound)) {
            throw new CommandExecutionException("data merge 需要复合标签，实际为 " + value.toSnbt());
        }
        if (data.KW_BLOCK() != null) {
            return executeDataMergeBlock(data, compound);
        }
        if (data.KW_ENTITY() != null) {
            return executeDataMergeEntity(data, compound, call);
        }
        String storageId = data.resourceLocation().getText();
        context.storage().root(storageId).merge(compound);
        return CommandResult.success(1);
    }

    private CommandResult executeDataMergeBlock(McFunctionParser.Com_dataContext data,
                                                 NbtCompound compound) {
        DataBlockTarget target = resolveDataBlock(data.position());
        int[] position = target.coordinates();
        ReferencedBlock block = target.block();
        String coordinates = position[0] + " " + position[1] + " " + position[2];
        if (block.blockEntityState() == ReferencedBlock.BlockEntityState.ABSENT) {
            throw new CommandExecutionException("方块 " + coordinates + " 不是方块实体");
        }
        if (block.blockEntityState() != ReferencedBlock.BlockEntityState.PRESENT
                || block.nbt() == null) {
            throw new CommandExecutionException("无法读取方块 " + coordinates + " 的方块实体 NBT");
        }
        NbtCompound merged = block.nbt();
        merged.merge(compound);
        context.putBlock(new ReferencedBlock(block.dimension(), block.x(), block.y(), block.z(),
                block.type(), block.states(), Map.of(),
                ReferencedBlock.BlockEntityState.PRESENT, merged));
        return CommandResult.success(1);
    }

    private CommandResult executeDataMergeEntity(McFunctionParser.Com_dataContext data,
                                                  NbtCompound compound, CommandCall call) {
        NbtCompound entity = resolveSingleEntityTarget(data.entityTarget(), "data merge entity", call);
        UUID uuid = entityUuid(entity);
        NbtTag id = entity.get("id");
        entity.merge(compound);
        restoreEntityIdentity(entity, uuid, id);
        return CommandResult.success(1);
    }

    /** data merge/modify entity 不能改写实体已有的 UUID 和实体类型 id。 */
    private static void restoreEntityIdentity(NbtCompound entity, UUID uuid, NbtTag id) {
        if (uuid != null) entity.put("UUID", uuidIntArray(uuid));
        if (id != null) entity.put("id", id.copy());
    }

    /** data get 的公共入口：支持 block、entity 和 storage 三种目标。 */
    private CommandResult executeDataGet(McFunctionParser.Com_dataContext data, CommandCall call) {
        if (data.KW_BLOCK() != null) {
            return executeDataGetBlock(data, call);
        }
        if (data.KW_ENTITY() != null) {
            return executeDataGetEntity(data, call);
        }
        String storageId = data.resourceLocation().getText();
        NbtCompound root = context.storage().findRoot(storageId);
        if (root == null) {
            throw new CommandExecutionException("storage " + storageId + " 不存在");
        }
        return publishDataGet(root, storageId, data, call);
    }

    private CommandResult executeDataGetEntity(McFunctionParser.Com_dataContext data, CommandCall call) {
        NbtCompound entity = resolveSingleEntityTarget(data.entityTarget(), "data get entity", call);
        return publishDataGet(entity, "entity " + data.entityTarget().getText(), data, call);
    }

    private CommandResult executeDataGetBlock(McFunctionParser.Com_dataContext data, CommandCall call) {
        DataBlockTarget target = resolveDataBlock(data.position());
        int[] position = target.coordinates();
        ReferencedBlock block = target.block();
        String coordinates = position[0] + " " + position[1] + " " + position[2];
        if (block.blockEntityState() == ReferencedBlock.BlockEntityState.ABSENT) {
            throw new CommandExecutionException("方块 " + coordinates + " 不是方块实体");
        }
        if (block.blockEntityState() != ReferencedBlock.BlockEntityState.PRESENT
                || block.nbt() == null) {
            throw new CommandExecutionException("无法读取方块 " + coordinates + " 的方块实体 NBT");
        }
        return publishDataGet(block.nbt(), "block " + coordinates, data, call);
    }

    /** 解析 data block 目标并在需要时从调试服务端回读方块实体 NBT；返回的结果已写回游戏上下文。 */
    private DataBlockTarget resolveDataBlock(McFunctionParser.PositionContext position) {
        int[] coordinates = resolveBlockPosition(position);
        String dimension = source.dimension();
        ReferencedBlock block = context.block(dimension,
                coordinates[0], coordinates[1], coordinates[2]);
        if (block == null) {
            block = new ReferencedBlock(dimension,
                    coordinates[0], coordinates[1], coordinates[2],
                    null, null, Map.of(), ReferencedBlock.BlockEntityState.UNKNOWN, null);
            context.putBlock(block);
        }
        if (block.blockEntityState() == ReferencedBlock.BlockEntityState.UNKNOWN) {
            try {
                Optional<ReferencedBlock> loaded = serverCommandMirror.loadBlockEntity(
                        block.dimension(), block.x(), block.y(), block.z());
                if (loaded.isPresent()) {
                    ReferencedBlock fetched = loaded.get();
                    block = new ReferencedBlock(block.dimension(), block.x(), block.y(), block.z(),
                            block.type(), block.states(), block.typeChecks(),
                            fetched.blockEntityState(), fetched.nbt());
                    context.putBlock(block);
                }
            } catch (IOException exception) {
                throw new CommandExecutionException(EditorLocalization.t(
                        "Failed to sync game state from Minecraft server: %s", messageOf(exception)));
            }
        }
        return new DataBlockTarget(coordinates, block);
    }

    /**
     * 读取目标中的一个（且只能是一个）NBT 标签并返回 Java 版命令结果。
     * 没有 path 时结果为 1；有 path 时数值向下取整、字符串取 UTF-16 长度、
     * 复合标签/列表/数组取元素数量。scale 只接受数值标签，非数值直接失败。
     */
    private CommandResult publishDataGet(NbtCompound root, String targetLabel,
                                         McFunctionParser.Com_dataContext data, CommandCall call) {
        if (data.nbt_expr() == null) {
            listener.onData(targetLabel, root.copy(), call.location());
            return CommandResult.success(1);
        }
        NbtPath path = NbtPath.parse(data.nbt_expr().getText());
        List<NbtTag> values = path.get(root);
        if (values.isEmpty()) {
            throw new CommandExecutionException("data get 找不到路径 " + path.describe()
                    + "（" + targetLabel + "）");
        }
        if (values.size() != 1) {
            throw new CommandExecutionException("data get 的路径 " + path.describe()
                    + " 必须恰好选中一个标签，实际选中 " + values.size() + " 个");
        }
        NbtTag value = values.getFirst();
        if (data.NUMBER() != null) {
            if (!(value instanceof NbtScalar scalar) || scalar instanceof NbtString) {
                throw new CommandExecutionException("data get 的 scale 只能用于单个数值标签："
                        + path.describe());
            }
            double scaled = scalar.asDouble() * parseScale(data.NUMBER().getText());
            if (!Double.isFinite(scaled)) {
                throw new CommandExecutionException("data get 的缩放结果不是有限数");
            }
            listener.onData(path.describe(), value.copy(), call.location());
            return CommandResult.success(floorToInt(scaled));
        }
        int result = dataGetResult(value);
        listener.onData(path.describe(), value.copy(), call.location());
        return CommandResult.success(result);
    }

    private NbtCompound resolveSingleEntityTarget(McFunctionParser.EntityTargetContext target,
                                                   String command, CommandCall call) {
        String raw = target.getText();
        if (TargetSelector.isSelector(raw)) {
            List<TargetSelector.Target> targets = TargetSelector.select(raw, context.entityData(), source,
                    this::resolveEntityTypeTag, context.scoreboard(), context.teams());
            if (targets.isEmpty()) {
                throw reportEntityNotFound(raw, call);
            }
            if (targets.size() != 1) {
                throw new CommandExecutionException(command + " 需要恰好一个实体，目标选择器匹配了 "
                        + targets.size() + " 个：" + raw);
            }
            return targets.getFirst().entity();
        }
        String name = raw;
        if (target.STRING() != null) {
            try {
                name = NbtStrings.unquote(raw);
            } catch (RuntimeException exception) {
                throw new CommandExecutionException(command + " 的目标字符串无效：" + raw);
            }
        }
        List<NbtCompound> entities = context.entityData();
        UUID uuid = parseUuid(name);
        if (uuid != null) {
            NbtCompound found = findEntityByUuid(entities, uuid);
            if (found != null) return found;
        }
        UUID offline = offlinePlayerUuid(name);
        if (offline != null) {
            NbtCompound found = findEntityByUuid(entities, offline);
            if (found != null) return found;
        }
        List<NbtCompound> named = new ArrayList<>();
        for (NbtCompound entity : entities) {
            if (entityMatchesName(entity, name)) {
                named.add(entity);
            }
        }
        if (named.size() == 1) return named.getFirst();
        if (named.size() > 1) {
            throw new CommandExecutionException(command + " 目标名称不唯一：" + raw);
        }
        throw reportEntityNotFound(raw, call);
    }

    /** 目标不存在属于警告而不是命令错误：返回失败 0，不计入失败命令数，也不触发错误暂停。 */
    private TargetSelectionWarning reportEntityNotFound(String raw, CommandCall call) {
        listener.onWarning("没有找到实体：" + raw, call.location());
        return new TargetSelectionWarning();
    }

    private static UUID parseUuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static NbtCompound findEntityByUuid(List<NbtCompound> entities, UUID uuid) {
        for (NbtCompound entity : entities) {
            UUID candidate = entityUuid(entity);
            if (uuid.equals(candidate)) return entity;
        }
        return null;
    }

    private static boolean entityMatchesName(NbtCompound entity, String name) {
        if (entity.get("name") instanceof NbtString value && value.value().equals(name)) {
            return true;
        }
        if (!(entity.get("CustomName") instanceof NbtString custom)) {
            return false;
        }
        String value = custom.value();
        if (value.equals(name)) return true;
        if (value.length() >= 2 && (value.charAt(0) == '"' || value.charAt(0) == '\'')
                && value.charAt(value.length() - 1) == value.charAt(0)) {
            try {
                return NbtStrings.unquote(value).equals(name);
            } catch (RuntimeException ignored) {
                // 非法 JSON 文本组件按原始字符串比较。
            }
        }
        return false;
    }

    private static UUID offlinePlayerUuid(String name) {
        if (name == null || !name.matches("[A-Za-z0-9_]{3,16}")) {
            return null;
        }
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name)
                .getBytes(StandardCharsets.UTF_8));
    }

    private NbtTag resolveDataSource(McFunctionParser.DataSourceContext source, CommandCall call) {
        if (source.CH_VALUE() != null) {
            return SnbtParser.build(source.snbt()).copy();
        }
        if (source.CH_COMPUTE() != null) {
            return resolveComputeDataSource(source, call);
        }
        NbtCompound root = resolveDataSourceTarget(source, call);
        if (source.nbt_expr() == null) {
            if (source.CH_STRING() != null) {
                throw new CommandExecutionException("string 数据源需要字符串或数字标签的路径");
            }
            return root.copy();
        }
        NbtPath path = NbtPath.parse(source.nbt_expr().getText());
        List<NbtTag> tags = path.get(root);
        if (tags.isEmpty()) {
            throw new CommandExecutionException("数据源路径 " + path.describe() + " 没有选中任何标签");
        }
        if (tags.size() > 1) {
            throw new CommandExecutionException(
                    "数据源路径 " + path.describe() + " 选中了 " + tags.size() + " 个标签，需要恰好一个");
        }
        NbtTag found = tags.getFirst();
        if (source.CH_STRING() == null) {
            return found.copy();
        }
        String text;
        if (found instanceof NbtString string) {
            text = string.value();
        } else if (found instanceof NbtScalar scalar && !(found instanceof NbtString)) {
            // 26.3 的 string 数据源使用带类型后缀的 SNBT 文本（例如 5b、2.5f、8L）。
            text = scalar.toSnbt();
        } else {
            throw new CommandExecutionException("string 数据源必须是字符串或数字标签");
        }
        return sliceStringDataSource(source, text);
    }

    /** 解析 from/string 的 block、entity 或 storage 目标根标签；缺失的 storage 按空复合标签处理。 */
    private NbtCompound resolveDataSourceTarget(McFunctionParser.DataSourceContext source, CommandCall call) {
        if (source.KW_BLOCK() != null) {
            DataBlockTarget target = resolveDataBlock(source.position());
            int[] position = target.coordinates();
            String coordinates = position[0] + " " + position[1] + " " + position[2];
            ReferencedBlock block = target.block();
            if (block.blockEntityState() == ReferencedBlock.BlockEntityState.ABSENT) {
                throw new CommandExecutionException("方块 " + coordinates + " 不是方块实体");
            }
            if (block.blockEntityState() != ReferencedBlock.BlockEntityState.PRESENT
                    || block.nbt() == null) {
                throw new CommandExecutionException("无法读取方块 " + coordinates + " 的方块实体 NBT");
            }
            return block.nbt();
        }
        if (source.KW_ENTITY() != null) {
            return resolveSingleEntityTarget(source.entityTarget(), "data 数据源", call);
        }
        String storageId = source.resourceLocation().getText();
        NbtCompound root = context.storage().findRoot(storageId);
        return root == null ? new NbtCompound() : root;
    }

    private NbtString sliceStringDataSource(McFunctionParser.DataSourceContext source, String text) {
        List<TerminalNode> nums = source.NUMBER();
        int length = text.length();
        try {
            int start = nums.size() >= 1 ? Integer.parseInt(nums.get(0).getText()) : 0;
            int end = nums.size() >= 2 ? Integer.parseInt(nums.get(1).getText()) : length;
            if (start < 0) start += length;
            if (end < 0) end += length;
            if (start < 0 || start > length || end < 0 || end > length || start > end) {
                throw new CommandExecutionException(
                        "字符串切片下标无效：" + start + ".." + end + "（长度 " + length + "）");
            }
            return new NbtString(text.substring(start, end));
        } catch (NumberFormatException exception) {
            throw new CommandExecutionException("string 数据源的 start/end 必须是整数");
        }
    }

    /** data modify 的 compute 来源：provider 已在其他 compute 命令中支持；block/entity 目标按原版校验。 */
    private NbtTag resolveComputeDataSource(McFunctionParser.DataSourceContext source, CommandCall call) {
        if (source.KW_BLOCK() != null) {
            resolveBlockPosition(source.position());
        } else if (source.KW_ENTITY() != null) {
            resolveSingleEntityTarget(source.entityTarget(), "data modify compute entity", call);
        }
        NbtTag provider = SnbtParser.build(source.snbt());
        String kind = source.computeKind().getText();
        if (kind.equals("integer") || kind.equals("int")) {
            int value = NumericProviderEvaluator.integer(provider, context.storage());
            emitExecuteTrace(NumericProviderEvaluator.traceInteger(provider, context.storage(), value));
            return new NbtInt(value);
        }
        if (kind.equals("float")) {
            float value = NumericProviderEvaluator.floating(provider, context.storage());
            emitExecuteTrace(NumericProviderEvaluator.traceFloat(provider, context.storage(), value));
            return new NbtFloat(value);
        }
        throw new CommandExecutionException("data modify compute 的类型必须是 integer 或 float：" + kind);
    }

    private CommandResult executeCompute(McFunctionParser.Com_computeContext compute) {
        String kind = compute.computeKind().getText();
        NbtTag provider = SnbtParser.build(compute.snbt());
        if (kind.equals("integer") || kind.equals("int")) {
            if (compute.NUMBER() != null) {
                throw new CommandExecutionException("compute default integer 不接受 scale 参数");
            }
            int value = NumericProviderEvaluator.integer(provider, context.storage());
            emitExecuteTrace(NumericProviderEvaluator.traceInteger(provider, context.storage(), value));
            return CommandResult.success(value);
        }
        if (!kind.equals("float")) {
            throw new CommandExecutionException("compute default 的类型必须是 integer 或 float：" + kind);
        }
        double value = NumericProviderEvaluator.floating(provider, context.storage());
        emitExecuteTrace(NumericProviderEvaluator.traceFloat(provider, context.storage(), (float) value));
        if (compute.NUMBER() != null) {
            value *= parseScale(compute.NUMBER().getText());
        }
        if (!Double.isFinite(value)) throw new CommandExecutionException("compute float 的结果不是有限数");
        double floor = Math.floor(value);
        int result = floor >= Integer.MAX_VALUE ? Integer.MAX_VALUE
                : floor <= Integer.MIN_VALUE ? Integer.MIN_VALUE : (int) floor;
        return CommandResult.success(result);
    }

    /** 只识别格式完整的 `scoreboard objectives remove <objective>`；无效形状仍交给本地解析报错。 */
    private static String scoreboardObjectiveRemoveName(McFunctionParser.Com_scoreboardContext ctx) {
        if (ctx.KW_OBJECTIVES() == null) {
            return null;
        }
        List<McFunctionParser.ScoreArgContext> args = ctx.scoreArg();
        if (args.size() != 2 || !args.get(0).getText().equals("remove")) {
            return null;
        }
        return args.get(1).getText();
    }

    /** 服务端执行完成后只删除本地计分项；本地不存在时返回失败 0，不产生命令错误。 */
    private CommandResult removeLocalScoreboardObjective(String objective) {
        return context.scoreboard().removeObjective(objective)
                ? CommandResult.success(1) : CommandResult.failed();
    }

    private CommandResult executeScoreboard(McFunctionParser.Com_scoreboardContext ctx, CommandCall call) {
        List<String> args = new ArrayList<>();
        for (McFunctionParser.ScoreArgContext arg : ctx.scoreArg()) {
            args.add(arg.getText());
        }
        if (args.isEmpty()) {
            throw new CommandExecutionException("scoreboard 缺少子命令");
        }
        Scoreboard board = context.scoreboard();
        if (ctx.KW_OBJECTIVES() != null) {
            String action = args.get(0);
            if (action.equals("add")) {
                if (args.size() < 3 || args.size() > 4) {
                    throw new CommandExecutionException(
                            "scoreboard objectives add 需要 <objective> <criteria> [<displayName>]");
                }
                String name = args.get(1);
                if (!OBJECTIVE_NAME_PATTERN.matcher(name).matches()) {
                    throw new CommandExecutionException("记分项名称只能包含 -、+、.、_、A-Z、a-z、0-9：" + name);
                }
                String criteria = args.get(2);
                validateObjectiveCriteria(criteria);
                String displayName = args.size() == 4 ? args.get(3) : null;
                if (displayName != null) {
                    try {
                        SnbtParser.parse(displayName);
                    } catch (RuntimeException exception) {
                        throw new CommandExecutionException("记分项显示名不是有效的文本组件：" + displayName);
                    }
                }
                if (!board.addObjective(name, criteria, displayName)) {
                    throw new CommandExecutionException("记分项 " + name + " 已存在");
                }
                return CommandResult.success(1);
            }
            if (action.equals("remove")) {
                if (args.size() != 2) {
                    throw new CommandExecutionException("scoreboard objectives remove 需要名称");
                }
                return removeLocalScoreboardObjective(args.get(1));
            }
            if (action.equals("list")) {
                listener.onData("scoreboard objectives",
                        new NbtString(String.join(", ", board.objectiveNames())), call.location());
                return CommandResult.success(board.objectiveNames().size());
            }
            throw new CommandExecutionException("不支持的 scoreboard objectives 子命令：" + action);
        }

        String action = args.get(0);
        if (action.equals("operation")) {
            if (args.size() != 6) {
                throw new CommandExecutionException("scoreboard players operation 需要 target objective op source objective");
            }
            String targetObjective = args.get(2);
            String operation = args.get(3);
            String sourceObjective = args.get(5);
            if (!board.hasObjective(targetObjective) || !board.hasObjective(sourceObjective)) {
                throw new CommandExecutionException("scoreboard operation 的记分项不存在");
            }
            requireScoreboardOperation(operation);
            List<String> targets = resolveScoreHolders(args.get(1), call);
            List<String> sources = resolveScoreHolders(args.get(4), call);
            int total = 0;
            for (String target : targets) {
                ensureScore(board, target, targetObjective);
                for (String source : sources) {
                    ensureScore(board, source, sourceObjective);
                    int left = board.get(target, targetObjective);
                    int right = board.get(source, sourceObjective);
                    int value;
                    switch (operation) {
                        case "=" -> value = right;
                        case "+=" -> value = left + right;
                        case "-=" -> value = left - right;
                        case "*=" -> value = left * right;
                        case "/=" -> {
                            if (right == 0) {
                                throw new CommandExecutionException("scoreboard operation 除数为 0");
                            }
                            value = Math.floorDiv(left, right);
                        }
                        case "%=" -> {
                            if (right == 0) {
                                throw new CommandExecutionException("scoreboard operation 除数为 0");
                            }
                            value = Math.floorMod(left, right);
                        }
                        case "<" -> value = Math.min(left, right);
                        case ">" -> value = Math.max(left, right);
                        case "><" -> {
                            board.set(target, targetObjective, right);
                            board.set(source, sourceObjective, left);
                            value = board.get(target, targetObjective);
                        }
                        default -> throw new CommandExecutionException(
                                "不支持的 scoreboard operation：" + operation);
                    }
                    if (!operation.equals("><")) {
                        board.set(target, targetObjective, value);
                    }
                }
                total += board.get(target, targetObjective);
            }
            return CommandResult.success(total);
        }
        if (args.size() < 3) {
            throw new CommandExecutionException("scoreboard players " + action + " 需要目标与记分项");
        }
        String objective = args.get(2);
        if (!board.hasObjective(objective)) {
            throw new CommandExecutionException("记分项 " + objective + " 不存在");
        }
        if (action.equals("enable")) {
            if (args.size() != 3) {
                throw new CommandExecutionException(
                        "scoreboard players enable 需要 <targets> <objective>");
            }
            if (!"trigger".equals(board.criteria(objective))) {
                throw new CommandExecutionException(
                        "scoreboard players enable 只能用于 trigger 类型记分项：" + objective);
            }
            List<String> holders = resolveScoreHolders(args.get(1), call);
            int enabled = 0;
            for (String holder : holders) {
                if (board.enableTrigger(holder, objective)) {
                    enabled++;
                }
            }
            if (enabled == 0) {
                listener.onWarning(
                        "没有发生变化：记分项 " + objective + " 的触发器已经启用", call.location());
                return CommandResult.failed();
            }
            return CommandResult.success(enabled);
        }
        if (action.equals("set")) {
            if (args.size() != 4) {
                throw new CommandExecutionException("scoreboard players set 需要 <targets> <objective> <score>");
            }
            int operand = parseScoreInt(args.get(3));
            List<String> holders = resolveScoreHolders(args.get(1), call);
            for (String holder : holders) board.set(holder, objective, operand);
            return CommandResult.success(1);
        }
        if (action.equals("reset")) {
            List<String> holders = resolveScoreHolders(args.get(1), call);
            for (String holder : holders) board.reset(holder, objective);
            return CommandResult.success(holders.size());
        }
        if (action.equals("add") || action.equals("remove")) {
            if (args.size() != 4) {
                throw new CommandExecutionException("scoreboard players " + action + " 需要整数分数");
            }
            int operand = parseScoreInt(args.get(3));
            if (operand < 0) {
                throw new CommandExecutionException(
                        "scoreboard players " + action + " 的分数不能为负数：" + args.get(3));
            }
            List<String> holders = resolveScoreHolders(args.get(1), call);
            for (String holder : holders) {
                int current = board.get(holder, objective) == null ? 0 : board.get(holder, objective);
                int value = action.equals("add")
                        ? clampScore((long) current + operand)
                        : clampScore((long) current - operand);
                board.set(holder, objective, value);
            }
            return CommandResult.success(1);
        }
        if (action.equals("get")) {
            String holder = resolveSingleScoreHolder(args.get(1), call);
            Integer score = board.get(holder, objective);
            if (score == null) {
                throw new CommandExecutionException(holder + " 没有记分项 " + objective + " 的分数");
            }
            listener.onData("scoreboard " + holder + " " + objective, new NbtInt(score), call.location());
            return CommandResult.success(score);
        }
        throw new CommandExecutionException("不支持的 scoreboard players 子命令：" + action);
    }

    /** 校验 Java 版记分项准则：简单准则、统计复合准则；队伍准则先接受合法颜色并标 TODO。 */
    private static void validateObjectiveCriteria(String criteria) {
        if (SIMPLE_CRITERIA.contains(criteria)) return;
        if (TEAM_CRITERIA_PATTERN.matcher(criteria).matches()) {
            // TODO: 队伍颜色击杀/被杀事件的自动计分行为尚未模拟，目前只保存准则并接受合法语法。
            return;
        }
        if (STATS_CRITERIA_PATTERN.matcher(criteria).matches()) {
            // TODO: 统计信息事件（挖掘/击杀/合成等）的自动同步尚未模拟，目前只保存准则。
            return;
        }
        throw new CommandExecutionException("无效的记分板准则：" + criteria);
    }

    private List<String> resolveScoreHolders(String raw, CommandCall call) {
        if ("*".equals(raw)) {
            List<String> all = context.scoreboard().allHolders();
            if (all.isEmpty()) throw new CommandExecutionException("没有可操作的分数持有者：*");
            return all;
        }
        if (!TargetSelector.isSelector(raw)) return List.of(raw);
        List<String> keys = new ArrayList<>();
        for (TargetSelector.Target target : requireTargets(raw, call)) keys.add(scoreHolderKey(target));
        return keys;
    }

    private String resolveSingleScoreHolder(String raw, CommandCall call) {
        if ("*".equals(raw)) {
            throw new CommandExecutionException("Java 版该分数持有者命令只允许指定一个持有者，* 无效");
        }
        List<String> holders = resolveScoreHolders(raw, call);
        if (holders.isEmpty()) throw new CommandExecutionException("目标选择器没有选中任何实体：" + raw);
        if (holders.size() != 1) {
            throw new CommandExecutionException("该记分板命令需要目标选择器恰好选中一个实体：" + raw
                    + "（实际选中 " + holders.size() + " 个）");
        }
        return holders.getFirst();
    }

    /** 实体记分板持有者键：UUID 的字符串形式；没有 UUID 时使用稳定的 @e[列表下标] 键。 */
    public static String scoreHolderKey(TargetSelector.Target target) {
        UUID uuid = entityUuid(target.entity());
        if (uuid != null) return uuid.toString();
        return "@e[" + target.index() + "]";
    }

    private static int parseScoreInt(String raw) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException exception) {
            throw new CommandExecutionException("分数必须是 32 位整数：" + raw);
        }
    }

    private static int clampScore(long value) {
        return (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, value));
    }

    private static void requireScoreboardOperation(String operation) {
        switch (operation) {
            case "=", "+=", "-=", "*=", "/=", "%=", "<", ">", "><" -> {
            }
            default -> throw new CommandExecutionException(
                    "不支持的 scoreboard operation：" + operation);
        }
    }

    private static void ensureScore(Scoreboard board, String holder, String objective) {
        if (board.get(holder, objective) == null) {
            board.set(holder, objective, 0);
        }
    }

    private CommandResult executeFunction(McFunctionParser.Com_functionContext function, CommandCall call) {
        String name = function.functionTarget().getText();
        NbtCompound macroArguments = resolveMacroArguments(function.functionArguments(), call);
        List<String> targets = resolveFunctionTargets(name);
        boolean stopAtFirstResult = stopFunctionSequenceAtFirstResult;
        boolean previousStopMode = stopFunctionSequenceAtFirstResult;
        stopFunctionSequenceAtFirstResult = false;
        try {
            return invokeFunctionTargets(targets, macroArguments, call, stopAtFirstResult);
        } finally {
            stopFunctionSequenceAtFirstResult = previousStopMode;
        }
    }

    /** 解析 function 命令的参数：直接 SNBT 复合标签，或 with storage/entity 的 NBT 复合标签。 */
    private NbtCompound resolveMacroArguments(McFunctionParser.FunctionArgumentsContext arguments,
                                              CommandCall call) {
        if (arguments == null) {
            return null;
        }
        if (arguments.KW_WITH() != null) {
            if (arguments.KW_ENTITY() != null) {
                NbtCompound entity = resolveSingleEntityTarget(
                        arguments.entityTarget(), "function 宏参数", call);
                return macroCompound(entity, arguments.nbt_expr());
            }
            String storageId = arguments.resourceLocation().getText();
            NbtCompound root = context.storage().findRoot(storageId);
            if (root == null) {
                throw new CommandExecutionException("storage " + storageId + " 不存在，无法传递宏参数");
            }
            return macroCompound(root, arguments.nbt_expr());
        }
        NbtTag direct = SnbtParser.build(arguments.snbt());
        if (!(direct instanceof NbtCompound compound)) {
            throw new CommandExecutionException(
                    "function 的直接参数必须是复合标签 SNBT，实际为 " + direct.toSnbt());
        }
        return compound.copy();
    }

    private static NbtCompound macroCompound(NbtCompound root,
                                             McFunctionParser.Nbt_exprContext pathExpression) {
        if (pathExpression == null) {
            return root.copy();
        }
        NbtPath path = NbtPath.parse(pathExpression.getText());
        List<NbtTag> values = path.get(root);
        if (values.size() != 1) {
            throw new CommandExecutionException(
                    "宏参数路径 " + path.describe() + " 需要恰好选中一个复合标签，实际选中 "
                            + values.size() + " 个");
        }
        if (!(values.getFirst() instanceof NbtCompound compound)) {
            throw new CommandExecutionException(
                    "宏参数必须是复合标签，实际为 " + values.getFirst().toSnbt());
        }
        return compound.copy();
    }

    /** 把单个函数或 #函数标签 展开为按首次出现顺序去重的函数 id 列表。 */
    private List<String> resolveFunctionTargets(String name) {
        if (!name.startsWith("#")) {
            return List.of(name);
        }
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        collectFunctionTag(name.substring(1), ordered, new LinkedHashSet<>());
        return new ArrayList<>(ordered);
    }

    /** 数据包入口标签：根标签文件不存在时返回空，其他解析/引用错误仍按标签语义报错。 */
    private List<String> resolveEntryTagTargets(String tagId) {
        List<FunctionRepository.TagEntry> entries;
        try {
            entries = repository.loadTagIfPresent(tagId);
        } catch (IOException exception) {
            throw new CommandExecutionException("无法加载函数标签 #" + tagId + "：" + messageOf(exception));
        }
        if (entries == null) {
            return List.of();
        }
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        Set<String> visiting = new LinkedHashSet<>();
        visiting.add(tagId);
        try {
            collectFunctionTagEntries(tagId, entries, ordered, visiting);
        } finally {
            visiting.remove(tagId);
        }
        return new ArrayList<>(ordered);
    }

    private void collectFunctionTag(String tagId, LinkedHashSet<String> ordered, Set<String> visiting) {
        if (!visiting.add(tagId)) {
            throw new CommandExecutionException("函数标签循环引用：#" + tagId);
        }
        try {
            List<FunctionRepository.TagEntry> entries;
            try {
                entries = repository.loadTag(tagId);
            } catch (IOException exception) {
                throw new CommandExecutionException("无法加载函数标签 #" + tagId + "：" + messageOf(exception));
            }
            collectFunctionTagEntries(tagId, entries, ordered, visiting);
        } finally {
            visiting.remove(tagId);
        }
    }

    private void collectFunctionTagEntries(String tagId, List<FunctionRepository.TagEntry> entries,
                                           LinkedHashSet<String> ordered, Set<String> visiting) {
        if (entries == null) {
            return;
        }
        for (FunctionRepository.TagEntry entry : entries) {
            if (entry.tagReference()) {
                try {
                    collectFunctionTag(entry.id().substring(1), ordered, visiting);
                } catch (CommandExecutionException exception) {
                    if (entry.required()) {
                        throw exception;
                    }
                }
            } else {
                try {
                    repository.loadFunction(entry.id());
                    ordered.add(entry.id());
                } catch (IOException exception) {
                    if (entry.required()) {
                        throw new CommandExecutionException(
                                "函数标签 #" + tagId + " 引用的函数不存在：" + entry.id());
                    }
                }
            }
        }
    }

    /**
     * 直接 /function 调用多个函数时全部按顺序执行，返回所有非 Void 返回值之和；
     * stopAtFirstResult（return run 或 execute if function 的内部模式）时在首个非 Void 结果处停止。
     */
    private CommandResult invokeFunctionTargets(List<String> targets, NbtCompound macroArguments,
                                                CommandCall call, boolean stopAtFirstResult) {
        if (targets.isEmpty()) {
            return CommandResult.voidResult();
        }
        if (targets.size() == 1) {
            consumeCommandFork();
            return invokeFunction(targets.getFirst(), macroArguments, call);
        }
        boolean anyResult = false;
        int sum = 0;
        String lastError = null;
        List<String> recognitionErrors = new ArrayList<>();
        for (String functionId : targets) {
            consumeCommandFork();
            CommandResult result;
            try {
                result = invokeFunction(functionId, macroArguments, call);
            } catch (FunctionRecognitionException exception) {
                // 标签中某个函数无法识别时只跳过该函数，其他目标仍按顺序执行。
                recognitionErrors.add(exception.getMessage());
                continue;
            }
            if (!result.hasResult()) {
                continue;
            }
            if (stopAtFirstResult) {
                if (!recognitionErrors.isEmpty()) {
                    return CommandResult.failure(String.join("\n", recognitionErrors));
                }
                return result;
            }
            anyResult = true;
            sum += result.result();
            if (result.error() != null) {
                lastError = result.error();
            }
        }
        if (!recognitionErrors.isEmpty()) {
            if (lastError != null) {
                recognitionErrors.add(lastError);
            }
            return CommandResult.failure(String.join("\n", recognitionErrors));
        }
        if (!anyResult) {
            return CommandResult.voidResult();
        }
        return lastError == null ? CommandResult.success(sum) : CommandResult.failure(lastError);
    }

    /** RedTrace 把函数标签多目标调用以及 execute as/at 的每个目标分支建模为命令上下文。 */
    private void consumeCommandFork() {
        if (commandForkBudget <= 0) {
            throw new SimulationLimitException(
                    "命令上下文数量超过 max_command_forks 上限 " + commandForkLimit
                            + "（仅在函数标签多目标调用与 execute as/at/positioned as 分支中建模）");
        }
        commandForkBudget--;
    }

    /** 加载并执行单个函数；宏函数按运行时传入的复合标签替换占位符后再解析。 */
    private CommandResult invokeFunction(String functionId, NbtCompound macroArguments, CommandCall call) {
        int nextDepth = call.depth() + 1;
        if (nextDepth > options.maxFunctionDepth()) {
            throw new SimulationLimitException(
                    "函数递归深度超过上限 " + options.maxFunctionDepth() + "：调用 " + functionId);
        }

        LoadedFunction definition;
        Path definitionPath;
        try {
            definition = repository.loadFunction(functionId);
            definitionPath = repository.location(functionId);
        } catch (IOException exception) {
            throw new FunctionRecognitionException(
                    "无法加载函数 " + functionId + "：" + messageOf(exception),
                    recognitionLocation(null, functionId, 1));
        }

        ParsedFunction parsed;
        try {
            parsed = prepare(definition, macroArguments);
        } catch (FunctionParseException exception) {
            int line = exception.getDiagnostics().isEmpty()
                    ? 1 : exception.getDiagnostics().getFirst().line();
            throw new FunctionRecognitionException(
                    "函数 " + functionId + " 无法解析：" + exception.getMessage(),
                    recognitionLocation(definitionPath, functionId, line));
        } catch (CommandExecutionException exception) {
            // 宏函数缺少参数等识别问题同样让整个函数不被执行。
            throw new FunctionRecognitionException(exception.getMessage(),
                    recognitionLocation(definitionPath, functionId, 1));
        }
        if (definitionPath != null) {
            if (macroArguments != null && hasMacroLines(definition.content())) {
                lastMacroArgumentsByFile.put(definitionPath, macroArguments.copy());
            } else {
                lastMacroArgumentsByFile.remove(definitionPath);
            }
        }
        return executeParsed(parsed, nextDepth);
    }

    private static SourceLocation recognitionLocation(Path definitionPath, String functionId, int line) {
        return new SourceLocation(
                definitionPath == null ? functionId : definitionPath.toString(), Math.max(1, line));
    }

    /**
     * execute 两阶段语义：先为所有上下文处理完子命令和条件/store，再执行 run/stores。
     * execute 命令执行期间（包括 if/unless function 条件中的命令与 run 调用的函数体）
     * 镜像叶子命令时需要保留 as/at/positioned 上下文，结束后恢复外层上下文。
     */
    private CommandResult executeExecute(McFunctionParser.Com_executeContext execute, CommandCall call) {
        TargetSelector.Source initialSource = source;
        int initialAtEntityIndex = executeAtEntityIndex;
        boolean initialPositionOverridden = executePositionOverridden;
        String initialExecutorUuid = entityUuidTextAt(initialSource.executorIndex());
        String initialAtUuid = entityUuidTextAt(initialAtEntityIndex);
        int previousExecuteContextDepth = executeContextDepth;
        executeContextDepth++;
        try {
            return executeExecuteInContext(execute, call, initialSource);
        } finally {
            source = rebindSource(initialSource, initialExecutorUuid);
            executeAtEntityIndex = rebindEntityIndex(initialAtUuid, initialAtEntityIndex);
            executePositionOverridden = initialPositionOverridden
                    || (initialAtEntityIndex >= 0 && executeAtEntityIndex < 0);
            executeContextDepth = previousExecuteContextDepth;
        }
    }

    private CommandResult executeExecuteInContext(McFunctionParser.Com_executeContext execute,
                                                   CommandCall call,
                                                   TargetSelector.Source initialSource) {
        String initialExecutorUuid = entityUuidTextAt(initialSource.executorIndex());
        List<ExecutePlan> plans = new ArrayList<>();
        List<DeferredAsTrace> deferredAs = new ArrayList<>();
        try {
            planExecute(execute, 0, new ArrayList<>(), plans, call, deferredAs);
        } catch (RuntimeException exception) {
            resolveDeferredAsTraces(deferredAs);
            throw exception;
        }
        if (execute.finalCondition() != null) {
            List<CommandResult> results = new ArrayList<>();
            List<List<StoreOperation>> pendingStores = new ArrayList<>();
            List<int[]> pendingValues = new ArrayList<>();
            List<ExecuteTrace> previousTraceNodes = activeTraceNodes;
            try {
                for (ExecutePlan plan : plans) {
                    if (plan.immediateResult() != null) {
                        results.add(plan.immediateResult());
                        continue;
                    }
                    applyExecutePlan(plan);
                    activeTraceNodes = plan.traceNodes();
                    McFunctionParser.FinalConditionContext finalCondition = execute.finalCondition();
                    ConditionResult outcome = evaluateTerminalConditionForTrace(finalCondition.terminalCondition(), call,
                            finalCondition.KW_UNLESS() != null);
                    boolean unless = finalCondition.KW_UNLESS() != null;
                    boolean holds = unless ? !outcome.matches() : outcome.matches();
                    if (outcome.unavailable()) holds = false;
                    CommandResult result = holds
                            ? CommandResult.success(unless ? 1 : outcome.resultCount())
                            : CommandResult.conditionFalse();
                    pendingStores.add(plan.stores());
                    pendingValues.add(new int[]{result.success() ? 1 : 0, result.result()});
                    results.add(result);
                }
            } finally {
                source = rebindSource(initialSource, initialExecutorUuid);
                activeTraceNodes = previousTraceNodes;
                resolveDeferredAsTraces(deferredAs);
            }
            for (int i = 0; i < pendingStores.size(); i++) {
                applyStores(pendingStores.get(i), pendingValues.get(i)[0], pendingValues.get(i)[1]);
            }
            return aggregateResults(results);
        }

        if (execute.command() == null) {
            throw new CommandExecutionException("execute 缺少 run 或结尾条件子命令");
        }
        List<CommandResult> results = new ArrayList<>();
        ReturnSignal returned = null;
        try {
            boolean directFunctionCall = execute.command() != null
                    && execute.command().com_function() != null;
            int functionBranchTotal = 0;
            if (directFunctionCall) {
                for (ExecutePlan plan : plans) {
                    if (plan.immediateResult() == null) {
                        functionBranchTotal++;
                    }
                }
            }
            int functionBranchIndex = 0;
            for (ExecutePlan plan : plans) {
                if (plan.immediateResult() != null) {
                    results.add(plan.immediateResult());
                    continue;
                }
                applyExecutePlan(plan);
                CommandResult inner;
                ReturnSignal returnSignal = null;
                List<ExecuteTrace> previousTraceNodes = activeTraceNodes;
                List<ExecuteTrace> innerTrace = new ArrayList<>();
                activeTraceNodes = innerTrace;
                try {
                    if (directFunctionCall) {
                        functionBranchIndex++;
                        List<ExecuteTrace> branchTraces = executeBranchTraceSnapshot(
                                execute, call, previousTraceNodes, plan, deferredAs,
                                functionBranchIndex, functionBranchTotal);
                        listener.beforeExecuteBranch(new ExecuteBranchCall(call,
                                functionBranchIndex, functionBranchTotal,
                                executeBranchCallerLabel(source)), branchTraces);
                    }
                    inner = executeCommand(execute.command(), call);
                } catch (ReturnSignal signal) {
                    // execute store ... run return ...：先按 return 自身的 success/result 完成外层存储，
                    // 再把同一个提前返回信号继续传给所在函数，函数仍然立刻结束。
                    returnSignal = signal;
                    inner = signal.result;
                } catch (CommandExecutionException | IncorrectOperationException
                         | DataDoesNotExistException | IllegalArgumentException exception) {
                    inner = CommandResult.failure(messageOf(exception));
                } catch (TargetSelectionWarning ignored) {
                    inner = CommandResult.failed();
                } finally {
                    activeTraceNodes = previousTraceNodes;
                }
                List<ExecuteTrace> runChildren = new ArrayList<>(innerTrace);
                runChildren.add(ExecuteTrace.leaf("运行命令：" + originalCommandText(call.command(), execute.command())));
                runChildren.add(ExecuteTrace.leaf("执行结果：" + resultSummary(inner)
                        + (returnSignal != null ? "（return 立即结束当前函数）" : "")));
                plan.traceNodes().add(new ExecuteTrace("run 子命令", runChildren));
                if (inner.hasResult()) {
                    applyStores(plan.stores(), inner.success() ? 1 : 0, inner.result());
                }
                if (returnSignal != null) {
                    returned = returnSignal;
                    break;
                }
                results.add(inner);
            }
        } finally {
            source = rebindSource(initialSource, initialExecutorUuid);
            resolveDeferredAsTraces(deferredAs);
        }
        if (returned != null) throw returned;
        return aggregateResults(results);
    }

    private String executeBranchCallerLabel(TargetSelector.Source source) {
        int index = source.executorIndex();
        if (index < 0 || index >= context.entityData().size()) {
            return "@s";
        }
        NbtCompound entity = context.entityData().get(index);
        UUID uuid = entityUuid(entity);
        if (uuid != null) {
            return uuid.toString();
        }
        if (entity.get("id") instanceof NbtString id) {
            return id.value();
        }
        return "[" + index + "]";
    }

    /**
     * 在函数分支真正执行前生成 execute 执行树快照：把当前分支持有的待选 run 节点临时加入
     * 真实跟踪树，解析 as 分支的延迟节点后复制一份给调试界面；随后立即移除待选节点，
     * 因此最终命令执行树仍只包含真实执行过的分支结果。
     */
    private List<ExecuteTrace> executeBranchTraceSnapshot(
            McFunctionParser.Com_executeContext execute, CommandCall call,
            List<ExecuteTrace> commandTrace, ExecutePlan plan,
            List<DeferredAsTrace> deferredAs, int index, int total) {
        ExecuteTrace pendingRun = new ExecuteTrace("run 子命令", List.of(
                ExecuteTrace.leaf("待执行命令："
                        + originalCommandText(call.command(), execute.command())),
                ExecuteTrace.leaf("等待选择：i 步入 / s 步进")));
        List<ExecuteTrace> planTrace = plan.traceNodes();
        int pendingIndex = planTrace.size();
        planTrace.add(pendingRun);
        try {
            resolveDeferredAsTraces(deferredAs);
            List<ExecuteTrace> children = List.copyOf(commandTrace);
            if (children.isEmpty()) {
                return List.of();
            }
            return List.of(new ExecuteTrace(
                    "execute 执行中：函数调用分支 " + index + "/" + total, children));
        } finally {
            planTrace.remove(pendingIndex);
        }
    }

    private record ExecutePlan(TargetSelector.Source source, List<StoreOperation> stores,
                               CommandResult immediateResult, List<ExecuteTrace> traceNodes,
                               int atEntityIndex, boolean positionOverridden,
                               String executorUuid, String atEntityUuid) {
    }

    /** 重新应用计划：按 UUID 重新定位执行者与 at 实体，避免其他分支 kill 后下标错位。 */
    private void applyExecutePlan(ExecutePlan plan) {
        source = rebindSource(plan.source(), plan.executorUuid());
        executeAtEntityIndex = rebindEntityIndex(plan.atEntityUuid(), plan.atEntityIndex());
        executePositionOverridden = plan.positionOverridden()
                || (plan.atEntityIndex() >= 0 && executeAtEntityIndex < 0);
    }

    private ExecutePlan executePlanSnapshot(TargetSelector.Source planSource, List<StoreOperation> stores,
                                            CommandResult immediateResult, List<ExecuteTrace> traceNodes) {
        return new ExecutePlan(planSource, stores, immediateResult, traceNodes,
                executeAtEntityIndex, executePositionOverridden,
                entityUuidTextAt(planSource.executorIndex()),
                entityUuidTextAt(executeAtEntityIndex));
    }

    /**
     * 只处理 execute 的子命令并生成上下文计划，不执行 run。
     * 先为所有分支求值条件、选择器和 store，随后调用方才会执行 run。
     */
    private void planExecute(McFunctionParser.Com_executeContext execute, int start,
                             List<StoreOperation> stores, List<ExecutePlan> plans, CommandCall call,
                             List<DeferredAsTrace> deferredAs) {
        List<McFunctionParser.ExecPartContext> parts = execute.execPart();
        for (int i = start; i < parts.size(); i++) {
            McFunctionParser.ExecPartContext part = parts.get(i);
            if (part.condition() != null) {
                ConditionResult outcome = evaluateConditionForTrace(part.condition(), call, part.KW_UNLESS() != null);
                boolean holds = part.KW_UNLESS() == null ? outcome.matches() : !outcome.matches();
                if (outcome.unavailable()) holds = false;
                if (!holds) {
                    emitExecuteTrace(ExecuteTrace.leaf("分支执行中断：后续子命令不执行"));
                    plans.add(executePlanSnapshot(source, List.of(),
                            CommandResult.conditionFalse(), activeTraceNodes));
                    return;
                }
            } else if (part.KW_STORE() != null) {
                StoreOperation store = parseStore(part, call);
                stores.add(store);
                emitExecuteTrace(ExecuteTrace.leaf("store 子命令：" + describeStore(store)));
            } else if ((part.KW_AS() != null || part.KW_AT() != null)
                    && part.KW_POSITIONED() == null) {
                boolean at = part.KW_AS() == null;
                String raw = part.targetSelector().getText();
                List<TargetSelector.Target> targets;
                try {
                    targets = requireTargets(raw, call);
                } catch (TargetSelectionWarning warning) {
                    if (at) {
                        emitExecuteTrace(ExecuteTrace.leaf("at 子命令：" + raw + "，匹配 0 个实体"));
                        emitExecuteTrace(ExecuteTrace.leaf("分支执行中断：后续子命令不执行"));
                    } else {
                        emitExecuteTrace(new ExecuteTrace("as 子命令：" + raw + "，匹配 0 个实体",
                                List.of(ExecuteTrace.leaf("分支执行中断：后续子命令不执行"))));
                    }
                    throw warning;
                }
                TargetSelector.Source previousSource = source;
                int previousAtEntityIndex = executeAtEntityIndex;
                boolean previousPositionOverridden = executePositionOverridden;
                if (at) {
                    emitExecuteTrace(ExecuteTrace.leaf("at 子命令：" + raw
                            + "，匹配 " + targets.size() + " 个实体"));
                    try {
                        for (TargetSelector.Target target : targets) {
                            consumeCommandFork();
                            double[] position = TargetSelector.position(target.entity());
                            double[] rotation = TargetSelector.rotation(target.entity());
                            source = previousSource.withPosition(position[0], position[1], position[2])
                                    .withRotation(rotation[0], rotation[1]);
                            executeAtEntityIndex = target.index();
                            executePositionOverridden = false;
                            planExecute(execute, i + 1, new ArrayList<>(stores), plans, call, deferredAs);
                        }
                    } finally {
                        source = previousSource;
                        executeAtEntityIndex = previousAtEntityIndex;
                        executePositionOverridden = previousPositionOverridden;
                    }
                    return;
                }
                List<ExecuteTrace> parentTrace = activeTraceNodes;
                int placeholderIndex = parentTrace.size();
                parentTrace.add(ExecuteTrace.leaf(""));
                DeferredAsTrace deferred = new DeferredAsTrace(
                        "as 子命令：" + raw + "，匹配 " + targets.size() + " 个实体",
                        parentTrace, placeholderIndex);
                deferredAs.add(deferred);
                try {
                    for (TargetSelector.Target target : targets) {
                        consumeCommandFork();
                        source = previousSource.withExecutor(target.index());
                        List<ExecuteTrace> branchTrace = new ArrayList<>();
                        List<ExecuteTrace> previousTraceNodes = activeTraceNodes;
                        activeTraceNodes = branchTrace;
                        try {
                            planExecute(execute, i + 1, new ArrayList<>(stores), plans, call, deferredAs);
                        } finally {
                            activeTraceNodes = previousTraceNodes;
                        }
                        deferred.branches().add(new AsTraceBranch(target, branchTrace));
                    }
                } finally {
                    source = previousSource;
                    executeAtEntityIndex = previousAtEntityIndex;
                    executePositionOverridden = previousPositionOverridden;
                }
                return;
            } else if (part.KW_POSITIONED() != null) {
                if (part.position() != null) {
                    List<McFunctionParser.CoordinateContext> coordinates = part.position().coordinate();
                    double x = resolveCoordinate(coordinates.get(0), source.x());
                    double y = resolveCoordinate(coordinates.get(1), source.y());
                    double z = resolveCoordinate(coordinates.get(2), source.z());
                    source = source.withPosition(x, y, z);
                    executePositionOverridden = true;
                    emitExecuteTrace(ExecuteTrace.leaf("positioned 子命令："
                            + originalCommandText(call.command(), part.position())));
                } else {
                    String raw = part.targetSelector().getText();
                    List<TargetSelector.Target> targets;
                    try {
                        targets = requireTargets(raw, call);
                    } catch (TargetSelectionWarning warning) {
                        emitExecuteTrace(ExecuteTrace.leaf(
                                "positioned as 子命令：" + raw + "，匹配 0 个实体"));
                        emitExecuteTrace(ExecuteTrace.leaf("分支执行中断：后续子命令不执行"));
                        throw warning;
                    }
                    emitExecuteTrace(ExecuteTrace.leaf("positioned as 子命令：" + raw
                            + "，匹配 " + targets.size() + " 个实体"));
                    TargetSelector.Source previousSource = source;
                    int previousAtEntityIndex = executeAtEntityIndex;
                    boolean previousPositionOverridden = executePositionOverridden;
                    try {
                        // positioned as 只改变执行位置：不改变 @s 执行者，也不改变维度；
                        // 所有目标位置先形成命令上下文分支，后续子命令和 run 最后才执行。
                        for (TargetSelector.Target target : targets) {
                            consumeCommandFork();
                            double[] position = TargetSelector.position(target.entity());
                            source = previousSource.withPosition(position[0], position[1], position[2]);
                            executeAtEntityIndex = previousAtEntityIndex;
                            executePositionOverridden = true;
                            planExecute(execute, i + 1, new ArrayList<>(stores), plans, call, deferredAs);
                        }
                    } finally {
                        source = previousSource;
                        executeAtEntityIndex = previousAtEntityIndex;
                        executePositionOverridden = previousPositionOverridden;
                    }
                    return;
                }
            } else if (part.KW_IN() != null) {
                String targetId = ReferencedBlock.normalizeDimension(part.dimensionId().getText());
                DimensionDefinition target = context.dimension(targetId);
                if (target == null) {
                    throw new CommandExecutionException("未知维度：" + targetId);
                }
                DimensionDefinition current = context.dimension(source.dimension());
                double currentScale = current == null ? 1.0 : current.coordinateScale();
                double scale = currentScale / target.coordinateScale();
                double x = source.x() * scale;
                double z = source.z() * scale;
                source = source.withDimension(targetId).withPosition(x, source.y(), z);
                emitExecuteTrace(ExecuteTrace.leaf("in 子命令：" + targetId
                        + "，坐标缩放 " + coordinateText(scale)));
            } else if (part.COM_SUMMON() != null) {
                String entityType = normalizedEntityType(part.entityType().getText());
                double x = source.x();
                double y = source.y();
                double z = source.z();
                int entityIndex = summonEntity(entityType, x, y, z, null, null);
                source = source.withExecutor(entityIndex);
                UUID uuid = entityUuid(context.entityData().get(entityIndex));
                emitExecuteTrace(ExecuteTrace.leaf("summon 子命令：" + entityType
                        + "，位置 " + coordinateText(x) + " " + coordinateText(y)
                        + " " + coordinateText(z) + "，UUID " + uuid));
            } else {
                throw new CommandExecutionException("不支持的 execute 子命令：" + part.getText());
            }
        }
        plans.add(executePlanSnapshot(source, List.copyOf(stores), null, activeTraceNodes));
    }

    private record AsTraceBranch(TargetSelector.Target target, List<ExecuteTrace> traceNodes) {
    }

    private record DeferredAsTrace(String label, List<ExecuteTrace> parentTrace, int index,
                                   List<AsTraceBranch> branches) {
        DeferredAsTrace(String label, List<ExecuteTrace> parentTrace, int index) {
            this(label, parentTrace, index, new ArrayList<>());
        }
    }

    /**
     * as 节点在规划阶段先占位，等所有分支完成规划并执行 run 后，再自底向上组装：
     * 每个调用者节点包含该分支的后续子命令和 run 结果，UUID 作为可跳转目标。
     */
    private static void resolveDeferredAsTraces(List<DeferredAsTrace> deferredAs) {
        for (int i = deferredAs.size() - 1; i >= 0; i--) {
            DeferredAsTrace deferred = deferredAs.get(i);
            List<ExecuteTrace> callers = new ArrayList<>();
            for (AsTraceBranch branch : deferred.branches()) {
                UUID uuid = entityUuid(branch.target().entity());
                String label = uuid == null ? fallbackEntityTraceLabel(branch.target()) : uuid.toString();
                callers.add(new ExecuteTrace(label, branch.traceNodes(),
                        uuid == null ? null : uuid.toString()));
            }
            deferred.parentTrace().set(deferred.index(),
                    new ExecuteTrace(deferred.label(), callers));
        }
    }

    private static String fallbackEntityTraceLabel(TargetSelector.Target target) {
        if (target.entity().get("id") instanceof NbtString id) {
            return id.value();
        }
        return "[" + target.index() + "]";
    }

    private static CommandResult aggregateResults(List<CommandResult> results) {
        boolean anyResult = false;
        boolean allSuccess = true;
        boolean allConditionFalse = true;
        long resultSum = 0;
        String firstError = null;
        for (CommandResult result : results) {
            if (!result.hasResult()) continue;
            anyResult = true;
            if (!result.conditionFalseResult()) allConditionFalse = false;
            if (result.success()) {
                resultSum += result.result();
            } else {
                allSuccess = false;
                if (firstError == null && result.error() != null) firstError = result.error();
            }
        }
        if (!anyResult) return CommandResult.voidResult();
        if (allSuccess) {
            int result = resultSum > Integer.MAX_VALUE ? Integer.MAX_VALUE
                    : resultSum < Integer.MIN_VALUE ? Integer.MIN_VALUE : (int) resultSum;
            return CommandResult.success(result);
        }
        if (allConditionFalse) return CommandResult.conditionFalse();
        return firstError != null ? CommandResult.failure(firstError) : CommandResult.failed();
    }
    private double resolveCoordinate(McFunctionParser.CoordinateContext coordinate, double current) {
        if (coordinate.TILDE() != null) {
            if (coordinate.NUMBER() == null) return current;
            return current + parseCoordinateNumber(coordinate.NUMBER().getText());
        }
        return parseCoordinateNumber(coordinate.getText());
    }

    private static double parseCoordinateNumber(String text) {
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException exception) {
            throw new CommandExecutionException("execute positioned 的坐标无效：" + text);
        }
    }

    /** execute as/at 的每个目标生成一个命令上下文分支；@s 与位置随分支来源变化。 */
    private void emitExecuteTrace(ExecuteTrace node) {
        if (activeTraceNodes != null) {
            activeTraceNodes.add(node);
        }
    }

    /** 用语法树 token 在原始命令中的下标截取，保留用户输入的空格、缩进和压缩写法。 */
    static String originalCommandText(String source,
                                      org.antlr.v4.runtime.ParserRuleContext context) {
        if (context != null && context.getStart() != null && context.getStop() != null) {
            int start = context.getStart().getStartIndex();
            int stop = context.getStop().getStopIndex();
            if (start >= 0 && stop >= start) {
                try {
                    // 整个文件解析时 token 下标是文件全局下标，直接向原始字符流取区间才保留真实空格。
                    return context.getStart().getInputStream().getText(
                            org.antlr.v4.runtime.misc.Interval.of(start, stop));
                } catch (RuntimeException ignored) {
                    // 退回到 token 拼接文本
                }
            }
        }
        return context == null ? "" : context.getText();
    }

    private static String resultSummary(CommandResult result) {
        if (result.error() != null) return "失败：" + result.error();
        if (!result.success()) return "条件不成立（result=0）";
        if (!result.hasResult()) return "Void（无返回值）";
        return "成功，result=" + result.result();
    }

    private static String describeStore(StoreOperation store) {
        String mode = store.successMode() ? "success" : "result";
        if (store.scoreHolders() != null) {
            return "store " + mode + " score " + store.scoreHolderText() + " " + store.objective();
        }
        if (store.entityIndex() >= 0 || store.entityUuid() != null) {
            String target = store.entityUuid() != null
                    ? store.entityUuid() : "entity[" + store.entityIndex() + "]";
            return "store " + mode + " entity " + target + " " + store.path().describe()
                    + "（类型 " + store.type() + "，倍率 " + store.scale() + "）";
        }
        return "store " + mode + " storage " + store.storageId() + " " + store.path().describe()
                + "（类型 " + store.type() + "，倍率 " + store.scale() + "）";
    }

    private ConditionResult evaluateConditionForTrace(McFunctionParser.ConditionContext condition,
                                                       CommandCall call, boolean unless) {
        List<ExecuteTrace> details = new ArrayList<>();
        ConditionResult outcome;
        if (condition.KW_FUNCTION() == null && condition.terminalCondition() != null
                && condition.terminalCondition().KW_PREDICATE() != null) {
            PredicateEvaluator.PredicateTrace evaluated = PredicateEvaluator.evaluateDetailed(
                    resolvePredicate(condition.terminalCondition()), context.storage(), context.scoreboard());
            outcome = new ConditionResult(evaluated.passed(), evaluated.passed() ? 1 : 0);
            details.add(evaluated.trace());
        } else if (condition.KW_FUNCTION() == null && condition.terminalCondition() != null) {
            // data storage / score 等中间条件与结尾条件使用同一套详情节点。
            return evaluateTerminalConditionForTrace(condition.terminalCondition(), call, unless);
        } else {
            outcome = evaluateCondition(condition, call);
            if (condition.KW_FUNCTION() != null) {
                details.add(ExecuteTrace.leaf("函数：" + condition.functionTarget().getText()
                        + "，返回结果：" + (outcome.matches() ? "存在且非 0" : "不存在 / 为 0 / 失败")));
            }
        }
        boolean holds = unless ? !outcome.matches() : outcome.matches();
        if (outcome.unavailable()) holds = false;
        emitExecuteTrace(new ExecuteTrace((unless ? "unless" : "if") + " 子命令："
                + (holds ? "通过" : "不通过"), details));
        return outcome;
    }

    private ConditionResult evaluateTerminalConditionForTrace(McFunctionParser.TerminalConditionContext condition,
                                                               CommandCall call, boolean unless) {
        List<ExecuteTrace> details = new ArrayList<>();
        ConditionResult outcome;
        if (condition.KW_PREDICATE() != null) {
            PredicateEvaluator.PredicateTrace evaluated = PredicateEvaluator.evaluateDetailed(
                    resolvePredicate(condition), context.storage(), context.scoreboard());
            outcome = new ConditionResult(evaluated.passed(), evaluated.passed() ? 1 : 0);
            details.add(evaluated.trace());
        } else {
            outcome = evaluateTerminalCondition(condition, call);
            if (condition.COM_DATA() != null) {
                details.add(ExecuteTrace.leaf("NBT 存储：" + condition.resourceLocation().getText()));
                details.add(ExecuteTrace.leaf(condition.nbt_expr() != null
                        ? "路径：" + condition.nbt_expr().getText()
                        : "匹配模式：" + condition.snbt().getText()));
                details.add(ExecuteTrace.leaf("匹配结果：result=" + outcome.resultCount()));
            } else if (condition.KW_SCORE() != null) {
                List<McFunctionParser.ScoreHolderContext> holders = condition.scoreHolder();
                List<McFunctionParser.ScoreObjectiveContext> objectives = condition.scoreObjective();
                details.add(ExecuteTrace.leaf("记分板：" + holders.get(0).getText() + " "
                        + objectives.get(0).getText()
                        + (holders.size() > 1 ? " " + condition.scoreComparator().getText() + " "
                        + holders.get(1).getText() + " " + objectives.get(1).getText() : " matches "
                        + condition.randomRange().getText())));
                details.add(ExecuteTrace.leaf("匹配结果：result=" + outcome.resultCount()));
            } else if (condition.KW_ENTITY() != null) {
                details.add(ExecuteTrace.leaf("实体选择器：" + condition.targetSelector().getText()));
                details.add(ExecuteTrace.leaf("匹配结果：result=" + outcome.resultCount()));
            } else if (condition.KW_BLOCK() != null) {
                int[] position = resolveBlockPosition(condition.position());
                details.add(ExecuteTrace.leaf("执行维度：" + source.dimension()));
                details.add(ExecuteTrace.leaf("方块位置：" + position[0] + " "
                        + position[1] + " " + position[2]));
                details.add(ExecuteTrace.leaf("方块谓词："
                        + condition.blockPredicate().getText()));
                details.add(ExecuteTrace.leaf(outcome.unavailable()
                        ? "匹配结果：未知（引用方块信息不足）"
                        : "匹配结果：result=" + outcome.resultCount()));
            } else if (condition.itemsCondition() != null) {
                McFunctionParser.ItemsConditionContext items = condition.itemsCondition();
                if (items.KW_BLOCK() != null) {
                    int[] position = resolveBlockPosition(items.position());
                    details.add(ExecuteTrace.leaf("方块位置：" + position[0] + " "
                            + position[1] + " " + position[2]));
                } else {
                    details.add(ExecuteTrace.leaf("实体选择器："
                            + items.targetSelector().getText()));
                }
                details.add(ExecuteTrace.leaf("槽位：" + items.slotRange().getText()));
                details.add(ExecuteTrace.leaf("物品谓词："
                        + items.itemPredicate().getText()));
                details.add(ExecuteTrace.leaf(outcome.unavailable()
                        ? "匹配结果：未知（方块实体信息不足）"
                        : "匹配结果：result=" + outcome.resultCount()));
            }
        }
        boolean holds = unless ? !outcome.matches() : outcome.matches();
        if (outcome.unavailable()) holds = false;
        emitExecuteTrace(new ExecuteTrace((unless ? "unless" : "if") + " 子命令："
                + (holds ? "通过" : "不通过"), details));
        return outcome;
    }

    /** 解析谓词参数：namespace:path 读取数据包文件，其余按内联谓词 SNBT 解析。 */
    private NbtTag resolvePredicate(McFunctionParser.TerminalConditionContext condition) {
        if (condition.predicateId() != null) {
            return resolvePredicate(condition.predicateId().getText());
        }
        return SnbtParser.build(condition.snbt());
    }

    private ConditionResult evaluateCondition(McFunctionParser.ConditionContext condition, CommandCall call) {
        if (condition.KW_FUNCTION() != null) {
            List<String> targets = resolveFunctionTargets(condition.functionTarget().getText());
            boolean previousStopMode = stopFunctionSequenceAtFirstResult;
            stopFunctionSequenceAtFirstResult = false;
            CommandResult result;
            try {
                result = invokeFunctionTargets(targets, null, call, true);
            } finally {
                stopFunctionSequenceAtFirstResult = previousStopMode;
            }
            if (result.error() != null) {
                throw new CommandExecutionException(result.error());
            }
            // execute if function 判断的是函数的返回结果：存在返回值且不为 0。
            boolean matched = result.hasResult() && result.result() != 0;
            return new ConditionResult(matched, matched ? 1 : 0);
        }
        return evaluateTerminalCondition(condition.terminalCondition(), call);
    }

    private ConditionResult evaluateTerminalCondition(McFunctionParser.TerminalConditionContext condition,
                                                        CommandCall call) {
        if (condition.itemsCondition() != null) {
            return evaluateItemsCondition(condition.itemsCondition(), call);
        }
        if (condition.KW_BLOCK() != null) {
            Boolean matched = evaluateBlockCondition(condition);
            if (matched == null) {
                return new ConditionResult(false, 0, true);
            }
            return new ConditionResult(matched, matched ? 1 : 0);
        }
        if (condition.KW_ENTITY() != null) {
            List<TargetSelector.Target> selected = selectTargets(condition.targetSelector().getText(), call);
            return new ConditionResult(!selected.isEmpty(), selected.size());
        }
        if (condition.COM_DATA() != null) {
            String storageId = condition.resourceLocation().getText();
            NbtCompound root = context.storage().findRoot(storageId);
            if (condition.nbt_expr() != null) {
                if (root == null) {
                    return new ConditionResult(false, 0);
                }
                List<NbtTag> matches = NbtPath.parse(condition.nbt_expr().getText()).get(root);
                // if data storage ... <path> 的 result 是路径实际选中的标签数量。
                return new ConditionResult(!matches.isEmpty(), matches.size());
            }
            boolean matched = root != null && NbtMatcher.matches(SnbtParser.build(condition.snbt()), root);
            return new ConditionResult(matched, matched ? 1 : 0);
        }
        if (condition.KW_PREDICATE() != null) {
            boolean matched = PredicateEvaluator.evaluate(resolvePredicate(condition),
                    context.storage(), context.scoreboard());
            return new ConditionResult(matched, matched ? 1 : 0);
        }
        if (condition.KW_SCORE() != null) {
            return evaluateScoreCondition(condition, call);
        }
        throw new CommandExecutionException("不支持的 execute 条件");
    }

    /**
     * execute if/unless score：holder 可以是目标选择器、玩家名、UUID 或 *。
     * * 和没有任何分数的持有者都使条件不成立；多选选择器与不存在的记分项是命令错误。
     */
    private ConditionResult evaluateScoreCondition(McFunctionParser.TerminalConditionContext condition,
                                                    CommandCall call) {
        Scoreboard board = context.scoreboard();
        List<McFunctionParser.ScoreHolderContext> holders = condition.scoreHolder();
        List<McFunctionParser.ScoreObjectiveContext> objectives = condition.scoreObjective();
        String targetObjective = requireScoreConditionObjective(objectives.get(0).getText(), board);
        String target = resolveScoreConditionHolder(holders.get(0), "target", call);
        boolean matched = false;
        if (condition.scoreComparator() != null) {
            String sourceObjective = requireScoreConditionObjective(objectives.get(1).getText(), board);
            String source = resolveScoreConditionHolder(holders.get(1), "source", call);
            if (target != null && source != null) {
                Integer left = board.get(target, targetObjective);
                Integer right = board.get(source, sourceObjective);
                if (left != null && right != null) {
                    int compare = Integer.compare(left, right);
                    matched = switch (condition.scoreComparator().getText()) {
                        case "=" -> compare == 0;
                        case "<" -> compare < 0;
                        case "<=" -> compare <= 0;
                        case ">" -> compare > 0;
                        case ">=" -> compare >= 0;
                        default -> false;
                    };
                }
            }
        } else if (condition.KW_MATCHES() != null) {
            int[] range = parseScoreConditionRange(condition.randomRange());
            if (target != null) {
                Integer value = board.get(target, targetObjective);
                if (value != null) matched = value >= range[0] && value <= range[1];
            }
        }
        return new ConditionResult(matched, matched ? 1 : 0);
    }

    private String resolveScoreConditionHolder(McFunctionParser.ScoreHolderContext holder,
                                               String role, CommandCall call) {
        String raw = holder.getText();
        if (holder.STRING() != null) {
            raw = NbtStrings.unquote(raw);
        }
        if (raw.equals("*")) {
            return null;
        }
        if (!TargetSelector.isSelector(raw)) {
            return raw;
        }
        TargetSelector.Parsed parsed = TargetSelector.parse(raw);
        if (parsed.maxResults() > 1) {
            throw new CommandExecutionException("execute score 的 " + role
                    + " 目标选择器必须最多选中一个实体：" + raw);
        }
        List<TargetSelector.Target> selected = selectTargets(raw, call);
        if (selected.isEmpty()) {
            return null;
        }
        if (selected.size() != 1) {
            throw new CommandExecutionException("execute score 的 " + role
                    + " 目标选择器必须恰好选中一个实体：" + raw);
        }
        return scoreHolderKey(selected.getFirst());
    }

    private static String requireScoreConditionObjective(String objective, Scoreboard board) {
        if (!OBJECTIVE_NAME_PATTERN.matcher(objective).matches()) {
            throw new CommandExecutionException("记分项名称只能包含 -、+、.、_、A-Z、a-z、0-9：" + objective);
        }
        if (!board.hasObjective(objective)) {
            throw new CommandExecutionException("记分项 " + objective + " 不存在");
        }
        return objective;
    }

    /**
     * 对引用方块求值。方块尚未被引用时先记录坐标占位（其余字段未知），
     * 再按当前执行维度查找；信息不足时按未通过处理，但不把未知结果写入谓词缓存。
     */
    private Boolean evaluateBlockCondition(McFunctionParser.TerminalConditionContext condition) {
        BlockPredicate predicate = BlockPredicate.from(condition.blockPredicate());
        int[] position = resolveBlockPosition(condition.position());
        ReferencedBlock block = context.block(source.dimension(), position[0], position[1], position[2]);
        if (block == null) {
            block = new ReferencedBlock(source.dimension(), position[0], position[1], position[2],
                    null, null, Map.of(), ReferencedBlock.BlockEntityState.UNKNOWN, null);
            context.putBlock(block);
        }
        if (block.blockEntityState() == ReferencedBlock.BlockEntityState.UNKNOWN) {
            try {
                Optional<ReferencedBlock> loaded = serverCommandMirror.loadBlockEntity(
                        block.dimension(), block.x(), block.y(), block.z());
                if (loaded.isPresent()) {
                    ReferencedBlock fetched = loaded.get();
                    block = new ReferencedBlock(block.dimension(), block.x(), block.y(), block.z(),
                            block.type(), block.states(), block.typeChecks(),
                            fetched.blockEntityState(), fetched.nbt());
                    context.putBlock(block);
                }
            } catch (IOException exception) {
                throw new CommandExecutionException(EditorLocalization.t(
                        "Failed to sync game state from Minecraft server: %s", messageOf(exception)));
            }
        }
        Boolean matched = predicate.matches(block, this::resolveBlockTag);
        if (matched == null) {
            try {
                Optional<Boolean> probed = serverCommandMirror.testBlockPredicate(
                        block.dimension(), block.x(), block.y(), block.z(), predicate);
                if (probed.isPresent()) {
                    matched = probed.get();
                }
            } catch (IOException exception) {
                throw new CommandExecutionException(EditorLocalization.t(
                        "Failed to sync game state from Minecraft server: %s", messageOf(exception)));
            }
        }
        if (matched != null && !block.typeChecks().containsKey(predicate.cacheKey())) {
            Map<String, Boolean> checks = new LinkedHashMap<>(block.typeChecks());
            checks.put(predicate.cacheKey(), matched);
            String knownType = block.type();
            if (Boolean.TRUE.equals(matched) && !predicate.tag() && knownType == null) {
                knownType = predicate.id();
            }
            context.putBlock(new ReferencedBlock(block.dimension(), block.x(), block.y(), block.z(),
                    knownType, block.states(), checks, block.blockEntityState(), block.nbt()));
        }
        return matched;
    }

    /** execute if/unless items：按槽位读取实体或方块容器中的物品，返回匹配物品数量之和。 */
    private ConditionResult evaluateItemsCondition(McFunctionParser.ItemsConditionContext items,
                                                     CommandCall call) {
        ItemPredicateMatcher predicate = ItemPredicateMatcher.from(items.itemPredicate());
        String slot = items.slotRange().getText();
        if (items.KW_BLOCK() != null) {
            int[] position = resolveBlockPosition(items.position());
            ReferencedBlock block = context.block(source.dimension(),
                    position[0], position[1], position[2]);
            if (block == null) {
                block = new ReferencedBlock(source.dimension(), position[0], position[1], position[2],
                        null, null, Map.of(), ReferencedBlock.BlockEntityState.UNKNOWN, null);
                context.putBlock(block);
            }
            if (block.blockEntityState() == ReferencedBlock.BlockEntityState.UNKNOWN) {
                try {
                    Optional<ReferencedBlock> loaded = serverCommandMirror.loadBlockEntity(
                            block.dimension(), block.x(), block.y(), block.z());
                    if (loaded.isPresent()) {
                        ReferencedBlock fetched = loaded.get();
                        block = new ReferencedBlock(block.dimension(), block.x(), block.y(), block.z(),
                                block.type(), block.states(), block.typeChecks(),
                                fetched.blockEntityState(), fetched.nbt());
                        context.putBlock(block);
                    }
                } catch (IOException exception) {
                    throw new CommandExecutionException(EditorLocalization.t(
                            "Failed to sync game state from Minecraft server: %s",
                            messageOf(exception)));
                }
            }
            if (block.blockEntityState() == ReferencedBlock.BlockEntityState.UNKNOWN) {
                return new ConditionResult(false, 0, true);
            }
            if (block.blockEntityState() != ReferencedBlock.BlockEntityState.PRESENT) {
                return new ConditionResult(false, 0);
            }
            ItemSlotResolver.Result slots = ItemSlotResolver.collect(block.nbt(), slot, true);
            if (!slots.valid()) {
                return new ConditionResult(false, 0);
            }
            return matchedItems(slots.stacks(), predicate);
        }
        List<TargetSelector.Target> selected = selectTargets(items.targetSelector().getText(), call);
        if (selected.isEmpty()) {
            return new ConditionResult(false, 0);
        }
        long total = 0;
        for (TargetSelector.Target target : selected) {
            ItemSlotResolver.Result slots = ItemSlotResolver.collect(
                    target.entity(), slot, false);
            if (!slots.valid()) {
                return new ConditionResult(false, 0);
            }
            for (NbtCompound stack : slots.stacks()) {
                if (predicate.matches(stack, this::resolveItemTag)) {
                    total += ItemPredicateMatcher.itemCount(stack);
                }
            }
        }
        int count = (int) Math.min(Integer.MAX_VALUE, total);
        return new ConditionResult(count > 0, count);
    }

    private ConditionResult matchedItems(List<NbtCompound> stacks,
                                         ItemPredicateMatcher predicate) {
        long total = 0;
        for (NbtCompound stack : stacks) {
            if (predicate.matches(stack, this::resolveItemTag)) {
                total += ItemPredicateMatcher.itemCount(stack);
            }
        }
        int count = (int) Math.min(Integer.MAX_VALUE, total);
        return new ConditionResult(count > 0, count);
    }

    private int[] resolveBlockPosition(McFunctionParser.PositionContext position) {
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

    private record ConditionResult(boolean matches, int resultCount, boolean unavailable) {
        ConditionResult(boolean matches, int resultCount) {
            this(matches, resultCount, false);
        }
    }

    private StoreOperation parseStore(McFunctionParser.ExecPartContext part, CommandCall call) {
        List<TerminalNode> ids = part.ID();
        if (ids.isEmpty()) {
            throw new CommandExecutionException("execute store 语法应为 result|success 与数据类型");
        }
        boolean successMode = switch (ids.get(0).getText()) {
            case "result" -> false;
            case "success" -> true;
            default -> throw new CommandExecutionException(
                    "execute store 的第一个参数必须是 result 或 success，实际为 " + ids.get(0).getText());
        };
        if (part.KW_SCORE() != null) {
            McFunctionParser.ScoreHolderContext target = part.scoreHolder();
            McFunctionParser.ScoreObjectiveContext objective = part.scoreObjective();
            if (target == null || objective == null) {
                throw new CommandExecutionException("execute store score 语法应为 result|success score <target> <objective>");
            }
            String holderText = target.getText();
            if (target.STRING() != null) holderText = NbtStrings.unquote(holderText);
            List<String> holders = resolveScoreHolders(holderText, call);
            String objectiveName = objective.getText();
            if (!context.scoreboard().hasObjective(objectiveName)) {
                throw new CommandExecutionException("记分项 " + objectiveName + " 不存在");
            }
            return new StoreOperation(null, null, successMode, null, 1.0,
                    List.copyOf(holders), holderText, objectiveName, -1, null);
        }
        if (ids.size() != 2) {
            throw new CommandExecutionException("execute store 语法应为 result|success 与数据类型");
        }
        StoreType type = switch (ids.get(1).getText()) {
            case "byte" -> StoreType.BYTE;
            case "short" -> StoreType.SHORT;
            case "int" -> StoreType.INT;
            case "long" -> StoreType.LONG;
            case "float" -> StoreType.FLOAT;
            case "double" -> StoreType.DOUBLE;
            default -> throw new CommandExecutionException(
                    "execute store 的数据类型无效：" + ids.get(1).getText());
        };
        double scale = parseScale(part.NUMBER().getText());
        NbtPath path = NbtPath.parse(part.nbt_expr().getText());
        if (part.KW_ENTITY() != null) {
            NbtCompound entity = resolveSingleEntityTarget(
                    part.entityTarget(), "execute store entity", call);
            List<NbtCompound> entities = context.entityData();
            int index = -1;
            for (int i = 0; i < entities.size(); i++) {
                if (entities.get(i) == entity) {
                    index = i;
                    break;
                }
            }
            UUID uuid = entityUuid(entity);
            if (index < 0 && uuid != null) {
                index = findEntityIndexByUuid(entities, uuid);
            }
            if (index < 0) {
                throw new CommandExecutionException("execute store 无法定位目标实体");
            }
            return new StoreOperation(null, path, successMode, type, scale,
                    null, null, null, index, uuid == null ? null : uuid.toString());
        }
        return new StoreOperation(part.resourceLocation().getText(),
                path, successMode, type, scale, null, null, null, -1, null);
    }

    private static double parseScale(String raw) {
        char last = raw.charAt(raw.length() - 1);
        String body = Character.isLetter(last) ? raw.substring(0, raw.length() - 1) : raw;
        double scale;
        try {
            scale = Double.parseDouble(body);
        } catch (NumberFormatException exception) {
            throw new CommandExecutionException("缩放值无效：" + raw);
        }
        if (!Double.isFinite(scale)) {
            throw new CommandExecutionException("缩放值必须是有限数：" + raw);
        }
        return scale;
    }

    private void applyStores(List<StoreOperation> stores, int successValue, int result) {
        for (StoreOperation store : stores) {
            if (store.scoreHolders() != null) {
                int value = store.successMode() ? successValue : result;
                for (String holder : store.scoreHolders()) {
                    context.scoreboard().set(holder, store.objective(), value);
                }
                continue;
            }
            double scaled = (double) (store.successMode ? successValue : result) * store.scale;
            if (!Double.isFinite(scaled)) {
                throw new CommandExecutionException("execute store 的写入值溢出");
            }
            NbtTag value = switch (store.type) {
                case BYTE -> new NbtByte((byte) scaled);
                case SHORT -> new NbtShort((short) scaled);
                case INT -> new NbtInt((int) scaled);
                case LONG -> new NbtLong((long) scaled);
                case FLOAT -> new NbtFloat((float) scaled);
                case DOUBLE -> new NbtDouble(scaled);
            };
            if (store.entityIndex() >= 0 || store.entityUuid() != null) {
                NbtCompound entity = resolveStoreEntity(store);
                UUID identityUuid = entityUuid(entity);
                NbtTag identityId = entity.get("id");
                boolean existed = store.path.exists(entity);
                int changed = store.path.set(entity, value);
                restoreEntityIdentity(entity, identityUuid, identityId);
                // 写入相同值时 set 返回 0，但 execute store 仍算写入成功；只有路径本来不可写才失败。
                if (changed == 0 && !existed) {
                    throw new CommandExecutionException(
                            "execute store 无法写入 entity " + storeLabel(store)
                                    + " 的路径 " + store.path().describe());
                }
                continue;
            }
            NbtCompound root = context.storage().root(store.storageId);
            boolean existed = store.path.exists(root);
            int changed = store.path.set(root, value);
            // 写入相同值时 set 返回 0，但 execute store 仍算写入成功；只有路径本来不可写才失败。
            if (changed == 0 && !existed) {
                throw new CommandExecutionException(
                        "execute store 无法写入 storage " + store.storageId + " 的路径 "
                                + store.path.describe());
            }
        }
    }

    private static String storeLabel(StoreOperation store) {
        return store.entityUuid() != null ? store.entityUuid() : "entity[" + store.entityIndex() + "]";
    }

    private NbtCompound resolveStoreEntity(StoreOperation store) {
        List<NbtCompound> entities = context.entityData();
        if (store.entityUuid() != null) {
            UUID uuid = parseUuid(store.entityUuid());
            int index = uuid == null ? -1 : findEntityIndexByUuid(entities, uuid);
            if (index < 0) {
                throw new CommandExecutionException(
                        "execute store 目标实体不存在：" + store.entityUuid());
            }
            return entities.get(index);
        }
        if (store.entityIndex() < 0 || store.entityIndex() >= entities.size()) {
            throw new CommandExecutionException("execute store 目标实体不存在");
        }
        return entities.get(store.entityIndex());
    }

    /**
     * data get 无 scale 时的命令结果：数值标签向下取整，字符串返回 UTF-16 长度，
     * 复合标签、列表和类型数组返回元素数量。
     */
    private static int dataGetResult(NbtTag tag) {
        if (tag instanceof NbtScalar scalar && !(scalar instanceof NbtString)) {
            double numeric = scalar.asDouble();
            return Double.isFinite(numeric) ? floorToInt(numeric) : 1;
        }
        if (tag instanceof NbtString string) {
            return string.value().length();
        }
        if (tag instanceof NbtCompound compound) {
            return compound.size();
        }
        if (tag instanceof NbtList list) {
            return list.size();
        }
        if (tag instanceof NbtArray array) {
            return array.size();
        }
        return 1;
    }

    private static int floorToInt(double value) {
        double floored = Math.floor(value);
        if (floored >= Integer.MAX_VALUE) {
            return Integer.MAX_VALUE;
        }
        if (floored <= Integer.MIN_VALUE) {
            return Integer.MIN_VALUE;
        }
        return (int) floored;
    }

    private enum StoreType {
        BYTE, SHORT, INT, LONG, FLOAT, DOUBLE
    }

    private record DataBlockTarget(int[] coordinates, ReferencedBlock block) {
    }

    private record StoreOperation(String storageId, NbtPath path, boolean successMode,
                                  StoreType type, double scale, List<String> scoreHolders,
                                  String scoreHolderText, String objective,
                                  int entityIndex, String entityUuid) {
    }
}
