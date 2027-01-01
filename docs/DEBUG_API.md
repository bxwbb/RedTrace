# RedTrace 嵌入式调试器 API

面向 **NeoForge 模组 / 其他 JVM 应用**的调试 API。它不依赖 Minecraft、NeoForge 或任何 UI 框架，只要求 Java 21；把构建好的轻量 `RedTrace-1.4.0-api.jar` 加到模组的依赖里即可直接使用。

API 的全部入口在 `io.github.bxwbb.debug` 包，入口类是 [`DebugSession`](../src/main/java/io/github/bxwbb/debug/DebugSession.java)。原来的 `FunctionSimulator` 仍保留，适合不需要暂停和交互的批处理调用；需要断点、单步和检查状态时使用 `DebugSession`。

## 1. 在 NeoForge 模组中添加依赖

把 [`build/libs/RedTrace-1.4.0-api.jar`](../build/libs/RedTrace-1.4.0-api.jar) 放进模组项目的 `libs/`，然后让项目依赖它：

```kotlin
dependencies {
    implementation(files("libs/RedTrace-1.4.0-api.jar"))
}
```

API jar 已包含 ANTLR 运行时，不包含 JLine、编辑器或 CLI 入口。若模组还要把依赖打进自身的 mod jar，按你使用的 NeoForge MDK 的 `jarJar` 配置把这个文件作为嵌入依赖即可；如果只是开发环境或由启动器统一提供库，普通的 `implementation(files(...))` 就够了。API 本身没有 `mods.toml`，不是独立模组。

## 2. 最小接入示例

下面的代码可以放在客户端编辑器逻辑中。事件通过 `eventExecutor` 回到 Minecraft 客户端线程；不要在工作线程上直接操作界面。

```java
import io.github.bxwbb.debug.*;
import io.github.bxwbb.storage.*;
import net.minecraft.client.Minecraft;

import java.nio.file.Path;
import java.util.List;

public final class RedTraceEditorController implements AutoCloseable {
    private final DebugSession session;

    public RedTraceEditorController(Path mainFunctionFile, Path dataPackRoot) {
        this.session = DebugSession.builder(mainFunctionFile)
                .packRoot(dataPackRoot)                 // 可省略，默认从 mainFunctionFile 推断
                .stopOnEntry(true)                     // 默认值也是 true
                .eventExecutor(Minecraft.getInstance()::execute) // 回到客户端线程处理事件
                .listener(this::onDebugEvent)
                .build();
    }

    public DebugSession session() {
        return session;
    }

    public void begin() {
        // 断点可以在 start 之前设置，也可以在运行中或暂停时增删。
        session.addBreakpoint("demo:lib/add_counter", 2,
                "{type:\"storage\",storage:\"demo:data\",path:\"user.level\",match:3}");
        session.start();                           // 立即返回；真正的执行在后台线程
    }

    private void onDebugEvent(DebugEvent event) {
        switch (event) {
            case DebugEvent.Started started -> { /* 高亮调试标签页、启用“暂停”按钮 */ }
            case DebugEvent.Resumed resumed -> { /* 取消当前行高亮，切换回运行状态 */ }
            case DebugEvent.Stopped stopped -> {
                StopInfo stop = stopped.info();
                // stop.location() 是当前可执行行：source 可为函数 id 或主文件绝对路径。
                // stop.stackTrace() 是栈顶在前的 StackFrame 列表。
                // 仅在 PAUSED 时允许读取 storage：
                List<String> storageIds = stopped.session().getStorageIds();
                // 示例：读取 storage 并刷新变量面板
                NbtCompound root = stopped.session().getStorage("demo:data").orElse(null);
            }
            case DebugEvent.Chat chat -> { /* 把 chat.message() 写入输出面板 */ }
            case DebugEvent.Data data -> { /* data.path() / data.value() 是 data get 的结果 */ }
            case DebugEvent.Warning warning -> { /* 无匹配目标等警告；写入警告而非错误面板 */ }
            case DebugEvent.Error error -> { /* 命令错误或断点条件错误，写入问题面板 */ }
            case DebugEvent.Command command -> { /* 需要 traceCommands(true) 才有 */ }
            case DebugEvent.BreakpointUpdated changed -> {
                // changed.breakpoint() 是带 verified / hitCount 的新快照，用来刷新断点圆点。
            }
            case DebugEvent.Terminated terminated -> {
                TerminationInfo info = terminated.info();
                // info.result() 正常结束结果；info.error() 非取消失败；info.cancelled() 是否停止。
                // 编辑器标签页可以在这里结束调试状态。
            }
        }
    }

    @Override
    public void close() {
        session.close();                           // 停止后台线程，可安全重复调用
    }
}
```

