# RedTrace

**中文** | [English](README_EN.md)

**当前版本：v1.3.0**

> **模拟目标：Minecraft Java 版 26.3**

RedTrace 是一个用 Java 编写的 **Minecraft Java 版 26.3 `.mcfunction` 函数文件模拟器**。它在内存中维护 `storage`、`scoreboard` 等纯数据组件，以及 `say`、`tellraw`、`title` 等纯客户端输出组件，并解释执行受支持的指令；调试时还可启动真实 Minecraft 服务器处理实体、方块等真实世界状态（见「架构前提」）。它适合用来验证数据包里的数据变换、条件分支、函数调用和宏展开逻辑。

它包含三种入口：主控制台 `ConsoleMain` 是一个**仿 Emacs 的多窗口文本编辑器**（带目录列表、语法高亮和断点）；嵌入 NeoForge 模组或其他 JVM 程序的**调试器 API**（断点、单步、暂停、调用栈、变量检查）；以及原来的**批处理命令行执行器** `BatchMain`。

> RedTrace 实现的是一个**明确的命令子集**，不是 Minecraft 服务端，也不能加载真实世界存档。完整操作手册在应用的**内部 wiki**中；本 README 关注构建、运行、开发者 API、项目结构和测试。

## 使用手册（内部 wiki）

完整操作流程、快捷键、编辑与保存、窗口与导航、运行与输出、调试、服务端与客户端、教程说明以及命令参考都在内置 wiki 中：

- 启动 RedTrace 后，从启动菜单选择 `Internal wiki...`；或在编辑器任意未修改的缓冲区按 `M-x wiki`。
- `M-x tutorial`（或 `C-c C-t` / `C-c t`）打开交互式教程。
- 编辑器 `ConsoleMain` 需要真实的交互式终端；批处理命令行和 API 入口不需要。

## 架构前提

- **RedTrace 负责模拟**：纯数据组件（`storage`、`scoreboard` 等）和纯客户端输出组件（`say`、`tellraw`、`title` 等）。
- **真实 Minecraft 服务器负责模拟**：实体、方块等依赖真实世界状态的组件。

RedTrace 不在本地重建实体、方块或世界存档；需要真实世界状态的命令由真实服务器执行。调试模式或普通模式检测到可用服务端时，会通过服务端控制台接口冻结游戏、同步 gamerule、读取实体快照并镜像命令；详细规则见内部 wiki 的“服务端、客户端与游戏上下文”和“调试流程”。

## 快速开始

环境要求：JDK 21。仓库自带 Gradle Wrapper，不需要另外安装 Gradle。

```powershell
# 打开 Emacs 风格全屏编辑器（在真实交互式终端中运行）
.\gradlew.bat run --args="examples/hello.mcfunction"

# 构建编辑器可执行 fat jar 和轻量 API jar
.\gradlew.bat shadowJar apiJar
# 编辑器 jar：包含 JLine、内置编辑器/CLI，可直接 java -jar 运行
java -jar build\libs\RedTrace-1.3.0-cli-all.jar examples\hello.mcfunction
# API jar：嵌入 NeoForge 模组或 JVM 程序使用，不包含编辑器和 JLine
# build\libs\RedTrace-1.3.0-api.jar

# 原来的批处理执行器（最小示例 / 带跟踪的完整示例）
.\gradlew.bat runBatch --args="examples/hello.mcfunction"
java -cp build\libs\RedTrace-1.3.0-cli-all.jar io.github.bxwbb.cli.BatchMain --trace examples\pack\data\demo\function\main.mcfunction

# 运行测试
.\gradlew.bat test
```

Linux / macOS 将 `.\gradlew.bat` 换为 `./gradlew`，路径分隔符换为 `/` 即可。

[examples/pack](examples/pack) 是一个按真实数据包结构组织的示例，[examples/pack/data/demo/function/main.mcfunction](examples/pack/data/demo/function/main.mcfunction) 是不带宏的主函数。直接指定该文件时，RedTrace 会自动从路径中的 `data` 目录推断数据包根目录，所以 `function demo:lib/announce` 可以直接解析到对应文件。

## 嵌入编辑器的调试器 API

`io.github.bxwbb.debug.DebugSession` 是面向 Minecraft 函数编辑器的可嵌入调试器内核，不依赖任何 Minecraft / NeoForge / UI 类。轻量 API jar（不含编辑器与 JLine）可以直接作为模组依赖：

```kotlin
dependencies {
    implementation(files("libs/RedTrace-1.3.0-api.jar"))
}
```

最小用法：

