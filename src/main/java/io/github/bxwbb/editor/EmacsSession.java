package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.server.MinecraftClientLaunch;
import io.github.bxwbb.server.MinecraftClientLauncher;
import io.github.bxwbb.server.MinecraftClientProgress;
import io.github.bxwbb.server.MinecraftClientProcessLauncher;
import io.github.bxwbb.server.MinecraftServerCommandOutput;
import io.github.bxwbb.server.MinecraftServerCommandConsole;
import io.github.bxwbb.server.MinecraftServerDownloadTask;
import io.github.bxwbb.server.MinecraftServerInstaller;
import io.github.bxwbb.server.MinecraftServerLifecycle;
import io.github.bxwbb.server.MinecraftServerFiles;
import io.github.bxwbb.server.MinecraftServerProcess;
import io.github.bxwbb.server.MinecraftServerSettings;
import io.github.bxwbb.server.MinecraftServerStartOptions;
import io.github.bxwbb.server.MinecraftServerStatus;
import io.github.bxwbb.server.ProxyConfig;

import io.github.bxwbb.debug.Breakpoint;
import io.github.bxwbb.debug.DebugEvent;
import io.github.bxwbb.debug.ContextMutation;
import io.github.bxwbb.debug.DebugSession;
import io.github.bxwbb.debug.DebugState;
import io.github.bxwbb.debug.StopInfo;
import io.github.bxwbb.simulate.ExecuteBranchCall;
import io.github.bxwbb.simulate.ExecuteTrace;
import io.github.bxwbb.simulate.FormattedText;
import io.github.bxwbb.simulate.FunctionSimulator;
import io.github.bxwbb.simulate.GameContext;
import io.github.bxwbb.simulate.GameContextFiles;
import io.github.bxwbb.simulate.GameRuleValue;
import io.github.bxwbb.simulate.GameRules;
import io.github.bxwbb.simulate.FunctionLinks;
import io.github.bxwbb.simulate.MinecraftContext;
import io.github.bxwbb.simulate.Scoreboard;
import io.github.bxwbb.simulate.ScoreboardSyncPlan;
import io.github.bxwbb.simulate.CommandInvocationPredictor;
import io.github.bxwbb.debug.StorageMutation;
import io.github.bxwbb.debug.TerminationInfo;
import io.github.bxwbb.simulate.CommandCall;
import io.github.bxwbb.simulate.CommandResult;
import io.github.bxwbb.simulate.BlockPredicate;
import io.github.bxwbb.simulate.ReferencedBlock;
import io.github.bxwbb.simulate.SourceLocation;
import io.github.bxwbb.simulate.SimulationClock;
import io.github.bxwbb.simulate.SimulationOptions;
import io.github.bxwbb.simulate.SimulationOutputLevel;
import io.github.bxwbb.simulate.SimulationTimestamp;
import io.github.bxwbb.simulate.ServerCommandMirror;
import io.github.bxwbb.simulate.TargetSelector;
import io.github.bxwbb.storage.NbtArray;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiPredicate;
import java.util.function.BiFunction;

/**
 * 与终端无关的 Emacs 风格文本编辑器状态机。
 *
 * <p>单终端、多窗口。多个 Emacs 窗口可共享同一缓冲区，也可显示不同文件；每个窗口有独立的光标
 * 和滚动位置以及自己的 mode line。支持基本编辑与保存、打开文件/目录、补全、断点和调试模式开关；
 * Dired 目录列表只读。</p>
 */
public final class EmacsSession {

    public enum InputMode {
        NORMAL,
        PREFIX_C_X,
        PREFIX_C_C,
        PREFIX_M_G,
        MINIBUFFER
    }

    private static final String READ_ONLY_MESSAGE =
            "Buffer is read-only";
    private static final String DEBUG_SERVER_READY_COMMAND = "/tick freeze";
    private static final long MINECRAFT_SERVER_USE_COMMANDS_TIMEOUT_MILLIS = 15_000;
    private static final String ENTITY_DATA_MARKER = " has the following entity data: ";
    private static final String MINECRAFT_ENTITY_QUERY_COMMAND = "execute as @e run data get entity @s";
    private static final String MINECRAFT_PLAYER_ENTITY_QUERY_COMMAND =
            "execute as @a run data get entity @s UUID";
    private static final String BLOCK_PROBE_OBJECTIVE = "rt_blk_probe";
    private static final String BLOCK_PROBE_HOLDER = "#rtbp";

    private enum MinibufferAction {
        FIND_FILE, WRITE_FILE, CONFIRM_OVERWRITE, CONFIRM_QUIT, LOAD_CONTEXT, SAVE_CONTEXT, GOTO_LINE,
        EXTENDED_COMMAND, SERVER_IP, SERVER_PORT, SERVER_JAVA, SERVER_PROXY, SERVER_CLIENT_DIR,
        SERVER_EULA, SERVER_START_EULA
    }

    private EditorWindow selected;
    private WindowLayout.Node windowTree;
    private WindowLayout.Plan windowPlan = new WindowLayout.Plan(List.of(), List.of());
    private int screenRows = 24;
    private int screenColumns = 80;

    private InputMode mode = InputMode.NORMAL;
    private final StringBuilder minibuffer = new StringBuilder();
    private int minibufferCursor;
    private String prompt = "";
    private String message;
    private boolean quitRequested;
    private final FileNameCompleter fileNameCompleter;

    private String completionInput;
    private int completionCursor = -1;
    private List<String> completionCandidates = List.of();
    private int completionPage;
    private int completionPageCount = 1;
    private boolean completionListShown;
    private final BreakpointRegistry breakpoints;
    private final MinecraftContext gameContext = new MinecraftContext();
    private Path currentContextFile;
    private final List<String> findFileHistory = new ArrayList<>();
    private int findFileHistoryIndex = -1;
    private String findFileHistoryDraft = "";
    static final long HOVER_PREVIEW_DELAY_MILLIS = 650;
    static final long DIAGNOSTIC_CARD_DELAY_MILLIS = 300;
    private String hoverPendingKey;
    private long hoverPendingSinceMillis;
    private HoverPreview hoverPreview;
    private MacroHoverPreview macroHoverPreview;
    private final Map<Path, NbtCompound> lastMacroArgumentsByFile = new ConcurrentHashMap<>();
    private String diagnosticPendingKey;
    private long diagnosticPendingSinceMillis;
    private String diagnosticDismissedKey;
    private EditorDiagnostic diagnosticCard;
    private EditorBuffer diagnosticCacheBuffer;
    private long diagnosticCacheVersion = -1;
    private List<EditorDiagnostic> diagnosticCache = List.of();
    private final List<RuntimeFailure> runtimeFailures = new ArrayList<>();
    private final List<String> killRing = new ArrayList<>();
    private final Deque<String> startMenuHistory = new ArrayDeque<>();
    private final List<String> extendedCommandHistory = new ArrayList<>();
    private int extendedCommandHistoryIndex = -1;
    private String extendedCommandHistoryDraft = "";
    private String lastExtendedCommand;
    private MinecraftServerDownloadTask serverDownloadTask;
    private String lastServerDownloadMessage = "";
    private BiFunction<Path, ProxyConfig, MinecraftServerDownloadTask> serverDownloadFactory =
            MinecraftServerDownloadTask::new;
    /** 因服务端缺失或未接受 EULA 挂起的操作；确认并下载完成后自动继续。 */
    private Runnable pendingServerStartAction;
    private MinecraftServerStatus minecraftServerStatus = MinecraftServerStatus.STOPPED;
    private final ConcurrentLinkedQueue<String> minecraftServerNotices = new ConcurrentLinkedQueue<>();
    private MinecraftServerLifecycle serverLifecycle;
    private boolean minecraftServerLifecycleInjected;
    private MinecraftServerSettings activeMinecraftServerSettings;
    private final Object minecraftServerStateLock = new Object();
    private MinecraftServerOwner minecraftServerOwner = MinecraftServerOwner.NONE;
    private long minecraftServerUseGeneration;
    private MinecraftClientLauncher minecraftClientLauncher;
    private ExecutorService minecraftClientExecutor;
    private volatile long clientLaunchGeneration;
    private volatile String clientLaunchPlayer;
    private volatile MinecraftClientProgress clientLaunchProgress;
    private String lastClientProgressMessage = "";
    private final List<MinecraftClientLaunch> minecraftClientLaunches = new CopyOnWriteArrayList<>();
    private final Object minecraftClientLaunchLock = new Object();
    private volatile boolean minecraftClientClosed;
    private final ConcurrentLinkedQueue<MinecraftClientOutcome> minecraftClientOutcomes =
            new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<MinecraftServerCommandResult> minecraftServerCommandResults =
            new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<MinecraftPlayerEvent> minecraftPlayerEvents =
            new ConcurrentLinkedQueue<>();
    private final Set<String> minecraftJoinedPlayers = ConcurrentHashMap.newKeySet();
    private final Set<String> minecraftOperatorGrantedPlayers = ConcurrentHashMap.newKeySet();
    /** 服务端输出线程检测到玩家加入；由 UI 线程或模拟线程消费并执行一次全部更新。 */
    private final AtomicBoolean minecraftPlayerJoinUpdatePending = new AtomicBoolean();
    private final Object referencedBlockProbeLock = new Object();
    private ExecutorService minecraftServerCommandExecutor;
    private EditorWindow markWindow;
    private EditorBuffer markBuffer;
    private int markLineIndex = -1;
    private int markCharOffset = -1;

    record Region(int startLine, int startOffset, int endLine, int endOffset) {
    }

    private record ExtendedCommand(String name, Runnable action) {
    }
    private enum MinecraftServerRequestKind {
        COMMAND, UPDATE_ENTITIES, UPDATE_SCOREBOARD, UPDATE_ALL
    }

    /** mts -u 执行的更新类别顺序；新增更新类别时在这里追加并处理对应 switch。 */
    private enum MinecraftServerUpdate {
        ENTITIES, SCOREBOARD
    }

    private record ServerScoreboardSnapshot(List<NbtCompound> entities, List<String> objectives,
                                            Map<String, Map<String, Integer>> scores,
                                            Set<String> clearKeys) {
        int scoreCount() {
            int count = 0;
            for (Map<String, Integer> byObjective : scores.values()) {
                count += byObjective.size();
            }
            return count;
        }
    }

    private record MinecraftServerCommandResult(String command, MinecraftServerCommandOutput output, String error,
                                                MinecraftServerRequestKind kind,
                                                ServerScoreboardSnapshot scoreboard,
                                                boolean automatic) {
        MinecraftServerCommandResult(String command, MinecraftServerCommandOutput output, String error,
                                     MinecraftServerRequestKind kind,
                                     ServerScoreboardSnapshot scoreboard) {
            this(command, output, error, kind, scoreboard, false);
        }
    }

    private record MinecraftClientOutcome(String playerName, MinecraftClientLaunch launch, String error,
                                          long generation) {
    }

    private enum MinecraftPlayerEventKind {
        JOIN, LEAVE
    }

    private record MinecraftPlayerEvent(MinecraftPlayerEventKind kind, String playerName) {
    }

    private enum ServerSimulationPhase {
        IDLE, STARTING, RUNNING
    }

    /** 当前服务端进程由谁启动：调试/普通模拟自动启动，或用户通过 mts -s/-rs 手动启动。 */
    private enum MinecraftServerOwner {
        NONE, AUTOMATIC, MANUAL
    }

    private record ServerSimulationOutcome(SimulationRunner.Result result, String error) {
    }
    private final Map<Path, FileCursorState> fileCursorPositions = new HashMap<>();

    private record FileCursorState(int lineIndex, int charOffset, int topLine, int leftColumn, int goalColumn) {
    }

    record HoverPreview(String token, Path target, List<String> lines) {
    }
    record MacroHoverPreview(Path file, int lineIndex, String text) {
    }
    private record RuntimeFailure(Path source, String sourceContent, int line, String message) {
    }
    private MinibufferAction minibufferAction = MinibufferAction.FIND_FILE;
    private Path pendingOverwritePath;
    private boolean debugMode;
    private EditorWindow outputWindow;
    private EditorBuffer outputBuffer;
    private final ConcurrentLinkedQueue<DebugEvent> debugEvents = new ConcurrentLinkedQueue<>();
    private final Map<DebugBreakpointKey, Long> debugBreakpointIds = new HashMap<>();
    private DebugSession debugSession;
    private SimulationClock debugClock = SimulationClock.fixedZero();
    private volatile ServerSimulationPhase serverSimulationPhase = ServerSimulationPhase.IDLE;
    private Path serverSimulationMainFile;
    private final ConcurrentLinkedQueue<ServerSimulationOutcome> serverSimulationOutcomes =
            new ConcurrentLinkedQueue<>();
    private Path debugMainFile;
    private Path debugPackRoot;
    private EditorWindow debugSourceWindow;
    private EditorBuffer debugOriginBuffer;
    private int debugOriginLine;
    private int debugOriginCharOffset;
    private int debugOriginTopLine;
    private int debugOriginLeftColumn;
    private int debugOriginGoalColumn;
    private final List<String> debugOutputLines = new ArrayList<>();
    private final List<FormattedText> debugFormattedOutputLines = new ArrayList<>();
    private final List<String> pendingDebugOutputs = new ArrayList<>();
    private final Map<SourceLineKey, List<String>> debugLineSummaries = new HashMap<>();
    private final Map<SourceLineKey, List<DebugTreeChange>> debugLineMutations = new HashMap<>();
    private final Map<SourceLineKey, List<ExecuteTrace>> debugLineExecuteTraces = new HashMap<>();
    private final Map<String, DebugTreeChange> debugTreeMutations = new HashMap<>();
    private final Set<Path> debugTraceFiles = new HashSet<>();
    private DebugStorageTree debugStorageTree = DebugStorageTree.empty();
    private final Set<String> debugTreeExpanded = new HashSet<>();
    private String debugTreeSelectedPath = DebugStorageTree.ROOT_PATH;
    private int debugTreeScrollStart;
    private String debugPhase = "idle";
    private long debugExecutedCommands;
    private long debugFailedCommands;
    private String debugFatalMessage;
    private EditorWindow debugHighlightWindow;
    private int debugHighlightLine = -1;
    private boolean debugCursorReleased;
    private boolean debugCallStepPromptActive;
    private boolean debugBranchCallPromptActive;
    private EditorWindow debugPreviewPreviousWindow;
    private int debugPreviewPreviousLine = -1;
    private static final String DEBUG_CALL_STEP_PROMPT_MESSAGE =
            "Next line calls a function: i Into  s Over  (C-g Cancel)";
    private boolean debugReportDirty;
    /** 当前正在进行的交互式教程；每一步只显示一条指令，完成动作后自动推进。 */
    private TutorialFlow tutorialFlow;
    private String tutorialGuideMessage = "";
    private EditorWindow tutorialSourceWindow;
    private EditorWindow tutorialGuideWindow;
    private EditorBuffer tutorialGuideBuffer;
    private long tutorialSaveCount;
    private long tutorialRunCount;
    private long tutorialDownMoveCount;
    private long tutorialUpMoveCount;
    private long tutorialRightMoveCount;
    private long tutorialLeftMoveCount;
    private long tutorialWordForwardCount;
    private long tutorialWordBackwardCount;
    private long tutorialPageDownCount;
    private long tutorialPageUpCount;
    private long tutorialLineStartCount;
    private long tutorialLineEndCount;
    private long tutorialBufferStartCount;
    private long tutorialBufferEndCount;
    private long tutorialDebugStopCount;
    private long tutorialDebugFinishCount;
    private long tutorialCopyCount;
    private long tutorialKillCount;
    private long tutorialYankCount;
    private long tutorialMarkWholeCount;
    private long tutorialServerUsageCount;

    public EmacsSession(EditorBuffer initialBuffer) {
        this(initialBuffer, FileNameCompleter.system(), null);
    }

    EmacsSession(EditorBuffer initialBuffer, FileNameCompleter fileNameCompleter) {
        this(initialBuffer, fileNameCompleter, null);
    }

    /** 主控制台使用的持久化会话：断点保存在用户配置目录的 properties 文件中。 */
    public static EmacsSession persistent(EditorBuffer initialBuffer) {
        return openWithBreakpointStore(initialBuffer, BreakpointRegistry.defaultStorageFile());
    }

    /** 指定断点持久化文件打开会话（便于测试和自定义部署）。 */
    public static EmacsSession openWithBreakpointStore(EditorBuffer initialBuffer, Path breakpointFile) {
        return new EmacsSession(initialBuffer, FileNameCompleter.system(), breakpointFile);
    }

    private EmacsSession(EditorBuffer initialBuffer, FileNameCompleter fileNameCompleter, Path breakpointFile) {
        this.fileNameCompleter = Objects.requireNonNull(fileNameCompleter, "fileNameCompleter");
        this.breakpoints = new BreakpointRegistry(breakpointFile);
        EditorWindow initial = new EditorWindow(Objects.requireNonNull(initialBuffer, "buffer"));
        this.selected = initial;
        this.windowTree = new WindowLayout.Leaf(initial);
        this.message = initialBuffer.path().map(path -> openedMessage(initialBuffer, path))
                .orElse("RedTrace Emacs-like multi-window editor. C-x C-f: open file, C-x C-c: quit");
        resize(screenRows, screenColumns);
    }

    public EditorBuffer buffer() {
        return selected.buffer;
    }

    public int lineIndex() {
        return selected.lineIndex;
    }

    public int charOffset() {
        return selected.charOffset;
    }

    public int visualColumn() {
        return DisplayWidth.columnAt(currentLine(), selected.charOffset);
    }

    public int topLine() {
        return selected.topLine;
    }

    public int leftColumn() {
        return selected.leftColumn;
    }

    public int viewportRows() {
        return selected.viewportRows;
    }

    public int viewportColumns() {
        return selected.viewportColumns;
    }

    public InputMode mode() {
        return mode;
    }

    public String minibuffer() {
        return minibuffer.toString();
    }

    public int minibufferCursor() {
        return minibufferCursor;
    }

    public String prompt() {
        return prompt;
    }

    public String message() {
        return message == null ? "" : message;
    }

    public boolean isQuitRequested() {
        return quitRequested;
    }

    public MinecraftServerStatus minecraftServerStatus() {
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        return lifecycle == null ? minecraftServerStatus : lifecycle.status();
    }

    /** 手动设置指示灯；仅在尚未接入 Minecraft 服务器进程生命周期时作为回退值。 */
    public void setMinecraftServerStatus(MinecraftServerStatus status) {
        minecraftServerStatus = Objects.requireNonNull(status, "status");
    }

    /** 终端尺寸变化时由渲染器调用：rows/columns 是整个终端，包含所有 mode line 和 echo area。 */
    public void resize(int rows, int columns) {
        screenRows = Math.max(3, rows);
        screenColumns = Math.max(1, columns);
        applyWindowGeometry();
    }

    /**
     * 按当前屏幕尺寸重新划分窗口区域，并把内容高宽（不含断点栏）写回每个窗口。
     * 如果终端缩得太小，无法继续容纳当前分割布局，则退化为只保留选中窗口。
     */
    private void applyWindowGeometry() {
        int availableRows = Math.max(1, screenRows - 1); // 最后一行永远是全局 echo area
        WindowLayout.Plan plan = WindowLayout.plan(windowTree, availableRows, screenColumns);
        if (plan == null) {
            windowTree = new WindowLayout.Leaf(selected);
            plan = WindowLayout.plan(windowTree, availableRows, screenColumns);
            message = EditorLocalization.t("Window layout collapsed: terminal too small");
        }
        if (plan == null) {
            windowPlan = new WindowLayout.Plan(List.of(), List.of());
            return;
        }
        windowPlan = plan;
        List<WindowLayout.Placement> placements = plan.placements();
        for (WindowLayout.Placement placement : placements) {
            EditorWindow window = placement.window();
            window.viewportRows = Math.max(1, placement.rows() - 1); // 去掉该窗口自己的 mode line
            int gutterWidth = window.buffer.isMcFunction() ? EmacsRenderer.breakpointGutterWidth() : 0;
            window.viewportColumns = Math.max(1, placement.columns() - gutterWidth);
        }
        for (WindowLayout.Placement placement : placements) {
            ensureCursorVisible(placement.window());
        }
    }

    /** 当前终端上所有窗口，按布局树的从左到右、从上到下顺序。 */
    public List<EditorWindow> windows() {
        return WindowLayout.windows(windowTree);
    }

    public int windowCount() {
        return WindowLayout.windows(windowTree).size();
    }

    public EditorWindow selectedWindow() {
        return selected;
    }

    /** 当前帧的窗口几何信息；渲染器在 resize 之后使用。 */
    List<WindowLayout.Placement> windowPlacements() {
        return windowPlan.placements();
    }

    /** 当前帧窗口之间的制表符分隔线段；渲染器在 resize 之后使用。 */
    List<WindowLayout.Separator> windowSeparators() {
        return windowPlan.separators();
    }

    /** C-x 2：上下拆分当前窗口，新窗口显示同一个缓冲区并成为选中窗口。 */
    public boolean splitWindowBelow() {
        return splitSelectedWindow(WindowLayout.Orientation.STACKED);
    }

    /** C-x 3：左右拆分当前窗口，新窗口显示同一个缓冲区并成为选中窗口。 */
    public boolean splitWindowRight() {
        return splitSelectedWindow(WindowLayout.Orientation.SIDE_BY_SIDE);
    }

    private boolean splitSelectedWindow(WindowLayout.Orientation orientation) {
        EditorWindow created = selected.copyForSplit();
        WindowLayout.Node newTree = WindowLayout.insertSplit(windowTree, selected, created, orientation);
        if (newTree == null) {
            message = EditorLocalization.t("Selected window is not in the layout");
            return false;
        }
        WindowLayout.Plan plan =
                WindowLayout.plan(newTree, Math.max(1, screenRows - 1), screenColumns);
        if (plan == null) {
            message = orientation == WindowLayout.Orientation.STACKED
                    ? EditorLocalization.t("Window is too small to split below")
                    : EditorLocalization.t("Window is too small to split right");
            return false;
        }
        windowTree = newTree;
        selected = created;
        applyWindowGeometry();
        message = orientation == WindowLayout.Orientation.STACKED
                ? EditorLocalization.t("Split below: new window selected")
                : EditorLocalization.t("Split right: new window selected");
        return true;
    }

    /** C-x o：循环选择下一个窗口。 */
    public boolean otherWindow() {
        List<EditorWindow> selectable = new ArrayList<>();
        for (EditorWindow window : windows()) {
            if (window != tutorialGuideWindow) {
                selectable.add(window);
            }
        }
        if (selectable.size() < 2) {
            message = EditorLocalization.t(windows().size() > selectable.size()
                    ? "Only one editor window; the tutorial panel is read-only"
                    : "Only one window");
            return false;
        }
        int index = selectable.indexOf(selected);
        if (index < 0) {
            index = 0;
        }
        int next = (index + 1) % selectable.size();
        selected = selectable.get(next);
        ensureCursorVisible(selected);
        message = EditorLocalization.t("Window %d/%d", next + 1, selectable.size());
        return true;
    }

    /** C-x 0：删除选中窗口；只剩一个窗口时不删除。 */
    public boolean deleteSelectedWindow() {
        if (debugSessionActive()) {
            message = EditorLocalization.t("Cannot delete windows while debugging; finish or press C-c C-q");
            return false;
        }
        List<EditorWindow> all = windows();
        if (all.size() < 2) {
            message = EditorLocalization.t("Only one window");
            return false;
        }
        boolean bufferShownElsewhere = all.stream()
                .anyMatch(window -> window != selected && window.buffer == selected.buffer);
        if (selected.buffer.isModified() && !bufferShownElsewhere) {
            message = EditorLocalization.t("Unsaved changes; save before deleting the only window showing this buffer");
            return false;
        }
        int index = all.indexOf(selected);
        EditorWindow next = all.get((index + 1) % all.size());
        windowTree = WindowLayout.remove(windowTree, selected);
        selected = next;
        applyWindowGeometry();
        message = EditorLocalization.t("Deleted window");
        return true;
    }

    /**
     * C-x 1：只保留选中窗口。
     * 如果其他窗口显示着未保存且选中窗口没有显示的缓冲区，会拒绝以避免丢修改。
     */
    public boolean deleteOtherWindows() {
        if (debugSessionActive()) {
            message = EditorLocalization.t("Cannot delete windows while debugging; finish or press C-c C-q");
            return false;
        }
        List<EditorWindow> all = windows();
        if (all.size() < 2) {
            message = EditorLocalization.t("Only one window");
            return false;
        }
        for (EditorWindow window : all) {
            if (window == selected) {
                continue;
            }
            if (window.buffer.isModified() && window.buffer != selected.buffer) {
                message = EditorLocalization.t("Unsaved changes in another window; save before deleting other windows");
                return false;
            }
        }
        windowTree = new WindowLayout.Leaf(selected);
        applyWindowGeometry();
        message = EditorLocalization.t("Deleted other windows");
        return true;
    }

    /** C-x ^：把选中窗口增高一行（从其同方向兄弟窗口借一行）。 */
    public boolean enlargeWindowHeight() {
        return resizeSelectedWindow(true, 1);
    }

    /** C-x -：把选中窗口变矮一行。 */
    public boolean shrinkWindowHeight() {
        return resizeSelectedWindow(true, -1);
    }

    /** C-x }：把选中窗口加宽一列。 */
    public boolean enlargeWindowWidth() {
        return resizeSelectedWindow(false, 1);
    }

    /** C-x {：把选中窗口变窄一列。 */
    public boolean shrinkWindowWidth() {
        return resizeSelectedWindow(false, -1);
    }

    private boolean resizeSelectedWindow(boolean vertical, int delta) {
        int availableRows = Math.max(1, screenRows - 1);
        WindowLayout.Orientation orientation = vertical
                ? WindowLayout.Orientation.STACKED : WindowLayout.Orientation.SIDE_BY_SIDE;
        WindowLayout.Node resized = WindowLayout.resizeWindow(
                windowTree, selected, vertical, delta, availableRows, screenColumns);
        if (resized == null) {
            message = WindowLayout.hasSplitFor(windowTree, selected, orientation)
                    ? EditorLocalization.t("Cannot resize further: window is at minimum size")
                    : EditorLocalization.t("No split window to resize in that direction");
            return false;
        }
        windowTree = resized;
        applyWindowGeometry();
        message = vertical
                ? (delta > 0 ? EditorLocalization.t("Enlarged window height")
                        : EditorLocalization.t("Shrank window height"))
                : (delta > 0 ? EditorLocalization.t("Enlarged window width")
                        : EditorLocalization.t("Shrank window width"));
        return true;
    }

    /** C-x +：把当前所有窗口的分割比例恢复为均匀分配。 */
    public boolean balanceWindows() {
        if (windowCount() < 2) {
            message = EditorLocalization.t("Only one window");
            return false;
        }
        WindowLayout.Node balanced = WindowLayout.balance(windowTree);
        if (WindowLayout.plan(balanced, Math.max(1, screenRows - 1), screenColumns) == null) {
            message = EditorLocalization.t("Cannot balance windows at current terminal size");
            return false;
        }
        windowTree = balanced;
        applyWindowGeometry();
        message = EditorLocalization.t("Balanced windows");
        return true;
    }

    /**
     * 在指定窗口显示一个已经存在的缓冲区，而不把它写回磁盘或创建新文件。
     * 这是后续“输出/调试”面板的基础：先拆出窗口，再把内存缓冲区交给那个窗口。
     */
    public boolean showBufferInWindow(EditorWindow window, EditorBuffer newBuffer) {
        Objects.requireNonNull(window, "window");
        Objects.requireNonNull(newBuffer, "newBuffer");
        if (debugSessionActive()) {
            message = EditorLocalization.t("Cannot replace window buffers while debugging; finish or press C-c C-q");
            return false;
        }
        if (!WindowLayout.contains(windowTree, window)) {
            message = EditorLocalization.t("Window is not part of this session layout");
            return false;
        }
        if (window.buffer == newBuffer) {
            return true;
        }
        boolean oldBufferStillVisible = windows().stream()
                .anyMatch(other -> other != window && other.buffer == window.buffer);
        if (window.buffer.isModified() && !oldBufferStillVisible) {
            message = EditorLocalization.t("Unsaved changes; save before replacing this window's buffer");
            return false;
        }
        rememberFileCursor(window);
        window.buffer = newBuffer;
        restoreFileCursor(window, newBuffer);
        clearMark();
        applyWindowGeometry();
        message = EditorLocalization.t("Showing %s", newBuffer.displayName());
        return true;
    }

    public void handleKey(KeyEvent key) {
        Objects.requireNonNull(key, "key");
        boolean diagnosticWasShown = diagnosticCard != null;
        clearHoverPreview();
        clearDiagnosticCard();
        if (diagnosticWasShown && key.kind() == KeyEvent.Kind.ESCAPE) {
            diagnosticDismissedKey = diagnosticLineKey();
        }
        if (key.kind() == KeyEvent.Kind.EOF) {
            terminateActiveDebugSession(false);
            quitRequested = true;
            return;
        }
        if (mode == InputMode.NORMAL && key.kind() == KeyEvent.Kind.ENTER
                && tutorialFlow != null
                && tutorialFlow.steps.get(tutorialFlow.index).waitForEnter()) {
            advanceTutorialAfterConfirm();
            return;
        }
        if (debugCallStepPromptActive && mode == InputMode.NORMAL) {
            handleDebugCallStepPrompt(key);
            tutorialTick();
            return;
        }
        switch (mode) {
            case MINIBUFFER -> handleMinibufferKey(key);
            case PREFIX_C_X -> handlePrefixKey(key);
            case PREFIX_C_C -> handlePrefixCtrlCKey(key);
            case PREFIX_M_G -> handlePrefixMetaGKey(key);
            case NORMAL -> handleNormalKey(key);
        }
        tutorialTick();
    }

    private void handleNormalKey(KeyEvent key) {
        if (debugStorageTreeNavigationActive()) {
            if (key.kind() == KeyEvent.Kind.UP || key.isCtrl('p')) {
                moveDebugStorageTreeSelection(-1);
                return;
            }
            if (key.kind() == KeyEvent.Kind.DOWN || key.isCtrl('n')) {
                moveDebugStorageTreeSelection(1);
                return;
            }
            if (key.kind() == KeyEvent.Kind.ENTER) {
                toggleSelectedDebugStorageTreeNode();
                return;
            }
            if (key.kind() == KeyEvent.Kind.LEFT || key.isCtrl('b')) {
                moveDebugStorageTreeSelectionToExpandable(-1);
                return;
            }
            if (key.kind() == KeyEvent.Kind.RIGHT || key.isCtrl('f')) {
                moveDebugStorageTreeSelectionToExpandable(1);
                return;
            }
        }
        if (selected.buffer.isMenu() && handleMenuKey(key)) return;
        switch (key.kind()) {
            case CTRL -> {
                switch (key.codePoint()) {
                    case 'x' -> {
                        mode = InputMode.PREFIX_C_X;
                        message = "";
                    }
                    case 'c' -> {
                        mode = InputMode.PREFIX_C_C;
                        message = "";
                    }
                    case 'f' -> moveForwardChar();
                    case 'b' -> moveBackwardChar();
                    case 'n' -> moveVertical(1);
                    case 'p' -> moveVertical(-1);
                    case 'a' -> moveBeginningOfLine();
                    case 'e' -> moveEndOfLine();
                    case 'v' -> moveVertical(Math.max(1, selected.viewportRows));
                    case 'l' -> recenter();
                    case 'd' -> deleteForwardChar();
                    case ' ' -> setMark();
                    case 'w' -> killRegion();
                    case 'y' -> yankClipboard();
                    case 'g' -> {
                        clearMark();
                        message = EditorLocalization.t("Quit");
                    }
                    case 's' -> message = "C-s is undefined; save with C-c s (or C-x C-s)";
                    default -> message = key.describe() + " is undefined";
                }
            }
            case META -> {
                if (key.isMeta('f')) {
                    moveWordForward();
                } else if (key.isMeta('b')) {
                    moveWordBackward();
                } else if (key.isMeta('<')) {
                    moveBufferStart();
                } else if (key.isMeta('>')) {
                    moveBufferEnd();
                } else if (key.isMeta('v')) {
                    moveVertical(-Math.max(1, selected.viewportRows));
                } else if (key.isMeta('w')) {
                    copyRegion();
                } else if (key.isMeta('x')) {
                    beginExtendedCommandMinibuffer();
                } else if (key.isMeta('g')) {
                    mode = InputMode.PREFIX_M_G;
                    message = EditorLocalization.t("M-g g Goto line");
                } else {
                    message = key.describe() + " is undefined";
                }
            }
            case UP -> moveVertical(-1);
            case DOWN -> moveVertical(1);
            case LEFT -> moveBackwardChar();
            case RIGHT -> moveForwardChar();
            case HOME -> moveBeginningOfLine();
            case END -> moveEndOfLine();
            case PAGE_UP -> moveVertical(-Math.max(1, selected.viewportRows));
            case PAGE_DOWN -> moveVertical(Math.max(1, selected.viewportRows));
            case ENTER -> enterPressed();
            case CHARACTER -> handleCharacter(key.codePoint());
            case BACKSPACE -> backspacePressed();
            case DELETE -> deleteForwardChar();
            case ESCAPE -> {
                clearMark();
                message = EditorLocalization.t("Quit");
            }
            default -> message = key.describe() + " is undefined";
        }
    }

    /** 只有当前选中窗口正是暂停源窗口时，上下键和 Enter 才操作存储树。 */
    private boolean debugStorageTreeNavigationActive() {
        return isDebugTracePaused() && debugHighlightWindow != null && selected == debugHighlightWindow
                && !debugCursorReleased;
    }

    /** C-c C-f：在暂停的调试源窗口中释放或重新锁定光标。 */
    private void toggleDebugCursorReleased() {
        if (!isDebugTracePaused() || debugHighlightWindow == null
                || selected != debugHighlightWindow) {
            message = EditorLocalization.t("Not paused at a debug source line");
            return;
        }
        if (!debugCursorReleased) {
            debugCursorReleased = true;
            message = EditorLocalization.t(
                    "Debug cursor released; move freely in the source file, press C-c C-f to lock it again");
            return;
        }
        debugCursorReleased = false;
        EditorWindow window = debugHighlightWindow;
        window.lineIndex = debugHighlightLine;
        window.charOffset = 0;
        window.goalColumn = -1;
        ensureCursorVisible(window);
        message = EditorLocalization.t("Debug cursor locked to the paused line");
    }

    boolean isDebugCursorReleased() {
        return debugCursorReleased;
    }

    private void enterPressed() {
        if (selected.buffer.isWiki()) {
            followWikiLinkOnCurrentLine();
        } else if (selected.buffer.isDirectoryListing()) {
            openCurrentDirectoryEntry();
        } else if (selected.buffer.isWelcome()) {
            startScratchBuffer();
        } else {
            insertNewline();
        }
    }

    private boolean handleMenuKey(KeyEvent key) {
        ChoiceMenu menu = selected.buffer.menu();
        int delta = 0;
        if (key.kind() == KeyEvent.Kind.UP || key.isCtrl('p')) delta = -1;
        else if (key.kind() == KeyEvent.Kind.DOWN || key.isCtrl('n')) delta = 1;
        if (delta != 0) {
            menu.move(delta);
            selected.lineIndex = menu.selectedIndex();
            selected.charOffset = 0;
            selected.goalColumn = -1;
            clearMark();
            message = "";
            ensureMenuSelectionVisible(menu);
            return true;
        }
        if (key.kind() == KeyEvent.Kind.ENTER) {
            activateMenuItem(menu.selected().id());
            return true;
        }
        return false;
    }

    private void ensureMenuSelectionVisible(ChoiceMenu menu) {
        int itemSlots = EmacsRenderer.menuItemSlots(menu, Math.max(1, selected.viewportRows));
        int index = menu.selectedIndex();
        if (index < selected.topLine) selected.topLine = index;
        if (index >= selected.topLine + itemSlots) selected.topLine = index - itemSlots + 1;
        selected.topLine = Math.max(0, Math.min(selected.topLine,
                Math.max(0, menu.items().size() - itemSlots)));
    }

    private void activateMenuItem(String id) {
        switch (id) {
            case "open-file" -> beginFindFileMinibuffer();
            case "scratch" -> startScratchBuffer();
            case "tutorial" -> openSubmenu(StartMenus.TUTORIAL);
            case "wiki" -> openSubmenu(StartMenus.WIKI);
            case "tutorial-reset" -> openSubmenu(StartMenus.TUTORIAL_RESET);
            case "tutorial-reset-confirm" -> resetTutorialExamples();
            case "settings" -> openSubmenu(StartMenus.SETTINGS);
            case "language" -> openSubmenu(StartMenus.LANGUAGE);
            case "minecraft-server" -> openSubmenu(StartMenus.SERVER);
            case "server-ip" -> beginServerSettingMinibuffer("server-ip");
            case "server-port" -> beginServerSettingMinibuffer("server-port");
            case "server-java" -> beginServerSettingMinibuffer("server-java");
            case "server-proxy" -> beginServerSettingMinibuffer("server-proxy");
            case "server-client-dir" -> beginServerSettingMinibuffer("server-client-dir");
            case "server-eula" -> beginServerEulaMinibuffer();
            case "server-download" -> startServerDownload();
            case "back" -> menuBack();
            case "quit" -> {
                String serverError = terminateActiveDebugSession(false);
                if (!serverError.isEmpty()) {
                    message = serverError;
                    return;
                }
                quitRequested = true;
                message = EditorLocalization.t("Quit");
            }
            default -> {
                if (id.startsWith("language:")) {
                    chooseMenuLanguage(id.substring("language:".length()));
                } else if (id.startsWith("tutorial:")) {
                    openTutorialLesson(id.substring("tutorial:".length()));
                } else if (id.startsWith("wiki:")) {
                    openWikiPage(id.substring("wiki:".length()));
                } else {
                    message = EditorLocalization.t("Unknown menu action: %s", id);
                }
            }
        }
    }