对 `DebugEvent` 的 `switch` 是穷尽的模式匹配，因为它是 `sealed interface`；新增事件类型时编译器会提醒你补上面板处理。

## 3. 线程与生命周期

`DebugSession` 的内部状态由锁保护，**控制方法、断点方法和检查方法都可以从任意线程调用**，但事件监听器默认在后台调试工作线程上同步回调。

- `start()` **立即返回**。如果希望通过事件驱动 UI，请使用 `.eventExecutor(executor)` 把回调切到客户端主线程或编辑器事件循环。执行器应当串行投递任务（客户端主线程和单线程执行器都满足），这样事件顺序才是确定的。
- 当命中断点、单步、暂停、入口或异常条件时，工作线程会停在命令钩子里，直到你调用 `resume()`、`stepOver()`、`stepInto()`、`stepOut()` 或 `terminate()`。
- 不建议在客户端渲染线程调用 `awaitStopped()` / `awaitTermination()`；它们是给同步测试、命令工具用的等待方法。编辑器 UI 应当监听 `Stopped` / `Terminated` 事件。
- 监听器里可以安全地调用 `resume()`、`stepOver()`、`addBreakpoint()` 等控制方法。若使用外部事件执行器，事件发出时后台线程可能已经进入等待；处理事件时以事件携带的快照为准，不要假设 `session.getState()` 永远等于事件发生时的状态。
- 如果监听器会抛异常或阻塞，请使用 `eventExecutor`；默认同步回调下的阻塞会拖住调试工作线程。

状态：

| 状态 | 含义 |
| --- | --- |
| `NEW` | 已创建但尚未 `start()` |
| `RUNNING` | 后台正在执行，可能在等待外部 `pause()` |
| `PAUSED` | 停在一行可执行命令上，等待控制命令 |
| `TERMINATED` | 正常结束、失败或取消，不能再次 `start()` |

同一个 `DebugSession` 只能启动一次，没有隐藏的重启或回滚。需要重新从第 1 行开始并恢复初始 `storage` 时，关闭旧会话并创建一个新会话；若需要初始变量，创建前在 `MinecraftContext` 中填好 storage，再传给 `.context(context)`。

默认配置：

| Builder 选项 | 默认 | 作用 |
| --- | --- | --- |
| `stopOnEntry(boolean)` | `true` | 第一行命令执行前以 `ENTRY` 暂停 |
| `stopOnCommandError(boolean)` | `true` | 命令返回错误后以 `EXCEPTION` 暂停 |
| `traceCommands(boolean)` | `false` | 是否为每行产生 `DebugEvent.Command` |
| `pauseAfterCommand(boolean)` | `false` | `true` 时断点/单步在目标命令执行完成后暂停，`StopInfo` 指向刚执行完的行；默认在命令执行前暂停 |
| `listener(DebugListener)` | 不监听 | 接收全部事件 |
| `eventExecutor(Executor)` | `null` | `null` 时在调试工作线程同步回调；非空时投递到指定执行器 |
| `context(MinecraftContext)` | 全新上下文 | 初始 storage，或复用已有上下文进行后续检查 |
| `simulationOptions(SimulationOptions)` | 默认 | 函数递归深度、总命令数上限和跳过无法解析行的开关（默认关闭） |
| `packRoot(Path)` | 自动推断 | 数据包根目录或 `data` 目录本身 |

