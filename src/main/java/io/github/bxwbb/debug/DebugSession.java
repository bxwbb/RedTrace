package io.github.bxwbb.debug;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.simulate.CommandCall;
import io.github.bxwbb.simulate.CommandResult;
import io.github.bxwbb.simulate.ExecuteBranchCall;
import io.github.bxwbb.simulate.ExecuteTrace;
import io.github.bxwbb.simulate.FormattedText;
import io.github.bxwbb.simulate.GameContext;
import io.github.bxwbb.simulate.GameRuleValue;
import io.github.bxwbb.simulate.GameRules;
import io.github.bxwbb.simulate.FunctionSimulator;
import io.github.bxwbb.simulate.MinecraftContext;
import io.github.bxwbb.simulate.PredicateEvaluator;
import io.github.bxwbb.simulate.Scoreboard;
import io.github.bxwbb.simulate.ServerCommandMirror;
import io.github.bxwbb.simulate.SimulationListener;
import io.github.bxwbb.simulate.SimulationOptions;
import io.github.bxwbb.simulate.SourceLocation;
import io.github.bxwbb.simulate.TargetSelector;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtPath;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.storage.NbtTag;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 一个可嵌入编辑器的异步调试会话。
 *
 * <p>会话在独立的后台线程执行函数。{@link #start()} 不阻塞调用线程；当命中断点、完成单步
 * 或发生错误暂停时，执行线程停在钩子中等待 {@link #resume()} / {@code step*} 等控制命令。
 * 控制方法和检查方法可以从任意线程调用，事件通过 {@link DebugListener} 发出。</p>
 *
 * <p>如果监听器会直接操作 UI，请通过 {@link Builder#eventExecutor(Executor)} 指定 UI 线程或
 * 你的事件队列，不要在默认的工作线程上操作界面。</p>
 *
 * <p>同一实例不是为多会话共享设计的；每个编辑器调试标签页应创建一个新的 DebugSession。</p>
 */
public final class DebugSession implements AutoCloseable, SimulationListener {
    private boolean pausedBeforeCommand;

    private static final AtomicLong THREAD_SEQUENCE = new AtomicLong();

    private final Config config;
    private final MinecraftContext context;
    private final FunctionSimulator simulator;
    private final DebugSources sources;
    private final Object lock = new Object();
    private final Deque<MutableFrame> frames = new ArrayDeque<>();
    private final Deque<NbtStorage> traceBeforeStorage = new ArrayDeque<>();
    private final Deque<Scoreboard> traceBeforeScoreboard = new ArrayDeque<>();
    private final Deque<Map<String, GameRuleValue>> traceBeforeGameRules = new ArrayDeque<>();
    private final List<MutableBreakpoint> breakpoints = new ArrayList<>();

    private DebugState state = DebugState.NEW;
    private Thread worker;
    private boolean abortRequested;
    private boolean pauseRequested;
    private StepMode stepMode = StepMode.NONE;
    private int stepDepth;
    private SourceLocation branchStepTarget;
    private CommandCall branchStepRoot;
    private boolean branchStepFinishPending;
    private List<ExecuteTrace> currentExecuteBranchTraces = List.of();
    private boolean entryPending;
    private StopInfo currentStop;
    private final Deque<PendingStop> pendingPostStops = new ArrayDeque<>();
    private CommandResult finalResult;
    private Throwable failure;
    private boolean cancelled;
    private long nextBreakpointId = 1;

    private DebugSession(Builder builder) {
        Objects.requireNonNull(builder.mainFile, "mainFile");
        this.config = new Config(builder.mainFile, builder.packRoot, builder.stopOnEntry,
                builder.stopOnCommandError, builder.traceCommands, builder.pauseAfterCommand,
                builder.listener, builder.eventExecutor, builder.context, builder.simulationOptions,
                builder.serverCommandMirror);
        this.context = config.context();
        this.simulator = new FunctionSimulator(context, config.mainFile(), config.packRoot(), this,
                config.simulationOptions(), config.serverCommandMirror());
        this.sources = new DebugSources(config.mainFile(), simulator.getPackRoot());
        this.entryPending = config.stopOnEntry();
    }

    public static Builder builder(Path mainFile) {
        return new Builder(mainFile);
    }

    /** 创建会话配置的构建器。 */
    public static final class Builder {
        private final Path mainFile;
        private Path packRoot;
        private boolean stopOnEntry = true;
        private boolean stopOnCommandError = true;
        private boolean traceCommands;
        private boolean pauseAfterCommand;
        private DebugListener listener = DebugListener.NOOP;
        private Executor eventExecutor;
        private MinecraftContext context = new MinecraftContext();
        private SimulationOptions simulationOptions = SimulationOptions.defaults();
        private ServerCommandMirror serverCommandMirror = ServerCommandMirror.NOOP;

        private Builder(Path mainFile) {
            this.mainFile = Objects.requireNonNull(mainFile, "mainFile");
        }

        /** 数据包根目录或 data 目录；不设置时使用与 FunctionSimulator 相同的自动推断。 */
        public Builder packRoot(Path packRoot) {
            this.packRoot = packRoot;
            return this;
        }

        /** 是否在第一行命令执行之前暂停；默认 true。 */
        public Builder stopOnEntry(boolean stopOnEntry) {
            this.stopOnEntry = stopOnEntry;
            return this;
        }

        /** 命令返回错误时是否自动暂停在失败行之后；默认 true。 */
        public Builder stopOnCommandError(boolean stopOnCommandError) {
            this.stopOnCommandError = stopOnCommandError;
            return this;
        }

        /** 是否为每一行命令产生 DebugEvent.Command 事件；默认 false。 */
        public Builder traceCommands(boolean traceCommands) {
            this.traceCommands = traceCommands;
            return this;
        }

        /**
         * 是否把断点/单步暂停放在该行命令执行完成之后；默认 false（在命令执行前暂停）。
         * 开启后暂停位置指向刚执行完的暂停行，UI 可以在该行下方展示这条命令的执行摘要。
         */
        public Builder pauseAfterCommand(boolean pauseAfterCommand) {
            this.pauseAfterCommand = pauseAfterCommand;
            return this;
        }

        public Builder listener(DebugListener listener) {
            this.listener = Objects.requireNonNull(listener, "listener");
            return this;
        }

        /**
         * 指定事件投递执行器。为 null 时监听器在调试工作线程上同步回调；
         * NeoForge 客户端通常应传入把任务切回客户端线程的执行器。
         * 请使用串行投递任务的执行器，才能保证 Started → Stopped → Resumed → Terminated 的事件顺序。
         */
        public Builder eventExecutor(Executor eventExecutor) {
            this.eventExecutor = eventExecutor;
            return this;
        }

        /** 初始运行状态；便于在启动前预置 storage，或运行后继续使用同一个上下文。 */
        public Builder context(MinecraftContext context) {
            this.context = Objects.requireNonNull(context, "context");
            return this;
        }

        public Builder simulationOptions(SimulationOptions simulationOptions) {
            this.simulationOptions = Objects.requireNonNull(simulationOptions, "simulationOptions");
            return this;
        }

        /**
         * 模拟成功执行最终命令时，把命令逐条同步给真实 Minecraft 服务端；默认不同步。
         * {@code execute}/{@code function}/{@code return} 只由本地调度，不重复发送这些容器，
         * 宏函数发送已经替换参数后的命令。需要回读服务端结果的命令适配器可以通过回调的
         * {@code execute} 同步执行命令；回调抛出的异常会作为该命令的执行错误上报。
         */
        public Builder serverCommandMirror(ServerCommandMirror serverCommandMirror) {
            this.serverCommandMirror = Objects.requireNonNull(serverCommandMirror, "serverCommandMirror");
            return this;
        }

        public DebugSession build() {
            return new DebugSession(this);
        }
    }

    /** 启动后台执行。只能调用一次。 */
    public void start() {
        synchronized (lock) {
            if (state != DebugState.NEW) {
                throw new IllegalStateException("调试会话只能启动一次，当前状态为 " + state);
            }
            state = DebugState.RUNNING;
            worker = new Thread(this::runWorker,
                    "RedTrace-Debug-" + THREAD_SEQUENCE.incrementAndGet());
            worker.setDaemon(true);
            publishLocked(new DebugEvent.Started(this));
            worker.start();
        }
    }

    private void runWorker() {
        TerminationInfo info;
        try {
            CommandResult result = simulator.run();
            info = new TerminationInfo(result, null, false,
                    simulator.getExecutedCommandCount(), simulator.getFailedCommandCount());
        } catch (DebugAbortException exception) {
            info = new TerminationInfo(null, null, true,
                    simulator.getExecutedCommandCount(), simulator.getFailedCommandCount());
        } catch (Throwable throwable) {
            info = new TerminationInfo(null, throwable, false,
                    simulator.getExecutedCommandCount(), simulator.getFailedCommandCount());
        }
        synchronized (lock) {
            state = DebugState.TERMINATED;
            currentStop = null;
            pauseRequested = false;
            cancelBranchStepLocked();
            stepMode = StepMode.NONE;
            pausedBeforeCommand = false;
            frames.clear();
            finalResult = info.result();
            failure = info.error();
            cancelled = info.cancelled();
            publishLocked(new DebugEvent.Terminated(this, info));
            lock.notifyAll();
        }
    }

    // ---------------------------------------------------------------------
    // 控制
    // ---------------------------------------------------------------------

    /** 从暂停状态继续执行到下一个断点、错误或程序结束。 */
    public void resume() {
        resume(ResumeMode.CONTINUE, StepMode.NONE);
    }

    /** 执行下一行；如果该行调用了函数，不会进入被调函数。 */
    public void stepOver() {
        resume(ResumeMode.STEP_OVER, StepMode.OVER);
    }

    /** 执行到下一个可执行行；遇到函数调用会进入第一行。 */
    public void stepInto() {
        resume(ResumeMode.STEP_INTO, StepMode.INTO);
    }

    /**
     * 以分支步进模式继续：下一条 {@code execute ... run function} 的每个目标分支在调用函数前
     * 都会单独暂停并等待选择步入或步进；返回调用者后继续询问下一个分支。
     */
    public void beginFunctionBranchStep(SourceLocation target) {
        Objects.requireNonNull(target, "target");
        synchronized (lock) {
            if (state != DebugState.PAUSED || currentStop == null) {
                throw new IllegalStateException("只有暂停状态下才能开始分支步进，当前状态为 " + state);
            }
            if (currentStop.branchCall() != null) {
                throw new IllegalStateException("当前已经停在函数调用分支上");
            }
            if (branchStepRoot != null || branchStepTarget != null) {
                throw new IllegalStateException("当前已经在函数分支步进中");
            }
            if (!config.pauseAfterCommand()) {
                throw new IllegalStateException("分支步进需要 pauseAfterCommand 模式");
            }
            SourceLocation from = currentStop.location();
            branchStepTarget = target;
            branchStepRoot = null;
            branchStepFinishPending = false;
            stepMode = StepMode.NONE;
            stepDepth = currentStop.depth();
            pauseRequested = false;
            entryPending = false;
            state = DebugState.RUNNING;
            currentStop = null;
            publishLocked(new DebugEvent.Resumed(this, ResumeMode.STEP_BRANCHES, from));
            lock.notifyAll();
        }
    }

    /** 继续到当前调用者的下一行。已经在主文件（深度 0）时相当于继续运行到结束或断点。 */
    public void stepOut() {
        resume(ResumeMode.STEP_OUT, StepMode.OUT);
    }

    /** 当前是否处于函数分支步进过程中（包括等待下一次 execute 调用分支）。 */
    public boolean isFunctionBranchStepping() {
        synchronized (lock) {
            return branchStepRoot != null || branchStepTarget != null;
        }
    }

    private void resume(ResumeMode mode, StepMode nextStepMode) {
        synchronized (lock) {
            if (state != DebugState.PAUSED || currentStop == null) {
                throw new IllegalStateException("只有暂停状态下才能继续或单步，当前状态为 " + state);
            }
            if (currentStop.branchCall() != null) {
                resolveBranchCallResume(mode);
                return;
            }
            if (mode == ResumeMode.CONTINUE) {
                cancelBranchStepLocked();
            }
            SourceLocation from = currentStop.location();
            stepMode = nextStepMode;
            stepDepth = currentStop.depth();
            pauseRequested = false;
            state = DebugState.RUNNING;
            currentStop = null;
            publishLocked(new DebugEvent.Resumed(this, mode, from));
            lock.notifyAll();
        }
    }

    private void resolveBranchCallResume(ResumeMode mode) {
        ExecuteBranchCall prompt = currentStop.branchCall();
        SourceLocation from = currentStop.location();
        if (mode == ResumeMode.STEP_INTO) {
            stepMode = StepMode.INTO;
            stepDepth = prompt.parentCall().depth();
            branchStepFinishPending = prompt.last();
        } else if (mode == ResumeMode.STEP_OVER) {
            stepMode = StepMode.NONE;
            branchStepFinishPending = prompt.last();
        } else {
            cancelBranchStepLocked();
            stepMode = StepMode.NONE;
        }
        entryPending = false;
        pauseRequested = false;
        state = DebugState.RUNNING;
        currentStop = null;
        publishLocked(new DebugEvent.Resumed(this, mode, from));
        lock.notifyAll();
    }

    private void cancelBranchStepLocked() {
        branchStepTarget = null;
        branchStepRoot = null;
        branchStepFinishPending = false;
    }

    /** 请求在下一行命令执行前暂停。已经暂停时调用无效果。 */
    public void pause() {
        synchronized (lock) {
            if (state == DebugState.NEW || state == DebugState.TERMINATED) {
                throw new IllegalStateException("当前状态不能暂停：" + state);
            }
            if (state == DebugState.PAUSED) {
                return;
            }
            pauseRequested = true;
        }
    }

    /** 请求中止执行；未启动的会话会直接进入 TERMINATED。可以重复调用。 */
    public void terminate() {
        TerminationInfo immediate = null;
        synchronized (lock) {
            if (state == DebugState.TERMINATED) {
                return;
            }
            abortRequested = true;
            pauseRequested = false;
            cancelBranchStepLocked();
            stepMode = StepMode.NONE;
            currentStop = null;
            if (state == DebugState.NEW) {
                state = DebugState.TERMINATED;
                cancelled = true;
                finalResult = null;
                failure = null;
                immediate = new TerminationInfo(null, null, true, 0, 0);
            } else {
                // 如果正停在钩子里，notify 会让它醒来并抛出 DebugAbortException。
                state = DebugState.RUNNING;
            }
            lock.notifyAll();
            if (immediate != null) {
                publishLocked(new DebugEvent.Terminated(this, immediate));
            }
        }
    }

    @Override
    public void close() {
        terminate();
        Thread thread;
        synchronized (lock) {
            thread = worker;
        }
        if (thread != null && thread != Thread.currentThread()) {
            try {
                thread.join(2000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // ---------------------------------------------------------------------
    // 断点
    // ---------------------------------------------------------------------

    /** 添加一个无条件断点。source 可以是函数 id（如 demo:lib/foo），也可以是 .mcfunction 文件路径。 */
    public Breakpoint addBreakpoint(String source, int line) {
        return addBreakpoint(source, line, null);
    }

    /**
     * 添加带条件的断点。condition 使用与 {@code execute if predicate} 相同的内联谓词 SNBT；
     * 例如 {@code {type:"storage",storage:"demo:data",path:"user.level",match:3}}。
     */
    public Breakpoint addBreakpoint(String source, int line, String condition) {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("断点 source 不能为空");
        }
        if (line < 1) {
            throw new IllegalArgumentException("断点行号必须从 1 开始：" + line);
        }
        String normalizedCondition = condition == null || condition.isBlank() ? null : condition.strip();
        NbtTag parsedCondition = null;
        if (normalizedCondition != null) {
            try {
                parsedCondition = SnbtParser.parse(normalizedCondition);
            } catch (RuntimeException exception) {
                throw new IllegalArgumentException("断点条件无效：" + exception.getMessage(), exception);
            }
        }
        synchronized (lock) {
            ensureBreakpointsEditableLocked();
            MutableBreakpoint breakpoint = new MutableBreakpoint(nextBreakpointId++, source.strip(), line,
                    true, normalizedCondition, parsedCondition);
            breakpoints.add(breakpoint);
            Breakpoint snapshot = breakpoint.snapshot();
            publishLocked(new DebugEvent.BreakpointUpdated(this, snapshot));
            return snapshot;
        }
    }

    /** 启用或禁用一个断点，返回更新后的快照。 */
    public Breakpoint setBreakpointEnabled(long id, boolean enabled) {
        synchronized (lock) {
            MutableBreakpoint breakpoint = requireBreakpointLocked(id);
            breakpoint.enabled = enabled;
            Breakpoint snapshot = breakpoint.snapshot();
            publishLocked(new DebugEvent.BreakpointUpdated(this, snapshot));
            return snapshot;
        }
    }

    /** 修改条件；condition 为 null 或空白字符串表示改为无条件断点。 */
    public Breakpoint setBreakpointCondition(long id, String condition) {
        String normalized = condition == null || condition.isBlank() ? null : condition.strip();
        NbtTag parsed = null;
        if (normalized != null) {
            try {
                parsed = SnbtParser.parse(normalized);
            } catch (RuntimeException exception) {
                throw new IllegalArgumentException("断点条件无效：" + exception.getMessage(), exception);
            }
        }
        synchronized (lock) {
            MutableBreakpoint breakpoint = requireBreakpointLocked(id);
            breakpoint.condition = normalized;
            breakpoint.parsedCondition = parsed;
            Breakpoint snapshot = breakpoint.snapshot();
            publishLocked(new DebugEvent.BreakpointUpdated(this, snapshot));
            return snapshot;
        }
    }

    public boolean removeBreakpoint(long id) {
        synchronized (lock) {
            ensureBreakpointsEditableLocked();
            return breakpoints.removeIf(breakpoint -> breakpoint.id == id);
        }
    }

    public List<Breakpoint> getBreakpoints() {
        synchronized (lock) {
            List<Breakpoint> result = new ArrayList<>(breakpoints.size());
            for (MutableBreakpoint breakpoint : breakpoints) {
                result.add(breakpoint.snapshot());
            }
            return Collections.unmodifiableList(result);
        }
    }

    private void ensureBreakpointsEditableLocked() {
        if (state == DebugState.TERMINATED) {
            throw new IllegalStateException("调试会话已结束，不能再修改断点");
        }
    }

    private MutableBreakpoint requireBreakpointLocked(long id) {
        ensureBreakpointsEditableLocked();
        for (MutableBreakpoint breakpoint : breakpoints) {
            if (breakpoint.id == id) {
                return breakpoint;
            }
        }
        throw new IllegalArgumentException("不存在断点 id=" + id);
    }

    // ---------------------------------------------------------------------
    // 暂停期间检查
    // ---------------------------------------------------------------------

    public DebugState getState() {
        synchronized (lock) {
            return state;
        }
    }

    /** 当前会话使用的数据包根目录（自动推断或 builder 指定）。 */
    public Path getPackRoot() {
        return simulator.getPackRoot();
    }

    /** 本次调试中最近一次调用的宏函数参数快照，按函数文件路径索引。 */
    public Map<Path, NbtCompound> lastMacroArguments() {
        synchronized (lock) {
            return simulator.lastMacroArguments();
        }
    }

    /** 当前暂停信息；未暂停时返回空。 */
    public Optional<StopInfo> getStopInfo() {
        synchronized (lock) {
            return state == DebugState.PAUSED ? Optional.ofNullable(currentStop) : Optional.empty();
        }
    }

    /** 正常结束后的主函数结果；还在运行、被取消或失败时为空。 */
    public Optional<CommandResult> getFinalResult() {
        synchronized (lock) {
            return Optional.ofNullable(finalResult);
        }
    }

    /** 当前暂停是停在命令执行前（入口/预暂停）还是执行后的普通后置暂停。 */
    public boolean isPausedBeforeCommand() {
        synchronized (lock) {
            return pausedBeforeCommand;
        }
    }

    /** 非取消失败的异常；正常结束或主动取消时为空。 */
    public Optional<Throwable> getFailure() {
        synchronized (lock) {
            return Optional.ofNullable(failure);
        }
    }

    public boolean isCancelled() {
        synchronized (lock) {
            return cancelled;
        }
    }

    /** 当前会话已经执行（或正在执行的最后一行计入）的命令行数；可从任意线程读取。 */
    public long getExecutedCommandCount() {
        return simulator.getExecutedCommandCount();
    }

    /** 当前会话返回明确错误的命令行数；条件不成立的 execute 不计入。 */
    public long getFailedCommandCount() {
        return simulator.getFailedCommandCount();
    }

    /** 暂停时的调用栈，栈顶在前；不在暂停状态时返回空列表。 */
    public List<StackFrame> getStackTrace() {
        synchronized (lock) {
            return state == DebugState.PAUSED && currentStop != null
                    ? currentStop.stackTrace()
                    : List.of();
        }
    }

    /** 当前选择的 storage id。仅可在 PAUSED 或 TERMINATED 状态读取。 */
    public List<String> getStorageIds() {
        synchronized (lock) {
            requireReadableLocked();
            return List.copyOf(context.storage().ids());
        }
    }

    /** 所有 storage 的深拷贝。仅可在 PAUSED 或 TERMINATED 状态读取。 */
    public NbtStorage getStorageSnapshot() {
        synchronized (lock) {
            requireReadableLocked();
            return context.storage().copy();
        }
    }

    /** 当前记分板的深拷贝快照，供调试界面展示。 */
    public Scoreboard getScoreboardSnapshot() {
        synchronized (lock) {
            requireReadableLocked();
            return context.scoreboard().copy();
        }
    }

    /** 调试上下文使用的模拟时钟；输出时间戳按它取得当前刻。 */
    public io.github.bxwbb.simulate.SimulationClock getSimulationClock() {
        return context.clock();
    }

    /** 当前完整游戏上下文的深拷贝（storage、记分板、模拟时间）；可在暂停/结束时保存。 */
    public GameContext getGameContext() {
        synchronized (lock) {
            requireReadableLocked();
            return context.snapshot();
        }
    }

    /** 当前执行来源快照（执行者下标与位置），供编辑器步进预演求值选择器。 */
    public TargetSelector.Source getSourceSnapshot() {
        synchronized (lock) {
            requireReadableLocked();
            return simulator.currentSource();
        }
    }

    /** 解析并缓存实体类型标签，供只读预演评估带 type=#tag 的选择器。 */
    public List<String> resolveEntityTypeTag(String rawId) {
        synchronized (lock) {
            requireReadableLocked();
            return simulator.resolveEntityTypeTag(rawId);
        }
    }

    /** 解析并缓存方块标签，供只读预演评估 if/unless block。 */
    public List<String> resolveBlockTag(String rawId) {
        synchronized (lock) {
            requireReadableLocked();
            return simulator.resolveBlockTag(rawId);
        }
    }

    /** 解析并缓存物品标签，供只读预演评估 if/unless items。 */
    public List<String> resolveItemTag(String rawId) {
        synchronized (lock) {
            requireReadableLocked();
            return simulator.resolveItemTag(rawId);
        }
    }

    /** 读取数据包谓词文件，供编辑器只读预演执行 if/unless predicate <id>。 */
    public NbtTag resolvePredicate(String rawId) {
        synchronized (lock) {
            requireReadableLocked();
            return simulator.resolvePredicate(rawId);
        }
    }

    /** 在暂停中替换当前调试会话的游戏上下文，后续命令会使用新状态。 */
    public void loadGameContext(GameContext gameContext) {
        synchronized (lock) {
            if (state != DebugState.PAUSED) {
                throw new IllegalStateException("只能暂停时加载游戏上下文，当前状态：" + state);
            }
            context.load(gameContext.copy());
        }
    }

    /** 指定 storage 根标签的深拷贝；不存在时返回空。 */
    public Optional<NbtCompound> getStorage(String storageId) {
        synchronized (lock) {
            requireReadableLocked();
            NbtCompound root = context.storage().findRoot(storageId);
            return root == null ? Optional.empty() : Optional.of(root.copy());
        }
    }

    /** 读取 NBT 路径选中的标签深拷贝；storage 或路径不存在返回空列表。 */
    public List<NbtTag> readStorage(String storageId, String path) {
        synchronized (lock) {
            requireReadableLocked();
            NbtCompound root = context.storage().findRoot(storageId);
            if (root == null) {
                return List.of();
            }
            List<NbtTag> values = NbtPath.parse(path).get(root);
            if (values.isEmpty()) {
                return List.of();
            }
            List<NbtTag> copies = new ArrayList<>(values.size());
            for (NbtTag value : values) {
                copies.add(value.copy());
            }
            return Collections.unmodifiableList(copies);
        }
    }

    /** 暂停期间修改 storage 中的值，返回被修改的目标数量。 */
    public int setStorageValue(String storageId, String path, NbtTag value) {
        Objects.requireNonNull(storageId, "storageId");
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(value, "value");
        synchronized (lock) {
            requirePausedLocked("修改 storage");
            return NbtPath.parse(path).set(context.storage().root(storageId), value.copy());
        }
    }

    /** 暂停期间删除 storage 路径，返回删除的目标数量。 */
    public int removeStorageValue(String storageId, String path) {
        Objects.requireNonNull(storageId, "storageId");
        Objects.requireNonNull(path, "path");
        synchronized (lock) {
            requirePausedLocked("修改 storage");
            NbtCompound root = context.storage().findRoot(storageId);
            return root == null ? 0 : NbtPath.parse(path).remove(root);
        }
    }

    /**
     * 求值 watch 表达式。
     *
     * <p>支持两种形式：SNBT 字面量（如 {@code {a:1}}、{@code 3b}）返回单元素列表；
     * {@code storage <id> <path>} 返回路径选中标签的深拷贝列表。仅可在 PAUSED 或 TERMINATED
     * 状态读取。</p>
     */
    public List<NbtTag> evaluate(String expression) {
        if (expression == null || expression.isBlank()) {
            throw new IllegalArgumentException("表达式不能为空");
        }
        synchronized (lock) {
            requireReadableLocked();
            String trimmed = expression.strip();
            if (trimmed.startsWith("storage ")) {
                String rest = trimmed.substring("storage ".length()).stripLeading();
                int split = firstWhitespace(rest);
                if (split <= 0 || split == rest.length() - 1) {
                    throw new IllegalArgumentException("storage 表达式格式应为：storage <id> <path>");
                }
                String storageId = rest.substring(0, split);
                String path = rest.substring(split + 1).strip();
                if (path.isEmpty()) {
                    throw new IllegalArgumentException("storage 表达式缺少 NBT 路径");
                }
                return readStorage(storageId, path);
            }
            NbtTag value;
            try {
                value = SnbtParser.parse(trimmed);
            } catch (RuntimeException exception) {
                throw new IllegalArgumentException("无法求值表达式：" + exception.getMessage(), exception);
            }
            return List.of(value.copy());
        }
    }

    /**
     * 求值一个内联谓词（与 execute if predicate 相同的 SNBT 语法），返回布尔值。
     * 可用于编辑器的条件断点编辑框或 watch 面板。
     */
    public boolean evaluatePredicate(String condition) {
        Objects.requireNonNull(condition, "condition");
        synchronized (lock) {
            requireReadableLocked();
            NbtTag predicate = SnbtParser.parse(condition);
            return PredicateEvaluator.evaluate(predicate, context.storage());
        }
    }

    private void requireReadableLocked() {
        if (state != DebugState.PAUSED && state != DebugState.TERMINATED) {
            throw new IllegalStateException("调试会话当前不可检查数据，状态为 " + state);
        }
    }

    private void requirePausedLocked(String operation) {
        if (state != DebugState.PAUSED) {
            throw new IllegalStateException("只有暂停状态才能" + operation + "，当前状态为 " + state);
        }
    }

    private static int firstWhitespace(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    /** 等待会话进入暂停或终止状态；超时返回 null。适合同步测试或工具代码，不要求 UI 使用。 */
    public StopInfo awaitStopped(long timeout, TimeUnit unit) throws InterruptedException {
        long remainingNanos = unit.toNanos(timeout);
        long deadline = System.nanoTime() + remainingNanos;
        synchronized (lock) {
            while (true) {
                if (state == DebugState.PAUSED) {
                    return currentStop;
                }
                if (state == DebugState.TERMINATED) {
                    return null;
                }
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    return null;
                }
                TimeUnit.NANOSECONDS.timedWait(lock, remaining);
            }
        }
    }

    /** 等待会话终止；超时返回 false。 */
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        long deadline = System.nanoTime() + unit.toNanos(timeout);
        synchronized (lock) {
            while (state != DebugState.TERMINATED) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) {
                    return false;
                }
                TimeUnit.NANOSECONDS.timedWait(lock, remaining);
            }
            return true;
        }
    }

    // ---------------------------------------------------------------------
    // SimulationListener：由调试工作线程调用
    // ---------------------------------------------------------------------

    @Override
    public void beforeCommand(CommandCall call) {
        synchronized (lock) {
            if (abortRequested) {
                throw DebugAbortException.INSTANCE;
            }
            if (config.traceCommands()) {
                traceBeforeStorage.push(context.storage().copy());
                traceBeforeScoreboard.push(context.scoreboard().copy());
                traceBeforeGameRules.push(gameRuleSnapshot(context));
            }
            updateFramesLocked(call);
            EnumSet<StopReason> reasons = EnumSet.noneOf(StopReason.class);
            List<Long> hitBreakpointIds = new ArrayList<>();
            List<DebugEvent> breakpointEvents = new ArrayList<>();

            if (entryPending) {
                reasons.add(StopReason.ENTRY);
                entryPending = false;
            }
            if (pauseRequested) {
                reasons.add(StopReason.PAUSE);
                pauseRequested = false;
            }
            // 后置暂停模式下，步入需要把“当前调用行的 function 命令”整体执行到被调函数内部，
            // 因此调用行本身不能作为后置暂停点消费掉 INTO；进入下一层后第一条命令才停。
            boolean enteringFunction = config.pauseAfterCommand() && stepMode == StepMode.INTO
                    && call.depth() == stepDepth && call.invokesFunction();
            boolean stepHits = switch (stepMode) {
                case NONE -> false;
                case INTO -> !enteringFunction;
                case OVER -> call.depth() <= stepDepth;
                case OUT -> call.depth() < stepDepth;
            };
            if (stepHits) {
                reasons.add(StopReason.STEP);
            }

            if (!breakpoints.isEmpty()) {
                DebugSources.Identity identity = sources.identify(call.location().source());
                for (MutableBreakpoint breakpoint : breakpoints) {
                    if (breakpoint.line != call.location().line()
                            || !sources.matches(breakpoint.source, identity)) {
                        continue;
                    }
                    boolean changed = false;
                    if (!breakpoint.verified) {
                        breakpoint.verified = true;
                        changed = true;
                    }
                    if (breakpoint.enabled) {
                        boolean conditionHolds;
                        try {
                            conditionHolds = breakpoint.parsedCondition == null
                                    || PredicateEvaluator.evaluate(breakpoint.parsedCondition, context.storage());
                        } catch (RuntimeException exception) {
                            String message = exception.getMessage();
                            publishLocked(new DebugEvent.Error(this,
                                    "断点条件求值失败：" + (message == null || message.isBlank()
                                            ? exception.getClass().getSimpleName() : message),
                                    call.location()));
                            conditionHolds = false;
                        }
                        if (conditionHolds) {
                            reasons.add(StopReason.BREAKPOINT);
                            hitBreakpointIds.add(breakpoint.id);
                            breakpoint.hitCount++;
                            changed = true;
                        }
                    }
                    if (changed) {
                        breakpointEvents.add(new DebugEvent.BreakpointUpdated(this, breakpoint.snapshot()));
                    }
                }
            }

            if (reasons.isEmpty()) {
                for (DebugEvent event : breakpointEvents) {
                    publishLocked(event);
                }
                return;
            }

            // 含函数调用的行在两种情况下必须先停在执行前：
            // 1) 断点/入口/暂停请求正好命中调用行，让用户可以选择下一步或步入；
            // 2) 已经在步入过程中，下一层的第一条（或随后遇到的）目标命令又是函数调用，
            //    这样用户可以再次按步入进入更深一层，而不是让被调函数悄悄先执行完。
            // 含函数调用的行在两种情况下先停在执行前：
            // 1) 断点/入口/暂停请求命中调用行；
            // 2) 步入过程中下一层的目标命令仍是函数调用，便于继续步入更深一层。
            boolean callTargetPrepause = config.pauseAfterCommand() && call.invokesFunction()
                    && (reasons.contains(StopReason.BREAKPOINT)
                    || reasons.contains(StopReason.ENTRY)
                    || reasons.contains(StopReason.PAUSE)
                    || stepMode == StepMode.INTO && call.depth() != stepDepth);
            if (config.pauseAfterCommand() && !callTargetPrepause) {
                stepMode = StepMode.NONE;
                pendingPostStops.push(new PendingStop(reasons, List.copyOf(hitBreakpointIds), call.depth()));
                for (DebugEvent event : breakpointEvents) {
                    publishLocked(event);
                }
                return;
            }
            stepMode = StepMode.NONE;
            pausedBeforeCommand = true;
            currentStop = new StopInfo(reasons, call.location(), call.command(), call.depth(),
                    buildStackTraceLocked(), hitBreakpointIds, null);
            state = DebugState.PAUSED;
            lock.notifyAll();
            // 在同一把锁内投递事件，确保 BreakpointUpdated 先于 Stopped，Resumed 也先于下一次 Stopped。
            // 事件执行器通常只是把任务排队，因此不会阻塞工作线程。
            for (DebugEvent event : breakpointEvents) {
                publishLocked(event);
            }
            publishLocked(new DebugEvent.Stopped(this, currentStop));
            waitWhilePausedLocked();
        }
    }

    private static Map<String, GameRuleValue> gameRuleSnapshot(MinecraftContext context) {
        Map<String, GameRuleValue> values = new LinkedHashMap<>();
        for (GameRules.Definition definition : GameRules.definitions()) {
            values.put(definition.name(), context.gameRule(definition.name()));
        }
        return values;
    }

    @Override
    public void afterCommand(CommandCall call, CommandResult result) {
        afterCommand(call, result, List.of());
    }

    @Override
    public void afterCommand(CommandCall call, CommandResult result, List<ExecuteTrace> traces) {
        synchronized (lock) {
            if (abortRequested) {
                throw DebugAbortException.INSTANCE;
            }
            boolean branchRootFinished = branchStepRoot != null && branchStepRoot == call;
            boolean finishBranchStep = branchRootFinished && branchStepFinishPending;
            if (branchRootFinished) {
                updateFramesLocked(call);
                cancelBranchStepLocked();
                if (finishBranchStep) {
                    stepMode = StepMode.NONE;
                }
            }
            if (config.traceCommands()) {
                NbtStorage beforeStorage = traceBeforeStorage.isEmpty() ? null : traceBeforeStorage.pop();
                Scoreboard beforeScoreboard = beforeStorage == null
                        ? null : traceBeforeScoreboard.pop();
                Map<String, GameRuleValue> beforeGameRules = beforeStorage == null
                        ? null : traceBeforeGameRules.pop();
                List<String> changes = beforeStorage == null ? List.of()
                        : StorageChangeFormatter.summarize(beforeStorage, context.storage());
                List<StorageMutation> mutations = beforeStorage == null ? List.of()
                        : StorageChangeFormatter.mutations(beforeStorage, context.storage());
                List<String> contextChanges = new ArrayList<>();
                List<ContextMutation> contextMutations = new ArrayList<>();
                if (beforeStorage != null) {
                    ScoreboardChangeFormatter.Diff scoreboard =
                            ScoreboardChangeFormatter.diff(beforeScoreboard, context.scoreboard());
                    GameRuleChangeFormatter.Diff gameRules =
                            GameRuleChangeFormatter.diff(beforeGameRules, gameRuleSnapshot(context));
                    contextChanges.addAll(scoreboard.summary());
                    contextChanges.addAll(gameRules.summary());
                    contextMutations.addAll(scoreboard.mutations());
                    contextMutations.addAll(gameRules.mutations());
                }
                publishLocked(new DebugEvent.Command(this, call, result, changes, mutations,
                        contextChanges, contextMutations, traces));
            }
            if (result.error() != null) {
                publishLocked(new DebugEvent.Error(this, result.error(), call.location()));
            }
            if (config.pauseAfterCommand()) {
                PendingStop pending = pendingPostStops.peek();
                boolean ownsPending = pending != null && pending.depth() == call.depth();
                if (ownsPending) {
                    pendingPostStops.pop();
                }
                EnumSet<StopReason> reasons = !ownsPending
                        ? EnumSet.noneOf(StopReason.class) : pending.reasons();
                List<Long> hitIds = !ownsPending ? List.of() : pending.hitBreakpointIds();
                String error = null;
                if (finishBranchStep) {
                    reasons.add(StopReason.STEP);
                }
                if (stepMode == StepMode.OVER && call.depth() == stepDepth && call.invokesFunction()) {
                    // 用户在一个已预先停下的函数调用行上按了下一步：整段执行函数后，在调用行自身完成后暂停。
                    reasons.add(StopReason.STEP);
                }
                if (result.error() != null && config.stopOnCommandError()) {
                    reasons.add(StopReason.EXCEPTION);
                    error = result.error();
                }
                if (reasons.isEmpty()) {
                    return;
                }
                entryPending = false;
                pauseRequested = false;
                stepMode = StepMode.NONE;
                pausedBeforeCommand = false;
                currentStop = new StopInfo(reasons, call.location(), call.command(), call.depth(),
                        buildStackTraceLocked(), hitIds, error);
                state = DebugState.PAUSED;
                lock.notifyAll();
                publishLocked(new DebugEvent.Stopped(this, currentStop));
                waitWhilePausedLocked();
                return;
            }
            if (result.error() == null) {
                return;
            }
            if (!config.stopOnCommandError()) {
                return;
            }
            entryPending = false;
            pauseRequested = false;
            stepMode = StepMode.NONE;
            pausedBeforeCommand = false;
            currentStop = new StopInfo(EnumSet.of(StopReason.EXCEPTION), call.location(), call.command(),
                    call.depth(), buildStackTraceLocked(), List.of(), result.error());
            state = DebugState.PAUSED;
            lock.notifyAll();
            publishLocked(new DebugEvent.Stopped(this, currentStop));
            waitWhilePausedLocked();
        }
    }

    @Override
    public void beforeExecuteBranch(ExecuteBranchCall branchCall) {
        beforeExecuteBranch(branchCall, List.of());
    }

    @Override
    public void beforeExecuteBranch(ExecuteBranchCall branchCall, List<ExecuteTrace> traces) {
        synchronized (lock) {
            if (abortRequested) {
                throw DebugAbortException.INSTANCE;
            }
            currentExecuteBranchTraces = traces == null ? List.of() : List.copyOf(traces);
            if (branchStepRoot == null && branchStepTarget != null
                    && branchCall.parentCall().location().equals(branchStepTarget)) {
                branchStepRoot = branchCall.parentCall();
                branchStepTarget = null;
            }
            if (branchStepRoot == null || branchCall.parentCall() != branchStepRoot) {
                return;
            }
            updateFramesLocked(branchCall.parentCall());
            branchStepFinishPending = branchCall.last();
            entryPending = false;
            pauseRequested = false;
            pausedBeforeCommand = false;
            currentStop = new StopInfo(EnumSet.of(StopReason.BRANCH_CALL),
                    branchCall.parentCall().location(), branchCall.parentCall().command(),
                    branchCall.parentCall().depth(), buildStackTraceLocked(), List.of(), null,
                    branchCall);
            state = DebugState.PAUSED;
            publishLocked(new DebugEvent.Stopped(this, currentStop));
            waitWhilePausedLocked();
        }
    }

    /**
     * 当前暂停在函数调用分支时，execute 命令此前的真实执行树快照；其他暂停或运行状态下为空。
     */
    public List<ExecuteTrace> getCurrentExecuteBranchTraces() {
        synchronized (lock) {
            requireReadableLocked();
            return currentStop != null && currentStop.branchCall() != null
                    ? currentExecuteBranchTraces : List.of();
        }
    }

    @Override
    public void onSay(String message, SourceLocation location) {
        onFormattedSay(FormattedText.fromLegacy(message), location);
    }

    @Override
    public void onFormattedSay(FormattedText message, SourceLocation location) {
        synchronized (lock) {
            if (!abortRequested) {
                publishLocked(new DebugEvent.Chat(this, message.plain(), location, message));
            }
        }
    }

    @Override
    public void onData(String path, NbtTag value, SourceLocation location) {
        synchronized (lock) {
            if (!abortRequested) {
                publishLocked(new DebugEvent.Data(this, path, value.copy(), location));
            }
        }
    }

    @Override
    public void onWarning(String message, SourceLocation location) {
        synchronized (lock) {
            if (!abortRequested) {
                publishLocked(new DebugEvent.Warning(this, message, location));
            }
        }
    }

    private void waitWhilePausedLocked() {
        try {
            while (state == DebugState.PAUSED && !abortRequested) {
                lock.wait();
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            abortRequested = true;
        }
        if (abortRequested) {
            throw DebugAbortException.INSTANCE;
        }
    }

    private void publishLocked(DebugEvent event) {
        Executor executor = config.eventExecutor();
        if (executor == null) {
            config.listener().onEvent(event);
        } else {
            executor.execute(() -> config.listener().onEvent(event));
        }
    }

    private void updateFramesLocked(CommandCall call) {
        int targetSize = call.depth() + 1;
        while (frames.size() > targetSize) {
            frames.removeLast();
        }
        if (frames.size() == targetSize) {
            MutableFrame frame = frames.peekLast();
            frame.source = call.location().source();
            frame.line = call.location().line();
            frame.command = call.command();
        } else {
            frames.addLast(new MutableFrame(call.depth(), call.location().source(),
                    call.location().line(), call.command()));
        }
    }

    private List<StackFrame> buildStackTraceLocked() {
        List<StackFrame> result = new ArrayList<>(frames.size());
        var iterator = frames.descendingIterator();
        while (iterator.hasNext()) {
            MutableFrame frame = iterator.next();
            result.add(new StackFrame(frame.depth, frame.source, frame.line, frame.command));
        }
        return List.copyOf(result);
    }

    private enum StepMode {
        NONE, OVER, INTO, OUT
    }

    private static final class MutableFrame {
        private final int depth;
        private String source;
        private int line;
        private String command;

        private MutableFrame(int depth, String source, int line, String command) {
            this.depth = depth;
            this.source = source;
            this.line = line;
            this.command = command;
        }
    }

    private static final class MutableBreakpoint {
        private final long id;
        private final String source;
        private final int line;
        private String condition;
        private NbtTag parsedCondition;
        private boolean enabled;
        private int hitCount;
        private boolean verified;

        private MutableBreakpoint(long id, String source, int line, boolean enabled,
                                  String condition, NbtTag parsedCondition) {
            this.id = id;
            this.source = source;
            this.line = line;
            this.enabled = enabled;
            this.condition = condition;
            this.parsedCondition = parsedCondition;
        }

        private Breakpoint snapshot() {
            return new Breakpoint(id, source, line, enabled, condition, hitCount, verified);
        }
    }

    private record PendingStop(EnumSet<StopReason> reasons, List<Long> hitBreakpointIds, int depth) {
    }

    private record Config(Path mainFile, Path packRoot, boolean stopOnEntry, boolean stopOnCommandError,
                          boolean traceCommands, boolean pauseAfterCommand, DebugListener listener,
                          Executor eventExecutor, MinecraftContext context, SimulationOptions simulationOptions,
                          ServerCommandMirror serverCommandMirror) {
    }
}