    private void openSubmenu(String screenId) {
        String current = selected.buffer.menu().id();
        if (!current.isEmpty()) startMenuHistory.addLast(current);
        showStartMenu(screenId);
    }

    private void menuBack() {
        showStartMenu(startMenuHistory.isEmpty() ? StartMenus.MAIN : startMenuHistory.removeLast());
    }

    private void chooseMenuLanguage(String language) {
        if (!EditorLocalization.setLanguage(language)) {
            message = EditorLocalization.t("Failed to save language setting");
            return;
        }
        // 语言页由设置页进入；切换后回到用新语言重建的设置页。
        if (!startMenuHistory.isEmpty()) startMenuHistory.removeLast();
        showStartMenu(StartMenus.SETTINGS);
    }

    /** C-c C-t / M-x tutorial：从文件返回教程目录。未保存修改和活动调试会话会被拒绝，避免丢内容。 */
    private void openTutorialMenu() {
        if (debugSessionActive()) {
            message = EditorLocalization.t(
                    "Debug session active; press C-c C-q to leave debug mode before opening the tutorial");
            return;
        }
        if (selected.buffer.isModified()) {
            message = EditorLocalization.t("Unsaved changes; save with C-c s or C-x C-w first");
            return;
        }
        endTutorialFlow();
        startMenuHistory.clear();
        showStartMenu(StartMenus.TUTORIAL);
    }

    /** M-x wiki：打开内部 wiki 目录；未保存修改和活动调试会话会被拒绝。 */
    private void openWikiMenu() {
        if (debugSessionActive()) {
            message = EditorLocalization.t(
                    "Debug session active; press C-c C-q to leave debug mode before opening the internal wiki");
            return;
        }
        if (selected.buffer.isModified()) {
            message = EditorLocalization.t("Unsaved changes; save with C-c s or C-x C-w first");
            return;
        }
        endTutorialFlow();
        startMenuHistory.clear();
        showStartMenu(StartMenus.WIKI);
    }

    private void openWikiPage(String pageId) {
        WikiRepository.Page page = WikiRepository.page(pageId);
        if (page == null) {
            message = EditorLocalization.t("Unknown wiki page: %s", pageId);
            return;
        }
        if (debugSessionActive()) {
            message = EditorLocalization.t(
                    "Debug session active; press C-c C-q to leave debug mode before opening the internal wiki");
            return;
        }
        if (selected.buffer.isModified()) {
            message = EditorLocalization.t("Unsaved changes; save with C-c s or C-x C-w first");
            return;
        }
        try {
            String text = WikiRepository.content(page);
            EditorBuffer wiki = EditorBuffer.wiki("*Wiki: " + WikiRepository.title(page) + "*",
                    text, WikiFormatter.format(text));
            endTutorialFlow();
            selected.buffer = wiki;
            selected.lineIndex = 0;
            selected.charOffset = 0;
            selected.topLine = 0;
            selected.leftColumn = 0;
            selected.goalColumn = -1;
            clearMark();
            mode = InputMode.NORMAL;
            applyWindowGeometry();
            message = EditorLocalization.t(
                    "Wiki page: %s (move to a [wiki:name] link line and press Enter; M-x wiki returns to the home)",
                    WikiRepository.title(page));
        } catch (IOException | RuntimeException exception) {
            message = EditorLocalization.t("Failed to load wiki page: %s", detailOf(exception));
        }
    }

    /** wiki 页面的 Enter：当前行是 [wiki:xxx] 链接时打开目标，否则给出提示。 */
    private void followWikiLinkOnCurrentLine() {
        String line = selected.buffer.line(selected.lineIndex).stripLeading();
        if (!line.startsWith("[wiki:")) {
            message = EditorLocalization.t("No wiki link on this line");
            return;
        }
        int end = line.indexOf(']');
        if (end < 0) {
            message = EditorLocalization.t("No wiki link on this line");
            return;
        }
        String target = line.substring("[wiki:".length(), end);
        if (target.isEmpty() || !target.matches("[A-Za-z0-9_-]+")) {
            message = EditorLocalization.t("No wiki link on this line");
            return;
        }
        if (target.equals("index")) {
            showStartMenu(StartMenus.WIKI);
            return;
        }
        openWikiPage(target);
    }

    private void openTutorialLesson(String lessonId) {
        try {
            Path file = TutorialRepository.entryFile(lessonId);
            if (!openFile(file.toString())) {
                return;
            }
            startTutorialFlow(lessonId);
        } catch (IOException | RuntimeException exception) {
            message = EditorLocalization.t("Failed to create tutorial files: %s", detailOf(exception));
        }
    }

    private void resetTutorialExamples() {
        endTutorialFlow();
        try {
            TutorialRepository.reset();
        } catch (IOException | RuntimeException exception) {
            message = EditorLocalization.t("Failed to create tutorial files: %s", detailOf(exception));
            showStartMenu(StartMenus.TUTORIAL_RESET);
            return;
        }
        // 重置确认页是从教程页进入的；停留历史里的教程页，避免返回时再次打开确认页。
        if (!startMenuHistory.isEmpty() && StartMenus.TUTORIAL.equals(startMenuHistory.peekLast())) {
            startMenuHistory.removeLast();
        }
        showStartMenu(StartMenus.TUTORIAL);
        message = EditorLocalization.t("Tutorial examples were reset");
    }

    /** 进入一节课的交互流程；只有完成所有步骤才记录该课完成。 */
    private void startTutorialFlow(String lessonId) {
        List<TutorialStep> steps = tutorialSteps(lessonId);
        if (steps.isEmpty()) {
            return;
        }
        if (debugMode && !debugSessionActive()) {
            debugMode = false;
        }
        tutorialFlow = new TutorialFlow(lessonId, steps);
        tutorialSourceWindow = selected;
        tutorialFlow.before = tutorialFacts();
        tutorialGuideMessage = "";
        showTutorialStep();
    }

    private void endTutorialFlow() {
        tutorialFlow = null;
        tutorialSourceWindow = null;
        tutorialGuideMessage = "";
        closeTutorialGuide();
    }

    private void advanceTutorialAfterConfirm() {
        TutorialFlow flow = tutorialFlow;
        if (flow == null) {
            return;
        }
        flow.index++;
        if (flow.index >= flow.steps.size()) {
            completeTutorialFlow(flow);
            return;
        }
        flow.before = tutorialFacts();
        showTutorialStep();
    }

    private void showTutorialStep() {
        TutorialFlow flow = tutorialFlow;
        if (flow == null) {
            return;
        }
        TutorialStep step = flow.steps.get(flow.index);
        String message = EditorLocalization.t("[Tutorial %d/%d | Step %d/%d] %s",
                TutorialRepository.lessonNumber(flow.lessonId),
                TutorialRepository.lessons().size(),
                flow.index + 1, flow.steps.size(),
                EditorLocalization.t(step.instructionKey()));
        tutorialGuideMessage = message;
        this.message = message;
        displayTutorialGuide(tutorialGuideText(flow));
        // 调试“下一行会调用函数”的选择提示必须留在 echo area 里；教程步骤仍显示在右侧面板中。
        if (debugCallStepPromptActive || debugBranchCallPromptActive) {
            this.message = currentDebugCallStepPromptMessage();
        }
    }

    /** 每次按键、模拟结束和调试事件后调用；一次最多推进一个步骤。 */
    private void tutorialTick() {
        TutorialFlow flow = tutorialFlow;
        if (flow == null) {
            return;
        }
        TutorialFacts now = tutorialFacts();
        TutorialStep step = flow.steps.get(flow.index);
        if (step.completed().test(flow.before, now)) {
            flow.index++;
            if (flow.index >= flow.steps.size()) {
                completeTutorialFlow(flow);
                return;
            }
            flow.before = now;
            showTutorialStep();
            return;
        }
        ensureTutorialGuide();
        // 教程引导像 IDEA 的交互式教程一样常驻底部；但不要覆盖 minibuffer 提示、
        // 调试分支选择提示，以及用户刚触发的重要操作反馈。
        if (mode == InputMode.NORMAL && !debugCallStepPromptActive && !debugBranchCallPromptActive
                && (message == null || message.isEmpty() || message.equals(tutorialGuideMessage))) {
            message = tutorialGuideMessage;
        }
    }

    private void completeTutorialFlow(TutorialFlow flow) {
        TutorialRepository.markCompleted(flow.lessonId);
        closeTutorialOutputWindow();
        tutorialFlow = null;
        tutorialSourceWindow = null;
        String completion = EditorLocalization.t(
                "Tutorial lesson complete: %s. Press C-c C-t to choose the next lesson.",
                TutorialRepository.title(flow.lessonId));
        tutorialGuideMessage = completion;
        message = completion;
        displayTutorialGuide(completion);
    }

    /** 教程完成后清理本次运行打开的只读输出窗口，让用户回到干净的文件窗口。 */
    private void closeTutorialOutputWindow() {
        EditorWindow window = outputWindow;
        outputWindow = null;
        outputBuffer = null;
        if (window == null || !WindowLayout.contains(windowTree, window)) {
            return;
        }
        List<EditorWindow> all = windows();
        if (all.size() <= 1) {
            return;
        }
        if (selected == window) {
            EditorWindow next = tutorialSourceWindow;
            if (next == null || next == window || !WindowLayout.contains(windowTree, next)) {
                next = null;
                for (EditorWindow candidate : all) {
                    if (candidate != window) {
                        next = candidate;
                        break;
                    }
                }
            }
            if (next != null) {
                selected = next;
            }
        }
        windowTree = WindowLayout.remove(windowTree, window);
        applyWindowGeometry();
    }

    /** 当前教程步骤要高亮的屏幕区域；渲染器据此绘制聚光灯。 */
    TutorialSpotlight tutorialSpotlight() {
        TutorialFlow flow = tutorialFlow;
        if (flow == null) {
            return TutorialSpotlight.NONE;
        }
        return flow.steps.get(flow.index).spotlight();
    }

    EditorWindow tutorialSourceWindow() {
        return tutorialSourceWindow;
    }

    EditorWindow tutorialGuideWindow() {
        return tutorialGuideWindow;
    }

    EditorWindow tutorialOutputWindow() {
        return outputWindow;
    }

    private TutorialFacts tutorialFacts() {
        DebugSession session = debugSession;
        Region region = activeRegion();
        boolean regionNonEmpty = region != null && !regionText(region).isEmpty();
        return new TutorialFacts(
                tutorialEditorWindowCount(),
                selected,
                selected.buffer.path().orElse(null),
                selected.buffer.displayName(),
                selected.lineIndex,
                selected.charOffset,
                commentLineCount(selected.buffer),
                tutorialSaveCount,
                tutorialRunCount,
                tutorialDownMoveCount,
                tutorialUpMoveCount,
                tutorialRightMoveCount,
                tutorialLeftMoveCount,
                tutorialWordForwardCount,
                tutorialWordBackwardCount,
                tutorialPageDownCount,
                tutorialPageUpCount,
                tutorialLineStartCount,
                tutorialLineEndCount,
                tutorialBufferStartCount,
                tutorialBufferEndCount,
                tutorialDebugStopCount,
                tutorialDebugFinishCount,
                debugMode,
                session != null,
                session != null && session.getState() == DebugState.PAUSED,
                hasBreakpointAt(selected, selected.lineIndex),
                hoverPreview != null || macroHoverPreview != null,
                markActiveIn(selected),
                regionNonEmpty,
                tutorialCopyCount,
                tutorialKillCount,
                tutorialYankCount,
                tutorialMarkWholeCount,
                Set.copyOf(debugTreeExpanded),
                debugTreeSelectedPath,
                debugCallStepPromptActive,
                tutorialServerUsageCount,
                manualMinecraftServerRunning());
    }

    private int tutorialEditorWindowCount() {
        int count = 0;
        for (EditorWindow window : windows()) {
            if (window != tutorialGuideWindow) {
                count++;
            }
        }
        return count;
    }

    private String tutorialGuideText(TutorialFlow flow) {
        TutorialStep step = flow.steps.get(flow.index);
        return EditorLocalization.t("Tutorial panel title") + "\n"
                + EditorLocalization.t("Lesson %d/%d: %s",
                TutorialRepository.lessonNumber(flow.lessonId),
                TutorialRepository.lessons().size(),
                TutorialRepository.title(flow.lessonId)) + "\n"
                + EditorLocalization.t("Step %d/%d", flow.index + 1, flow.steps.size()) + "\n"
                + "------------------------------\n"
                + EditorLocalization.t("Current step") + "\n"
                + EditorLocalization.t(step.instructionKey()) + "\n"
                + EditorLocalization.t("Complete the action above; I will advance automatically.") + "\n"
                + "\n"
                + EditorLocalization.t("Interface") + "\n"
                + EditorLocalization.t("Left: file window; edit and save here.") + "\n"
                + EditorLocalization.t("Right: this tutorial panel; shows only the current step.") + "\n"
                + EditorLocalization.t("File window mode line: %s editable; -:**- unsaved changes.",
                EditorLocalization.t("-- NORMAL --")) + "\n"
                + EditorLocalization.t("The focused window's mode line is lit up; C-x o moves the lit mode line with the focus.") + "\n"
                + EditorLocalization.t("Very bottom: echo area for status and command prompts.") + "\n";
    }

    /** 打开或刷新右侧只读教程面板；它不参与 C-x o 的窗口循环，避免和编辑器窗口抢焦点。 */
    private void displayTutorialGuide(String text) {
        EditorBuffer guide = EditorBuffer.output("*Tutorial*", text);
        if (tutorialGuideWindow != null && WindowLayout.contains(windowTree, tutorialGuideWindow)
                && tutorialGuideWindow != selected) {
            tutorialGuideWindow.buffer = guide;
            tutorialGuideWindow.lineIndex = 0;
            tutorialGuideWindow.charOffset = 0;
            tutorialGuideWindow.topLine = 0;
            tutorialGuideWindow.leftColumn = 0;
            tutorialGuideBuffer = guide;
            applyWindowGeometry();
            return;
        }
        if (tutorialGuideWindow != null && !WindowLayout.contains(windowTree, tutorialGuideWindow)) {
            tutorialGuideWindow = null;
            tutorialGuideBuffer = null;
        }
        EditorWindow created = selected.copyForSplit();
        WindowLayout.Node newTree = WindowLayout.insertSplit(windowTree, selected, created,
                WindowLayout.Orientation.SIDE_BY_SIDE);
        if (newTree == null
                || WindowLayout.plan(newTree, Math.max(1, screenRows - 1), screenColumns) == null) {
            return;
        }
        windowTree = newTree;
        created.buffer = guide;
        created.lineIndex = 0;
        created.charOffset = 0;
        created.topLine = 0;
        created.leftColumn = 0;
        created.goalColumn = -1;
        tutorialGuideWindow = created;
        tutorialGuideBuffer = guide;
        applyWindowGeometry();
    }

    private void ensureTutorialGuide() {
        if (tutorialFlow == null) {
            return;
        }
        if (tutorialGuideWindow != null && WindowLayout.contains(windowTree, tutorialGuideWindow)
                && tutorialGuideWindow.buffer == tutorialGuideBuffer) {
            return;
        }
        displayTutorialGuide(tutorialGuideText(tutorialFlow));
    }

    private void closeTutorialGuide() {
        EditorWindow guide = tutorialGuideWindow;
        tutorialGuideWindow = null;
        tutorialGuideBuffer = null;
        if (guide == null || !WindowLayout.contains(windowTree, guide)) {
            return;
        }
        List<EditorWindow> all = windows();
        if (all.size() <= 1) {
            return;
        }
        if (selected == guide) {
            for (EditorWindow window : all) {
                if (window != guide) {
                    selected = window;
                    break;
                }
            }
        }
        windowTree = WindowLayout.remove(windowTree, guide);
        applyWindowGeometry();
    }

    private static int commentLineCount(EditorBuffer buffer) {
        int count = 0;
        for (int i = 0; i < buffer.lineCount(); i++) {
            if (buffer.line(i).stripLeading().startsWith("#")) {
                count++;
            }
        }
        return count;
    }

    private static String fileName(Path file) {
        return file == null || file.getFileName() == null ? "" : file.getFileName().toString();
    }

    private static boolean isOutputBuffer(String name) {
        return SimulationRunner.OUTPUT_BUFFER_NAME.equals(name);
    }

    private static TutorialStep tutorialStep(String instructionKey, TutorialSpotlight spotlight,
                                             BiPredicate<TutorialFacts, TutorialFacts> completed) {
        return new TutorialStep(instructionKey, completed, spotlight, false);
    }

    private static TutorialStep tutorialInfoStep(String instructionKey, TutorialSpotlight spotlight) {
        return new TutorialStep(instructionKey, (before, now) -> false, spotlight, true);
    }

    /** 说明步骤，但允许在完成某个动作后自动推进；按 Enter 仍可跳过。 */
    private static TutorialStep tutorialInfoOrActionStep(
            String instructionKey, TutorialSpotlight spotlight,
            BiPredicate<TutorialFacts, TutorialFacts> completed) {
        return new TutorialStep(instructionKey, completed, spotlight, true);
    }

    /** 当前光标是否停在当前行的指定检查点文字开头。 */
    private boolean tutorialCursorAtMarker(String marker) {
        if (selected == null || selected.lineIndex < 0
                || selected.lineIndex >= selected.buffer.lineCount()) {
            return false;
        }
        int column = selected.buffer.line(selected.lineIndex).indexOf(marker);
        return column >= 0 && selected.charOffset == column;
    }

    /** 当前光标是否停在包含指定标记的行的行尾。 */
    private boolean tutorialCursorAtLineEndWithMarker(String marker) {
        if (selected == null || selected.lineIndex < 0
                || selected.lineIndex >= selected.buffer.lineCount()) {
            return false;
        }
        String line = selected.buffer.line(selected.lineIndex);
        return line.contains(marker) && selected.charOffset == line.length();
    }

    /** 当前光标是否停在包含指定标记的行的行首。 */
    private boolean tutorialCursorAtLineStartWithMarker(String marker) {
        return selected != null && selected.lineIndex >= 0
                && selected.lineIndex < selected.buffer.lineCount()
                && selected.charOffset == 0
                && selected.buffer.line(selected.lineIndex).contains(marker);
    }

    /** 当前光标是否停在当前行指定单词的开头。 */
    private boolean tutorialCursorAtWordStart(String word) {
        if (selected == null || selected.lineIndex < 0
                || selected.lineIndex >= selected.buffer.lineCount()) {
            return false;
        }
        int column = selected.buffer.line(selected.lineIndex).indexOf(word);
        return column >= 0 && selected.charOffset == column;
    }

    private boolean tutorialCursorAtBufferEnd() {
        if (selected == null || selected.buffer.lineCount() == 0) {
            return false;
        }
        int last = selected.buffer.lineCount() - 1;
        return selected.lineIndex == last
                && selected.charOffset == selected.buffer.line(last).length();
    }

    private List<TutorialStep> tutorialSteps(String lessonId) {
        return switch (lessonId) {
            case TutorialRepository.LESSON_BASICS_EDIT -> List.of(
                    tutorialInfoStep("Tutorial tour: this is the file window. Edit and save your commands here. Press Enter to continue.",
                            TutorialSpotlight.FILE_WINDOW),
                    tutorialInfoStep("Tutorial tour: this is the tutorial panel. It always shows the current step. Press Enter to continue.",
                            TutorialSpotlight.TUTORIAL_PANEL),
                    tutorialInfoStep(EditorLocalization.t(
                                    "Tutorial tour: this is the mode line of the focused window. It is lit up and shows %s and whether the file is saved. Press Enter to continue.",
                                    EditorLocalization.t("-- NORMAL --")),
                            TutorialSpotlight.MODE_LINE),
                    tutorialInfoStep("Tutorial tour: this is the echo area. It shows status messages and command prompts. Press Enter to continue.",
                            TutorialSpotlight.ECHO_AREA),
                    tutorialStep("Tutorial step: press C-n or Down to move the cursor down one line; Enter inserts a new line and does not count",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.downMoveCount() > before.downMoveCount()),
                    tutorialStep("Tutorial step: press C-p or Up to move the cursor up one line",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.lineIndex() < before.lineIndex()),
                    tutorialStep("Tutorial step: press C-f or Right to move the cursor right one character",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.charOffset() > before.charOffset()),
                    tutorialStep("Tutorial step: press C-b or Left to move the cursor left one character",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.charOffset() < before.charOffset()),
                    tutorialStep("Tutorial step: start a new line, type a comment beginning with #, then save with C-c s",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.commentLineCount() > before.commentLineCount()
                                    && now.saveCount() > before.saveCount()),
                    tutorialStep("Tutorial step: press C-c C-r to run this file",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.runCount() > before.runCount()),
                    tutorialStep("Tutorial step: press C-x o to switch to *RedTrace Output*",
                            TutorialSpotlight.NONE,
                            (before, now) -> isOutputBuffer(now.bufferName())
                                    && !isOutputBuffer(before.bufferName())),
                    tutorialStep("Tutorial step: press C-x o again to return to the file",
                            TutorialSpotlight.NONE,
                            (before, now) -> !isOutputBuffer(now.bufferName())
                                    && isOutputBuffer(before.bufferName())));
            case TutorialRepository.LESSON_CURSOR -> List.of(
                    tutorialStep("Tutorial step: cursor quest 1/13: press C-n or Down to reach the line with [1DOWN], then use C-f/C-b to put the cursor on the LEFTMOST character of [1DOWN] (the [ character itself)",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.downMoveCount() > before.downMoveCount()
                                    && tutorialCursorAtMarker("[1DOWN]")),
                    tutorialStep("Tutorial step: cursor quest 2/13: press C-p or Up to reach the line with [2UP], then use C-f/C-b to put the cursor on the LEFTMOST character of [2UP] (the [ character itself)",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.upMoveCount() > before.upMoveCount()
                                    && tutorialCursorAtMarker("[2UP]")),
                    tutorialStep("Tutorial step: cursor quest 3/13: press C-f or Right to put the cursor on the LEFTMOST character of [3RIGHT] (the [ character itself)",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.rightMoveCount() > before.rightMoveCount()
                                    && tutorialCursorAtMarker("[3RIGHT]")),
                    tutorialStep("Tutorial step: cursor quest 4/13: press C-b or Left to put the cursor on the LEFTMOST character of [4LEFT] (the [ character itself)",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.leftMoveCount() > before.leftMoveCount()
                                    && tutorialCursorAtMarker("[4LEFT]")),
                    tutorialStep("Tutorial step: cursor quest 5/13: move to the long line and press C-e or End; the cursor must stop at the very end of the line, after the final ] of [5EOL]",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.lineEndCount() > before.lineEndCount()
                                    && tutorialCursorAtLineEndWithMarker("[5EOL]")),
                    tutorialStep("Tutorial step: cursor quest 6/13: press C-a or Home; the cursor must stop at the start of the long line, on the leading # to the left of [6BOL]",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.lineStartCount() > before.lineStartCount()
                                    && tutorialCursorAtLineStartWithMarker("[6BOL]")),
                    tutorialStep("Tutorial step: cursor quest 7/13: press M-f repeatedly to jump forward by words and stop on the single section sign § immediately after TENGOAL (not inside TENGOAL)",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.wordForwardCount() > before.wordForwardCount()
                                    && tutorialCursorAtMarker("§")),
                    tutorialStep("Tutorial step: cursor quest 8/13: press M-b repeatedly to jump backward by words and stop at the very start of TENGOAL (the letter T)",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.wordBackwardCount() > before.wordBackwardCount()
                                    && tutorialCursorAtWordStart("TENGOAL")),
                    tutorialStep("Tutorial step: cursor quest 9/13: press M-< (Esc then <) to jump to the buffer start, line 1 column 1 (the leading # of line 1)",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.bufferStartCount() > before.bufferStartCount()
                                    && now.lineIndex() == 0 && now.charOffset() == 0),
                    tutorialStep("Tutorial step: cursor quest 10/13: press M-> (Esc then >) to jump to the buffer end, after the final character of the last line",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.bufferEndCount() > before.bufferEndCount()
                                    && tutorialCursorAtBufferEnd()),
                    tutorialStep("Tutorial step: cursor quest 11/13: press M-< again to return to the buffer start (line 1 column 1) before the page jump",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.bufferStartCount() > before.bufferStartCount()
                                    && now.lineIndex() == 0 && now.charOffset() == 0),
                    tutorialStep("Tutorial step: cursor quest 12/13: press C-v or PageDown to jump to the lower page, then use C-n/C-p to stop on the LEFTMOST character of [11PAGEDOWN] (the [ character itself)",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.pageDownCount() > before.pageDownCount()
                                    && tutorialCursorAtMarker("[11PAGEDOWN]")),
                    tutorialStep("Tutorial step: cursor quest 13/13: press M-v or PageUp to jump back to the upper page, then use C-n/C-p to stop on the LEFTMOST character of [12PAGEUP] (the [ character itself)",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.pageUpCount() > before.pageUpCount()
                                    && tutorialCursorAtMarker("[12PAGEUP]")));
            case TutorialRepository.LESSON_BASICS_WINDOWS -> List.of(
                    tutorialStep("Tutorial step: press C-x 2 to split the current window",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.windowCount() > before.windowCount()),
                    tutorialStep("Tutorial step: press C-x o to switch to the other window",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.selectedWindow() != before.selectedWindow()),
                    tutorialInfoStep("Tutorial tour: the focused window's mode line is lit up. When you switch windows with C-x o, the lit mode line follows the focus. Press Enter to continue.",
                            TutorialSpotlight.MODE_LINE),
                    tutorialStep("Tutorial step: press C-x 1 to keep only the current window",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.windowCount() < before.windowCount()),
                    tutorialStep("Tutorial step: press C-x C-f, complete with Tab, and open 01-run.mcfunction",
                            TutorialSpotlight.NONE,
                            (before, now) -> fileName(now.file()).equals("01-run.mcfunction")
                                    && !fileName(before.file()).equals("01-run.mcfunction")));
            case TutorialRepository.LESSON_RUN, TutorialRepository.LESSON_EXECUTE -> List.of(
                    tutorialStep("Tutorial step: press C-c C-r to run the example",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.runCount() > before.runCount()),
                    tutorialStep("Tutorial step: press C-x o to view *RedTrace Output*",
                            TutorialSpotlight.NONE,
                            (before, now) -> isOutputBuffer(now.bufferName())
                                    && !isOutputBuffer(before.bufferName())),
                    tutorialStep("Tutorial step: press C-x o again to return to the file",
                            TutorialSpotlight.NONE,
                            (before, now) -> !isOutputBuffer(now.bufferName())
                                    && isOutputBuffer(before.bufferName())));
            case TutorialRepository.LESSON_FUNCTIONS -> List.of(
                    tutorialStep("Tutorial step: press C-c C-r to run the entry function",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.runCount() > before.runCount()),
                    tutorialStep("Tutorial step: press C-x o to view *RedTrace Output*",
                            TutorialSpotlight.NONE,
                            (before, now) -> isOutputBuffer(now.bufferName())
                                    && !isOutputBuffer(before.bufferName())),
                    tutorialStep("Tutorial step: press C-x o again to return to the entry function",
                            TutorialSpotlight.NONE,
                            (before, now) -> !isOutputBuffer(now.bufferName())
                                    && isOutputBuffer(before.bufferName())),
                    tutorialStep("Tutorial step: hover preview. Move the cursor onto the function name rt_tutorial:greet_macro in the function line and wait about 300 ms. A read-only preview of that function appears below the cursor; this step advances by itself when the preview is shown.",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.hoverPreviewVisible()),
                    tutorialStep("Tutorial step: move to the function rt_tutorial:greet_macro line and press C-c g to open it",
                            TutorialSpotlight.NONE,
                            (before, now) -> fileName(now.file()).equals("greet_macro.mcfunction")
                                    && !fileName(before.file()).equals("greet_macro.mcfunction")));
            case TutorialRepository.LESSON_DEBUG -> List.of(
                    tutorialStep("Tutorial step: move to the first say line (the line directly above the execute ... run function line) and press C-x space to set a breakpoint; a red dot appears in the gutter. Press C-x space again any time to remove it",
                            TutorialSpotlight.NONE,
                            (before, now) -> !before.breakpointAtCursor() && now.breakpointAtCursor()),
                    tutorialStep("Tutorial step: press C-c C-d to enter debug mode",
                            TutorialSpotlight.NONE,
                            (before, now) -> !before.debugMode() && now.debugMode()),
                    tutorialStep("Tutorial step: press C-c C-r to start debugging and pause at the breakpoint",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.debugStopCount() > before.debugStopCount()),
                    tutorialStep("Tutorial step: at the pause, look below the paused line. The pale-blue block is the inline summary of the command just executed, and below it is the tree starting with Game context. Press Enter to expand the Game context node (press Enter again if it is currently expanded).",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.debugTreeExpanded().contains(DebugStorageTree.ROOT_PATH)),
                    tutorialStep("Tutorial step: press C-n or Down to move the white tree selection from Game context to Storage",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.debugTreeSelectedPath().equals(DebugStorageTree.STORAGE_PATH)),
                    tutorialStep("Tutorial step: press Enter to expand Storage and reveal the stored data",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.debugTreeExpanded().contains(DebugStorageTree.STORAGE_PATH)),
                    tutorialStep("Tutorial step: press C-n or Down to select the storage entry rt_demo:demo",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.debugTreeSelectedPath()
                                    .startsWith(DebugStorageTree.STORAGE_PATH + "/")),
                    tutorialStep("Tutorial step: press Enter to expand rt_demo:demo and read its count value",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.debugTreeExpanded()
                                    .contains(DebugStorageTree.STORAGE_PATH + "/rt_demo:demo")),
                    tutorialStep("Tutorial step: now press C-c s to execute the next line. It is an execute command that calls a function, so RedTrace shows an execute preview tree under the paused line and asks i Into / s Over in the echo area. C-c s is step over (run the next line without entering called functions); C-c i is step into (enter the called function).",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.debugCallStepPromptActive()),
                    tutorialStep("Tutorial step: read the execute tree, then press i (plain i, no Ctrl) to step into rt_tutorial:debug_step and pause inside it. Pressing s here would step over the whole function. If you press s by mistake, press C-c C-q to exit debug mode, press C-c C-t and reopen this lesson, then retry.",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.debugStopCount() > before.debugStopCount()
                                    && fileName(now.file()).equals("debug_step.mcfunction")),
                    tutorialStep("Tutorial step: you are paused inside debug_step.mcfunction. Step over (C-c s) executes the next line of this function and pauses; when no lines remain it returns to the caller. Press C-c s to step over one line.",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.debugStopCount() > before.debugStopCount()),
                    tutorialStep("Tutorial step: press C-c n to continue to the end",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.debugFinishCount() > before.debugFinishCount()),
                    tutorialStep("Tutorial step: press C-c C-q to leave debug mode",
                            TutorialSpotlight.NONE,
                            (before, now) -> before.debugMode() && !now.debugMode()));
            case TutorialRepository.LESSON_SERVER -> List.of(
                    tutorialInfoOrActionStep("Tutorial info: manual server. To try it now, press M-x and enter mts -s to start the manual Minecraft server; when the server reaches RUNNING this step advances automatically. mts -rs cleans runtime files first; you can append -Xms<size> and -Xmx<size>. If the server or EULA is missing, RedTrace asks; Settings -> Minecraft server configures IP, port, Java, proxy, EULA, client directory and the server download. If you do not want to start it now, press Enter to skip ahead.",
                            TutorialSpotlight.ECHO_AREA,
                            (before, now) -> now.manualServerRunning()),
                    tutorialStep("Tutorial step: press M-x, type mts and press Enter. RedTrace prints the mts usage in the echo area; this only shows help and does not start a server.",
                            TutorialSpotlight.ECHO_AREA,
                            (before, now) -> now.serverUsageCount() > before.serverUsageCount()),
                    tutorialInfoStep("Tutorial info: join client. While the server is running and is owned by a manual server or an active debug session, use M-x mts -j \"PlayerName\" to launch a separate Minecraft 26.3 client with that offline name and auto-join. The name must be 3-16 letters, digits or underscores. The client is op'd on join and is stopped when it leaves.",
                            TutorialSpotlight.ECHO_AREA),
                    tutorialInfoStep("Tutorial info: server commands. M-x mts -c \"say hi\" sends a console command; -u refreshes all entities and scoreboards; -ue refreshes entities; -us refreshes scoreboards. M-x mts alone shows usage.",
                            TutorialSpotlight.ECHO_AREA),
                    tutorialInfoStep("Tutorial info: game context. C-c C-l loads a game-context JSON file and C-c C-w saves the current context (or the paused debug state). While paused in the debugger, the Game context tree shows Storage, Scoreboard, Game Rules, Entities, Teams, Dimensions and Referenced Blocks; use C-n/C-p and Enter to navigate and expand.",
                            TutorialSpotlight.NONE),
                    tutorialInfoStep("Tutorial info: server status. The right-end mark in every mode line shows server state: gray stopped, yellow starting, green running. The Settings -> Minecraft server menu also controls the server download, EULA, Java path, proxy and client directory.",
                            TutorialSpotlight.MODE_LINE));
            case TutorialRepository.LESSON_EDITOR_TOOLS -> List.of(
                    tutorialInfoStep("Tutorial info: mark and region. Press C-SPC to set a mark, move the cursor to select a region, then M-w copies, C-w cuts and C-y yanks. C-x h marks the whole buffer; C-g cancels the mark.",
                            TutorialSpotlight.NONE),
                    tutorialStep("Tutorial step: press C-SPC (Ctrl+Space) to set a mark at the cursor",
                            TutorialSpotlight.NONE,
                            (before, now) -> !before.markActive() && now.markActive()),
                    tutorialStep("Tutorial step: press C-f or Right several times to move the cursor and select a region",
                            TutorialSpotlight.NONE,
                            (before, now) -> !before.regionNonEmpty() && now.regionNonEmpty()),
                    tutorialStep("Tutorial step: press M-w (Alt+w) to copy the selected region; the echo area reports how many characters were copied",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.copyCount() > before.copyCount()),
                    tutorialStep("Tutorial step: press C-g to cancel the mark",
                            TutorialSpotlight.NONE,
                            (before, now) -> before.markActive() && !now.markActive()),
                    tutorialStep("Tutorial step: press C-x h to select the whole buffer",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.markWholeCount() > before.markWholeCount()),
                    tutorialStep("Tutorial step: press C-w to cut the whole selection; the buffer becomes empty and the text is stored in the kill ring",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.killCount() > before.killCount()),
                    tutorialStep("Tutorial step: press C-y to yank the text back; the original file content is restored",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.yankCount() > before.yankCount()),
                    tutorialStep("Tutorial step: press C-c s to save the restored buffer before leaving this lesson",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.saveCount() > before.saveCount()),
                    tutorialInfoStep("Tutorial info: Dired. C-x C-f opens a file or directory (Tab completes paths); in a directory, Enter opens the selected file or enters a subdirectory and ^ goes to the parent directory. The directory list is read-only.",
                            TutorialSpotlight.NONE),
                    tutorialInfoStep("Tutorial info: diagnostics and links. Press C-c ! (or wait about 300 ms on an error line) to show the diagnostic card; Esc closes it. Function names, function tags, predicates and block/entity-type/item tags are links: C-c g opens the link and hovering shows a read-only preview.",
                            TutorialSpotlight.NONE),
                    tutorialInfoStep("Tutorial info: M-x and navigation. M-x runs a named command with Tab completion and C-p/C-n history; M-g g jumps to a line; C-l recenters the view; C-x + balances windows; C-x ^/- resizes height and C-x }/{ resizes width.",
                            TutorialSpotlight.ECHO_AREA));
            case TutorialRepository.LESSON_COMMANDS -> List.of(
                    tutorialInfoStep("Tutorial info: data and NBT. data get/merge/modify/remove work on storage, entity and block targets. SNBT supports compounds, lists, arrays, strings, numbers with b/s/l/f/d suffixes and escapes. NBT paths support multi-select, negative indices and set/merge/append/prepend/insert/compute/remove operations.",
                            TutorialSpotlight.NONE),
                    tutorialInfoStep("Tutorial info: scoreboard and world commands. scoreboard objectives/players (set/add/remove/operation/enable), team, effect, tag, summon, tp/teleport, kill, gamerule and random are supported. scoreboard conditions and execute store read and write command results.",
                            TutorialSpotlight.NONE),
                    tutorialInfoStep("Tutorial info: output. say, tellraw and title produce chat and title output. tellraw supports text/translate/score/nbt/selector/keybind components and colors/styles; title supports title/subtitle/actionbar/times/clear/reset; output lines carry timestamps and syntax colors.",
                            TutorialSpotlight.NONE),
                    tutorialInfoStep("Tutorial info: execute, function and return. execute supports if/unless conditions (data, predicate, function, entity, block, score, items), as/at/positioned/in, store result/success, run and final conditions. Functions support tags, macro arguments, return <int>, return fail, return run <command> and execute store around returns.",
                            TutorialSpotlight.NONE),
                    tutorialStep("Tutorial step: press C-c C-r to run the practice file and see data, scoreboard and execute store results",
                            TutorialSpotlight.NONE,
                            (before, now) -> now.runCount() > before.runCount()),
                    tutorialStep("Tutorial step: press C-x o to view *RedTrace Output* and read the data get / scoreboard get / execute store result lines",
                            TutorialSpotlight.NONE,
                            (before, now) -> isOutputBuffer(now.bufferName())
                                    && !isOutputBuffer(before.bufferName())),
                    tutorialStep("Tutorial step: press C-x o again to return to the practice file",
                            TutorialSpotlight.NONE,
                            (before, now) -> !isOutputBuffer(now.bufferName())
                                    && isOutputBuffer(before.bufferName())));
            default -> List.of();
        };
    }