## 4. 执行控制 API

| 方法 | 何时调用 | 行为 |
| --- | --- | --- |
| `start()` | `NEW` | 启动后台线程，只能调用一次 |
| `resume()` | `PAUSED` | 继续到下一个断点、异常或结束 |
| `stepOver()` | `PAUSED` | 执行到当前函数栈深度（或更浅）的下一条可执行行；不进入被调函数内部 |
| `stepInto()` | `PAUSED` | 执行到下一个可执行行；若当前行调用函数，会停在被调函数第 1 行 |
| `stepOut()` | `PAUSED` | 继续到调用者的下一行；在主文件深度 0 调用时相当于继续运行到结束或断点 |
| `pause()` | `RUNNING` | 请求在下一行命令执行前暂停；已经暂停时无效果 |
| `terminate()` | `NEW` / `RUNNING` / `PAUSED` | 请求取消；可重复调用 |
| `close()` | 任意 | `terminate()` 并最多等待后台线程退出 2 秒，可重复调用 |

- `pause()` 不是立即从当前命令中间中断：默认会让当前正在执行的命令结束，在下一行 `beforeCommand` 钩子处停下。
- 默认（`pauseAfterCommand(false)`）下单步和断点暂停发生在目标命令**执行前**；启用 `pauseAfterCommand(true)` 后，普通断点、单步、入口和暂停请求都在目标命令**执行完成之后**停在刚执行的行，`StopInfo.location()` 指向该行；`DebugEvent.Command`（以及该行产生的 `Chat`/`Data`/`Warning`/`Error`）先于 `Stopped` 投递，适合在暂停行下方展示这条命令的执行摘要。嵌套函数中多个待暂停目标会按调用深度后进先出保留。在这种后置暂停模式下，`CommandCall.invokesFunction()` 标出包含直接 `function`、`execute ... run function`、`return run function` 或 `execute if/unless function` 的调用行，并采用以下例外：断点/入口/暂停请求命中函数调用行时先在该行**执行前**暂停（函数尚未执行）；从暂停点调用 `stepInto()` 时，若下一条目标调用行与当前深度相同，则不消费 INTO，而是进入被调函数，在函数第一行普通命令执行完成时暂停；若进入后遇到的下一条目标命令（深度不同于当前暂停深度）又是函数调用，会先在该嵌套调用行执行前暂停，以便再次 `stepInto()` 进入更深一层。`stepOver()` 会完整执行被调函数（包括其内部所有命令与输出），只是不进入函数内部逐步暂停；从一个预先停下的函数调用行恢复 `stepOver()` 时，会等整个函数执行完成后在该调用行自身暂停（带上执行摘要和存储变化），普通 OVER 目标则在调用行完成后暂停。
- `CommandResult` 的 `hasResult()` 表示命令是否有 success/result 输出：没有执行 `return` 而正常结束的函数返回 `hasResult=false`（Void，`success=true,result=0` 只作占位，不应被当作输出读取）；`return` 的整数、成功和失败结果、普通命令都有 `hasResult=true`。`execute store ... run` 遇到 Void 内部命令时不写入；`return run` 遇到 Void 内层命令按失败 0 处理。`CommandResult` 的第三个字段仍是可选错误信息；`return fail` 是 `success=false,result=0,error=null` 的失败结果，不计入错误数。`conditionFalseResult()` 用来区分“execute 条件不成立、内部命令没有执行”的失败 0 与明确的失败结果（如 `return fail`），`--trace` 仍分别显示“条件不成立”和“失败”。
- 异常暂停始终发生在命令**执行失败后**，此时 `StopInfo.message()` 是错误文本；`pauseAfterCommand(true)` 下如果同一命令同时命中单步/断点，`StopReason` 会包含 `EXCEPTION` 与对应原因。
- 正在单步时命中启用的断点仍会停下；停止后单步状态会消费掉，下一次由你的 `resume/step*` 调用决定。
- 错误状态下调用控制方法抛出 `IllegalStateException`。