```java
DebugSession session = DebugSession.builder(Path.of("path/to/main.mcfunction"))
        .packRoot(Path.of("path/to/datapack"))       // 可省略，自动推断
        .eventExecutor(Minecraft.getInstance()::execute) // 把事件切回客户端线程
        .listener(event -> {
            switch (event) {
                case DebugEvent.Stopped stopped -> {
                    StopInfo info = stopped.info();      // 行号、断点原因、调用栈
                    List<String> ids = stopped.session().getStorageIds();
                }
                case DebugEvent.Terminated ended -> { /* 调试结束 */ }
                default -> { /* 其他事件 */ }
            }
        })
        .build();

session.addBreakpoint("demo:lib/add_counter", 2);
session.start();          // 异步执行；停在入口、断点、错误或单步位置
session.stepOver();       // 例如在 Stopped 事件中由编辑器按钮调用
```

提供的能力：

- 异步调试会话：`start()`、`resume()`、`stepOver()`、`stepInto()`、`stepOut()`、`pause()`、`terminate()`、`close()`。
- 行断点：支持函数 id 或文件路径，可设条件、启停、修改、删除，带 `verified` / `hitCount`。
- 事件：启动、恢复、暂停、`say` / `tellraw` 输出（`onTellraw` 默认转给 `onSay`）、`data get` 数据、命令错误、断点更新、终止。
- 暂停上下文：停止原因、当前行、调用栈（最内层在前）、当前命令、异常文本。
- 调试时检查：storage 列表、整个快照、单个 storage、NBT 路径读取、watch 求值、谓词求值；暂停时可写入/删除 storage。
- `eventExecutor` 可把事件投递到 NeoForge 客户端线程，后台工作线程不阻塞 UI。

完整 API 参考、NeoForge 接入示例、线程模型、断点/单步语义见 [docs/DEBUG_API.md](docs/DEBUG_API.md)。可执行的用法覆盖在 [DebugSessionTest.java](src/test/java/io/github/bxwbb/debug/DebugSessionTest.java)。

## Minecraft 服务器控制台命令 API

`MinecraftServerProcess` 实现 `MinecraftServerLifecycle` 和 `MinecraftServerCommandConsole`，可向已经启动并处于 `RUNNING` 状态的服务端发送命令，读取控制台输出的文本反馈：

```java
MinecraftServerProcess server = new MinecraftServerProcess(err -> System.err.println(err));
// server.start(...)，等待 server.status() 变为 RUNNING
MinecraftServerCommandOutput output = server.execute("tick freeze");
System.out.println(output.text());   // The game is frozen
```

- `execute(String)` 默认等待 5 秒；`execute(String, long timeoutMillis)` 可自定义超时。
- 命令可以带或不带开头的 `/`；命令串行发送，一次只执行一条。
- `send(String)` 只发送命令并等待写入完成，不等待或返回文本反馈；如果服务器仍在启动，会等待其进入 `RUNNING` 后再写入。它和 `execute` 共用串行队列，保证发送顺序。
- `MinecraftServerLifecycle.setReadyCommands(List<String>)` 可在 `start` 前设置服务器就绪后依次执行的命令；这些命令全部发送并收集完反馈后才进入 `RUNNING`。手动启动用它发送 `tick freeze`；调试启动用它发送 `tick freeze`、当前上下文的全部 gamerule、`execute as @a run data get entity @s UUID` 和 `execute as @e run data get entity @s`。
- `MinecraftServerLifecycle.setReadyOutputListener(Consumer<MinecraftServerCommandOutput>)` 可在 `start` 前接收整批就绪命令的文本输出；调试启动用它解析实体 NBT 并填充游戏上下文。
- `execute` 开始前会等待此前 `send` 命令的文本反馈排空，避免把镜像命令的反馈误收为自身输出。
- `MinecraftServerCommandOutput` 包含规范化后的 `command`、不可变的 `lines`、`timedOut`，以及 `text()`（按行拼接）和 `hasOutput()`。
- 只收集服务端日志中 `System chat:` 后面的文本反馈；它不包含 Minecraft 内部的命令返回码。
- 没有文本反馈的命令会等待到超时，返回空输出并设置 `timedOut=true`；有反馈的命令在最后一条反馈后的短暂静默后返回。多行反馈会合并到 `lines`。

## 批处理命令行（BatchMain）

原来的非交互命令行执行器完整保留在 [BatchMain.java](src/main/java/io/github/bxwbb/cli/BatchMain.java)。可以通过 `.\gradlew.bat runBatch --args="..."`，或 `java -cp build\libs\RedTrace-1.3.0-cli-all.jar io.github.bxwbb.cli.BatchMain ...` 调用；因为主类现在是 Emacs 查看器，`java -jar` 默认不再运行批处理模式。