    private static final class TutorialFlow {
        private final String lessonId;
        private final List<TutorialStep> steps;
        private int index;
        private TutorialFacts before;

        private TutorialFlow(String lessonId, List<TutorialStep> steps) {
            this.lessonId = lessonId;
            this.steps = steps;
        }
    }

    enum TutorialSpotlight {
        NONE, FILE_WINDOW, TUTORIAL_PANEL, MODE_LINE, ECHO_AREA, OUTPUT_WINDOW
    }

    private record TutorialStep(String instructionKey,
                                BiPredicate<TutorialFacts, TutorialFacts> completed,
                                TutorialSpotlight spotlight, boolean waitForEnter) {
    }

    private record TutorialFacts(int windowCount, EditorWindow selectedWindow, Path file,
                                 String bufferName, int lineIndex, int charOffset, int commentLineCount,
                                 long saveCount, long runCount, long downMoveCount,
                                 long upMoveCount, long rightMoveCount, long leftMoveCount,
                                 long wordForwardCount, long wordBackwardCount,
                                 long pageDownCount, long pageUpCount,
                                 long lineStartCount, long lineEndCount,
                                 long bufferStartCount, long bufferEndCount,
                                 long debugStopCount,
                                 long debugFinishCount, boolean debugMode, boolean debugActive,
                                 boolean paused, boolean breakpointAtCursor,
                                 boolean hoverPreviewVisible, boolean markActive, boolean regionNonEmpty,
                                 long copyCount, long killCount, long yankCount, long markWholeCount,
                Set<String> debugTreeExpanded, String debugTreeSelectedPath,
                                 boolean debugCallStepPromptActive, long serverUsageCount,
                                 boolean manualServerRunning) {
    }

    private void showStartMenu(String screenId) {
        showStartMenu(screenId, null);
    }

    private void showStartMenu(String screenId, String selectedActionId) {
        selected.buffer = StartMenus.create(screenId);
        int selectedIndex = 0;
        if (selectedActionId != null) {
            for (int i = 0; i < selected.buffer.menu().items().size(); i++) {
                if (selected.buffer.menu().items().get(i).id().equals(selectedActionId)) {
                    selectedIndex = i;
                    break;
                }
            }
            selected.buffer.menu().select(selectedIndex);
        }
        selected.lineIndex = selectedIndex;
        selected.charOffset = 0;
        selected.topLine = 0;
        selected.leftColumn = 0;
        selected.goalColumn = -1;
        clearMark();
        message = "";
    }

    private void beginServerSettingMinibuffer(String actionId) {
        Path applicationDir = EditorLocalization.applicationDirectory();
        if (applicationDir == null) {
            message = EditorLocalization.t("Configuration directory is unavailable");
            return;
        }
        MinecraftServerSettings settings = MinecraftServerSettings.load(applicationDir);
        switch (actionId) {
            case "server-ip" -> beginMinibuffer(EditorLocalization.t("Server IP: "),
                    MinibufferAction.SERVER_IP, settings.ip());
            case "server-port" -> beginMinibuffer(EditorLocalization.t("Server port (1-65535): "),
                    MinibufferAction.SERVER_PORT, Integer.toString(settings.port()));
            case "server-java" -> beginMinibuffer(
                    EditorLocalization.t("Java 25 executable path (empty = auto-detect): "),
                    MinibufferAction.SERVER_JAVA, settings.javaPath());
            case "server-proxy" -> beginMinibuffer(
                    EditorLocalization.t("Download proxy (http://host:port or socks5://host:port, empty = direct): "),
                    MinibufferAction.SERVER_PROXY, settings.proxy());
            case "server-client-dir" -> beginMinibuffer(
                    EditorLocalization.t("Minecraft client directory (empty = default beside the JAR): "),
                    MinibufferAction.SERVER_CLIENT_DIR, settings.clientDirectory());
            default -> {
            }
        }
    }

    private void beginServerEulaMinibuffer() {
        beginMinibuffer(EditorLocalization.t("Accept Minecraft EULA? Type yes or no (EULA: %s): ",
                MinecraftServerInstaller.EULA_URL), MinibufferAction.SERVER_EULA, "");
    }

    private boolean saveServerSettings(MinecraftServerSettings settings, String selectedActionId) {
        Path applicationDir = EditorLocalization.applicationDirectory();
        if (applicationDir == null) {
            message = EditorLocalization.t("Configuration directory is unavailable");
            return false;
        }
        try {
            settings.save(applicationDir);
            showStartMenu(StartMenus.SERVER, selectedActionId);
            message = EditorLocalization.t("Minecraft server settings saved");
            return true;
        } catch (IOException exception) {
            message = EditorLocalization.t("Failed to save Minecraft server settings: %s", detailOf(exception));
            return false;
        }
    }

    private void applyServerIp(String input) {
        String value = input.strip();
        if (value.isEmpty() || value.length() > 253
                || value.chars().anyMatch(Character::isWhitespace)) {
            message = EditorLocalization.t("Invalid server IP or host name");
            return;
        }
        saveServerSettings(MinecraftServerSettings.load(EditorLocalization.applicationDirectory())
                .withIp(value), "server-ip");
    }

    private void applyServerPort(String input) {
        int port;
        try {
            port = Integer.parseInt(input.strip());
        } catch (NumberFormatException exception) {
            message = EditorLocalization.t("Invalid port: use 1..65535");
            return;
        }
        if (port < 1 || port > 65535) {
            message = EditorLocalization.t("Invalid port: use 1..65535");
            return;
        }
        saveServerSettings(MinecraftServerSettings.load(EditorLocalization.applicationDirectory())
                .withPort(port), "server-port");
    }

    private void applyServerJava(String input) {
        saveServerSettings(MinecraftServerSettings.load(EditorLocalization.applicationDirectory())
                .withJavaPath(input.strip()), "server-java");
    }

    private void applyServerProxy(String input) {
        ProxyConfig proxy;
        try {
            proxy = ProxyConfig.parse(input);
        } catch (IllegalArgumentException exception) {
            message = EditorLocalization.t("Invalid proxy: %s", exception.getMessage());
            return;
        }
        saveServerSettings(MinecraftServerSettings.load(EditorLocalization.applicationDirectory())
                .withProxy(proxy.display()), "server-proxy");
    }