`awaitStopped(long timeout, TimeUnit unit)` 和 `awaitTermination(long timeout, TimeUnit unit)` 是同步等待工具；超时/已经终止时会按文档返回 `null` 或 `false`，不是 UI 线程推荐用法。

## 5. 事件

`DebugListener` 是函数式接口，只有 `onEvent(DebugEvent event)`。`DebugEvent` 是密封接口，所有事件都带 `session()`：

| 事件 | 何时产生 | 关键字段 |
| --- | --- | --- |
| `DebugEvent.Started` | `start()` 后 | 无 |
| `DebugEvent.Resumed` | `resume/stepOver/stepInto/stepOut` 生效 | `mode()`、`from()`（暂停前位置） |
| `DebugEvent.Stopped` | 进入暂停 | `info()`，完整的 `StopInfo` |
| `DebugEvent.Chat` | `say` | `message()`、`location()` |
| `DebugEvent.Data` | `data get` 的每个结果 | `path()`、`value()`（深拷贝）、`location()` |
| `DebugEvent.Warning` | 非命令错误的警告，例如目标选择器没有匹配实体 | `message()`、`location()` |
| `DebugEvent.Error` | 命令错误、断点条件求值错误 | `message()`、`location()` |
| `DebugEvent.Command` | 每行命令执行后，需 `traceCommands(true)` | `call()`、`result()`、`storageChanges()`（执行前后 storage 深拷贝对比得到的可读变化摘要）、`storageMutations()`（结构化的 `StorageMutation` 列表） |
| `DebugEvent.BreakpointUpdated` | 断点添加/修改，或其 `verified` / `hitCount` 变化 | `breakpoint()` 新快照 |
| `DebugEvent.Terminated` | 工作线程最终结束 | `info()`，`TerminationInfo` |

`StorageMutation(path, oldValue, newValue)` 描述一条命令对某个 storage 标签的具体改变：`path` 与调试界面存储树节点路径一致（例如 `$/demo:data/n`、`$/demo:data/list[1]`）；`oldValue` / `newValue` 是前后标签的深拷贝，新增时 `oldValue == null`，删除时 `newValue == null`。新增一个非空复合标签、列表或数组时，除了该容器自身的 mutation，它的每个后代标签也各有一条 `oldValue == null` 的 mutation，分别携带自己的新值。列表删除会同时给出被删元素的变化和仍然存在的父列表 `旧列表 → 新列表`；摘要最多 6 行的截断只作用于 `storageChanges()`，`storageMutations()` 保留全部变化，供树形界面标记和自动展开使用。

`StopInfo`：

```java
public record StopInfo(
    Set<StopReason> reasons,          // ENTRY / BREAKPOINT / STEP / PAUSE / EXCEPTION，可组合
    SourceLocation location,          // source + 1 起始物理行号
    String command,
    int depth,                        // 主文件 0，每进一层函数加 1
    List<StackFrame> stackTrace,      // 栈顶在最前
    List<Long> breakpointIds,         // 本次命中的断点 id
    String message                    // 仅 EXCEPTION 停止时为错误文本
)
```

`StopInfo.atBreakpoint()` 是检查 `BREAKPOINT` 原因的快捷方法。同一条命令可以同时有多个原因，例如单步时也命中条件断点，或者暂停请求与断点重合。

## 6. 断点