```text
io.github.bxwbb.cli.BatchMain [选项] <function-file>

  -r, --root <目录>   数据包根目录（包含 data/）或 data 目录本身
  -t, --trace         显示每条已执行命令的结果
  -s, --step          单步执行，每行命令前等待回车
  -h, --help          显示帮助
  -V, --version       显示版本
```

- `<function-file>` 是入口 `.mcfunction` 文件。
- 未指定 `--root` 时，会从入口文件向上寻找最近的 `data` 目录，并取其父目录；找不到时退回入口文件所在目录。入口文件不在标准数据包目录里时，调用其他函数需要自行指定 `--root`。
- `--trace` 输出来源位置、命令文本、状态和整数结果。
- `--step` 在每条函数命令执行前等待一次回车（包括被调用函数中的命令）；输入结束时继续执行。
- 退出码：`0` 执行完成且没有明确的命令错误；`1` 至少有一条命令失败，或触发了递归 / 命令数上限；`2` 参数错误、无法读取文件或入口文件有语法错误。普通命令失败不会中断后续行，这与函数中一条命令失败后继续执行下一行的行为一致。

`say` 和 `tellraw` 直接输出可见聊天文本，不再添加 `[聊天]` 前缀；其中 `say` 使用 `[Unknow] 消息` 的发送者格式。`[数据]` 对应 `data get`。错误写入标准错误。例如：

```text
[0:0:0#0] [Unknow] 等级提升成功！
[0:0:0#0] [Unknow] unless 分支执行了
[0:0:0#0] [数据] user.level = 3
[0:0:0#0] [Unknow] 进入 announce 函数
[0:0:0#0] [数据] user = {name:"Steve",level:3,tags:["admin","operator","builder","tester"]}
[0:0:0#0] [数据] snapshot.level = 3
[0:0:0#0] [数据] counter = 15
[0:0:0#0] [Unknow] 演示结束
```

## 直接调用模拟器（非交互）

只需要一次性执行并读取结果时，可以使用 `FunctionSimulator`；需要暂停、断点和状态检查时请使用上面的 `DebugSession`。

```java
import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.simulate.*;
import io.github.bxwbb.storage.*;

import java.nio.file.Path;

MinecraftContext context = new MinecraftContext();

SimulationListener listener = new SimulationListener() {
    @Override
    public void onSay(String message, SourceLocation location) {
        System.out.println(message);
    }

    @Override
    public void onData(String path, NbtTag value, SourceLocation location) {
        System.out.println(path + " = " + value.toSnbt());
    }
};

FunctionSimulator simulator = new FunctionSimulator(
        context,
        Path.of("examples/pack/data/demo/function/main.mcfunction"),
        null,                         // 数据包根目录，null 表示自动推断
        listener,
        SimulationOptions.defaults());

CommandResult result = simulator.run();
System.out.println("执行了 " + simulator.getExecutedCommandCount()
        + " 行，其中 " + simulator.getFailedCommandCount() + " 行有错误");

NbtCompound data = context.storage().findRoot("demo:data");
NbtTag level = NbtPath.parse("user.level").getOne(data);
NbtTag parsed = SnbtParser.parse("{hello:\"world\",n:3}");
```

- `CommandResult` 的 `success()`、`result()`、`error()` 分别表示命令是否成功、整数结果和错误文本。`error() == null` 且 `success() == false` 表示 `execute` 条件不成立。
- `SimulationListener` 的 `beforeCommand` / `afterCommand` 可用来做跟踪、断言或单步暂停；`NOOP` 是不收集任何事件的实现。
- 同一个 `FunctionSimulator` 实例再次调用 `run()` 会重新从主文件执行并清零本次计数，但不会清空已有 `storage`；需要干净状态时创建新的 `MinecraftContext`。函数解析结果在同一实例内缓存：非宏函数按函数 ID + 原文复用；宏函数按函数 ID + 原文 + 宏参数复用（最多保留 512 个参数组合）；函数内容变化时会重新解析。
- 需要以数据包入口方式执行 load/tick 标签时可调用 `runFunctionTag("minecraft:load")` / `runFunctionTag("minecraft:tick")`：标签内每个目标函数按顶层入口（深度 0）执行，缺失的根标签视为空，每次调用清零本次命令计数但保留同一实例中的 storage、随机序列与函数缓存；`MinecraftContext.advanceGameTicks(n)` 推进 `gameTicks`，动态输出时钟随即反映新的 `时:分:秒#刻`。
- `MinecraftServerFiles.copyDataPackWithoutFunctions(packRoot, targetDirectory)` 会把数据包中除 `function` / `functions` 目录（含 `tags/function` / `tags/functions`）以外的内容复制到目标目录；`MinecraftServerProcess.start` 在自动启动服务端前用它把数据包资源放入世界的 `datapacks`。
- 默认上限：函数调用深度 64（主文件深度为 0），总命令行数 100000（包括所有被调函数中的行）。可用 `new SimulationOptions(maxFunctionDepth, maxCommands)` 调整。超限抛出 `SimulationLimitException`，中止整次运行。
- `SimulationOptions.skipUnparsableLines` 仅为源码/二进制兼容保留，已经不再生效：函数始终整体严格解析，含有无法解析命令的函数不会被识别，也不会执行任何一行。
- 入口文件语法错误抛出 `FunctionParseException`，其中 `getDiagnostics()` 给出源码名、行、列和消息；入口文件读取失败抛出 `UncheckedIOException`。
- `NbtStorage.root(id)` 会创建或取得根，`findRoot(id)` 只查找不创建；`NbtStorage.copy()` 可复制全部 storage 用于快照。