    private void applyServerClientDirectory(String input) {
        Path applicationDir = EditorLocalization.applicationDirectory();
        if (applicationDir == null) {
            message = EditorLocalization.t("Configuration directory is unavailable");
            return;
        }
        String value = input.strip();
        if (value.length() >= 2
                && ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("'") && value.endsWith("'")))) {
            value = value.substring(1, value.length() - 1).strip();
        }
        if (!value.isEmpty()) {
            try {
                Path candidate = Path.of(value);
                if (!candidate.isAbsolute()) candidate = applicationDir.resolve(candidate);
                candidate = candidate.normalize();
                if (Files.exists(candidate) && !Files.isDirectory(candidate)) {
                    message = EditorLocalization.t("Invalid client directory: %s", value);
                    return;
                }
            } catch (InvalidPathException exception) {
                message = EditorLocalization.t("Invalid client directory: %s", value);
                return;
            }
        }
        saveServerSettings(MinecraftServerSettings.load(applicationDir)
                .withClientDirectory(value), "server-client-dir");
    }

    private void confirmServerEula(String input) {
        String value = input.strip().toLowerCase(java.util.Locale.ROOT);
        boolean accepted;
        if (value.equals("yes") || value.equals("y") || value.equals("是") || value.equals("同意")) {
            accepted = true;
        } else if (value.equals("no") || value.equals("n") || value.equals("否") || value.equals("不同意")) {
            accepted = false;
        } else {
            message = EditorLocalization.t("Please type yes or no");
            return;
        }
        Path applicationDir = EditorLocalization.applicationDirectory();
        if (applicationDir == null) {
            message = EditorLocalization.t("Configuration directory is unavailable");
            return;
        }
        try {
            MinecraftServerInstaller.writeEula(applicationDir, accepted);
            MinecraftServerSettings settings = MinecraftServerSettings.load(applicationDir).withEula(accepted);
            settings.save(applicationDir);
            showStartMenu(StartMenus.SERVER, "server-eula");
            message = accepted
                    ? EditorLocalization.t("Minecraft EULA accepted; eula.txt written with eula=true")
                    : EditorLocalization.t("Minecraft EULA declined; eula.txt set to false");
        } catch (IOException exception) {
            message = EditorLocalization.t("Failed to save Minecraft EULA setting: %s", detailOf(exception));
        }
    }

    /**
     * 服务端启动前的按需准备：若真实服务端未安装或未同意 EULA，则挂起当前操作，
     * 直接询问 EULA；同意后缺文件时自动下载，完成后由 tickServerDownload 继续原操作。
     * 测试注入的服务端替身保持原有启动语义，不走此文件系统预检。
     */
    private boolean ensureMinecraftServerReadyToStart(Runnable continueAction) {
        if (minecraftServerLifecycleInjected) {
            return true;
        }
        Path applicationDir = EditorLocalization.applicationDirectory();
        if (applicationDir == null) {
            return true;
        }
        boolean installed = MinecraftServerInstaller.isInstalled(applicationDir);
        MinecraftServerSettings settings = MinecraftServerSettings.load(applicationDir);
        if (installed && settings.eulaAccepted()) {
            if (!MinecraftServerFiles.eulaAccepted(applicationDir)) {
                try {
                    MinecraftServerInstaller.writeEula(applicationDir, true);
                } catch (IOException exception) {
                    message = EditorLocalization.t(
                            "Failed to save Minecraft EULA setting: %s", detailOf(exception));
                    return false;
                }
            }
            return true;
        }
        pendingServerStartAction = continueAction;
        if (serverDownloadTask != null && serverDownloadTask.active()) {
            message = EditorLocalization.t(
                    "Minecraft server download is already in progress; the requested operation will continue when it finishes");
            return false;
        }
        if (!settings.eulaAccepted()) {
            String prompt = installed
                    ? EditorLocalization.t(
                    "Minecraft server requires accepting the Minecraft EULA. Accept it? Type yes or no (EULA: %s): ",
                    MinecraftServerInstaller.EULA_URL)
                    : EditorLocalization.t(
                    "Minecraft server is not installed. Accept the Minecraft EULA to download and install it? Type yes or no (EULA: %s): ",
                    MinecraftServerInstaller.EULA_URL);
            beginMinibuffer(prompt, MinibufferAction.SERVER_START_EULA, "");
            return false;
        }
        startServerDownload();
        if (serverDownloadTask == null || !serverDownloadTask.active()) {
            pendingServerStartAction = null;
        }
        return false;
    }

    private void confirmServerStartEula(String input) {
        String value = input.strip().toLowerCase(java.util.Locale.ROOT);
        boolean accepted;
        if (value.equals("yes") || value.equals("y") || value.equals("是") || value.equals("同意")) {
            accepted = true;
        } else if (value.equals("no") || value.equals("n") || value.equals("否") || value.equals("不同意")) {
            accepted = false;
        } else {
            pendingServerStartAction = null;
            message = EditorLocalization.t("Please type yes or no");
            return;
        }
        Path applicationDir = EditorLocalization.applicationDirectory();
        if (applicationDir == null) {
            pendingServerStartAction = null;
            message = EditorLocalization.t("Configuration directory is unavailable");
            return;
        }
        Runnable resume = pendingServerStartAction;
        try {
            MinecraftServerInstaller.writeEula(applicationDir, accepted);
            MinecraftServerSettings.load(applicationDir).withEula(accepted).save(applicationDir);
        } catch (IOException exception) {
            pendingServerStartAction = null;
            message = EditorLocalization.t(
                    "Failed to save Minecraft EULA setting: %s", detailOf(exception));
            return;
        }
        if (!accepted) {
            pendingServerStartAction = null;
            message = EditorLocalization.t(
                    "Minecraft EULA declined; the requested operation was cancelled");
            return;
        }
        if (MinecraftServerInstaller.isInstalled(applicationDir)) {
            pendingServerStartAction = null;
            if (resume != null) {
                resume.run();
            } else {
                message = EditorLocalization.t(
                        "Minecraft EULA accepted; eula.txt written with eula=true");
            }
            return;
        }
        pendingServerStartAction = resume;
        startServerDownload();
        if (serverDownloadTask == null || !serverDownloadTask.active()) {
            pendingServerStartAction = null;
        }
    }

    private void startServerDownload() {
        Path applicationDir = EditorLocalization.applicationDirectory();
        if (applicationDir == null) {
            message = EditorLocalization.t("Configuration directory is unavailable");
            return;
        }
        MinecraftServerSettings settings = MinecraftServerSettings.load(applicationDir);
        if (!settings.eulaAccepted()) {
            message = EditorLocalization.t("Accept the Minecraft EULA in server settings before downloading");
            return;
        }
        if (serverDownloadTask != null && serverDownloadTask.active()) {
            message = EditorLocalization.t("Minecraft server download is already in progress");
            return;
        }
        ProxyConfig proxy;
        try {
            proxy = ProxyConfig.parse(settings.proxy());
        } catch (IllegalArgumentException exception) {
            message = EditorLocalization.t("Invalid proxy: %s", exception.getMessage());
            return;
        }
        serverDownloadTask = serverDownloadFactory.apply(applicationDir, proxy);
        lastServerDownloadMessage = "";
        message = EditorLocalization.t("Resolving Minecraft 26.3 server metadata...");
        serverDownloadTask.start();
    }

    /** 由终端循环周期调用：把后台下载状态同步到 echo area；完成后刷新服务器菜单。 */
    public void tickServerDownload() {
        MinecraftServerDownloadTask task = serverDownloadTask;
        if (task == null) return;
        MinecraftServerDownloadTask.State state = task.state();
        if (state == MinecraftServerDownloadTask.State.FAILED) {
            pendingServerStartAction = null;
        }
        String status = switch (state) {
            case RESOLVING -> EditorLocalization.t("Resolving Minecraft 26.3 server metadata...");
            case DOWNLOADING -> {
                long receivedMb = Math.round(task.received() / 1048576.0);
                long totalMb = Math.round(task.total() / 1048576.0);
                if (task.total() > 0) {
                    int percent = (int) Math.min(100, task.received() * 100 / task.total());
                    yield EditorLocalization.t("Downloading Minecraft 26.3 server... %d%% (%d / %d MB)",
                            percent, receivedMb, totalMb);
                }
                yield EditorLocalization.t("Downloading Minecraft 26.3 server... %d MB", receivedMb);
            }
            case DONE -> EditorLocalization.t("Minecraft 26.3 server downloaded and verified (SHA-1: %s)",
                    task.sha1());
            case FAILED -> EditorLocalization.t("Minecraft 26.3 server download failed: %s", task.error());
        };
        Runnable resume = null;
        if (state == MinecraftServerDownloadTask.State.DONE && pendingServerStartAction != null) {
            resume = pendingServerStartAction;
            pendingServerStartAction = null;
        }
        if (!status.equals(lastServerDownloadMessage)) {
            lastServerDownloadMessage = status;
            if (state == MinecraftServerDownloadTask.State.DONE && resume == null
                    && selected.buffer.isMenu() && StartMenus.SERVER.equals(selected.buffer.menu().id())) {
                showStartMenu(StartMenus.SERVER, "server-download");
            }
            message = status;
        }
        if (resume != null) {
            resume.run();
        }
    }

    private MinecraftServerLifecycle minecraftServerLifecycle() {
        if (serverLifecycle == null) {
            serverLifecycle = new MinecraftServerProcess(
                    minecraftServerNotices::add, DEBUG_SERVER_READY_COMMAND);
        }
        return serverLifecycle;
    }

    /** 测试替身入口：在首次启动调试前替换 Minecraft 服务器生命周期实现。 */
    void setMinecraftServerLifecycle(MinecraftServerLifecycle lifecycle) {
        this.serverLifecycle = Objects.requireNonNull(lifecycle, "lifecycle");
        this.minecraftServerLifecycleInjected = true;
    }

    /** 测试替身入口：替换服务端下载任务的创建方式，不访问网络。 */
    void setServerDownloadFactory(BiFunction<Path, ProxyConfig, MinecraftServerDownloadTask> factory) {
        this.serverDownloadFactory = Objects.requireNonNull(factory, "factory");
    }

    /** 服务端输出线程只记录玩家加入/离开事件；刷新和关闭在 UI 线程或模拟线程的安全点执行。 */
    private void onMinecraftServerOutputLine(String line) {
        MinecraftPlayerEvent event = parseMinecraftPlayerEvent(line);
        if (event == null) {
            return;
        }
        if (event.kind() == MinecraftPlayerEventKind.JOIN) {
            minecraftPlayerJoinUpdatePending.set(true);
        }
        minecraftPlayerEvents.add(event);
    }

    static boolean isMinecraftPlayerJoinLine(String line) {
        MinecraftPlayerEvent event = parseMinecraftPlayerEvent(line);
        return event != null && event.kind() == MinecraftPlayerEventKind.JOIN;
    }

    static boolean isMinecraftPlayerLeaveLine(String line) {
        MinecraftPlayerEvent event = parseMinecraftPlayerEvent(line);
        return event != null && event.kind() == MinecraftPlayerEventKind.LEAVE;
    }

    private static MinecraftPlayerEvent parseMinecraftPlayerEvent(String line) {
        if (line == null) {
            return null;
        }
        String text = line.strip();
        if (text.startsWith("[")) {
            int close = text.indexOf(']');
            if (close > 0 && close + 1 < text.length() && text.charAt(close + 1) == ' ') {
                String prefix = text.substring(1, close);
                if (prefix.indexOf(':') > 0 && prefix.indexOf(' ') < 0) {
                    text = text.substring(close + 1).strip();
                }
            }
        }
        int marker = text.lastIndexOf("]: ");
        if (marker >= 0) {
            text = text.substring(marker + 3).strip();
        }
        if (text.startsWith("System chat:")) {
            text = text.substring("System chat:".length()).stripLeading();
        }
        String suffix = " joined the game";
        if (text.endsWith(suffix)) {
            String name = text.substring(0, text.length() - suffix.length()).strip();
            return isValidMinecraftPlayerEventName(name)
                    ? new MinecraftPlayerEvent(MinecraftPlayerEventKind.JOIN, name)
                    : null;
        }
        suffix = " left the game";
        if (text.endsWith(suffix)) {
            String name = text.substring(0, text.length() - suffix.length()).strip();
            return isValidMinecraftPlayerEventName(name)
                    ? new MinecraftPlayerEvent(MinecraftPlayerEventKind.LEAVE, name)
                    : null;
        }
        int lostConnection = text.indexOf(" lost connection:");
        if (lostConnection > 0) {
            String name = text.substring(0, lostConnection).strip();
            return isValidMinecraftPlayerEventName(name)
                    ? new MinecraftPlayerEvent(MinecraftPlayerEventKind.LEAVE, name)
                    : null;
        }
        return null;
    }

    private static boolean isValidMinecraftPlayerEventName(String name) {
        if (name.isEmpty() || name.startsWith("[") || name.startsWith("<") || name.endsWith(">")) {
            return false;
        }
        if (name.contains("] ") || name.contains(": ")) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            if (Character.isWhitespace(name.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private void startMinecraftServerForDebug(DebugSession debugSession) throws IOException {
        startMinecraftServer(debugPackRoot,
                output -> startDebugSessionAfterServerReady(debugSession, output));
    }

    /**
     * mts -s/-rs：手动启动服务端。手动服务端不计入当前调试/模拟的生命周期，
     * 结束时不会自动关闭或清空运行生成的数据。
     */
    private void startManualMinecraftServer(MinecraftServerStartOptions options) {
        if (debugSessionActive() || serverSimulationPhase != ServerSimulationPhase.IDLE) {
            message = EditorLocalization.t(
                    "Stop the active debug or simulation run before starting a manual Minecraft server");
            return;
        }
        if (!ensureMinecraftServerReadyToStart(() -> startManualMinecraftServer(options))) {
            return;
        }
        if (serverDownloadTask != null && serverDownloadTask.active()) {
            message = EditorLocalization.t("Minecraft server download is still in progress");
            return;
        }
        MinecraftServerLifecycle lifecycle = minecraftServerLifecycle();
        MinecraftServerStatus status = lifecycle.status();
        if (status == MinecraftServerStatus.STARTING) {
            message = EditorLocalization.t("Minecraft server is still starting");
            return;
        }
        if (status == MinecraftServerStatus.RUNNING) {
            message = EditorLocalization.t("Minecraft server is already running");
            return;
        }
        Path applicationDir = EditorLocalization.applicationDirectory();
        try {
            clearMinecraftPlayerEvents();
            // 手动服务端同样在首次就绪时冻结；之后即使复用它的模拟结束也保持冻结。
            lifecycle.setReadyCommands(List.of(DEBUG_SERVER_READY_COMMAND));
            lifecycle.setReadyOutputListener(ignored -> { });
            lifecycle.setOutputListener(this::onMinecraftServerOutputLine);
            Path manualDataPack = selected.buffer.path()
                    .map(FunctionSimulator::inferPackRoot)
                    .filter(MinecraftServerFiles::isDataPack)
                    .orElse(null);
            lifecycle.setDataPackRoot(manualDataPack);
            MinecraftServerSettings settings = MinecraftServerSettings.load(applicationDir);
            activeMinecraftServerSettings = settings;
            synchronized (minecraftServerStateLock) {
                minecraftServerOwner = MinecraftServerOwner.MANUAL;
                minecraftServerUseGeneration++;
            }
            message = EditorLocalization.t("Starting manual Minecraft server...");
            lifecycle.start(applicationDir, settings, options);
            if (lifecycle.status() == MinecraftServerStatus.RUNNING) {
                message = EditorLocalization.t("Manual Minecraft server started");
            }
        } catch (IOException | RuntimeException exception) {
            synchronized (minecraftServerStateLock) {
                if (lifecycle.status() == MinecraftServerStatus.STOPPED) {
                    minecraftServerOwner = MinecraftServerOwner.NONE;
                    minecraftServerUseGeneration++;
                }
            }
            message = EditorLocalization.t("Minecraft server failed to start: %s",
                    localizedServerDetail(exception));
        }
    }

    /** 启动服务端并按顺序执行就绪命令；就绪输出交给调用方更新实体/开始模拟。 */
    private void startMinecraftServer(Path dataPackRoot,
            java.util.function.Consumer<MinecraftServerCommandOutput> readyListener) throws IOException {
        if (serverDownloadTask != null && serverDownloadTask.active()) {
            throw new IOException(EditorLocalization.t("Minecraft server download is still in progress"));
        }
        Path applicationDir = EditorLocalization.applicationDirectory();
        MinecraftServerLifecycle lifecycle = minecraftServerLifecycle();
        try {
            clearMinecraftPlayerEvents();
            lifecycle.setDataPackRoot(dataPackRoot);
            if (canReuseManualMinecraftServer(lifecycle)) {
                prepareManualMinecraftServerForUse(lifecycle, readyListener);
                return;
            }
            synchronized (minecraftServerStateLock) {
                minecraftServerOwner = MinecraftServerOwner.AUTOMATIC;
                minecraftServerUseGeneration++;
            }
            lifecycle.setReadyCommands(debugServerReadyCommands());
            lifecycle.setReadyOutputListener(readyListener);
            lifecycle.setOutputListener(this::onMinecraftServerOutputLine);
            MinecraftServerSettings settings = MinecraftServerSettings.load(applicationDir);
            activeMinecraftServerSettings = settings;
            lifecycle.start(applicationDir, settings, MinecraftServerStartOptions.defaults());
        } catch (IOException | RuntimeException exception) {
            throw new IOException(localizedServerDetail(exception), exception);
        }
    }

    private boolean canReuseManualMinecraftServer(MinecraftServerLifecycle lifecycle) {
        synchronized (minecraftServerStateLock) {
            return minecraftServerOwner == MinecraftServerOwner.MANUAL
                    && (lifecycle.status() == MinecraftServerStatus.STARTING
                    || lifecycle.status() == MinecraftServerStatus.RUNNING);
        }
    }

    /**
     * 复用手动服务端时不再启动新进程；等服务端就绪后在后台执行与自动启动相同的
     * 冻结、游戏规则同步和实体查询，再把结果交给本次调试或普通模拟。
     */
    private void prepareManualMinecraftServerForUse(
            MinecraftServerLifecycle lifecycle,
            java.util.function.Consumer<MinecraftServerCommandOutput> readyListener) throws IOException {
        long generation;
        synchronized (minecraftServerStateLock) {
            generation = ++minecraftServerUseGeneration;
        }
        List<String> commands = debugServerReadyCommands();
        try {
            minecraftServerCommandExecutor().submit(() -> {
                try {
                    while (manualServerUseIsCurrent(lifecycle, generation)
                            && lifecycle.status() == MinecraftServerStatus.STARTING) {
                        Thread.sleep(50);
                    }
                    if (!manualServerUseIsCurrent(lifecycle, generation)
                            || lifecycle.status() != MinecraftServerStatus.RUNNING) {
                        return;
                    }
                    MinecraftServerCommandOutput output;
                    try {
                        output = lifecycle.executeWithChat(commands,
                                MINECRAFT_SERVER_USE_COMMANDS_TIMEOUT_MILLIS);
                    } catch (IOException | RuntimeException exception) {
                        boolean current;
                        synchronized (minecraftServerStateLock) {
                            current = manualServerUseIsCurrentLocked(lifecycle, generation);
                        }
                        if (!current || lifecycle.status() != MinecraftServerStatus.RUNNING) {
                            return;
                        }
                        // 与自动启动的就绪命令一致：命令异常仍以空输出进入模拟，由后续命令报告问题。
                        try {
                            readyListener.accept(new MinecraftServerCommandOutput(
                                    "", List.of(), true));
                        } catch (RuntimeException ignored) {
                        }
                        return;
                    }
                    boolean current;
                    synchronized (minecraftServerStateLock) {
                        current = manualServerUseIsCurrentLocked(lifecycle, generation);
                    }
                    if (!current) {
                        return;
                    }
                    try {
                        readyListener.accept(output);
                    } catch (RuntimeException ignored) {
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            });
        } catch (RuntimeException exception) {
            throw new IOException(localizedServerDetail(exception), exception);
        }
    }

    private boolean manualServerUseIsCurrent(MinecraftServerLifecycle lifecycle, long generation) {
        synchronized (minecraftServerStateLock) {
            return manualServerUseIsCurrentLocked(lifecycle, generation);
        }
    }

    private boolean manualServerUseIsCurrentLocked(MinecraftServerLifecycle lifecycle, long generation) {
        return minecraftServerOwner == MinecraftServerOwner.MANUAL
                && serverLifecycle == lifecycle
                && minecraftServerUseGeneration == generation;
    }

    /** 服务器就绪后先冻结、同步当前规则，再查询服务端全部实体的 NBT。 */
    private List<String> debugServerReadyCommands() {
        List<String> commands = new ArrayList<>();
        commands.add(DEBUG_SERVER_READY_COMMAND);
        for (GameRules.Definition definition : GameRules.definitions()) {
            GameRuleValue value = gameContext.gameRule(definition.name());
            if (value != null) {
                commands.add("gamerule " + definition.name() + " " + value);
            }
        }
        // data get 不返回实体 id；先查询玩家 UUID，给随后的完整实体数据补回 player 类型。
        commands.add(MINECRAFT_PLAYER_ENTITY_QUERY_COMMAND);
        commands.add(MINECRAFT_ENTITY_QUERY_COMMAND);
        return List.copyOf(commands);
    }

    /**
     * 服务端就绪命令完成后的回调：先把查询到的全部实体 NBT 写入上下文，再启动调试会话。
     * 此时调试会话尚未开始执行，避免本地命令与服务端实体快照发生竞态。
     */
    private void startDebugSessionAfterServerReady(DebugSession session, MinecraftServerCommandOutput output) {
        if (session.getState() != DebugState.NEW) {
            return;
        }
        updateGameContextEntitiesFromServer(output);
        if (session.getState() != DebugState.NEW) {
            return;
        }
        try {
            session.start();
        } catch (IllegalStateException ignored) {
            // 用户可能在实体快照回调期间退出调试并终止了会话。
        }
    }

    private int updateGameContextEntitiesFromServer(MinecraftServerCommandOutput output) {
        List<NbtCompound> entities = parseGameContextEntities(output);
        gameContext.entities(entities);
        return entities.size();
    }

    /**
     * 把 `data get entity` 与玩家 UUID 查询结果解析为上下文实体列表，并补回玩家类型；
     * 返回的 NBT 中已有的 {@code id} 原样保留。
     */
    private static List<NbtCompound> parseGameContextEntities(MinecraftServerCommandOutput output) {
        List<NbtCompound> entities = new ArrayList<>();
        Set<UUID> playerUuids = new HashSet<>();
        if (output != null) {
            for (String line : output.lines()) {
                int marker = line.indexOf(ENTITY_DATA_MARKER);
                if (marker < 0) {
                    continue;
                }
                String snbt = line.substring(marker + ENTITY_DATA_MARKER.length()).strip();
                try {
                    NbtTag parsed = SnbtParser.parse(snbt);
                    if (parsed instanceof NbtCompound entity) {
                        entities.add(entity);
                    } else if (parsed instanceof NbtArray array) {
                        UUID playerUuid = uuidFromUuidArray(array);
                        if (playerUuid != null) {
                            playerUuids.add(playerUuid);
                        }
                    }
                } catch (RuntimeException ignored) {
                    // 单条 NBT 无法解析时跳过，其余实体仍可填入上下文。
                }
            }
        }
        // 服务端 /data get entity 会省略 id；用玩家 UUID 查询的结果补回类型，不能把未知类型
        // 实体一概当作玩家，否则 @a/@p/@r 会错误匹配动物或其他实体。
        if (!playerUuids.isEmpty()) {
            for (NbtCompound entity : entities) {
                if (entity.get("id") != null) {
                    continue;
                }
                UUID entityUuid = uuidOfEntity(entity);
                if (entityUuid != null && playerUuids.contains(entityUuid)) {
                    entity.put("id", new NbtString("minecraft:player"));
                }
            }
        }
        return entities;
    }

    private static UUID uuidOfEntity(NbtCompound entity) {
        return entity.get("UUID") instanceof NbtArray array ? uuidFromUuidArray(array) : null;
    }

    private static UUID uuidFromUuidArray(NbtArray array) {
        if (array.size() != 4) {
            return null;
        }
        NbtTag first = array.get(0);
        NbtTag second = array.get(1);
        NbtTag third = array.get(2);
        NbtTag fourth = array.get(3);
        if (!(first instanceof NbtScalar a) || !(second instanceof NbtScalar b)
                || !(third instanceof NbtScalar c) || !(fourth instanceof NbtScalar d)) {
            return null;
        }
        long most = (a.asLong() << 32) | (b.asLong() & 0xffffffffL);
        long least = (c.asLong() << 32) | (d.asLong() & 0xffffffffL);
        return new UUID(most, least);
    }

    private static boolean hasEntityDataWithoutId(MinecraftServerCommandOutput output) {
        if (output == null) {
            return false;
        }
        for (String line : output.lines()) {
            int marker = line.indexOf(ENTITY_DATA_MARKER);
            if (marker < 0) {
                continue;
            }
            try {
                NbtTag parsed = SnbtParser.parse(
                        line.substring(marker + ENTITY_DATA_MARKER.length()).strip());
                if (parsed instanceof NbtCompound entity && entity.get("id") == null) {
                    return true;
                }
            } catch (RuntimeException ignored) {
                // 无法解析的单行不影响其余实体；继续检查后面的行。
            }
        }
        return false;
    }

    /** 调试模拟成功执行 scoreboard/gamerule 后同步到真实服务端；服务端未就绪时 send 会等待。 */
    private void mirrorDebugServerCommand(String command) throws IOException {
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        if (lifecycle == null) {
            throw new IOException("Minecraft server is not running");
        }
        lifecycle.send(command);
    }

    /** 调试命令的同步服务端通道：普通命令 fire-and-forget，需要回读结果的命令可等待并取得文本反馈。 */
    private ServerCommandMirror debugServerCommandMirror() {
        return new ServerCommandMirror() {
            @Override
            public void mirror(String command) throws IOException {
                mirrorDebugServerCommand(command);
            }

            @Override
            public Optional<List<String>> execute(String command) throws IOException {
                MinecraftServerLifecycle lifecycle = serverLifecycle;
                if (lifecycle == null) {
                    throw new IOException("Minecraft server is not running");
                }
                return Optional.of(lifecycle.execute(command).lines());
            }

            @Override
            public void syncBeforeCommand(MinecraftContext context) throws IOException {
                syncDebugContextBeforeCommand(context);
            }

            @Override
            public void syncBeforeCommand(MinecraftContext context, ScoreboardSyncPlan plan)
                    throws IOException {
                syncDebugContextBeforeCommand(context, plan);
            }

            @Override
            public void syncAtCommandBoundary(MinecraftContext context) throws IOException {
                syncPlayerJoinUpdateOnSimulationThread(context);
            }

            @Override
            public Optional<ReferencedBlock> loadBlockEntity(String dimension, int x, int y, int z)
                    throws IOException {
                return fetchReferencedBlockEntity(dimension, x, y, z);
            }

            @Override
            public Optional<Boolean> testBlockPredicate(String dimension, int x, int y, int z,
                                                        BlockPredicate predicate) throws IOException {
                return probeReferencedBlockPredicate(dimension, x, y, z, predicate);
            }
        };
    }

    /**
     * 调试运行或普通服务端模拟运行期间，玩家加入事件不能在 UI 线程写上下文；
     * 改在模拟线程执行下一条命令前完成一次全量刷新。
     */
    private void syncPlayerJoinUpdateOnSimulationThread(MinecraftContext context) throws IOException {
        if (!minecraftPlayerJoinUpdatePending.compareAndSet(true, false)) {
            return;
        }
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        if (lifecycle == null || lifecycle.status() != MinecraftServerStatus.RUNNING) {
            return;
        }
        ServerScoreboardSnapshot snapshot = fetchServerFullSnapshot(lifecycle,
                context.scoreboard().objectiveNames());
        applyServerScoreboardSnapshot(context, snapshot);
    }

    /** 通过 /data get block 读取引用方块的方块实体 NBT；无法确认时返回空 Optional。 */
    private Optional<ReferencedBlock> fetchReferencedBlockEntity(String dimension, int x, int y, int z)
            throws IOException {
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        if (lifecycle == null || lifecycle.status() != MinecraftServerStatus.RUNNING) {
            return Optional.empty();
        }
        MinecraftServerCommandOutput output = lifecycle.execute(
                blockDimensionCommand(dimension, "data get block " + x + " " + y + " " + z));
        if (output.timedOut()) {
            return Optional.empty();
        }
        for (String line : output.lines()) {
            int brace = line.indexOf('{');
            if (brace < 0) {
                continue;
            }
            try {
                NbtTag parsed = SnbtParser.parse(line.substring(brace).strip());
                if (parsed instanceof NbtCompound nbt) {
                    return Optional.of(new ReferencedBlock(dimension, x, y, z, null, null,
                            Map.of(), ReferencedBlock.BlockEntityState.PRESENT, nbt));
                }
            } catch (RuntimeException ignored) {
                // 非方块实体反馈或其他无关文本，继续检查后续行。
            }
        }
        if (!output.lines().isEmpty()) {
            return Optional.of(new ReferencedBlock(dimension, x, y, z, null, null,
                    Map.of(), ReferencedBlock.BlockEntityState.ABSENT, null));
        }
        return Optional.empty();
    }

    /**
     * 在服务端探测 if block 的方块谓词。使用临时记分项保存 0/1 结果，避免依赖命令返回值；
     * 所有设置命令用 send 排队，只有最后读取分数的命令需要等待文本反馈。
     */
    private Optional<Boolean> probeReferencedBlockPredicate(String dimension, int x, int y, int z,
                                                             BlockPredicate predicate) throws IOException {
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        if (lifecycle == null || lifecycle.status() != MinecraftServerStatus.RUNNING) {
            return Optional.empty();
        }
        synchronized (referencedBlockProbeLock) {
            try {
                lifecycle.send("scoreboard objectives add " + BLOCK_PROBE_OBJECTIVE + " dummy");
                lifecycle.send("scoreboard players set " + BLOCK_PROBE_HOLDER + " "
                        + BLOCK_PROBE_OBJECTIVE + " 0");
                String normalizedDimension = ReferencedBlock.normalizeDimension(dimension);
                String prefix = ReferencedBlock.DEFAULT_DIMENSION.equals(normalizedDimension)
                        ? "execute " : "execute in " + normalizedDimension + " ";
                lifecycle.send(prefix + "if block " + x + " " + y + " " + z + " "
                        + predicate.cacheKey() + " run scoreboard players set "
                        + BLOCK_PROBE_HOLDER + " " + BLOCK_PROBE_OBJECTIVE + " 1");
                MinecraftServerCommandOutput output = lifecycle.execute(
                        "scoreboard players get " + BLOCK_PROBE_HOLDER + " " + BLOCK_PROBE_OBJECTIVE);
                Integer score = scoreFromServerFeedback(output.lines(), BLOCK_PROBE_OBJECTIVE);
                return score == null ? Optional.empty() : Optional.of(score != 0);
            } finally {
                try {
                    lifecycle.send("scoreboard objectives remove " + BLOCK_PROBE_OBJECTIVE);
                } catch (IOException | RuntimeException ignored) {
                    // 清理探测用临时记分项失败不应覆盖已经得到的谓词结果。
                }
            }
        }
    }

    private static String blockDimensionCommand(String dimension, String command) {
        String normalizedDimension = ReferencedBlock.normalizeDimension(dimension);
        return ReferencedBlock.DEFAULT_DIMENSION.equals(normalizedDimension)
                ? command
                : "execute in " + normalizedDimension + " run " + command;
    }

    /**
     * 仅在命令需要读取计分板时由模拟器调用：把真实服务端的实体列表和非 dummy 计分项
     * 分数同步进调试上下文。没有非 dummy 计分项时完全不查询服务端。
     */
    private void syncDebugContextBeforeCommand(MinecraftContext context) throws IOException {
        List<String> trackedObjectives = trackedScoreObjectives(context.scoreboard());
        if (trackedObjectives.isEmpty()) {
            return;
        }
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        if (lifecycle == null) {
            throw new IOException(EditorLocalization.t("Minecraft server is not running"));
        }
        applyServerScoreboardSnapshot(context,
                fetchServerScoreboardSnapshot(lifecycle, trackedObjectives));
    }

    /**
     * 按当前命令的读取计划同步分数：显式持有者只查询该持有者的目标记分项；
     * 只有选择器/星号需要全持有者时才刷新服务端实体列表，且仍然只查询命令涉及的记分项。
     */
    private void syncDebugContextBeforeCommand(MinecraftContext context, ScoreboardSyncPlan plan)
            throws IOException {
        if (plan == null || plan.isEmpty()) {
            return;
        }
        if (plan.allObjectives()) {
            syncDebugContextBeforeCommand(context);
            return;
        }
        Scoreboard board = context.scoreboard();
        Map<String, Set<String>> requestedByHolder = new LinkedHashMap<>();
        for (ScoreboardSyncPlan.Target target : plan.targets()) {
            if (!isTrackedScoreObjective(board, target.objective())) {
                continue;
            }
            requestedByHolder.computeIfAbsent(target.holder(), ignored -> new LinkedHashSet<>())
                    .add(target.objective());
        }
        Set<String> allHolderObjectives = new LinkedHashSet<>();
        for (String objective : plan.allHolderObjectives()) {
            if (isTrackedScoreObjective(board, objective)) {
                allHolderObjectives.add(objective);
            }
        }
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        if (lifecycle == null) {
            throw new IOException(EditorLocalization.t("Minecraft server is not running"));
        }
        if (!allHolderObjectives.isEmpty()) {
            List<NbtCompound> entities = fetchServerEntities(lifecycle);
            context.entities(entities);
            for (NbtCompound entity : entities) {
                UUID uuid = uuidOfEntity(entity);
                if (uuid != null) {
                    requestedByHolder.computeIfAbsent(uuid.toString(), ignored -> new LinkedHashSet<>())
                            .addAll(allHolderObjectives);
                }
            }
        }
        requestedByHolder.values().removeIf(Set::isEmpty);
        if (requestedByHolder.isEmpty()) {
            return;
        }
        List<String> holders = new ArrayList<>(requestedByHolder.keySet());
        Set<String> unionObjectives = new LinkedHashSet<>();
        for (Set<String> objectives : requestedByHolder.values()) {
            unionObjectives.addAll(objectives);
        }
        List<String> commands = new ArrayList<>(holders.size());
        for (String holder : holders) {
            commands.add("scoreboard players list " + holder);
        }
        long timeout = Math.max(MinecraftServerCommandConsole.DEFAULT_COMMAND_TIMEOUT_MILLIS,
                5_000L + holders.size() * 10L);
        MinecraftServerCommandOutput output = lifecycle.executeWithChat(commands, timeout);
        requireServerSyncCompleted(output);
        Map<String, Map<String, Integer>> scores = new LinkedHashMap<>();
        Set<String> clearKeys = new HashSet<>();
        parseScoreboardListFeedback(output.lines(), holders, List.copyOf(unionObjectives),
                scores, clearKeys);
        for (Map.Entry<String, Set<String>> entry : requestedByHolder.entrySet()) {
            String holder = entry.getKey();
            Map<String, Integer> holderScores = scores.getOrDefault(holder, Map.of());
            for (String objective : entry.getValue()) {
                if (!board.hasObjective(objective)) {
                    continue;
                }
                Integer score = holderScores.get(objective);
                if (score != null) {
                    board.set(holder, objective, score);
                } else if (clearKeys.contains(holder + "\u0000" + objective)) {
                    board.reset(holder, objective);
                }
            }
        }
    }

    private static boolean isTrackedScoreObjective(Scoreboard board, String objective) {
        return board.hasObjective(objective) && !"dummy".equals(board.criteria(objective));
    }

    private static List<String> trackedScoreObjectives(Scoreboard scoreboard) {
        List<String> trackedObjectives = new ArrayList<>();
        for (String objective : scoreboard.objectiveNames()) {
            if (!"dummy".equals(scoreboard.criteria(objective))) {
                trackedObjectives.add(objective);
            }
        }
        return trackedObjectives;
    }

    /** 读取服务端实体列表；缺少 id 时按 UUID 补回玩家类型。 */
    private List<NbtCompound> fetchServerEntities(MinecraftServerLifecycle lifecycle)
            throws IOException {
        MinecraftServerCommandOutput entitiesOutput =
                lifecycle.execute(MINECRAFT_ENTITY_QUERY_COMMAND);
        requireServerSyncCompleted(entitiesOutput);
        if (hasEntityDataWithoutId(entitiesOutput)) {
            MinecraftServerCommandOutput playersOutput =
                    lifecycle.execute(MINECRAFT_PLAYER_ENTITY_QUERY_COMMAND);
            requireServerSyncCompleted(playersOutput);
            List<String> combinedLines = new ArrayList<>(entitiesOutput.lines());
            combinedLines.addAll(playersOutput.lines());
            entitiesOutput = new MinecraftServerCommandOutput(MINECRAFT_ENTITY_QUERY_COMMAND,
                    combinedLines, false);
        }
        return parseGameContextEntities(entitiesOutput);
    }

    /** 在服务端串行读取实体、玩家类型和分数，不直接修改当前游戏上下文，便于手动刷新在后台执行。 */
    private ServerScoreboardSnapshot fetchServerScoreboardSnapshot(
            MinecraftServerLifecycle lifecycle, List<String> objectives) throws IOException {
        return fetchServerScoreboardSnapshot(lifecycle, objectives, fetchServerEntities(lifecycle));
    }

    private static ServerScoreboardSnapshot fetchServerScoreboardSnapshot(
            MinecraftServerLifecycle lifecycle, List<String> objectives,
            List<NbtCompound> entities) throws IOException {
        if (objectives.isEmpty()) {
            return new ServerScoreboardSnapshot(entities, List.of(), Map.of(), Set.of());
        }
        Set<String> holderSet = new LinkedHashSet<>();
        for (NbtCompound entity : entities) {
            UUID uuid = uuidOfEntity(entity);
            if (uuid != null) {
                holderSet.add(uuid.toString());
            }
        }
        Map<String, Map<String, Integer>> scores = new LinkedHashMap<>();
        Set<String> clearKeys = new HashSet<>();
        if (!holderSet.isEmpty()) {
            List<String> holders = new ArrayList<>(holderSet);
            List<String> commands = new ArrayList<>(holders.size());
            for (String holder : holders) {
                commands.add("scoreboard players list " + holder);
            }
            long timeout = Math.max(MinecraftServerCommandConsole.DEFAULT_COMMAND_TIMEOUT_MILLIS,
                    5_000L + holders.size() * 10L);
            MinecraftServerCommandOutput output = lifecycle.executeWithChat(commands, timeout);
            requireServerSyncCompleted(output);
            parseScoreboardListFeedback(output.lines(), holders, objectives, scores, clearKeys);
        }
        return new ServerScoreboardSnapshot(entities, List.copyOf(objectives), scores, clearKeys);
    }

    /**
     * 解析批量 {@code scoreboard players list <UUID>} 反馈。服务器按请求顺序返回：
     * 有分数时先输出 {@code <holder> has N score(s):} 和若干 {@code [objective]: value} 行，
     * 无分数时输出 {@code <holder> has no scores to show}。已明确返回的持有者中，
     * 未出现在本次请求计分项里的旧分数会被标记清除；无法识别的反馈保留原值。
     */
    private static void parseScoreboardListFeedback(List<String> lines, List<String> holderOrder,
                                                    List<String> objectives,
                                                    Map<String, Map<String, Integer>> scores,
                                                    Set<String> clearKeys) {
        Set<String> objectiveSet = new HashSet<>(objectives);
        Set<String> holders = new HashSet<>(holderOrder);
        Set<String> observed = new HashSet<>();
        int nextHolder = 0;
        String currentHolder = null;
        boolean collectingScores = false;
        for (String rawLine : lines) {
            String line = rawLine.strip();
            int has = line.indexOf(" has ");
            if (has > 0) {
                String headerName = line.substring(0, has);
                String rest = line.substring(has + " has ".length());
                int scoresAt = rest.indexOf(" score(s):");
                boolean scoresHeader = scoresAt > 0
                        && rest.substring(0, scoresAt).chars().allMatch(Character::isDigit);
                boolean noScoresHeader = rest.equals("no scores to show");
                if (scoresHeader || noScoresHeader) {
                    String holder;
                    if (holders.contains(headerName)) {
                        holder = headerName;
                        int index = holderOrder.indexOf(headerName);
                        if (index >= 0) {
                            nextHolder = Math.max(nextHolder, index + 1);
                        }
                    } else if (nextHolder < holderOrder.size()) {
                        // 在线玩家的计分板持有者名是玩家名而不是 UUID，按批量查询顺序映射回原 UUID。
                        holder = holderOrder.get(nextHolder++);
                    } else {
                        currentHolder = null;
                        collectingScores = false;
                        continue;
                    }
                    currentHolder = holder;
                    collectingScores = scoresHeader;
                    observed.add(holder);
                    continue;
                }
                currentHolder = null;
                collectingScores = false;
                continue;
            }
            if (!collectingScores || currentHolder == null) {
                continue;
            }
            int colon = line.indexOf("]: ");
            if (!line.startsWith("[") || colon <= 1) {
                continue;
            }
            String objective = line.substring(1, colon);
            if (!objectiveSet.contains(objective)) {
                continue;
            }
            try {
                int value = Integer.parseInt(line.substring(colon + 3).strip());
                scores.computeIfAbsent(currentHolder, ignored -> new LinkedHashMap<>())
                        .put(objective, value);
            } catch (NumberFormatException ignored) {
                // 无法解析为整数的非标准反馈不覆盖旧值。
            }
        }
        for (String holder : observed) {
            Map<String, Integer> holderScores = scores.getOrDefault(holder, Map.of());
            for (String objective : objectives) {
                if (!holderScores.containsKey(objective)) {
                    clearKeys.add(holder + "\u0000" + objective);
                }
            }
        }
    }

    /**
     * 执行当前全部更新类别（mts -u 与玩家加入自动更新共用）。
     * 目前实体和计分板共用一次服务端快照读取；以后新增类别时在此循环中加入对应分支。
     */
    private ServerScoreboardSnapshot fetchServerFullSnapshot(
            MinecraftServerLifecycle lifecycle, List<String> objectives) throws IOException {
        List<NbtCompound> entities = null;
        ServerScoreboardSnapshot scoreboard = null;
        for (MinecraftServerUpdate update : MinecraftServerUpdate.values()) {
            switch (update) {
                case ENTITIES -> entities = fetchServerEntities(lifecycle);
                case SCOREBOARD -> {
                    if (entities == null) {
                        entities = fetchServerEntities(lifecycle);
                    }
                    scoreboard = fetchServerScoreboardSnapshot(lifecycle, objectives, entities);
                }
            }
        }
        if (scoreboard != null) {
            return scoreboard;
        }
        if (entities == null) {
            entities = fetchServerEntities(lifecycle);
        }
        return new ServerScoreboardSnapshot(entities, List.copyOf(objectives), Map.of(), Set.of());
    }

    private static void requireServerSyncCompleted(MinecraftServerCommandOutput output) throws IOException {
        if (output.timedOut()) {
            throw new IOException(EditorLocalization.t(
                    "Minecraft server timed out while synchronizing game state"));
        }
    }

    private static void applyServerScoreboardSnapshot(MinecraftContext context,
                                                      ServerScoreboardSnapshot snapshot) {
        context.entities(snapshot.entities());
        Scoreboard scoreboard = context.scoreboard();
        for (NbtCompound entity : snapshot.entities()) {
            UUID uuid = uuidOfEntity(entity);
            if (uuid == null) {
                continue;
            }
            String holder = uuid.toString();
            Map<String, Integer> holderScores = snapshot.scores().getOrDefault(holder, Map.of());
            for (String objective : snapshot.objectives()) {
                if (!scoreboard.hasObjective(objective)) {
                    continue;
                }
                Integer score = holderScores.get(objective);
                if (score != null) {
                    scoreboard.set(holder, objective, score);
                } else if (snapshot.clearKeys().contains(holder + "\u0000" + objective)) {
                    // 服务端明确未赋分/不存在时清除旧记录；未知非空反馈保持原值。
                    scoreboard.reset(holder, objective);
                }
            }
        }
    }

    /** 解析 `&lt;holder&gt; has &lt;score&gt; [&lt;objective&gt;]`，目标名必须与查询目标完全一致。 */
    private static Integer scoreFromServerFeedback(List<String> lines, String objective) {
        String suffix = " [" + objective + "]";
        for (String line : lines) {
            if (!line.endsWith(suffix)) {
                continue;
            }
            int has = line.lastIndexOf(" has ", line.length() - suffix.length());
            if (has < 0) {
                continue;
            }
            String value = line.substring(has + " has ".length(), line.length() - suffix.length())
                    .strip();
            try {
                return Integer.valueOf(value);
            } catch (NumberFormatException ignored) {
                // 继续检查其余行，避免把无关输出误当成分数。
            }
        }
        return null;
    }

    /** 在原来的 M-x 输入中解析 mts / minecraft_test_server 的参数，不打开新的提示。 */
    private void executeMinecraftTestServerCommand(String arguments) {
        String options = arguments == null ? "" : arguments.strip();
        if (startsWithMinecraftServerCommandFlag(options, "-rs")) {
            MinecraftServerStartOptions startOptions = parseMinecraftServerStartOptions(
                    options.substring("-rs".length()), true);
            if (startOptions != null) {
                startManualMinecraftServer(startOptions);
                return;
            }
        }
        if (startsWithMinecraftServerCommandFlag(options, "-s")) {
            MinecraftServerStartOptions startOptions = parseMinecraftServerStartOptions(
                    options.substring("-s".length()), false);
            if (startOptions != null) {
                startManualMinecraftServer(startOptions);
                return;
            }
        }
        if (options.equals("-u")) {
            refreshMinecraftServerAll();
            return;
        }
        if (options.equals("-ue")) {
            refreshMinecraftServerEntities();
            return;
        }
        if (options.equals("-us")) {
            refreshMinecraftServerScoreboard();
            return;
        }
        if (options.startsWith("-j")) {
            String playerName = parseMinecraftClientPlayerName(options.substring(2));
            if (playerName != null) {
                launchMinecraftClient(playerName);
                return;
            }
        }
        if (options.startsWith("-c")) {
            String command = parseMinecraftServerCommandArgument(options.substring(2));
            if (command != null) {
                submitMinecraftServerCommand(command);
                return;
            }
        }
        showMinecraftTestServerUsage();
    }

    private static boolean startsWithMinecraftServerCommandFlag(String options, String flag) {
        return options.equals(flag)
                || (options.startsWith(flag) && options.length() > flag.length()
                && Character.isWhitespace(options.charAt(flag.length())));
    }

    /**
     * 解析 -s/-rs 后可选的 Java 内存参数。两个参数都使用 Java 原生写法，顺序不限：
     * -Xms&lt;size&gt;、-Xmx&lt;size&gt;；未提供时沿用 JVM 默认值。
     */
    private static MinecraftServerStartOptions parseMinecraftServerStartOptions(
            String raw, boolean resetGeneratedFiles) {
        String initialMemory = "";
        String maximumMemory = "";
        boolean sawInitialMemory = false;
        boolean sawMaximumMemory = false;
        if (!raw.isBlank()) {
            for (String token : raw.strip().split("\\s+")) {
                if (token.startsWith("-Xms") && token.length() > 4 && !sawInitialMemory) {
                    initialMemory = token.substring("-Xms".length());
                    sawInitialMemory = true;
                } else if (token.startsWith("-Xmx") && token.length() > 4 && !sawMaximumMemory) {
                    maximumMemory = token.substring("-Xmx".length());
                    sawMaximumMemory = true;
                } else {
                    return null;
                }
            }
        }
        try {
            return new MinecraftServerStartOptions(resetGeneratedFiles, initialMemory, maximumMemory);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static boolean isMinecraftTestServerCommand(String name) {
        return "mts".equals(name) || "minecraft_test_server".equals(name);
    }

    private void showMinecraftTestServerUsage() {
        tutorialServerUsageCount++;
        message = EditorLocalization.t(
                "Usage: mts -c \"<command>\" | mts -u (update_all) | mts -ue (update_entity) | mts -us (update_scoreboard) | mts -j \"<player>\" (join_client) | mts -s [-Xms<size> -Xmx<size>] (start_server) | mts -rs [-Xms<size> -Xmx<size>] (reset_start_server)");
    }

    private static String parseMinecraftClientPlayerName(String raw) {
        String playerName = parseMinecraftServerCommandArgument(raw);
        if (playerName == null || !playerName.matches("[A-Za-z0-9_]{3,16}")) {
            return null;
        }
        return playerName;
    }

    private void launchMinecraftClient(String playerName) {
        if (!canUseMinecraftServerCommand()) {
            message = minecraftServerCommandUnavailableMessage();
            return;
        }
        MinecraftServerSettings current = MinecraftServerSettings.load(
                EditorLocalization.applicationDirectory());
        MinecraftServerSettings settings = activeMinecraftServerSettings != null
                ? activeMinecraftServerSettings.withClientDirectory(current.clientDirectory())
                : current;
        long generation = ++clientLaunchGeneration;
        clientLaunchPlayer = playerName;
        clientLaunchProgress = new MinecraftClientProgress(
                MinecraftClientProgress.Stage.PREPARING, 0, 0, 0, 0);
        lastClientProgressMessage = "";
        message = EditorLocalization.t("Preparing Minecraft client %s...", playerName);
        try {
            minecraftClientExecutor().submit(() -> {
                MinecraftClientLauncher clientLauncher = minecraftClientLauncher();
                MinecraftClientLaunch launch = null;
                try {
                    launch = clientLauncher.launch(
                            playerName, settings, EditorLocalization.currentLanguage(),
                            progress -> {
                                if (clientLaunchGeneration == generation) {
                                    clientLaunchProgress = progress;
                                }
                            });
                    if (!registerMinecraftClientLaunch(launch)) {
                        closeLaunchedMinecraftClient(clientLauncher, launch);
                        return;
                    }
                    clientLauncher.verifyStartup(launch);
                    if (!minecraftClientClosed) {
                        minecraftClientOutcomes.add(
                                new MinecraftClientOutcome(playerName, launch, null, generation));
                    }
                } catch (IOException | RuntimeException exception) {
                    if (launch != null) {
                        minecraftClientLaunches.remove(launch);
                        closeLaunchedMinecraftClient(clientLauncher, launch);
                    }
                    if (!minecraftClientClosed) {
                        minecraftClientOutcomes.add(
                                new MinecraftClientOutcome(
                                        playerName, null, detailOf(exception), generation));
                    }
                }
            });
        } catch (RuntimeException exception) {
            if (clientLaunchGeneration == generation) {
                clientLaunchPlayer = null;
                clientLaunchProgress = null;
                lastClientProgressMessage = "";
            }
            message = EditorLocalization.t("Minecraft client launch cannot be started: %s",
                    detailOf(exception));
        }
    }

    private MinecraftClientLauncher minecraftClientLauncher() {
        if (minecraftClientLauncher == null) {
            minecraftClientLauncher = new MinecraftClientProcessLauncher(
                    EditorLocalization.applicationDirectory());
        }
        return minecraftClientLauncher;
    }

    /** 测试替身入口：替换实际安装并启动 Minecraft 客户端的实现。 */
    void setMinecraftClientLauncher(MinecraftClientLauncher launcher) {
        this.minecraftClientLauncher = Objects.requireNonNull(launcher, "launcher");
    }

    private boolean registerMinecraftClientLaunch(MinecraftClientLaunch launch) {
        synchronized (minecraftClientLaunchLock) {
            if (minecraftClientClosed) {
                return false;
            }
            minecraftClientLaunches.add(launch);
            return true;
        }
    }

    private void closeLaunchedMinecraftClient(MinecraftClientLauncher launcher,
                                              MinecraftClientLaunch launch) {
        try {
            launcher.close(launch);
        } catch (RuntimeException ignored) {
            // 关闭失败不能阻止会话停止或继续关闭其他已启动客户端。
        }
    }

    private void closeMinecraftClientsNamed(String playerName) {
        if (minecraftClientLaunches.isEmpty()) {
            return;
        }
        MinecraftClientLauncher launcher = minecraftClientLauncher();
        for (MinecraftClientLaunch launch : minecraftClientLaunches) {
            if (!launch.playerName().equalsIgnoreCase(playerName)) {
                continue;
            }
            if (minecraftClientLaunches.remove(launch)) {
                closeLaunchedMinecraftClient(launcher, launch);
            }
        }
    }

    private void closeAllMinecraftClients() {
        List<MinecraftClientLaunch> launches;
        synchronized (minecraftClientLaunchLock) {
            if (minecraftClientLaunches.isEmpty()) {
                return;
            }
            launches = new ArrayList<>(minecraftClientLaunches);
            minecraftClientLaunches.clear();
        }
        MinecraftClientLauncher launcher = minecraftClientLauncher();
        for (MinecraftClientLaunch launch : launches) {
            closeLaunchedMinecraftClient(launcher, launch);
        }
    }

    private void clearMinecraftPlayerEvents() {
        minecraftPlayerJoinUpdatePending.set(false);
        minecraftPlayerEvents.clear();
        minecraftJoinedPlayers.clear();
        minecraftOperatorGrantedPlayers.clear();
    }

    private void handleMinecraftPlayerEvent(MinecraftPlayerEvent event) {
        String key = minecraftPlayerKey(event.playerName());
        if (event.kind() == MinecraftPlayerEventKind.JOIN) {
            minecraftJoinedPlayers.add(key);
            for (MinecraftClientLaunch launch : minecraftClientLaunches) {
                if (launch.playerName().equalsIgnoreCase(event.playerName())) {
                    grantMinecraftClientOperator(launch);
                }
            }
        } else {
            minecraftJoinedPlayers.remove(key);
            closeMinecraftClientsNamed(event.playerName());
        }
    }

    private void grantMinecraftClientOperatorIfJoined(MinecraftClientLaunch launch) {
        if (minecraftJoinedPlayers.contains(minecraftPlayerKey(launch.playerName()))) {
            grantMinecraftClientOperator(launch);
        }
    }

    private void grantMinecraftClientOperator(MinecraftClientLaunch launch) {
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        if (lifecycle == null || lifecycle.status() != MinecraftServerStatus.RUNNING) {
            return;
        }
        String key = minecraftPlayerKey(launch.playerName());
        if (!minecraftOperatorGrantedPlayers.add(key)) {
            return;
        }
        try {
            minecraftServerCommandExecutor().submit(() -> {
                try {
                    if (lifecycle != serverLifecycle
                            || lifecycle.status() != MinecraftServerStatus.RUNNING) {
                        minecraftOperatorGrantedPlayers.remove(key);
                        return;
                    }
                    lifecycle.send("op " + launch.playerName());
                } catch (IOException | RuntimeException exception) {
                    minecraftOperatorGrantedPlayers.remove(key);
                }
            });
        } catch (RuntimeException exception) {
            minecraftOperatorGrantedPlayers.remove(key);
        }
    }

    private static String minecraftPlayerKey(String playerName) {
        return playerName.toLowerCase(java.util.Locale.ROOT);
    }

    private ExecutorService minecraftClientExecutor() {
        if (minecraftClientExecutor == null) {
            minecraftClientExecutor = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "RedTrace-Minecraft-client");
                thread.setDaemon(true);
                return thread;
            });
        }
        return minecraftClientExecutor;
    }

    /**
     * 解析 -c 后面的双引号参数。\" 表示双引号，\\ 表示反斜杠，其他反斜杠序列原样保留。
     * 引号外只允许出现空白；缺引号、未闭合、空命令或多余尾部参数都返回 null。
     */
    private static String parseMinecraftServerCommandArgument(String raw) {
        String rest = raw.stripLeading();
        if (rest.isEmpty() || rest.charAt(0) != '"') {
            return null;
        }
        StringBuilder command = new StringBuilder();
        boolean closed = false;
        for (int i = 1; i < rest.length(); i++) {
            char current = rest.charAt(i);
            if (current == '"') {
                if (!rest.substring(i + 1).isBlank()) {
                    return null;
                }
                closed = true;
                break;
            }
            if (current == '\\' && i + 1 < rest.length()) {
                char next = rest.charAt(i + 1);
                if (next == '"' || next == '\\') {
                    command.append(next);
                    i++;
                    continue;
                }
            }
            command.append(current);
        }
        if (!closed) {
            return null;
        }
        String commandText = command.toString().strip();
        return commandText.isEmpty() ? null : commandText;
    }

    /** 当前是否有一个已就绪的手动 Minecraft 服务端（用于教程自动推进）。 */
    private boolean manualMinecraftServerRunning() {
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        if (lifecycle == null || lifecycle.status() != MinecraftServerStatus.RUNNING) {
            return false;
        }
        synchronized (minecraftServerStateLock) {
            return minecraftServerOwner == MinecraftServerOwner.MANUAL;
        }
    }

    private boolean canUseMinecraftServerCommand() {
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        if (lifecycle == null || lifecycle.status() != MinecraftServerStatus.RUNNING) {
            return false;
        }
        if (debugMode && debugSessionActive()) {
            return true;
        }
        synchronized (minecraftServerStateLock) {
            return minecraftServerOwner == MinecraftServerOwner.MANUAL;
        }
    }

    private String minecraftServerCommandUnavailableMessage() {
        boolean manualServer;
        synchronized (minecraftServerStateLock) {
            manualServer = minecraftServerOwner == MinecraftServerOwner.MANUAL;
        }
        if (!manualServer) {
            if (!debugMode) {
                return EditorLocalization.t(
                        "Start a debug run or start a manual Minecraft server with mts -s before using Minecraft server commands");
            }
            if (!debugSessionActive()) {
                return EditorLocalization.t("Start a debug run before using Minecraft server commands");
            }
        }
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        if (lifecycle == null || lifecycle.status() == MinecraftServerStatus.STOPPED) {
            return EditorLocalization.t("Minecraft server is not running");
        }
        if (lifecycle.status() == MinecraftServerStatus.STARTING) {
            return EditorLocalization.t("Minecraft server is still starting");
        }
        return EditorLocalization.t("Minecraft server is not ready");
    }

    private void submitMinecraftServerCommand(String input) {
        if (!canUseMinecraftServerCommand()) {
            message = minecraftServerCommandUnavailableMessage();
            return;
        }
        submitMinecraftServerRequest(input.strip(), MinecraftServerRequestKind.COMMAND, List.of());
    }

    private void refreshMinecraftServerEntities() {
        if (!canUseMinecraftServerCommand()) {
            message = minecraftServerCommandUnavailableMessage();
            return;
        }
        message = EditorLocalization.t("Refreshing Minecraft server entities...");
        submitMinecraftServerRequest(MINECRAFT_ENTITY_QUERY_COMMAND,
                MinecraftServerRequestKind.UPDATE_ENTITIES, List.of());
    }

    private void refreshMinecraftServerScoreboard() {
        if (!canUseMinecraftServerCommand()) {
            message = minecraftServerCommandUnavailableMessage();
            return;
        }
        List<String> objectives = gameContext.scoreboard().objectiveNames();
        if (objectives.isEmpty()) {
            message = EditorLocalization.t("No scoreboard objectives to update");
            return;
        }
        message = EditorLocalization.t("Refreshing Minecraft server scoreboard...");
        submitMinecraftServerRequest("", MinecraftServerRequestKind.UPDATE_SCOREBOARD, objectives);
    }

    /** mts -u：一次更新全部服务端数据类别；自动玩家加入更新共用这条路径。 */
    private void refreshMinecraftServerAll() {
        if (!canUseMinecraftServerCommand()) {
            message = minecraftServerCommandUnavailableMessage();
            return;
        }
        requestMinecraftServerFullUpdate(false);
    }

    private void requestMinecraftServerFullUpdate(boolean automatic) {
        message = EditorLocalization.t("Refreshing all Minecraft server state...");
        submitMinecraftServerRequest("", MinecraftServerRequestKind.UPDATE_ALL,
                gameContext.scoreboard().objectiveNames(), automatic);
    }

    private void submitMinecraftServerRequest(String command, MinecraftServerRequestKind kind,
                                              List<String> objectives) {
        submitMinecraftServerRequest(command, kind, objectives, false);
    }

    private void submitMinecraftServerRequest(String command, MinecraftServerRequestKind kind,
                                              List<String> objectives, boolean automatic) {
        MinecraftServerLifecycle lifecycle = Objects.requireNonNull(serverLifecycle, "serverLifecycle");
        try {
            minecraftServerCommandExecutor().submit(() -> {
                if (kind == MinecraftServerRequestKind.UPDATE_ALL) {
                    try {
                        ServerScoreboardSnapshot snapshot =
                                fetchServerFullSnapshot(lifecycle, objectives);
                        minecraftServerCommandResults.add(
                                new MinecraftServerCommandResult("", null, null, kind, snapshot,
                                        automatic));
                    } catch (IOException | RuntimeException exception) {
                        minecraftServerCommandResults.add(
                                new MinecraftServerCommandResult("", null, detailOf(exception),
                                        kind, null, automatic));
                    }
                    return;
                }
                if (kind == MinecraftServerRequestKind.UPDATE_SCOREBOARD) {
                    try {
                        ServerScoreboardSnapshot snapshot =
                                fetchServerScoreboardSnapshot(lifecycle, objectives);
                        minecraftServerCommandResults.add(
                                new MinecraftServerCommandResult("", null, null, kind, snapshot));
                    } catch (IOException | RuntimeException exception) {
                        minecraftServerCommandResults.add(
                                new MinecraftServerCommandResult("", null, detailOf(exception),
                                        kind, null));
                    }
                    return;
                }
                try {
                    MinecraftServerCommandOutput output = lifecycle.execute(command);
                    if (kind == MinecraftServerRequestKind.UPDATE_ENTITIES
                            && hasEntityDataWithoutId(output)) {
                        MinecraftServerCommandOutput playerOutput =
                                lifecycle.execute(MINECRAFT_PLAYER_ENTITY_QUERY_COMMAND);
                        List<String> combinedLines = new ArrayList<>(output.lines());
                        combinedLines.addAll(playerOutput.lines());
                        output = new MinecraftServerCommandOutput(command, combinedLines,
                                output.timedOut() || playerOutput.timedOut());
                    }
                    minecraftServerCommandResults.add(
                            new MinecraftServerCommandResult(command, output, null, kind, null));
                } catch (IOException | RuntimeException exception) {
                    minecraftServerCommandResults.add(
                            new MinecraftServerCommandResult(command, null,
                                    detailOf(exception), kind, null));
                }
            });
        } catch (RuntimeException exception) {
            message = switch (kind) {
                case UPDATE_ENTITIES -> EditorLocalization.t(
                        "Minecraft server entity refresh cannot be started: %s",
                        detailOf(exception));
                case UPDATE_SCOREBOARD -> EditorLocalization.t(
                        "Minecraft server scoreboard refresh cannot be started: %s",
                        detailOf(exception));
                case UPDATE_ALL -> EditorLocalization.t(
                        "Minecraft server full refresh cannot be started: %s",
                        detailOf(exception));
                case COMMAND -> EditorLocalization.t(
                        "Minecraft server command cannot be started: %s",
                        detailOf(exception));
            };
        }
    }

    private ExecutorService minecraftServerCommandExecutor() {
        if (minecraftServerCommandExecutor == null) {
            minecraftServerCommandExecutor = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "RedTrace-Minecraft-server-command");
                thread.setDaemon(true);
                return thread;
            });
        }
        return minecraftServerCommandExecutor;
    }

    private void presentMinecraftClientOutcome(MinecraftClientOutcome outcome) {
        if (outcome.generation() == clientLaunchGeneration) {
            clientLaunchPlayer = null;
            clientLaunchProgress = null;
            lastClientProgressMessage = "";
        } else {
            // 另一个客户端的启动结果到达时，让仍在准备中的客户端进度在下一轮重新显示。
            lastClientProgressMessage = "";
        }
        if (outcome.error() != null) {
            String notice = EditorLocalization.t("Minecraft client launch failed: %s", outcome.error());
            addDebugOutputLine(FormattedText.plain("[错误] " + notice)
                    .withTimestamp(debugClock.current(), SimulationOutputLevel.ERROR));
            refreshDebugReport();
            setMinecraftServerCommandMessage(notice);
            return;
        }
        MinecraftClientLaunch launch = outcome.launch();
        grantMinecraftClientOperatorIfJoined(launch);
        String notice = EditorLocalization.t("Started Minecraft client %s (pid=%d), joining %s",
                launch.playerName(), launch.pid(), launch.address());
        addDebugOutputLine(FormattedText.plain(notice + " | log: " + launch.logFile())
                .withTimestamp(debugClock.current()));
        if (launch.importedOptionsVersion() != null
                && !launch.importedOptionsVersion().isBlank()) {
            addDebugOutputLine(FormattedText.plain(EditorLocalization.t(
                    "Imported Minecraft client options from version %s",
                    launch.importedOptionsVersion())).withTimestamp(debugClock.current()));
        }
        refreshDebugReport();
        setMinecraftServerCommandMessage(notice);
    }

    /** 由终端循环周期调用：客户端首次启动的元数据解析、文件检查与下载进度显示在 echo area。 */
    public void tickMinecraftClientProgress() {
        String player = clientLaunchPlayer;
        MinecraftClientProgress progress = clientLaunchProgress;
        if (player == null || progress == null) {
            return;
        }
        String status = minecraftClientProgressMessage(player, progress);
        if (status.equals(lastClientProgressMessage)) {
            return;
        }
        lastClientProgressMessage = status;
        message = status;
    }

    private static String minecraftClientProgressMessage(String player, MinecraftClientProgress progress) {
        String detail = switch (progress.stage()) {
            case PREPARING -> EditorLocalization.t("resolving metadata...");
            case CHECKING -> EditorLocalization.t("checking client files...");
            case DOWNLOADING -> {
                if (progress.totalBytes() > 0) {
                    int percent = (int) Math.min(100,
                            progress.completedBytes() * 100 / progress.totalBytes());
                    long completedMb = Math.round(progress.completedBytes() / 1048576.0);
                    long totalMb = Math.round(progress.totalBytes() / 1048576.0);
                    if (progress.totalFiles() > 0) {
                        yield EditorLocalization.t(
                                "downloading... %d%% (%d / %d MB, %d / %d files)",
                                percent, completedMb, totalMb,
                                progress.completedFiles(), progress.totalFiles());
                    }
                    yield EditorLocalization.t("downloading... %d%% (%d / %d MB)",
                            percent, completedMb, totalMb);
                }
                if (progress.totalFiles() > 0) {
                    yield EditorLocalization.t("downloading... %d / %d files",
                            progress.completedFiles(), progress.totalFiles());
                }
                yield EditorLocalization.t("downloading...");
            }
            case STARTING -> EditorLocalization.t("starting client...");
        };
        return EditorLocalization.t("Minecraft client %s: %s", player, detail);
    }

    private void presentMinecraftServerCommandResult(MinecraftServerCommandResult result) {
        if (result.kind() == MinecraftServerRequestKind.UPDATE_ENTITIES) {
            presentMinecraftServerEntityRefreshResult(result);
            return;
        }
        if (result.kind() == MinecraftServerRequestKind.UPDATE_SCOREBOARD) {
            presentMinecraftServerScoreboardRefreshResult(result);
            return;
        }
        if (result.kind() == MinecraftServerRequestKind.UPDATE_ALL) {
            presentMinecraftServerFullRefreshResult(result);
            return;
        }
        addDebugOutputLine(FormattedText.plain(
                EditorLocalization.t("Minecraft server command: %s", result.command()))
                .withTimestamp(debugClock.current()));
        if (result.error() != null) {
            addDebugOutputLine(FormattedText.plain("[错误] " + result.error())
                    .withTimestamp(debugClock.current(), SimulationOutputLevel.ERROR));
            refreshDebugReport();
            setMinecraftServerCommandMessage(
                    EditorLocalization.t("Minecraft server command failed: %s", result.error()));
            return;
        }
        MinecraftServerCommandOutput output = result.output();
        List<String> lines = output == null ? List.of() : output.lines();
        if (lines.isEmpty()) {
            String notice = output != null && output.timedOut()
                    ? EditorLocalization.t("Minecraft server command timed out")
                    : EditorLocalization.t("Minecraft server command returned no text feedback");
            addDebugOutputLine(FormattedText.plain(notice)
                    .withTimestamp(debugClock.current(), SimulationOutputLevel.WARNING));
            refreshDebugReport();
            setMinecraftServerCommandMessage(notice);
            return;
        }
        for (String line : lines) {
            addDebugOutputLine(FormattedText.plain(line).withTimestamp(debugClock.current()));
        }
        refreshDebugReport();
        String joined = String.join(" | ", lines);
        String summary = joined.length() <= 240
                ? joined
                : EditorLocalization.t("Minecraft server command returned %d lines; see *RedTrace Output*",
                        lines.size());
        setMinecraftServerCommandMessage(summary);
    }

    private void presentMinecraftServerEntityRefreshResult(MinecraftServerCommandResult result) {
        addDebugOutputLine(FormattedText.plain(
                EditorLocalization.t("Minecraft server command: %s", result.command()))
                .withTimestamp(debugClock.current()));
        if (result.error() != null) {
            addDebugOutputLine(FormattedText.plain("[错误] " + result.error())
                    .withTimestamp(debugClock.current(), SimulationOutputLevel.ERROR));
            refreshDebugReport();
            setMinecraftServerCommandMessage(
                    EditorLocalization.t("Minecraft server entity refresh failed: %s", result.error()));
            return;
        }
        // @e 没有匹配实体时 data get 不输出文本，此时输出为空就代表实体列表为空。
        int refreshed = updateGameContextEntitiesFromServer(result.output());
        if (debugSession != null && debugSession.getState() == DebugState.PAUSED) {
            rebuildDebugStorageTree();
        }
        String notice = EditorLocalization.t(
                "Refreshed %d Minecraft entities (including players)", refreshed);
        addDebugOutputLine(FormattedText.plain(notice).withTimestamp(debugClock.current()));
        refreshDebugReport();
        setMinecraftServerCommandMessage(notice);
    }

    private void presentMinecraftServerScoreboardRefreshResult(MinecraftServerCommandResult result) {
        if (result.error() != null) {
            addDebugOutputLine(FormattedText.plain("[错误] " + result.error())
                    .withTimestamp(debugClock.current(), SimulationOutputLevel.ERROR));
            refreshDebugReport();
            setMinecraftServerCommandMessage(
                    EditorLocalization.t("Minecraft server scoreboard refresh failed: %s",
                            result.error()));
            return;
        }
        ServerScoreboardSnapshot snapshot = result.scoreboard();
        applyServerScoreboardSnapshot(gameContext, snapshot);
        if (debugSession != null && debugSession.getState() == DebugState.PAUSED) {
            rebuildDebugStorageTree();
        }
        String notice = EditorLocalization.t(
                "Refreshed Minecraft server scoreboard: %d entities, %d objectives, %d scores",
                snapshot.entities().size(), snapshot.objectives().size(), snapshot.scoreCount());
        addDebugOutputLine(FormattedText.plain(notice).withTimestamp(debugClock.current()));
        refreshDebugReport();
        setMinecraftServerCommandMessage(notice);
    }

    private void presentMinecraftServerFullRefreshResult(MinecraftServerCommandResult result) {
        if (result.error() != null) {
            addDebugOutputLine(FormattedText.plain("[错误] " + result.error())
                    .withTimestamp(debugClock.current(), SimulationOutputLevel.ERROR));
            refreshDebugReport();
            setMinecraftServerCommandMessage(
                    EditorLocalization.t("Minecraft server full refresh failed: %s",
                            result.error()));
            return;
        }
        ServerScoreboardSnapshot snapshot = result.scoreboard();
        applyServerScoreboardSnapshot(gameContext, snapshot);
        if (debugSession != null && debugSession.getState() == DebugState.PAUSED) {
            rebuildDebugStorageTree();
        }
        String notice = EditorLocalization.t(
                "Refreshed all Minecraft server state: %d entities, %d objectives, %d scores",
                snapshot.entities().size(), snapshot.objectives().size(), snapshot.scoreCount());
        addDebugOutputLine(FormattedText.plain(notice).withTimestamp(debugClock.current()));
        refreshDebugReport();
        setMinecraftServerCommandMessage(notice);
    }

    private void setMinecraftServerCommandMessage(String text) {
        if (mode == InputMode.MINIBUFFER) {
            return;
        }
        message = text;
    }

    /**
     * 结束一次调试/普通模拟的服务器使用：自动启动的服务端仍按原行为停止并清理；
     * 手动服务端保持进程、冻结状态和运行生成的数据。
     *
     * @return 需要追加到 echo area 的错误；成功时返回空串
     */
    private String releaseMinecraftServerAfterSimulation() {
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        MinecraftServerOwner owner;
        synchronized (minecraftServerStateLock) {
            minecraftServerUseGeneration++;
            owner = minecraftServerOwner;
        }
        if (lifecycle == null) {
            return "";
        }
        if (owner == MinecraftServerOwner.AUTOMATIC) {
            String stopError = stopMinecraftServerProcess(lifecycle);
            if (!stopError.isEmpty()) {
                return stopError;
            }
            synchronized (minecraftServerStateLock) {
                if (minecraftServerOwner == MinecraftServerOwner.AUTOMATIC
                        && serverLifecycle == lifecycle) {
                    minecraftServerOwner = MinecraftServerOwner.NONE;
                }
            }
            try {
                lifecycle.cleanupGeneratedFiles();
                return "";
            } catch (IOException | RuntimeException exception) {
                return EditorLocalization.t("Minecraft server file cleanup failed: %s",
                        localizedServerDetail(exception));
            }
        }
        if (owner == MinecraftServerOwner.MANUAL) {
            if (lifecycle.status() == MinecraftServerStatus.STOPPED) {
                closeAllMinecraftClients();
                clearMinecraftPlayerEvents();
            }
            synchronized (minecraftServerStateLock) {
                if (lifecycle.status() == MinecraftServerStatus.STOPPED
                        && minecraftServerOwner == MinecraftServerOwner.MANUAL
                        && serverLifecycle == lifecycle) {
                    minecraftServerOwner = MinecraftServerOwner.NONE;
                }
            }
        }
        return "";
    }

    /** 停止服务端进程但不清理运行文件；用于退出时关闭手动服务端。 */
    private String stopMinecraftServerProcess(MinecraftServerLifecycle lifecycle) {
        try {
            lifecycle.stop();
            closeAllMinecraftClients();
            clearMinecraftPlayerEvents();
            return "";
        } catch (IOException | RuntimeException exception) {
            return EditorLocalization.t("Minecraft server failed to stop: %s",
                    localizedServerDetail(exception));
        }
    }

    /** 应用退出时关闭仍有进程存活的服务端；手动服务端不清理世界等运行生成文件。 */
    private void stopMinecraftServerForExit() {
        closeAllMinecraftClients();
        clearMinecraftPlayerEvents();
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        if (lifecycle == null) {
            return;
        }
        MinecraftServerOwner owner;
        synchronized (minecraftServerStateLock) {
            minecraftServerUseGeneration++;
            owner = minecraftServerOwner;
        }
        if (lifecycle.status() != MinecraftServerStatus.STOPPED
                && stopMinecraftServerProcess(lifecycle).isEmpty()
                && owner == MinecraftServerOwner.AUTOMATIC) {
            try {
                lifecycle.cleanupGeneratedFiles();
            } catch (IOException | RuntimeException ignored) {
                // 退出流程不再向用户报告清理错误。
            }
        }
        if (lifecycle.status() == MinecraftServerStatus.STOPPED) {
            synchronized (minecraftServerStateLock) {
                if (serverLifecycle == lifecycle) {
                    minecraftServerOwner = MinecraftServerOwner.NONE;
                }
            }
        }
    }

    private static String localizedServerDetail(Throwable exception) {
        return EditorLocalization.t(detailOf(exception));
    }

    private static String appendServerError(String base, String serverError) {
        if (serverError == null || serverError.isEmpty()) {
            return base;
        }
        return base == null || base.isEmpty() ? serverError : base + "; " + serverError;
    }

    /** 终端循环周期调用：显示后台 Minecraft 服务器意外退出的信息。 */
    public void tickMinecraftServer() {
        MinecraftServerCommandResult result;
        while ((result = minecraftServerCommandResults.poll()) != null) {
            if (result.automatic() && simulationThreadActive()) {
                if (serverLifecycle != null
                        && serverLifecycle.status() == MinecraftServerStatus.RUNNING) {
                    minecraftPlayerJoinUpdatePending.set(true);
                }
                continue;
            }
            presentMinecraftServerCommandResult(result);
        }
        MinecraftClientOutcome clientOutcome;
        while ((clientOutcome = minecraftClientOutcomes.poll()) != null) {
            presentMinecraftClientOutcome(clientOutcome);
        }
        ServerSimulationOutcome outcome;
        while ((outcome = serverSimulationOutcomes.poll()) != null) {
            presentServerSimulationOutcome(outcome);
        }
        String notice;
        while ((notice = minecraftServerNotices.poll()) != null) {
            message = EditorLocalization.t("Minecraft server stopped unexpectedly: %s", notice);
        }
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        MinecraftPlayerEvent playerEvent;
        while ((playerEvent = minecraftPlayerEvents.poll()) != null) {
            handleMinecraftPlayerEvent(playerEvent);
        }
        if (!minecraftClientLaunches.isEmpty()
                && (lifecycle == null || lifecycle.status() == MinecraftServerStatus.STOPPED)) {
            closeAllMinecraftClients();
        }
        if (minecraftPlayerJoinUpdatePending.get()
                && lifecycle != null && lifecycle.status() == MinecraftServerStatus.RUNNING
                && !simulationThreadActive()
                && (debugSession != null || serverSimulationPhase != ServerSimulationPhase.IDLE)
                && minecraftPlayerJoinUpdatePending.compareAndSet(true, false)) {
            requestMinecraftServerFullUpdate(true);
        }
        if (debugSession != null && debugSession.getState() == DebugState.NEW
                && lifecycle != null && lifecycle.status() == MinecraftServerStatus.STOPPED) {
            terminateActiveDebugSession(false);
        }
        if (serverSimulationPhase == ServerSimulationPhase.STARTING
                && lifecycle != null && lifecycle.status() == MinecraftServerStatus.STOPPED) {
            Path mainFile = serverSimulationMainFile;
            serverSimulationPhase = ServerSimulationPhase.IDLE;
            serverSimulationMainFile = null;
            String cleanupError = releaseMinecraftServerAfterSimulation();
            String reason = appendServerError(EditorLocalization.t(
                    "Minecraft server stopped before the simulation started"), cleanupError);
                runSimulationLocally(mainFile, EditorLocalization.t(
                        "Minecraft server unavailable; simulated locally: %s", reason));
        }
        if (lifecycle != null && lifecycle.status() == MinecraftServerStatus.STOPPED) {
            synchronized (minecraftServerStateLock) {
                if (minecraftServerOwner == MinecraftServerOwner.MANUAL
                        && serverLifecycle == lifecycle) {
                    minecraftServerOwner = MinecraftServerOwner.NONE;
                }
            }
        }
        // 服务端启动/就绪可能由后台进程异步完成，教程需要在没有按键的情况下自动前进。
        tutorialTick();
    }

    private boolean simulationThreadActive() {
        return (debugSession != null && debugSession.getState() == DebugState.RUNNING)
                || serverSimulationPhase == ServerSimulationPhase.RUNNING;
    }

    /** 关闭会话持有的调试会话与 Minecraft 服务器；用于应用退出时的最后清理。 */
    public void close() {
        endTutorialFlow();
        synchronized (minecraftClientLaunchLock) {
            minecraftClientClosed = true;
        }
        clientLaunchGeneration++;
        clientLaunchPlayer = null;
        clientLaunchProgress = null;
        pendingServerStartAction = null;
        serverSimulationPhase = ServerSimulationPhase.IDLE;
        serverSimulationMainFile = null;
        serverSimulationOutcomes.clear();
        terminateActiveDebugSession(false);
        stopMinecraftServerForExit();
        closeAllMinecraftClients();
        clearMinecraftPlayerEvents();
        if (minecraftServerCommandExecutor != null) {
            minecraftServerCommandExecutor.shutdownNow();
            minecraftServerCommandExecutor = null;
        }
        if (minecraftClientExecutor != null) {
            minecraftClientExecutor.shutdownNow();
            minecraftClientExecutor = null;
        }
    }

    private void startScratchBuffer() {
        startMenuHistory.clear();
        selected.buffer = EditorBuffer.scratch();
        selected.lineIndex = 0;
        selected.charOffset = 0;
        selected.topLine = 0;
        selected.leftColumn = 0;
        selected.goalColumn = -1;
        clearMark();
        message = EditorLocalization.t("Scratch buffer");
        ensureCursorVisible();
    }

    private void handleCharacter(int codePoint) {
        if (selected.buffer.isDirectoryListing()) {
            if (codePoint == '^') {
                openParentDirectory();
            } else {
                message = EditorLocalization.t(READ_ONLY_MESSAGE);
            }
            return;
        }
        if (codePoint == '\t' || codePoint >= 32) {
            insertCharacter(codePoint);
        } else {
            message = EditorLocalization.t(READ_ONLY_MESSAGE);
        }
    }

    private void insertCharacter(int codePoint) {
        if (!selected.buffer.isEditable()) {
            message = EditorLocalization.t(READ_ONLY_MESSAGE);
            return;
        }
        if (blockedByDebugSession()) {
            return;
        }
        clearMark();
        String text = new String(Character.toChars(codePoint));
        selected.buffer.insertInLine(selected.lineIndex, selected.charOffset, text);
        selected.charOffset += text.length();
        selected.goalColumn = -1;
        message = "";
        ensureCursorVisible();
    }

    private void insertNewline() {
        if (!selected.buffer.isEditable()) {
            message = EditorLocalization.t(READ_ONLY_MESSAGE);
            return;
        }
        if (blockedByDebugSession()) {
            return;
        }
        clearMark();
        int oldLineNumber = selected.lineIndex + 1;
        selected.buffer.splitLine(selected.lineIndex, selected.charOffset);
        breakpoints.insertLineBreak(selected.buffer.path().orElse(null), oldLineNumber);
        selected.lineIndex++;
        selected.charOffset = 0;
        selected.goalColumn = -1;
        message = "";
        ensureCursorVisible();
    }

    private void backspacePressed() {
        if (!selected.buffer.isEditable()) {
            message = EditorLocalization.t(READ_ONLY_MESSAGE);
            return;
        }
        if (blockedByDebugSession()) {
            return;
        }
        clearMark();
        if (selected.charOffset > 0) {
            String line = currentLine();
            int start = line.offsetByCodePoints(selected.charOffset, -1);
            selected.buffer.replaceLine(selected.lineIndex, line.substring(0, start) + line.substring(selected.charOffset));
            selected.charOffset = start;
        } else if (selected.lineIndex > 0) {
            String previous = selected.buffer.line(selected.lineIndex - 1);
            int mergedOffset = previous.length();
            selected.buffer.replaceLine(selected.lineIndex - 1, previous + currentLine());
            selected.buffer.removeLine(selected.lineIndex);
            breakpoints.removeLine(selected.buffer.path().orElse(null), selected.lineIndex + 1);
            selected.lineIndex--;
            selected.charOffset = mergedOffset;
        } else {
            message = EditorLocalization.t("Beginning of buffer");
            ensureCursorVisible();
            return;
        }
        selected.goalColumn = -1;
        message = "";
        ensureCursorVisible();
    }

    private void deleteForwardChar() {
        if (!selected.buffer.isEditable()) {
            message = EditorLocalization.t(READ_ONLY_MESSAGE);
            return;
        }
        if (blockedByDebugSession()) {
            return;
        }
        clearMark();
        String line = currentLine();
        if (selected.charOffset < line.length()) {
            int end = line.offsetByCodePoints(selected.charOffset, 1);
            selected.buffer.replaceLine(selected.lineIndex, line.substring(0, selected.charOffset) + line.substring(end));
        } else if (selected.lineIndex + 1 < selected.buffer.lineCount()) {
            String nextLine = selected.buffer.line(selected.lineIndex + 1);
            selected.buffer.replaceLine(selected.lineIndex, line + nextLine);
            selected.buffer.removeLine(selected.lineIndex + 1);
            breakpoints.removeLine(selected.buffer.path().orElse(null), selected.lineIndex + 2);
        } else {
            message = EditorLocalization.t("End of buffer");
            ensureCursorVisible();
            return;
        }
        selected.goalColumn = -1;
        message = "";
        ensureCursorVisible();
    }

    /** C-SPC：在当前点设置 mark；之后移动光标即可形成 Emacs region。 */
    private void setMark() {
        markWindow = selected;
        markBuffer = selected.buffer;
        markLineIndex = selected.lineIndex;
        markCharOffset = selected.charOffset;
        message = EditorLocalization.t("Mark set");
    }

    /** C-x h：mark 放在缓冲区开头，光标移到缓冲区末尾。 */
    private void markWholeBuffer() {
        markWindow = selected;
        markBuffer = selected.buffer;
        markLineIndex = 0;
        markCharOffset = 0;
        tutorialMarkWholeCount++;
        int last = Math.max(0, selected.buffer.lineCount() - 1);
        selected.lineIndex = last;
        selected.charOffset = selected.buffer.line(last).length();
        selected.goalColumn = -1;
        message = EditorLocalization.t("Mark set");
        ensureCursorVisible();
    }

    private void clearMark() {
        markWindow = null;
        markBuffer = null;
        markLineIndex = -1;
        markCharOffset = -1;
    }

    boolean markActiveIn(EditorWindow window) {
        return markWindow == window && markBuffer == window.buffer && markLineIndex >= 0;
    }

    Region activeRegion() {
        if (markWindow != selected || markBuffer != selected.buffer
                || markLineIndex < 0 || markCharOffset < 0
                || markLineIndex >= selected.buffer.lineCount()) {
            return null;
        }
        int ml = markLineIndex;
        int mo = Math.min(markCharOffset, selected.buffer.line(ml).length());
        int pl = selected.lineIndex;
        int po = selected.charOffset;
        if (ml < pl || (ml == pl && mo <= po)) {
            return new Region(ml, mo, pl, po);
        }
        return new Region(pl, po, ml, mo);
    }

    private String regionText(Region region) {
        if (region.startLine() == region.endLine()) {
            return selected.buffer.line(region.startLine())
                    .substring(region.startOffset(), region.endOffset());
        }
        StringBuilder text = new StringBuilder();
        text.append(selected.buffer.line(region.startLine()).substring(region.startOffset()));
        for (int line = region.startLine() + 1; line < region.endLine(); line++) {
            text.append('\n').append(selected.buffer.line(line));
        }
        text.append('\n').append(selected.buffer.line(region.endLine()).substring(0, region.endOffset()));
        return text.toString();
    }

    private boolean rememberKilledText(String text) {
        if (text == null || text.isEmpty()) return false;
        killRing.remove(text);
        killRing.addFirst(text);
        if (killRing.size() > 100) killRing.removeLast();
        return SystemClipboard.write(text);
    }

    /** M-w：复制当前 region 到 kill ring，不删除文本，也不修改只读缓冲区。 */
    private void copyRegion() {
        Region region = activeRegion();
        if (region == null) {
            message = EditorLocalization.t("No mark set");
            return;
        }
        String text = regionText(region);
        if (text.isEmpty()) {
            message = EditorLocalization.t("No region selected");
            return;
        }
        boolean systemClipboard = rememberKilledText(text);
        tutorialCopyCount++;
        message = EditorLocalization.t("Region copied: %d characters", text.length())
                + (systemClipboard ? "" : " (" + EditorLocalization.t("System clipboard unavailable") + ")");
    }

    /** C-w：剪切当前 region；只读输出窗口允许复制但拒绝剪切。 */
    private void killRegion() {
        Region region = activeRegion();
        if (region == null) {
            message = EditorLocalization.t("No mark set");
            return;
        }
        String text = regionText(region);
        if (text.isEmpty()) {
            message = EditorLocalization.t("No region selected");
            return;
        }
        if (!selected.buffer.isEditable()) {
            message = EditorLocalization.t(READ_ONLY_MESSAGE);
            return;
        }
        if (blockedByDebugSession()) return;
        boolean systemClipboard = rememberKilledText(text);
        selected.buffer.replaceRange(region.startLine(), region.startOffset(),
                region.endLine(), region.endOffset(), "");
        selected.lineIndex = region.startLine();
        selected.charOffset = region.startOffset();
        selected.goalColumn = -1;
        clearMark();
        ensureCursorVisible();
        tutorialKillCount++;
        message = EditorLocalization.t("Region killed: %d characters", text.length())
                + (systemClipboard ? "" : " (" + EditorLocalization.t("System clipboard unavailable") + ")");
    }

    /** C-y：在光标处粘贴最近复制/剪切的文本，保留换行并支持多行 region。 */
    private void yankClipboard() {
        if (!selected.buffer.isEditable()) {
            message = EditorLocalization.t(READ_ONLY_MESSAGE);
            return;
        }
        if (blockedByDebugSession()) return;
        String text = killRing.isEmpty() ? SystemClipboard.read() : killRing.getFirst();
        if (text == null || text.isEmpty()) {
            message = EditorLocalization.t("Clipboard is empty");
            return;
        }
        int line = selected.lineIndex;
        int offset = selected.charOffset;
        selected.buffer.replaceRange(line, offset, line, offset, text);
        String[] parts = text.split("\n", -1);
        if (parts.length == 1) {
            selected.charOffset += text.length();
        } else {
            selected.lineIndex += parts.length - 1;
            selected.charOffset = parts[parts.length - 1].length();
        }
        selected.goalColumn = -1;
        clearMark();
        ensureCursorVisible();
        tutorialYankCount++;
        message = EditorLocalization.t("Yanked %d characters", text.length());
    }

    private void handlePrefixKey(KeyEvent key) {
        if (key.isCtrl('f')) {
            beginFindFileMinibuffer();
        } else if (key.kind() == KeyEvent.Kind.CHARACTER && key.codePoint() == ' ') {
            mode = InputMode.NORMAL;
            toggleBreakpointAtCurrentLine();
        } else if (key.isCtrl('s')
                || (key.kind() == KeyEvent.Kind.CHARACTER && key.codePoint() == 's')) {
            // Windows Terminal 会在终端层吞掉 Ctrl-S（XOFF）；C-x s 是不经过流控的等价别名。
            mode = InputMode.NORMAL;
            saveCurrentBuffer();
        } else if (key.isCtrl('w')) {
            mode = InputMode.NORMAL;
            beginWriteFilePrompt();
        } else if (key.isCtrl('c')) {
            mode = InputMode.NORMAL;
            requestQuit();
        } else if (key.isCtrl('g') || key.kind() == KeyEvent.Kind.ESCAPE) {
            mode = InputMode.NORMAL;
            message = EditorLocalization.t("Quit");
        } else if (key.kind() == KeyEvent.Kind.CHARACTER) {
            mode = InputMode.NORMAL;
            switch (key.codePoint()) {
                case '2' -> splitWindowBelow();
                case '3' -> splitWindowRight();
                case '0' -> deleteSelectedWindow();
                case '1' -> deleteOtherWindows();
                case 'o' -> otherWindow();
                case '^' -> enlargeWindowHeight();
                case '-' -> shrinkWindowHeight();
                case '}' -> enlargeWindowWidth();
                case '{' -> shrinkWindowWidth();
                case '+' -> balanceWindows();
                case 'h' -> markWholeBuffer();
                default -> message = EditorLocalization.t("C-x %s is undefined", key.describe());
            }
        } else {
            mode = InputMode.NORMAL;
            message = EditorLocalization.t("C-x %s is undefined", key.describe());
        }
    }

    private void handlePrefixCtrlCKey(KeyEvent key) {
        mode = InputMode.NORMAL;
        debugCallStepPromptActive = false;
        debugBranchCallPromptActive = false;
        debugPreviewPreviousWindow = null;
        debugPreviewPreviousLine = -1;
        if (key.isCtrl('d')) {
            enterDebugMode();
        } else if (key.isCtrl('r')) {
            if (debugMode) {
                runDebugSimulationCommand();
            } else {
                runSimulationCommand();
            }
        } else if (key.isCtrl('s') || isPlainCharacter(key, 's')) {
            // Windows 的 cmd/终端经常把 Ctrl-S 当成 XOFF 吞掉；普通模式下 C-c s 直接保存，
            // 调试模式下仍保持原来的 step over 语义。
            if (debugMode) {
                debugStepNextCommand();
            } else {
                saveCurrentBuffer();
            }
        } else if (key.isCtrl('i') || isPlainCharacter(key, 'i') || isPlainCharacter(key, '\t')) {
            debugStepIntoCommand();
        } else if (key.isCtrl('n') || isPlainCharacter(key, 'n')) {
            debugContinueCommand();
        } else if (key.isCtrl('f') || isPlainCharacter(key, 'f')) {
            toggleDebugCursorReleased();
        } else if (key.isCtrl('q')) {
            exitDebugMode();
        } else if (key.isCtrl('t') || isPlainCharacter(key, 't')) {
            openTutorialMenu();
        } else if (key.isCtrl('l') || isPlainCharacter(key, 'l')) {
            beginContextLoad();
        } else if (key.isCtrl('w') || isPlainCharacter(key, 'w')) {
            beginContextSave();
        } else if (isPlainCharacter(key, 'g')) {
            followFunctionLink();
        } else if (isPlainCharacter(key, '!')) {
            showDiagnosticAtPoint();
        } else if (key.isCtrl('g') || key.kind() == KeyEvent.Kind.ESCAPE) {
            message = EditorLocalization.t("Quit");
        } else {
            message = EditorLocalization.t("C-c %s is undefined", key.describe());
        }
    }

    /** M-g 前缀：再按 g（或 M-g）打开 goto-line minibuffer。 */
    private void handlePrefixMetaGKey(KeyEvent key) {
        boolean confirm = (key.kind() == KeyEvent.Kind.CHARACTER && key.codePoint() == 'g')
                || key.isMeta('g');
        mode = InputMode.NORMAL;
        if (confirm) {
            beginGotoLineMinibuffer();
        } else if (key.isCtrl('g') || key.kind() == KeyEvent.Kind.ESCAPE) {
            message = EditorLocalization.t("Quit");
        } else {
            message = EditorLocalization.t("M-g %s is undefined", key.describe());
        }
    }

    private void beginGotoLineMinibuffer() {
        beginMinibuffer(EditorLocalization.t("Goto line: "), MinibufferAction.GOTO_LINE, "");
    }

    private void beginExtendedCommandMinibuffer() {
        beginMinibuffer("M-x ", MinibufferAction.EXTENDED_COMMAND, "");
        extendedCommandHistoryIndex = -1;
        extendedCommandHistoryDraft = "";
    }

    private List<ExtendedCommand> extendedCommands() {
        return List.of(
                new ExtendedCommand("find-file", this::beginFindFileMinibuffer),
                new ExtendedCommand("save-buffer", this::saveCurrentBuffer),
                new ExtendedCommand("write-file", this::beginWriteFilePrompt),
                new ExtendedCommand("save-buffers-kill-terminal", this::requestQuit),
                new ExtendedCommand("save-buffers-kill-emacs", this::requestQuit),
                new ExtendedCommand("execute-extended-command", this::beginExtendedCommandMinibuffer),
                new ExtendedCommand("goto-line", this::beginGotoLineMinibuffer),
                new ExtendedCommand("set-mark-command", this::setMark),
                new ExtendedCommand("kill-region", this::killRegion),
                new ExtendedCommand("kill-ring-save", this::copyRegion),
                new ExtendedCommand("copy-region-as-kill", this::copyRegion),
                new ExtendedCommand("yank", this::yankClipboard),
                new ExtendedCommand("mark-whole-buffer", this::markWholeBuffer),
                new ExtendedCommand("recenter-top-bottom", this::recenter),
                new ExtendedCommand("beginning-of-buffer", this::moveBufferStart),
                new ExtendedCommand("end-of-buffer", this::moveBufferEnd),
                new ExtendedCommand("forward-char", this::moveForwardChar),
                new ExtendedCommand("backward-char", this::moveBackwardChar),
                new ExtendedCommand("next-line", () -> moveVertical(1)),
                new ExtendedCommand("previous-line", () -> moveVertical(-1)),
                new ExtendedCommand("beginning-of-line", this::moveBeginningOfLine),
                new ExtendedCommand("end-of-line", this::moveEndOfLine),
                new ExtendedCommand("forward-word", this::moveWordForward),
                new ExtendedCommand("backward-word", this::moveWordBackward),
                new ExtendedCommand("scroll-up", () -> moveVertical(Math.max(1, selected.viewportRows))),
                new ExtendedCommand("scroll-down", () -> moveVertical(-Math.max(1, selected.viewportRows))),
                new ExtendedCommand("split-window-below", this::splitWindowBelow),
                new ExtendedCommand("split-window-right", this::splitWindowRight),
                new ExtendedCommand("other-window", this::otherWindow),
                new ExtendedCommand("delete-window", this::deleteSelectedWindow),
                new ExtendedCommand("delete-other-windows", this::deleteOtherWindows),
                new ExtendedCommand("balance-windows", this::balanceWindows),
                new ExtendedCommand("enlarge-window", this::enlargeWindowHeight),
                new ExtendedCommand("shrink-window", this::shrinkWindowHeight),
                new ExtendedCommand("enlarge-window-horizontally", this::enlargeWindowWidth),
                new ExtendedCommand("shrink-window-horizontally", this::shrinkWindowWidth),
                new ExtendedCommand("load-game-context", this::beginContextLoad),
                new ExtendedCommand("save-game-context", this::beginContextSave),
                new ExtendedCommand("redtrace-debug-mode", this::enterDebugMode),
                new ExtendedCommand("redtrace-exit-debug-mode", this::exitDebugMode),
                new ExtendedCommand("toggle-debug-mode", () -> {
                    if (debugMode) exitDebugMode();
                    else enterDebugMode();
                }),
                new ExtendedCommand("redtrace-run-current-function", () -> {
                    if (debugMode) runDebugSimulationCommand();
                    else runSimulationCommand();
                }),
                new ExtendedCommand("tutorial", this::openTutorialMenu),
                new ExtendedCommand("wiki", this::openWikiMenu),
                new ExtendedCommand("internal-wiki", this::openWikiMenu),
                new ExtendedCommand("redtrace-step-over", this::debugStepNextCommand),
                new ExtendedCommand("redtrace-step-into", this::debugStepIntoCommand),
                new ExtendedCommand("redtrace-continue", this::debugContinueCommand),
                new ExtendedCommand("redtrace-toggle-breakpoint", this::toggleBreakpointAtCurrentLine),
                new ExtendedCommand("show-diagnostic", this::showDiagnosticAtPoint),
                new ExtendedCommand("mts", this::showMinecraftTestServerUsage),
                new ExtendedCommand("minecraft_test_server", this::showMinecraftTestServerUsage));
    }

    private List<String> extendedCommandNames() {
        return extendedCommands().stream().map(ExtendedCommand::name).sorted().toList();
    }

    private void requestQuit() {
        if (selected.buffer.isModified()) {
            beginMinibuffer(EditorLocalization.t("Modified buffer; really quit? (yes or no) "),
                    MinibufferAction.CONFIRM_QUIT, "");
        } else {
            String serverError = terminateActiveDebugSession(false);
            if (!serverError.isEmpty()) {
                message = serverError;
                return;
            }
            quitRequested = true;
            message = EditorLocalization.t("Quit");
        }
    }

    private void executeExtendedCommand(String input) {
        String invocation = input.strip();
        if (invocation.isEmpty()) {
            if (lastExtendedCommand == null) {
                message = EditorLocalization.t("No command specified");
                return;
            }
            invocation = lastExtendedCommand;
        }
        String commandName = invocation;
        String arguments = "";
        int separator = firstWhitespace(invocation);
        if (separator > 0) {
            String candidate = invocation.substring(0, separator);
            if (isMinecraftTestServerCommand(candidate)) {
                commandName = candidate;
                arguments = invocation.substring(separator + 1).strip();
            }
        }
        String lookupName = commandName;
        ExtendedCommand command = extendedCommands().stream()
                .filter(candidate -> candidate.name().equals(lookupName))
                .findFirst().orElse(null);
        if (command == null) {
            message = EditorLocalization.t("Undefined command: %s", invocation);
            return;
        }
        lastExtendedCommand = invocation;
        rememberExtendedCommandHistory(invocation);
        if (isMinecraftTestServerCommand(commandName)) {
            executeMinecraftTestServerCommand(arguments);
        } else {
            command.action().run();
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

    private void rememberExtendedCommandHistory(String name) {
        extendedCommandHistory.remove(name);
        extendedCommandHistory.addFirst(name);
        if (extendedCommandHistory.size() > 100) extendedCommandHistory.removeLast();
        extendedCommandHistoryIndex = -1;
        extendedCommandHistoryDraft = "";
    }

    private void navigateExtendedCommandHistory(int direction) {
        if (extendedCommandHistory.isEmpty()) return;
        if (extendedCommandHistoryIndex == -1) {
            if (direction > 0) return;
            extendedCommandHistoryDraft = minibuffer.toString();
        }
        int step = -direction;
        int candidate = (extendedCommandHistoryIndex == -1 ? -1 : extendedCommandHistoryIndex) + step;
        if (candidate < -1 || candidate >= extendedCommandHistory.size()) return;
        extendedCommandHistoryIndex = candidate;
        String text = candidate == -1 ? extendedCommandHistoryDraft : extendedCommandHistory.get(candidate);
        minibuffer.setLength(0);
        minibuffer.append(text == null ? "" : text);
        minibufferCursor = minibuffer.length();
        resetCompletionState();
    }

    private void completeExtendedCommand() {
        String beforeCursor = minibuffer.substring(0, minibufferCursor);
        String suffix = minibuffer.substring(minibufferCursor);
        List<String> candidates = extendedCommandNames().stream()
                .filter(name -> name.startsWith(beforeCursor)).toList();
        if (candidates.isEmpty()) {
            resetCompletionState();
            message = EditorLocalization.t("No match");
            return;
        }
        if (candidates.size() == 1) {
            minibuffer.setLength(0);
            minibuffer.append(candidates.getFirst()).append(suffix);
            minibufferCursor = candidates.getFirst().length();
            resetCompletionState();
            message = "";
            return;
        }
        String commonPrefix = longestCommonPrefix(candidates);
        if (commonPrefix.length() > beforeCursor.length()) {
            minibuffer.setLength(0);
            minibuffer.append(commonPrefix).append(suffix);
            minibufferCursor = commonPrefix.length();
            resetCompletionState();
            message = "";
            return;
        }
        List<String> pages = completionPages(candidates, selected.viewportColumns);
        completionPageCount = pages.size();
        boolean sameRequest = beforeCursor.equals(completionInput)
                && minibufferCursor == completionCursor
                && candidates.equals(completionCandidates);
        if (!sameRequest) {
            completionInput = beforeCursor;
            completionCursor = minibufferCursor;
            completionCandidates = List.copyOf(candidates);
            completionPage = 0;
            completionListShown = false;
            message = EditorLocalization.t("Complete, but not unique");
            return;
        }
        if (!completionListShown) {
            completionListShown = true;
            completionPage = 0;
        } else {
            completionPage = (completionPage + 1) % completionPageCount;
        }
        String header = pages.size() == 1
                ? "Completions: "
                : "Completions (" + (completionPage + 1) + "/" + pages.size() + "): ";
        message = header + pages.get(completionPage);
    }

    private void gotoLine(String input) {
        if (input.isBlank()) {
            selected.charOffset = 0;
            selected.goalColumn = -1;
            ensureCursorVisible();
            message = EditorLocalization.t("Line %d", selected.lineIndex + 1);
            return;
        }
        int requested;
        try {
            requested = Integer.parseInt(input.trim());
        } catch (NumberFormatException exception) {
            message = EditorLocalization.t("Invalid line number: %s", input);
            return;
        }
        if (requested < 1) {
            message = EditorLocalization.t("Line number must be positive: %d", requested);
            return;
        }
        int lineCount = selected.buffer.lineCount();
        int targetLine = Math.min(requested, lineCount) - 1;
        selected.lineIndex = targetLine;
        selected.charOffset = 0;
        selected.goalColumn = -1;
        ensureCursorVisible();
        message = requested > lineCount
                ? EditorLocalization.t("Line %d beyond end; moved to line %d", requested, lineCount)
                : EditorLocalization.t("Line %d", requested);
    }

    private static boolean isPlainCharacter(KeyEvent key, char expected) {
        return key.kind() == KeyEvent.Kind.CHARACTER && key.codePoint() == expected;
    }

    private void enterDebugMode() {
        if (debugMode) {
            message = EditorLocalization.t("Already in debug mode");
            return;
        }
        if (serverSimulationPhase != ServerSimulationPhase.IDLE) {
            message = EditorLocalization.t("A simulation is already running");
            return;
        }
        debugMode = true;
        message = EditorLocalization.t("Entered debug mode");
    }

    private void exitDebugMode() {
        if (!debugMode) {
            message = EditorLocalization.t("Not in debug mode");
            return;
        }
        String serverError = terminateActiveDebugSession(true);
        debugMode = false;
        message = appendServerError(EditorLocalization.t("Returned to normal mode"), serverError);
    }

    /**
     * C-c C-r：以当前已保存的 .mcfunction 为主函数模拟运行，在右侧新窗口（首次）或已有结果窗口
     * 显示只读的 *RedTrace Output*，并保持选中窗口不变。
     */
    private void runSimulationCommand() {
        if (!selected.buffer.isMcFunction()) {
            message = EditorLocalization.t("Simulation is only supported in .mcfunction files");
            return;
        }
        if (selected.buffer.isModified()) {
            message = EditorLocalization.t("Save buffer before simulation (C-x s)");
            return;
        }
        if (serverSimulationPhase != ServerSimulationPhase.IDLE) {
            message = EditorLocalization.t("A simulation is already running");
            return;
        }
        Path mainFile = selected.buffer.path().orElseThrow();
        lastMacroArgumentsByFile.clear();

        if (shouldUseMinecraftServerForSimulation()) {
            if (prepareOutputTarget() == null) {
                return;
            }
            startServerSimulation(mainFile);
            return;
        }
        runSimulationLocally(mainFile, null);
    }

    /** 普通模式优先使用已安装的 Minecraft 服务端；没有服务端时保留原本的本地模拟。 */
    private boolean shouldUseMinecraftServerForSimulation() {
        if (serverLifecycle != null) {
            return true;
        }
        Path applicationDir = EditorLocalization.applicationDirectory();
        return applicationDir != null && MinecraftServerInstaller.isInstalled(applicationDir);
    }

    private void runSimulationLocally(Path mainFile, String serverNotice) {
        OutputTarget outputTarget = prepareOutputTarget();
        if (outputTarget == null) {
            return;
        }
        SimulationRunner.Result result = SimulationRunner.run(mainFile, gameContext, simulationOptions());
        presentSimulationResult(outputTarget, result, serverNotice);
    }

    private void presentSimulationResult(OutputTarget outputTarget, SimulationRunner.Result result,
                                         String serverNotice) {
        tutorialRunCount++;
        mergeMacroArguments(result.macroArguments());
        replaceRuntimeFailures(result.diagnostics());
        EditorBuffer reportBuffer = EditorBuffer.outputFormatted(SimulationRunner.OUTPUT_BUFFER_NAME,
                result.bufferText(), result.styledLines());
        installOutputBuffer(outputTarget, reportBuffer);

        String baseMessage;
        if (result.fatalMessage() != null) {
            baseMessage = EditorLocalization.t("Simulation failed: %s (see %s)",
                    result.fatalMessage(), SimulationRunner.OUTPUT_BUFFER_NAME);
        } else if (result.failedCommands() > 0) {
            baseMessage = EditorLocalization.t("Simulation finished with %d failed command(s); see %s",
                    result.failedCommands(), SimulationRunner.OUTPUT_BUFFER_NAME);
        } else {
            baseMessage = EditorLocalization.t("Simulation finished: commands=%d; see %s",
                    result.executedCommands(), SimulationRunner.OUTPUT_BUFFER_NAME);
        }
        message = appendServerError(baseMessage, serverNotice);
    }

    private void startServerSimulation(Path mainFile) {
        serverSimulationPhase = ServerSimulationPhase.STARTING;
        serverSimulationMainFile = mainFile;
        SimulationOptions options = simulationOptions();
        message = EditorLocalization.t("Simulation waiting for Minecraft server...");
        try {
            startMinecraftServer(FunctionSimulator.inferPackRoot(mainFile),
                    output -> afterServerReadyForSimulation(mainFile, options, output));
        } catch (IOException | RuntimeException exception) {
            serverSimulationPhase = ServerSimulationPhase.IDLE;
            serverSimulationMainFile = null;
            String cleanupError = releaseMinecraftServerAfterSimulation();
            String reason = appendServerError(detailOf(exception), cleanupError);
            runSimulationLocally(mainFile, EditorLocalization.t(
                    "Minecraft server unavailable; simulated locally: %s", reason));
        }
    }

    private void afterServerReadyForSimulation(Path mainFile, SimulationOptions options,
                                               MinecraftServerCommandOutput output) {
        if (serverSimulationPhase != ServerSimulationPhase.STARTING) {
            return;
        }
        updateGameContextEntitiesFromServer(output);
        serverSimulationPhase = ServerSimulationPhase.RUNNING;
        try {
            minecraftServerCommandExecutor().submit(() -> {
                try {
                    SimulationRunner.Result result = SimulationRunner.run(
                            mainFile, gameContext, options, debugServerCommandMirror());
                    serverSimulationOutcomes.add(new ServerSimulationOutcome(result, null));
                } catch (RuntimeException exception) {
                    serverSimulationOutcomes.add(new ServerSimulationOutcome(null, detailOf(exception)));
                }
            });
        } catch (RuntimeException exception) {
            serverSimulationOutcomes.add(new ServerSimulationOutcome(null, detailOf(exception)));
        }
    }

    private void presentServerSimulationOutcome(ServerSimulationOutcome outcome) {
        if (serverSimulationPhase != ServerSimulationPhase.RUNNING) {
            return;
        }
        Path mainFile = serverSimulationMainFile;
        serverSimulationPhase = ServerSimulationPhase.IDLE;
        serverSimulationMainFile = null;
        String cleanupError = releaseMinecraftServerAfterSimulation();
        if (outcome.result() == null) {
            String reason = appendServerError(outcome.error(), cleanupError);
            runSimulationLocally(mainFile, EditorLocalization.t(
                    "Minecraft server simulation failed; simulated locally: %s", reason));
            tutorialTick();
            return;
        }
        OutputTarget target = prepareOutputTarget();
        if (target != null) {
            presentSimulationResult(target, outcome.result(), cleanupError);
        }
        tutorialTick();
    }

    private record OutputTarget(boolean reuseWindow, WindowLayout.Node tree, EditorWindow window) {
    }

    /** 计算本次输出应复用的右侧窗口，或预检一个尚未提交的新右侧拆分。 */
    private OutputTarget prepareOutputTarget() {
        boolean reuseOutputWindow = outputWindow != null && outputBuffer != null
                && outputWindow != selected
                && outputWindow.buffer == outputBuffer
                && WindowLayout.contains(windowTree, outputWindow);
        if (reuseOutputWindow) {
            return new OutputTarget(true, null, outputWindow);
        }
        EditorWindow candidateWindow = selected.copyForSplit();
        WindowLayout.Node candidateTree = WindowLayout.insertSplit(windowTree, selected, candidateWindow,
                WindowLayout.Orientation.SIDE_BY_SIDE);
        if (candidateTree == null
                || WindowLayout.plan(candidateTree, Math.max(1, screenRows - 1), screenColumns) == null) {
            message = EditorLocalization.t("Window is too small to open simulation output on the right");
            return null;
        }
        return new OutputTarget(false, candidateTree, candidateWindow);
    }

    /** 把只读输出缓冲区放入预检好的右侧窗口；复用窗口时保持原窗口对象和焦点不变。 */
    private void installOutputBuffer(OutputTarget target, EditorBuffer reportBuffer) {
        if (target.reuseWindow()) {
            if (!showBufferInWindow(outputWindow, reportBuffer)) {
                message = EditorLocalization.t("Could not display simulation output: %s", message);
                return;
            }
        } else {
            windowTree = target.tree();
            EditorWindow newWindow = target.window();
            newWindow.buffer = reportBuffer;
            newWindow.lineIndex = 0;
            newWindow.charOffset = 0;
            newWindow.topLine = 0;
            newWindow.leftColumn = 0;
            newWindow.goalColumn = -1;
            outputWindow = newWindow;
            applyWindowGeometry();
        }
        outputBuffer = reportBuffer;
    }

    /** 调试模式下的 C-c C-r：异步启动 DebugSession，输出仍进入右侧只读结果窗口。 */
    private void runDebugSimulationCommand() {
        if (!selected.buffer.isMcFunction()) {
            message = EditorLocalization.t("Simulation is only supported in .mcfunction files");
            return;
        }
        if (selected.buffer.isModified()) {
            message = EditorLocalization.t("Save buffer before simulation (C-x s)");
            return;
        }
        if (serverSimulationPhase != ServerSimulationPhase.IDLE) {
            message = EditorLocalization.t("A simulation is already running");
            return;
        }
        if (debugSession != null) {
            terminateActiveDebugSession(false);
        }
        if (!ensureMinecraftServerReadyToStart(this::runDebugSimulationCommand)) {
            return;
        }
        Path mainFile = selected.buffer.path().orElseThrow();
        OutputTarget target = prepareOutputTarget();
        if (target == null) {
            return;
        }
        debugMainFile = mainFile;
        debugSourceWindow = selected;
        debugOriginBuffer = selected.buffer;
        debugOriginLine = selected.lineIndex;
        debugOriginCharOffset = selected.charOffset;
        debugOriginTopLine = selected.topLine;
        debugOriginLeftColumn = selected.leftColumn;
        debugOriginGoalColumn = selected.goalColumn;
        debugOutputLines.clear();
        debugFormattedOutputLines.clear();
        runtimeFailures.clear();
        pendingDebugOutputs.clear();
        debugLineSummaries.clear();
        lastMacroArgumentsByFile.clear();
        debugLineMutations.clear();
        debugLineExecuteTraces.clear();
        debugTreeMutations.clear();
        debugTraceFiles.clear();
        debugStorageTree = DebugStorageTree.empty();
        debugTreeExpanded.clear();
        debugTreeSelectedPath = DebugStorageTree.ROOT_PATH;
        debugTreeScrollStart = 0;
        debugBreakpointIds.clear();
        debugPhase = "running";
        debugExecutedCommands = 0;
        debugFailedCommands = 0;
        debugFatalMessage = null;
        debugReportDirty = false;
        clearDebugHighlight();
        EditorBuffer initialReport = EditorBuffer.outputFormatted(
                SimulationRunner.OUTPUT_BUFFER_NAME, buildDebugReportText(), buildDebugReportLines());
        installOutputBuffer(target, initialReport);
        if (outputBuffer != initialReport) {
            return;
        }
        try {
            DebugSession session = DebugSession.builder(mainFile)
                    .stopOnEntry(false)
                    .stopOnCommandError(false)
                    .traceCommands(true)
                    .pauseAfterCommand(true)
                    .context(gameContext)
                    .simulationOptions(simulationOptions())
                    .serverCommandMirror(debugServerCommandMirror())
                    .listener(debugEvents::add)
                    .build();
        debugSession = session;
        debugClock = session.getSimulationClock();
            debugPackRoot = session.getPackRoot();
            for (Map.Entry<Path, ? extends java.util.Set<Integer>> entry
                    : breakpoints.snapshot().entrySet()) {
                for (int lineNumber : entry.getValue()) {
                    Breakpoint breakpoint = session.addBreakpoint(entry.getKey().toString(), lineNumber);
                    debugBreakpointIds.put(new DebugBreakpointKey(entry.getKey(), lineNumber), breakpoint.id());
                }
            }
            message = EditorLocalization.t("Debug simulation waiting for Minecraft server...");
            startMinecraftServerForDebug(session);
        } catch (RuntimeException | IOException exception) {
            if (debugSession != null) {
                debugSession.close();
                debugSession = null;
            }
            String serverError = releaseMinecraftServerAfterSimulation();
            debugEvents.clear();
            debugBreakpointIds.clear();
            clearDebugHighlight();
            restoreDebugSourceWindow();
            debugSourceWindow = null;
            debugOriginBuffer = null;
            debugPackRoot = null;
            debugFatalMessage = detailOf(exception);
            debugPhase = "failed: " + debugFatalMessage;
            addDebugOutputLine(FormattedText.plain("[错误] 调试启动失败：" + debugFatalMessage)
                    .withTimestamp(debugClock.current(), SimulationOutputLevel.ERROR));
            refreshDebugReport();
            message = appendServerError(
                    EditorLocalization.t("Debug simulation failed to start: %s", debugFatalMessage), serverError);
        }
    }

    private void addDebugOutputLine(FormattedText line) {
        debugOutputLines.add(line.plain());
        debugFormattedOutputLines.add(line);
    }

    private List<FormattedText> buildDebugReportLines() {
        List<FormattedText> lines = new ArrayList<>();
        lines.add(FormattedText.plain(EditorLocalization.t("RedTrace debug simulation")));
        lines.add(FormattedText.plain(EditorLocalization.t("File: %s",
                debugMainFile == null ? "" : debugMainFile.toAbsolutePath().normalize())));
        lines.add(FormattedText.plain(EditorLocalization.t("Status: %s", debugPhase)));
        if (!"running".equals(debugPhase) && !"paused".equals(debugPhase)) {
            lines.add(FormattedText.plain(EditorLocalization.t("Commands: %d  Failed: %d",
                    debugExecutedCommands, debugFailedCommands)));
        }
        lines.add(FormattedText.plain(""));
        if (debugOutputLines.isEmpty()) {
            lines.add(FormattedText.plain(("running".equals(debugPhase) || "paused".equals(debugPhase))
                    ? EditorLocalization.t("(no output yet)") : EditorLocalization.t("(no chat or data output)")));
        } else {
            lines.addAll(debugFormattedOutputLines);
        }
        return List.copyOf(lines);
    }

    private String buildDebugReportText() {
        StringBuilder text = new StringBuilder();
        for (FormattedText line : buildDebugReportLines()) text.append(line.plain()).append('\n');
        return text.toString();
    }

    /** 用当前事件记录刷新右侧结果窗口；不会选中它，也不会改变源窗口的选中状态。 */
    private void refreshDebugReport() {
        if (outputWindow == null || outputBuffer == null
                || !WindowLayout.contains(windowTree, outputWindow)) {
            return;
        }
        EditorBuffer report = EditorBuffer.outputFormatted(SimulationRunner.OUTPUT_BUFFER_NAME,
                buildDebugReportText(), buildDebugReportLines());
        outputWindow.buffer = report;
        outputBuffer = report;
        int lastLine = Math.max(0, report.lineCount() - 1);
        outputWindow.lineIndex = Math.min(outputWindow.lineIndex, lastLine);
        outputWindow.charOffset = Math.min(outputWindow.charOffset, report.line(outputWindow.lineIndex).length());
        int maxTop = Math.max(0, report.lineCount() - outputWindow.viewportRows);
        outputWindow.topLine = Math.max(0, Math.min(outputWindow.topLine, maxTop));
        ensureCursorVisible(outputWindow);
        debugReportDirty = false;
    }

    /** 由终端循环和调试测试在主线程调用：把工作线程排队的 DebugEvent 应用到界面。 */
    public void processDebugEvents() {
        DebugEvent event;
        while ((event = debugEvents.poll()) != null) {
            if (event.session() != debugSession) {
                continue;
            }
            switch (event) {
                case DebugEvent.Started started -> {
                    message = EditorLocalization.t("Debug simulation started; see *RedTrace Output*");
                }
                case DebugEvent.Resumed resumed -> {
                }
                case DebugEvent.Stopped stopped -> handleDebugStopped(stopped.info());
                case DebugEvent.Chat chat -> {
                    FormattedText formatted = chat.formatted() == null
                            ? FormattedText.fromLegacy(chat.message()) : chat.formatted();
                    addDebugOutputLine(formatted);
                    pendingDebugOutputs.add(formatted.plain());
                    debugReportDirty = true;
                }
                case DebugEvent.Data data -> {
                    String line = "[数据] " + data.path() + " = " + data.value().toSnbt();
                    addDebugOutputLine(FormattedText.plain(line).withTimestamp(debugClock.current()));
                    pendingDebugOutputs.add(line);
                    debugReportDirty = true;
                }
                case DebugEvent.Warning warning -> {
                    String line = "[警告] " + warning.message();
                    addDebugOutputLine(FormattedText.plain(line)
                            .withTimestamp(debugClock.current(), SimulationOutputLevel.WARNING));
                    pendingDebugOutputs.add(line);
                    debugReportDirty = true;
                }
                case DebugEvent.Error error -> {
                    addDebugOutputLine(FormattedText.plain("[错误] " + error.message())
                            .withTimestamp(debugClock.current(), SimulationOutputLevel.ERROR));
                    if (error.location() != null) {
                        addRuntimeFailure(error.location().source(), error.location().line(),
                                error.message());
                    }
                    debugReportDirty = true;
                }
                case DebugEvent.Command command -> {
            recordDebugCommandTrace(command.call(), command.result(), command.storageChanges(),
                    command.storageMutations(), command.contextChanges(),
                    command.contextMutations(), command.traces());
                }
                case DebugEvent.BreakpointUpdated updated -> {
                }
                case DebugEvent.Terminated terminated -> handleDebugTerminated(terminated.info());
            }
        }
        if (debugReportDirty) {
            refreshDebugReport();
        }
        tutorialTick();
    }

    /** 把一条已执行命令归结成显示在该源代码行下方的内联摘要。 */
    private void recordDebugCommandTrace(CommandCall call, CommandResult result, List<String> storageChanges,
                                         List<StorageMutation> storageMutations,
                                         List<String> contextChanges,
                                         List<ContextMutation> contextMutations,
                                         List<ExecuteTrace> traces) {
        List<String> summary = new ArrayList<>();
        if (!pendingDebugOutputs.isEmpty()) {
            summary.addAll(pendingDebugOutputs);
            pendingDebugOutputs.clear();
        }
        if (result.error() != null) {
            summary.add("[错误] " + result.error());
        }
        String command = call.command().stripLeading();
        boolean returnCommand = command.equals("return") || command.startsWith("return ")
                || command.startsWith("return\t");
        boolean functionCall = command.startsWith("function ") || command.startsWith("function\t");
        if (returnCommand) {
            if (result.error() == null) {
                if (!result.hasResult()) {
                    summary.add(EditorLocalization.t("Return completed (no value)"));
                } else if (result.success()) {
                    summary.add(EditorLocalization.t("Return %d", result.result()));
                } else {
                    summary.add(EditorLocalization.t("Return failed (result 0)"));
                }
            }
        } else if (functionCall) {
            if (result.error() == null) {
                String[] tokens = command.split("\\s+");
                String functionId = tokens.length > 1 ? tokens[1] : "?";
                if (!result.hasResult()) {
                    summary.add(EditorLocalization.t("Call function %s (no return value)", functionId));
                } else if (result.success()) {
                    summary.add(EditorLocalization.t("Call function %s (returned %d)", functionId, result.result()));
                } else {
                    summary.add(EditorLocalization.t("Call function %s (failed, result %d)",
                            functionId, result.result()));
                }
            }
        } else if (command.startsWith("data modify") || command.startsWith("data remove")) {
            if (!storageChanges.isEmpty()) {
                summary.addAll(storageChanges);
                summary.addAll(contextChanges);
            } else if (result.error() == null) {
                summary.add(result.success() ? EditorLocalization.t("No data changes")
                        : EditorLocalization.t("Condition not met; not executed"));
            }
        } else if (command.startsWith("execute")) {
            if (!storageChanges.isEmpty()) {
                summary.addAll(storageChanges);
            }
            summary.addAll(contextChanges);
            if (result.error() == null && !result.success() && summary.isEmpty()) {
                summary.add(result.conditionFalseResult()
                        ? EditorLocalization.t("Condition not met; not executed")
                        : EditorLocalization.t("Execution failed (result 0)"));
            } else if (result.error() == null && result.success() && summary.isEmpty()) {
                summary.add(result.hasResult()
                        ? EditorLocalization.t("Execution succeeded (result %d)", result.result())
                        : EditorLocalization.t("Execution completed (Void)"));
            }
        } else {
            if (!storageChanges.isEmpty()) {
                summary.addAll(storageChanges);
            }
            summary.addAll(contextChanges);
            if (result.error() == null && summary.isEmpty()) {
                if (result.conditionFalseResult()) {
                    summary.add(EditorLocalization.t("Condition not met; not executed"));
                } else if (!result.success()) {
                    summary.add(EditorLocalization.t("Execution failed (result 0)"));
                } else {
                    summary.add(result.hasResult()
                            ? EditorLocalization.t("Execution succeeded (result %d)", result.result())
                            : EditorLocalization.t("Execution completed (Void)"));
                }
            }
        }
        if (summary.isEmpty()) {
            summary.add(result.error() != null ? "[错误] " + result.error()
                    : EditorLocalization.t("Execution completed"));
        }
        Path source = resolveDebugSource(call.location().source());
        if (source != null && call.location().line() > 0) {
            SourceLineKey key = new SourceLineKey(source, call.location().line() - 1);
            debugLineSummaries.put(key, List.copyOf(summary));
            if (traces.isEmpty()) {
                debugLineExecuteTraces.remove(key);
            } else {
                debugLineExecuteTraces.put(key, List.copyOf(traces));
            }
            List<DebugTreeChange> treeMutations = debugTreeChanges(storageMutations, contextMutations);
            if (treeMutations.isEmpty()) {
                debugLineMutations.remove(key);
            } else {
                debugLineMutations.put(key, treeMutations);
            }
            debugTraceFiles.add(source);
        }
    }

    private static List<DebugTreeChange> debugTreeChanges(List<StorageMutation> storageMutations,
                                                           List<ContextMutation> contextMutations) {
        List<DebugTreeChange> changes = new ArrayList<>();
        for (StorageMutation mutation : storageMutations) {
            String path = mutation.path().startsWith("$/")
                    ? DebugStorageTree.STORAGE_PATH + mutation.path().substring(1)
                    : mutation.path();
            changes.add(new DebugTreeChange(path,
                    mutation.oldValue() == null ? null : mutation.oldValue().toSnbt(),
                    mutation.newValue() == null ? null : mutation.newValue().toSnbt()));
        }
        for (ContextMutation mutation : contextMutations) {
            String root = switch (mutation.domain()) {
                case ContextMutation.SCOREBOARD -> DebugStorageTree.SCOREBOARD_PATH;
                case ContextMutation.GAME_RULE -> DebugStorageTree.GAME_RULES_PATH;
                default -> null;
            };
            if (root == null) {
                continue;
            }
            String path = mutation.path().isEmpty() ? root : root + "/" + mutation.path();
            changes.add(new DebugTreeChange(path, mutation.oldValue(), mutation.newValue()));
        }
        return List.copyOf(changes);
    }

    private void handleDebugStopped(StopInfo info) {
        tutorialDebugStopCount++;
        debugPhase = "paused";
        if (debugSession != null) {
            mergeMacroArguments(debugSession.lastMacroArguments());
        }
        debugReportDirty = true;
        clearDebugHighlight();
        retainOnlyDebugSummary(info.location());
        Path sourceFile = resolveDebugSource(info.location().source());
        if (sourceFile != null) {
            EditorWindow window = ensureDebugSourceWindow(sourceFile);
            if (window != null) {
                int targetLine = Math.max(0, Math.min(window.buffer.lineCount() - 1, info.location().line() - 1));
                window.lineIndex = targetLine;
                window.charOffset = 0;
                window.goalColumn = -1;
                window.leftColumn = 0;
                debugHighlightWindow = window;
                debugHighlightLine = targetLine;
                showDebugBranchExecuteTraces(sourceFile, targetLine);
                rebuildDebugStorageTree();
                ensureCursorVisible(window);
            }
        }
        message = info.atBreakpoint()
                ? EditorLocalization.t("Paused at breakpoint: %s | %s", info.location(), info.command())
                : EditorLocalization.t("Paused: %s | %s", info.location(), info.command());
        if (info.branchCall() != null) {
            debugCallStepPromptActive = true;
            debugBranchCallPromptActive = true;
            message = branchCallPromptMessage(info.branchCall());
        }
    }

    /** 函数调用分支暂停时显示 execute 当前的执行树；其他暂停不显示。 */
    private void showDebugBranchExecuteTraces(Path sourceFile, int lineIndex) {
        if (debugSession == null || sourceFile == null) {
            return;
        }
        List<ExecuteTrace> traces = debugSession.getCurrentExecuteBranchTraces();
        if (traces.isEmpty()) {
            return;
        }
        SourceLineKey key = new SourceLineKey(sourceFile, lineIndex);
        // 分支暂停发生在 execute 命令完成之前，旧的摘要和变更属于之前同行的命令，不能沿用。
        debugLineSummaries.remove(key);
        debugLineMutations.remove(key);
        debugLineExecuteTraces.put(key, traces);
        debugTraceFiles.add(sourceFile);
    }

    private String branchCallPromptMessage(ExecuteBranchCall call) {
        return EditorLocalization.t(
                "Function call branch %d/%d (%s): i Into  s Over  (C-g Skip remaining)",
                call.index(), call.total(), shortBranchCaller(call.callerLabel()));
    }

    private static String shortBranchCaller(String caller) {
        if (caller == null || caller.isBlank()) {
            return "@s";
        }
        if (caller.matches("[0-9a-fA-F-]{36}")) {
            return caller.substring(0, 8) + "…";
        }
        return caller;
    }

    /** 不累计历史摘要：每次暂停只保留当前暂停行刚执行产生的摘要。 */
    private void retainOnlyDebugSummary(SourceLocation location) {
        Path source = resolveDebugSource(location.source());
        List<String> current = null;
        List<DebugTreeChange> currentMutations = null;
        List<ExecuteTrace> currentTraces = null;
        SourceLineKey currentKey = null;
        if (source != null && location.line() > 0) {
            currentKey = new SourceLineKey(source, location.line() - 1);
            current = debugLineSummaries.get(currentKey);
            currentMutations = debugLineMutations.get(currentKey);
            currentTraces = debugLineExecuteTraces.get(currentKey);
        }
        debugLineSummaries.clear();
        debugLineMutations.clear();
        debugLineExecuteTraces.clear();
        debugTraceFiles.clear();
        debugTreeMutations.clear();
        pendingDebugOutputs.clear();
        if (current != null && currentKey != null) {
            debugLineSummaries.put(currentKey, current);
            debugTraceFiles.add(source);
            if (currentMutations != null) {
                debugLineMutations.put(currentKey, currentMutations);
            }
            if (currentTraces != null) {
                debugLineExecuteTraces.put(currentKey, currentTraces);
            }
        }
    }

    /** 暂停时抓取当前 storage 的只读快照；展开状态和选中路径在同一调试会话中保留。 */
    private void rebuildDebugStorageTree() {
        try {
            int executorIndex = -1;
            try {
                executorIndex = debugSession.getSourceSnapshot().executorIndex();
            } catch (RuntimeException ignored) {
                // 非暂停状态或来源不可读时不标记执行者；树本身仍可显示。
            }
            debugStorageTree = DebugStorageTree.from(debugSession.getGameContext(), executorIndex);
        } catch (RuntimeException exception) {
            debugStorageTree = DebugStorageTree.empty();
        }
        debugTreeMutations.clear();
        if (debugHighlightWindow != null && debugHighlightWindow.buffer.path().isPresent()) {
            SourceLineKey key = new SourceLineKey(debugHighlightWindow.buffer.path().orElseThrow(),
                    debugHighlightLine);
            for (DebugTreeChange mutation : debugLineMutations.getOrDefault(key, List.of())) {
                List<String> path = debugStorageTree.pathFromRoot(mutation.path());
                if (!path.isEmpty()) {
                    debugTreeMutations.put(mutation.path(), mutation);
                    // 默认展开变化节点及其全部祖先（目标若是容器，也展开它以展示子标签）。
                    debugTreeExpanded.addAll(path);
                }
            }
            List<ExecuteTrace> traces = debugLineExecuteTraces.getOrDefault(key, List.of());
            debugTreeExpanded.addAll(DebugExecuteTraceTree.allPaths(traces));
        }
        List<DebugStorageTree.Row> rows = debugStorageTreeAllRows();
        if (rows.stream().noneMatch(row -> row.path().equals(debugTreeSelectedPath))) {
            debugTreeSelectedPath = DebugStorageTree.ROOT_PATH;
        }
        debugTreeScrollStart = 0;
        ensureDebugTreeSelectionVisible();
    }

    private void clearDebugStorageTree() {
        debugStorageTree = DebugStorageTree.empty();
        debugTreeMutations.clear();
        debugTreeExpanded.clear();
        debugTreeSelectedPath = DebugStorageTree.ROOT_PATH;
        debugTreeScrollStart = 0;
    }

    private List<DebugStorageTree.Row> debugStorageTreeAllRows() {
        List<DebugStorageTree.Row> rows = new ArrayList<>();
        if (debugHighlightWindow != null && debugHighlightWindow.buffer.path().isPresent()) {
            SourceLineKey key = new SourceLineKey(debugHighlightWindow.buffer.path().orElseThrow(),
                    debugHighlightLine);
            rows.addAll(DebugExecuteTraceTree.visibleRows(
                    debugLineExecuteTraces.getOrDefault(key, List.of()), debugTreeExpanded));
        }
        rows.addAll(debugStorageTree.visibleRows(debugTreeExpanded));
        return List.copyOf(rows);
    }

    private int selectedDebugTreeRowIndex() {
        List<DebugStorageTree.Row> rows = debugStorageTreeAllRows();
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).path().equals(debugTreeSelectedPath)) {
                return i;
            }
        }
        return rows.isEmpty() ? -1 : 0;
    }

    /** 当前源窗口在保留暂停行摘要后还能容纳的树行数。 */
    private int debugStorageTreeCapacity(EditorWindow window) {
        if (window == null) {
            return 1;
        }
        int summaryRows = debugInlineSummaryLines(window, debugHighlightLine).size();
        int overhead = 2 + (summaryRows == 0 ? 0 : summaryRows + 2);
        return Math.max(1, window.viewportRows - overhead);
    }

    private void ensureDebugTreeSelectionVisible() {
        List<DebugStorageTree.Row> rows = debugStorageTreeAllRows();
        if (rows.isEmpty()) {
            debugTreeScrollStart = 0;
            return;
        }
        int selected = selectedDebugTreeRowIndex();
        int capacity = debugStorageTreeCapacity(debugHighlightWindow);
        if (selected < debugTreeScrollStart) {
            debugTreeScrollStart = selected;
        } else if (selected >= debugTreeScrollStart + capacity) {
            debugTreeScrollStart = selected - capacity + 1;
        }
        int maxStart = Math.max(0, rows.size() - capacity);
        debugTreeScrollStart = Math.max(0, Math.min(debugTreeScrollStart, maxStart));
    }

    /** 暂停源窗口里实际要渲染的树行窗口；节点过多时随选中行滚动。 */
    List<DebugStorageTree.Row> debugStorageTreeRows(EditorWindow window, int zeroBasedLineIndex) {
        if (!isDebugTracePaused() || !isDebugCurrentLine(window, zeroBasedLineIndex)) {
            return List.of();
        }
        List<DebugStorageTree.Row> rows = debugStorageTreeAllRows();
        if (rows.isEmpty()) {
            return List.of();
        }
        int capacity = debugStorageTreeCapacity(window);
        int start = Math.max(0, Math.min(debugTreeScrollStart, Math.max(0, rows.size() - capacity)));
        int end = Math.min(rows.size(), start + capacity);
        return rows.subList(start, end);
    }

    String debugSelectedStorageTreePath() {
        return debugTreeSelectedPath;
    }

    DebugTreeChange debugTreeMutation(String path) {
        return debugTreeMutations.get(path);
    }

    private void moveDebugStorageTreeSelection(int delta) {
        List<DebugStorageTree.Row> rows = debugStorageTreeAllRows();
        if (rows.isEmpty()) {
            return;
        }
        int current = selectedDebugTreeRowIndex();
        int next = Math.max(0, Math.min(rows.size() - 1, current + delta));
        debugTreeSelectedPath = rows.get(next).path();
        ensureDebugTreeSelectionVisible();
        message = "";
    }

    private void toggleSelectedDebugStorageTreeNode() {
        List<DebugStorageTree.Row> rows = debugStorageTreeAllRows();
        int selected = selectedDebugTreeRowIndex();
        if (selected < 0 || selected >= rows.size()) {
            return;
        }
        DebugStorageTree.Row row = rows.get(selected);
        if (!row.hasChildren()) {
            return;
        }
        if (!debugTreeExpanded.remove(row.path())) {
            debugTreeExpanded.add(row.path());
        }
        ensureDebugTreeSelectionVisible();
        ensureCursorVisible(debugHighlightWindow);
        message = "";
    }

    /** 左右键只在可见的、有子节点的树节点之间移动选中；越过叶子与普通节点。 */
    private void moveDebugStorageTreeSelectionToExpandable(int direction) {
        List<DebugStorageTree.Row> rows = debugStorageTreeAllRows();
        int current = selectedDebugTreeRowIndex();
        if (current < 0 || direction == 0) {
            return;
        }
        for (int i = current + direction; i >= 0 && i < rows.size(); i += direction) {
            DebugStorageTree.Row row = rows.get(i);
            if (row.hasChildren()) {
                debugTreeSelectedPath = row.path();
                ensureDebugTreeSelectionVisible();
                message = "";
                return;
            }
        }
    }

    private EditorWindow ensureDebugSourceWindow(Path file) {
        EditorWindow window = debugSourceWindow;
        if (window == null || !WindowLayout.contains(windowTree, window) || window == outputWindow) {
            window = windows().stream().filter(candidate -> candidate != outputWindow).findFirst().orElse(null);
            if (window == null) {
                return null;
            }
            debugSourceWindow = window;
        }
        Path normalized = file.toAbsolutePath().normalize();
        if (window.buffer.path().filter(normalized::equals).isPresent()) {
            return window;
        }
        EditorBuffer sourceBuffer = null;
        if (debugOriginBuffer != null && debugOriginBuffer.path().filter(normalized::equals).isPresent()) {
            sourceBuffer = debugOriginBuffer;
        } else {
            try {
                sourceBuffer = EditorBuffer.open(normalized);
            } catch (IOException exception) {
                message = EditorLocalization.t("Debug source open failed: %s", detailOf(exception));
                return null;
            }
        }
        window.buffer = sourceBuffer;
        window.lineIndex = 0;
        window.charOffset = 0;
        window.topLine = 0;
        window.leftColumn = 0;
        window.goalColumn = -1;
        applyWindowGeometry();
        return window;
    }

    private Path resolveDebugSource(String source) {
        if (debugPackRoot == null) {
            return null;
        }
        try {
            Path direct = Path.of(source);
            if (direct.isAbsolute() && Files.isRegularFile(direct)) {
                return direct.normalize();
            }
        } catch (InvalidPathException ignored) {
            // 不是文件路径，继续尝试函数 id。
        }
        int colon = source.indexOf(':');
        if (colon <= 0 || colon == source.length() - 1) {
            return null;
        }
        String namespace = source.substring(0, colon);
        String relative = source.substring(colon + 1) + ".mcfunction";
        for (String dataPart : List.of("data", "")) {
            for (String kind : List.of("function", "functions")) {
                Path base = dataPart.isEmpty() ? debugPackRoot : debugPackRoot.resolve(dataPart);
                Path candidate = base.resolve(namespace).resolve(kind).resolve(relative).normalize();
                if (candidate.startsWith(debugPackRoot) && Files.isRegularFile(candidate)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private void clearDebugHighlight() {
        debugHighlightWindow = null;
        debugHighlightLine = -1;
        debugCursorReleased = false;
        debugCallStepPromptActive = false;
        debugBranchCallPromptActive = false;
    }

    /** 只有真正停在暂停点时，才显示当前暂停行及其内联摘要。 */
    boolean isDebugTracePaused() {
        return debugSession != null && "paused".equals(debugPhase);
    }

    /** 只返回当前暂停行的内联执行摘要；历史执行行、运行/结束后均不显示。 */
    List<String> debugInlineSummaryLines(EditorWindow window, int zeroBasedLineIndex) {
        if (!isDebugTracePaused() || !isDebugCurrentLine(window, zeroBasedLineIndex)
                || window.buffer.path().isEmpty()) {
            return List.of();
        }
        return debugLineSummaries.getOrDefault(
                new SourceLineKey(window.buffer.path().orElseThrow(), zeroBasedLineIndex), List.of());
    }

    /**
     * 该行代码下面要额外渲染的行数：摘要块（上方空行 + 摘要 + 下方空行），
     * 再加摘要之后的一个空行和可见的存储树行。
     */
    int debugInlineExtraRows(EditorWindow window, int zeroBasedLineIndex) {
        List<String> summary = debugInlineSummaryLines(window, zeroBasedLineIndex);
        List<DebugStorageTree.Row> tree = debugStorageTreeRows(window, zeroBasedLineIndex);
        int rows = 0;
        if (!summary.isEmpty()) {
            rows += summary.size() + 2;
        }
        if (!tree.isEmpty() || isDebugCurrentLine(window, zeroBasedLineIndex)) {
            rows += 1 + tree.size();
        }
        return rows;
    }

    private boolean hasDebugInlineTrace(EditorWindow window) {
        return isDebugTracePaused() && window == debugHighlightWindow;
    }

    /** 从窗口 topLine 到当前光标代码行之间的显示行数（包含已执行行的摘要块）。 */
    int debugDisplayRowOffset(EditorWindow window) {
        if (!isDebugTracePaused() || window.lineIndex <= window.topLine) {
            return Math.max(0, window.lineIndex - window.topLine);
        }
        int offset = 0;
        int limit = Math.min(window.lineIndex, window.buffer.lineCount());
        for (int line = window.topLine; line < limit; line++) {
            offset += 1 + debugInlineExtraRows(window, line);
        }
        return offset;
    }

    /** 供渲染器查询：当前暂停行或带执行摘要的已执行行都使用淡蓝色整行背景。 */
    boolean isDebugLineHighlighted(EditorWindow window, int zeroBasedLineIndex) {
        if (!isDebugTracePaused()) {
            return false;
        }
        return isDebugCurrentLine(window, zeroBasedLineIndex)
                || !debugInlineSummaryLines(window, zeroBasedLineIndex).isEmpty();
    }

    /** 供渲染器查询：某窗口某行是否正是当前暂停行（用于左侧栏黄色箭头）。 */
    boolean isDebugCurrentLine(EditorWindow window, int zeroBasedLineIndex) {
        return isDebugTracePaused()
                && window == debugHighlightWindow && zeroBasedLineIndex == debugHighlightLine;
    }

    private void restoreDebugSourceWindow() {
        if (debugSourceWindow == null || debugOriginBuffer == null
                || !WindowLayout.contains(windowTree, debugSourceWindow)
                || debugSourceWindow == outputWindow) {
            return;
        }
        debugSourceWindow.buffer = debugOriginBuffer;
        debugSourceWindow.lineIndex = debugOriginLine;
        debugSourceWindow.charOffset = debugOriginCharOffset;
        debugSourceWindow.topLine = debugOriginTopLine;
        debugSourceWindow.leftColumn = debugOriginLeftColumn;
        debugSourceWindow.goalColumn = debugOriginGoalColumn;
        applyWindowGeometry();
    }

    private void handleDebugTerminated(TerminationInfo info) {
        if (!info.cancelled() && info.error() == null) {
            tutorialDebugFinishCount++;
        }
        if (debugSession != null) {
            mergeMacroArguments(debugSession.lastMacroArguments());
        }
        String serverError = releaseMinecraftServerAfterSimulation();
        debugExecutedCommands = info.executedCommands();
        debugFailedCommands = info.failedCommands();
        if (info.cancelled()) {
            debugPhase = "cancelled";
            addDebugOutputLine(FormattedText.plain("[中止] 调试会话已取消")
                    .withTimestamp(debugClock.current(), SimulationOutputLevel.WARNING));
        } else if (info.error() != null) {
            debugFatalMessage = detailOf(info.error());
            debugPhase = "failed: " + debugFatalMessage;
            addDebugOutputLine(FormattedText.plain("[错误] 调试模拟失败：" + debugFatalMessage)
                    .withTimestamp(debugClock.current(), SimulationOutputLevel.ERROR));
        } else {
            debugPhase = debugFailedCommands > 0 ? "finished with errors" : "finished";
        }
        clearDebugHighlight();
        clearDebugSummaries();
        clearDebugStorageTree();
        restoreDebugSourceWindow();
        debugSourceWindow = null;
        debugOriginBuffer = null;
        debugPackRoot = null;
        debugBreakpointIds.clear();
        debugSession = null;
        debugReportDirty = true;
        String completionMessage;
        if ("cancelled".equals(debugPhase)) {
            completionMessage = EditorLocalization.t("Debug simulation cancelled");
        } else if (debugFatalMessage != null) {
            completionMessage = EditorLocalization.t(
                    "Debug simulation failed: %s (see *RedTrace Output*)", debugFatalMessage);
        } else if (debugFailedCommands > 0) {
            completionMessage = EditorLocalization.t(
                    "Debug simulation finished with %d failed command(s); see *RedTrace Output*", debugFailedCommands);
        } else {
            completionMessage = EditorLocalization.t(
                    "Debug simulation finished: commands=%d; see *RedTrace Output*", debugExecutedCommands);
        }
        message = appendServerError(completionMessage, serverError);
    }

    /** 终止当前调试会话（退出调试模式或重新运行）；forExit=true 时在结果缓冲区标记取消。 */
    private String terminateActiveDebugSession(boolean forExit) {
        boolean hadDebugSession = debugSession != null;
        if (hadDebugSession) {
            DebugSession session = debugSession;
            debugSession = null;
            session.close();
            debugEvents.clear();
            debugBreakpointIds.clear();
            clearDebugHighlight();
            clearDebugSummaries();
            clearDebugStorageTree();
            restoreDebugSourceWindow();
            debugSourceWindow = null;
            debugOriginBuffer = null;
            debugPackRoot = null;
        }
        String serverError = releaseMinecraftServerAfterSimulation();
        if (forExit && hadDebugSession && outputWindow != null && outputBuffer != null) {
            debugPhase = "cancelled";
            addDebugOutputLine(FormattedText.plain("[中止] 调试会话已取消")
                    .withTimestamp(debugClock.current(), SimulationOutputLevel.WARNING));
            refreshDebugReport();
        }
        return serverError;
    }

    /** C-c C-s：从当前暂停行继续，执行下一行并在完成后停在该行（step over）。 */
    private void debugStepNextCommand() {
        processDebugEvents();
        if (debugSession == null) {
            message = EditorLocalization.t("No active debug session");
            return;
        }
        if (debugSession.getState() != DebugState.PAUSED) {
            message = debugSession.getState() == DebugState.RUNNING
                    ? "Program is running" : "No active debug session";
            return;
        }
        if (debugSession.getStopInfo().map(StopInfo::atBranchCall).orElse(false)) {
            performDebugStep(false);
            return;
        }
        NextInlineCommandPreview nextPreview = nextInlineCommandPreview();
        if (nextPreview != null && !debugSession.isFunctionBranchStepping()
                && isMultiBranchFunctionCallPreview(nextPreview.preview())) {
            performFunctionBranchStep(nextPreview.location());
            return;
        }
        boolean nextInvokesFunction = nextExecutedLineInvokesFunction();
        if (nextPreview != null && nextPreview.preview().invokesFunction()
                && !nextPreview.preview().containsFunctionCondition()
                && !nextPreview.preview().traces().isEmpty()) {
            showDebugPreview(nextPreview.lineIndex(), nextPreview.preview().traces());
        }
        if (nextInvokesFunction) {
            debugCallStepPromptActive = true;
            debugBranchCallPromptActive = false;
            message = EditorLocalization.t(DEBUG_CALL_STEP_PROMPT_MESSAGE);
            return;
        }
        performDebugStep(false);
    }

    private void performDebugStep(boolean into) {
        try {
            if (into) {
                debugSession.stepInto();
            } else {
                debugSession.stepOver();
            }
            debugPhase = "running";
            clearDebugHighlight();
            clearDebugSummaries();
            message = into ? EditorLocalization.t("Stepping into next line...") : EditorLocalization.t("Stepping to next line...");
            refreshDebugReport();
        } catch (RuntimeException exception) {
            message = EditorLocalization.t("Debug error: %s", detailOf(exception));
        }
    }

    private void performFunctionBranchStep(SourceLocation target) {
        if (debugPreviewPreviousWindow != null) {
            restoreDebugPreview();
        }
        try {
            debugSession.beginFunctionBranchStep(target);
            debugPhase = "running";
            clearDebugHighlight();
            clearDebugSummaries();
            message = EditorLocalization.t("Stepping through function call branches...");
            refreshDebugReport();
        } catch (RuntimeException exception) {
            message = EditorLocalization.t("Debug error: %s", detailOf(exception));
        }
    }

    private NextInlineCommandPreview nextInlineCommandPreview() {
        if (debugSession == null || debugSession.getStopInfo().isEmpty()
                || debugHighlightWindow == null || !debugHighlightWindow.buffer.isMcFunction()) {
            return null;
        }
        int nextLine = nextExecutableLineIndexInCurrentBuffer();
        if (nextLine < 0) {
            return null;
        }
        GameContext context = debugSession.getGameContext();
        CommandInvocationPredictor.Preview preview = CommandInvocationPredictor.preview(
                debugHighlightWindow.buffer.line(nextLine),
                context.storage(), context.scoreboard(), context.entities(),
                debugSession.getSourceSnapshot(), debugSession::resolveEntityTypeTag,
                context.blocks(), debugSession::resolveBlockTag, debugSession::resolvePredicate,
                context.teams(), context.dimensions(), debugSession::resolveItemTag);
        StopInfo stop = debugSession.getStopInfo().orElseThrow();
        return new NextInlineCommandPreview(nextLine,
                new SourceLocation(stop.location().source(), nextLine + 1), preview);
    }

    private static boolean isMultiBranchFunctionCallPreview(
            CommandInvocationPredictor.Preview preview) {
        return preview.invokesFunction() && !preview.containsFunctionCondition()
                && preview.functionCallBranches() > 1;
    }

    private record NextInlineCommandPreview(int lineIndex, SourceLocation location,
                                            CommandInvocationPredictor.Preview preview) {
    }

    private void handleDebugCallStepPrompt(KeyEvent key) {
        boolean branchPrompt = debugBranchCallPromptActive;
        if (key.isCtrl('g') || key.kind() == KeyEvent.Kind.ESCAPE) {
            debugCallStepPromptActive = false;
            debugBranchCallPromptActive = false;
            restoreDebugPreview();
            if (branchPrompt) {
                debugContinueCommand();
                return;
            }
            message = EditorLocalization.t("Cancelled");
            return;
        }
        if (key.isCtrl('c')) {
            debugCallStepPromptActive = false;
            debugBranchCallPromptActive = false;
            restoreDebugPreview();
            mode = InputMode.PREFIX_C_C;
            message = "";
            return;
        }
        if (isPlainCharacter(key, 'i') || key.isCtrl('i') || isPlainCharacter(key, '\t')) {
            debugCallStepPromptActive = false;
            debugBranchCallPromptActive = false;
            if (branchPrompt) {
                performDebugStep(true);
            } else {
                debugStepIntoCommand();
            }
            return;
        }
        if (isPlainCharacter(key, 's') || key.isCtrl('s')) {
            debugCallStepPromptActive = false;
            debugBranchCallPromptActive = false;
            performDebugStep(false);
            return;
        }
        if (isDebugStepPromptNavigationKey(key)) {
            handleNormalKey(key);
            if (debugCallStepPromptActive && mode == InputMode.NORMAL) {
                message = currentDebugCallStepPromptMessage();
            }
            return;
        }
        message = currentDebugCallStepPromptMessage();
    }

    private String currentDebugCallStepPromptMessage() {
        if (debugBranchCallPromptActive && debugSession != null) {
            StopInfo stop = debugSession.getStopInfo().orElse(null);
            if (stop != null && stop.branchCall() != null) {
                return branchCallPromptMessage(stop.branchCall());
            }
        }
        return EditorLocalization.t(DEBUG_CALL_STEP_PROMPT_MESSAGE);
    }

    private static boolean isDebugStepPromptNavigationKey(KeyEvent key) {
        return switch (key.kind()) {
            case UP, DOWN, LEFT, RIGHT, HOME, END, PAGE_UP, PAGE_DOWN, ENTER -> true;
            case CTRL -> "npfbaev".indexOf(key.codePoint()) >= 0;
            default -> false;
        };
    }

    private int nextExecutableLineIndexInCurrentBuffer() {
        if (debugHighlightWindow == null || !debugHighlightWindow.buffer.isMcFunction()) return -1;
        int start = debugHighlightWindow.lineIndex;
        if (!debugSession.isPausedBeforeCommand()) start++;
        for (int line = Math.max(0, start); line < debugHighlightWindow.buffer.lineCount(); line++) {
            String text = debugHighlightWindow.buffer.line(line).strip();
            if (text.isEmpty() || text.startsWith("#")) continue;
            return line;
        }
        return -1;
    }

    /** 在下一行执行前，用只读预演把 execute 条件步骤树暂时显示在该行下面。 */
    private void showDebugPreview(int lineIndex, List<ExecuteTrace> traces) {
        EditorWindow window = debugHighlightWindow;
        if (window == null || window.buffer.path().isEmpty()) return;
        debugPreviewPreviousWindow = window;
        debugPreviewPreviousLine = debugHighlightLine;
        window.lineIndex = lineIndex;
        window.charOffset = 0;
        window.goalColumn = -1;
        window.leftColumn = 0;
        debugHighlightLine = lineIndex;
        SourceLineKey key = new SourceLineKey(window.buffer.path().orElseThrow(), lineIndex);
        debugLineSummaries.put(key, List.of(EditorLocalization.t("execute condition preview (read-only, not executed yet)")));
        debugLineExecuteTraces.put(key, traces);
        rebuildDebugStorageTree();
        ensureCursorVisible(window);
    }

    private void restoreDebugPreview() {
        EditorWindow window = debugPreviewPreviousWindow;
        if (window == null) return;
        int previewLine = debugHighlightLine;
        if (window.buffer.path().isPresent()) {
            SourceLineKey previewKey = new SourceLineKey(window.buffer.path().orElseThrow(), previewLine);
            debugLineSummaries.remove(previewKey);
            debugLineExecuteTraces.remove(previewKey);
        }
        debugHighlightWindow = window;
        debugHighlightLine = debugPreviewPreviousLine;
        window.lineIndex = debugPreviewPreviousLine;
        debugPreviewPreviousWindow = null;
        debugPreviewPreviousLine = -1;
        rebuildDebugStorageTree();
        ensureCursorVisible(window);
    }

    /** 预判下一次 C-c s 会执行到的下一可执行行是否包含函数调用。 */
    private boolean nextExecutedLineInvokesFunction() {
        if (!debugSession.getStopInfo().isPresent() || debugHighlightWindow == null
                || !debugHighlightWindow.buffer.isMcFunction()) {
            return false;
        }
        StopInfo stop = debugSession.getStopInfo().orElseThrow();
        int start = debugHighlightWindow.lineIndex;
        boolean beforeCommand = debugSession.isPausedBeforeCommand();
        if (!beforeCommand) {
            start++;
        }
        Boolean sameFrame = nextExecutableLineCallsFunction(debugHighlightWindow.buffer, start);
        if (sameFrame != null) {
            return sameFrame;
        }
        if (!beforeCommand) {
            // 已经停在被调函数最后一行：下一条可能执行的是调用者函数里调用行之后的代码。
            int parentDepth = stop.depth() - 1;
            for (int i = 1; i < stop.stackTrace().size(); i++) {
                var frame = stop.stackTrace().get(i);
                if (frame.depth() != parentDepth) continue;
                Path parentFile = resolveDebugSource(frame.source());
                if (parentFile == null) continue;
                try {
                    Boolean parent = nextExecutableLineCallsFunction(EditorBuffer.open(parentFile), frame.line());
                    if (parent != null) return parent;
                } catch (RuntimeException | java.io.IOException ignored) {
                    // 调用者文件无法读取时不做预判
                }
            }
        }
        return false;
    }

    /** 返回 null 表示后面没有可执行行（可能已到函数末尾，需要查看调用者）。 */
    private Boolean nextExecutableLineCallsFunction(EditorBuffer buffer, int start) {
        for (int line = Math.max(0, start); line < buffer.lineCount(); line++) {
            String text = buffer.line(line).strip();
            if (text.isEmpty() || text.startsWith("#")) continue;
            GameContext context = debugSession.getGameContext();
            return CommandInvocationPredictor.willInvokeFunction(text,
                    context.storage(), context.scoreboard(), context.entities(),
                    debugSession.getSourceSnapshot(), debugSession::resolveEntityTypeTag,
                    context.blocks(), debugSession::resolveBlockTag, debugSession::resolvePredicate,
                    context.teams(), context.dimensions(), debugSession::resolveItemTag);
        }
        return null;
    }

    /** C-c C-n：调试暂停时继续执行直到下一个断点或结束；无暂停行时高亮立即消失。 */
    private void debugStepIntoCommand() {
        processDebugEvents();
        if (debugSession == null) {
            message = EditorLocalization.t("No active debug session");
            return;
        }
        if (debugSession.getState() != DebugState.PAUSED) {
            message = debugSession.getState() == DebugState.RUNNING
                    ? "Program is running" : "No active debug session";
            return;
        }
        if (debugSession.getStopInfo().map(StopInfo::atBranchCall).orElse(false)) {
            performDebugStep(true);
            return;
        }
        NextInlineCommandPreview nextPreview = nextInlineCommandPreview();
        if (nextPreview != null && !debugSession.isFunctionBranchStepping()
                && isMultiBranchFunctionCallPreview(nextPreview.preview())) {
            performFunctionBranchStep(nextPreview.location());
            return;
        }
        performDebugStep(true);
    }

    /** C-c C-n：调试暂停时继续执行直到下一个断点或结束；无暂停行时高亮立即消失。 */
    private void debugContinueCommand() {
        processDebugEvents();
        if (debugSession == null) {
            message = EditorLocalization.t("No active debug session");
            return;
        }
        if (debugSession.getState() != DebugState.PAUSED) {
            message = debugSession.getState() == DebugState.RUNNING
                    ? "Program is running" : "No active debug session";
            return;
        }
        try {
            debugSession.resume();
            debugPhase = "running";
            clearDebugHighlight();
            clearDebugSummaries();
            message = EditorLocalization.t("Continuing execution...");
            refreshDebugReport();
        } catch (RuntimeException exception) {
            message = EditorLocalization.t("Debug error: %s", detailOf(exception));
        }
    }

    private boolean debugSessionActive() {
        return debugSession != null && debugSession.getState() != DebugState.TERMINATED;
    }

    private void clearDebugSummaries() {
        debugLineSummaries.clear();
        debugLineMutations.clear();
        debugLineExecuteTraces.clear();
        debugTreeMutations.clear();
        debugTraceFiles.clear();
        pendingDebugOutputs.clear();
    }

    private boolean blockedByDebugSession() {
        if (debugSessionActive()) {
            message = EditorLocalization.t("Cannot edit while debugging; continue to completion or press C-c C-q");
            return true;
        }
        if (serverSimulationPhase != ServerSimulationPhase.IDLE) {
            message = EditorLocalization.t("Cannot edit while a simulation is running");
            return true;
        }
        return false;
    }

    /** 当前是否处于 C-c C-d 打开的简单调试模式。 */
    public boolean isDebugMode() {
        return debugMode;
    }

    /** 当前游戏上下文时钟；持续数据包运行期间由后台线程推进，读取必须可见。 */
    long gameTicks() {
        return gameContext.gameTicks();
    }

    private SimulationOptions simulationOptions() {
        return SimulationOptions.defaults();
    }

    /** 供调试 UI 测试观察异步会话状态；正常关闭或完成后为 null。 */
    DebugSession debugSession() {
        return debugSession;
    }

    /** mode line 左端的 Vim 风格模式徽标：普通为 NORMAL、调试为 DEBUG、目录列表为 DIRED。 */
    String modeBadge() {
        return modeBadge(selected);
    }

    String modeBadge(EditorWindow window) {
        if (window.buffer.isDirectoryListing()) {
            return EditorLocalization.t("-- DIRED --");
        }
        return debugMode ? EditorLocalization.t("-- DEBUG --") : EditorLocalization.t("-- NORMAL --");
    }
    /**
     * C-x space：仅在访问 .mcfunction 文件时，在当前行设置或清除断点。
     * 其他缓冲区的调试操作一律拒绝。
     */
    private void toggleBreakpointAtCurrentLine() {
        if (!selected.buffer.isMcFunction()) {
            message = EditorLocalization.t("Breakpoints are only supported in .mcfunction files");
            return;
        }
        Path file = selected.buffer.path().orElseThrow();
        int lineNumber = selected.lineIndex + 1;
        boolean added = breakpoints.toggle(file, lineNumber);
        syncBreakpointWithDebugSession(file, lineNumber, added);
        message = (added
                ? EditorLocalization.t("Breakpoint set at %s:%d", selected.buffer.displayName(), lineNumber)
                : EditorLocalization.t("Breakpoint cleared at %s:%d", selected.buffer.displayName(), lineNumber));
    }

    /** 跟随光标所在的函数名/函数标签链接（快捷键 C-c g）。 */
    private void followFunctionLink() {
        if (debugStorageTreeNavigationActive()) {
            String entityUuid = selectedDebugTreeLinkTarget();
            if (entityUuid != null && !entityUuid.isBlank()) {
                jumpToDebugEntity(entityUuid);
                return;
            }
            if (debugStorageTree.entityTellrawCommandByPath(debugTreeSelectedPath) != null) {
                sendSelectedDebugEntityTellraw();
                return;
            }
        }
        if (debugSessionActive()) {
            message = EditorLocalization.t("Cannot follow function links while debugging; finish or press C-c C-q");
            return;
        }
        FunctionLinkAtCursor link = functionLinkAtCursor();
        if (link == null) {
            message = EditorLocalization.t("No function link at cursor");
            return;
        }
        if (link.target() == null) {
            message = EditorLocalization.t("Function not found: %s", link.token());
            return;
        }
        Path source = selected.buffer.path().orElseThrow();
        String sourceText = source.toAbsolutePath().normalize().toString();
        String targetText = link.target().toAbsolutePath().normalize().toString();
        if (openFile(targetText)) {
            ensureCursorVisible(selected);
            rememberFindFileHistory(sourceText);
            rememberFindFileHistory(targetText);
            message = EditorLocalization.t("Jumped to function: %s", link.token());
        }
    }

    private String selectedDebugTreeLinkTarget() {
        List<DebugStorageTree.Row> rows = debugStorageTreeAllRows();
        int selectedIndex = selectedDebugTreeRowIndex();
        if (selectedIndex < 0 || selectedIndex >= rows.size()) {
            return null;
        }
        return rows.get(selectedIndex).linkTarget();
    }

    /** 从 execute 调用者 UUID 超链接跳到游戏上下文实体树中的对应条目。 */
    private void jumpToDebugEntity(String uuid) {
        String entityPath = debugStorageTree.entityPathByUuid(uuid);
        if (entityPath == null) {
            message = EditorLocalization.t("Entity not found in debug tree: %s", uuid);
            return;
        }
        List<String> path = debugStorageTree.pathFromRoot(entityPath);
        if (path.size() > 1) {
            debugTreeExpanded.addAll(path.subList(0, path.size() - 1));
        }
        debugTreeSelectedPath = entityPath;
        ensureDebugTreeSelectionVisible();
        if (debugHighlightWindow != null) {
            ensureCursorVisible(debugHighlightWindow);
        }
        message = EditorLocalization.t("Jumped to entity: %s", uuid);
    }

    /** 已选中游戏上下文树中显示 UUID 的顶层实体节点时按 C-c g，通过调试服务端发送可点击传送的 tellraw。 */
    private void sendSelectedDebugEntityTellraw() {
        if (!debugStorageTreeNavigationActive()) {
            return;
        }
        String command = debugStorageTree.entityTellrawCommandByPath(debugTreeSelectedPath);
        if (command == null) {
            return;
        }
        MinecraftServerLifecycle lifecycle = serverLifecycle;
        if (lifecycle == null || lifecycle.status() != MinecraftServerStatus.RUNNING) {
            message = EditorLocalization.t("Minecraft server is not running");
            return;
        }
        try {
            mirrorDebugServerCommand(command);
        } catch (IOException exception) {
            message = EditorLocalization.t(
                    "Unable to execute entity tellraw: %s", detailOf(exception));
        }
    }

    private record FunctionLinkAtCursor(String token, Path target, int startOffset, int endOffset) {
    }

    /** 返回光标处的函数链接 token 及解析目标；不在函数名上时返回 null。 */
    private FunctionLinkAtCursor functionLinkAtCursor() {
        if (selected.buffer.path().isEmpty()) return null;
        String line = selected.buffer.line(selected.lineIndex);
        int[] styles = McFunctionHighlighter.highlight(line);
        int offset = selected.charOffset;
        if (offset >= styles.length) offset = styles.length - 1;
        if (offset < 0 || styles[offset] != McFunctionHighlighter.FUNCTION_NAME) return null;
        int start = offset;
        int end = offset + 1;
        while (start > 0 && styles[start - 1] == McFunctionHighlighter.FUNCTION_NAME) start--;
        while (end < styles.length && styles[end] == McFunctionHighlighter.FUNCTION_NAME) end++;
        String token = line.substring(start, end);
        Path source = selected.buffer.path().orElseThrow();
        Path target;
        if (isEntityTypeTagReference(line, start)) {
            target = FunctionLinks.resolveEntityTypeTag(source, debugPackRoot, token).orElse(null);
        } else if (isPredicateReference(line, start)) {
            target = FunctionLinks.resolvePredicate(source, debugPackRoot, token).orElse(null);
        } else if (isBlockTagReference(line, start)) {
            target = FunctionLinks.resolveBlockTag(source, debugPackRoot, token).orElse(null);
        } else {
            target = FunctionLinks.resolve(source, debugPackRoot, token).orElse(null);
        }
        return new FunctionLinkAtCursor(token, target, start, end);
    }

    /** 判断函数名高亮 token 是否是选择器参数 type=#... / type=!#... 中的实体类型标签引用。 */
    private static boolean isEntityTypeTagReference(String line, int tokenStart) {
        int index = tokenStart - 1;
        if (index >= 0 && line.charAt(index) == '!') index--;
        while (index >= 0 && Character.isWhitespace(line.charAt(index))) index--;
        if (index < 0 || line.charAt(index) != '=') return false;
        index--;
        while (index >= 0 && Character.isWhitespace(line.charAt(index))) index--;
        int wordEnd = index + 1;
        while (index >= 0 && Character.isLetterOrDigit(line.charAt(index))) index--;
        return line.substring(index + 1, wordEnd).equals("type");
    }

    /** 判断函数名高亮 token 是否是 execute if/unless predicate 后的谓词 ID。 */
    private static boolean isPredicateReference(String line, int tokenStart) {
        int index = tokenStart - 1;
        while (index >= 0 && Character.isWhitespace(line.charAt(index))) index--;
        if (index < 0) return false;
        int end = index + 1;
        while (index >= 0 && (Character.isLetterOrDigit(line.charAt(index))
                || line.charAt(index) == '_')) {
            index--;
        }
        return line.substring(index + 1, end).equals("predicate");
    }

    /** 判断函数名高亮 token 是否是 execute if/unless block <pos> 后的方块标签引用。 */
    private static boolean isBlockTagReference(String line, int tokenStart) {
        if (tokenStart <= 0 || tokenStart >= line.length() || line.charAt(tokenStart) != '#') {
            return false;
        }
        int index = tokenStart;
        for (int token = 0; token < 3; token++) {
            index = skipWhitespaceBackwards(line, index);
            if (index < 0) return false;
            int end = index + 1;
            while (index >= 0 && !Character.isWhitespace(line.charAt(index))) index--;
            if (end <= index + 1) return false;
        }
        index = skipWhitespaceBackwards(line, index + 1);
        if (index < 0) return false;
        int blockEnd = index + 1;
        while (index >= 0 && Character.isLetterOrDigit(line.charAt(index))) index--;
        if (!line.substring(index + 1, blockEnd).equals("block")) return false;
        index = skipWhitespaceBackwards(line, index + 1);
        if (index < 0) return false;
        int conditionEnd = index + 1;
        while (index >= 0 && Character.isLetterOrDigit(line.charAt(index))) index--;
        String condition = line.substring(index + 1, conditionEnd);
        return condition.equals("if") || condition.equals("unless");
    }

    /** 从 index 前一个字符开始向前跳过空白，返回最后一个非空白字符下标；没有时返回 -1。 */
    private static int skipWhitespaceBackwards(String line, int index) {
        index--;
        while (index >= 0 && Character.isWhitespace(line.charAt(index))) index--;
        return index;
    }

    /**
     * 主循环定时调用：光标在出错行停留后显示诊断卡片；没有诊断时继续原有的函数链接预览逻辑。
     * 诊断优先于函数链接预览，避免两张卡片同时覆盖代码。
     */
    public void tickHover(long nowMillis) {
        if (updateDiagnosticHover(nowMillis)) {
            clearHoverPreview();
            return;
        }
        if (mode != InputMode.NORMAL || !selected.buffer.isMcFunction()) {
            clearHoverPreview();
            return;
        }
        if (debugSession != null && debugSession.getState() != DebugState.PAUSED) {
            clearHoverPreview();
            return;
        }
        String line = selected.buffer.line(selected.lineIndex);
        int marker = leadingMacroMarkerOffset(line);
        if (marker >= 0 && selected.charOffset == marker) {
            Path file = selected.buffer.path()
                    .map(path -> path.toAbsolutePath().normalize()).orElse(null);
            NbtCompound arguments = file == null ? null : lastMacroArguments(file);
            if (arguments == null) {
                clearHoverPreview();
                return;
            }
            String key = "macro|" + file + "|" + selected.lineIndex + "|"
                    + selected.buffer.contentVersion() + "|" + arguments.toSnbt();
            if (!key.equals(hoverPendingKey)) {
                hoverPendingKey = key;
                hoverPendingSinceMillis = nowMillis;
                hoverPreview = null;
                macroHoverPreview = null;
                return;
            }
            if (macroHoverPreview != null) return;
            if (nowMillis - hoverPendingSinceMillis < HOVER_PREVIEW_DELAY_MILLIS) return;
            try {
                String expanded = FunctionSimulator.expandMacroLine(file.toString(), line, arguments);
                if (expanded.equals(line)) {
                    clearHoverPreview();
                    return;
                }
                macroHoverPreview = new MacroHoverPreview(file, selected.lineIndex, expanded);
                hoverPreview = null;
                tutorialTick();
            } catch (RuntimeException exception) {
                clearHoverPreview();
            }
            return;
        }
        macroHoverPreview = null;
        if (debugSessionActive()) {
            clearHoverPreview();
            return;
        }
        FunctionLinkAtCursor link = functionLinkAtCursor();
        if (link == null || link.target() == null) {
            clearHoverPreview();
            return;
        }
        String key = link.target().toAbsolutePath().normalize() + "|" + link.token();
        if (!key.equals(hoverPendingKey)) {
            hoverPendingKey = key;
            hoverPendingSinceMillis = nowMillis;
            hoverPreview = null;
            macroHoverPreview = null;
            return;
        }
        if (hoverPreview != null) return;
        if (nowMillis - hoverPendingSinceMillis < HOVER_PREVIEW_DELAY_MILLIS) return;
        try {
            List<String> lines = Files.readAllLines(link.target(), java.nio.charset.StandardCharsets.UTF_8);
            if (!lines.isEmpty() && lines.getFirst().startsWith("\uFEFF")) {
                lines.set(0, lines.getFirst().substring(1));
            }
            hoverPreview = new HoverPreview(link.token(), link.target(), List.copyOf(lines));
            tutorialTick();
        } catch (IOException | RuntimeException exception) {
            clearHoverPreview();
        }
    }

    private static int leadingMacroMarkerOffset(String line) {
        int index = 0;
        while (index < line.length()
                && (line.charAt(index) == ' ' || line.charAt(index) == '\t')) {
            index++;
        }
        return index < line.length() && line.charAt(index) == '$' ? index : -1;
    }

    private NbtCompound lastMacroArguments(Path file) {
        NbtCompound arguments = lastMacroArgumentsByFile.get(file);
        return arguments == null ? null : arguments.copy();
    }

    private void mergeMacroArguments(Map<Path, NbtCompound> arguments) {
        if (arguments == null) return;
        for (Map.Entry<Path, NbtCompound> entry : arguments.entrySet()) {
            lastMacroArgumentsByFile.put(entry.getKey().toAbsolutePath().normalize(),
                    entry.getValue().copy());
        }
    }

    /** @return 当前行是否有诊断（包括等待停留、按 Esc 抑制或卡片已显示），用于阻止函数预览抢占。 */
    private boolean updateDiagnosticHover(long nowMillis) {
        if (mode != InputMode.NORMAL || !selected.buffer.isMcFunction()) {
            clearDiagnosticCard();
            return false;
        }
        String context = diagnosticContextKey();
        String lineKey = diagnosticLineKey();
        if (diagnosticDismissedKey != null && !diagnosticDismissedKey.equals(lineKey)) {
            diagnosticDismissedKey = null;
        }
        if (diagnosticCard != null) {
            return true;
        }
        if (lineKey.equals(diagnosticDismissedKey)) {
            return true;
        }
        if (!context.equals(diagnosticPendingKey)) {
            diagnosticPendingKey = context;
            diagnosticPendingSinceMillis = nowMillis;
            return false;
        }
        if (nowMillis - diagnosticPendingSinceMillis < DIAGNOSTIC_CARD_DELAY_MILLIS) {
            return false;
        }
        List<EditorDiagnostic> diagnostics = diagnosticsOnCurrentLine();
        if (diagnostics.isEmpty()) {
            return false;
        }
        diagnosticCard = chooseDiagnostic(diagnostics, selected.buffer.line(selected.lineIndex),
                selected.charOffset);
        return true;
    }

    /** C-c ! 或 M-x show-diagnostic：在当前出错行打开悬浮诊断卡片。 */
    private void showDiagnosticAtPoint() {
        clearHoverPreview();
        clearDiagnosticCard();
        if (!selected.buffer.isMcFunction()) {
            message = EditorLocalization.t("Diagnostics are only supported in .mcfunction files");
            return;
        }
        List<EditorDiagnostic> diagnostics = diagnosticsOnCurrentLine();
        if (diagnostics.isEmpty()) {
            message = EditorLocalization.t("No diagnostic on this line");
            return;
        }
        diagnosticCard = chooseDiagnostic(diagnostics, selected.buffer.line(selected.lineIndex),
                selected.charOffset);
        diagnosticDismissedKey = null;
        message = "";
    }

    EditorDiagnostic diagnosticCard() {
        return diagnosticCard;
    }

    private List<EditorDiagnostic> diagnosticsOnCurrentLine() {
        List<EditorDiagnostic> diagnostics = diagnosticsFor(selected.buffer);
        int lineNumber = selected.lineIndex + 1;
        if (diagnostics.isEmpty()) {
            return List.of();
        }
        List<EditorDiagnostic> onLine = new ArrayList<>();
        for (EditorDiagnostic diagnostic : diagnostics) {
            if (diagnostic.line() == lineNumber) {
                onLine.add(diagnostic);
            }
        }
        return onLine;
    }

    private EditorDiagnostic chooseDiagnostic(List<EditorDiagnostic> diagnostics, String sourceLine,
                                              int cursorCharOffset) {
        EditorDiagnostic best = diagnostics.getFirst();
        int bestDistance = Integer.MAX_VALUE;
        for (EditorDiagnostic diagnostic : diagnostics) {
            int errorOffset = charOffsetForDiagnosticColumn(sourceLine, diagnostic.column());
            int distance = Math.abs(errorOffset - cursorCharOffset);
            if (distance < bestDistance) {
                best = diagnostic;
                bestDistance = distance;
            }
        }
        return best;
    }

    private static int charOffsetForDiagnosticColumn(String line, int column) {
        if (column <= 0) {
            return 0;
        }
        int target = column - 1;
        int index = 0;
        int seen = 0;
        while (index < line.length() && seen < target) {
            index += Character.charCount(line.codePointAt(index));
            seen++;
        }
        return index;
    }

    private String diagnosticContextKey() {
        EditorBuffer buffer = selected.buffer;
        return System.identityHashCode(selected) + ":" + System.identityHashCode(buffer)
                + ":" + buffer.contentVersion() + ":" + selected.lineIndex + ":" + selected.charOffset;
    }

    /** Esc 抑制自动重开时按“窗口 + 缓冲区内容 + 行”判断，同一行内移动光标不会解除抑制。 */
    private String diagnosticLineKey() {
        EditorBuffer buffer = selected.buffer;
        return System.identityHashCode(selected) + ":" + System.identityHashCode(buffer)
                + ":" + buffer.contentVersion() + ":" + selected.lineIndex;
    }

    private List<EditorDiagnostic> diagnosticsFor(EditorBuffer buffer) {
        if (!buffer.isMcFunction()) {
            return List.of();
        }
        if (diagnosticCacheBuffer != buffer || diagnosticCacheVersion != buffer.contentVersion()) {
            diagnosticCache = CommandDiagnostics.parse(buffer);
            diagnosticCacheBuffer = buffer;
            diagnosticCacheVersion = buffer.contentVersion();
        }
        if (runtimeFailures.isEmpty() || buffer.path().isEmpty()) {
            return diagnosticCache;
        }
        Path source = buffer.path().orElseThrow().toAbsolutePath().normalize();
        String content = buffer.content();
        List<EditorDiagnostic> result = new ArrayList<>(diagnosticCache);
        for (RuntimeFailure failure : runtimeFailures) {
            if (!failure.source().equals(source)
                    || !failure.sourceContent().equals(content)
                    || failure.line() < 1 || failure.line() > buffer.lineCount()
                    || diagnosticCache.stream()
                    .anyMatch(diagnostic -> diagnostic.line() == failure.line())) {
                continue;
            }
            result.add(CommandDiagnostics.runtime(buffer.line(failure.line() - 1),
                    failure.line(), failure.message()));
        }
        result.sort((left, right) -> left.line() != right.line()
                ? Integer.compare(left.line(), right.line())
                : Integer.compare(left.column(), right.column()));
        return List.copyOf(result);
    }

    /** 该窗口的某逻辑行（0 起始）是否存在解析、参数或运行期错误。 */
    boolean hasDiagnosticAt(EditorWindow window, int zeroBasedLineIndex) {
        if (window == null || !window.buffer.isMcFunction()) {
            return false;
        }
        int lineNumber = zeroBasedLineIndex + 1;
        for (EditorDiagnostic diagnostic : diagnosticsFor(window.buffer)) {
            if (diagnostic.line() == lineNumber) {
                return true;
            }
        }
        return false;
    }

    /** 用最近一次普通模拟的运行期错误替换旧快照；解析错误由当前缓冲区实时解析。 */
    private void replaceRuntimeFailures(List<SimulationRunner.SimulationError> errors) {
        runtimeFailures.clear();
        Map<Path, String> sourceContents = new HashMap<>();
        for (SimulationRunner.SimulationError error : errors) {
            Path source;
            try {
                source = Path.of(error.source()).toAbsolutePath().normalize();
            } catch (InvalidPathException exception) {
                continue;
            }
            String content = sourceContents.computeIfAbsent(source, this::sourceTextFor);
            if (content != null) {
                runtimeFailures.add(new RuntimeFailure(source, content,
                        error.line(), error.message()));
            }
        }
    }

    /** 记录一个运行期错误的失败文件快照；缓冲区内容改动后旧诊断自动失效。 */
    private void addRuntimeFailure(String source, int line, String message) {
        Path path;
        try {
            path = Path.of(source).toAbsolutePath().normalize();
        } catch (InvalidPathException exception) {
            return;
        }
        String content = sourceTextFor(path);
        if (content == null) {
            return;
        }
        for (RuntimeFailure existing : runtimeFailures) {
            if (existing.source().equals(path) && existing.line() == line
                    && existing.sourceContent().equals(content)
                    && java.util.Objects.equals(existing.message(), message)) {
                return;
            }
        }
        runtimeFailures.add(new RuntimeFailure(path, content, line, message));
    }

    private String sourceTextFor(Path normalized) {
        for (EditorWindow window : windows()) {
            if (window.buffer.path().filter(normalized::equals).isPresent()) {
                return window.buffer.content();
            }
        }
        try {
            String text = Files.readString(normalized, java.nio.charset.StandardCharsets.UTF_8);
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
            return text.replace("\r\n", "\n").replace('\r', '\n');
        } catch (IOException | RuntimeException exception) {
            return null;
        }
    }

    private void clearDiagnosticCard() {
        diagnosticPendingKey = null;
        diagnosticPendingSinceMillis = 0;
        diagnosticCard = null;
    }

    HoverPreview hoverPreview() {
        return hoverPreview;
    }

    MacroHoverPreview macroHoverPreview() {
        return macroHoverPreview;
    }

    /** 当前选中窗口中正在反色预览的宏行展开文本；没有预览时返回 null。 */
    String macroHoverText(EditorWindow window, int bufferLine) {
        MacroHoverPreview preview = macroHoverPreview;
        if (preview == null || window != selected || bufferLine != preview.lineIndex()) {
            return null;
        }
        boolean matches = window.buffer.path()
                .map(path -> path.toAbsolutePath().normalize().equals(preview.file()))
                .orElse(false);
        return matches ? preview.text() : null;
    }

    private void clearHoverPreview() {
        hoverPendingKey = null;
        hoverPendingSinceMillis = 0;
        hoverPreview = null;
        macroHoverPreview = null;
    }
    private void syncBreakpointWithDebugSession(Path file, int lineNumber, boolean added) {
        if (debugSession == null || debugSession.getState() == DebugState.TERMINATED) {
            return;
        }
        DebugBreakpointKey key = new DebugBreakpointKey(file, lineNumber);
        try {
            if (added) {
                Breakpoint breakpoint = debugSession.addBreakpoint(file.toString(), lineNumber);
                debugBreakpointIds.put(key, breakpoint.id());
            } else {
                Long id = debugBreakpointIds.remove(key);
                if (id != null) {
                    debugSession.removeBreakpoint(id);
                }
            }
        } catch (RuntimeException ignored) {
            // 会话可能刚好结束；下一次运行会再次从 BreakpointRegistry 同步。
        }
    }

    /** 当前缓冲区是否支持断点（即是否为普通 .mcfunction 文件）。 */
    public boolean supportsBreakpoints() {
        return selected.buffer.isMcFunction();
    }

    /** 查询当前 .mcfunction 缓冲区的某个逻辑行（0 起始）是否有断点。 */
    public boolean hasBreakpointAt(int zeroBasedLineIndex) {
        return hasBreakpointAt(selected, zeroBasedLineIndex);
    }

    /** 查询任意窗口中窗口缓冲区某个逻辑行的断点，供渲染器按窗口读取。 */
    boolean hasBreakpointAt(EditorWindow window, int zeroBasedLineIndex) {
        if (!window.buffer.isMcFunction() || window.buffer.path().isEmpty()) {
            return false;
        }
        return breakpoints.contains(window.buffer.path().orElseThrow(), zeroBasedLineIndex + 1);
    }

    private void handleMinibufferKey(KeyEvent key) {
        if (key.kind() == KeyEvent.Kind.CHARACTER && key.codePoint() == '\t') {
            if (minibufferAction == MinibufferAction.FIND_FILE
                    || minibufferAction == MinibufferAction.WRITE_FILE) {
                completeMinibufferFileName();
            } else if (minibufferAction == MinibufferAction.EXTENDED_COMMAND) {
                completeExtendedCommand();
            }
            return;
        }
        resetCompletionState();
        // 取消 echo area 中上一次 TAB 留下的补全提示，恢复显示 minibuffer prompt 和输入。
        message = "";
        switch (key.kind()) {
            case CTRL -> {
                switch (key.codePoint()) {
                    case 'g' -> cancelMinibuffer();
                    case 'a' -> minibufferCursor = 0;
                    case 'e' -> minibufferCursor = minibuffer.length();
                    case 'b' -> moveMinibufferBackward();
                    case 'f' -> moveMinibufferForward();
                    case 'p' -> {
                        if (minibufferAction == MinibufferAction.FIND_FILE) navigateFindFileHistory(-1);
                        else if (minibufferAction == MinibufferAction.EXTENDED_COMMAND) {
                            navigateExtendedCommandHistory(-1);
                        }
                    }
                    case 'n' -> {
                        if (minibufferAction == MinibufferAction.FIND_FILE) navigateFindFileHistory(1);
                        else if (minibufferAction == MinibufferAction.EXTENDED_COMMAND) {
                            navigateExtendedCommandHistory(1);
                        }
                    }
                    default -> {
                    }
                }
            }
            case ESCAPE -> cancelMinibuffer();
            case ENTER -> submitMinibuffer();
            case BACKSPACE -> backspaceMinibuffer();
            case DELETE -> deleteMinibufferAtCursor();
            case LEFT -> moveMinibufferBackward();
            case RIGHT -> moveMinibufferForward();
            case HOME -> minibufferCursor = 0;
            case END -> minibufferCursor = minibuffer.length();
            case CHARACTER -> {
                if (key.codePoint() >= 32) {
                    String text = new String(Character.toChars(key.codePoint()));
                    minibuffer.insert(minibufferCursor, text);
                    minibufferCursor += text.length();
                }
            }
            default -> {
            }
        }
    }

    private void beginMinibuffer(String newPrompt) {
        beginMinibuffer(newPrompt, MinibufferAction.FIND_FILE, "");
    }

    /** C-x C-f：默认预填当前文件完整路径（scratch 则预填工作目录），并准备历史浏览。 */
    private void beginFindFileMinibuffer() {
        String initial = selected.buffer.path().map(Path::toString)
                .orElseGet(() -> Path.of("").toAbsolutePath().normalize().toString() + java.io.File.separator);
        beginMinibuffer(EditorLocalization.t("Find file: "), MinibufferAction.FIND_FILE, initial);
        findFileHistoryDraft = initial;
        findFileHistoryIndex = -1;
    }

    private void beginMinibuffer(String newPrompt, MinibufferAction action, String initialText) {
        mode = InputMode.MINIBUFFER;
        prompt = newPrompt;
        minibufferAction = action;
        minibuffer.setLength(0);
        minibuffer.append(initialText == null ? "" : initialText);
        minibufferCursor = minibuffer.length();
        message = "";
        resetCompletionState();
        findFileHistoryIndex = -1;
    }

    /** direction=-1 是 C-p 翻到更旧历史，+1 是 C-n 翻回较新的历史/当前草稿。 */
    private void navigateFindFileHistory(int direction) {
        if (findFileHistory.isEmpty()) return;
        if (findFileHistoryIndex == -1) {
            if (direction > 0) return;
            findFileHistoryDraft = minibuffer.toString();
        }
        int step = -direction;
        int currentIndex = findFileHistoryIndex;
        String current = currentIndex == -1 ? findFileHistoryDraft : findFileHistory.get(currentIndex);
        int candidate = (currentIndex == -1 ? -1 : currentIndex) + step;
        while (candidate >= -1 && candidate < findFileHistory.size()) {
            String text = candidate == -1 ? findFileHistoryDraft : findFileHistory.get(candidate);
            if (!sameHistoryPath(text, current)) {
                findFileHistoryIndex = candidate;
                minibuffer.setLength(0);
                minibuffer.append(text == null ? "" : text);
                minibufferCursor = minibuffer.length();
                resetCompletionState();
                return;
            }
            candidate += step;
        }
    }

    private void rememberFindFileHistory(String input) {
        if (input == null || input.isBlank()) return;
        // 规范化后相同的路径只保留一份；新提交的移到最前，避免相邻历史项重复。
        findFileHistory.removeIf(existing -> sameHistoryPath(existing, input));
        findFileHistory.addFirst(input);
        if (findFileHistory.size() > 100) findFileHistory.removeLast();
    }

    /** 当前会话的 Find file 路径历史快照，供测试与诊断使用。 */
    java.util.List<String> findFileHistorySnapshot() {
        return List.copyOf(findFileHistory);
    }

    private static boolean sameHistoryPath(String first, String second) {
        if (Objects.equals(first, second)) return true;
        if (first == null || second == null) return false;
        try {
            return resolveInputPath(first).equals(resolveInputPath(second));
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private void cancelMinibuffer() {
        if (minibufferAction == MinibufferAction.SERVER_START_EULA) {
            pendingServerStartAction = null;
        }
        mode = InputMode.NORMAL;
        prompt = "";
        minibuffer.setLength(0);
        minibufferCursor = 0;
        minibufferAction = MinibufferAction.FIND_FILE;
        pendingOverwritePath = null;
        message = EditorLocalization.t("Quit");
        resetCompletionState();
    }

    private void submitMinibuffer() {
        String input = minibuffer.toString();
        MinibufferAction action = minibufferAction;
        mode = InputMode.NORMAL;
        prompt = "";
        minibuffer.setLength(0);
        minibufferCursor = 0;
        minibufferAction = MinibufferAction.FIND_FILE;
        resetCompletionState();
        switch (action) {
            case FIND_FILE -> {
                if (input.isBlank()) {
                    message = EditorLocalization.t("Quit");
                } else {
                    rememberFindFileHistory(input);
                    openFile(input);
                }
            }
            case WRITE_FILE -> {
                if (input.isBlank()) {
                    message = EditorLocalization.t("Quit");
                } else {
                    saveAsFromInput(input);
                }
            }
            case CONFIRM_OVERWRITE -> confirmOverwrite(input);
            case CONFIRM_QUIT -> confirmQuit(input);
            case LOAD_CONTEXT -> loadContextFromInput(input);
            case SAVE_CONTEXT -> saveContextToInput(input);
            case GOTO_LINE -> gotoLine(input);
            case EXTENDED_COMMAND -> executeExtendedCommand(input);
            case SERVER_IP -> applyServerIp(input);
            case SERVER_PORT -> applyServerPort(input);
            case SERVER_JAVA -> applyServerJava(input);
            case SERVER_PROXY -> applyServerProxy(input);
            case SERVER_CLIENT_DIR -> applyServerClientDirectory(input);
            case SERVER_EULA -> confirmServerEula(input);
            case SERVER_START_EULA -> confirmServerStartEula(input);
        }
    }

    private void moveMinibufferBackward() {
        if (minibufferCursor > 0) {
            minibufferCursor = minibuffer.offsetByCodePoints(minibufferCursor, -1);
        }
    }

    private void moveMinibufferForward() {
        if (minibufferCursor < minibuffer.length()) {
            minibufferCursor = minibuffer.offsetByCodePoints(minibufferCursor, 1);
        }
    }

    private void backspaceMinibuffer() {
        if (minibufferCursor > 0) {
            int start = minibuffer.offsetByCodePoints(minibufferCursor, -1);
            minibuffer.delete(start, minibufferCursor);
            minibufferCursor = start;
        }
    }

    private void deleteMinibufferAtCursor() {
        if (minibufferCursor < minibuffer.length()) {
            int end = minibuffer.offsetByCodePoints(minibufferCursor, 1);
            minibuffer.delete(minibufferCursor, end);
        }
    }

    /**
     * Emacs find-file 风格的 TAB 补全：
     * 唯一候选直接补完；多候选先补公共前缀；无法继续扩展时再次 TAB 在 echo area 分页列出。
     */
    private void completeMinibufferFileName() {
        String beforeCursor = minibuffer.substring(0, minibufferCursor);
        String suffix = minibuffer.substring(minibufferCursor);
        FileNameCompleter.Completion completion = fileNameCompleter.complete(beforeCursor);
        List<String> candidates = completion.candidates();
        if (candidates.isEmpty()) {
            resetCompletionState();
            message = EditorLocalization.t("No match");
            return;
        }
        if (candidates.size() == 1) {
            replaceCompletedPrefix(completion, candidates.getFirst(), suffix);
            resetCompletionState();
            message = "";
            return;
        }

        String commonPrefix = longestCommonPrefix(candidates);
        if (commonPrefix.length() > completion.typedPrefix().length()) {
            replaceCompletedPrefix(completion, commonPrefix, suffix);
            resetCompletionState();
            message = "";
            return;
        }

        List<String> pages = completionPages(candidates, selected.viewportColumns);
        completionPageCount = pages.size();
        boolean sameRequest = beforeCursor.equals(completionInput)
                && minibufferCursor == completionCursor
                && candidates.equals(completionCandidates);
        if (!sameRequest) {
            completionInput = beforeCursor;
            completionCursor = minibufferCursor;
            completionCandidates = List.copyOf(candidates);
            completionPage = 0;
            completionListShown = false;
            message = EditorLocalization.t("Complete, but not unique");
            return;
        }
        if (!completionListShown) {
            completionListShown = true;
            completionPage = 0;
        } else {
            completionPage = (completionPage + 1) % completionPageCount;
        }
        String header = pages.size() == 1
                ? "Completions: "
                : "Completions (" + (completionPage + 1) + "/" + pages.size() + "): ";
        message = header + pages.get(completionPage);
    }

    private void replaceCompletedPrefix(FileNameCompleter.Completion completion,
                                        String replacement, String suffixAfterCursor) {
        String replaced = completion.typedDirectory() + replacement + suffixAfterCursor;
        minibuffer.setLength(0);
        minibuffer.append(replaced);
        minibufferCursor = completion.typedDirectory().length() + replacement.length();
    }

    private static String longestCommonPrefix(List<String> candidates) {
        String first = candidates.getFirst();
        int end = first.length();
        for (String candidate : candidates) {
            int common = 0;
            int limit = Math.min(end, candidate.length());
            while (common < limit && first.charAt(common) == candidate.charAt(common)) {
                common++;
            }
            end = common;
            if (end == 0) {
                break;
            }
        }
        return first.substring(0, end);
    }

    private static List<String> completionPages(List<String> candidates, int columns) {
        // 给 "Completions (n/m): " 留出空间，确保候选页加上标题后尽量不超过 echo area 宽度。
        int available = Math.max(1, columns - 28);
        List<String> pages = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int currentWidth = 0;
        for (String candidate : candidates) {
            int candidateWidth = DisplayWidth.widthOf(candidate);
            if (candidateWidth >= available) {
                if (!current.isEmpty()) {
                    pages.add(current.toString());
                    current.setLength(0);
                    currentWidth = 0;
                }
                pages.add(candidate);
                continue;
            }
            if (!current.isEmpty() && currentWidth + 2 + candidateWidth > available) {
                pages.add(current.toString());
                current.setLength(0);
                currentWidth = 0;
            }
            if (!current.isEmpty()) {
                current.append("  ");
                currentWidth += 2;
            }
            current.append(candidate);
            currentWidth += candidateWidth;
        }
        if (!current.isEmpty()) {
            pages.add(current.toString());
        }
        if (pages.isEmpty()) {
            pages.add("");
        }
        return pages;
    }

    private void resetCompletionState() {
        completionInput = null;
        completionCursor = -1;
        completionCandidates = List.of();
        completionPage = 0;
        completionPageCount = 1;
        completionListShown = false;
    }

    /** 打开文件并替换当前缓冲区；失败时保留当前缓冲区并把错误放在 echo area。 */
    public boolean openFile(String input) {
        return openFileInternal(input);
    }

    private boolean openFileInternal(String input) {
        resetCompletionState();
        if (input == null || input.isBlank()) {
            message = EditorLocalization.t("Quit");
            return false;
        }
        if (debugSessionActive()) {
            message = EditorLocalization.t("Debug session active; press C-c C-q to leave debug mode before opening files");
            return false;
        }
        if (selected.buffer.isModified()) {
            // 只替换选中窗口的缓冲区视图；先防止丢掉这个窗口里未保存的修改。
            message = EditorLocalization.t("Unsaved changes; save with C-c s or C-x C-w first");
            return false;
        }
        try {
            Path path = resolveInputPath(input);
            EditorBuffer opened = Files.isDirectory(path)
                    ? EditorBuffer.openDirectory(path)
                    : (TutorialRepository.isReadOnlyFile(path)
                    ? EditorBuffer.openReadOnly(path)
                    : EditorBuffer.open(path));
            if (tutorialFlow != null && TutorialRepository.lessonIdFor(path) == null) {
                endTutorialFlow();
            }
            rememberFileCursor(selected);
            selected.buffer = opened;
            restoreFileCursor(selected, opened);
            clearMark();
            mode = InputMode.NORMAL;
            resetCompletionState();
            applyWindowGeometry();
            message = openedMessage(opened, path);
            return true;
        } catch (IOException | InvalidPathException exception) {
            String detail = exception.getMessage();
            message = EditorLocalization.t("find-file: %s", detail == null || detail.isBlank()
                    ? exception.getClass().getSimpleName() : detail);
            return false;
        }
    }

    private static String openedMessage(EditorBuffer editorBuffer, Path path) {
            return editorBuffer.isDirectoryListing()
                    ? EditorLocalization.t("Opened directory %s", path)
                    : EditorLocalization.t("Opened %s", path);
    }

    private static Path fileCursorKey(EditorBuffer buffer) {
        return buffer.path().map(path -> path.toAbsolutePath().normalize()).orElse(null);
    }

    /** 在切换窗口视图前记录该文件最后的光标与滚动位置。 */
    private void rememberFileCursor(EditorWindow window) {
        Path key = fileCursorKey(window.buffer);
        if (key == null) return;
        fileCursorPositions.put(key, new FileCursorState(window.lineIndex, window.charOffset,
                window.topLine, window.leftColumn, window.goalColumn));
    }

    /** 恢复该文件上次离开时的光标/滚动位置；没有记录时使用新缓冲区的默认起始位置。 */
    private void restoreFileCursor(EditorWindow window, EditorBuffer buffer) {
        Path key = fileCursorKey(buffer);
        FileCursorState state = key == null ? null : fileCursorPositions.get(key);
        if (state == null) {
            window.lineIndex = buffer.initialCursorLine();
            window.charOffset = 0;
            window.topLine = 0;
            window.leftColumn = 0;
            window.goalColumn = -1;
            return;
        }
        int maxLine = Math.max(0, buffer.lineCount() - 1);
        window.lineIndex = Math.max(0, Math.min(maxLine, state.lineIndex()));
        String line = buffer.line(window.lineIndex);
        window.charOffset = Math.max(0, Math.min(line.length(), state.charOffset()));
        window.topLine = Math.max(0, Math.min(maxLine, state.topLine()));
        window.leftColumn = Math.max(0, state.leftColumn());
        window.goalColumn = state.goalColumn();
    }

    /** 当前会话中各文件上次保存的光标状态，供测试与诊断使用。 */
    Map<Path, String> fileCursorSnapshot() {
        Map<Path, String> result = new java.util.LinkedHashMap<>();
        fileCursorPositions.forEach((path, state) -> result.put(path,
                state.lineIndex() + ":" + state.charOffset() + "@" + state.topLine() + ":" + state.leftColumn()));
        return result;
    }

    private void openCurrentDirectoryEntry() {
        if (!selected.buffer.isDirectoryListing()) {
            message = EditorLocalization.t(READ_ONLY_MESSAGE);
            return;
        }
        java.util.Optional<EditorBuffer.Entry> entry = selected.buffer.entryAtLine(selected.lineIndex);
        if (entry.isEmpty()) {
            message = EditorLocalization.t("No file on this line");
            return;
        }
        openFile(entry.get().path().toString());
    }

    /** Dired 风格的 ^：返回上级目录。 */
    private void openParentDirectory() {
        Path directory = selected.buffer.path().orElse(null);
        Path parent = directory == null ? null : directory.getParent();
        if (parent == null) {
            message = EditorLocalization.t("No parent directory");
            return;
        }
        openFile(parent.toString());
    }

    /** C-x C-s：保存当前文件；scratch 缓冲区先询问写到哪里。 */
    private void saveCurrentBuffer() {
        if (!selected.buffer.isEditable()) {
            message = EditorLocalization.t(READ_ONLY_MESSAGE);
            return;
        }
        if (selected.buffer.path().isEmpty()) {
            beginWriteFilePrompt();
            return;
        }
        if (!selected.buffer.isModified()) {
            message = EditorLocalization.t("(No changes need to be saved)");
            return;
        }
        try {
            selected.buffer.save();
            tutorialSaveCount++;
            message = EditorLocalization.t("Wrote %s", selected.buffer.path().orElseThrow());
            ensureCursorVisible();
        } catch (IOException exception) {
            message = EditorLocalization.t("Save failed: %s", detailOf(exception));
        }
    }

    /** C-x C-w：写入另一个文件；已有文件的路径预填在 minibuffer 里。 */
    private void beginWriteFilePrompt() {
        if (!selected.buffer.isEditable()) {
            message = EditorLocalization.t(READ_ONLY_MESSAGE);
            return;
        }
        if (debugSessionActive()) {
            message = EditorLocalization.t("Cannot save as while debugging; finish or press C-c C-q");
            return;
        }
        String initial = selected.buffer.path().map(Path::toString).orElse("");
        beginMinibuffer(EditorLocalization.t("Write file: "), MinibufferAction.WRITE_FILE, initial);
    }

    private void saveAsFromInput(String input) {
        Path target;
        try {
            target = resolveInputPath(input);
        } catch (InvalidPathException exception) {
            message = EditorLocalization.t("Save failed: %s", detailOf(exception));
            return;
        }
        Path oldPath = selected.buffer.path().orElse(null);
        if (target.equals(oldPath)) {
            saveCurrentBuffer();
            return;
        }
        if (Files.exists(target)) {
            if (Files.isDirectory(target)) {
            message = EditorLocalization.t("Save failed: %s", target);
                return;
            }
            pendingOverwritePath = target;
            beginMinibuffer(EditorLocalization.t("File exists; overwrite? (yes or no) "),
                    MinibufferAction.CONFIRM_OVERWRITE, "");
            return;
        }
        performSaveAs(target);
    }

    /** 当前游戏上下文快照；若正在暂停调试，以调试会话的实时上下文为准。 */
    public GameContext gameContextSnapshot() {
        if (debugSession != null && debugSession.getState() == DebugState.PAUSED) {
            return debugSession.getGameContext();
        }
        return gameContext.snapshot();
    }

    /** 直接设置编辑器当前游戏上下文（纯数据；不支持在有运行中的调试会话时替换）。 */
    public void loadGameContext(GameContext loaded) {
        if (debugSession != null && debugSession.getState() == DebugState.RUNNING) {
            throw new IllegalStateException(EditorLocalization.t("Cannot load game context while debug program is running"));
        }
        gameContext.load(Objects.requireNonNull(loaded, "loaded").copy());
    }

    public void loadGameContextFile(Path file) throws IOException {
        if (debugSession != null && debugSession.getState() == DebugState.RUNNING) {
            throw new IOException(EditorLocalization.t("Cannot load game context while debug program is running"));
        }
        GameContext loaded = GameContextFiles.load(file);
        if (debugSession != null && debugSession.getState() == DebugState.PAUSED) {
            debugSession.loadGameContext(loaded);
            rebuildDebugStorageTree();
            refreshDebugReport();
        } else {
            gameContext.load(loaded);
        }
        currentContextFile = file.toAbsolutePath().normalize();
    }

    public void saveGameContextFile(Path file) throws IOException {
        if (debugSession != null && debugSession.getState() == DebugState.RUNNING) {
            throw new IOException(EditorLocalization.t("Cannot save game context while debug program is running"));
        }
        GameContext snapshot = gameContextSnapshot();
        GameContextFiles.save(file, snapshot);
        currentContextFile = file.toAbsolutePath().normalize();
    }

    private void beginContextLoad() {
        if (debugSession != null && debugSession.getState() == DebugState.RUNNING) {
            message = EditorLocalization.t("Cannot load game context while debug program is running");
            return;
        }
        beginMinibuffer(EditorLocalization.t("Open game context file: "),
                MinibufferAction.LOAD_CONTEXT, currentContextFile == null ? "" : currentContextFile.toString());
    }

    private void beginContextSave() {
        if (debugSession != null && debugSession.getState() == DebugState.RUNNING) {
            message = EditorLocalization.t("Cannot save game context while debug program is running");
            return;
        }
        beginMinibuffer(EditorLocalization.t("Write game context file: "),
                MinibufferAction.SAVE_CONTEXT, currentContextFile == null
                        ? GameContextFiles.DEFAULT_FILE_NAME : currentContextFile.toString());
    }

    private void loadContextFromInput(String input) {
        if (input == null || input.isBlank()) {
            message = EditorLocalization.t("Game context file path is empty");
            return;
        }
        try {
            Path file = resolveInputPath(input);
            loadGameContextFile(file);
            message = EditorLocalization.t("Loaded game context: %s", file.toAbsolutePath().normalize());
        } catch (IOException | RuntimeException exception) {
            message = EditorLocalization.t("Load game context failed: %s", detailOf(exception));
        }
    }

    private void saveContextToInput(String input) {
        if (input == null || input.isBlank()) {
            message = EditorLocalization.t("Game context file path is empty");
            return;
        }
        try {
            Path file = resolveInputPath(input);
            saveGameContextFile(file);
            message = EditorLocalization.t("Saved game context: %s", file.toAbsolutePath().normalize());
        } catch (IOException | RuntimeException exception) {
            message = EditorLocalization.t("Save game context failed: %s", detailOf(exception));
        }
    }

    private void confirmOverwrite(String input) {
        Path target = pendingOverwritePath;
        pendingOverwritePath = null;
        if (target == null) {
            message = EditorLocalization.t("Cancelled");
            return;
        }
        String answer = input.strip().toLowerCase(java.util.Locale.ROOT);
        if (answer.equals("yes") || answer.equals("y")) {
            performSaveAs(target);
        } else {
            message = EditorLocalization.t("Cancelled");
        }
    }

    private void confirmQuit(String input) {
        String answer = input.strip().toLowerCase(java.util.Locale.ROOT);
        if (answer.equals("yes") || answer.equals("y")) {
            String serverError = terminateActiveDebugSession(false);
            if (!serverError.isEmpty()) {
                message = serverError;
                return;
            }
            quitRequested = true;
            message = EditorLocalization.t("Quit");
        } else {
            message = EditorLocalization.t("Cancelled");
        }
    }

    private void performSaveAs(Path target) {
        Path oldPath = selected.buffer.path().orElse(null);
        try {
            selected.buffer.saveAs(target);
            tutorialSaveCount++;
            if (oldPath != null) {
                breakpoints.renameFile(oldPath, target);
            }
            applyWindowGeometry();
            message = EditorLocalization.t("Wrote %s", selected.buffer.path().orElseThrow());
        } catch (IOException exception) {
            message = EditorLocalization.t("Save failed: %s", detailOf(exception));
        }
    }

    private static String detailOf(Throwable exception) {
        String detail = exception.getMessage();
        return detail == null || detail.isBlank() ? exception.getClass().getSimpleName() : detail;
    }

    private static Path resolveInputPath(String input) {
        String home = System.getProperty("user.home", "");
        Path path;
        if (input.equals("~")) {
            path = Path.of(home);
        } else if ((input.startsWith("~/") || input.startsWith("~\\")) && !home.isEmpty()) {
            path = Path.of(home).resolve(input.substring(2));
        } else {
            path = Path.of(input);
        }
        if (!path.isAbsolute()) {
            path = Path.of(System.getProperty("user.dir", ".")).resolve(path);
        }
        return path.normalize();
    }

    private String currentLine() {
        return selected.buffer.line(selected.lineIndex);
    }

    private void clearMessageAndEnsureVisible() {
        message = "";
        ensureCursorVisible();
    }

    public void moveForwardChar() {
        selected.goalColumn = -1;
        String line = currentLine();
        if (selected.charOffset < line.length()) {
            selected.charOffset = line.offsetByCodePoints(selected.charOffset, 1);
        } else if (selected.lineIndex + 1 < selected.buffer.lineCount()) {
            selected.lineIndex++;
            selected.charOffset = 0;
        } else {
            message = EditorLocalization.t("End of buffer");
            ensureCursorVisible();
            return;
        }
        tutorialRightMoveCount++;
        clearMessageAndEnsureVisible();
    }

    public void moveBackwardChar() {
        selected.goalColumn = -1;
        if (selected.charOffset > 0) {
            selected.charOffset = currentLine().offsetByCodePoints(selected.charOffset, -1);
        } else if (selected.lineIndex > 0) {
            selected.lineIndex--;
            selected.charOffset = currentLine().length();
        } else {
            message = EditorLocalization.t("Beginning of buffer");
            ensureCursorVisible();
            return;
        }
        tutorialLeftMoveCount++;
        clearMessageAndEnsureVisible();
    }

    public void moveBeginningOfLine() {
        selected.goalColumn = -1;
        selected.charOffset = 0;
        tutorialLineStartCount++;
        clearMessageAndEnsureVisible();
    }

    public void moveEndOfLine() {
        selected.goalColumn = -1;
        selected.charOffset = currentLine().length();
        tutorialLineEndCount++;
        clearMessageAndEnsureVisible();
    }

    /** 上下移动时维持目标显示列（goal column），与 Emacs 的垂直移动行为类似。 */
    public void moveVertical(int deltaLines) {
        if (deltaLines == 0) {
            return;
        }
        if (selected.goalColumn < 0) {
            selected.goalColumn = visualColumn();
        }
        int target = selected.lineIndex + deltaLines;
        int clamped = Math.max(0, Math.min(selected.buffer.lineCount() - 1, target));
        if (clamped == selected.lineIndex) {
            message = deltaLines < 0 ? "Beginning of buffer" : "End of buffer";
            ensureCursorVisible();
            return;
        }
        selected.lineIndex = clamped;
        selected.charOffset = DisplayWidth.offsetAtVisualColumn(currentLine(), selected.goalColumn);
        if (deltaLines == 1) {
            tutorialDownMoveCount++;
        } else if (deltaLines == -1) {
            tutorialUpMoveCount++;
        } else if (deltaLines > 1) {
            tutorialPageDownCount++;
        } else if (deltaLines < -1) {
            tutorialPageUpCount++;
        }
        clearMessageAndEnsureVisible();
    }

    public void moveWordForward() {
        CursorPosition start = new CursorPosition(selected.lineIndex, selected.charOffset);
        CursorPosition position = start;
        while (!position.equals(nextPosition(position)) && !isWord(charAt(position))) {
            position = nextPosition(position);
        }
        while (!position.equals(nextPosition(position)) && isWord(charAt(position))) {
            position = nextPosition(position);
        }
        if (position.equals(start)) {
            message = EditorLocalization.t("End of buffer");
            ensureCursorVisible();
            return;
        }
        applyPosition(position);
        tutorialWordForwardCount++;
    }

    public void moveWordBackward() {
        CursorPosition start = new CursorPosition(selected.lineIndex, selected.charOffset);
        CursorPosition position = start;
        while (!position.equals(previousPosition(position)) && !isWord(charBefore(position))) {
            position = previousPosition(position);
        }
        while (!position.equals(previousPosition(position)) && isWord(charBefore(position))) {
            position = previousPosition(position);
        }
        if (position.equals(start)) {
            message = EditorLocalization.t("Beginning of buffer");
            ensureCursorVisible();
            return;
        }
        applyPosition(position);
        tutorialWordBackwardCount++;
    }

    public void moveBufferStart() {
        selected.lineIndex = 0;
        selected.charOffset = 0;
        selected.goalColumn = -1;
        tutorialBufferStartCount++;
        clearMessageAndEnsureVisible();
    }

    public void moveBufferEnd() {
        selected.lineIndex = selected.buffer.lineCount() - 1;
        selected.charOffset = currentLine().length();
        selected.goalColumn = -1;
        tutorialBufferEndCount++;
        clearMessageAndEnsureVisible();
    }

    public void recenter() {
        selected.topLine = Math.max(0, Math.min(selected.lineIndex - selected.viewportRows / 2,
                Math.max(0, selected.buffer.lineCount() - selected.viewportRows)));
        clearMessageAndEnsureVisible();
    }

    private void applyPosition(CursorPosition position) {
        selected.lineIndex = position.line();
        selected.charOffset = position.offset();
        selected.goalColumn = -1;
        clearMessageAndEnsureVisible();
    }

    private boolean isWord(int codePoint) {
        return codePoint == '_' || Character.isLetterOrDigit(codePoint);
    }

    private int charAt(CursorPosition position) {
        String line = selected.buffer.line(position.line());
        if (position.offset() < line.length()) {
            return line.codePointAt(position.offset());
        }
        return '\n';
    }

    private int charBefore(CursorPosition position) {
        String line = selected.buffer.line(position.line());
        if (position.offset() > 0) {
            return line.codePointBefore(position.offset());
        }
        return position.line() > 0 ? '\n' : -1;
    }

    private CursorPosition nextPosition(CursorPosition position) {
        String line = selected.buffer.line(position.line());
        if (position.offset() < line.length()) {
            return new CursorPosition(position.line(), line.offsetByCodePoints(position.offset(), 1));
        }
        if (position.line() + 1 < selected.buffer.lineCount()) {
            return new CursorPosition(position.line() + 1, 0);
        }
        return position;
    }

    private CursorPosition previousPosition(CursorPosition position) {
        String line = selected.buffer.line(position.line());
        if (position.offset() > 0) {
            return new CursorPosition(position.line(), line.offsetByCodePoints(position.offset(), -1));
        }
        if (position.line() > 0) {
            String previousLine = selected.buffer.line(position.line() - 1);
            return new CursorPosition(position.line() - 1, previousLine.length());
        }
        return position;
    }

    /** 保持在当前窗口内；对长行采用水平滚动而不是折行。 */
    public void ensureCursorVisible() {
        ensureCursorVisible(selected);
    }

    private void ensureCursorVisible(EditorWindow window) {
        EditorBuffer windowBuffer = window.buffer;
        int rows = Math.max(1, window.viewportRows);
        int columns = Math.max(1, window.viewportColumns);
        // topLine 是逻辑行；滚动必须按实际渲染行计算：软换行后的多行 + 调试摘要/树行。
        window.topLine = Math.min(window.topLine, window.lineIndex);
        window.topLine = Math.max(0, window.topLine);
        int rowsBeforeCursor = 0;
        for (int line = window.topLine; line < window.lineIndex; line++) {
            rowsBeforeCursor += renderedLineRows(window, line);
        }
        while (window.topLine < window.lineIndex
                && rowsBeforeCursor + renderedLineRows(window, window.lineIndex) > rows) {
            rowsBeforeCursor -= renderedLineRows(window, window.topLine);
            window.topLine++;
        }
        window.topLine = Math.min(window.topLine, Math.max(0, windowBuffer.lineCount() - 1));

        String line = windowBuffer.line(window.lineIndex);
        int cursorColumn = DisplayWidth.columnAt(line, window.charOffset);
        int cursorWidth = DisplayWidth.cursorWidthAt(line, window.charOffset);
        if (cursorColumn < window.leftColumn) {
            window.leftColumn = cursorColumn;
        }
        if (cursorColumn + cursorWidth > window.leftColumn + columns) {
            window.leftColumn = cursorColumn + cursorWidth - columns;
        }
        if (window.leftColumn > cursorColumn) {
            window.leftColumn = cursorColumn;
        }
        window.leftColumn = Math.max(0, window.leftColumn);
    }

    private int renderedLineRows(EditorWindow window, int zeroBasedLineIndex) {
        return EmacsRenderer.wrappedRowCount(window, zeroBasedLineIndex)
                + debugInlineExtraRows(window, zeroBasedLineIndex);
    }

    private record CursorPosition(int line, int offset) {
    }

    private record DebugBreakpointKey(Path file, int line) {
        private DebugBreakpointKey {
            file = file.toAbsolutePath().normalize();
        }
    }

    private record SourceLineKey(Path file, int zeroBasedLine) {
        private SourceLineKey {
            file = file.toAbsolutePath().normalize();
        }
    }

}