```java
Breakpoint first = session.addBreakpoint("demo:lib/add_counter", 2);
Breakpoint conditional = session.addBreakpoint("demo:lib/add_counter", 2,
        "{type:\"storage\",storage:\"demo:data\",path:\"counter\",match:10}");
Breakpoint byPath = session.addBreakpoint(mainFile, 4);

session.setBreakpointEnabled(conditional.id(), false);
session.setBreakpointCondition(conditional.id(), "true"); // 改为无条件
session.removeBreakpoint(first.id());
List<Breakpoint> all = session.getBreakpoints();
```

- **来源地址**：`source` 可以是函数 id（如 `demo:lib/foo`），也可以是 `.mcfunction` 文件路径。主文件和被调函数都同时支持两种写法：执行器内部对主文件给绝对路径、对被调函数给 id，但调试 API 会给两者建立路径/函数 id 的别名。
- **行号**：从 1 开始的**物理文件行号**。空行和注释行不是可执行行，不会在其上暂停。宏展开保留物理行号，所以命中断点时就是原宏函数文件中的行。
- **verified**：设置后先为 `false`；第一次在实际可执行位置遇到该行时变为 `true` 并发出 `BreakpointUpdated`。所在行不存在或不可执行时会一直未验证。禁用的断点仍然可以在位置被遇到时被标记已验证，但不会暂停。
- **hitCount**：位置和条件都命中并导致暂停的次数。`addBreakpoint` 返回的快照不会自动更新，应保存 `id` 并通过 `getBreakpoints()` 或 `BreakpointUpdated` 事件拿新快照。
- **条件**：可选的 SNBT 内联谓词，语义与 `execute if predicate` 相同（见主 [README.md](../README.md) 的谓词表）。无条件断点等价于条件为 null。常见写法：
  - `{type:"storage",storage:"demo:data",path:"counter",match:10}`：指定 storage 路径的任意一个选中值匹配模式。
  - `{type:"all_of",terms:[... ]}` / `{type:"any_of",terms:[... ]}` / `{type:"inverted",term:...}`：组合条件。
  - 直接 `true` / `false`：常量条件。
  条件在每次到达断点行、执行该行**之前**求值。条件求值异常会发出 `Error` 事件并且不因该断点暂停。
- 断点可以在 `start()` 前、运行中和暂停时添加/修改/删除；会话终止后不能再修改。`getBreakpoints()` 在终止后仍可读取。

## 7. 调用栈

`StopInfo.stackTrace()` 和 `session.getStackTrace()` 给出不变的 `StackFrame` 列表，栈顶（当前执行函数）在索引 0：

```java
public record StackFrame(int depth, String source, int line, String command) {
    public SourceLocation location();
}
```

- `depth == 0` 是入口主文件。
- 调用者的 `line` 和 `command` 是发起当前调用的那一行，例如 `function demo:lib/inc`。
- 被调函数的 `source` 是函数 id；主文件的 `source` 是入口文件的绝对路径字符串（与入口执行位置一致）。
- `stop.depth()` 等于 `stackTrace().getFirst().depth()`。

## 8. 检查与修改 storage / 求值

模拟器的全部运行时状态就是命令存储（`data ... storage`），所以编辑器变量面板可以直接按 storage 展示。

| 方法 | 可用状态 | 说明 |
| --- | --- | --- |
| `getStorageIds()` | `PAUSED`、`TERMINATED` | 当前已有的 storage id |
| `getStorageSnapshot()` | `PAUSED`、`TERMINATED` | 全部 storage 的深拷贝 `NbtStorage` |
| `getStorage(id)` | `PAUSED`、`TERMINATED` | 一个 storage 根的深拷贝 `Optional<NbtCompound>` |
| `readStorage(id, path)` | `PAUSED`、`TERMINATED` | NBT 路径选中的标签深拷贝列表；不存在返回空列表 |
| `evaluate(expression)` | `PAUSED`、`TERMINATED` | watch 求值，见下 |
| `evaluatePredicate(condition)` | `PAUSED`、`TERMINATED` | 求值内联谓词，返回 boolean |
| `setStorageValue(id, path, value)` | 仅 `PAUSED` | 用 `NbtPath.set` 语义写入，缺失的纯键路径会创建；返回修改数 |
| `removeStorageValue(id, path)` | 仅 `PAUSED` | 删除路径，返回删除数 |