## 项目结构

```text
src/main/antlr/                         ANTLR4 词法 / 语法定义（生成到 build/，不提交）
src/main/java/io/github/bxwbb/
  antlr/ErrorCollector.java             收集 ANTLR 语法诊断
  parser/                               函数解析、SNBT 解析、ParsedFunction / Diagnostic
  storage/                              带类型的 NBT 标签、存储、路径读写、运算、匹配
  simulate/                             MinecraftContext、FunctionSimulator、监听器与结果
  debug/                                DebugSession、事件、断点、停止上下文、调用栈
  editor/                               Emacs 风格多窗口编辑器：EditorWindow 视口、WindowLayout 分割树、可编辑文本/只读目录缓冲区、状态机、按键解码、渲染、语法高亮、断点、终端循环
  cli/ConsoleMain.java                  主入口：Emacs 风格全屏查看器
  cli/BatchMain.java                    原来的非交互批处理执行器
src/test/java/                           JUnit 5 测试：SNBT、路径、命令执行、函数、批处理 CLI、调试 API、Emacs 查看器
examples/                               最小示例与标准数据包结构的演示
src/main/resources/wiki/                内置内部 wiki 的中英文页面
src/main/resources/language/            界面语言 JSON
docs/DEBUG_API.md                       编辑器调试 API 与 NeoForge 接入文档
docs/TEST_COVERAGE.md                   测试覆盖说明
CHANGELOG.md / CHANGELOG_EN.md          更新日志（中 / 英）
```

## 测试

```powershell
.\gradlew.bat test
.\gradlew.bat ciTest
```

`test` 与 `ciTest` 都运行完整测试套件。覆盖范围包括 SNBT/NBT、命令与 execute、函数与宏、调试器 API、编辑器、终端字节流、服务端/客户端与控制台；详细覆盖说明见 [docs/TEST_COVERAGE.md](docs/TEST_COVERAGE.md)。

## 更新日志

完整更新记录见 [CHANGELOG.md](CHANGELOG.md)，英文版见 [CHANGELOG_EN.md](CHANGELOG_EN.md)。

## 参与改进

RedTrace 仍在持续完善，很多命令边界和调试交互都是在实际使用中一点点补齐的。使用过程中如果遇到异常、发现模拟结果与预期不符，或对编辑器体验有新的想法，欢迎通过 Issue 一起讨论；如果你愿意直接动手改进，也欢迎提交 PR。

为了让问题更容易定位，反馈时建议附上一段可复现的 `.mcfunction`、必要的 storage 初始值、实际输出以及你期望的结果；涉及界面、快捷键或调试流程的改动，说明操作步骤和使用场景会很有帮助。无论是修正一个小的行为偏差，还是补充新的命令支持，每一份反馈和贡献都很有价值。

## 与原版的差别和限制

RedTrace 是解释器而不是完整的 Minecraft 服务端，只实现明确的命令子集。完整支持范围、边界行为和限制见内部 wiki 的“命令与数据速查”及其详细参考页；嵌入调试 API 的限制见 [docs/DEBUG_API.md](docs/DEBUG_API.md)。

## 关于 AI 辅助

本项目在代码编写、问题排查、测试补充和文档整理过程中使用了 AI 辅助工具。相关产出均经过维护者审阅、验证和整理后纳入项目；功能设计、最终代码和发布内容由维护者负责。

## 许可证

本项目采用 [MIT License](LICENSE)，版权所有 (c) 2026 BXWBB。你可以自由使用、修改、分发本项目，包括用于商业用途，但需要保留原始版权声明和许可证声明。