读取结果全是深拷贝，修改它们不会影响调试会话；要修改会话状态请调用 `setStorageValue` / `removeStorageValue`。非允许状态会抛出 `IllegalStateException`。已经终止但正常结束或失败的会话仍可读取最终 storage，方便编辑器在输出面板展示最终数据。

`evaluate(String expression)` 的第一版支持：

- `{a:1,b:[true,"x"]}`、`3b`、`"hello"` 等 SNBT 字面量：返回单元素列表，每个元素是该字面量的标签。
- `storage <存储id> <NBT路径>`：例如 `storage demo:data user.tags[]`，返回路径选中的标签深拷贝列表。格式错误或解析失败抛 `IllegalArgumentException`。

NBT 类型仍使用 `io.github.bxwbb.storage` 的类（`NbtCompound`、`NbtList`、`NbtInt` 等），序列化为 SNBT 用 `NbtTag.toSnbt()`，解析用 `SnbtParser.parse(...)`，路径用 `NbtPath.parse(...)`。内联谓词的独立求值入口是 `PredicateEvaluator.evaluate(NbtTag, NbtStorage)`。

## 9. 终止、错误和限制

- `Terminated` 事件和 `session.getFinalResult()/getFailure()/isCancelled()` 区分三种结束：
  - 正常执行完：`TerminationInfo.result` 非空，`error == null`，`cancelled == false`。即使其中某些命令失败，也属于正常走完主函数。
  - 主动取消：`cancelled == true`，`result == null`，`error == null`。
  - 失败：`error` 是 `FunctionParseException`（入口语法错误）、`SimulationLimitException`（递归/命令数上限）、`UncheckedIOException`（入口读取失败）或其他异常。被调函数的加载/解析错误是普通命令失败，按异常停点处理，不会直接中止整个会话。
- 入口文件在启动时整体解析；语法错误不会执行任何命令行。被调函数在调用时解析，失败只让调用那一行失败。
- `session.getExecutedCommandCount()` / `getFailedCommandCount()` 可随时读取当前计数；调试结束统计在 `TerminationInfo.executedCommands()` / `failedCommands()` 里，`FunctionSimulator` 也提供同名方法。
- `stopOnCommandError(false)` 时失败命令仍发 `Error` 事件，但不暂停，继续后续行。`execute` 条件不成立是正常结果，不是错误。
- 模拟器限制（只支持 storage、不加载真实世界、谓词/`compute` 的 RedTrace 语义等）与批处理执行器相同，详见主 [README.md](../README.md) 的“与原版的差别和限制”。
- 每个编辑器标签页建议使用一个独立的 `DebugSession`；共享同一个 `MinecraftContext` 可以显式把 storage 传给新会话，但并发执行两个会话会同时修改同一上下文，需要调用方自行串行化。

## 10. 可执行测试参考

[DebugSessionTest.java](../src/test/java/io/github/bxwbb/debug/DebugSessionTest.java) 是 API 的可执行用法参考，覆盖：

- 入口暂停、恢复、正常终止和事件顺序
- 按函数 id / 文件路径、主文件 / 被调函数设置断点
- 条件断点、`BreakpointUpdated`、`hitCount`、`verified`
- `stepOver` / `stepInto` / `stepOut` 与函数调用深度
- `pause()` 在下一行停住
- 命令错误自动暂停以及关闭该行为
- 暂停时读取、修改 storage、watch 求值、快照隔离
- `eventExecutor` 将事件切到其他线程
- 启动前/暂停中取消，模拟上限导致失败终止
- 暂停期间修改断点

运行：

```powershell
.\gradlew.bat test
```
