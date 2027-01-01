# RedTrace

**中文** | [English](README_EN.md)

**当前版本：v1.3.0**

> **模拟目标：Minecraft Java 版 26.3**

RedTrace 是一个用 Java 编写的 **Minecraft Java 版 26.3 `.mcfunction` 函数文件模拟器**。它在内存中维护 `storage`、`scoreboard` 等纯数据组件，以及 `say`、`tellraw`、`title` 等纯客户端输出组件，并解释执行受支持的指令；调试时还可启动真实 Minecraft 服务器处理实体、方块等真实世界状态（见「架构前提」）。它适合用来验证数据包里的数据变换、条件分支、函数调用和宏展开逻辑。

它包含三种入口：主控制台 `ConsoleMain` 是一个**仿 Emacs 的多窗口文本编辑器**（带目录列表、语法高亮和断点）；嵌入 NeoForge 模组或其他 JVM 程序的**调试器 API**（断点、单步、暂停、调用栈、变量检查）；以及原来的**批处理命令行执行器** `BatchMain`。

> RedTrace 实现的是一个**明确的命令子集**，不是 Minecraft 服务端，也不能加载真实世界存档。支持范围见下文；未列出的原版命令、NBT 来源和游戏机制都不在支持范围内。

## 架构前提

RedTrace 与真实 Minecraft 服务器采用以下硬性分工：

- **RedTrace 负责模拟**：所有纯数据组件（`storage`、`scoreboard` 等）以及所有纯客户端输出组件（`say`、`tellraw`、`title` 等）。
- **真实 Minecraft 服务器负责模拟**：实体、方块等依赖真实世界状态的组件。

RedTrace 不在本地重建实体、方块或世界存档；需要真实世界状态的命令应由真实服务器执行。当前版本在服务端路径中（调试模式，或普通模式已注入/检测到可用服务端时）通过 Minecraft 服务端控制台命令接口接通真实服务端：就绪后冻结游戏、把当前游戏上下文的全部 gamerule 规则同步到服务端、把当前已加载实体的 NBT 读回游戏上下文，并通过命令镜像与服务端优先适配器执行命令（普通命令成功后按执行顺序发送，`tellraw` 先发送再输出本地格式化文本，`tag remove`/计分板目标删除先发送再同步本地，非 dummy 计分板在读取前按需刷新）；`execute`、`function`、`return` 只在本地调度，不重复发送，但 `execute ... run` 中实际执行的叶子命令会补回最终执行上下文，按 `execute as <执行者UUID> [at <坐标实体UUID>] [positioned <x> <y> <z>] run <叶子命令>` 发送（`tp`/`teleport` 另外显式补回 `rotated`，见对应小节），每个最终到达 `run` 的实体分支各发一条，宏函数发送已经替换参数后的命令。当前仍由本地解释器决定执行顺序、条件和函数展开，其他需要真实世界状态的命令仍需先由本地解析器支持，现有本地支持范围仍以“支持的命令”为准。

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

## Emacs 风格控制台编辑器

主类 [ConsoleMain.java](src/main/java/io/github/bxwbb/cli/ConsoleMain.java) 打开的是单终端、多窗口的 Emacs 风格全屏编辑界面：

```text
say one
say two
──────────────────────────────────────────────────────────────
-- NORMAL --  -:---  demo.mcfunction        All L1 C0  [RW]
Opened E:\...\demo.mcfunction
```

上面第二条分隔线实际显示为反显的 **mode line**，最后一条是 **echo area / minibuffer**。借鉴 Vim，当前模式徽标放在上方白底 mode line 的最左端并单独着色：蓝色 `-- NORMAL --`、绿色 `-- DEBUG --`、淡紫 `-- DIRED --`；徽标右侧是选中窗口的反显白底内容（`-:**-` / `-:---`、文件名、位置 `Top/Bot/百分比 L行 C列` 和 `[RW]` / `[RO]`）。未选中窗口的 mode line 改为暗灰色，配色徽标仍保留以区分选中窗口。echo area 只显示消息、前缀按键提示或 minibuffer 输入，且全终端共享一行。普通文本文件和 `*scratch*` 可以编辑和保存；目录列表和输出缓冲区只读。支持多窗口，但没有撤销或宏。

```powershell
# 在真实终端里直接打开文件；省略文件则显示 *RedTrace Menu* 启动菜单
java -jar build\libs\RedTrace-1.3.0-cli-all.jar examples\hello.mcfunction

# 帮助和按键列表
java -jar build\libs\RedTrace-1.3.0-cli-all.jar --help
```

不指定文件启动时显示只读的 `*RedTrace Menu*` 启动菜单：终端足够高时顶部显示 [title.txt](src/main/resources/title.txt) 的字符拼 RedTrace 标志，否则回退为简洁的 `RedTrace` 文字标题；版本、分隔线和字符按钮成列居中显示，按钮为 `[ 打开文件... ]`、`[ 新建空白缓冲区 ]`、`[ 交互式教程... ]`、`[ 内部 wiki... ]`、`[ 设置... ]`、`[ 退出 RedTrace ]`。用上下方向键或 `C-p`/`C-n` 循环选择，当前项反显并带 `>` 标记，`Enter` 确认，选项多时自动滚动保持选中项可见。进入“设置...”后可选“语言：…”，语言页提供 `简体中文`、`English` 和 `< 返回`；确认后立即重绘菜单并写回 `RedTrace.ini` 的 `language=`（其他配置行保留）。`C-x C-f` 也可以直接打开文件，`C-x C-c` 退出。菜单逻辑封装为可复用的 `ChoiceMenu`；之前的字符欢迎页 `WelcomeScreen` 保留但当前不再作为启动页。

### 快捷键

| 按键 | 功能 |
| --- | --- |
| `C-x C-f` | 打开文件或目录（Find file），默认预填当前文件路径（scratch 为当前目录）；`Tab` 补全，`C-p`/`C-n` 翻阅会话内路径历史 |
| `C-x C-s` / `C-x s` | 保存当前文件（`save-buffer`；单独 `C-s` 不是保存）。第二键 `s` 不带 Ctrl，供 Windows Terminal 使用。普通模式下也可直接按 `C-c s` 保存 |
| `C-x C-w` | 另存为（`write-file`），在 minibuffer 输入目标路径 |
| `C-x C-c` | 退出；有未保存修改时在 minibuffer 询问 `yes` / `no` |
| `C-x space` | 在 `.mcfunction` 文件中设置或清除当前行断点（先按 `C-x`，再按空格） |
| `C-x 2` | 在下方拆分选中窗口（`split-window-below`），新窗口显示同一缓冲区并被选中 |
| `C-x 3` | 在右侧拆分选中窗口（`split-window-right`），新窗口显示同一缓冲区并被选中 |
| `C-x o` | 切换到下一个窗口（`other-window`） |
| `C-x 0` | 删除选中窗口（`delete-window`） |
| `C-x 1` | 只保留选中窗口（`delete-other-windows`） |
| `C-x ^` / `C-x -` | 把选中窗口增高 / 变矮 1 行 |
| `C-x }` / `C-x {` | 把选中窗口加宽 / 变窄 1 列 |
| `C-x +` | 均匀平衡所有窗口（`balance-windows`） |
| `C-SPC` | 在当前光标处设置 mark，之后移动光标形成 Emacs region；选区在实际文本上显示深灰蓝背景高亮（支持多行、软换行续行和只读输出窗口，保留语法前景色），mode line 同时显示 `[MARK]` |
| `M-g g` / `M-g M-g` | 跳转到行（`goto-line`）：在 minibuffer 输入 1 起始行号并回车，光标移到该行行首并滚动到可见；空输入回到当前行行首，非数字/非正数提示错误，超出范围夹到缓冲区最后一行；`C-g`/`Esc` 取消 |
| `C-x h` | mark 缓冲区开头并把点移到末尾，选中整个缓冲区 |
| `M-w` | 复制当前 region 到内部 kill ring 并同步到系统剪贴板（AWT 带 owner/重试/回读确认，失败时自动回退 Windows PowerShell `Set-Clipboard` 或 `pbcopy`/`wl-copy`/`xclip`/`xsel`）；复制的是缓冲区逻辑纯文本，不含 ANSI 颜色码或终端换行，只读输出窗口也可用 |
| `C-w` | 剪切当前 region（仅可编辑缓冲区）；只读缓冲区只提示 `Buffer is read-only`，不会修改内容 |
| `C-y` | 在光标处粘贴最近复制/剪切的文本，支持多行文本（内部 kill ring 为空时尝试读取系统剪贴板） |
| `C-g` | 取消 mark、当前前缀或 minibuffer 输入 |
| `M-x` | 打开底部 `M-x ` 命令 minibuffer：输入 Emacs 命令名后 `Enter` 执行；`Tab` 补全命令名（唯一匹配、公共前缀、分页候选），`C-p`/`C-n` 翻阅本次会话命令历史，空输入重复上次命令 |
| `C-c C-r` | 运行当前已保存的 `.mcfunction` 并在右侧显示结果；普通模式在 Minecraft 服务端可用时异步走服务端路径（不可用时本地同步回退），调试模式下带断点异步暂停 |
| `C-c C-t` / `C-c t` | 打开交互式教程目录；也可用 `M-x tutorial`。从教程文件返回时会拒绝未保存修改和活动调试会话 |
| `M-x wiki` | 打开内置内部 wiki 目录（操作流程与快捷键）；也可用别名 `M-x internal-wiki`，或从启动菜单 `Internal wiki...` 进入 |
| `C-c s` | 普通模式下保存当前文件（用于 cmd/Windows Terminal 中无法输入 `Ctrl+S` 的环境）；调试模式下是下一步（step over）：执行下一行并在完成后暂停，下一行是函数调用时整段执行。第二键是小写 `s`，**不带 Ctrl** |
| `C-c i` | 调试暂停时的步入（step into）：执行下一行并在完成后暂停；下一行是 `function` 或 `execute ... run function` 时进入被调函数，停在其第一行完成后。第二键是小写 `i`，**不带 Ctrl** |
| `C-c C-n` / `C-c n` | 调试暂停时继续执行到下一断点或结束；无暂停行时立即清除高亮 |
| `C-c C-f` | 调试暂停时释放/重新锁定源文件光标：释放后方向键、`C-n`/`C-p` 等可自由移动文件光标并滚动视口，再次按下回到当前暂停行及其内联执行树 |
| `C-c !` | 在当前 `.mcfunction` 行打开错误诊断悬浮卡片：显示源代码、出错列、原因、修复建议和补充说明；也可以把光标停在出错行等待卡片自动打开。`Esc` 关闭，关闭后光标不离开该行时不会自动重开 |
| `C-c C-d` | 进入调试模式，mode line 左端显示绿色 `-- DEBUG --` |
| `C-c C-q` | 退出调试模式并取消活动调试会话，清除高亮并恢复蓝色 `-- NORMAL --` |
| 可打印字符 | 在普通文本缓冲区当前光标处插入文本 |
| `Enter` | 文本缓冲区中换行；目录列表中打开选中的文件、进入子目录，或通过 `..` 返回上级 |
| `Backspace` / `Delete` / `C-d` | 删除光标前 / 后一个字符；行首退格或在行尾向后删除会合并相邻行 |
| `C-f` / `C-b` | 向前 / 向后移动一个字符（可跨行） |
| `C-n` / `C-p` | 下一行 / 上一行；尽量保持视觉列位置 |
| `C-a` / `C-e` | 行首 / 行尾 |
| `M-f` / `M-b` | 向前 / 向后移动一个单词（可跨行） |
| `M-<` / `M->` | 缓冲区开头 / 结尾 |
| `C-v` / `M-v` | 向下 / 向上翻一页 |
| `C-l` | 将当前行滚动到窗口中间（recenter） |
| 方向键、`Home` / `End`、`PageUp` / `PageDown` | 同等的光标 / 翻页移动 |
| `^`（`Shift+6`） | 在目录列表中返回上级目录 |

- `M-` 表示先按 `Esc`，再按对应键（例如 `M-f` 是 `Esc` 后按 `f`）；方向键等由终端转义序列解码。
- `M-x` 已接入可扩展的命令注册表，支持 `find-file`、`save-buffer`、`write-file`、`save-buffers-kill-terminal`、`goto-line`、`set-mark-command`、`kill-region`、`kill-ring-save`、`copy-region-as-kill`、`yank`、`mark-whole-buffer`、`recenter-top-bottom`、`beginning-of-buffer`、`end-of-buffer`、方向/行/单词/翻页移动、`split-window-below`、`split-window-right`、`other-window`、`delete-window`、`delete-other-windows`、`balance-windows`、窗口高度/宽度调整、`load-game-context`、`save-game-context`，以及 `redtrace-debug-mode`、`redtrace-exit-debug-mode`、`toggle-debug-mode`、`redtrace-run-current-function`、`tutorial`、`redtrace-step-over`、`redtrace-step-into`、`redtrace-continue`、`redtrace-toggle-breakpoint`、`mts`、`minecraft_test_server`。未定义命令会在 echo area 提示 `Undefined command: ...`。
- 普通 `C-c` **不是退出键**，也不会再触发终端的 SIGINT 中断进程：查看器在进入 raw 模式时会关闭 `ISIG`（以及 `IXON` 流控），让 `C-c` 作为普通按键交给编辑器处理。现在 `C-c` 是命令前缀：`C-c C-r` 模拟运行、`C-c C-d` 进入调试模式、`C-c C-q` 退出调试模式；如果只按 `C-c` 会等待第二个键，可用 `C-g` 取消。退出程序请使用 `C-x C-c`。
- 按下 `C-x` 或 `C-c` 前缀后，底部 echo area 会列出后续可用按键与功能，例如 `C-x- 2/3 Split o Other 0/1 Del {/} Width ^/- Height + Balance C-f Find s Save` 和 `C-c-  C-r Run  s Save  i Into  n Continue  C-d Debug  t Tutorial  C-q Exit  C-g Cancel`（普通模式；调试模式下 `s` 显示为 `Next`）。其中保存和调试下一步的第二键小写 `s` **不带 Ctrl**：`C-x s` 保存、`C-c s` 下一步；`C-c i` 的第二键是不带 Ctrl 的小写 `i`，表示步入（Ctrl-I 在终端中通常被解码为 Tab，代码也兼容 `C-c` 后按 Tab 触发同一步入命令）。Windows Terminal 会在终端层吞掉 `Ctrl+S`，所以旧的 `C-c C-s` 组合在这类终端不可用；`C-c s` 是下一步的正式快捷键。前缀提示只列常用键，完整窗口管理/调整按键和说明见下面几节；`C-g` 仍可取消任意前缀。
- `C-x C-f` 的 minibuffer 支持字符输入、`Backspace`、`Delete`、左右移动、`Home/End`、`C-a/C-e/C-b/C-f`；`Enter` 确认，`C-g`/`Esc` 取消。相对路径相对于进程当前工作目录，支持 `~` 展开。
- Find file 支持 Emacs 风格的 `Tab` 补全：唯一匹配时直接补全；目录会自动在末尾补路径分隔符；多个匹配时先补全公共前缀。到达公共前缀尽头后，第一次 `Tab` 显示 `Complete, but not unique`，再按一次 `Tab` 在 echo area 分页列出候选，继续按 `Tab` 翻页。按候选前缀继续输入可缩小范围；已完成补全时按 `Enter` 打开文件。
- Find file 每次打开会预填当前缓冲区的完整路径；`*scratch*` 等没有文件路径的缓冲区预填当前工作目录。该 minibuffer 内 `C-p` 向更旧的历史路径回溯、`C-n` 向较新的历史路径/本次原始草稿返回，行为类似 shell 命令历史；最多保留最近 100 条本次会话输入的路径，提交后即使打开失败也会记入历史。连续重复的路径不会进入历史（按绝对规范路径判重），`C-p`/`C-n` 也会跳过与当前草稿或当前显示项相同的相邻条目。
- 文件补全列出当前目录的文件和子目录；以 `.` 开头的隐藏项只有输入以 `.` 开头的前缀后才会显示。Windows 上匹配文件名时忽略大小写，并保留磁盘上的实际大小写。为了不额外弹出 Emacs 的 `*Completions*` 窗口，候选直接显示在 echo area。

### 游戏上下文

编辑器使用 `GameContext` 记录类表示运行函数时的游戏状态：

```java
public record GameContext(NbtStorage storage, Scoreboard scoreboard, long gameTicks,
                          Map<String, GameRuleValue> gameRules, List<NbtCompound> entities,
                          List<DimensionDefinition> dimensions, List<ReferencedBlock> blocks,
                          Teams teams)
```

- 每次打开编辑器都会持有一个全新的空白上下文（storage、计分板、团队集合、实体列表和引用方块列表为空，tick 为 0，维度为原版默认的三个维度）
- 普通模拟与调试模拟共用当前编辑器游戏上下文；运行产生的 storage/记分板变化会保留在当前上下文中
- `C-c C-l`：通过 minibuffer 文件选择和 `Tab` 路径补全加载游戏上下文文件
- `C-c C-w`：把当前上下文保存到文件；若调试处于暂停状态，会保存到当前暂停点为止的 storage、记分板和运行时间
- 调试暂停时，下方树控件顶层显示 `游戏上下文`，其子节点为 `存储`、`计分板`、`游戏规则`（58 条规则及当前值）、`实体`（每个实体的 NBT 字段层级）、`团队`（仅存在团队时显示，每个团队展开为显示名、颜色、友军伤害、隐身可见性、名牌与死亡消息可见性、碰撞规则、前缀、后缀和成员列表）、`维度`（每个维度 ID 及其定义字段层级）和 `引用方块`（每个引用方块的坐标、维度、已确定的类型、谓词检查缓存、方块实体三态和 NBT 字段层级）；后续游戏上下文内容会继续加入该根节点。该树就是原来的存储树控件，所在窗口/展开/选中/滚动行为不变。当前执行来源有执行者时，对应实体行的右侧显示 `执行者` 标记，实体 UUID 标签和节点路径保持不变
- 调试运行中不能读取或保存上下文；普通文件读取/写入失败会在 echo area 显示原因
- 保存格式为带 `format` / `version` 的 JSON 文件（默认建议文件名 `game_context.json`，当前 `version` 为 4，仍可读取 version 1/2/3 文件）；storage 的每个根以 SNBT 字符串保存以保留 NBT 类型，计分板保存 objectives、每个持有者的分数与 `trigger` 启用状态，`gameTicks` 保存模拟时间，`entities` 保存实体数据列表，`dimensions` 保存维度 ID 和维度定义，`blocks` 保存引用方块列表，`teams` 保存团队列表（名称、显示名、各项设置和成员）
- API 可通过 `MinecraftContext.snapshot()` / `load(GameContext)`、`DebugSession.getGameContext()` / `loadGameContext(GameContext)` 以及 `GameContextFiles.save/load` 使用同一上下文文件
- 实体列表是纯数据 `List<NbtCompound>`：每个元素是一个 unnamed NBT 复合标签，字段遵循 Minecraft Java 版实体数据格式（`id` 命名空间 ID，`Pos` 为 3 个 double 的位置，`Motion` 为 3 个 double 的速度，`Rotation` 为 2 个 float 的 yaw/pitch，`UUID` 为 4 个 int 的整型数组；还可包含 `OnGround`、`Tags`、`Passengers`、`data` 等原版字段）。NBT 类型完整保留，`Passengers` 等嵌套复合标签/列表也按原结构递归保存
- 上下文 JSON 中 `entities` 是 SNBT 字符串数组（每项对应一个实体复合标签），使用 `GameContext.entities()` 读取、`GameContext.withEntities(List<NbtCompound>)` 或 `MinecraftContext.entities(List<NbtCompound>)` 替换；实体作为纯数据可被目标选择器和相关命令读取/匹配；仍不模拟移动、碰撞、AI、物理等行为
- 调试启动时会在服务端就绪后执行 `execute as @e run data get entity @s`，把返回的实体 NBT 填入/替换游戏上下文的 `entities`；调试树中的实体节点名称优先使用规范 UUID，缺少 UUID 时使用 `id` 类型名，再缺少时使用下标。由于启动前会清理 `world`，刚启动时通常没有实体，快照只包含查询时服务端已加载的实体；返回数据中缺少 `id` 时会执行 `execute as @a run data get entity @s UUID`，仅按 UUID 给对应玩家补上 `id:"minecraft:player"`；其他缺少 `id` 的实体保持原样，不再发送 `say` 或根据显示名推测类型；其余 NBT 按原样保存
- 维度列表是 `List<DimensionDefinition>`，每项保存资源位置 ID、原始维度定义 NBT（`type`、`generator` 等字段按数据包 JSON 解析后保存，不模拟维度生成）和由 `type` 解析出的 `coordinate_scale`（`coordinateScale()`；不写入上下文 JSON，加载数据包时会重新解析）。默认包含 `minecraft:overworld`、`minecraft:the_nether`、`minecraft:the_end`。每次模拟运行或调试开始时，会递归加载当前数据包的 `data/<namespace>/dimension/**.json` 与 `data/<namespace>/dimension_type/**.json`：维度按 ID 与上下文已有维度合并（数据包可以覆盖原版或已有同名维度，也可以添加自定义维度），维度类型中的 `coordinate_scale`（缺省 1.0，非数字或非正数报错）会用于解析包括已有维度在内的缩放值；无法解析的维度或维度类型文件会作为读取错误报告。上下文 JSON 的 `dimensions` 会保存/恢复该列表，调试树按维度 ID 展示定义字段层级
- 引用方块列表是 `List<ReferencedBlock>`，只保存命令实际引用到的方块，不保存整个世界。每个条目由 `dimension`、`x`、`y`、`z` 定位，包含可选的精确 `type`、`states`（方块状态属性名到状态值字符串的表；省略该字段表示状态未知，空对象 `{}` 表示已确认没有方块状态）、`typeChecks`（`#minecraft:beds`、`minecraft:chest` 等方块谓词探测结果的真假缓存）、`hasBlockEntity` 三态（`UNKNOWN`/`ABSENT`/`PRESENT`）以及方块实体 `nbt`。`type` 缺失表示类型未知而不是不匹配；`typeChecks` 未命中的谓词保持未知；`nbt` 只保存方块实体数据，不作为类型权威来源。调试树“游戏上下文 → 引用方块”按坐标显示每个方块，并展开 `dimension`、`x`、`y`、`z`、`type`、`states`（属性→值）、`typeChecks`、`hasBlockEntity`、`nbt` 字段。API 可通过 `GameContext.withBlocks(...)` / `block(...)` 和 `MinecraftContext.blocks(...)` / `putBlock(...)` / `block(...)` 读写，按维度与坐标去重。
- 团队集合是 `Teams`，按创建顺序保存 `Team`：每个团队包含名称（仅允许 `-`、`+`、`.`、`_`、`A-Z`、`a-z`、`0-9`，区分大小写）、显示名、颜色、`friendlyFire`、`seeFriendlyInvisibles`、`nametagVisibility`、`deathMessageVisibility`、`collisionRule`、`prefix`、`suffix` 和有序成员持有者列表。成员键与记分板实体持有者一致：有 `UUID` 的实体用 UUID 字符串，否则用 `@e[实体列表下标]`；也允许玩家名/离线玩家名和 `#` 虚拟持有者。一个持有者同一时间只属于一个团队，加入新团队会自动从旧团队移除；删除团队会同时移除全部成员关系。团队关系独立于实体 NBT 保存（原版实体 NBT 也不含有团队关系）。API 可通过 `GameContext.teams()` / `withTeams(...)` 和 `MinecraftContext.teams()` 读写；上下文 JSON 的 `teams` 数组会保存并恢复全部设置与成员，version 1/2/3 文件加载后团队为空。
- 内置 `GameRules` 默认表：按 Minecraft Java 版 26.3 收录 58 条游戏规则（名称、分类、Bool/Int 类型、默认值），初始化上下文时填入全部默认值；上下文文件中的 `gameRules` 会一并保存/恢复，使用 `gameRule(name)` 和 `withGameRule(name, GameRuleValue)` 读取或生成修改后的上下文。**已接入行为的规则只有 `max_command_sequence_length`（函数执行链限制，默认 65536；命令方块链未实现）和 `max_command_forks`（函数标签多目标调用及 `execute as/at` 分支的命令上下文计数）**；其余 56 条规则仍未实现，源码注释逐条标明状态
- `max_command_sequence_length` 限制同一轮运行中主函数及所有嵌套调用函数累计执行的命令数；实际生效上限还受 `SimulationOptions.maxCommands` 限制（取较小值）。超过时抛出 `SimulationLimitException` 并中止，错误信息会明确说明“仅实现函数执行链；命令方块链未实现”
- `max_command_forks` 在每个 `function #tag` 目标函数以及每个 `execute as/at/positioned as` 分支生成时扣减一个命令上下文预算，超过时抛出 `SimulationLimitException`；其余依赖真实实体/世界上下文的分叉尚未实现

### 界面语言与配置文件

编辑器启动时会在 **jar 包同目录**读取或创建 `RedTrace.ini`，并在同目录 `language/` 文件夹加载 JSON 语言文件：

```text
RedTrace-1.3.0-cli-all.jar
RedTrace.ini
language/
  zh_cn.json
  en_us.json
```

首次启动检测到中文系统时生成的 `RedTrace.ini`：

```ini
# RedTrace editor configuration
language=zh_cn
```

`language` 的值是 `language/` 下语言文件的文件名（不带 `.json`）。jar 内置了中文 `zh_cn` 和英文 `en_us`；如果启动时 `language/` 目录不存在，会自动创建并把这两份内置文件写进去，已存在的语言文件不会被覆盖。首次启动且配置里没有 `language=` 时，会读取 JVM 的系统语言自动选择：`zh*` → `zh_cn`，`en*` → `en_us`，其他语言回退中文，并把结果写入 `RedTrace.ini`。之后可在启动菜单的“设置...”→“语言”中切换；已有 `language=` 配置时，后续启动始终优先使用该配置，不会被系统语言覆盖。修改 ini 后重新启动编辑器也可切换语言。选中的语言文件不存在或无效时会回退到中文/内置语言。

想贡献新语言时，只需复制 `zh_cn.json` 或 `en_us.json` 为例如 `ja_jp.json`，翻译其中的 JSON 键值对，并把配置改成 `language=ja_jp`；无需重新构建 jar。JSON 的键是界面文案标识/英文原文，值是当前语言的实际显示文本。

### 函数识别与解析错误

启动菜单的“设置...”页只保留语言和 Minecraft 服务器设置，不再提供跳过无法解析行的选项。函数识别始终严格：

- 只要函数文件（包括主函数、被调函数和宏展开后的函数）中存在无法解析的命令行，包括 RedTrace 尚未支持的命令，整个函数就不会被识别，也不会执行其中任何一行。
- 错误会写入 `*RedTrace Output*`；被调用函数出错时错误归到调用它的那一行，调用者继续执行；入口标签中的无效目标函数会被跳过，同一标签的其他函数继续执行。
- 解析成功但执行时返回错误的命令仍按普通命令错误处理，不回滚已经执行的数据修改。
- 旧版 `RedTrace.ini` 中的 `skip_unparsable_lines` 会被忽略。

### Minecraft 服务器设置

启动菜单的 `设置... → Minecraft 服务器...` 可配置调试时自动启动的 Minecraft 服务器，并保存到 `RedTrace.ini`：

- 服务器 IP / 主机（默认 `127.0.0.1`）和端口（默认 `25565`）
- Java 25 可执行文件路径；留空时自动检测：优先检查 `JAVA_HOME` / `JDK_HOME` / `JRE_HOME` / `PATH`，再查 Windows Java/Adoptium/Microsoft/Azul/BellSoft 等注册表项、Mojang 启动器 `runtime`、常见 JDK 厂商安装目录以及 `.jdks`、`.gradle/jdks`、SDKMAN、Scoop 等用户目录；通过 JDK 的 `release` 文件（缺失时执行 `java -version`）筛选 Java 25+，未找到时不缓存空结果。Minecraft 26.3 官方服务端要求 Java 25，RedTrace 自身仍用 Java 21
- 下载代理：留空直连；`http://host:port` 为无认证 HTTP 代理（访问 HTTPS 下载地址时使用 CONNECT）；`socks5://host:port` 为无认证 SOCKS5 代理（`socks://` 也接受）；不支持代理认证和 `https://` 代理本身
- 客户端目录：默认是 JAR 同目录的 `minecraft-client/` 临时文件夹，用于存放下载的官方 26.3 客户端版本 JSON/jar、libraries、assets、游戏目录、natives 和运行日志；可填写相对 JAR 目录的路径或绝对路径，留空恢复默认；配置键为 `mc_client_dir`。该目录会在后续启动时复用，可随时删除以释放空间（下次启动会重新下载）；首次完整下载约 600 MB，请确保目标磁盘有足够空间
- EULA：默认未同意；选择后必须明确输入 `yes` 或 `no`。只有同意后才写入 `minecraft-server/26.3/eula.txt` 的 `eula=true`，拒绝则写 `eula=false`；官方协议地址 <https://aka.ms/MinecraftEULA>
- “下载并校验 Minecraft 26.3 服务端”：需先同意 EULA；读取 Mojang 官方 version manifest 定位 26.3，下载官方 `server.jar`（约 62.3 MB），校验大小和 Mojang SHA-1 后原子写入 `minecraft-server/26.3/server.jar` 并留下 `server.jar.sha1`；下载失败或校验失败会删除临时文件。下载在后台线程进行，echo area 显示解析/下载进度/结果，完成后刷新菜单为“已安装并校验”

对应配置键为 `mc_server_ip`、`mc_server_port`、`mc_server_java`、`mc_server_proxy`、`mc_server_eula`、`mc_client_dir`。在调试模式中按 `C-c C-r` 启动调试时，RedTrace 会以 `minecraft-server/26.3` 为工作目录运行 `java -jar server.jar nogui`：需要已下载并校验的 `server.jar`、已同意的 EULA 和可用的 Java 25。启动前会清理上次可能残留的运行文件，把设置中的 `mc_server_ip` / `mc_server_port` 写入 `server.properties` 的 `server-ip` / `server-port`，并强制写入 `online-mode=false`（正版验证始终关闭）、`white-list=false` 和 `enforce-whitelist=false`（白名单始终关闭，保证服务端可以直接进入；已有对应值会被覆盖）；读取到服务器日志中的 `Done ...! For help` 后自动向控制台发送 `tick freeze`（等价 `/tick freeze`），并按当前游戏上下文逐条发送 `gamerule <规则> <值>`（26.3 共 58 条）；冻结与全部规则同步完成后，RedTrace 还会在同一批就绪命令中依次执行 `execute as @a run data get entity @s UUID` 和 `execute as @e run data get entity @s`，用玩家 UUID 给对应实体补回 `id:"minecraft:player"`，把当前已加载实体的 NBT 填入游戏上下文；实体快照写入后调试会话才开始执行；整批就绪命令完成后，mode line 最右端的 `▣` 变为绿色。

调试正常结束、取消、重新运行、退出调试模式或退出程序时，RedTrace 会向服务器控制台发送 `stop` 并等待进程退出；超时则依次调用普通终止和强制终止。只有进程退出后才会递归删除 `world`、`logs`、`libraries`、`versions`、缓存等本次或上次调试生成的运行文件，保留 `server.jar`、`eula.txt`、`server.properties` 和下载校验标记 `server.jar.sha1`。`server.properties` 中除 `server-ip`、`server-port`、`online-mode`、`white-list` 和 `enforce-whitelist` 外的其他属性、注释和顺序会保留；除这些保留文件外，不要在 `minecraft-server/26.3` 中放置需要跨调试保留的自定义文件。调试启动前如果真实服务端尚未安装或 EULA 尚未同意，RedTrace 会直接询问是否接受 EULA；同意后缺少 `server.jar` 时自动下载并校验，完成后自动继续刚才的调试启动；已有服务端则补写 `eula.txt` 后继续，无需先进入设置页。Java 不可用、下载失败或无法创建服务器进程时，本次调试不会开始，原因会显示在 `*RedTrace Output*` 和 echo area。官方服务端 jar 不随本项目分发，由用户在同意 EULA 后从 Mojang 官方地址下载。

自动启动服务端（调试和普通服务端模拟）时，RedTrace 会在清理旧运行文件之后、启动服务端之前，把当前数据包中除函数目录（`function` / `functions`）和函数标签目录（`tags/function` / `tags/functions`）以外的内容复制到服务端的 `world/datapacks/redtrace-<数据包名>`。因此数据包里的附魔、维度/维度类型、谓词、物品修饰器、配方和普通标签会对服务端生效；函数和函数标签仍只由本地模拟调度。

### Minecraft 服务器控制台命令 API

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

### 函数与谓词超链接

- `.mcfunction` 中可跳转的函数名（直接 `function`、`execute ... run function`、`return run function`、`if/unless function` 等语法高亮标记的函数名/`#标签`）以亮青色加下划线显示；暂停行上的函数名同样加下划线
- 将光标放在函数名上按 `C-c g`（先按 `Ctrl-C`，再按小写 `g`，g 表示 go to definition）：按当前文件位于数据包 `data/...` 下的位置推断数据包根，打开对应 `data/<ns>/function/<path>.mcfunction`（兼容旧 `functions` 目录），光标定位到文件首行
- `#namespace:path` 函数标签会打开对应的 `data/<namespace>/tags/function/<path>.json`
- 选择器里的实体类型标签（`type=#namespace:path` / `type=!#namespace:path`）也可用 `C-c g` 跳转，打开 `data/<namespace>/tags/entity_type/<path>.json`；悬停预览同样生效，并可往返恢复每文件光标位置
- `execute if/unless block <pos> #namespace:path` 中的方块标签也以亮青色下划线显示并支持 `C-c g` 跳转，打开 `data/<namespace>/tags/block/<path>.json`（兼容旧 `blocks` 目录）；悬停预览和每文件光标恢复同样生效。含宏占位符的 `#$(name)` 在展开前不能静态定位，保持宏配色且不生成链接
- `execute if/unless predicate <namespace:path>` 的外部谓词 ID 也以亮青色下划线显示并支持 `C-c g` 跳转，打开 `data/<namespace>/predicate/<path>.json`（兼容旧 `predicates` 目录）；悬停预览和每文件光标恢复同样生效
- 跳转前会把来源路径与目标路径写入 Find file 历史（目标最新），随后可用 `C-x C-f` 的 `C-p`/`C-n` 在两个函数文件之间来回切换
- 光标不在可跳转链接上或目标不存在会在 echo area 提示；调试会话活动期间函数/标签/谓词跳转仍被拒绝，但调试树中选中的 `execute as` 调用者 UUID 超链接可用 `C-c g` 跳转到对应的“游戏上下文 → 实体”条目
- `C-c g` 不依赖 `Esc` 前缀或终端是否支持 Ctrl+Enter 扩展修饰键，也不会与普通 Enter、`C-g` 取消或 `C-c C-g` 冲突
- 悬停预览：光标在可解析的函数名/标签/谓词上持续停留约 `650ms` 后，会在当前行下方覆盖绘制一个字符边框小窗口，标题显示链接 ID，内容显示目标文件内容（不再设置固定行数/列数上限：宽度按标题和内容自然扩展，高度显示终端当前行下方能容纳的全部内容行，只限制在终端总边界内）；预览内容按目标文件类型语法高亮（`.mcfunction` 使用命令/关键字/字符串/数字/宏/函数超链接配色，标签/谓词 JSON 使用键/字符串/数字/布尔/null 配色），语法样式的 ANSI 重置不会清掉弹窗背景色；被弹窗部分遮挡的源行左右两侧仍保留原始 token 高亮和颜色；覆盖窗口不改变缓冲区文本、换行、实际光标或窗口布局。对于已调用过的宏函数（当前调试暂停或最近一次普通模拟/调试调用记录了参数），光标在宏行行首 `$` 上停留同样时间后会在原位置显示展开后的行：去掉行首 `$` 并把 `$(key)` 替换为实际值；光标离开或按键后恢复，缓冲区本身不变
- 光标离开链接、移动按键、切换到 minibuffer/前缀/调试模式、目标无法解析或下方空间不足时预览自动隐藏或不会出现；主循环每 16ms 检查一次输入，约每 `100ms` 运行一次悬停/诊断定时显示，按键后立即重绘；目标文件读取失败会安静地不显示预览
- 每个文件分别保存最后一次离开时的窗口光标与滚动状态（`lineIndex`、`charOffset`、`topLine`、`leftColumn`、`goalColumn`）：通过 `C-c g`、`C-x C-f`、Dired 或替换窗口缓冲区离开后再打开该文件会恢复原位置；首次打开的新文件仍从默认起始位置开始

### 多窗口（Emacs window）框架

这里说的 **window** 是 Emacs 意义上的终端内窗口/窗格（viewport），不是操作系统窗口。主控制台仍只有一个终端窗口，但终端内部可以拆出多个 Emacs 窗口，为以后显示输出和调试面板提供基础。

- [EditorWindow.java](src/main/java/io/github/bxwbb/editor/EditorWindow.java)：一个窗口持有自己当前显示的 `EditorBuffer`、光标行列、目标列、垂直滚动 `topLine` 和水平滚动 `leftColumn`。窗口之间共享缓冲区对象时，文本修改立刻对所有显示它的窗口可见，但光标和滚动位置互不影响。
- [WindowLayout.java](src/main/java/io/github/bxwbb/editor/WindowLayout.java)：不可变的二叉分割树，叶子是窗口，内部节点是上下堆叠（`STACKED`）或左右并排（`SIDE_BY_SIDE`），每个分割带第一个子节点占可用空间的比例。`EmacsSession` 保存选中窗口和布局树，提供 `windows()`、`selectedWindow()`、`splitWindowBelow()`、`splitWindowRight()`、`otherWindow()`、`deleteSelectedWindow()`、`deleteOtherWindows()`、`showBufferInWindow(window, buffer)` 以及窗口大小调整 API。`WindowLayout.Plan` 同时计算每个窗口的矩形位置和分隔线段。
- 渲染器按布局树把终端分给各个窗口：相邻窗口之间保留 1 行/列绘制制表符分隔线——上下窗口之间是 `─`，左右窗口之间是 `│`，交点根据真实连接方向使用 `┬`、`┴`、`├`、`┤`、`┼`，并用暗灰色绘制。每个窗口有独立的文本区域和自己的 mode line；整个终端最后一行仍是全局 echo area（minibuffer 也是全局的）。选中窗口的 mode line 其余部分反显白底，其他窗口为暗灰色，彩色模式徽标在所有窗口各自保留。

窗口按键：

- `C-x 2`：将选中窗口上下拆分，新窗口在下方并成为选中窗口。`C-x 3`：左右拆分，新窗口在右侧并成为选中窗口。拆分出的新窗口初始显示同一个缓冲区，沿用当前光标和滚动位置，之后可独立移动。
- `C-x o`：按布局树的从左到右、从上到下顺序循环选择下一个窗口，echo area 显示 `Window 2/3` 之类的序号。`C-x 0`：删除选中窗口并自动选中下一个存活窗口；`C-x 1`：只保留选中窗口，恢复全屏大小。
- 大小调整：`C-x ^` 把选中窗口增高 1 行，`C-x -` 把选中窗口变矮 1 行；`C-x }` 把选中窗口加宽 1 列，`C-x {` 把选中窗口变窄 1 列；`C-x +` 把所有窗口的分割恢复为均匀的 50/50。调整会作用于选中窗口最近的同方向父级分割，把增减的量从相邻窗口借入/归还；如果最近一层已经受最小尺寸限制，会继续尝试更高层的同方向祖先。如果没有任何可调整的拆分，显示 `No split window to resize in that direction`；已经到最小尺寸则显示 `Cannot resize further: window is at minimum size`。
- 为在没有 prefix 参数时也能直接缩小，`C-x -` 在本实现里简化为“把选中窗口变矮 1 行”，不同于原版 Emacs 的 `C-x -`（`shrink-window-if-larger-than-buffer`）。大小比例保存在分割树里，因此调过大小后改变终端整体尺寸会按这些比例重新分配，而不是每次重绘都重置；`C-x +` 会递归清掉所有自定义比例恢复均匀。
- 多窗口后 `C-x C-f` / Dired `Enter` 只替换**选中窗口**的缓冲区，其他窗口继续显示原来的文件。在不同窗口中打开不同文件后，各窗口独立保存自己的光标、滚动位置和显示缓冲区；同一缓冲区是否已修改属于缓冲区自身，因此显示它的所有窗口 mode line 会同时显示 `-:**-`，保存后同时清除。
- `showBufferInWindow(window, buffer)` 可以在不读文件、不写磁盘的情况下，把已经存在的 `EditorBuffer` 交给指定窗口显示。`C-c C-r` 的 `*RedTrace Output*` 模拟结果窗口就是通过这个接口放进右侧窗口的；当前没有通用的 `display-buffer` 自动目标选择规则，也还没有 `*Messages*` 或专门的调试缓冲区。
- 默认新拆分的窗口按可用空间近似平分（余数给后半部分），分隔线各占 1 行/列；重绘、翻页、行号/列号、断点栏和水平滚动都按各自窗口大小计算。上下拆出的每个窗口至少需要 1 行文本加 1 行 mode line（加上分隔线整体至少 5 行）；左右拆出的每个窗口至少 12 列（加上分隔线整体至少 25 列），否则显示 `Window is too small to split below/right` 并保持原布局。窗口调小同样遵守这些最小尺寸。终端缩小到无法容纳当前分割时会退化为只保留选中窗口，并提示 `Window layout collapsed: terminal too small`。
- 删除窗口的数据保护：如果被删的窗口是某个**已修改缓冲区**的唯一显示窗口，`C-x 0` 会拒绝并提示先保存；如果其他窗口显示着选中窗口没有显示的已修改缓冲区，`C-x 1` 也会拒绝。若同一个已修改缓冲区仍由另一个窗口显示，则可正常删除窗口，不会丢失内容。替换窗口缓冲区（`C-x C-f` 或 `showBufferInWindow`）同样先检查该窗口的旧缓冲区是否已修改且没有其他窗口显示。
- 目前是窗口与大小调整框架：暂不支持保存窗口布局、缓冲区列表/`C-x b` 切换、同屏多个 frame、滚动其他窗口、通用自动弹出窗口等高级功能；除了 `C-c C-r` 固定打开的右侧模拟结果窗口外没有其他自动弹窗。本框架还没有可恢复隐藏缓冲区的列表：未修改的旧缓冲区在替换/删除窗口后可被回收；已修改的旧缓冲区在没有其他窗口显示时会被拒绝替换/删除，因此不会静默丢失。

### 基本编辑与保存

- 普通文本文件（包括 `.mcfunction`、`.txt` 等）和 `*scratch*` 都是可编辑缓冲区。输入可打印字符会插入到光标处，`Enter` 在当前光标位置拆行，`Backspace` / `Delete` / `C-d` 删除相邻字符并支持跨行合并；光标可以按前述 Emacs 按键自由移动。目录列表（Dired）和输出缓冲区保持只读。
- mode line 最左端显示 Vim 风格模式徽标：普通文本为蓝底 `-- NORMAL --`、调试模式为绿底 `-- DEBUG --`、只读目录列表为淡紫底 `-- DIRED --`；这三个徽标文本走语言文件，中文分别显示 `-- 普通模式 --`、`-- 调试模式 --`、`-- 目录模式 --`，颜色不受翻译影响。mode line 最右端显示 `▣` 表示 Minecraft 服务器状态：灰色=未运行、黄色=启动中、绿色=运行；状态由调试服务器的进程生命周期实时更新，且窄窗口中也优先保留该指示灯。选中窗口徽标之后的 mode line 保持原来的反显白底，未选中窗口为暗灰色。`-:**-` 表示缓冲区自打开/上次保存后已修改，`-:---` 表示未修改；右侧 `[RW]` 表示可编辑，`[RO]` 用于只读缓冲区（目录列表、输出窗口等）。echo area 只显示消息或前缀提示。语法高亮会随编辑后的文本立即重新计算。
- 普通模式下按 `C-c s`、`C-x C-s` 或 `C-x s` 都可以保存当前缓冲区（调试模式下 `C-c s` 保持下一步语义）：有文件名时写回当前路径并清除已修改标记，echo area 显示 `Wrote <路径>`；未修改时显示 `(No changes need to be saved)`；`*scratch*` 没有文件名时会转入 `Write file: ` 提示。保存使用 UTF-8，尽量保留打开文件时的 BOM 以及换行风格（LF、CRLF 或 CR）并把内存中的行按原风格写回；保存失败（例如目标是目录或无写权限）时保留修改状态并显示 `Save failed: ...`。
- `C-x C-w` 打开 `Write file: ` minibuffer，已有路径会预填为当前文件路径，和 `C-x C-f` 一样支持 `Tab` 补全。目标不存在时直接写入并把缓冲区绑定到新路径，原文件保持不变；目标已存在且不是当前路径时，会在 minibuffer 询问 `File exists; overwrite? (yes or no) `，只有输入 `yes`（或 `y`）才覆盖。另存为成功后，当前文件的断点会迁移到新路径。
- 有未保存修改时，`C-x C-f` / `openFile` 打开其他文件会被拒绝并提示 `Unsaved changes; save with C-c s or C-x C-w first`，防止当前单缓冲区模型悄悄丢掉修改；`C-x C-c` 会询问 `Modified buffer; really quit? (yes or no) `，回答 `yes` / `y` 才退出。
- 单独 `C-s` **不是保存**：按 Emacs 原版它是增量搜索的前缀，本实现暂未提供搜索，因此提示 `C-s is undefined; save with C-c s (or C-x C-s)`。**Windows Terminal/cmd 的限制**：实测 Windows Terminal 1.25 会在终端层把 `Ctrl+S` 当作 XOFF 吞掉；即使 raw 模式里 `ISIG=false`、`IXON=false`，`Ctrl+S` 也不会作为字节进入 JLine，反而会暂停输出，`Ctrl+Q` 只恢复输出、不会补发这个按键。因此在这些终端中保存应使用普通模式的 `C-c s`、不带 Ctrl 的 `C-x s`，或者使用不经过 `Ctrl+S` 的 `C-x C-w` 另存为。`C-c C-d`、`C-c C-q`、`C-x C-c`、`C-x C-w` 不经过 `Ctrl+S`。
- echo area 还显示 `Opened ...`、`Wrote ...`、`Save failed: ...`、`(No changes need to be saved)`、`End of buffer` 等消息。在目录列表中按普通字符、`Backspace`、`Delete` 等只读键会提示 `Buffer is read-only`；在文本缓冲区它们执行正常的编辑/删除操作。
- 整个终端最底行始终是全局 echo area；每个 Emacs 窗口有自己的 mode line，其最左端显示彩色模式徽标。各窗口长行独立水平滚动，制表符按 8 列展开，wide 字符按两列处理，控制字符（包括 ESC）会显示成 `^X` 形式而不会发给终端。目录列表也可以与普通文件并排/上下显示在不同窗口中。
- 行号栏有诊断错误（解析错误、参数校验错误和运行期错误）的行号使用红色背景、白色加粗文字，即使该行不是当前行或光标未移动过去也可见；当前错误行也使用红色背景而不是普通的橙色当前行行号。
- 打开 `.mcfunction` 文件时会启用简单的语法高亮，采用柔和的 Catppuccin Mocha 风格配色：命令名（`say`、`tellraw`、`data`、`function`、`execute`、`return`、`random`、`gamerule`、`team`、`effect`、`kill`、`summon`）为粗体柔和蓝 `#89B4FA`，`gamerule` 后面的规则名（包括 `execute ... run gamerule` 内的规则名）和 `tag` 的 `add`/`remove` 后面的标签名为粗体亮天蓝 `#89DCEB`，仅按语法位置着色、不校验目标是否存在；常用子命令/操作符/类型/布尔关键字为淡紫 `#CBA6F7`，字符串（`say` 的整段消息，以及 `tellraw` 文本组件中的字符串值）为柔和绿 `#A6E3A1`；`tellraw` 的目标选择器按选择器配色，文本组件按 JSON 语法区分键、字符串、数字和布尔值，数字（带 `b/s/L/f/d` 等后缀）为桃色 `#FAB387`，仅行首第一个字符为 `#` 的注释为灰紫 `#7F849C`，宏行开头的 `$` 与 `$(宏参数)` 占位符使用反色（淡黄 `#F9E2AF` 背景、黑色文字），目标选择器变量（`@e`、`@a`、`@p`、`@r`、`@s`）为青绿 `#94E2D5`，`[key=value,...]` 中的参数键为淡紫 `#CBA6F7`、参数值为柔和绿 `#A6E3A1`，括号/逗号/等号保持普通文本；选择器 `scores={...}` 的记分项名为粗体亮天蓝 `#89DCEB`、分数/范围为桃色，花括号/逗号/等号保持普通文本；`type=#...`/`type=!#...` 引用的实体类型标签 `#namespace:path` 额外使用亮青下划线（与函数超链接相同）；`execute as/at/in/positioned/entity/block` 关键字为淡紫（`if`/`unless` 也是淡紫）；`in` 后的维度 ID（可省略 `minecraft:`）为粉色 `#F5C2E7`。`execute if/unless block` 中的坐标（`~` 相对坐标含偏移以及数字坐标）为桃色 `#FAB387`，方块 ID 为青绿 `#94E2D5`，`#方块标签` 为亮青下划线链接，方块状态 `[state=value,...]` 的属性名为粗体亮天蓝 `#89DCEB`、值按 SNBT 词法着色（字符串绿、数字桃、布尔 `true/false` 紫），方块实体 NBT 也按 SNBT 词法着色。`summon` 命令名（含 `execute ... summon` 子命令）同样为命令蓝，实体类型（可省略 `minecraft:`）为粉色 `#F5C2E7`；`summon` 的可选坐标与 `execute positioned` 的三维坐标为桃色，`summon` 的 NBT 也按 SNBT 词法着色。`effect` 命令名（含 `execute ... run effect`）为命令蓝，`give`/`clear`、`infinite` 与 `true`/`false` 为关键字紫，目标选择器/实体名沿用实体目标配色，效果 ID（可带 `minecraft:` 前缀）为粉色，`seconds`/`amplifier` 为桃色数字。`execute positioned as <targets>` 中的 `positioned`、`as` 为关键字紫，后面的目标选择器按常规选择器配色。`execute store result|success score <targets> <objective>` 的 `store`/`result`/`success`/`score` 为关键字紫，选择器目标使用上述三段选择器配色，其他目标（玩家名/UUID/`#` 虚拟玩家名/`*`）与目标记分项为粗体亮天蓝 `#89DCEB`，目标或记分项中的 `$(宏)` 为淡黄。`execute if/unless score` 的 `score`、比较运算符和 `matches` 为关键字紫，目标/源选择器使用三段选择器配色，玩家名/UUID/`*` 与两个记分项为粗体亮天蓝 `#89DCEB`，`matches` 后的整数范围为桃色。`execute if/unless predicate <namespace:path>` 的外部谓词 ID 使用粗体亮青下划线（与函数超链接相同，`C-c g` 打开谓词 JSON，支持悬停预览），整个 ID（含 `random2.5` 这样的数字路径段）作为一个 token 着色，不再把末尾 `.5` 拆成数字；内联谓词 SNBT 保持 SNBT/数字/字符串着色。**`data` 命令使用专属参数着色**：`data get block/entity/storage`、`data remove`、`data merge` 和 `data modify ... set/merge/append/prepend/insert/compute`（含 `from storage`、`string storage`、`compute default`）中的 storage 资源位置和 NBT 路径键名为粗体亮天蓝 `#89DCEB`，路径下标、`insert` 下标和 `get` 的 `scale` 为桃色，引号键为绿色，`$(宏)` 为淡黄，`value`/`merge`/`compute default` 后面的 SNBT 按 SNBT 词法着色（字符串绿、数字桃、`true/false` 紫、键名粗体亮天蓝）；`data get block <pos>` 的三个坐标为桃色，`data get entity <target>` 的裸玩家名/UUID/自定义名为青绿（带引号名称仍为绿色，选择器保持原有选择器配色和 `type=#...` 链接）；`data merge block <pos> <nbt>` 的坐标按桃色坐标着色，`data merge entity <target> <nbt>` 的目标选择器、裸名称和引号名称沿用 `data get entity` 规则，`data merge ...` 的 NBT 参数按 SNBT 词法着色；`data modify block/entity` 的坐标、目标和 NBT 路径沿用同类规则，例如 `data modify entity @s ... DeathLootTable ...` 中的 `DeathLootTable` 为粗体亮天蓝路径键。`data modify ... from/string (block|entity|storage)` 中的目标关键字、坐标、实体目标、资源位置和路径沿用同一套着色，切片起止下标为桃色；`compute default|block|entity (integer|float)` 的目标与类型为关键字紫、block 坐标为桃色、entity 目标按实体目标着色，后面的数值提供器 SNBT 按 SNBT 词法着色。`execute if/unless data storage ...` 的 storage ID、路径或 SNBT 条件也按同一规则着色，不会影响后面的 `run` 等 execute 结构。数据包 `data/<namespace>/tags/...` 下的函数标签/实体类型标签 `.json` 文件启用只读 JSON 语法高亮：对象键为粗体蓝、字符串值为柔和绿、数字为桃色、`true/false/null` 为淡紫、注释为灰紫，不改变文本、宽度、光标或滚动。**`function` 后面的完整函数 id（包括 `execute ... run function id`、`return run function id`、`execute if/unless function id` 里的 id）用粗体亮青 `#74C7EC` 单独高亮**；字符串消息里的 `function` 不会误判。暂停行的整行淡蓝背景会覆盖普通语法配色，但函数 id 改用同背景上的粗体深青 `#00698C`，因此暂停在函数调用行时仍能清楚看到被调函数名。颜色使用 24-bit ANSI SGR，由 JLine 按终端能力降级；其他类型的文件和目录列表不着色。高亮只改变颜色，不改变文本、显示宽度、光标位置、水平滚动、补全或 Dired 行为。
- 当前仍未实现撤销/重做、增量搜索或可配置的窗口布局持久化；区域选择、剪切/复制/粘贴、软换行和断点持久化已在上文实现。`Delete` 与 `C-d` 作用相同，都是向后删除。

### 终端与退出码

- `ConsoleMain` 需要真实的交互式终端（TTY）。在重定向输出、CI 等非交互环境会提示并返回退出码 `2`。Gradle 的 `run` 任务或 IDE 运行窗口若没有分配真正终端，请在 Windows Terminal / PowerShell 里直接运行 `java -cp ...` 或 `java -jar ...`。
- 退出码：`0` 正常退出或显示帮助/版本；`1` 终端读写错误；`2` 参数错误或不是交互式终端。

### 普通模式模拟运行结果窗口（`C-c C-r`）

- 普通模式下的 `C-c C-r`：要求当前选中窗口是已保存的普通 `.mcfunction`。有未保存修改时拒绝并提示 `Save buffer before simulation (C-x s)`；`.txt`、`*scratch*`、Dired、输出缓冲区会提示 `Simulation is only supported in .mcfunction files`。
- 模拟用 [FunctionSimulator](src/main/java/io/github/bxwbb/simulate/FunctionSimulator.java) 和 `SimulationOptions.defaults()` 执行一次当前文件（默认最多 100000 条命令），沿用当前游戏上下文，不重置 storage；数据包根目录和批处理 CLI 一样默认从文件路径推断。它不设置断点、不暂停等待输入，也不写回 `.mcfunction` 文件。
- 服务端可用时（已注入服务端生命周期，或配置目录中已安装并校验 `server.jar`），普通模式 `C-c C-r` 会先异步启动 Minecraft 服务端，执行与会话调试相同的 `tick freeze`、gamerule 同步和实体快照加载，然后在后台用服务端镜像执行模拟：非 dummy 计分板按需同步、`tellraw` 先发送再输出格式化文本、`tag`/计分板目标删除等服务端优先命令都走同一路径。成功后显示普通格式的 `RedTrace simulation run` 报告，随后停止并清理服务端。服务端启动失败、启动前退出或模拟中抛出异常时，会停止服务端并回退到本地同步模拟，在 echo area 附加原因。
- 普通模式 `C-c C-r` 不读取断点、不暂停、不高亮；普通模式下 `C-c s` 是保存，`C-c i` / `C-c C-n` 没有活动调试会话时不会启动任何东西；调试模式下 `C-c s` 仍是下一步。启动服务端和后台模拟期间会拒绝再次运行、进入调试模式和文本编辑；完成后恢复。
- 第一次运行会在源窗口右侧拆出结果窗口，但**选中窗口、光标和焦点仍留在源窗口**。结果窗口不是选中窗口，只是显示只读的 `*RedTrace Output*`；可用 `C-x o` 切过去滚动查看，再 `C-x o` 回来。
- 重复运行会复用同一个结果窗口并刷新它的内容，不会继续多拆窗口；刷新会新建一个只读报告缓冲区并重置结果窗口的滚动位置。若结果窗口已被关闭（`C-x 0` / `C-x 1`）或已经被换成别的缓冲区，下一次运行会重新在源窗口右侧拆一个新结果窗口。右侧空间不足时提示 `Window is too small to open simulation output on the right`，不会运行也不会拆窗。
- `*RedTrace Output*` 是不绑定文件的虚拟只读 `EditorBuffer`：没有路径、没有修改标记，mode line 显示 `[RO]`，不能编辑、保存或另存为（只提示 `Buffer is read-only`）；退出编辑器后不保留。可以像普通只读窗口一样用光标/翻页/滚动键阅读，也可以用 `C-x C-f` 替换该窗口的缓冲区。
- 报告开头显示 `RedTrace simulation run`、`File:`、`Status:`（`OK` / `completed with errors` / `aborted: ...`）和 `Commands: <执行数>  Failed: <失败数>`。其后按模拟顺序列出：
  - 直接显示聊天可见文本（无 `[聊天]` 前缀）：`say` 消息以及 `tellraw` 文本组件的可见文本，颜色/粗体/斜体等以 ANSI 样式显示
  - `[数据] <path> = <SNBT>`：`data get` 产生的结果
  - `[错误] <位置> | <原因>`：命令错误；普通命令出错后仍继续执行后续行，与模拟器一致
- `[警告] <位置> | <原因>`：非命令错误警告，包括目标选择器没有匹配实体，以及 `data get/merge/modify/remove entity` 找不到目标实体（选择器无匹配、名称或 UUID 不存在）；不计入 `Failed`，普通模拟仍继续执行后续行
  - `[中止] ...` 或语法诊断：执行上限/递归等中止、主函数语法错误等致命问题
  - 如果没有聊天或数据输出，报告显示 `(no chat or data output)`，仍然有状态和命令计数
- 运行完成后 echo area 显示摘要：成功为 `Simulation finished: commands=N; see *RedTrace Output*`；有失败命令为 `Simulation finished with N failed command(s); ...`；有语法错误/中止为 `Simulation failed: ...`。报告不会像 `--trace` 那样列出每条成功执行的命令；服务端路径会把实际执行的命令同步到真实服务端（其中 `tellraw` 会先发送给服务端），本地回退路径则完全在内存中模拟。
- `tellraw` 文本组件的详细支持范围见下方 `tellraw` 与“Java 版格式化代码”小节；颜色、粗体和斜体的 ANSI 样式会在可显示样式的输出窗口中渲染，非法 JSON 组件作为该条命令错误报告。

### 交互式教程（初始菜单 / `M-x tutorial`）

- 初始界面新增 `Interactive tutorial...` 按钮，打开课程目录。目录显示十节课的完成状态与总进度，每节课进入后是“一步一个动作”的交互式流程，示例文件只保留可运行命令，说明由底部的当前步骤提示和右侧面板给出：
  1. 第 1 课：编辑器基础（12 步）——界面导览（文件窗口、教程面板、mode line、echo area）、上/下/左/右移动光标的 4 个独立练习、输入注释并 `C-c s` 保存、`C-c C-r` 运行、`C-x o` 切到输出窗口再切回来；
  2. 第 2 课：光标闯关（13 步）——在 64 行的闯关地图里按顺序到达 13 个检查点：`[1DOWN]`、`[2UP]`、`[3RIGHT]`、`[4LEFT]` 练习四个方向；长行用 `C-e`/`C-a` 到行尾/行首；用 `M-f`/`M-b` 按词移动到 `TENGOAL§` 的 `§` 和 `TENGOAL` 开头；用 `M-<`/`M->` 到缓冲区首尾；最后用 `C-v`/`M-v` 翻到下半页/上半页并细调到 `[11PAGEDOWN]`、`[12PAGEUP]`。每一关都要求光标真正停在检查点上：带方括号的检查点必须停在标签最左边的 `[` 上（不是数字或中间），`C-e` 停在行尾、`C-a` 停在行首，每一步提示都会写明精确目标；同时验证确实使用了对应的移动命令（例如 `M-f` 必须让“按词前进”计数增加），只按 Enter 或随便按方向键不会过关；
  3. 第 3 课：窗口、前缀键与 M-x（5 步）——`C-x 2` 分窗、`C-x o` 切窗、焦点窗口 mode line 的说明、`C-x 1` 收窗、`C-x C-f` + `Tab` 打开示例；
  4. 第 4 课：运行第一条命令（3 步）——`C-c C-r`、`C-x o` 查看 `*RedTrace Output*`、返回文件窗口；
  5. 第 5 课：`execute` 条件与结果存储（3 步）——运行包含 `if`/`unless data` 与 `execute store result` 的示例并查看输出；
  6. 第 6 课：函数与宏（5 步）——运行入口函数、查看输出、返回，然后把光标停在 `rt_tutorial:greet_macro` 上等待约 300ms；悬停预览出现后本步自动推进，最后按 `C-c g` 打开函数；
  7. 第 7 课：断点与调试（13 步）——在第一条 `say` 行（也就是 `execute ... run function` 上一行）按 `C-x space` 设置断点（行号栏出现红色圆点）、`C-c C-d` 进入调试模式、`C-c C-r` 启动并暂停在断点；暂停后按 `Enter` 展开 Game context，按 `C-n`/`C-p` 逐层选中 `Storage` 和 `rt_demo:demo` 并展开查看 `count`；按 `C-c s` 触发下一行 `execute ... run function` 的 execute 预演执行树和 `i Into / s Over` 提示（提示保留在 echo area），再按 `i` 步入 `debug_step.mcfunction`；在函数内按 `C-c s` 步过一行，按 `C-c n` 继续到结束，最后 `C-c C-q` 退出调试；
  8. 第 8 课：服务端、客户端与游戏上下文（6 步）——说明如何用 `M-x` 输入 `mts -s`/`mts -rs` 手动启动服务端（含 `-Xms`/`-Xmx`、EULA/下载与 `Settings -> Minecraft server` 设置）；**服务端启动并进入 `RUNNING` 后第 1 步会自动进入下一步**，暂时不想启动也可按 `Enter` 跳过；随后实际按 `M-x` 运行 `mts` 查看用法（只显示帮助，不启动服务端）；再说明 `mts -j "PlayerName"` 加入客户端、`mts -c`/`-u`/`-ue`/`-us` 服务端命令、`C-c C-l`/`C-c C-w` 载入/保存游戏上下文，以及 mode line 最右端灰/黄/绿的服务端状态；
  9. 第 9 课：编辑器工具与诊断（12 步）——实际用 `C-SPC` 设 mark、移动光标选中区域、`M-w` 复制、`C-g` 取消、`C-x h` 全选、`C-w` 剪切、`C-y` 粘贴回来并 `C-c s` 保存；随后说明 `C-x C-f` 的 Dired（`Enter` 打开、`^` 返回上级、目录只读）、`C-c !` 诊断卡片与 `Esc` 关闭、函数/标签/谓词/方块/实体/物品链接的 `C-c g` 与悬停预览、`M-x` 补全/历史、`M-g g`、`C-l`、`C-x +`/`C-x ^`/`C-x -`/`C-x }`/`C-x {` 等导航与窗口尺寸操作；
  10. 第 10 课：命令与数据速查（7 步）——先用 4 步说明 `data`/NBT、计分板与世界命令、`say`/`tellraw`/`title` 输出、`execute`/`function`/`return` 与宏参数；然后实际按 `C-c C-r` 运行包含 `data merge`/`data get`、`scoreboard` 和 `execute store` 的练习文件，`C-x o` 查看结果，再返回文件窗口。
- “光标闯关”的地图文件以只读缓冲区打开：mode line 显示 `[RO]`，尝试编辑只会提示缓冲区只读，不会破坏检查点；从教程目录进入或通过 `C-x C-f`/`M-x find-file` 手动打开都保持只读。该课不使用整窗聚光高亮，让地图、光标和检查点保留原有语法高亮，避免教程高亮盖住目标。
- 首次打开某节课时，RedTrace 把内置示例从 JAR 复制到应用目录的 `tutorial/<语言>/`（多函数示例保留 `data/.../function/` 结构）；之后打开不会覆盖你的修改。完成进度保存在 `tutorial/progress`，切换界面语言后仍保留。
- 内置示例只在首次打开或重置时写入。旧版本已经生成过调试和命令课程文件时不会自动升级；要看到本版更新后的调试示例（`execute ... run function`）和命令练习文件，请在课程目录执行 `Reset tutorial examples`（会清空进度），或删除 `tutorial/<语言>/` 后重新进入课程。新增的“光标闯关”文件会自动复制，但如果目录里已有同名文件则保留旧内容。
- 选中课程后在右侧打开只读的 `*Tutorial*` 步骤面板，面板顶部显示课程/步骤编号和当前一步，下面固定给出界面说明：左侧是文件窗口，右侧是本教程面板，文件窗口底行是 mode line（`-- NORMAL --` 表示可编辑，`-:**-` 表示未保存），屏幕最底行是 echo area。面板不受底部消息影响，始终可见；它不参与 `C-x o` 的窗口循环，窗口拆分/删除后会自动恢复。底部 echo area 同时显示简短的 `[教程 N/10 | 步骤 M/K] 指令`；调试选择提示激活时保留该提示。
- 聚光高亮只保留在真正的界面导览中：第 1 课开头的 4 个界面导览步骤依次高亮文件窗口、教程面板、mode line、echo area；之后的操作步骤不再用整窗黄色高亮覆盖内容，保留代码语法高亮、选区、光标以及调试暂停行/Game context 树/execute 树的原始样式。mode line/echo area 的说明步骤仍会高亮对应细条并绘制连接线。
- 焦点窗口的 mode line 会反显亮起；按 `C-x o` 切换窗口时，亮起的 mode line 会跟随焦点移动。窗口课拆窗后会专门停下来解释这一点，并高亮当前焦点窗口的 mode line。
- 对 mode line 和 echo area 这类只有一行的细条区域，不再使用箭头，而是从右侧教程面板拉出一条**实心方块连接线**：先在教程面板当前步骤所在行向左横穿，再沿目标列垂直向下，最后在目标行放一个红色圆点。连接线故意做得非常醒目，并会暂时覆盖沿途内容；它只改渲染结果，不修改文件或光标。
- 第 1 课分别用 4 个独立步骤练习向下（`C-n`/方向键下）、向上（`C-p`/方向键上）、向右（`C-f`/方向键右）、向左（`C-b`/方向键左）移动；`Enter` 是插入新行，不会完成向下移动步骤。第 2 课的“光标闯关”把行首行尾、按词移动、缓冲区首尾和翻页都做成了必须到达检查点的关卡，不再只有一段让用户“自己试试”的说明。第 9 课的 `M-w`、`C-w`、`C-y` 会用真实缓冲区和 echo area 反馈验证，最后一步保存恢复后的文件。
- 光标闯关的检查点在每次按键处理结束后立即判断，不等下一轮定时刷新；终端主循环每 16ms 检查一次输入，并在按键后立即重绘，后台悬停/诊断和服务器 tick 仍按约 100ms 运行。
- 只显示当前步骤，不提前列出后续步骤。完成指令要求的操作（移动到检查点、保存、拆窗、运行、切到输出窗口、设置断点、展开调试树、悬停等待预览、调试单步等）后自动推进到下一步，并立即刷新右侧面板和底部提示。无关操作不会推进；操作反馈会短暂显示，移动光标或继续操作后恢复当前步骤提示。调试的 `i Into / s Over` 提示出现时 echo area 会保留该提示，当前步骤仍在右侧面板显示。全部步骤完成后才记录该课完成，目录中显示 `[done]` 并更新“已完成 N / 10 课”。
- 教程完成后会自动关闭本次运行打开的只读 `*RedTrace Output*` 窗口，回到文件窗口和教程面板。界面导览和步骤提示里的 mode line 徽标使用当前语言的本地化文本：中文显示 `-- 普通模式 --`，英文显示 `-- NORMAL --`。
- 目录中的 `Reset tutorial examples` 会先进入确认页，确认后覆盖当前语言的教程文件并清空进度。
- 在教程文件中按 `C-c C-t`、`C-c t` 或 `M-x tutorial` 返回课程目录；有未保存修改或活动调试会话时会拒绝返回并提示，避免丢失内容。课程示例使用 `data storage`，因此可以反复运行而不依赖预先存在的计分项。

### 内部 wiki（初始菜单 / `M-x wiki`）

- 初始菜单新增 `Internal wiki...` 按钮，打开只读的内部 wiki 目录。目录列出 9 个页面：快速开始与常用流程、快捷键总表、编辑/选区与保存、窗口/目录与导航、运行命令与输出、调试流程、服务端/客户端与游戏上下文、命令与数据速查、教程与本 wiki。
- 页面内容内置于 JAR 的 `wiki/<语言>/`，按当前界面语言加载，不写入应用目录；`M-x wiki`（别名 `internal-wiki`）也可从任意未修改缓冲区返回目录。
- 页面是只读缓冲区（mode line 显示 `[RO]`）；标题以蓝色加粗显示，`[wiki:xxx]` 链接以青色下划线显示。把光标移到链接行按 `Enter` 打开目标页面，`[wiki:index]` 返回目录。非链接行按 `Enter` 只提示 `No wiki link on this line`，不会修改内容。
- 打开 wiki 目录或页面时会拒绝未保存修改和活动调试会话；查看 wiki 不会改动文件或缓冲区状态。

### 错误诊断悬浮卡片（`C-c !`）

- 在 `.mcfunction` 缓冲区中，把光标放在出错行上按 `C-c !`（或 `M-x show-diagnostic`）显示悬浮卡片；光标在同一行停留 300ms 也会自动打开，但函数链接预览不会抢占诊断行。卡片只覆盖屏幕局部，不改动缓冲区文本、光标或保存内容。
- 卡片标题显示行号、解析错误时的列号以及“解析错误 / 参数错误 / 暂不支持 / 执行错误”。正文依次显示带语法高亮的原始命令行、用 `^` 指向出错列的脱字符、原因，以及可选的修复建议和补充说明；底部边框显示 `Esc 关闭`。
- 解析错误直接根据当前缓冲区内容解析，包括尚未保存的修改：
  - 未知或拼错的命令显示 `无法识别命令 "exectue"`，与已实现命令足够接近时追加 `是否想输入 "execute"？`。
  - 已知原版命令（例如 `give`、`teleport`）或尚未实现的命令/语法显示“尚未支持”，并列出当前版本支持的顶层命令。
  - 其他语法错误转换为“命令不完整”“此处出现了意外内容”等说明，仍保留行号和列号。
- 参数错误：`gamerule` 命令在编辑阶段复用运行时的 58 条规则表和同样的值类型/范围校验，并继续区分大小写。例如 `gamerule keepInventory true` 会立即显示 `Unknown game rule: keepInventory` 和 `是否想输入 "keep_inventory"？`；布尔规则写入非 `true`/`false`、整数规则写入非 32 位整数也会在相应值的列报错。检查覆盖 `execute ... run gamerule`、`return run gamerule` 和嵌套 `execute`；宏展开行保留到运行时处理。同一行已有静态诊断时，不会再用泛化的运行期错误覆盖它。
- 运行期错误：普通模拟与调试运行中失败的 `.mcfunction` 行，在该缓冲区内容尚未改变时也支持卡片。原因沿用 `*RedTrace Output*` 中的命令错误文本；只有能从“不支持…”错误文本中确定出错 token 时才显示列号和脱字符，否则只显示行号和原始命令，不伪造列号。
- `Esc`、移动光标或其他按键会关闭卡片；`Esc` 关闭后只要光标不离开出错行就不自动重开，离开该行再回来才重新计时。没有诊断时按 `C-c !` 会在 echo area 说明；非 `.mcfunction` 缓冲区则提示只支持此类文件。
- 卡片按窗口宽度换行（最大宽度 100 列），长命令和长提示会拆成多行；终端高度不足时保留标题和开头内容，末行用 `...` 表示省略。

### 目录列表（简易 Dired）

当 `C-x C-f` 最终选中的是一个目录时——无论是直接在 minibuffer 里输入目录路径后按 `Enter`，还是用 `Tab` 补全目录再按 `Enter`，或者在命令行把目录作为启动参数——查看器会在选中窗口中显示只读的目录列表，该窗口 mode line 左端徽标变成淡紫底 `-- DIRED --`：

```text
  E:\QianQueYunTing\RedTrace\examples

  ../
  pack/
  hello.mcfunction
```

- 用平时相同的 `C-n` / `C-p`、方向键或 `C-v` / `M-v` 在当前目录列表里移动光标。
- 在文件行按 `Enter`：打开该文件，回到普通文本查看。
- 在目录行按 `Enter`：进入该目录并显示它的列表。
- 在 `../` 行按 `Enter`，或在目录列表中按 `^`：返回上级目录。
- 列表固定先显示 `../`，然后按“目录在前、文件在后”排序（同类内按名称忽略大小写排序）。列表会显示隐藏文件；标题路径行和空行不是可打开项，按 `Enter` 只显示 `No file on this line`。
- 这是简化的 Dired：不包含标记、重命名、删除、复制、搜索等原版 Dired 操作，只实现浏览目录以及用光标和 `Enter` 选择。
- 打开失败会保留当前缓冲区，并把错误显示在 echo area；启动参数里的文件不存在时以 `*scratch*` 启动并显示同样错误。

## 调试

### 断点

- 在 `.mcfunction` 行上按 `C-x space` 设置/清除当前行断点；已设置断点的行在最左侧显示柔和红色 `●`，echo area 显示 `Breakpoint set at 文件名:行号` 或 `Breakpoint cleared at ...`。断点圆点占用独立断点栏，不改变文本内容、光标列、水平滚动和 mode line 的 `C` 列。
- 设置断点只允许在普通 `.mcfunction` 文件缓冲区中进行：`.txt`、`*scratch*`、目录列表等会拒绝 `C-x space` 并显示 `Breakpoints are only supported in .mcfunction files`，不会添加圆点。
- 开始在调试模式运行时会把当前会话所有断点快照同步给 `DebugSession`；暂停或运行期间也可以增删断点，会同步到活动会话。
- 断点按文件的规范化绝对路径和 1 起始行号持久化到用户配置目录（Windows 为 `%APPDATA%\RedTrace\breakpoints.properties`，其他系统为 `~/.redtrace/RedTrace/breakpoints.properties`）；增删、换行/删除行、另存为迁移和清空都会立即写回，重启编辑器后自动恢复。可用 JVM 属性 `-Dredtrace.breakpoints.file=...` 指定其他持久化文件。

### 调试模式

主控制台现在提供最基本的交互式断点调试：

- 调试模式下的服务端路径与是否单步无关：不设置断点直接运行、`C-c C-n` 连续运行到结束以及 `C-c s` / `C-c i` 单步都使用同一个 `ServerCommandMirror`；单步只改变暂停位置。普通模式的服务端运行路径见“普通模式模拟运行结果窗口（`C-c C-r`）”。
- `C-c C-d`：进入调试模式。mode line 左端徽标从蓝色 `-- NORMAL --` 变成绿色 `-- DEBUG --`，echo area 显示 `Entered debug mode`。已经在调试模式时再按显示 `Already in debug mode`。
- `C-c C-r`（调试模式中）：以当前已保存的 `.mcfunction` 为主函数异步启动 `DebugSession`，输出仍进入右侧只读的 `*RedTrace Output*`，焦点留在源窗口。启动 `DebugSession` 前会启动 Minecraft 26.3 服务器；启动、自动冻结、gamerule 同步和实体快照流程见“Minecraft 服务器设置”小节，实体快照写入后调试会话才开始。调试模拟中每条在本地成功执行的最终命令（包括函数体内、`execute ... run`、`return run` 和宏展开后的命令）都会按执行顺序逐条同步发送到服务端；`execute`、`function`、`return` 这些容器只由本地调度，不会重复发送。`execute ... run` 中的叶子命令会按最终执行上下文发送为 `execute as <执行者UUID> [at <坐标实体UUID>] [positioned <最终坐标>] run <叶子命令>`，每个最终到达 `run` 的实体分支各发一条；`as`/`at`/`positioned as` 匹配的每个实体会分别出现在对应命令中（`positioned as` 使用解析后的绝对坐标），`at` 之后被 `positioned` 覆盖时同时保留最终绝对坐标；函数体内和 `if/unless function` 条件中的叶子命令同样沿用所属 execute 上下文。条件、`store` 与函数调度仍只由本地解释器决定。启动前会按需准备真实服务端：缺少服务端或尚未同意 EULA 时，直接询问 EULA（已同意则跳过询问），同意后缺少文件时自动下载并在完成后自动继续本次调试；Java 不可用、下载失败或无法创建服务器进程时本次调试不会开始。与普通模式 `C-c C-r` 的区别是：它会读取 `C-x space` 设置的断点，并在断点处暂停。停止在入口或把命令错误当作暂停点都已关闭：`stopOnEntry=false`、`stopOnCommandError=false`，普通命令错误仍记录但继续运行。主控制台的调试会话使用 `pauseAfterCommand=true`：普通断点行先执行完成，再停在这一行，所以暂停行下方显示的就是这条指令刚才产生的摘要。**含函数调用的行是例外**：如果断点正好命中 `function` 或 `execute ... run function` 调用行，会先停在该行**执行前**（此时还没有执行被调函数，函数名已高亮，之后可按 `C-c i` 步入或 `C-c s` 执行整个函数）。
- `C-c s`（先按 `Ctrl+C`，再按不带 Ctrl 的小写 `s`）：调试暂停时的“下一步”（step over）。从当前暂停行继续，执行下一行完成后停在该行；如果下一行是 `function` 调用，会**完整执行被调函数**（函数内部所有命令都会执行，聊天输出和 storage 变化都会保留），只是不进入被调函数内部逐行调试，执行完整个函数后停在调用者这一行。如果当前正停在尚未执行的函数调用行（断点命中或步入遇到），`C-c s` 也会完整执行该函数，并在调用行完成后暂停（此时摘要和 storage 变化会显示在这条调用行上）。没有暂停的会话时显示 `No active debug session`；运行中显示 `Program is running`。原来的 `C-c C-s` 需要使用 `Ctrl+S`，已被 Windows Terminal 在终端层吞掉，因此不再是正式快捷键；代码仅在会传递 Ctrl-S 的其他终端保留兼容。
- `C-c i`（先按 `Ctrl+C`，再按不带 Ctrl 的小写 `i`）：调试暂停时的“步入”（step into）。从当前暂停行继续：如果下一行是 `function` 调用，会进入被调函数并打开它的 `.mcfunction`，在该函数第一行执行完成后暂停；`execute ... run function ...` 以及 `return run function ...` 嵌套调用同样会进入。**进入函数后可以继续步入更深层调用**：如果函数第一行（或步入过程中遇到的下一条目标命令）又是 `function` / `execute ... run function`，会先停在该调用行执行前，再按 `C-c i` 就继续进入下一层；按 `C-c s` 则整体执行该层函数并在该调用行完成后暂停。进入后 `C-c s` 在函数内部逐行执行，`C-c C-n` 继续到下一断点或结束；函数逐行执行完最后一行后回到调用者继续调试，整个调试结束后源窗口仍恢复原主函数缓冲区、光标和滚动位置。下一行不是函数调用时，步入执行它并在完成后停在该行。没有暂停的会话或运行中分别提示 `No active debug session` / `Program is running`。
- 步进前预演：下一条可执行命令会调用函数、且预演不会判定为多个函数调用目标分支时，按 `C-c s` 会先在暂停行下显示只读预演树，再提示 `下一行会调用函数：i 步入  s 步进  (C-g Cancel)`。预演使用当前游戏上下文的 storage、计分板、实体列表、引用方块列表、当前执行来源（执行者下标、位置和维度）以及数据包和内置原版 26.3 的 `tags/entity_type` 实体类型标签、`tags/block` 中的方块标签、`tags/item` 中的物品标签，按分支求值 `if/unless`（含 `if/unless entity`、`if/unless block` 和 `if/unless items`）、`as/at/in/positioned`（含 `positioned as`）和 `store`；`if/unless block` 会显示执行维度、方块位置、方块谓词和匹配结果；`as` 节点列出匹配的调用者 UUID（带下划线超链接），该调用者分支后续的条件、store、嵌套子命令和 `run` 步骤都嵌在调用者节点下。`if/unless` 不成立，或 `as/at/positioned as` 匹配 0 个实体时显示“分支执行中断：后续子命令不执行”，不会出现步入/步进提示，也不会显示“条件已通过”。含 `if/unless function` 或随机提供器时不做确定性预演，仍按原方式保守提示；按 `C-g` 取消预演会恢复原暂停行和 trace。
- `execute ... run function` 的多目标分支逐个询问：当预演确定一条命令会有多个实际到达函数调用的目标分支时，`C-c s` / `C-c i` 会进入分支步进模式，不再对整个 `execute` 只询问一次。它按目标选择器返回顺序在每个分支调用函数前暂停，echo area 显示当前分支序号、总分支数和 `@s` 的 UUID 前 8 位，格式为 `函数调用分支 1/2（00000001…）：i 步入  s 步进  (C-g 跳过剩余)`；源窗口保持高亮该 `execute` 行，并在该行下方显示当前 `execute` 执行树快照：根节点标明正在询问的分支，已完成分支显示真实 `run` 节点和执行结果，当前分支显示待执行命令与等待选择。选择 `i` 只进入当前分支的函数，逐行调试完并返回后继续询问下一个分支；选择 `s` 只完整执行当前分支的函数，然后继续询问下一个。最后一个分支处理完后停在 `execute` 行，可继续单步或继续运行。按 `C-c C-n` / `C-c n` 继续，或在分支询问时按 `C-g`，会取消剩余分支询问并继续运行剩余分支。目标顺序由选择器决定；需要稳定顺序时使用 `sort=nearest`/`sort=furthest` 和 `limit`。单分支或预演无法确定的情况仍使用原来的整行提示。
- `C-c C-n`（或 `C-c n`）：调试暂停时继续执行到下一个断点行完成后暂停，或继续到程序结束。按下后当前行高亮、黄色箭头和摘要立即消失（此时没有暂停行）；若又命中下一个断点，只在新暂停行显示它的箭头、高亮和这条新暂停行的摘要。
- `C-c C-f`：调试暂停时释放或重新锁定源文件光标。释放后，上下方向键、`C-n`/`C-p`、`C-b`/`C-f`、翻页键等不再操作暂停行下方的内联游戏上下文与 execute 树，而是按普通方式移动文件光标；视口随光标上下滚动，可查看暂停行下方的代码。再次按 `C-c C-f` 会把光标放回当前暂停行并重新显示内联摘要和调试树。开始下一步/继续、命中断点或退出调试后自动恢复锁定；仅当调试已暂停且当前窗口是暂停源窗口时生效。释放光标只允许移动和滚动，调试期间仍不能编辑文本。
- `C-c C-q`：退出调试模式并取消仍活动的调试会话；高亮消失，源窗口恢复运行前的主函数缓冲区和光标，mode line 徽标恢复 `-- NORMAL --`；同时停止 Minecraft 服务器并清理运行文件。如果本来不在调试模式，显示 `Not in debug mode`。

#### 暂停与内联摘要

调试暂停与高亮：

- 启动调试运行后，源窗口仍是选中窗口、光标原位置保留；输出窗口在右侧。如果命中断点，源窗口定位到暂停处的函数文件和行（被调用的函数会自动打开在源窗口中，原来的主函数缓冲区会保留到调试结束后恢复）。**只高亮当前暂停这一行**：它的代码行和下面的内联执行摘要组成一个淡蓝色块（背景色 RGB 173,216,255，横跨当前窗口文本区含空白尾格）；暂停代码行按 token 保留命令、关键字、字符串、数字、选择器、标签、实体 ID 等语法高亮，并使用适合浅蓝底的深色配色；函数名继续使用深青色加粗下划线链接。之前执行过的行、尚未执行的行都保持普通的代码高亮，不保留蓝色背景、箭头或摘要。
- 当前暂停行断点栏的最左侧显示一个**黄色小箭头 `▸`**（RGB 255,215,0）；若该行有断点，粉红色圆点保留在箭头右边形成 `▸●`，没有断点时箭头右侧为空；普通断点行仍只显示 `●`。箭头只属于当前暂停行，随 `C-c s` / `C-c i` 移动到新的暂停行；开始下一步/步入/继续、继续到结束或退出调试后立即消失。旧暂停行不再有箭头、高亮或摘要。
- 当前暂停行的代码行下面会插入一块摘要：**上方一行整行淡蓝空行 → 摘要文本（每条占一行，缩进两个空格）→ 下方一行整行淡蓝空行**。暂停代码行和这些空行/摘要行使用同一个淡蓝色背景，所以看起来是一整块高度扩展的高亮区域。摘要只显示当前暂停行这一条的刚执行结果，不累计之前任何行的摘要。
- 摘要只在真正暂停时显示，而且每次暂停只显示当前暂停行的摘要。按 `C-c s` 或 `C-c C-n` 开始执行后如果没有暂停行，当前行的蓝底、摘要和箭头立即隐藏；下一次暂停时旧暂停行的摘要已经清除，只在新暂停行显示它自己的摘要。同一行再次执行时显示最新一次结果即可。调试结束仍恢复运行前的主函数缓冲区和原光标位置。
- `execute` 的 `as` 子命令在暂停行执行树中单独成组：`as 子命令` 节点下按当前游戏上下文实体筛选结果列出所有调用者，节点标题为调用者 UUID，UUID 以亮青色、粗体、下划线显示为超链接；该调用者分支后续的条件、store、嵌套子命令和 `run` 结果都嵌在调用者节点下。选中调用者 UUID 行按 `C-c g` 会展开并选中“游戏上下文 → 实体”中的对应条目；实体已不在当前调试树中时在 echo area 提示找不到实体。
- 当“游戏上下文 → 实体”树中的顶层实体节点被选中（节点标签显示该实体的规范 UUID）时，按 `C-c g` 会通过调试服务端发送一条可点击传送的 tellraw：显示绿色下划线文本 `[点击传送至 <UUID>]`，点击执行 `tp <x> <y> <z>`（替换为该实体的 `Pos`），悬停显示名称（以该 UUID 为 selector）、实体类型（按 `id` 本地化）和规范 UUID；这里使用 `show_text`，因为 26.3 客户端的 `show_entity` 悬停只在开启 F3+H 高级提示框时显示。仅选中节点、用方向键/`C-n`/`C-p` 移动、左右方向键移动，或从 `execute as` 调用者 UUID 链接用 `C-c g` 跳转到实体节点都不会发送；必须让实体节点处于选中状态后再按 `C-c g`。实体字段子节点不触发。命令通过服务端 `send` 发送、不等待控制台反馈；调试服务端未运行时在 echo area 提示且不发送，实体缺少 UUID、`id`、`Pos` 时也不发送。
- 摘要总结每条命令做了什么：`say`/`tellraw` 直接显示可见聊天文本（不再添加 `[聊天]` 前缀；摘要内保持深色）；`data get` 显示 `[数据] 路径 = 值`；`data modify` / `data remove` / `data merge storage` 显示 storage 前后快照的差异（如 `storage demo:data n: 1 → 3`、`storage demo:data n: 新增 7`、`…: 删除（原值 …）`，列表元素按 `[下标]` 展开）；命令错误显示 `[错误] 原因`；`function` 调用显示 `调用函数 <id>（执行 N 行）`；条件不成立的 `execute` 显示 `条件不成立，未执行`；其他成功指令回退为 `执行成功（结果 N）`。每条命令最多保留 6 行变化摘要，超出时折叠为 `… 还有 N 项数据变化`，单值过长会截断；摘要跟踪 storage、记分板和游戏规则变化，文本颜色仍保持深色以保证在淡蓝底上可读，右侧报告仍保留完整的聊天/数据/错误输出。摘要只在左侧源窗口内联显示，不会写进右侧报告。
- 摘要文字下方保留原来的淡蓝空行后，**再空一行**，然后显示一个可交互的 storage 树。树也属于暂停块：未选中的节点行沿用淡蓝色背景；当前选中的节点整行使用白色背景（RGB 255,255,255）和深色文字，与原有编辑器光标无关。唯一的白色选中行可在所有树节点间移动。
- 树的结构是 `存储 → 各 storage id → 子树`：根节点名称是 `存储`；第二层是当前暂停时 storage 中所有 id，按字典序排列（例如 `alpha:data`、`minecraft:__memory__`）；storage 根复合标签的每个键、键对应的复合标签子键、列表/数组元素继续递归展开。复合标签子节点名称是键名（按 NBT 插入顺序）；列表/数组元素名称是 `[0]`、`[1]` 等下标；标量、空复合标签、空列表/空数组都是叶子。**除了复合标签和普通列表（`[]`）之外，所有节点都在名称后显示自己的当前值**：字节 `1b`、短整 `2s`、整型 `3`、长整 `4L`、单精度浮点 `1.5f`、双精度浮点 `2.5d`、字符串 `"io.github.bxwbb.text.Test"`；字节/整型/长整型数组也显示整个数组值，例如 `[B;1b,2b]`、`[I;1,2]`、`[L;1L,2L]`。复合标签和普通列表由子节点展示结构，本行不重复整个容器值。完整格式例如 `"" class "io.github.bxwbb.text.Test"`、`I count 1`、`[] list`。
- 树节点左侧的箭头表示展开状态：有子节点的折叠节点显示 `▸`，展开后变成 `▾`；叶子节点没有箭头，用两个空格占位使名称与同级节点的名称对齐。根节点 `存储` 初始折叠，显示为 `▸ {} 存储`；每个节点文字前缀按层级缩进两个空格。
- 每个节点（包括虚拟根节点 `存储` 和 storage id 根节点，它们都按复合容器处理）都在名称之前显示带颜色的类型徽标；顺序是“缩进 → 展开箭头或占位空格 → 类型徽标 → 一个空格 → 节点名称”。徽标可带自己的背景色和前景色，即使所在节点整行被白色选中也保持徽标配色。具体对应如下（“白色”指纯白前景，与节点普通文字颜色无关）：

| NBT 类型 | 徽标 | 背景色 / 前景色 |
| --- | --- | --- |
| 字节型 Byte | `B` | 橙色 `#E67E22` / 白色 |
| 短整型 Short | `S` | 洋红 `#C21896` / 白色 |
| 整型 Int | `I` | 深紫 `#5E35B1` / 白色 |
| 长整型 Long | `L` | 蓝色 `#1565C0` / 白色 |
| 单精度浮点 Float | `F` | 土黄 `#B88A2B` / 白色 |
| 双精度浮点 Double | `D` | 黄绿 `#7CB342` / 白色 |
| 字节数组 ByteArray | `[B]` | 字节的橙色 `#E67E22` / 白色 |
| 整型数组 IntArray | `[I]` | 整型的深紫 `#5E35B1` / 白色 |
| 长整型数组 LongArray | `[L]` | 长整型的蓝色 `#1565C0` / 白色 |
| 列表 List（无固定项类型） | `[]` | 橙色 `#E67E22` / 白色 |
| 字符串 String | `""` | 灰色 `#6E7781` / 白色 |
| 复合标签 Compound（也用于 `存储` 根和 storage id 根） | `{}` | 灰色 `#6E7781` / 橙色 `#FF9E40` |

- 树交互：`C-n` / `C-p` 或键盘下/上方向键在当前可见树节点之间移动白色选中行（叶子节点也可选中，到首个/最后一个可见节点后停住，不循环）；**键盘左/右方向键或 `C-b` / `C-f` 只在当前可见且有子节点（可展开）的节点之间移动选中**：向右跳过叶子到下一个可展开节点，向左跳过叶子到上一个可展开节点，已在最前/最后或该方向没有其他可展开节点时保持原选中不变。`Enter` 在选中的有子节点节点上切换展开/折叠，在叶子节点上不产生任何修改。树中移动不会改变暂停代码行或编辑器光标，也不会编辑缓冲区。每次暂停都从该时刻的 storage 快照重建树；同一调试会话中已展开节点的路径和选中路径会尽量保留，若数据变化使选中路径消失则回到 `存储`。树放不下时只显示包含选中节点的窗口，并随选中行上下自动滚动。焦点在右侧输出窗口时 `C-n`/`C-p`/`C-f`/`C-b` 和左右方向键正常移动输出窗口光标，不操作树；回到源窗口后树的选择仍在。开始下一步/继续、运行结束或退出调试后，整棵树随暂停块隐藏；下一次调试运行重新从折叠的根节点开始。
- 当前暂停的命令如果改变了 storage、记分板或游戏规则，游戏上下文树会把**受影响的节点行标红**。未选中时整行红底白字（红色 `#B71C1C`）；白色选中的变化行仍保持白色背景，但普通文字和值变为红色 `#B71C1C`，类型徽标仍保留自己的配色。**所有变化节点都显示旧值→新值**：修改已有值显示 `旧值 → 新值`（例如 `I n 1 → 3`，正好一个空格分隔名称和值）；新增节点显示 `(不存在) → 新值`（例如字符串行红色显示 `"" class (不存在) → "io.github.bxwbb.text.Test"`，宽窗口下完整显示，窄窗口下截短并带 `…`）。**新增一个非空复合标签、列表或数组时，除了该容器自身显示 `(不存在) → 整个容器新值`，它内部的每一个后代标签也各自视为新增变化并标红并显示 `(不存在) → 自己的新值`**，例如新增 `new_class.class` 后，`new_class` 复合行显示 `(不存在) → {class:"io.github.bxwbb.text.Test"}`、里面的 `"" class` 字符串行显示 `(不存在) → "io.github.bxwbb.text.Test"`，两行都红色并自动展开。同一命令改变多个节点时，每个实际变化节点都各自标红。
- 变化行默认展开到可见：会自动把从游戏上下文根到每个变化节点的全部祖先加入展开状态；如果变化节点本身是复合标签、列表或数组（有子节点），它自己也会默认展开。未被该命令改变的节点仍保持原来的展开/折叠状态，不显示旧值→新值。标红和值只属于**当前暂停行刚执行的这条命令**：下一次暂停会清空上一命令的标红和值并重新根据新命令设置；若新命令只聊天/读取/报错而没有改变 storage、记分板或游戏规则，则没有红色变化行（之前手动或自动展开的节点可以继续保留展开状态）。
- 删除节点时，被删标签已不在执行后的树中，因此仍存在的父复合标签或父列表会标红并显示父容器的 `旧列表/旧复合标签 → 新列表/新复合标签`（例如删除列表最后一项后父列表行显示 `[1,2] → [1]`）；子元素列表里只剩实际存在的标签。整行宽度不足时，普通节点的当前值会截短并保留开头、带 `…`；变化节点优先完整保留 `(不存在)` / `(已删除)` 占位，修改的旧值和新值会分别截短并带 `…`，两侧都保留，不会被挤掉新值。
- 记分板和游戏规则的变化同样使用红色整行、`旧值 → 新值` 和自动展开：分数新增/修改标红持有者节点；分数被 reset/删除时持有者不在新树中，改为标记所属记分项节点并显示前后分数集合；新增 objective 标记 objective 节点，删除 objective 标记 Scoreboard 根节点并显示 objective 列表前后值；gamerule 改变标记对应规则节点。当前只对 storage、记分板、游戏规则这三类状态生成节点级差异，实体、实体 NBT、团队、方块等暂不生成旧值→新值行。
- 暂停不会把焦点从你当前选中的窗口抢走；高亮属于 `debugSourceWindow` 所在的那个源窗口，即使你切到右侧输出窗口阅读，停止行背景仍保留在源窗口。焦点默认始终留在启动调试时的源窗口。
- 调试会话活动期间（运行或暂停）会拒绝编辑源文本、用 `C-x C-f`/Dired 打开文件、`C-x C-w` 另存为、删除/替换窗口，避免磁盘文件、断点和行号失配；`C-c C-n` 运行到结束、`C-c C-r` 重新开始或 `C-c C-q` 退出后恢复这些普通操作。`C-x C-s` 在没有改动时只显示无需保存。
#### 调试输出与限制

- 调试模式的输出报告开头是 `RedTrace debug simulation`，状态为 `running` / `paused` / `finished` / `finished with errors` / `cancelled` / `failed: ...`；结束时给出 `Commands: N  Failed: M`。正文只收集实际的聊天可见文本（`say`/`tellraw`，不加 `[聊天]` 前缀，保留颜色/格式样式）、`[数据]`（`data get`）、`[警告]`和 `[错误]`，**不会输出 `[暂停]` 之类的暂停日志**；当前停止位置只由源窗口的淡蓝高亮、摘要块、黄色箭头和 echo area 提示表示。由于断点行和单步行都是执行完成后才暂停，报告里已经包含当前暂停行产生的输出/错误。结果窗口的复用、右侧拆分、只读属性和空间不足报错与普通 `C-c C-r` 相同。
- 控制台编辑器当前已实现 `C-c i` 步入和 `C-c s` step over：`C-c s` 会执行整个被调函数，只是不进入其内部逐行调试；尚未提供 step out 快捷键、变量/栈检查面板、条件断点编辑框或 GUD 命令缓冲区。已删除的 `C-c C-c` 和 `C-c C-p` 仍然是 undefined。

### 手动服务端命令

- 在 `M-x` 中直接输入整条命令，不再打开第二个提示框。单独输入 `mts` 或 `minecraft_test_server` 只显示用法，不发送请求；`mts -c "..."` 运行服务端命令，`mts -u`（update_all）刷新全部服务端数据（当前为实体和全部计分项），`mts -ue`（update_entity）重新查询并刷新游戏上下文的实体列表，`mts -us`（update_scoreboard）刷新实体并同步全部计分项分数（包括 dummy 和原版统计准则），`mts -j "<player>"`（join_client）以该离线玩家名启动新的 Minecraft 26.3 客户端并自动加入当前服务器，`mts -s [-Xms<size> -Xmx<size>]`（start_server）手动启动服务端，`mts -rs [-Xms<size> -Xmx<size>]`（reset_start_server）在清空运行生成的数据后手动启动服务端。两个命令名等价；`M-x` 空回车会重复上一条完整扩展命令（包括 `mts` 参数）。
- `-c` 后必须跟双引号括起的命令（带或不带开头 `/` 均可）；命令中的双引号写成 `\"`，反斜杠写成 `\\`，其他反斜杠序列原样保留。例如 `mts -c "say \"hello\""` 会发送 `say "hello"`。缺少引号、引号未闭合、空命令或闭合引号后还有多余参数时只显示用法，不发送请求。`-j` 的玩家名也必须用双引号括起，只接受 3–16 个字母、数字或下划线，不合法时同样只显示用法。
- `-c`、`-u`、`-ue`、`-us`、`-j` 在活动调试会话（无论是自动启动还是复用手动服务端）且 Minecraft 服务端处于 `RUNNING` 时可用；非调试模式下，只要手动服务端正在运行也可用。未启动服务端、服务端正在启动或尚未就绪时会在 echo area 说明原因；`-s`/`-rs` 自身不需要调试模式。
- 手动服务端生命周期：`mts -s` 不删除运行生成的数据，世界、日志等保留；`mts -rs` 在启动前执行与调试自动启动相同的数据清理，只保留 `server.jar`、`eula.txt`、`server.properties` 和 `server.jar.sha1`。`-Xms`/`-Xmx` 可按任意顺序写在 `-s`/`-rs` 后，值使用 Java 写法（例如 `512M`、`2G`），省略时沿用 JVM 默认值。同一时间只允许一个 Minecraft 服务端：已有手动服务端（运行中或启动中）时再次执行 `-s`/`-rs` 会提示，调试或普通模拟活动期间也不能另起手动服务端。
- 启动真实服务端前（手动 `mts -s/-rs`、调试启动等）若服务端未安装或 EULA 未同意，RedTrace 会直接询问是否接受 EULA；同意后缺少 `server.jar` 时自动下载并校验，下载完成后自动继续刚才的操作，已有服务端则只需补写 `eula.txt` 后继续，无需先进入设置页。若 EULA 已接受但服务端未安装，则直接下载；拒绝 EULA、下载失败或 Java 不可用则取消本次启动并报告原因。
- 调试或普通 `C-c C-r` 启动时，如果已有手动服务端（运行中或启动中），会直接复用它，不会再启动第二个服务端；调试结束时不会关闭它。没有手动服务端时仍按原逻辑自动启动临时服务端，并在模拟结束、失败、取消或退出调试时停止并清理。手动服务端在启动就绪时已执行 `/tick freeze`；复用期间继续确保冻结并同步游戏规则和实体，模拟结束或取消后不会解冻，也没有 `tick unfreeze` 恢复步骤，手动服务端进程和运行生成数据保留。退出 RedTrace 时会停止仍有进程的手动服务端，但不会清理其世界等运行生成文件。
- `-c` 由后台串行线程交给服务端控制台；返回的文本消息追加到 `*RedTrace Output*`，echo area 显示单行响应或 `Line one | Line two` 形式的短摘要，较长/多行响应显示“返回了 N 行”的摘要。
- `-ue` 重新执行 `execute as @e run data get entity @s`，用返回的全部实体替换游戏上下文的实体列表；`@e` 不按类型过滤，玩家也会保留。如果返回的实体缺少 `id`，还会执行 `execute as @a run data get entity @s UUID`，仅按 UUID 给对应玩家补上 `id:"minecraft:player"`，让 `@a`、`@p`、`@r` 能识别这些玩家；其他缺少 `id` 的实体保持原样，不再发送 `say` 探测或根据显示名推测类型。成功时 echo area 显示刷新数量，调试暂停时会立即重建“实体”树节点；查询失败时保留原实体列表并报告错误。没有实体时该查询不会产生文本反馈，刷新结果为空列表。
- `-us` 在后台刷新实体并补回玩家类型，再对上下文中每个带 UUID 的实体各执行一次 `scoreboard players list <UUID>`（合并为一批命令一次发送），解析该实体所有计分项（包括 dummy 和非 dummy 准则）的分数，全部查询成功后才在 UI 线程一次写入实体和分数。在线玩家的服务端分数头是玩家名，会按批量查询顺序映射回实体 UUID；实体分数列表中缺少的已请求计分项会清除旧记录。成功后 echo area 显示实体数、计分项数和分数条数，调试暂停时重建调试树；失败时保留原数据并报错。虚拟/离线持有者（如 `Virtual` 或 `#fakeplayer`）的本地分数保持不变；本地没有任何计分项时不发送请求，只提示“没有可更新的计分项”。按需自动同步仍保持原策略：只在命令读取计分板前刷新非 dummy 计分项。
- `-u` 依次执行全部更新类别（当前为实体 + 全部计分项，含 dummy），成功后 echo area 提示“已刷新 Minecraft 服务端全部状态：实体数、计分项数、分数条数”，失败时保留原数据。新增更新类别时会纳入同一个全量更新流程。检测到玩家加入（服务端日志中以玩家名开头、以 `joined the game` 结尾的加入消息，例如 `Steve joined the game`；兼容 26.3 的 `System chat: Steve joined the game` 格式）时也会自动执行一次同样的全量更新；调试会话暂停时走后台刷新后统一写回，调试或普通服务端模拟线程正在运行则在模拟线程执行下一条命令前安全完成，避免 UI 线程与模拟线程并发修改上下文。普通玩家聊天里的同名文本和 `[Server]` 文本不会被误判为加入事件。
- `mts -j "<player>"`：在 Minecraft 服务端运行、且存在活动调试会话或该服务端是手动启动时，使用 RedTrace 客户端临时目录中的官方 Java 版 26.3 文件启动一个**新的独立客户端进程**，以 `<player>` 作为离线用户名，并通过 `--quickPlayMultiplayer` 自动加入当前服务端。用户名必须为 3–16 个字母、数字或下划线，参数必须用双引号括起。首次启动（或游戏目录的 `options.txt` 仍是 RedTrace 生成的最小文件）时，会从本机 Minecraft 安装中挑选版本最接近的原版版本并复制其 `options.txt`：原版版本优先于模组版本，同为原版时按版本号与发布阶段选择，优先正式版、较新的预发布/快照；同一版本优先使用按版本隔离的配置，其次使用安装根目录共享的配置。候选目录包括官方启动器标准目录、Microsoft Store 目录以及 BakaXL 配置的游戏目录；只读取来源安装，不修改它。已有完整客户端配置不会被覆盖。导入后仍会更新 `lang` 为当前 RedTrace 界面语言（例如中文界面写入 `zh_cn`），关闭语言/辅助引导和多玩家警告，保留画面、按键等其他设置；成功导入的版本会写入 `*RedTrace Output*`。每次执行都会启动新进程；结果和客户端日志路径写入 `*RedTrace Output*`；首次准备客户端文件时，echo area 会持续显示解析版本元数据、检查客户端文件、下载百分比（已下载/总 MB 与已完成/总文件数）以及启动阶段，客户端窗口启动完成后再显示进程号和加入地址。玩家加入后，RedTrace 会通过服务端控制台为本次启动的客户端发送 `op <player>`（使用启动时的原始玩家名，保证混合大小写名称使用正确的离线 UUID）；检测到该玩家离开服务器（`left the game` 或 `lost connection`）时自动关闭对应客户端。外部玩家不会获得 OP，其他玩家离开也不会关闭该客户端；仅在服务端进程关闭（包括调试结束时自动关闭的临时服务端）、玩家自行离开该服务器或退出 RedTrace 时关闭对应/全部由本功能启动的客户端。开始或结束调试、以及开始或结束复用手动服务端的普通模拟本身不会关闭客户端。RedTrace 调试服务端强制 `online-mode=false`，因此无需 Microsoft 登录即可使用离线用户名。
- 客户端目录默认是 RedTrace 可执行文件旁的 `minecraft-client/` 临时文件夹，包含下载的 26.3 版本 JSON/jar、libraries、assets、游戏目录、natives 和运行日志；可在 `设置... → Minecraft 服务器... → 客户端目录` 中设置，支持相对可执行文件目录的路径或绝对路径，留空恢复默认，配置键为 `mc_client_dir`。客户端文件只从 Mojang 官方地址下载，首次执行可能下载较多文件，echo area 会显示当前阶段、下载百分比与已下载/总大小；客户端 jar、库和资源对象均校验 SHA-1，安装与启动都在后台线程进行。RedTrace 的 JAR 不打包客户端文件，发布工作流只上传 RedTrace 自身 JAR；`minecraft-client/` 目录已被 Git 忽略。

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

## 支持的命令

注释只在行首第一个字符就是 `#` 时生效；前导空白后的 `#` 和行中其他位置的 `#` 不是注释（例如 `say` 消息里的 `#` 仍是消息内容，其他命令中的行中 `#` 会产生语法错误）。

### 目标选择器

命令目标参数现在是实体选择器，基于 `GameContext.entities` 中的纯数据实体列表：

```mcfunction
@e
@a
@p
@r
@s
@e[type=minecraft:pig,distance=..5,limit=1,sort=nearest]
@e[x=0,y=64,z=0,dx=10,dy=5,dz=10,nbt={data:{owner:"Alice"}}]
@a[gamemode=!survival,gamemode=!adventure]
@e[scores={myscore=10,bar=1..5}]
```

- 变量：`@e` 所有实体、`@a` 所有玩家（`id` 为 `minecraft:player`；从服务端刷新时会按 UUID 补回玩家类型）、`@p` 最近玩家、`@r` 随机玩家、`@s` 当前执行者
- `distance=<range>`：到选择器原点的三维欧氏距离，支持 `..5`、`3..`、`2..8`、精确值；负数/非法范围报错
- `x/y/z`：选择器原点坐标，可写绝对数字或 `~` 相对当前执行位置；`dx/dy/dz`：以该原点为角的包围盒（包含边界）
- `type=<实体ID>` / `type=!<实体ID>`：按实体 `id` 匹配，可省略 `minecraft:` 命名空间；`type=!#namespace:path` / `type=#namespace:path` 读取 `data/<namespace>/tags/entity_type/<path>.json`（兼容 `entity_types`）并递归展开嵌套标签、支持 `required:false`。`minecraft:` 命名空间还内置 26.3 客户端 JAR 中的 49 个原版实体类型标签（包括 `impact_projectiles`）；同 ID 的数据包标签默认追加到原版标签，设置 `replace:true` 时整体替换。`type` 可重复写多个条件，全部同时满足才匹配
- `nbt=<SNBT复合标签>` / `nbt=!<SNBT>`：按 NBT 子集匹配（复用 `NbtMatcher`：复合标签要求模式键都存在并递归匹配；列表/数组长度与顺序一致；标量类型和值严格相等）。`nbt` 可重复写多个条件，全部同时满足才匹配
- `gamemode=<模式>` / `gamemode=!<模式>`：只匹配玩家，模式支持 `survival`、`creative`、`adventure`、`spectator`，读取玩家 NBT 的 `playerGameType`（0/1/2/3；缺失按 survival 处理，非数字或越界值不匹配）；非玩家目标无论使用正向还是反向条件都会被过滤。`gamemode` 可重复写多个条件，且必须全部同时满足，例如 `@a[gamemode=!survival,gamemode=!adventure]` 选中既非生存也非冒险的玩家。当前实现 Java 版语法，不支持基岩版 `m` 和 `default`
- `scores={<记分项>=<范围>,...}`：按实体在当前计分板中的分数过滤。每个值支持精确分数 `10`、`10..12`、`5..`、`..15` 和完整的 `..`；范围为闭区间且上下界必须是 32 位整数。每个记分项条件都必须满足，同一记分项可以重复出现（重复条件全部生效）；没有该记分项分数的实体不会匹配（不会按 0 处理）。不存在的记分项只是没有实体匹配，不产生命令错误；`scores={}` 不做额外过滤。一个选择器只能出现一个 `scores` 选项，所有记分项必须写在同一个 `{...}` 中；重复 `scores`、无效/反向范围和基岩版 `!` 取反都会产生命令错误。使用 `scores` 的选择器会被识别为计分板读取，并在需要时先同步服务端分数
- `limit=<正整数>` 与 `sort=nearest|furthest|random|arbitrary`；`@p/@r` 默认 `limit=1`，`@p` 默认最近排序，`@r` 默认随机
- `team=<团队名>` / `team=!<团队名>`：按当前团队集合中的成员关系过滤，团队名区分大小写，可同时与 type/tag/nbt/scores/距离等组合；`team` 可重复写多个正反条件，全部同时满足才匹配。`team=red` 只匹配 `red` 团队的成员；`team=!red` 匹配所有不在 `red` 团队的实体（包括未加入任何团队的实体和其他团队的成员）；引用不存在的团队只是没有实体匹配，不产生命令错误。使用 `team` 选择器需要团队上下文，缺失时会产生命令错误
- `tag=<标签>` / `tag=!<标签>`：匹配实体 NBT `Tags` 字符串列表中的记分板标签（可同时与 type/nbt/scores/距离等组合）；`tag` 可重复写多个正反条件，全部同时满足才匹配；暂不支持 `name`、`level`、`advancements`、`predicate`、`x_rotation`、`y_rotation`、`haspermission` 等参数，会输出明确的“尚未实现”命令错误
- 示例：`execute as @e[type=!#luisb1202:no_hostil,tag=!spawn_afijo_setup,nbt=!{Invulnerable:1b}] run function luisb1202:afijos/setup_spawn` 会选所有不在 `no_hostil` 类型标签中、没有 `spawn_afijo_setup` 标签且不满足 `Invulnerable:1b` 的实体，并各执行一次目标函数
- 选择器没有匹配任何实体时，命令返回失败 0（不记录命令错误、不计入 `Failed`），并产生 `[警告] 没有找到匹配目标选择器的实体：<选择器>`；调试输出使用警告级别，不触发错误暂停
- 顶层没有显式执行者时，默认执行者是实体列表中第一个玩家（位置取其 `Pos`）；列表里没有玩家时使用世界原点、无执行实体。`execute as/at/in/positioned`（含 `positioned as`）可以派生执行来源
- 目标选择器当前接入 `tellraw`、`title`、`scoreboard players`、`execute as/at/positioned as/if entity/unless entity`；`say` 仍是固定 `[Unknow]` 发送者
- 实体记分板持有者键为 UUID 的字符串形式；没有 `UUID` 时使用 `@e[实体列表下标]`。真实玩家名（不以 `@` 开头）仍作为记分板虚拟持有者/玩家名文本使用

### `say`

```mcfunction
say 你好，世界
say
```

把 `say` 后的整行当作消息；消息开头的空白分隔符会被去掉，行尾空白保留。空消息也允许。按 Java 版 `/say` 的默认聊天格式 `[%sender] %content` 显示，模拟器没有执行者模型，因此固定使用 `[Unknow] ` 作为普通样式的发送者前缀，例如 `say 你好` 输出 `[Unknow] 你好`。消息内容支持 Java 版 `§` 格式码（样式只作用于消息，不作用于 `[Unknow] ` 前缀）；`say` 不会像 `tellraw` 那样解析 JSON 文本组件，也不会替换 `@a` 等选择器，因此 `say {"text":"hi"}` 会原样显示这个 JSON 文本。

### `tellraw`

```mcfunction
tellraw @a {"text":"Hello ","color":"gold","extra":[{"text":"world"}]}
tellraw @a [{"text":"part 1 "},{"text":"part 2"}]
```

`tellraw` 的语法是目标选择器加一个 JSON 文本组件；目标选择器会解析实体列表并确定接收者，匹配不到目标时该命令返回失败 0 并输出警告，成功返回匹配的接收者数量。RedTrace 只输出一次可见文本与可呈现的样式，不模拟逐接收者独立的消息；组件中的 `text`、`extra` 与 `children`（递归）按顺序拼接，根组件可以是对象、数组、字符串或标量。JSON 组件使用与 SNBT 相同的解析器，因此也接受单引号/不带引号的键等 SNBT 扩展写法；语法无效时该条命令失败并记录错误。聊天输出直接显示可见文本，**不再添加 `[聊天]` 前缀**（批处理 CLI 和编辑器 `*RedTrace Output*` 输出窗口均如此）。

在服务端路径中（调试模式，或普通模式服务端可用时），先按执行顺序把待执行的完整 `tellraw` 命令发送给服务端（不等待控制台反馈），再用 INFO 级时间戳输出本地模拟的可见文本与颜色、粗体、斜体等样式；服务端反馈不参与本地文本的生成。若服务端发送失败，则不输出模拟文本并报告同步错误；发送成功后若本地解析失败，仍按普通命令错误处理。

当前支持的文本组件（同时接受传统字段形式和带 `type` 的写法）：

- `text`：字符串、数字、布尔值或嵌套组件；`extra` / `children` 在主体后按顺序递归拼接。根组件可以是字符串、数字、布尔值、数组或对象。
- `translate` / `translatable`：支持 `with` 参数列表、`fallback`，以及 `%s`、`%1$s`、`%2$s`、`%%` 格式化；内置少量常见聊天翻译键（如 `chat.type.text`、`multiplayer.player.joined`），找不到翻译时回退到 `fallback` 或键名本身。未提供 `with` 时保留键名文本，并会继续解析其中的 `§` 格式码和继承组件样式（例如测试用的彩色翻译键）。
- `score`：`{"score":{"name":"Alice","objective":"points"}}` 从当前调试/模拟记分板读取；分数不存在时输出空字符串。`score` 的 `name` 按字面持有者处理，不做实体选择器解析。
- `selector`：接受选择器字符串（如 `@s`、`@a`）；文本组件中的选择器当前仍保留字面文本，不展开为实体名称，`separator` 等显示规则不模拟。
- `keybind`：接受按键绑定 id（如 `key.jump`）；没有客户端按键布局，因此输出按键绑定 id 本身。
- `nbt`：支持 storage 来源，如 `{"nbt":"message","storage":"demo:data","interpret":true,"separator":" | "}`（也支持 `path` 字段和带 `type:"nbt"` 的写法）。`interpret:true` 会把选中的字符串当作文本组件递归求值；`interpret:false` 时字符串输出原始文本，其他 NBT 标签输出 SNBT。多选结果用 `separator` 连接（默认 `, `）；不带命名空间的 storage id 默认补 `minecraft:`。
- `storage`：`{"type":"storage","storage":"demo:data","path":"message","interpret":true}` 等价于 storage 来源的 NBT 文本组件。

`color`（16 种具名颜色或 `#RRGGBB`）会转换为终端 ANSI 前景色；`bold`、`italic`、`underlined`/`underline`、`strikethrough`、`obfuscated` 会转换为对应终端样式，并从父组件继承到 `extra`/`children` 子组件，子组件可覆盖。组件的颜色/格式会作为内部 `§` 代码的基础样式；在 Java 版规则下，`§r` 重置颜色与格式，颜色码会清除此前格式，之后的格式码可继续叠加。`font`、`insertion`、`clickEvent`/`click_event`、`hoverEvent`/`hover_event` 等仅交互/字体字段仍被忽略。批处理 CLI 与编辑器右侧输出窗口会渲染这些 ANSI 样式；源窗口内联摘要显示去掉代码/样式后的可见文本。未知组件类型会产生命令错误。

### `title`

支持 Java 版 `/title <targets> ...` 的以下形式：

```mcfunction
title @a times <fadeIn> <stay> <fadeOut>
title @a title <文本组件>
title @a subtitle <文本组件>
title @a actionbar <文本组件>
title @a clear
title @a reset
```

- `times` 接受三个非负整数（tick），更新该目标参数的标题时间；默认淡入 10、停留 70、淡出 20 tick。
- `title`、`subtitle`、`actionbar` 接受文本组件或纯字符串，并应用组件样式及 Java 版 `§` 格式码。标题的 `subtitle` 与 `actionbar` 共用同一组当前时间参数。
- `clear` 清除标题；`reset` 重置标题并把该目标的时间参数恢复为默认值。
- 目标选择器会解析实体列表并用于确认接收者；`title times/reset` 状态仍以原始目标参数文本为键。匹配不到目标时命令返回失败 0 并输出警告，成功返回接收者数量。
- `title` 也支持放在 `execute ... run` 后面；它本身不调用函数。

命令**不会**伪装成普通聊天消息，而是输出带独立深紫背景的事件行；`[事件]` 用黄色粗体和深紫背景强调，普通元数据为浅灰文字，标题文本保留自己的颜色/字体样式并整体铺上事件背景。示例：

```text
[0:0:0#0] [事件] 设置标题时间（目标=@a，淡入=5，停留=40，淡出=10，持续时间=55 tick）
[0:0:0#0] [事件] 发送标题（类型=title，目标=@a，淡入=5，停留=40，淡出=10，持续时间=55 tick） Hello World
[0:0:0#0] [事件] 发送标题（类型=subtitle，目标=@a，淡入=5，停留=40，淡出=10，持续时间=55 tick） Sub
[0:0:0#0] [事件] 清除标题（目标=@a）
[0:0:0#0] [事件] 重置标题与时间（目标=@a）
```

事件消息的 ANSI 背景色为 `#3B2E5A`（SGR `48;2;59;46;90`），与无背景的普通 `say`/`tellraw` 聊天输出明显区分；该事件行和普通聊天文本一样可在批量 CLI 与编辑器右侧输出窗口查看，但源窗口内联摘要仍显示去掉样式的可见文本。

### 输出时间戳

每条模拟输出记录（`say`/`tellraw` 聊天、`title` 事件、`[数据]`、`[警告]`、`[错误]`、`[中止]`，以及批量 CLI 的 `--trace` 与诊断）前面都会加上日志式时间：

```text
[0:0:0#0] [Unknow] 你好
[0:0:0#0] [事件] 发送标题（类型=title，目标=@a，淡入=10，停留=70，淡出=20，持续时间=100 tick） Hello
[0:0:0#0] [数据] n = 3
```

- 格式为 `[时:分:秒#刻]`，每秒 20 刻；当前所有命令在同一刻执行，所以默认时钟的当前输出固定为 `[0:0:0#0]`
- 时间戳是粗体文字，按输出级别使用不同背景：**信息**为蓝色 `#1565C0` 底白字，**警告**为黄色 `#F9E2AF` 底深色字，**错误**为红色 `#B71C1C` 底白字；后接一个空格再接实际输出。聊天、标题事件、`[数据]`、`--trace` 归为信息；`[中止]`/取消以及 `[警告]` 归为警告；`[错误]`、语法诊断与执行失败归为错误。`title` 事件行的时间戳后仍保留其独立的深紫事件背景
- 时钟通过 `SimulationClock` 接口和 `MinecraftContext.clock(SimulationClock)` 注入，默认 `SimulationClock.fixedZero()`；可用 `SimulationClock.fromGameTicks(LongSupplier)` 或自定义实现为之后的延迟调度、不同刻执行预留接口
- 报告标题、帮助/版本、参数用法提示和编辑器界面状态不是模拟输出记录，不添加时间戳

### Java 版格式化代码

`say` 和 `tellraw` 的可见文本支持 **Minecraft Java 版**的传统 `§` 格式化代码，并会把代码从可见文本中剥离、转为终端 ANSI 样式：

- 颜色：`§0`–`§9`、`§a`–`§f`；`§x§R§R§G§G§B§B` 六位 RGB 颜色
- `§k` 混淆（保留原文，终端报告使用闪烁样式，是否闪烁由终端决定）
- `§l` 粗体、`§m` 删除线、`§n` 下划线、`§o` 斜体
- `§r` 重置颜色和全部格式

遵循 Java 版语义：颜色码会**清除此前已生效的粗体/斜体等格式**，格式码的作用只持续到下一个颜色码之前。例如 `§lX§cY` 中的 `Y` 不再加粗；需要红色粗体时应先写颜色码再写格式码，例如 `§c§lXY`。`§r` 会同时重置颜色和全部格式。只实现 Java 版代码；基岩版独有的代码（如 `§g`）不会被识别为格式码，而是作为原字符保留在可见文本中。批处理 CLI 与编辑器右侧输出窗口会渲染这些 ANSI 样式；源窗口的内联调试摘要显示去掉代码后的可见文本。

### `data`

```mcfunction
data get block <pos> [<path>] [<scale>]
data get entity <target> [<path>] [<scale>]
data get storage <storage-id> [<path>] [<scale>]
data merge block <pos> <nbt>
data merge entity <target> <nbt>
data merge storage <storage-id> <nbt>
data remove block <pos> <path>
data remove entity <target> <path>
data remove storage <storage-id> <path>

data modify (block <pos>|entity <target>|storage <storage-id>) <path> set     <source>
data modify (block <pos>|entity <target>|storage <storage-id>) <path> merge   <source>
data modify (block <pos>|entity <target>|storage <storage-id>) <path> append  <source>
data modify (block <pos>|entity <target>|storage <storage-id>) <path> prepend <source>
data modify (block <pos>|entity <target>|storage <storage-id>) <path> insert <index> <source>

<source> := value <SNBT>
          | from (block <pos>|entity <target>|storage <storage-id>) [<path>]
          | string (block <pos>|entity <target>|storage <storage-id>) [<path> [<start> [<end>]]]
          | compute (default|block <pos>|entity <target>) (integer|float) <provider>

# 兼容旧脚本的 RedTrace 扩展（Java 版 26.3 已不使用此形式）：
data modify (block <pos>|entity <target>|storage <storage-id>) <path> compute <operator> <source>
```

`data get`、`data merge`、`data modify` 和 `data remove` 都支持 `block`、`entity` 和 `storage`。`<storage-id>` 必须带命名空间，例如 `demo:data`。

`data get/merge/modify/remove entity` 找不到目标实体时不会形成命令错误：目标选择器没有匹配任何实体，或按名称/UUID 查找不存在，都会输出 `[警告] 没有找到实体：<target>`，命令返回失败 `0`，不计入失败命令数，也不会触发错误暂停，后续命令继续执行。目标选择器匹配多个实体、目标名称不唯一、目标字符串无效仍然产生命令错误。

- **`get`**：
  - 目标：`block <pos>` 按当前执行来源的维度与坐标读取方块实体 NBT；上下文缺少方块实体数据时，调试服务端模式会通过 `/data get block` 回读并缓存到引用方块中。`entity <target>` 支持目标选择器、UUID、离线玩家名（按离线 UUID 匹配）以及实体 `CustomName`/`name`。`storage <storage-id>` 读取命令存储。
  - 所有成功的 `data get` 命令成功次数为 `1`，`execute store success` 写入 `1`；下面列出的数值用于命令 result / `execute store result`。失败时成功次数与两种 store 的结果均为 `0`。
  - 未指定 `<path>`：显示目标的整个 NBT，命令返回值为 `1`。指定 `<path>`：路径必须恰好选中一个标签；路径不存在或多选都会使该行失败。
  - 不带 `scale` 的返回值（Minecraft Java 版 26.3 实测）：数值标签向下取整；字符串返回 UTF-16 长度（中文和 emoji 都按码元计数）；复合标签返回键数量；列表和类型数组返回元素数量。
  - 带 `scale`：只允许恰好选中一个数值标签，返回 `floor(数值 × scale)`。如果选中的是字符串、复合标签、列表或类型数组，命令直接失败，不会忽略缩放因子；26.3 服务端反馈为 `Can't get <path>; only numeric tags are allowed`。路径多选同样失败。
  - 失败的 `data get` 不输出 `[数据]` 行。调试摘要的 `[数据]` 显示原始 NBT；带 `scale` 时缩放后的值体现在命令返回值中。
- **`merge`**：`data merge block <pos> <nbt>`、`data merge entity <target> <nbt>`、`data merge storage <storage-id> <nbt>` 把复合标签递归合并到目标 NBT（复合标签的键递归合并，其他类型直接替换；未出现在源中的键保留）：
  - `block` 按当前执行来源的维度与坐标查找引用方块；缺少方块实体 NBT 时，调试服务端模式会通过 `/data get block` 回读后合并并缓存。目标不是方块实体或无法取得 NBT 时失败。
  - `entity` 支持目标选择器、UUID、离线玩家名和实体 `CustomName`/`name`，必须恰好选中一个实体；合并不会改写实体已有的 `UUID` 和实体类型 `id`。
  - `storage` 合并到命令存储并在 storage 不存在时创建；调试摘要会显示该命令执行前后 storage 的差异（例如 `storage t:d n: 1 → 2`、`storage t:d extra: 新增 1b`）。
  - `<nbt>` 必须是复合标签；三类目标成功时命令结果均为 `1`。
- **`modify`**：`block <pos>`、`entity <target>` 和 `storage <storage-id>` 共用同一套 `set/merge/append/prepend/insert` 动作与 `value` / `from` / `string` / `compute` 数据来源，并保留旧式 `compute <operator>` 运算形式；命令结果是实际修改的目标数量。
  - `block` 读取并写回引用方块的方块实体 NBT；缺少 NBT 时，调试服务端模式会通过 `/data get block` 回读。修改后清除该方块的谓词缓存。方块不是方块实体或 NBT 不可用时失败。
  - `entity` 支持目标选择器、UUID、离线玩家名和实体 `CustomName`/`name`，必须恰好选中一个实体；修改不会改写实体已有的 `UUID` 和实体类型 `id`。
  - `storage` 在不存在时创建；调试摘要会显示 `data modify` 执行前后 storage 的差异（`from`/`string`/`compute` 作为来源写入时同样显示）。
  - 路径不存在、类型不符、下标越界或该操作没有改变任何数据时失败；失败的 `data modify`（包括来源实体未找到的警告）作为 `execute run` 的子命令时，`execute store success`/`store result` 写入 `0`。
- **输出语义（Java 版 26.3 输出表）**：成功的 `/data` 命令成功次数均为 `1`，`execute store success` 写入 `1`；失败时成功次数与两种 store 的结果均为 `0`。`execute store result` 的值：`data get` 按上面的特殊规则；`data merge` 和 `data remove` 成功时为 `1`；`data modify append/prepend/insert` 为加入新元素的列表或数组数量；`data modify set` 为成功更改的目标标签数量；`data modify merge` 为成功更改的目标复合标签数量。
- **`remove`**：`block <pos>`、`entity <target>` 和 `storage <storage-id>` 三种目标均支持，删除路径选中的所有标签；成功时命令结果为 `1`（不是删除的标签数量），路径不存在或没有选中任何标签时失败。`list[0,2,-1]` 这类多选会按下标从大到小删除，避免下标移动造成误删。
  - `block` 读取并写回引用方块的方块实体 NBT；缺少 NBT 时，调试服务端模式会通过 `/data get block` 回读。删除后清除该方块的谓词缓存，避免 `execute if block` 继续使用旧的匹配结果。方块不是方块实体或 NBT 不可用时失败。
  - `entity` 支持目标选择器、UUID、离线玩家名和实体 `CustomName`/`name`，必须恰好选中一个实体；删除不会移除实体已有的 `UUID` 和实体类型 `id`。
  - `storage` 在命令存储不存在时失败；删除后调试摘要会显示该命令执行前后 storage 的差异。
- **`set`**：覆盖已有目标。若目标完全不存在，且路径只由普通键组成（如 `user.profile.level`），会自动创建缺失的复合标签；带下标或 `[]` 的路径不会凭空创建数组元素。只有值真正发生变化的目标才计入命令结果，给已有目标设置相同值会失败并返回 0（对应 26.3 的 `Nothing changed`）。
- **`merge`**：把复合标签递归合并到目标复合标签；来源和传入的源标签都会先深拷贝，不会与目标共享引用。缺失的纯键路径同样会自动创建。只有合并后内容发生变化的目标才计数，合并空的或不改变任何键的复合标签会失败并返回 0。
- **`append` / `prepend`**：目标是列表或类型数组。**无论源标签是什么类型，源标签整体作为一个元素追加/前置**：`append value []` 会把一个空列表作为新元素加入；`append value [3,4]` 加入的是单元素列表 `[3,4]`，不会把它拆成两个整数；`append value {a:1}` 加入一个复合标签。`from` 来源复制当时的整个标签，同样是单个元素；`string` 和 `compute` 来源分别提供一个字符串或数字标签。对缺失的纯键路径执行 `append` / `prepend` 会创建一个列表，例如 `fresh append value []` 得到 `[[]]`。类型数组作为目标时，源必须是匹配类型的标量元素。
- **`insert <index>`**：在现有列表或数组的 `index` 位置插入一个源元素，合法范围是 `0..size`（这里的 `index` 不接受负数）；不存在的目标不会被创建。源是列表/数组时的处理与 `append` 相同：整个源标签作为一个元素插入。
- **负下标路径**：路径选择器里的负数下标按 Minecraft 的倒序规则解析，等价于 Python 的负下标。例如 `stack[-1]` 指向 `stack` 的最后一个元素，`stack[-2]` 指向倒数第二个；如果 `stack` 为空则 `stack[-1]` 不存在。于是 `data modify storage minecraft:__memory__ stack[-1] append value []` 会把空列表追加到 `stack` 最后一个元素（该元素本身必须是列表或类型数组）里。
- **`compute <operator>`**：旧式 RedTrace 兼容扩展，只修改已有的数字目标，并保留目标原本的 NBT 数字类型（`1b + 2b` 仍是字节）。支持 `add`、`sub`、`mul`、`div`、`mod`；整数除法向零截断，除零、模零、非数字目标、非有限浮点结果都会失败。多目标会先全部计算成功再写回。
- **`from`**：`from (block <pos>|entity <target>|storage <storage-id>) [<path>]`。省略 `<path>` 时复制整个目标根标签；带 `<path>` 时路径必须恰好选中一个标签，否则失败；复制的是当时的深拷贝。`block` 按当前执行来源的维度与坐标读取方块实体 NBT（缺失时调试服务端模式会先回读），`entity` 支持目标选择器、UUID、离线玩家名和 `CustomName`/`name` 并沿用未找到实体时的警告语义。不存在的 `storage` 按空复合标签 `{}` 处理。
- **`string`**：`string (block <pos>|entity <target>|storage <storage-id>) [<path> [<start> [<end>]]]`。从字符串或数字标签取子字符串（切片）：数字标签先按 SNBT 文本转换为字符串，保留类型后缀（`5b`、`6s`、`12345`、`8L`、`2.5f`、`3.25d`）；下标按 UTF-16 码元计数，省略 `<start>` 从 0 开始、省略 `<end>` 到字符串末尾，负值从末尾计算；越界或 `<start>` 大于 `<end>` 会失败。来源标签不是字符串或数字、或省略路径而根标签是复合标签时也会失败。
- **`compute`**：`compute (default|block <pos>|entity <target>) (integer|float) <provider>` 使用内联数值提供器作为数据来源；`default` 不需要目标，`block`/`entity` 会校验坐标或单个实体（实体未找到按警告失败 0）并提供计算上下文。`<provider>` 沿用 `compute` 命令的数值提供器实现（`constant`、`storage`、算术/条件/随机等；`score` 提供器的执行求值尚未实现），`integer` 写成 Int、`float` 写成 Float。该来源可配合任意 `set/merge/append/prepend/insert` 动作。
- 一次 `data modify` 的结果是被修改的目标数量。目标不存在、类型不符、下标越界、来源失败或操作未改变数据等会形成该行的错误（实体未找到仍是警告失败 0），但不会中止函数后续行。

数据类型严格区分。例如 `{level:3}` 不匹配实际的 `{level:3b}`，匹配规则见下面的 `execute` 部分。

### `function`

```mcfunction
function demo:lib/announce
function demo:lib/add_counter {amount:5,label:"hi"}
function demo:lib/add_counter with storage demo:data macro_args
function demo:lib/add_counter with storage demo:data
function #demo:lib/all
```

- 函数 id 的格式是 `namespace:path`，解析到 `<pack-root>/data/<namespace>/function/<path>.mcfunction`；也会尝试旧版的 `functions` 目录。`--root` 可以直接指向 `data` 目录。
- **调用形式**：`function <name>` 无参数；`function <name> <arguments>` 直接传入 SNBT 复合标签；`function <name> with storage <id> [<path>]` 从 storage 取参数；`function <name> with entity <target> [<path>]` 从单个实体的 NBT 路径取参数（例如 `with entity @s data`）。省略 path 时使用整个 storage 根或实体数据；带 path 时必须恰好选中一个复合标签，否则命令失败。`with block ...` 暂不支持。函数调用的语法高亮会区分函数名、`with`、`storage`/`entity`、资源位置/实体目标和参数路径。
- **函数标签**：`<name>` 也可以写成 `#namespace:path`，读取 `<pack-root>/data/<namespace>/tags/function/<path>.json`（兼容旧版 `functions`）。`values` 的字符串或 `{"id":"...","required":false}` 对象按定义顺序执行；嵌套的 `#tag` 会展开，重复的同一函数 id 只执行首次出现，`required:false` 的缺失函数/标签跳过，必需项缺失或标签循环会报错。`function #tag` 直接调用会执行标签中的所有函数；所有非 Void 函数的返回值相加作为 `result`；标签内全是 Void 函数时结果为 Void。
- **返回值传播**：没有执行过 `return` 就正常到达末尾的函数是 **Void**；单个函数执行 `return` 后立即结束，函数的 success/result 等于该 `return` 自身的输出。`return run function #tag` 会在首个非 Void 返回值处停止整个标签执行，并返回该值；`return run execute store ... run function #tag` 同样在写入 store 后传播第一个非 Void 返回值。`execute if/unless function #tag` 依次执行标签函数，跳过 Void，遇到首个非 Void 结果即据此判断（成功且非 0 为真）并停止后续标签函数。Void 函数用于 `execute store` 时不会写入；`return run function` 遇到 Void 函数时自身失败并输出 0。
- **主文件/被调函数解析**：函数始终整体严格识别。只要函数文件（主文件、被调函数或宏展开后的函数）含有无法解析的命令行，包括 RedTrace 尚未支持的命令，该函数就不会被识别，也不会执行其中任何一行，错误会报告到 `*RedTrace Output*`。主文件语法错误会直接报错退出；被调用函数解析失败只会让调用它的那一行失败，调用者可以继续执行。

#### 宏函数

- 函数中只要有一行的首个非空白字符是 `$`，整个函数就是**宏函数**。只有这些 `$` 行是宏命令：去掉 `$`、把 `$(key)` 替换为本次调用传入复合标签的对应值后，再作为普通命令解析；其他行按普通函数行原样解析（不做占位符替换）。每条宏行至少要有一个有效 `$(key)`，`key` 只能由 `[A-Za-z0-9_]` 组成。
- 通过 `function demo:macro {key:...}`、`function demo:macro with storage <id> [<path>]` 或 `function demo:macro with entity <target> [<path>]` 传参；`with storage` 不带路径时把整个 storage 根作为参数复合标签，`with entity` 则从单个实体的指定 NBT 路径（如 `@s data`）读取复合标签。额外未使用的键允许存在，但宏行用到的键缺失会让调用行失败；宏函数没有传参数复合标签也会失败。
- **参数替换规则**（按 Wiki）：`Byte/Short/Int/Long` 转成不带 `b/s/L` 后缀的十进制整数；`Float/Double` 转成不带 `f/d` 后缀的普通十进制文本，最多 15 位小数，科学计数法展开（例如 `1.2E1d` → `12`）；`String` 使用不带最外层引号的原始值；`List/Compound/ByteArray/IntArray/LongArray` 使用相应 SNBT 文本。字符串参数插入后如果包含空格/特殊字符，由宏行本身决定是否放在引号或 `say` 消息中。
- 非宏函数收到直接参数或 `with storage` 复合标签时会忽略这些参数而不报错（参数源仍按语法解析）。替换后形成非法命令、宏行缺少有效占位符、缺少参数等会让整个宏函数在本次调用中解析失败，该 `function` 行报错而调用者继续执行。

### `return`

```mcfunction
return 9
return fail
return run function demo:lib/helper
return run data get storage demo:data result
execute store result storage demo:data out int 1 run return run data get storage demo:data x
execute if function demo:lib/check run say 返回值非零
```

`return` 可以在函数中使用，结束所在函数的执行，并设定该函数的**成败标志**和**返回值**。它自身也有命令输出（success/result），可以被外层的 `execute store ... run` 捕获。

- **`return <value>`**：`<value>` 必须是 32 位整数字面量（`-2147483648..2147483647`，可带正号）。这里不接受小数、`1b`/`1L` 等 NBT 类型后缀或越界整数；不合法时整个函数解析失败。成功返回 `<value>`：函数成败标志为成功，返回值为 `<value>`；`return` 自身的 success=1、result=`<value>`。
- **`return fail`**：立即结束并设置函数成败标志为失败、返回值 0；`return` 自身 success=0、result=0。这是明确的失败语义，不是语法/执行错误，不会产生 `[错误]`。被 `execute store ...` 捕获时按失败写入 `success=0` 或 `result=0`。
- **`return run <命令>`**：执行一次内层命令，然后立即结束当前函数；函数的成败标志和返回值等于内层命令的 success 和 result。内层命令失败时，`return` 自身失败并输出 success=0、result=0，函数仍会结束。内层命令是 **Void**（如没有执行 `return` 的函数）时，`return run` 也按失败处理并输出 0。
  - `return run execute ... run ...`：`return` 一定会执行并结束函数；若其中的 `execute` 条件不成立，函数得到失败结果 0。
  - `execute ... run return run ...`：如果外层 `execute` 条件不成立，`return` 不会被执行，函数继续执行后续行。
- **`return` 自身的输出可被捕获**：`execute store result storage <id> <path> int 1 run return run data get storage <id> <x>` 会先把 `<x>` 的结果保存到 `<path>`，再让当前函数以该结果返回并结束（后续行不执行）。同理 `execute store success ... run return fail` 写入 0。`return run execute store ... run ...` 中内层的 `store` 也会在内层命令完成后、函数返回前写入。
- **`execute if/unless function <id>`**：真正执行该函数一次（副作用会保留），判断其是否有返回结果且返回值不为 0。`return 7` 和 `return -1` 为真；`return 0`、`return fail` 以及没有 `return` 的 Void 函数为假。
- 当前函数执行 `return` 后剩余行不会执行；调用者继续执行调用行之后的内容。嵌套函数各自只结束自己的函数体，`return run function ...` 把内层结果向外传播；`return run` 也可以和普通 `function` 一样被 `C-c i` 步入调试。

### `tag`

```mcfunction
tag @e[type=pig] add farm
tag @e[tag=farm] remove farm
tag @e[type=pig] list
```

Java 版语法 `tag <targets> add|remove|list [<name>]`：

- 目标选择器基于当前 `GameContext.entities` 求值；普通模拟直接修改选中实体 NBT 的 `Tags` 字符串列表，因此后续 `tag` / `type` / `nbt` 选择器、仿真上下文快照、上下文文件保存和调试树都会看到新值
- `add <name>`：给尚未拥有该标签且当前标签数少于 1024 的实体添加；返回实际获得新标签的实体数量；所有目标已拥有该标签或已达 1024 上限时失败并返回 0
- `remove <name>`：在服务端路径中（调试模式，或普通模式服务端可用时），先发送完整的 `tag <targets> remove <name>` 命令，再按本地执行来源和 `<targets>` 从上下文中选出实体、收集 UUID，逐个执行 `data get entity <uuid> Tags` 并用服务端返回的 `Tags` 替换对应实体；`Found no elements matching Tags` 视为空标签并从实体删除 `Tags` 字段，`No entity was found` 视为实体已不在服务端并从游戏上下文删除该实体（后续命令适配器也采用这一约定）。没有同步服务端通道时保留本地直接修改逻辑。命令仍按本地修改前的标签状态计算成功数量；移除后列表为空会删除 `Tags` 字段，没有实体被移除时失败并返回 0
- `list`：逐实体输出 `"<实体名或 @e[下标]> has the following tags: <标签列表>"`，返回所有选中实体的标签总数；没有任何标签时失败并返回 0
- 标签名必须是单个不含空白的字符串；`add <name>` 不会重复添加同名标签

### `summon`

```mcfunction
summon minecraft:acacia_boat
summon acacia_boat 10 64 -3
summon minecraft:acacia_boat ~ ~1 ~ {CustomName:'"Probe"',NoAI:1b}
```

Java 版语法 `summon <entity> [<pos>] [<nbt>]`：

- `<entity>`：实体类型 ID，可省略 `minecraft:` 命名空间；省略 `<pos>` 时使用当前执行来源的位置（`execute positioned` / `at` 解析后的坐标）。命令成功时 result=1
- `<nbt>`：必须是 SNBT 复合标签；格式错误或不是复合标签会生成命令错误
- 服务端路径按固定顺序执行：先用 `execute positioned <解析后的坐标> summon <实体类型> run data get entity @s`（非主世界时加上 `execute in <维度>`）生成实体并读取初始 NBT，从返回的 NBT 中记住实体的 `UUID`；`summon` 没有写 NBT 时，直接把这一步返回的 NBT 补上 `id`（实体类型）后存入游戏上下文的实体列表。写了 NBT 时，再发送 `data merge entity <UUID> <原始 SNBT>`，然后执行 `data get entity <UUID>` 读取最终 NBT，补上 `id` 后追加到游戏上下文。原始 `summon` 不会再次经通用镜像发送，避免重复生成
- 实体生成在尚未加载的区块时，首次 `data merge entity` / `data get entity` 会返回 `No entity was found`。此时 RedTrace 用 `forceload query` 确认该区块未被其他来源强制加载，再临时 `forceload add`，等待实体可回读后重新应用 `data merge entity` 并执行 `data get entity`，最后 `forceload remove` 恢复原状态；已经被强制加载的区块不会被取消加载
- `execute summon <entity>` 也受支持：按当前执行来源的维度与位置生成实体，并把后续 `@s` 执行者切换为新实体，因此可以在同一命令的 `run` 或结尾条件中使用 `@s`。步进预演遇到 `execute summon` 会保守标记为需要实际执行，不按旧的执行者推断
- 没有同步服务端执行通道（普通本地模拟）时，退化为生成最小实体 NBT（`id`、`Pos`、`Motion`、`Rotation`、随机 `UUID`），应用 NBT 后保存到游戏上下文
- Minecraft 26.3 的 `/data merge entity` 不会改写已经生成实体的 `UUID`；若 `summon` 的 NBT 中写了 `UUID`，最终保存的是服务端实际 UUID（与直接用 `/summon` 指定 UUID 的行为不同）

### `tp` / `teleport`

`tp` 是 `teleport` 的别名，支持以下 Java 版语法：

```mcfunction
teleport <destination>
teleport <targets> <destination>
teleport <location>
teleport <targets> <location>
teleport <targets> <location> <rotation>
teleport <targets> <location> facing <facingLocation>
teleport <targets> <location> facing entity <facingEntity> [<facingAnchor>]

<rotation> := <yaw> <pitch>
<facingAnchor> := eyes | feet
```

- `<destination>`、`<targets>` 与 `<facingEntity>` 支持目标选择器、玩家名/UUID、离线玩家名和实体 `CustomName`/`name`。`<targets>` 选择器可以匹配多个实体；`<destination>` 和 `<facingEntity>` 必须恰好选中一个实体。目标选择器没有匹配实体时按既有规则输出警告并失败 0，不中止后续命令；目标不唯一、目标字符串无效等产生命令错误
- `<location>` 与 `<facingLocation>` 是坐标参数，`~` 相对于当前执行来源的位置，而不是被传送实体的位置
- `teleport <destination>` 把当前执行实体传送到 destination 实体的位置，并复制该实体的 `Rotation`（没有 `Rotation` 时按 `0 0`）；`teleport <targets> <destination>` 对每个目标执行同样的位置与旋转复制
- `teleport <location>` 传送当前执行实体，并把旋转设置为当前**命令执行来源**的旋转（`execute at <entity>` 会把来源旋转设为该实体的旋转）；`teleport <targets> <location>` 只修改位置，保留每个目标原有的 `Rotation`
- `teleport <targets> <location> <rotation>` 把 yaw、pitch 写入 `Rotation`；原版会把角度归一到 `[-180, 180)`
- `facing <facingLocation>` 从**传送后**的位置朝向指定坐标；`facing entity <facingEntity>` 默认使用 `feet` 锚点，`eyes` 使用实体的眼部高度（内置玩家、盔甲架、猪、牛、羊、鸡、僵尸、骷髅、苦力怕、蜘蛛、末影人、村民、铁傀儡等常用实体；未收录的实体按脚部处理）。yaw/pitch 按原版公式计算并归一到 `[-180, 180)`
- 传送只改写实体的 `Pos` 与 `Rotation`（需要保留旋转的形式不改写 `Rotation`），`UUID`、`id`、`Tags` 和其他 NBT 保持不变。成功时命令 result 是实际传送的实体数量，`execute store result` 保存该数量，`execute store success` 为 `1`
- 单参数形式（`<destination>` 或 `<location>`）需要一个执行实体；没有执行实体时产生命令错误。`<targets> ...` 形式明确指定目标，不要求有执行实体
- 调试/服务端模式下，`tp`/`teleport` 的镜像命令会始终显式补回本地执行来源：`execute as <执行者UUID> [in <维度>] positioned <来源坐标> rotated <来源yaw> <来源pitch> run <原命令>`，使服务端的相对坐标、朝向和单参数形式与本地模拟一致
- 语法高亮：`tp`/`teleport` 命令名为蓝色，目标选择器及其参数、裸目标名称/UUID、坐标和旋转数字、`facing`/`entity`/`eyes`/`feet` 关键字分别使用对应语义配色

### `team`

```mcfunction
team add red
team add blue {"text":"Blue Team","color":"blue"}
team modify red friendlyFire false
team modify red color dark_red
team join red @e[type=pig]
team join red
team leave Bob
team empty green
team remove green
team list
team list red
```

Java 版语法 `team add|remove|empty|modify|join|leave|list`，直接修改当前游戏上下文中的团队集合：

- `<team>`：团队名称，仅允许 `-`、`+`、`.`、`_`、`A-Z`、`a-z`、`0-9`，区分大小写；重复添加同名团队、操作不存在的团队都会产生命令错误
- `team add <team> [<displayName>]`：创建团队，省略显示名时使用团队名；成功返回创建后的团队总数。`displayName`、`prefix`、`suffix` 必须能被 SNBT 解析（与记分项显示名一致，只校验 SNBT，不进一步校验文本组件结构）
- `team remove <team>`：删除团队并同时移除其全部成员关系，返回删除后的剩余团队总数
- `team empty <team>`：清空团队成员，返回被移除的成员数量
- `team modify <team> <option> <value>`：修改显示名或团队设置，成功的 result 为 0。设置项：`displayName`；`color`（`reset`、`black`、`dark_blue`、`dark_green`、`dark_aqua`、`dark_red`、`dark_purple`、`gold`、`gray`、`dark_gray`、`blue`、`green`、`aqua`、`red`、`light_purple`、`yellow`、`white`）；`friendlyFire`、`seeFriendlyInvisibles`（`true`/`false`）；`nametagVisibility`、`deathMessageVisibility`（`always`、`never`、`hideForOtherTeams`、`hideForOwnTeam`）；`collisionRule`（`always`、`never`、`pushOtherTeams`、`pushOwnTeam`）；`prefix`、`suffix`（SNBT 文本组件）。默认值按 26.3 实测：颜色 `reset`、`friendlyFire` 与 `seeFriendlyInvisibles` 均为 `true`、两种可见性与碰撞规则均为 `always`、前缀/后缀为空字符串
- `team join <team> [<members>]`：成员是记分板持有者，可以是目标选择器（按当前实体列表求值）、玩家名/离线玩家名、UUID、`#` 虚拟持有者或 `*`（计分板当前追踪的全部持有者）；省略 `<members>` 时使用当前执行实体，没有执行实体则产生命令错误。成功返回传入/解析出的成员数量（即使成员已经在该团队也计数）；一个持有者加入新团队时会自动从旧团队移除
- `team leave <members>`：`<members>` 必填，语法同 `team join`；返回实际从某个团队移除的成员数量，本来不在任何团队的持有者不计入且不报错
- `team list`：返回团队总数，并通过数据输出 `teams` 给出逗号分隔的团队名；`team list <team>` 返回该团队的成员数量，并通过数据输出 `team <团队名>` 给出逗号分隔的成员持有者键
- 团队设置和成员保存在游戏上下文中，不写入实体 NBT；`team=` / `team=!` 目标选择器、调试树 `游戏上下文 → 团队` 分支以及上下文文件保存/加载都会读取这份数据。调试服务端模式下命令仍会经通用镜像发送到服务端，本地团队状态按上述规则维护

### `effect`

```mcfunction
effect give @e[type=pig] speed
effect give @e[type=pig] speed 60 1 true
effect give @a night_vision infinite 0 true
effect clear
effect clear @a speed
effect clear @e[type=zombie]
```

Java 版语法 `effect give <targets> <effect> [<seconds>|infinite] [<amplifier>] [<hideParticles>]` 与 `effect clear [<targets> [<effect>]]`：

- `<targets>`：目标选择器、玩家名或 UUID；只对生物（LivingEntity）生效，物品、投射物等非生物目标被忽略。没有目标的 `effect clear` 使用当前执行实体，没有执行实体时命令失败。
- `<effect>`：26.3 的 `minecraft:mob_effect` 注册项 ID，可省略 `minecraft:` 命名空间（如 `speed`、`minecraft:night_vision`）；未知效果是命令错误。26.3 不支持效果标签（`#...`），效果标签从 26.4 快照开始加入。
- 26.3 Java 版支持的 40 个效果 ID：`speed`、`slowness`、`haste`、`mining_fatigue`、`strength`、`instant_health`、`instant_damage`、`jump_boost`、`nausea`、`regeneration`、`resistance`、`fire_resistance`、`water_breathing`、`invisibility`、`blindness`、`night_vision`、`hunger`、`weakness`、`poison`、`wither`、`health_boost`、`absorption`、`saturation`、`glowing`、`levitation`、`luck`、`unluck`、`slow_falling`、`conduit_power`、`dolphins_grace`、`bad_omen`、`hero_of_the_village`、`darkness`、`trial_omen`、`raid_omen`、`wind_charged`、`weaving`、`oozing`、`infested`、`breath_of_the_nautilus`。仅基岩版的 `fatal_poison`、`freezing` 不是 26.3 Java 版注册项。
- `<seconds>`：1..1000000 秒（越界为命令错误）；省略时普通效果默认 30 秒（600 tick），`instant_health`、`instant_damage`、`saturation` 直接以 tick 为单位且省略时为 1 tick。`infinite` 保存为 `duration:-1`。
- `<amplifier>`：0..255，默认 0，按无符号字节保存（255 显示为 `-1b`）。
- `<hideParticles>`：`true`/`false`，默认 `false`；为 `true` 时同时写入 `show_particles:0b` 与 `show_icon:0b`，为 `false` 时不写 `show_particles`（默认 true）且 `show_icon:1b`。要指定 `hideParticles` 必须同时写出 `<amplifier>`。
- 结果：`effect give` 成功时 `execute store success` 为 1，result / `execute store result` 为实际新增或更新效果的实体数；所有目标都不是生物、对该效果免疫、或已有相同/更强效果时命令失败，result 与两种 store 均为 0。`effect clear` 同理，result 为实际移除效果的实体数（清除全部时只要该实体有任意效果被移除就计 1，清除指定效果时按效果 ID 匹配）；没有效果可移除时失败。`execute store success ... run effect ...` 在命令失败时也写入 0。
- 实体 NBT：在实体的 `active_effects` 列表中添加/更新条目，字段包括 `duration`、`show_icon`、可选的 `amplifier`、`id` 与仅在为 false 时出现的 `show_particles`；以更高等级但更短时间替换时会生成不带 `id` 的 `hidden_effect`，条目按 26.3 的 `MobEffectInstance.update` 规则保留/合并。清空后移除 `active_effects` 字段。效果不会被模拟 tick 消耗。
- 调试服务端模式下命令仍会镜像到服务端；成功后会按受影响实体 UUID 执行 `data get entity <UUID>` 并用返回 NBT 更新游戏上下文的实体（保留服务端输出缺失的 `id`/`UUID`）。服务端不可用或没有同步执行通道时只维护本地 NBT。
- 实体免疫（26.3 实测）：`wither`、`ender_dragon` 免疫全部效果；`spider`、`cave_spider`、`nautilus`、`zombie_nautilus` 免疫 `poison`；`wither_skeleton` 免疫 `wither`；`parched` 免疫 `weakness`。此外 `poison`/`regeneration` 遵循 `#minecraft:ignores_poison_and_regen`，`infested` 遵循 `#minecraft:immune_to_infested`（`silverfish`），`oozing` 遵循 `#minecraft:immune_to_oozing`（`slime`）。

### `kill`

```mcfunction
kill
kill @e[type=pig]
kill 00000005-0000-0006-0000-000700000008
```

Java 版语法 `kill [<targets>]`：

- `<targets>` 支持目标选择器、玩家名/实体名（可用引号包裹）、UUID 或离线玩家名；省略时以当前执行来源的实体为目标，没有执行实体时命令失败并返回 0。
- 成功时从游戏上下文的实体列表中移除所有匹配实体，result 为实际移除的实体数（例如一次杀死 2 只猪得到 result=2）；目标选择器为空、名称/UUID 不存在等没有匹配实体的情况失败并返回 0，`execute store result` 写入 0。额外参数是命令错误；无执行者属于失败 0，不产生错误信息。
- 移除后会同步修正当前执行者与 `at` 坐标实体的实体下标；`execute as @e run kill` 等已计划的多分支会按 UUID 重新绑定各自执行者，因此每个分支都会杀死自己的目标。
- 调试服务端模式下命令仍会镜像到服务端；镜像在本地移除实体前按当前执行上下文生成，因此 `execute as ... run kill @s` 保留 `as <UUID>`，顶层无目标的 `kill` 会补成 `execute as <默认执行者UUID> run kill`。没有同步执行通道时只维护本地实体列表。

### `scoreboard objectives add`

```text
scoreboard objectives add <objective> <criteria> [<displayName>]
```

- `<objective>`：单个不含空白的词，允许字符 `-`、`+`、`.`、`_`、`A-Z`、`a-z`、`0-9`
- `<criteria>`：接受简单准则 `dummy`、`trigger`、`deathCount`、`playerKillCount`、`totalKillCount`、`health`、`xp`、`level`、`food`、`air`、`armor`，以及统计复合准则（如 `minecraft.mined:minecraft.oak_log`、`minecraft.killed_by:minecraft.zombie`）；`teamkill.<颜色>` 与 `killedByTeam.<颜色>` 仅做语法校验并标 TODO，队伍事件计分尚未模拟
- `[<displayName>]`：可选文本组件（JSON/SNBT 对象、数组或字符串）；保存原始组件文本并随游戏上下文 JSON 的 `scoreboard.displayNames` 持久化。记分板侧边栏等显示槽位仍不模拟
- 记分项名称重复、名称字符非法、准则无效或显示名组件无效会产生命令错误；没有同步服务端通道（本地模拟）时 `health`/`xp`/统计准则等不会自动随游戏事件更新；服务端路径（调试模式，或普通模式服务端可用时）会在需要读取计分板的命令执行前同步非 dummy 分数（见下文）
- 语法高亮：`scoreboard` 为命令蓝、`objectives`/`add` 为关键字紫，`<objective>` 为加粗亮天蓝、`<criteria>` 为桃色、`[<displayName>]` 按 JSON 语法着色；`vmr.run` 这样的目标名整体按 objective 色显示，内部的 `run` 不再被误判为 execute 子命令关键字

### `scoreboard objectives remove`

```text
scoreboard objectives remove <objective>
```

- 服务端路径中格式完整时（调试模式，或普通模式服务端可用时），先向服务端发送完整命令；执行完成后才在本地删除对应计分项，同时删除它的显示名和所有持有者的分数
- 本地没有该计分项时不修改任何数据，命令返回失败 0（不产生命令错误、不输出警告）
- 没有同步服务端通道时仍使用本地删除实现；语法高亮与 `objectives add` 一致：`<objective>` 为加粗亮天蓝，`vmr.run` 整体按 objective 着色，内部的 `run` 不会当作 execute 子命令

### 非 dummy 计分项同步

- 仅在服务端路径中启用（调试模式，或普通模式服务端可用时），且仅当本地记分板至少存在一个准则不为 `dummy` 的计分项时才同步；只有 dummy 计分项时不会发出额外服务端查询
- 按需刷新：只有当命令实际读取至少一个**非 dummy** 计分项时才在执行前刷新。只读取 dummy 计分项的命令（例如 `execute if predicate luisb1202:random2 run scoreboard players add @s[tag=afijo_aplastante] q_aplastante 3`，且谓词不读取非 dummy 记分项）不会为了无关的统计记分项刷新全部实体和分数。`ScoreboardReadDetector.readsNonDummyScoreboard` 是集中判断点，当前识别：
  - `execute` 的 `if`/`unless`：`score`、`predicate`，以及带 `scores` 过滤器的 `entity`、`as`、`at` 目标选择器；并递归检查 `run` 后的命令
  - `tellraw`/`title` 的 score 文本组件，以及 `interpret` 为 true 的 NBT/storage 文本组件
  - `compute default` 与 `data modify ... compute (default|block|entity)` 的数值提供器：识别 `score` 提供器及条件谓词中读取计分板的部分（score 提供器的执行求值尚未实现，检测已预留）
  - `scoreboard players get`/`add`/`remove`/`operation`/`enable`，目标为 `*` 的 `set`/`reset`（读取当前持有者集合），以及 `execute store result/success score *` 和带 `scores` 过滤器的 store 目标选择器；其他目标只检测带 `scores` 过滤器的选择器
  - 目标选择器 `scores=...` 已纳入检测并按其当前分数过滤；外部谓词、`scores` 选择器以及无法直接列出记分项来源的文本/数值提供器等读取按保守策略整批刷新
- 精确刷新计划：`FunctionSimulator` 根据当前已解析命令只收集实际读取的“持有者 + 记分项”组合（`ScoreboardSyncPlan`）。对于显式玩家名/UUID，以及顶层 `scoreboard players get|add|remove|operation|enable @s ...` 解析出的当前执行者，只把这些持有者加入查询；不刷新服务端实体列表，只执行对应持有者的 `scoreboard players list <holder>`（多个持有者合并为一批）并只写回命令涉及的记分项
- 选择器或 `*` 无法预先确定持有者时，先刷新全部实体（`execute as @e run data get entity @s`；若有实体数据缺少 `id`，再执行 `execute as @a run data get entity @s UUID` 补回玩家类型），再只查询命令涉及的记分项；`execute` 分支内部的 `@s` 也按该分支可能的持有者回退到所有实体持有者，但仍只查相关记分项。`tellraw`/`title` 的 score 文本组件、外部谓词、数值 provider 等无法从命令拆出具体记分项的读取仍保守回退到整表刷新
- 服务端返回 `<holder> has N score(s):` 及其后若干 `[objective]: value`（或 `<holder> has no scores to show`）时解析分数；在线玩家的分数头使用玩家名，按批量查询顺序映射回原 UUID。只把本次命令请求的记分项写回本地；已成功返回的持有者中，请求的记分项若未出现在列表里就清除旧记录，请求之外的记分项不读取也不修改；无法识别的反馈保持原值
- 直接以名字读取的虚拟/离线持有者（例如 `Alice`、`#test`）会按需查询并写回对应分数；只有选择器/`*` 路径仍只覆盖当前实体 UUID 持有者，不会自动更新未涉及的虚拟持有者
- 新增 `mts -us`（`minecraft_test_server -us` 等价）手动执行同一读取流程；后台读取完成后在 UI 线程统一写入实体和分数，当时只同步非 dummy 计分项；`-us` 现已改为同步全部计分项（见“未发布”）
- 扩展方式：新增会读取计分板的命令时实现 `ScoreboardReadDetector.Rule` 并调用 `ScoreboardReadDetector.register(...)`；选择器、谓词、数值提供器和文本组件分别在 `TargetSelector.usesScoreboard`、`PredicateEvaluator.usesScoreboard`、`NumericProviderEvaluator.usesScoreboard`、`TextComponentEvaluator.usesScoreboard` 中登记
- 查询超时或通信失败会把当前命令标记为同步错误；没有同步服务端通道（本地模拟）时不受影响

### `scoreboard players set`

```text
scoreboard players set <targets> <objective> <score>
```

- `<targets>`：选择器（如 `@a`、`@e[type=pig]`）可以匹配多个实体，`set` 会逐个设置所有选中实体的分数；也支持单个虚拟玩家/实体名字面量，如 `Alex`、`#test`
- 以 `#` 开头的隐藏虚拟玩家名（如 `#leafdecay_hook`、`#installed`）是合法记分板持有者，可用于 `scoreboard players set/add/remove/get/reset` 以及 `execute if/unless score`、`execute store result/success score`；行首的 `#` 整行仍是注释
- 复数目标 `*` 表示当前记分板追踪的所有持有者；`set`、`add`、`remove`、`reset` 均支持多目标和 `*`。`set`/`add`/`remove` 成功返回 1，`reset` 返回处理数量；`operation` 支持多目标/来源并返回各目标最终分数之和（见下）
- `<objective>`：已存在的记分项名称，支持 `vmr.run` 这类带点名称
- `<score>`：32 位整数（`-2147483648..2147483647`）；越界、非整数或目标记分项不存在会产生命令错误
- 命令成功返回 1；选择器选中多个实体时仍然只返回 1，不给选中实体返回数量
- 语法高亮：`scoreboard` 命令蓝、`players`/`set`/`add`/`remove` 关键字紫，`<targets>`（选择器变量青绿、参数键淡紫、参数值柔和绿；名字面量为亮天蓝）、`<objective>` 亮天蓝、`<score>` 桃色；同样的配色也适用于 `execute ... run`（以及 `return run`）后的该命令，而不只识别行首的 `scoreboard`
- 单数 `<target>` 命令（当前实现中的 `get`）仍只接受 1 个分数持有者；在该位置 `*` 无效并报错，多个实体命中也会报错

### `scoreboard players add`

```text
scoreboard players add <targets> <objective> <score>
```

- 将每个目标持有者在 `<objective>` 中的分数增加 `<score>`；目标尚无该记分项的分数时，增加前视为 `0` 分
- `<score>` 必须是非负的 32 位整数（`0..2147483647`）；负数会产生命令错误，且不创建或修改任何分数
- `<targets>` 支持选择器、玩家名/UUID、`#` 虚拟玩家名和 `*`；`<objective>` 必须已经存在
- 增加结果限制在 32 位有符号整数范围内（超过 `2147483647` 时按上限保存）；命令成功返回 1
- `remove` 使用相同语法和非负分数限制，从当前分数（缺失时视为 `0`）中减去指定数量；负数同样报错
- 语法高亮与 `set` 一致：`players`/`add`/`remove` 为关键字紫，目标选择器使用选择器配色，名字面量与 `<objective>` 为亮天蓝，`<score>` 为桃色

### `scoreboard players operation`

```text
scoreboard players operation <targets> <targetObjective> <operation> <source> <sourceObjective>
```

- `<operation>` 支持 `=`、`+=`、`-=`、`*=`、`/=`、`%=`、`<`、`>`、`><`。`=` 赋值，`+=`/`-=`/`*=` 求和/求差/求积，`/=` 向下取整，`%=` 取余，`<`/`>` 取较小/较大值，`><` 交换目标与来源分数。
- 对每个目标，先把缺失的目标分数建立为 0，再按来源列表逐个处理；每个来源分数缺失时也在运算前建立为 0。`+=`、`-=`、`*=` 按 32 位整数运算并允许溢出回绕；`/=` 使用 `Math.floorDiv` 向下取整，`%=` 使用 `Math.floorMod`（余数取除数符号）；除数为 0 时命令失败。除 `><` 外，来源分数保持不变。
- 目标与来源支持目标选择器、玩家名/UUID、`#` 虚拟持有者和 `*`（计分板当前追踪的全部持有者）。多目标/多来源时，每个目标在外层、来源在内层依次运算：一个目标完成全部来源运算后，才处理下一个目标。顺序遵循目标选择器的返回顺序；真实 26.3 中 `@e` 默认不是距离顺序，`@p` 或 `@e[sort=nearest]` 才提供由近到远的顺序，RedTrace 不额外重排。
- 命令成功时 success=1，result 是每个目标完成所有来源运算后的最终分数之和（按 32 位整数相加）；可用 `execute store result` 捕获该值。除数为 0 等失败会中止命令，但此前已经完成的修改保留。
- 语法高亮：`scoreboard` 命令蓝，`players`/`operation` 关键字紫；目标与来源持有者按选择器或名字面量着色，两个记分项亮天蓝，运算符号关键字紫。

### `scoreboard players enable`

```text
scoreboard players enable <targets> <objective>
```

- `<objective>` 必须是已存在且准则为 `trigger` 的记分项；`dummy` 等其他准则会产生命令错误
- `<targets>` 支持目标选择器、玩家名/UUID、`#` 虚拟持有者和 `*`。命令接受非玩家实体，并同样为它们记录启用状态；只有玩家能够实际使用 `/trigger` 触发记分项
- 对每个目标，若在 `<objective>` 中没有分数，会先设为 `0`；已有分数保持不变。只有从未启用变为已启用的目标才计数，成功 result 为新启用的目标数量；所有目标都已启用时输出 `[警告] 没有发生变化：记分项 <objective> 的触发器已经启用`，返回失败 `0`（不计入错误，也不中止后续命令），不修改数据
- 启用状态按“持有者 + 记分项”保存在 `Scoreboard` 中，随上下文复制和 `scoreboard.enabledTriggers` 一起持久化；`scoreboard players reset` 和删除记分项会清除对应状态，成功执行 `/trigger` 后也会再次禁用。当前仅实现 `enable` 子命令，`/trigger` 命令本身的执行尚未接入模拟器
- 语法高亮：`scoreboard` 命令蓝、`players`/`enable` 关键字紫，目标选择器按选择器配色、名字面量为亮天蓝，`<objective>` 亮天蓝

### `gamerule`

```mcfunction
gamerule keep_inventory
gamerule keep_inventory true
gamerule random_tick_speed 5
```

Java 版语法 `gamerule <rule> [<value>]`：

- 省略值：查询当前值并以 `Gamerule <rule> is currently set to: <value>` 反馈，命令成功返回 1
- 带值：按规则表类型严格校验，布尔规则只接受 `true`/`false`，整数规则只接受 32 位十进制整数；写入当前 `GameContext.gameRules` 并反馈 `Gamerule <rule> is now set to: <value>`，命令成功返回 1
- 未知规则名（大小写敏感）、类型不符或整数越界产生该条命令错误，规则值保持不变
- 26.3 的规则名使用蛇形写法（如 `keep_inventory`）；`keepInventory` 不是合法规则名，会按未知规则报错。语法高亮只按 `gamerule` 后的参数位置着色，不代表规则存在或参数合法
- 编辑器诊断卡片会在运行前按同一张规则表检查名称、布尔/整数类型和 32 位范围，精确标出规则名或值所在的列；`keepInventory` 会建议 `keep_inventory`，同一批检查也覆盖 `execute ... run gamerule` 与 `return run gamerule`
- 修改后的值会立即用于后续函数运行、调试树“游戏规则”分支和上下文快照/保存；`execute store result ... run gamerule ...` 可捕获成功返回的 1
- 规则值可被查询/修改不代表规则行为已实现：目前只有 `max_command_sequence_length`（函数执行链）和 `max_command_forks`（函数标签多目标与 `execute as/at/positioned as` 分支）接入行为，其余规则只保存为数据

### `random`

```mcfunction
random value 5..10
random roll 1000.. minecraft:blocks/acacia_leaves
random value 1..2147483646 redscript:class
execute store result storage minecraft:__memory__ new_class.path int 1 run random value 0..2147483645 redscript:class

random reset *
random reset demo:test
random reset demo:test 42 false true
random reset * 0 true true
```

语法：

```text
random (value|roll) <range> [<sequence>]
random reset * [<seed> [<includeWorldSeed> [<includeSequenceId>]]]
random reset <sequence> [<seed> [<includeWorldSeed> [<includeSequenceId>]]]
```

- **`random value <range> [<sequence>]` / `random roll <range> [<sequence>]`**：抽取并返回一个均匀分布的整数。`value` 与 `roll` 抽取的数值和 success/result 输出相同，区别只在于原版中 `value` 仅提示执行玩家、`roll` 提示所有玩家；RedTrace 没有玩家接收者模型，因此两者都不产生聊天输出。
- **`<range>`** 是整数范围：`a..b`、`..b`（省略下界为 `-2147483648`）、`a..`（省略上界为 `2147483647`）、`..`（完整 int 范围）或单个整数 `a`（相当于 `a..a`）。上下界必须是 32 位整数。
- **范围限制**：范围内可能产生的数值个数必须**至少为 2**。`0..2147483646`、`0..`、`..` 和完整 32 位整数范围 `-2147483648..2147483647` 都是合法范围，会返回落在闭区间内的均匀随机整数（大范围使用拒绝采样）。只有单值范围（如 `5`、`0..0`、`2147483647`）或 min>max（如 `5..4`，可能值少于 2 个）是**执行失败**：success=0、result=0、无错误信息，不中止函数；`execute store result/success` 会写入 0。小数、类型后缀、越界整数等不合法参数会产生该行错误。
- **`<sequence>`**：可选的随机序列命名空间 ID，例如 `redscript:class`。未指定时使用模拟器的世界默认随机源；指定时在该序列自己的状态上抽样，不存在则按当前默认参数现场创建。
- **`random reset *`**：移除所有随机序列，返回真正被移除的序列数量（没有序列时成功返回 0）。`reset *` 无参数时不修改默认创建参数；带 `<seed>` / `<includeWorldSeed>` / `<includeSequenceId>` 时同时更新后续现场创建序列所用的默认参数（初始默认 `seed=0, includeWorldSeed=true, includeSequenceId=true`）。省略的布尔参数沿用此前保存的默认值。
- **`random reset <sequence>`**：重新创建指定序列，返回 1；可用 `<seed>` 和两个布尔值覆盖当前默认创建参数。`includeSequenceId=false` 时相同 seed 的不同 sequence id 会产生相同的初始随机流；`includeWorldSeed=true/false` 和不同 seed 会影响派生状态。
- 随机数、`random reset` 成功时命令输出 success=1，result 分别为抽取到的整数 / 重置的序列数量；失败时 success=0、result=0。`execute store result ... run random value ...` 可以保存抽取结果。
- 模拟器使用固定种子的确定性伪随机实现（世界种子是固定的模拟常量），便于重复调试；**不保证与原版 Minecraft 的具体随机值逐位一致**，也不适合作为世界概率分布或真实 `/random` 序列状态的精确验证。

### `execute`

```mcfunction
execute <子命令>... run <command>
execute <子命令>... (if|unless) <condition>

<子命令> := if <condition>
           | unless <condition>
            | store result  storage <id> <path> <type> <scale>
            | store success storage <id> <path> <type> <scale>
            | store result  entity <target> <path> <type> <scale>
            | store success entity <target> <path> <type> <scale>
            | store result  score <targets> <objective>
            | store success score <targets> <objective>
           | as <targets>
           | at <targets>
           | in <dimension>
           | positioned <x> <y> <z>
           | positioned as <targets>
           | summon <entity>

<condition> := data storage <id> <path>
             | data storage <id> <SNBT>
             | predicate <predicate-id>
             | predicate <SNBT>
             | function <id>
             | block <pos> <block-predicate>
             | score <target> <targetObjective> (=|<|<=|>|>=) <source> <sourceObjective>
             | score <target> <objective> matches <range>
             | items block <pos> <slots> <item-predicate>
             | items entity <targets> <slots> <item-predicate>

<block-predicate> := <block-id>|<#block-tag> [ [state=value,...] ] [ {NBT} ]

<slots> := <槽位名> | <槽位>.* （如 armor.*、container.*）
<item-predicate> := * | <item-id> | #<item-tag> [ [<component>=<value>|<component>~<predicate>,...] ]

<type> := byte | short | int | long | float | double
```

- **顺序执行与结尾**：子命令从左到右依次处理；所有中途的 `if` / `unless` 条件都成立才继续。`run` 只能在末尾出现一次，后面可以继续是另一条 `execute`（嵌套 `execute` 不改变语义）；也可以不带 `run`，直接在末尾放一个 `if` / `unless` 条件作为测试命令。`execute run <command>` 也是合法的（没有修饰/条件，直接执行命令）。
- **中途条件不成立 = 分支执行中断**：不再执行后面的条件、`store` 记录和 `run`；即使 `store` 写在失败条件之前，也**不会写入任何值**（目标原值保持不变，目标不存在也不创建）。此时命令 success=0、result=0，不是错误，不计入失败数，`--trace` 显示 `条件不成立`。
- **结尾条件**：没有 `run` 时，最后一个 `if` / `unless` 条件直接输出测试结果，不是错误：
  - `if data storage <id> <path>` 成功时 result=路径实际选中的标签数量（例如 `list[]` 选中 3 个标签则 result=3）；`if data ... <SNBT>` 或 `if predicate ...` 成功时 result=1。
  - `if` 条件不成立时 success=0、result=0；`unless` 在条件原本不成立时成功并 result=1，在条件原本成立时失败并 result=0。
  - 结尾条件测试即使失败，也已是一条执行完毕的命令；前面记录的 `store` 会按 success=0/result=0 写入（与中途条件中断不写不同）。
  - `execute if/unless function <id>` 会执行函数并检查返回值，但按 Java 版它不能位于子命令链的末尾，RedTrace 对此报错。
- **`data storage <id> <path>`**：路径至少选中一个标签时为真；storage 不存在时为假。成功时的 result 是匹配数量。
- **`data storage <id> <SNBT>`**：把 SNBT 与整个 storage 根复合标签匹配，模式是实际的子集：模式复合标签中出现的每个键都必须存在并递归匹配，实际可以有额外键。列表和数组要求长度相等、顺序一致；标量要求 NBT 类型和值都相等；布尔字面量 `true` / `false` 是 `1b` / `0b`。
- **`function <id>`**：真正加载并执行该函数一次（它的聊天输出、数据修改等副作用都会保留），是否有返回值存在且返回值不为 0。`return 0`、`return fail`、Void 函数以及失败的 `return run` 都使条件为假；`return 7`、`return -1` 为真。`execute unless function` 对结果取反。
- **`block <pos> <block-predicate>`**：按当前执行维度（默认主世界，可由 `in` 切换）在“游戏上下文 → 引用方块”中查找方块。`<pos>` 支持绝对坐标和 `~` 相对坐标，解析后向下取整为方块坐标；`<block-predicate>` 支持方块 ID、`#方块标签`，以及可选的 `[state=value,...]` 方块状态和 `{SNBT}` 方块实体 NBT 谓词；方块标签从数据包 `data/<namespace>/tags/block/`（兼容旧 `tags/blocks/`）递归读取。匹配成功后结尾条件 success/result=1；中间条件不成立会终止后续子命令。引用方块没有被加载、或类型/状态/NBT 信息不足时，按“条件不通过”处理，`unless block` 也不会因此通过，同时把该坐标记录为引用方块（占位信息保持未知）。已经确定的谓词结果会缓存到该方块的 `typeChecks`。在服务端路径中，方块实体状态未知时先通过 `/data get block` 读取 NBT；本地无法确定的类型/状态/NBT 谓词通过服务端 `execute if block ... run scoreboard players set ...` 和临时记分项探测真假并缓存，精确方块 ID 探测为真时还会补全 `type`。局部坐标 `^` 暂不支持（模拟器尚未建模执行旋转）。
- **`items block|entity <source> <slots> <item-predicate>`**：从方块实体或实体 NBT 读取指定槽位/槽位区间的物品，支持 `*`、物品 ID、数据包 `data/<namespace>/tags/item/`（兼容 `tags/items/`）及内置原版 26.3 的 `#物品标签`，以及可选的 `[component=value]` / `[component~predicate]` 测试。命名槽位支持 `weapon`/`weapon.mainhand`/`weapon.offhand`/`weapon.*`、`armor.head|chest|legs|feet|body|*`、`saddle`、`contents`、`container.*`、`hotbar.*`、`inventory.*`、`enderchest.*`、`mob.inventory.*`、`horse.*`、`player.cursor` 和 `player.crafting.*`；方块从 `Items` 读取，实体从 `equipment`、玩家 `Inventory`/`EnderItems` 或其他实体的 `Items`/`Inventory` 读取。`count=<n>` 直接比较堆叠数量；`enchantments~[...]` / `stored_enchantments~[...]` 按原版附魔谓词列表的 `enchantments`+`levels.min/max` 格式匹配；`custom_data~{...}` 使用 NBT 子集匹配，其他组件使用 NBT 相等/子集匹配。条件成立时 result 是全部指定槽位中匹配物品的数量之和（不是槽位数）；`unless` 成功时 result 为 1。方块实体/槽位未知或信息不足时按条件不通过处理；`player.cursor`、玩家当前合成格等未写入实体 NBT 的运行时槽位在离线上下文中视为空。任意 SNBT 槽位源和自定义注册槽位源暂不支持，会作为命令错误报告。
- **`score`**：`if score <target> <targetObjective> (=|<|<=|>|>=) <source> <sourceObjective>` 比较两个分数持有者在各自记分项中的分数；`matches <range>` 检查左侧分数是否位于闭区间。`<target>` / `<source>` 支持目标选择器、玩家名（可包含离线玩家名）、UUID、`#` 虚拟玩家名和 `*`；目标选择器必须最多只能选中一个实体（`@s`、`@p`、`@r` 或带 `limit=1` 的 `@e`/`@a`），会匹配多个实体的选择器是命令错误。两个记分项都必须存在且名称符合记分项规则，不存在的记分项会产生命令错误。没有分数的持有者和 `*` 使条件不通过（不是命令错误）。`<range>` 是 32 位整数范围：`0` 精确匹配、`..0` 小于等于、`0..` 大于等于、`0..1` 为闭区间、`..` 匹配全部整数；单值有效，最小值大于最大值或超出 32 位范围是命令错误。条件成立时命令结果为 `1`，否则为 `0`；作为结尾条件成功时 success/result 均为 `1`。
- **`positioned <x> <y> <z>` / `positioned as <targets>`**：`positioned <pos>` 把执行位置设置为解析后的坐标（支持 `~` 相对偏移）；`positioned as <targets>` 按当前执行来源求值目标选择器，为每个目标实体以其 `Pos` 建立执行分支，不改变 `@s` 执行者，也不改变维度。所有目标位置先按广度优先顺序形成命令上下文分支，再执行后续子命令和 `run`。`positioned as` 的每个目标分支计入 `max_command_forks`；未匹配任何目标时与其他目标选择器命令一样产生警告并返回失败 0。服务端镜像叶子命令时使用解析后的绝对坐标 `positioned <x> <y> <z>`。
- **`in <dimension>`**：把执行维度切换为指定维度，并按当前维度类型与目标维度类型的 `coordinate_scale` 比值缩放执行坐标：`x' = x × s1 / s2`、`y' = y`、`z' = z × s1 / s2`（`s1` 为改变前的维度类型、`s2` 为目标维度类型）。维度 ID 可省略 `minecraft:` 命名空间；未知维度是命令错误，不会执行后续子命令或 `run`。原版维度类型 `overworld`、`overworld_caves`、`the_end` 的 `coordinate_scale` 为 `1.0`，`the_nether` 为 `8.0`；数据包 `data/<namespace>/dimension_type/**.json` 中的 `coordinate_scale` 会覆盖内置值并应用于使用该类型的维度（缺省为 `1.0`，非数字或非正数报告读取错误）。`in` 与 `positioned` 按书写顺序生效：`positioned 80 64 -160 in the_nether` 会得到 `10 64 -20`，而 `in the_nether positioned 80 64 -160` 保持 `80 64 -160`。服务端镜像叶子命令在最终执行维度不是主世界时会补上 `in <维度>`。
- **`summon <entity>`**：在当前执行来源的位置生成一个实体，并把后续执行者切换为新实体；之后 `run` 或结尾条件里的 `@s` 指向它，`@e` 等选择器也能看到这条新增实体。服务端路径与 `/summon` 一样使用 `execute positioned ... summon ... run data get entity @s` 读取初始 NBT，但 `execute summon` 不接受位置和 NBT 参数；没有 NBT 时直接把初始 NBT 加入游戏上下文。
- **`store`** 可以出现多次，处理到它时先记录位置，不影响其他子命令；等最后一个结尾条件或 `run` 命令执行完后才写入：
  - `result` 写入内部命令的整数结果；`success` 写入 `1`（成功）或 `0`（失败或条件不成立）。如果内部命令是 **Void**（没有 success/result 输出，例如没有执行 `return` 的普通函数），则整个 `store` 不写入，目标保持原值（不存在则仍不存在）；例如 `execute store result storage t:d keep int 1 run function demo:void` 不会覆盖 `keep`。
  - 写入值 = `(result 或 success) × scale`，再按指定类型截断。`scale` 可以是普通整数或小数。
  - `store result/success score <targets> <objective>` 的 `<targets>` 支持目标选择器、玩家名/离线玩家名、UUID、`#` 开头的虚拟玩家名和 `*`（`store` 处理时记分板追踪的全部持有者）；目标选择器在 `store` 子命令所在的执行上下文求值，可一次写入多个持有者，例如 `execute as @e[type=player] store result score @s mobhpmax run data get entity @s Health`。`<objective>` 支持 `vmr.run` 这类带点名称，目标记分项必须已经存在。
  - `store result/success score` 不使用 `scale` 或 NBT 类型：`result`/`success` 直接以整数写入记分项；选择器没有匹配任何实体、`*` 没有任何可写持有者或目标记分项不存在时命令失败。
  - 结尾条件测试失败、或 `run` 的内部命令执行失败时，分支已经完整执行完：按 success=0/result=0 写入 `0`，并保留内部命令的错误。中途条件中断时则不写入（见上）。
  - `execute store ... run return ...` 会先按 `return` 自身的 success/result 写入，再让所在函数立即结束。
  - `store storage` 的目标使用与 `data modify ... set` 相同的规则：纯键路径不存在会创建，带下标的路径必须已存在。
  - `store result/success entity <target> <path> <type> <scale>` 的 `<target>` 是单个实体参数（与 `data get entity` 相同的目标语法，选择器必须恰好选中一个实体），在 `store` 子命令所在的执行上下文解析；`<path>` 使用与 `data modify entity` 相同的 NBT 路径规则，写入时保留实体已有的 `UUID` 和 `id`。目标实体在写入时必须仍存在，路径不可写时命令失败。
- 语法高亮：`store` 的 `result`/`success`、`storage`/`score`/`entity`、NBT 类型与 `scale` 分色；`store ... storage <id> <path>` 的资源位置和 NBT 路径按键名着色，`store ... entity <target> <path>` 的实体目标与后续 NBT 路径分别着色（例如 `data.frontier[-1].x` 的 `data`、`frontier`、`x` 都是路径键，不再把 `data` 误染成 `data` 命令），`run` 后的命令继续按自身规则着色。
- `execute` 自身的状态和结果来自结尾条件或内部命令；中途中断返回失败 0，结尾条件按上述匹配数量/1/0 输出。
- `execute` 按 Java 版广度优先语义处理：先为所有命令上下文处理完 `if/unless`、`as/at/in/positioned`（含 `positioned as`）和 `store` 记录，再执行 `run`，最后应用 `store`；因此某个分支 `run` 的内部副作用不会影响同一条 `execute` 其他分支的前置条件或选择器求值。
- **RedTrace 的范围**：目前只模拟不需要真实世界状态的 `execute` 子集：`if/unless data storage`、`if/unless predicate`（数据包谓词 ID 或内联 SNBT，见下）、`if/unless function`、`if/unless block`、`if/unless score`、`if/unless items`、`store result/success storage`、`store result/success entity`、`store result/success score` 和 `run`，以及这些子命令的任意顺序/重复组合。已支持 `as/at/in/positioned`（含 `positioned as`）/`summon` 上下文修饰与 `if/unless entity`；`align`、`anchored`、`facing`、`on`、`rotated` 等其他上下文修饰，`store block/bossbar`，以及 `biome`、`blocks`、`data block/entity`、`dimension`、`loaded`、`slots`、`stopwatch` 等依赖世界/实体/记分板的条件暂不支持（会被解析为语法错误），不能在没有世界模拟的环境下可靠执行。`if block` 的局部坐标 `^` 也暂未实现。

#### 谓词（数据包文件与内联 SNBT）

`execute if predicate <namespace:path>` 会读取数据包谓词文件 `<pack-root>/data/<namespace>/predicate/<path>.json`（兼容旧版 `predicates/` 目录）。JSON 中的 `condition` 字段与内联谓词的 `type` 字段等价，嵌套子谓词同样识别两种字段；文件不存在、id 路径无效或 JSON/SNBT 无效会产生命令错误。也支持直接把 `{...}`、`true` 等 SNBT 作为内联谓词（RedTrace 扩展）。例如：

```mcfunction
execute if predicate luisb1202:random2.5 run say 外部谓词通过
execute if predicate true run say 常量真
execute if predicate {type:"inverted",term:false} run say 取反
execute if predicate {type:"all_of",terms:[{type:"storage",storage:"demo:data",path:"state.ok"}]} run say 组合条件
```

对应的 `data/luisb1202/predicate/random2.5.json` 可以写成 `{"condition":"minecraft:random_chance","chance":0.5}`。谓词文件名中的点（如 `random2.5.json`）是路径的一部分。

谓词规则：

| 形式 | 含义 |
| --- | --- |
| `true` / `false` 或任意非零 / 零数字 | 常量真 / 假（`true` 解析为 `1b`） |
| `{"type":"all_of","terms":[...]}` | 所有子谓词为真；`terms` 必须为列表 |
| `{"type":"any_of","terms":[...]}` | 至少一个子谓词为真 |
| `{"type":"inverted","term":<谓词>}` | 对子谓词取反 |
| `{"type":"storage","storage":"<id>","path":"<path>","match":<SNBT>}` | RedTrace 扩展：路径存在为真；带 `match` 时，选中的任意标签与模式匹配才为真 |

`type`（或数据包 JSON 中的 `condition`）可以带 `minecraft:` 前缀，例如 `"minecraft:all_of"`。`storage` 叶子不是原版谓词类型，是 RedTrace 为了在没有世界状态时也能编写真实条件而提供的扩展。其他谓词类型会报“不支持的谓词类型”。

## SNBT 与 NBT 路径

### SNBT 字面量

```snbt
{
  byte:1b, short:2s, int:3, long:4L, float:1.5f, double:2.5d,
  string:"带转义\n和\"引号\"", single:'也支持单引号', bare:hello,
  flag:true, off:false,
  list:[1,2b,"x"], nested:{k:v},
  bytes:[B;1b,2b], ints:[I;1,2], longs:[L;1L,2L]
}
```

- 整数后缀：`b`/`B`（byte）、`s`/`S`（short）、`L`/`l`（long）；无后缀整数是 `int`。
- 小数后缀：`f`/`F`（float）、`d`/`D`（double）；无后缀小数或科学计数法默认是**单精度浮点 `float`**，需要双精度请显式加 `d`/`D`（例如 `1.5` 是 Float，`1.5d` 是 Double，`1e40` 超出 float 范围会报错而 `1e40d` 有效）。
- `true` / `false` 是 `1b` / `0b`。不带引号的单词是字符串，例如 `hello`。
- 支持单引号、双引号字符串及常见转义（`\n`、`\r`、`\t`、`\\`、`\"`、`\'`、`\uXXXX` 等）。
- 类型数组必须写匹配类型的元素：`[B;1b]`、`[I;1]`、`[L;1L]`。普通列表 `[...]` 可以包含不同类型的元素。
- 数字必须在对应类型范围内；浮点结果必须是有限数。暂不支持 `NaN` 和 `Infinity`。
- 一条命令中的 SNBT 不能跨物理行；使用 `SnbtParser.parse(...)` 这个 Java API 时允许排版换行。

### NBT 路径

```text
stack
new_class.class
stack[-1][-2][-1]
param_tmp[0]
list[]              列表、数组或复合标签的全部子元素
list[0,2,-1]        同一级的下标多选，按书写顺序；负数从末尾开始
data.value.set      键可以是与命令关键字同名的单词
map."a.b".x         键含点号或空格时用单/双引号
```

- 路径用 `.` 访问复合标签的键，用 `[...]` 访问列表 / 数组元素。下标从 0 开始，`-1` 是最后一个元素。
- `[]` 对列表和数组选中全部元素；对复合标签按插入顺序选中全部值。
- 多选中的越界下标会被忽略；全部越界时路径就是不存在。修改命令对不存在的带下标路径不会自动扩展列表。
- 键的裸写形式与 SNBT 标识符一致；其他键请加引号。路径字符串也由 `NbtPath.parse(...)` API 支持。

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
docs/DEBUG_API.md                       编辑器调试 API 与 NeoForge 接入文档
```

## 测试

```powershell
.\gradlew.bat test
.\gradlew.bat ciTest
```

`test` 与 `ciTest` 都是完整测试入口，当前运行全部 69 个测试类、548 个测试。原先排除的 12 个历史 UI 测试类（45 个用例）已按当前界面与调试行为更新并重新纳入全量门禁。

测试覆盖 SNBT 的所有标量和容器类型（无后缀整数默认 Int、无后缀小数和科学计数法默认 Float、显式 b/s/l/f/d 后缀与越界检查）、转义往返、类型数组、NBT 路径的多选与负数下标、`set/merge/append/prepend/insert/compute/remove`、`execute` 顺序执行/多条件/中途条件中断不执行 store（已记录的目标保持原值）/结尾 if data 或 predicate 直接输出匹配数量或 1/结尾 unless 成功输出 1/结尾条件失败时 store 写入 0/无修饰 execute run/`store result|success storage` 的类型、倍率、缺失路径、Void 跳过写入、return 输出捕获/`execute if function` 非零返回值语义/`if function` 不可作结尾、函数解析与宏（宏函数仅展开行首 `$` 宏行、每条宏行必须含有效占位符、数字键路径、`Byte/Short/Int/Long` 去类型后缀、`Float/Double` 普通十进制/指数展开/最多15位小数、字符串去最外层引号且保留内部空格、列表/复合标签/数组用 SNBT、直接 SNBT 参数与 `with storage <id>` 无路径整根/有路径单个复合标签、非宏函数忽略参数、宏缺失参数/无参数/无占位符报错）、`function #标签` JSON 读取（顺序、同 id 去重、嵌套标签、`required:false` 可选缺失、必需缺失与循环引用报错）、直接多函数非 Void 返回值和、全 Void 标签返回 Void、`return run function #tag` 首个非 Void 结果即停止并传播、`execute if function #tag` 逐个执行到首个非 Void 结果、标签内宏函数参数、`return` / `return run` / `return fail` 提前返回与返回值传播、32 位整数解析范围（小数/类型后缀/越界解析失败）、`return fail` 为无错误失败 0、`return run` 传播内层成败与结果并对 Void 内层失败返回 0、外层 `execute store result/success ... run return ...` 能捕获 return 自身输出且函数仍立即结束、`return run execute ...` 与 `execute ... run return ...` 在条件不成立时的区别、Void 函数使 `execute store` 跳过写入且 `execute if/unless function` 只把存在且非 0 的返回值视为真、`random` 命令的 `value`/`roll`、闭区间/开区间/完整范围/单值 int_range 解析、至少两个可能值限制（单值/min>max失败输出 0）、`0..2147483646`/`0..`/`..`/完整 32 位范围均能抽取且落在边界、大范围拒绝采样、`execute store success/result` 捕获、命名随机序列现场创建/连续抽样/相同参数 reset 后可重复/seed 与 includeSequenceId/includeWorldSeed 参数效果、`reset *` 移除数量与默认参数更新（随后创建的序列与显式同参数序列一致）、`new_class` 风格的 `return run function` + 宏 + `execute store result` 链、递归上限、命令数上限、谓词组合、错误后继续执行，以及批处理 CLI 选项与退出码。调试 API 测试额外覆盖条件断点、按函数 id / 文件路径设断点、单步进入/跳过/跳出、暂停请求、命令异常暂停、调用栈、暂停时读写 storage、watch 求值、事件线程切换和会话取消。Emacs 编辑器测试覆盖打开文件、minibuffer、字符/行/单词/翻页移动、目标列保持、滚动、制表符和宽字符、控制字符转义、按键解码，Find file 的 Tab 补全（唯一匹配、公共前缀、目录分隔符、候选分页、隐藏项、`~`、光标后缀），目录列表的排序和 `../` 项、`C-n/C-p` 选择、`Enter` 进入目录或打开文件、`^` 返回上级，`.mcfunction` 词法着色（字符串转义、`say` 消息、`#` 注释、宏占位符、数字后缀、水平滚动和普通文件不着色；直接 `function id` 与 `execute ... run function id` 的函数名亮青高亮、字符串里的 function 不误判、淡蓝暂停行上的函数名深青高亮），编辑器断点（`C-x space` 切换、红色圆点断点栏、按文件分别保留、非 `.mcfunction` 缓冲区拒绝、滚动时圆点固定、编辑行时的位置调整），基本编辑（字符 / Enter / Backspace / Delete / C-d、已修改 mode line 标记、Unicode 输入、Dired 只读），`C-x C-s` / `C-x C-w` 保存（UTF-8、BOM 与 CRLF 保留、无修改提示、scratch 新文件、覆盖确认、另存为和断点迁移、写失败保留修改、未保存修改阻止切换与退出确认），mode line 最左端 Vim 风格彩色模式徽标（蓝色 `-- NORMAL --`、绿色 `-- DEBUG --`、淡紫 `-- DIRED --`，选中窗口徽标后为反显白底、未选中窗口暗灰，echo area 不再重复显示模式），调试步入（`C-c i` 的第二键为不带 Ctrl 的 i，也接受 C-c 后 Tab/Ctrl-I：从暂停行步入直接 `function` 调用与 `execute store result ... run function` 嵌套调用，停在被调函数第一行；命中 `function` 调用行的断点先停在执行前，之后 C-c i 可进入、C-c s 可完整执行整个函数并在调用行完成后暂停；进入外层函数后若第一行仍是 function 调用（包括 return run function），会先停在该嵌套调用行执行前，再按 C-c i 进入内层函数、按 C-c s 整体执行内层并在外层调用行暂停，提前 return 会停止被调函数剩余行并恢复外层和主函数继续调试；暂停在 return 行时内联摘要显示 `返回 9`；C-c s 完整执行被调函数并保留其全部 say 输出，只是不进入其内部逐行调试，进入函数后 C-c s 可在函数内逐行、继续完成后恢复主函数缓冲区和光标；前缀提示含 `i Into`；无会话提示；暂停行与普通代码行的函数名颜色），以及调试模式（`C-c C-d` 切到 `-- DEBUG --`、`C-c C-q` 返回 `-- NORMAL --`，重复切换提示，调试模式标记、调试会话活动期间拒绝编辑/打开/另存为、退出后恢复），`C-x s` 保存别名），多窗口框架（`C-x 2` 上下拆分与 `C-x 3` 左右拆分、新窗口共享同一缓冲区、各窗口独立光标与滚动及独立 mode line、选中/未选中窗口的 mode line 样式、`C-x o` 循环选择、`C-x 0` 删除并重分配其余窗口大小、`C-x 1` 保留唯一窗口、在不同窗口打开不同文件与独立修改状态、删除/替换窗口和 `showBufferInWindow` 的未保存保护、共享同一已修改缓冲区的安全删除、最小尺寸拒绝与过小终端自动折叠布局、窗口之间的制表符分隔线（横线 `─`、竖线 `│` 与嵌套交点 `┬`、暗灰样式）、`C-x ^` / `C-x -` 调整高度、`C-x }` / `C-x {` 调整宽度、逐格调整到最小尺寸后拒绝、`C-x +` 恢复均匀、无拆分时提示、`C-x` 前缀提示列出窗口与调整命令）、模拟运行结果窗口（`C-c C-r` 首次在右侧拆出未选中的只读 `*RedTrace Output*`、焦点/光标留在源窗口、say/tellraw/data get 输出捕获、命令错误后继续、语法错误中止报告、状态与命令计数、重复运行复用并刷新同一结果窗口、结果窗口只读不能编辑保存、未保存/非 mcfunction/空间不足时拒绝、旧结果窗口被关闭或替换后重新创建、`tellraw` 的 `text`/`extra`/`translate` 纯文本提取与非法 JSON 错误）、调试模式运行与高亮（调试模式 `C-c C-r` 异步运行到主函数断点暂停、整行淡蓝背景只标当前停止行、`C-c C-s` step over 不进入被调函数并移动高亮、`C-c C-n` 继续立即清除高亮并在下一断点重现、结束后恢复原主函数缓冲区与光标、被调函数断点自动切换源文件并在结束后恢复、普通模式运行忽略断点且不高亮、无活动会话时快捷键提示、`C-c C-q` 取消调试并清除高亮、调试期间编辑/切换窗口被拒绝、输出报告只含聊天/数据/错误与最终计数且不写 `[暂停]` 日志）、调试内联执行摘要（`pauseAfterCommand` 断点/单行在命令执行完成后暂停、只显示当前暂停行摘要且上下各一行淡蓝空行、say/tellraw 与 data get 输出、storage 新增/数值变化/删除的深拷贝对比、错误摘要、function 调用摘要、整块连续淡蓝背景、单步后旧摘要和高亮完全消失不累计、当前暂停行左侧黄色小箭头（带断点显示 `▸●`、无断点只有 `▸`、下一步移动、继续或结束后隐藏、旧暂停行不显示箭头）、摘要显示时按虚拟行滚动保持当前暂停行可见、继续执行后摘要隐藏、结束后恢复原 topLine 且无高亮；DebugSession 测试覆盖后置暂停在嵌套断点下的栈式调用者/被调函数暂停顺序）、storage 树（从 NbtStorage 快照构建“存储”根节点、各 storage id、复合键、列表/数组元素层级，折叠/展开可见前序，空根与特殊字符键转义；UI 中初始 `▸ 存储` 根节点白色选中、Enter 展开为 `▾` 并显示子节点、再按折叠整棵子树、叶子节点可选中且 Enter 无效、`C-n`/`C-p` 与上下方向键移动选中且不改变暂停行、始终只有一行白色选中、焦点在输出窗口时不操作树、继续后整树隐藏；33 个节点的 storage 树自动滚动选中窗口、上滚后根节点移出视口、结束后恢复 topLine；12 种 NBT 类型徽标的文字与 RGB 配色、根与 storage id 的 `{}` 徽标、数组/列表/字符串/复合标签映射，`C-f`/`C-b`/左右方向键只跳过叶子在可展开节点间移动且不改变暂停行、没有可选节点时保持原选中、输出窗口焦点不拦截；普通节点中除复合标签和列表外的所有类型都显示当前值（字节/短整/整型/长整/单精度浮点/双精度浮点/字符串/字节数组/整型数组/长整型数组，例如 `"" class "io.github.bxwbb.text.Test"`、`I count 1`、`[I;1,2]` 格式的完整数组值）、复合标签和列表本行不重复整个容器值；当前暂停命令改变 storage 时，变化节点行默认自动展开祖先及自身，所有变化节点显示旧→新：修改已有值显示旧值→新值并两侧分别截短；新增标量/数组/复合标签显示 `(不存在) → 新值`，窄窗口下完整保留 `(不存在)` 占位并保留新值开头与省略号（例如 `new_class.class` 新增后父复合标签显示 `(不存在) → {class:…`、内部 `class` 字符串显示 `(不存在) → "io.git…`，两行都红并自动展开）、新增容器每个后代也产生新增变化并标红并显示自己的 `(不存在) → 新值`，删除时父节点显示旧→新；未选中红底白字与选中白底红字、下一步无存储变化时清除上一命令标红但仍保留展开状态；StorageChangeFormatter 单元测试覆盖修改/新增/嵌套/列表追加的深拷贝旧新值、删除键和列表项同时产生父节点变化、特殊字符键路径转义及新建 storage 子节点；新增 `new_class.class` 复合标签时父容器和内部 `class` 字符串节点都各自产生新增变化并携带自己的新值；UI 测试在窄窗口验证 `(不存在) → …` 截短、在宽窗口验证 `"" class (不存在) → "io.github.bxwbb.text.Test"` 完整显示），以及用 JLine `Display` + xterm 能力表驱动的真实按键字节流编辑、保存、断点、补全、Dired 和渲染测试。

## 更新日志

### 未发布

- 新增内置只读内部 wiki：开始菜单 `Internal wiki...` 或 `M-x wiki` 打开目录，提供 9 个中英文页面（快速开始、快捷键、编辑/选区/保存、窗口/目录/导航、运行/输出、调试、服务端/客户端/上下文、命令与数据速查、教程/wiki 本身）。页面用 `[wiki:页面]` 链接互相跳转，把光标移到链接行按 Enter 打开，`[wiki:index]` 返回目录；页面只读，标题加粗着色、链接青色下划线，内容跟随界面语言且不写入应用目录。
- 修复第 8 课“手动服务端”步骤启动服务端后不自动前进：该步现在同时接受“手动服务端进入 `RUNNING` 自动推进”和原有的“按 Enter 跳过”；服务端就绪由后台服务端 tick 驱动教程刷新，不需要再按一次键。
- 修复全屏重绘偶发残留上一帧零散字符：升级 JLine 3.30.4 → 4.7.1（包含 Windows 虚拟终端换行路径与全屏同步输出修复），并禁用 JLine 的插入/删除行滚动优化，避免高频刷新时终端中间帧留下残影。
- 移除操作步骤的整窗聚光高亮（文件窗口、输出窗口和教程面板），尤其第 7 课调试代码、Game context 树和 execute 执行树不再被黄色覆盖，恢复并保留原始语法高亮、选区、光标和树样式；只保留第 1 课界面导览的 4 个区域高亮，以及 mode line/echo area 说明步骤的高亮和连接线。
- 降低按键到画面刷新的延迟：终端主循环从每 100ms 检查输入改为每 16ms 检查，并在按键处理后立即重绘；悬停/诊断/服务器后台 tick 仍保持约 100ms。光标闯关的检查点判定仍在按键处理结束时立即执行，不再等下一轮定时刷新。
- “光标闯关”地图改为只读缓冲区（mode line 显示 `[RO]`，教程目录和 `C-x C-f` 手动打开都生效），防止误编辑破坏检查点；该课不再使用整窗聚光高亮，避免覆盖地图文字、光标和语法高亮。
- 新增第 2 课“光标闯关”：64 行闯关地图、13 个检查点，依次练习 `C-n`/`C-p`/`C-f`/`C-b`、`C-e`/`C-a`、`M-f`/`M-b`、`M-<`/`M->` 和 `C-v`/`M-v`；每一关都必须实际使用对应移动命令并让光标停在检查点上才会自动过关：方括号检查点要求停在标签最左边的 `[` 上（C-e 停行尾、C-a 停行首），每一步提示会写明精确目标；只按 `Enter` 或随便移动不会推进。第 1 课中只有一段说明的被动“光标移动”步骤已移除，改为直接练四个方向。课程总数变为 10，原第 2–9 课顺序顺延为第 3–10 课。新增完整通关回归测试。
- 交互式教程扩展为九节课，并把关键功能拆成可实际操作的步骤：第 1 课新增上/下/左/右 4 个移动练习；第 5 课的悬停预览改为等待真实预览出现后自动推进；第 6 课改为 13 步，依次设置断点、进入调试、展开 Game context/Storage/`rt_demo:demo`、触发 `execute` 预演执行树与 `i Into / s Over` 提示、按 `i` 步入函数、按 `C-c s` 步过、`C-c n` 继续、`C-c C-q` 退出，并让调试提示保留在 echo area；新增第 7 课服务端/客户端/游戏上下文（实际用 `M-x mts` 查看用法）、第 8 课编辑器工具（真实选区/复制/剪切/粘贴并保存等 12 步）、第 9 课命令与数据速查（4 步说明 + 实际运行 `data`/`scoreboard`/`execute store` 练习文件）。调试示例改为 `execute ... run function` 以展示执行树；新增或更新对应回归测试。
- 教程补充“焦点窗口的 mode line 会亮起，`C-x o` 切换窗口后亮起的位置会跟随焦点移动”的说明：第 1 课导览步骤和第 2 课拆窗后的交互步骤都会指出这一点，右侧界面说明也增加对应文字。
- 教程完成后自动关闭教程运行打开的 `*RedTrace Output*` 窗口；教程面板和步骤提示中的 mode line 徽标改为读取当前语言（中文 `-- 普通模式 --`、英文 `-- NORMAL --`），不再硬编码英文。
- 普通模式下 `C-c s` 现在保存当前文件（调试模式下仍保持 step over / 下一步），解决 cmd 和 Windows Terminal 中 `Ctrl+S` 被 XOFF 吞掉、无法按出 `C-x C-s` 的问题；`C-x C-s` / `C-x s` 继续可用。教程的保存步骤改为提示 `C-c s`，普通/调试前缀提示分别显示 `s Save` / `s Next`，未保存提示和 `C-s is undefined` 提示也优先引导到 `C-c s`。
- 新增交互式 RedTrace 教程：初始菜单增加 `Interactive tutorial...` 按钮，提供六节“一步一个动作”的示例课。开头两节是面向非 Emacs 用户的编辑器基础（移动/输入/保存、窗口、前缀键、`C-x C-f`、Dired、`M-x`），之后四节为命令运行、`execute` 条件、函数与宏、断点调试。选中课程后在右侧打开只读 `*Tutorial*` 步骤面板，始终显示当前一步和界面说明（文件窗口/mode line/echo area 的位置与含义），不参与 `C-x o` 窗口循环；当前步骤对应区域会以亮底深字显示聚光灯高亮，mode line 和 echo area 等单行区域还会从教程面板拉出实心方块连接线，并以红色圆点指向目标。第 1 课开头依次高亮文件窗口、教程面板、mode line、echo area 并按 Enter 推进，后续步骤自动高亮文件窗口/输出窗口。完成对应操作后自动推进，全部步骤完成才标记该课；示例文件只保留命令，不再把说明写在文件注释里。移动光标步骤不再把 Enter 插入新行误判为向下移动。教程文件按当前语言从内置资源生成到 `tutorial/<语言>/`，支持用户修改、完成进度（`tutorial/progress`）、`[done]` 标记、重置确认页，以及 `C-c C-t`/`C-c t`/`M-x tutorial` 返回课程目录。新增逐键操作自动推进、无关操作不推进、侧边面板可见性、区域聚光灯与连接线、运行示例与重置回归测试。
- 移除 `M-x run` 持续数据包运行功能（包括 `C-c a` 自动滚动和 `toggle-datapack-output-auto-scroll` 命令），并撤销为它引入的服务端命令完成标记、按 tick 同步缓存和 `tag remove` 异步镜像改动：调试与单次 `C-c C-r` 恢复为每条命令前按需向服务端同步，`tag remove` 恢复为执行完整命令后按 UUID 回读 `Tags`；保留自动启动服务端时的数据包资源复制。
- 函数识别改为始终整体严格校验：只要函数文件（主函数、被调函数或宏展开后的函数）中含有无法解析的命令行，包括 RedTrace 尚未支持的命令，该函数就不会被识别，也不会执行其中任何一行；错误会在 `*RedTrace Output*` 中报告。被调用函数出错只让调用行失败，入口标签中的无效目标函数会被报错并跳过，同一标签的其他函数和后续 tick 继续执行。`M-x run` 与调试运行均采用这一规则；旧的“跳过无法解析的行”设置已移除，旧 `RedTrace.ini` 中的 `skip_unparsable_lines` 会被忽略。新增调用函数、入口标签、调试运行以及持续运行跳过坏函数的回归测试。
- 为 `M-x run` 的数据包输出窗口增加自动滚动（默认开启）：每次刷新把视图移到最新输出；新增 `C-c a` 快捷键和 `M-x toggle-datapack-output-auto-scroll` 命令切换自动滚动，关闭后保留手动查看位置。新增输出滚动与快捷键回归测试。
- 调整 `scoreboard players enable <targets> <objective>`：当所有目标都已启用时，不再产生 `[错误]`，而是输出 `[警告] 没有发生变化：记分项 <objective> 的触发器已经启用` 并返回失败 0，不计入错误数，也不中止后续命令；对象不存在、非 `trigger` 记分项和参数错误仍保持命令错误。新增相应回归测试。同步修复非 dummy 计分板读取的服务端同步判断：只按 `dummy` 计分项筛选的选择器，以及 `execute ... run function`/`run tag` 中不读取计分项的内部命令，不再被保守回退为整表同步；`execute ... if score`/选择器实际读取非 dummy 记分项时仍按涉及的记分项精确同步。新增检测和计划回归测试。
- 修复 `execute store result|success entity <target> <path> <type> <scale>` 未实现导致的高亮错误：补齐该形式的解析与本地执行，按 scale 和目标类型写入实体 NBT，写入时保留实体已有的 `UUID` 和 `id`，目标实体在写入时必须仍存在；实体目标、路径 `data.frontier[-1].x` 中的 `data`/`frontier`/`x`、`int` 类型和 `scale` 现在分别正确着色，`run` 后的 `data get entity @s Pos[0]` 继续按自身规则着色。新增用户给出的 x/y/z 三条命令以及 `store success entity` 的解析、执行和高亮回归测试。`execute store ... block` 仍未支持。
- 实现 `tp`/`teleport` 命令的七种 Java 版语法：传送到实体、传送到坐标（不指定目标时使用执行者）、显式目标+坐标（保留目标旋转）、显式 rotation、facing 坐标和 facing entity（默认 `feet`，支持 `eyes`）。传送更新实体 NBT 的 `Pos`/`Rotation`（保留其余 NBT），成功 result 为实际传送实体数量。执行来源新增 yaw/pitch 追踪，`execute at` 会同步目标实体的旋转，供 `teleport <location>` 使用。`facing` 使用原版 atan2 公式与角度归一；内置常用实体眼部高度，未知实体按脚部处理。调试服务端镜像会为 `tp`/`teleport` 显式补回 `as`、`positioned`、`rotated` 与维度，保持本地/服务端上下文一致。新增词法/语法、解析诊断、命令执行、结果计数、错误、服务端镜像和高亮回归测试；`tp`/`teleport` 不再被诊断为未支持命令。
- 修复 `execute if/unless block` 中方块标签未识别为自定义标签链接的问题：静态 `#namespace:path` 方块标签现在使用亮青下划线链接样式，`C-c g` 打开 `data/<namespace>/tags/block/<path>.json`（兼容旧 `blocks` 目录），并支持悬停预览、Find file 历史和每文件光标恢复；普通方块 ID 仍保持青绿配色。含宏占位符的 `#$(name)`（如宏行中的 `#$(match)`）在展开前无法静态解析，保持宏配色且不生成链接。新增用户给出的 `$execute unless block ~ ~ ~ #vm:excluded_blocks if block ~ ~ ~ #$(match) ...` 高亮测试，以及方块标签跳转和悬停预览回归测试。
- 实现 `data remove (block <pos>|entity <target>|storage <storage-id>) <path>`：删除对应目标路径选中的所有标签，成功时结果为 `1`，路径不存在或没有选中任何标签时失败。`block` 缺少方块实体 NBT 时沿用调试服务端回读，删除后清除该方块的谓词缓存；`entity` 必须恰好选中一个实体，删除不会移除实体已有的 `UUID` 和实体类型 `id`；`storage` 保持原有行为。语法高亮现在与 `get`/`merge`/`modify` 一致地区分三种目标：`block` 坐标为数字色，`entity` 目标按选择器/实体目标配色，`storage` 资源位置及后续 NBT 路径分别着色。新增三类目标的删除、谓词缓存清理、身份字段保留、错误路径、解析诊断与高亮回归测试。
- 修复 `tellraw` 语法高亮：目标选择器（如 `@s`）现在使用选择器/实体目标配色，后面的文本组件按 JSON/SNBT 语法分别着色键、字符串值、数字和布尔值，不再把目标和整个组件都当作绿色字符串。新增用户给出的 `tellraw @s {"text":"VeinMiner enabled for you.","color":"green"}` 以及 `execute run tellraw ...` 的高亮回归测试。
- 支持 `function <name> with entity <target> [<path>]` 宏参数来源：从单个实体（如 `@s`）的 NBT 路径读取复合标签作为宏参数，省略路径时使用整个实体数据；路径必须恰好选中一个复合标签。修复所属函数调用的语法高亮：`with`、`entity`、实体目标和后续 NBT 路径分别着色，`data` 等路径键不再被误识别为 `data` 命令。补充实体 NBT 宏参数执行、非复合标签报错、解析诊断和高亮回归测试。
- 行号栏错误标识：当前缓冲区的解析错误、参数校验错误和运行期错误所在行，其行号使用红色背景、白色加粗文字，即使不是当前行也直接可见；当前行本身有错误时红色背景覆盖普通橙色当前行样式。新增未移动光标、相对行号红色背景以及当前错误行优先级回归测试。
- 补充宏与函数参数高亮：`function <id> with storage <id> [<path>]` 的 `with`/`storage`、资源位置和参数路径按语义着色；宏行开头的 `$` 与所有有效 `$(key)`（包括 `say`/`tellraw` 消息中的占位符）统一使用宏样式，渲染为淡黄背景、黑色文字的反色效果。宏行悬停：已调用宏函数（调试暂停或最近一次普通模拟/调试记录参数）的行首 `$` 停留约 650ms 后，在原位置显示去掉 `$` 并替换占位符后的实际命令行，未达到阈值或光标离开/按键时恢复，且不修改缓冲区；编辑器诊断跳过宏行、保留其他行的诊断。新增高亮、反色、函数参数、普通/调试悬停展开和宏参数记录回归测试。
- 修复 `execute store result|success storage` 的语法高亮：storage 资源位置、NBT 路径、数据类型和 scale 现在分别着色，路径键 `value` 不再被误当作 `data ... value` 关键字；`scoreboard players get`/`reset` 也改用与 `set`/`add`/`remove` 相同的目标和记分项着色。新增用户给出的 `execute store result storage vm:runtime owner.value int 1 run scoreboard players get @s vmr.owner` 高亮回归测试，并补充该命令的解析/执行测试。
- 实现 `scoreboard players enable <targets> <objective>`：仅允许已存在的 `trigger` 记分项，支持选择器、玩家名/UUID、`#` 虚拟持有者和 `*`，并接受非玩家实体；缺失分数先设为 0，已有分数保持不变，成功 result 为新启用的目标数量，全部目标都已启用时按原版规则报错。启用状态保存在记分板并随 `scoreboard.enabledTriggers` 持久化，上下文复制、`reset` 和删除记分项时同步处理；补充专属高亮、读取/同步检测、非玩家目标、缺失分数、错误分支和持久化回归测试。
- 移除服务端实体刷新时的 `say` 类型探测：启动快照、`-ue`、`-us` 和按需同步不再收集实体显示名、发送 `execute ... if entity ... run say <token>` 或维护按 UUID 缓存的已验证类型；保留 `data get entity` 返回的 NBT 中已有的 `id`，玩家仍通过 UUID 查询补全 `id:"minecraft:player"`，缺少 `id` 的其他实体保持原样。删除 `MinecraftEntityTypeProbe` 及其测试和测试替身中的 `say` 探测支持，并补充启动/刷新不调用 `say` 的回归断言。
- 缓存函数解析结果：`FunctionSimulator` 对非宏函数按函数 ID + 原文缓存 `ParsedFunction`，对宏函数按函数 ID + 原文 + 宏参数缓存展开后的解析结果（LRU 上限 512），函数内容变化时自动重新解析。`M-x run` 持续运行中同一个 tick 函数及其被调函数不再每个 tick 重复执行 ANTLR 解析；新增同函数复用、内容变化重新解析以及宏参数隔离/复用的回归测试。
- 优化服务端计分板按需同步：新增 `ScoreboardSyncPlan`，由 `FunctionSimulator` 从当前已解析命令提取实际读取的“持有者 + 记分项”组合。显式玩家名/UUID 或顶层 `@s` 只查询对应持有者的相关记分项，不再刷新全部实体；选择器/`*` 或 `execute` 分支内 `@s` 只回退到相关记分项的全部实体持有者；文本组件、外部谓词和数值 provider 等无法拆分的读取继续整表回退。服务端返回分数时只写回请求的记分项，并只清除请求项的旧记录。更新调试/普通服务端按需同步测试及 `M-x run` 定向查询回归测试。
- 改进客户端下载与真实服务端按需准备流程：`mts -j` 首次准备 Minecraft 客户端时，echo area 实时显示版本元数据解析、文件检查、下载百分比、已下载/总 MB、已完成/总文件数以及启动阶段；下载与启动完成后不再让进度覆盖最终结果。手动 `mts -s/-rs` 或调试启动遇到真实服务端未安装或未同意 EULA 时，不再只提示进入设置页，而是直接询问是否接受 EULA：同意后缺少 `server.jar` 时自动下载并在完成后自动继续原操作；已有服务端只补写 `eula.txt` 后继续；EULA 已同意时直接下载；拒绝 EULA、下载失败或 Java 不可用则取消操作并报告原因。新增进度回调/客户端进度 UI、EULA 确认/拒绝、自动下载续接、已有 EULA 直接下载和调试启动预检的回归测试。
- 新增普通模式持续数据包运行命令 `M-x run`：从当前已保存 `.mcfunction` 推断数据包根，启动时执行一次 `#minecraft:load`，随后约每 50ms（20 tick/秒）执行 `#minecraft:tick`、内部 `gameTicks` 加一刻并向可用服务端发送 `tick step 1`；`C-c C-q` 停止。`*RedTrace Output*` 报告持续刷新 `Status`、`Time`（`时:分:秒#刻`，20 tick = 1 秒并正常进位）、`Ticks`、`Commands`、`Failed`，输出时间戳同步使用推进后的时钟；保留最近 2000 行输出。沿用普通服务端所有权：自动服务端在停止后停止并清理，手动服务端复用并保持冻结；没有服务端或启动失败时回退本地运行且不发送 `tick step`。缺少 `#minecraft:load` / `#minecraft:tick` 标签时按空列表处理；运行期间拒绝编辑、其他模拟、调试、手动 `mts` 和上下文加载/保存。新增 `FunctionSimulator.runFunctionTag`、`MinecraftContext.advanceGameTicks`、入口标签解析以及本地持续 tick、时钟/时间戳、自动/手动服务端、停止清理和启动失败回退的回归测试。
- 补齐 `gamerule` 的编辑期严格诊断：复用运行时的 58 条规则表，按大小写敏感方式检查规则名、布尔值、32 位整数范围以及 `execute ... run gamerule`、`return run gamerule` 等嵌套形式。`gamerule keepInventory true` 现在会在运行前直接显示“参数错误”卡片、精确列号和 `是否想输入 "keep_inventory"？`；同一行的静态参数诊断不会再被泛化的运行期错误覆盖。新增未知规则、驼峰/大小写修正建议、错误值类型/范围、嵌套命令和运行前后卡片回归测试。
- 新增错误诊断悬浮卡片：在 `.mcfunction` 出错行按 `C-c !` 或停留 300ms 打开，显示带语法高亮的原始命令、解析错误的行号/列号与 `^` 脱字符、原因、拼写建议和补充说明；`Esc` 关闭且光标仍停留在该行时不自动重开。区分“解析错误 / 参数错误 / 暂不支持 / 执行错误”，支持未保存的解析错误、普通模拟和调试运行期错误；未知命令给出接近的实现命令建议（如 `exectue` → `execute`），已知原版但未实现的命令显示支持列表，运行期错误仅在能定位时显示列号。卡片按窗口宽度换行，优先于函数链接预览，不修改缓冲区或光标。新增诊断分类、拼写建议、缓存失效、交互、渲染与运行期卡片回归测试。
- 手动启动的 Minecraft 服务端现在在就绪时立即执行 `/tick freeze`；调试或普通模拟复用它后会保持冻结，调试结束、取消或普通模拟结束都不再解冻（移除 `tick query`/`tick unfreeze` 恢复步骤）。自动启动的临时服务端仍在调试/模拟结束时停止并清理。

### v1.3.0

- 将调试差异显示扩展到记分板和游戏规则：每条命令前后比较完整记分板与 58 条游戏规则，分数新增/修改/删除、objective 新增/删除、gamerule 修改都会生成结构化差异；调试树沿用红底白字/选中白底红字和 `旧值 → 新值`，已删除的分数和 objective 改为标记仍存在的父节点，暂停行摘要同步显示 `scoreboard ...` 与 `gamerule ...` 变化。新增 formatter 单元测试和记分板/游戏规则调试树 UI 测试。
- 完整实现 `scoreboard players operation <targets> <targetObjective> <operation> <source> <sourceObjective>`：支持全部 9 种运算（`=`、`+=`、`-=`、`*=`、`/=`、`%=`、`<`、`>`、`><`）、多目标与多来源（目标外层、来源内层逐个执行）、缺失目标/来源分数先建立为 0，以及 Java 版 `Math.floorDiv`/`Math.floorMod`、32 位溢出回绕和除数为 0 失败语义。成功时 result 为各目标最终分数之和；补充专属语法高亮、单目标算术/边界、缺失持有者创建、多目标多来源和返回值的回归测试，并用 26.3 服务端实测验证。
- 修复 RedTrace 启动的 Minecraft 客户端被调试/普通模拟误关闭的问题：客户端不再在模拟开始或结束时无条件关闭，只在服务端进程实际停止、玩家自行离开或退出 RedTrace 时关闭；复用手动服务端进行调试和普通模拟时，已连接的客户端保持打开。新增手动服务端客户端跨调试/普通模拟保留、服务端停止后关闭的回归测试。
- 实现 Java 版 26.3 `execute (if|unless) items block|entity <source> <slots> <item-predicate>`：支持实体装备（`weapon.*`、`armor.*`、`saddle` 等）、玩家快捷栏/背包/末影箱与方块容器（`container.*`、`contents`）槽位；物品谓词支持 `*`、物品 ID、`#数据包物品标签`、内置原版 26.3 物品标签、`count`、`custom_data~{...}`、其他组件的 NBT 相等/子集匹配，以及 `enchantments~[...]` / `stored_enchantments~[...]` 的原版附魔谓词列表格式。`if` 的 result 为全部匹配物品数量之和，`unless` 成功为 1；接入执行预演与语法高亮，并新增用户示例等价命令、多实体/多槽位、玩家背包、方块容器、标签与组件谓词回归测试。任意 SNBT 槽位源和自定义注册槽位源仍未实现。
- 重构 Minecraft 服务端启动与生命周期：新增 `mts -s`/`mts -rs` 手动启动，并在命令后支持 Java 原生 `-Xms`/`-Xmx` 内存参数；`-s` 保留运行生成数据，`-rs` 启动前清空运行数据并保留必要文件。服务端区分自动与手动所有权：调试或普通模拟在没有手动服务端时仍自动启动并在结束时停止、清理；已有手动服务端（运行中或启动中）时直接复用，不再启动第二个进程，结束模拟后恢复复用前的 tick 状态但不关闭或清理。非调试模式下手动服务端运行时 `mts -c`/`-u`/`-ue`/`-us`/`-j` 也可用；退出 RedTrace 会停止手动服务端但保留世界等数据。新增启动选项、内存参数、`-rs` 清理、单实例、复用、取消和退出回归测试，并用 26.3 服务端实际验证启动参数与 tick 查询/冻结/恢复反馈。
- 修复“正在刷新 Minecraft 服务端全部状态...”长时间停留在提示上的问题：计分板同步原先按“实体 × 计分项”逐条执行 `scoreboard players get`，每条都要等待一次 250ms 输出静默窗口（例如 70 个实体 × 69 个计分项约 4830 条）；现在改为每个实体一条 `scoreboard players list <UUID>` 并合并为一批命令一次发送，再解析每个持有者的全部分数。在线玩家的分数头是玩家名，按批量查询顺序映射回实体 UUID；已返回持有者缺少的计分项清除旧记录。`mts -u`/`mts -us` 与调试按需同步共用该批量路径。新增批量分数解析、多持有者清理和玩家名映射回归测试。
- 实现 Java 版 26.3 `kill [<targets>]`：省略目标时使用当前执行者；成功时从游戏上下文实体列表中移除所有匹配实体并返回实际移除的实体数，无匹配或无执行者时失败返回 0。目标支持选择器、玩家/实体名、引号和 UUID；移除后同步执行者与 `at` 实体下标，并按 UUID 重绑 `execute as` 多分支；调试服务端镜像在移除前生成。新增 `kill` 命令、实体移除、分支、高亮和计分板读取检测回归测试。
- 实现 `execute in <dimension>` 上下文子命令：按当前维度类型与目标维度类型的 `coordinate_scale` 比值缩放 x/z（y 不变），切换执行维度，支持省略 `minecraft:` 的维度 ID，并拒绝未知维度。维度定义新增 `coordinateScale`，从原版维度类型与数据包 `data/<namespace>/dimension_type/**.json` 解析（`overworld`/`overworld_caves`/`the_end` 为 1，`the_nether` 为 8）；同步接入真实执行、步进预判、调试 trace、`execute in` 高亮和服务端镜像命令。新增执行缩放、数据包维度类型、步进预判与高亮回归测试。
- 实现 Java 版 26.3 `effect` 命令：`effect give <targets> <effect> [<seconds>|infinite] [<amplifier>] [<hideParticles>]` 与 `effect clear [<targets> [<effect>]]`，支持目标选择器/名称/UUID、内置效果 ID 校验、实体类型免疫、仅对生物生效、持续时间与放大器边界以及 `MobEffectInstance.update` 的隐藏效果合并。按 26.3 实测返回：成功时 `execute store success` 为 1，result 为实际新增/更新或移除效果的实体数；没有任何目标发生变化时整条命令失败，result 与两种 store 均为 0。成功执行会更新实体 NBT 的 `active_effects`（`duration`、`show_icon`、可选 `amplifier`、`id`、仅 false 时出现的 `show_particles`、`hidden_effect`），调试服务端模式下再按受影响实体 UUID 执行 `data get entity` 并用服务端 NBT 刷新游戏上下文实体。补充命令、NBT、返回值、服务端回读与语法高亮回归测试。
- 按 26.3 服务端实测与状态效果列表校正 `effect` 的实体免疫：蜘蛛、洞穴蜘蛛、鹦鹉螺、僵尸鹦鹉螺免疫中毒，凋灵骷髅免疫凋零，焦骸（`parched`）免疫虚弱，凋灵与末影龙免疫全部效果；补充效果 ID 全量列表与这些免疫规则的回归测试。维基该页同时注明 `fatal_poison`、`freezing` 仅基岩版，26.3 Java 版不接受这两个 ID。
- 调试“游戏上下文 → 实体”树新增实体传送链接：选中顶层实体节点（标签显示 UUID）并按 `C-c g` 时，向调试服务端发送一条可点击传送的 tellraw，文本与 selector 使用实体 UUID，点击执行 `tp <x> <y> <z>`（使用实体 `Pos`）。悬停提示使用 `show_text`（26.3 客户端的 `show_entity` 悬停只在 F3+H 高级提示框开启时显示），显示以 UUID 为 selector 的名称、按 `id` 本地化的实体类型和规范 UUID。命令通过服务端 `send` 发送；仅选中节点、移动选中或从 `execute as` 调用者链接跳转都不会发送，必须让实体节点处于选中状态后按 `C-c g`。缺少 UUID、`id`、`Pos` 时不发送，服务端未运行时在 echo area 提示。新增命令生成与 UI 回归测试。
- 完整实现 `data modify` 的 `from`/`string`/`compute` 数据来源：`from` 与 `string` 支持 `block <pos>`、`entity <target>`、`storage <storage-id>` 目标（路径可选；缺失 storage 按空复合标签处理；`string` 对数字使用带类型后缀的 SNBT 文本、按下标切片并支持负值，越界失败），`compute` 支持 `default`/`block`/`entity` 与 `integer`/`float` 数值提供器。`set`/`merge` 结果改为只统计真正发生变化的目标（相同值和空合并按 26.3 失败 0），失败的 `data modify`（含来源实体未找到的警告）在 `execute store` 中写入 0。补充 `from`/`string`/`compute` 语法高亮与回归测试，调试摘要继续显示相关 storage 前后差异。
- 游戏上下文新增团队集合：`Team` 保存名称、显示名、颜色、`friendlyFire`、`seeFriendlyInvisibles`、名牌/死亡消息可见性、碰撞规则、前缀、后缀与有序成员持有者；成员键与记分板实体持有者一致（UUID，缺失时 `@e[下标]`），一个持有者只属于一个团队，加入新团队会从旧团队移除。`GameContext` / `MinecraftContext` 新增 `teams()` / `withTeams(...)`；上下文 JSON 版本升到 4 并保存 `teams`，version 1/2/3 文件仍可读取且团队为空；调试树在存在团队时显示“团队”分支。实现 Java 版 `team add` / `remove` / `empty` / `modify` / `join` / `leave` / `list` 命令及其 26.3 实测结果语义，目标选择器新增 `team=` / `team=!`（可重复并按 AND 匹配），并接入步进预判。新增团队命令、上下文往返、选择器、预判与调试树回归测试。
- 新增调试快捷键 `C-c C-f`：调试暂停时可在源窗口中释放光标，让方向键、`C-n`/`C-p`、`C-b`/`C-f` 和翻页键按普通方式移动文件光标并带动视口滚动，从而查看暂停行下方被内联游戏上下文/execute 树遮挡的代码；再次按 `C-c C-f` 回到暂停行并恢复内联摘要与调试树。开始步进/继续、新暂停和退出调试后自动重新锁定，调试期间仍禁止编辑文本。新增界面回归测试。
- 修复服务端计分板按需同步过宽导致的执行缓慢：现在只有命令实际读取非 dummy 计分项时才向服务端刷新全部实体和非 dummy 分数。只涉及 dummy 计分项的命令（例如 `execute if predicate luisb1202:random2 run scoreboard players add @s[tag=afijo_aplastante] q_aplastante 3`，且谓词不读取非 dummy 分数）不再被无关统计记分项触发大批同步查询。保留真正读取非 dummy 计分项、外部分数谓词和 `scores` 选择器的同步，并新增检测与同步回归测试。
- 将 `data get/merge/modify entity` 的实体未找到改为警告：目标选择器没有匹配、或名称/UUID 找不到时输出 `[警告] 没有找到实体：<target>` 并返回失败 0，不计入失败命令数、不触发错误暂停，后续命令继续执行；选择器匹配多个实体、名称不唯一和无效目标字符串仍保持命令错误。目标选择器本身的“没有找到匹配目标选择器的实体”警告行为保持不变。新增回归测试。
- 修复调试步进预判把随机或暂不可判定条件（例如 `execute if predicate luisb1202:random2.5 run data modify ...`）误判为会调用函数的问题：只有当命令语法中确实包含 `function`、`execute if/unless function` 或嵌套 `run` 链里的函数调用时，条件不确定才会触发“下一行会调用函数”的步进提示。`run data modify`、`run say` 等不含函数调用的命令不再误提示，按普通步进执行；真正包含 `run function` 的随机条件仍会询问。新增步进预判回归测试。
- 实现目标选择器 `scores={objective=range,...}` 参数：支持精确分数、`a..b`、`a..`、`..b` 和 `..` 32 位整数闭区间，按实体的计分板分数过滤所有使用目标选择器的命令与 `execute` 条件；同一记分项可重复并全部生效，没有分数或记分项不存在的实体不会匹配，`scores={}` 不做额外过滤；重复 `scores` 选项、反向/非法范围及基岩版 `!` 取反产生命令错误。已接入步进预判、命令调用链的计分板上下文，并为选择器 `scores` 添加专属高亮：键淡紫、记分项名粗体亮天蓝、范围桃色，花括号/逗号/等号保持普通文本。
- 完整实现 `execute if/unless score`：支持 `target/source` 为目标选择器、玩家名（含离线玩家名）、UUID、`#` 虚拟玩家名和 `*`，支持 `=`、`<`、`<=`、`>`、`>=` 比较以及 `matches <range>`（精确值、开放/闭合区间和完整范围）。没有分数的持有者与 `*` 使条件不成立；会匹配多个实体的选择器、缺失记分项、非法范围及最小值大于最大值产生命令错误。补充 `execute if/unless score` 专属语法高亮：`score`/运算符/`matches` 关键字、三段选择器目标、粗体亮天蓝的持有者与记分项、桃色范围，并覆盖步进预演和回归测试。
- 修复 `execute ... run` 之后的 `scoreboard` 专属高亮：`scoreboard players set/add/remove` 的目标选择器、记分项名和分数，以及 `scoreboard objectives add/remove` 的记分项、准则和显示名继续按对应颜色显示，不再只识别行首命令。新增用户给出的 `execute if predicate luisb1202:random2 run scoreboard players add @s[tag=afijo_aplastante] q_aplastante 3` 高亮回归测试，并覆盖 `run` 后的 `objectives add` / `remove`。
- 实现 `data modify block/entity`：`data modify block <pos> <path> ...` 读取并写回引用方块的方块实体 NBT（缺失时从调试服务端回读，修改后清除方块谓词缓存），`data modify entity <target> <path> ...` 支持选择器、UUID、离线玩家名与 `CustomName`/`name`，要求恰好一个实体且保留已有 `UUID` 和实体类型 `id`；两者复用 `storage` 的 `set/merge/append/prepend/insert/compute` 与数据源语义，结果返回修改的目标数量。修复 `data modify entity` 的 NBT 路径键（例如 `DeathLootTable`）未被高亮的问题，并补充 `data modify block/entity` 的坐标、目标与路径高亮。新增用户原命令高亮和方块/实体/存储修改回归测试。
- 实现 `data merge (block|entity|storage)` 三种目标：`data merge block <pos> <nbt>` 合并引用方块的方块实体 NBT（缺失时从调试服务端回读并缓存，合并后清除过期的方块谓词缓存），`data merge entity <target> <nbt>` 支持选择器/UUID/离线玩家名/CustomName 且必须恰好选中一个实体，并不改写已有 `UUID`/实体类型 `id`；`data merge storage` 保持原有递归合并。三类目标成功均返回 1。补充 `data merge block/entity` 的坐标、目标选择和 SNBT 语法高亮；`data merge storage` 的前后差异继续通过调试摘要展示（并加入回归测试）。新增方块/实体/存储合并、服务端回退缓存、错误输入和 storage 调试差异测试。
- 完善 `scoreboard players add`/`remove`：`add` 对没有分数的持有者按 0 起算并把结果限制在 32 位范围内；负数参数现在按 Java 版规则作为命令错误拒绝，不再被当作反向加减，且不会创建/修改分数。`add`/`remove` 也加入与 `set` 相同的目标、记分项和分数高亮。新增缺失分数、零值、正数增加、上限截断和负数拒绝回归测试。
- 支持 `execute if/unless predicate <namespace:path>` 读取数据包外部谓词：从 `data/<namespace>/predicate/<path>.json`（兼容旧 `predicates/`）加载并缓存，JSON 的 `condition` 与内联 `type` 字段都可用，嵌套子谓词递归识别；路径可包含点和数字段（如 `luisb1202:random2.5`），文件缺失或格式无效产生命令错误。外部谓词接入步进预演和 `ScoreboardReadDetector` 的计分板按需同步。谓词 ID 使用函数超链接样式并支持 `C-c g` 跳转和悬停预览，末尾数字路径段不再被误判为数字。新增外部谓词执行、预演、同步检测、高亮和超链接回归测试。
- 实现 `execute store result|success score <targets> <objective>` 的完整目标支持：`<targets>` 可以是目标选择器、玩家名/离线玩家名、UUID、`#` 虚拟玩家名或 `*`（所有已追踪持有者），选择器在 `store` 子命令所在执行上下文求值并可一次写入多个持有者；目标记分项必须已存在。修复 `execute as @s run execute store result score @s mobhpmax run data get entity @s Health` 这类嵌套 execute 因 `@s` 目标无法解析而失败的问题，并加入 `store result|success score` 专属高亮。新增选择器、UUID、`*`、带点记分项和嵌套 execute 回归测试。
- 实现 Java 版 `gamemode` 目标选择器参数：支持 `gamemode=survival|creative|adventure|spectator` 与反选，可重复写多个条件并全部同时满足；读取玩家 NBT 的 `playerGameType`（缺失按 survival），非玩家目标自动过滤。目标选择器高亮改为三段配色：`@e` 等变量青绿、参数键淡紫、参数值柔和绿，`type=#...` 类型标签仍保留亮青下划线链接；新增选择器匹配、命令执行集成、NBT 嵌套参数与渲染器回归测试。
- 修复 `say`/`tellraw`/`title`/`tag` 的消息模式词法规则在非命令位置被误触发的问题：SNBT 键名（例如物品栏数据 `{Slot:-106b,tag:{kalcifer:1}}` 中的 `tag`）不再被当作消息命令，`nbt=` 选择器参数和 `data modify ... value` 中的 SNBT 可以正常解析；行首以及 `execute ... run` / `return run` 之后的消息命令仍按原行为进入消息模式。新增 SNBT、`nbt=` 选择器和 data SNBT 回归测试。
- 为 `data get`、`data remove`、`data merge`、`data modify` 以及 `execute if/unless data storage` 条件补充专属 `.mcfunction` 语法高亮：`storage` 后的资源位置、NBT 路径键名、路径下标、`insert` 下标、`get` 的 `scale`、`data get block` 坐标、`data get entity` 的裸目标，以及 `value`/`merge`/`compute default`/`from storage`/`string storage` 参数均按语义着色；SNBT 中的 `get`、`value`、`set`、`data` 等键名不再被通用命令/关键字规则误染。新增 data 高亮回归测试。
- 按 Java 版 26.3 的 `/data` 输出表校正并补充测试：所有成功的 `data get` 成功次数和 `execute store success` 都为 `1`，数值/字符串长度/元素数量等特殊结果只用于 `execute store result`；失败的 `data get` 成功次数和两种 store 的结果均为 `0`。同时修复 `data remove` 成功时 `execute store result` 返回删除数量的旧行为，现在按表返回 `1`；新增 `data get` 成功/失败 store 测试，以及 `data merge`/`data remove`/`data modify append/prepend/insert/set/merge` 的 `execute store success`/`result` 对照测试。
- `data get` 现已支持 `block`、`entity` 和 `storage` 三种目标以及可选 `<path>` / `<scale>`：实体支持目标选择器、UUID、离线玩家名和自定义名称，方块目标读取游戏上下文中的引用方块并在缺失时从调试服务端回读缓存。返回值按 Java 版 26.3 实测语义处理：无路径返回 1；数值向下取整，字符串返回 UTF-16 长度，复合标签/列表/类型数组返回元素数量；有路径时必须恰好选中一个标签。`scale` 只接受数值标签，非数值（字符串、复合标签、列表、数组）会失败而不是忽略缩放；真实 26.3 探测确认提示为 `Can't get <path>; only numeric tags are allowed`。新增 storage 返回值、实体目标、方块目标、服务端回退、多选拒绝和非数值缩放失败测试。
- 调试的“游戏上下文 → 实体”树现在会标出当前执行者：根据调试会话的当前执行来源下标，在对应实体行的右侧显示 `执行者` 标记；标记不改变 UUID 标签、节点路径和跳转，`execute as` 分支切换时会随暂停点刷新，没有执行者时不显示。新增实体树标记、无执行者、UUID 路径保留和界面回归测试。
- 修复目标选择器中重复条件被后一个覆盖的问题：`tag`、`nbt`、`type` 现在保留全部条件并按 AND 匹配，例如 `@e[tag=hostile,tag=!spawn_afijo_setup,nbt=!{Invulnerable:1b}]` 不再只保留最后的 `tag`。`execute as` 预演显示的匹配实体数和函数调用分支数也随之正确；新增重复 `tag`/`nbt`/`type` 条件及预演分支计数的回归测试。
- 修复多分支函数调用步进时只显示分支提示、看不到 `execute` 执行树的问题：模拟器在每个分支调用前生成当前 `execute` 执行树快照，包含已完成分支的真实 `run` 节点和执行结果、当前分支的待执行命令与等待选择、以及后续 `as`/`at` 分支；调试界面在分支暂停时显示该树，并在切换到下一分支时刷新。新增调试会话期间树快照和界面显示回归断言。
- 原版实体类型标签现在随程序内置：从官方 Minecraft Java 版 26.3 客户端数据收录全部 49 个 `data/minecraft/tags/entity_type/*.json`，因此 `type=#minecraft:impact_projectiles`、`#minecraft:arrows` 等标签在离线模拟或未下载客户端的服务端调试中也能递归解析。数据包同 ID 标签默认与原版标签合并，`replace:true` 时整体替换；新增原版嵌套标签、数据包合并/替换语义和实体选择器匹配测试。
- 服务端实体快照现在会为缺少 `id` 的实体补全类型：从 `data get entity` 反馈前缀读取显示名并映射候选类型，再用 `execute as <UUID> if entity @s[type=<候选>] run say <唯一token>` 由服务端确认后写入 `id`。让动物、投射物等非玩家实体也能参与类型选择器和类型标签，掉落箭或其他同名显示不会被误判；带自定义名称的实体不参与推测，同名类型（例如两种 Wind Charge）逐个验证。验证结果在本次服务端会话内按 UUID 缓存，避免重复发送消息；新增服务端聊天收割、启动快照与 `-ue` 刷新、验证失败防护、同名候选和缓存回归测试，并在真实 26.3 服务端验证了猪、掉落箭和风弹。
- 修复悬停预览覆盖源行时把整行 ANSI 样式剥掉、导致弹窗外的左右片段失去语法高亮的问题：现在按显示列切分原始 ANSI 并保留真彩色、粗体、下划线等 token 样式，在弹窗前后重新隔离样式；新增被弹窗遮挡行的命令高亮和字符串高亮回归测试。
- 修复调试暂停行的蓝色背景覆盖全部语法高亮的问题：暂停行现在按 token 保留命令名、关键字、字符串、数字、注释、宏、选择器、目标、准则、游戏规则、标签、方块 ID/状态和实体 ID 高亮，并使用浅蓝背景上可读的深色配色；函数名仍保持深青色加粗下划线链接格式。新增暂停行命令/关键字/数字高亮回归断言。
- 调试步进现在会按 `execute ... run function` 的目标分支逐个询问步入或步进：多分支时在每个分支调用函数前暂停，并显示分支序号与 `@s` UUID 前缀；步入一个分支并返回后继续询问下一个分支，步进则完整执行当前分支的函数后继续询问下一个；选择继续或在分支询问时按 `C-g` 会结束剩余询问。单分支的原有整行询问与预演保持不变。新增调试会话、界面和预演分支计数的回归测试。
- `mts -j` 首次启动客户端时自动导入本机最接近的原版客户端配置：扫描官方启动器、Microsoft Store 和 BakaXL 配置的游戏目录，原版版本优先于模组版本，并按版本号与发布阶段选择最接近的版本；优先读取按版本隔离的 `options.txt`，其次使用安装根目录共享配置。导入保留画面、按键等原有设置，只将语言切到当前 RedTrace 界面语言并关闭首次引导标记；已有完整配置不会被覆盖。本机验证选中了原版 `26.3` 的隔离配置；新增配置发现、原版优先、共享/隔离选择、保留策略和语言/引导覆盖测试。
- `mts -j` 现在会自动管理其客户端生命周期：仅对本会话通过命令启动的客户端，在服务端日志确认该玩家加入后以原始玩家名发送 `op <player>`，并在玩家退出（`left the game` 或 `lost connection`）时关闭对应客户端；停止调试服务端、结束调试或退出 RedTrace 时关闭全部已启动客户端。修复 26.3 服务端日志带 `System chat:` 前缀时无法识别玩家加入、导致自动全量刷新不触发的问题，同时保留旧格式并继续排除聊天与 `[Server]` 文本。新增多客户端、OP 授权、离开自动关闭及 26.3 加入刷新测试。
- 新增 `mts -j "<player>"`（`minecraft_test_server -j "<player>"` 等价）：在调试服务端运行时，用该离线玩家名启动新的 Minecraft Java 版 26.3 客户端并通过 `--quickPlayMultiplayer` 自动加入当前服务器。将客户端下载到 JAR 同目录的 `minecraft-client/` 临时目录（可在设置中修改，配置键 `mc_client_dir`），启动前按当前 RedTrace 界面语言写入客户端 `options.txt`（并跳过首次启动引导页面），按 Mojang 官方元数据下载 26.3 客户端 jar、库和资源对象，支持服务器代理设置与 SHA-1 校验；客户端使用独立游戏目录、离线 UUID 和 Java 25，安装与启动在后台线程进行，结果与日志路径写入调试输出。玩家名限定 3–16 个字母、数字或下划线，并补充了客户端启动命令构造、离线 UUID/地址、命令分发和失败处理测试。真实 26.3 服务端验证了 `BXWBB` 自动加入。
- 修复 `execute positioned <pos>` 执行追踪和步进预演中坐标 token 被直接拼接的问题（例如 `8 5 7` 显示成 `857`）：现在按原命令文本截取坐标区间，保留坐标之间的空格。
- 实现 `execute positioned as <targets>`：按当前执行来源求值目标选择器，为每个目标实体以其 `Pos` 建立执行分支；不改变 `@s` 执行者或维度，所有目标位置按广度优先顺序先形成命令上下文再执行后续子命令/`run`，每个分支计入 `max_command_forks`。未匹配目标时产生警告并返回失败 0；步进预演会同步遍历每个目标分支。服务端镜像叶子命令使用解析后的绝对坐标 `positioned <x> <y> <z>`。`execute positioned <pos>` 与 `positioned as <targets>` 的高亮测试覆盖坐标、`positioned`/`as` 关键字和目标选择器。
- 实现 `/summon <entity> [<pos>] [<nbt>]` 与 `execute summon <entity>`：确定执行位置和实体类型后，通过 `execute positioned <pos> summon <entity> run data get entity @s` 在服务端生成实体并读取初始 NBT 与 UUID；没有 NBT 时直接把初始 NBT（补 `id`）存入游戏上下文，有 NBT 时用 `data merge entity <uuid> <原始 SNBT>` 应用修改，再用 `data get entity <uuid>` 回读最终 NBT 保存。原始 `summon` 不再重复发送；`execute summon` 会把后续 `@s` 执行者切换为新实体。没有同步服务端执行通道时使用本地最小实体 NBT 退化。若生成位置所在区块尚未加载，回读会返回 `No entity was found`，此时临时 `forceload add` 该区块、等待实体可回读后重新应用 NBT 并回读，最后 `forceload remove`；已由其他来源强制加载的区块不会取消加载。新增 `summon` / `execute summon` 语法高亮：命令名蓝、实体类型粉 `#F5C2E7`、可选坐标与 `execute positioned` 坐标桃色、NBT 按 SNBT 着色。
- `execute if/unless block` 的方块测试子命令新增语法高亮：坐标（`~` 相对坐标含偏移和数字坐标）为桃色，方块 ID / `#方块标签` 为青绿，方块状态属性名为粗体亮天蓝、值按 SNBT 着色，方块实体 NBT 按 SNBT 词法着色；`#方块标签` 不再被行内 `#` 规则误当作注释。
- 修复并清理全部 45 个历史失败测试：12 个测试类按当前行号栏与软换行、本地化、find-file 预填路径、终端集成、调试“游戏上下文”树（`$/__storage__` 路径与新增分支）和函数调用步进确认等行为更新断言；同时修复软换行行数计算重复扣除断点栏的问题，避免滚动定位与实际渲染不一致；终端集成测试直接使用同步 `DumbTerminal`，避免 CI 的 POSIX 异步输出泵在读取输出时截断末尾帧。`ciTest` 已移除全部排除项，与 `test` 一样运行完整的 63 个测试类、447 个测试。
- `execute if/unless block <pos> <block-predicate>` 已实现：按当前执行维度在引用方块中匹配方块 ID、`#方块标签`、可选方块状态 `[state=value,...]` 和方块实体 NBT 谓词；命令事件来源新增维度字段。绝对/相对坐标向下取整为方块坐标；未加载或类型/状态/NBT 信息不足时条件失败，`unless block` 也不会因此通过，同时把坐标记录为引用方块占位；已确定的谓词结果缓存到 `typeChecks`。服务端路径会通过 `/data get block` 读取未知的方块实体 NBT，并用临时记分项探测本地无法确定的方块谓词；精确方块 ID 探测成功时补全 `type`。支持用 `if/unless block` 作为结尾条件并返回 result=1/0；步进预演同步读取引用方块并显示执行维度、位置、谓词和匹配结果。局部坐标 `^` 暂未支持。
- 游戏上下文新增“引用方块”列表（`List<ReferencedBlock>`），只保存命令引用到的方块；`GameContext` 新增 `blocks` 字段、`withBlocks` / `block` 访问方法，`MinecraftContext` 同步支持读取、替换、按维度和坐标查找与去重写入。`ReferencedBlock` 保存 `dimension`、`x`/`y`/`z`、可选精确 `type`、`states` 方块状态表（`null`/省略表示未知，空表表示确认无状态）、`typeChecks` 谓词真假缓存、`hasBlockEntity` 三态与方块实体 `nbt`；没有精确类型或没有缓存的谓词保持未知，不误判为不匹配。上下文 JSON 升级为 `version: 3` 并新增 `blocks` 数组，仍兼容读取 `version: 1`/`2`；调试树“游戏上下文”新增 `引用方块` 分支，按坐标显示并展开 `dimension`、`x`/`y`/`z`、`type`、`states`、`typeChecks`、`hasBlockEntity`、`nbt` 等全部非空字段。
- `mts -us` 的计分板刷新改为同步全部计分项（包括 dummy 和原版统计准则），不再只刷新非 dummy 项；同时新增 `mts -u`（`update_all`）一次执行全部更新类别（当前为实体 + 全部计分项），并通过有序更新类别枚举让后续新增类别纳入同一全量更新流程。新增 `mts -u` 用法提示、全量刷新成功/失败消息及对应中英文文案。
- 检测到玩家加入时自动执行一次 `-u` 全量更新：服务端进程新增原始输出行监听接口 `MinecraftServerLifecycle.setOutputListener(...)`，`EmacsSession` 从 `joined the game` 日志识别玩家加入；模拟线程运行时通过 `ServerCommandMirror.syncAtCommandBoundary(...)` 在下一条命令前安全刷新，暂停时走后台刷新并在 UI 线程写回，普通聊天或 `[Server]` 同名文本不会被误判。
- 服务端镜像中的 `execute ... run` 叶子命令改为携带最终执行上下文发送：每个最终到达 `run` 的实体分支各发送一条 `execute as <执行者UUID> [at <坐标实体UUID>] [positioned <最终坐标>] run <叶子命令>`；`at` 保留坐标实体，`positioned` 保留最终绝对坐标。函数体内和 `if/unless function` 条件中的叶子命令同样继承所属 execute 上下文；普通顶层命令与非 execute 上下文中的函数命令仍原样发送。
- 调试步进预演（`C-c s` 前的 execute 预演树）现在使用当前游戏上下文的实体列表、当前执行来源和数据包实体类型标签求值 `as`/`at`/`positioned` 与 `if/unless entity`：`as` 节点列出匹配的调用者 UUID（超链接）并把该分支后续子命令嵌在调用者下；`as`/`at` 匹配 0 个实体时显示“分支执行中断：后续子命令不执行”，不再出现步入/步进提示或“条件已通过”。步进判断和预演共用同一套分支求值。
- `execute` 执行结果树中的 `as` 子命令改为按调用者分组：`as 子命令` 节点下按当前游戏上下文实体筛选结果列出所有调用者，每个调用者节点标题为实体 UUID，UUID 显示为下划线超链接；该分支后续的条件、store、嵌套子命令和 `run` 结果都嵌在调用者节点下。选中 UUID 行按 `C-c g` 会定位并选中“游戏上下文 → 实体”中的对应条目。`ExecuteTrace` 新增可选 `linkTarget` 字段，`DebugStorageTree.Row` 新增链接元数据。
- 普通模式 `C-c C-r` 在 Minecraft 服务端可用时改为异步启动服务端并走与调试相同的镜像路径：按调试流程冻结游戏、同步 gamerule、加载实体快照，使用 `ServerCommandMirror` 执行非 dummy 计分板按需同步、`tellraw` 先发送再输出格式化文本、`tag`/目标删除服务端优先等逻辑，完成后停止并清理服务端，输出仍使用普通 `RedTrace simulation run` 报告格式。服务端未安装、启动失败或后台模拟异常时回退本地同步模拟并在 echo area 说明原因；启动/运行期间拒绝再次运行、进入调试模式和文本编辑。调试模式无论是否单步、无论是否设置断点，都使用同一服务端镜像路径。
- `tellraw` 在调试服务端模式下改为先向服务端发送待执行的完整命令，再以 INFO 级时间戳输出本地模拟的格式化文本，保留原有的颜色、粗体、斜体等样式和服务端反馈不参与本地文本生成的规则；服务端发送失败时不输出模拟文本并报告同步错误。
- 非 dummy 计分项在调试服务端模式下改为按需同步：仅在命令需要读取计分板时、执行前刷新实体并补回玩家类型，再对上下文中每个实体 UUID 和每个非 dummy 计分项执行 `scoreboard players get <UUID> <objective>`；成功时写回分数，服务端明确未赋分、目标不存在、实体不存在或没有反馈时清除该实体旧记录，未知非空反馈保持原值，虚拟持有者保持不变。只有 dummy 计分项时不发出按需同步查询；新增 `mts -us` / `minecraft_test_server -us` 手动执行读取并在后台读取后统一写回（该手动刷新现已改为同步全部计分项，见“未发布”）。新增 `ScoreboardReadDetector.Rule` 注册接口和集中检测类，选择器、谓词、数值提供器、文本组件各自提供 `usesScoreboard` 标记；只有 `dummy` 计分项时 `-us` 不发请求。
- 修复调试暂停行的函数名高亮下划线向右延伸到行尾的问题：在函数名样式与普通暂停行样式切换时先重置终端属性，再重新设置暂停行背景和文字颜色。
- `scoreboard objectives remove <objective>` 在调试服务端模式下改为先发送完整命令，再删除本地计分项及其显示名和分数；本地目标不存在时不做任何修改并返回失败 0（不报错）。没有同步服务端通道时保留本地实现；该命令的 `<objective>` 新增与 `objectives add` 相同的语法高亮。
- 目标选择器没有匹配任何实体时改为警告：输出 `[警告]`，命令返回失败 0，不计入失败命令数，也不触发错误暂停；覆盖 `tellraw`、`title`、`scoreboard players`、`tag` 和 `execute as/at` 等共用路径。调试事件新增 `DebugEvent.Warning`，普通模拟报告与 CLI 也会显示警告。
- `gamerule` 后面的规则名新增语法高亮（含 `execute ... run gamerule` 内的规则名）；高亮只按参数位置着色，不校验规则是否存在。Minecraft 26.3 仍只接受 `keep_inventory` 这类蛇形规则名，`keepInventory` 会按未知规则报错。
- `tag <targets> remove <name>` 在调试服务端模式下改为服务端优先：先发送完整命令，再按本地目标选择器筛选出的 UUID 逐个执行 `data get entity <uuid> Tags`，用服务端结果替换实体的 `Tags`；`Found no elements matching Tags` 清空标签，`No entity was found` 从游戏上下文删除该实体，后续适配器沿用这一约定。`ServerCommandMirror` 新增可选的同步 `execute` 回调；普通模拟或没有同步服务端通道时保留原本地实现。`tag` 的 `add`/`remove` 标签名新增语法高亮。
- 游戏上下文新增维度列表：默认包含主世界、下界、末地三个原版维度；每次模拟/调试开始递归加载当前数据包 `data/<namespace>/dimension/**.json`，并与上下文已有维度按 ID 合并（数据包可覆盖同名维度）；维度定义保存为 `NbtCompound` 并通过上下文 JSON 的 `dimensions` 字段保存/恢复，调试树新增“维度”分支。
- 调试模式的 `M-x mts` / `M-x minecraft_test_server` 改为在同一个 `M-x` 输入中携带参数，不再二次打开提示：单独输入显示用法；`-c "..."` 经后台串行线程执行服务端命令（`\"` 转义双引号、`\\` 转义反斜杠）；`-ue`（update_entity）重新执行 `execute as @e run data get entity @s` 并刷新游戏上下文的实体列表，结果包括玩家；启动实体快照与 `-ue` 共用实体查询和玩家 UUID 补全查询。
- 修复从 Minecraft 服务端刷新实体后 `@a`/`@p`/`@r` 找不到玩家的问题：`/data get entity` 不返回 `id`，RedTrace 现在会在启动快照和 `-ue` 发现缺少 `id` 的实体时追加 `execute as @a run data get entity @s UUID`，仅按 UUID 给玩家补上 `id:"minecraft:player"`；`@e` 仍匹配所有实体，其他缺少 `id` 的实体不会被当作玩家。
- 调试启动的 Minecraft 服务端现在始终写入 `online-mode=false`（正版验证关闭）、`white-list=false` 和 `enforce-whitelist=false`（白名单关闭，保证服务端可以直接进入；已有对应值会被覆盖），并在日志出现 `Done ...! For help` 后自动执行 `tick freeze`（等价 `/tick freeze`），与随后同步的 gamerule 设置全部完成后把 mode line 状态灯变为绿色。
- 调试模式把本地模拟实际执行成功的最终命令按执行顺序逐条发送到服务端：包括 `say`/`tellraw`/`title`/`tag`/`data`/`scoreboard`/`gamerule` 等命令、函数体内命令、`execute ... run` 和 `return run` 中的内层命令，以及宏函数替换参数后的展开结果；`execute`、`function`、`return` 只作为本地调度容器，不会重复发送；`execute ... run` 的叶子命令会补回最终上下文，按 `execute as <执行者UUID> [at <坐标实体UUID>] [positioned <最终坐标>] run <叶子命令>` 发送，每个到达 `run` 的实体分支各一条，函数体和 `if/unless function` 条件中的命令沿用所属 execute 上下文。启动服务端时仍在 `tick freeze` 后按当前游戏上下文逐条发送全部 58 条 `gamerule <规则> <值>`，这些启动命令完成并进入 `RUNNING` 后，模拟命令才会按顺序写入；本地失败或条件不成立的命令不发送（`tellraw` 例外：它在本地模拟前先发送，发送成功后本地解析或模拟失败仍按命令错误处理）。新增 `MinecraftServerCommandConsole.send(String)` 串行发送接口、`MinecraftServerLifecycle.setReadyCommands(List<String>)` 与 `DebugSession.Builder.serverCommandMirror(...)`；镜像失败会作为命令错误上报。`execute` 在此前有镜像发送时会等待其反馈排空，避免输出串扰。
- 调试启动新增服务端实体快照：服务端就绪后执行 `execute as @e run data get entity @s`，把每个实体的 NBT 解析为 `NbtCompound` 并替换游戏上下文 `entities`；调试会话等待快照写入后才开始。调试树实体节点优先使用规范 UUID，缺少 UUID 时使用 `id` 类型名，再缺少时使用下标；新增 `MinecraftServerLifecycle.setReadyOutputListener(Consumer<MinecraftServerCommandOutput>)` 接收整批就绪命令输出。启动前会清理 `world`，因此快照只包含查询时服务端已加载的实体；服务端 `/data get entity` 输出不含 `id` 字段，玩家类型通过后续的 UUID 查询补全。
- 根据真实 Minecraft 26.3 服务端验证，移除已不在命令规则表中的 `max_minecart_speed`：`GameRules` 默认表、调试树和中英文文档中的 59 条规则同步更新为 58 条；当前 58 条规则均已验证可被 26.3 服务端接受。
- 新增 Minecraft 服务器控制台命令接口：`MinecraftServerProcess`（以及 `MinecraftServerLifecycle`）实现 `MinecraftServerCommandConsole`，可串行执行 `tick freeze` 等控制台命令并返回 `MinecraftServerCommandOutput`（`command`、`lines`、`timedOut`、`text()`、`hasOutput()`）；收集 `System chat:` 文本反馈，支持默认 5 秒或自定义超时，不包含结构化命令返回码。
- 新增 Emacs 设置“跳过无法解析的行”（`RedTrace.ini` 的 `skip_unparsable_lines`，默认关闭）：开启后普通模拟和调试会跳过语法无法解析的物理行，保留原始行号并继续执行其余行，便于逐步补齐命令支持；解析成功但执行时返回错误的命令仍按错误处理。README 补充架构前提：所有纯数据组件（`storage`、`scoreboard` 等）和纯客户端输出组件（`say`、`tellraw`、`title` 等）由 RedTrace 模拟，实体、方块等真实世界状态由真实 Minecraft 服务器模拟。
- 增强 Minecraft 服务器 Java 自动检测：除 `JAVA_HOME` / `PATH` 外，还扫描 `JDK_HOME` / `JRE_HOME`、Windows Java/Adoptium/Microsoft/Azul/BellSoft 等注册表项、Mojang 启动器 `runtime`、常见 JDK 厂商安装目录以及 `.jdks`、`.gradle/jdks`、SDKMAN、Scoop 等用户目录；优先读取 JDK 的 `release` 文件（缺失时执行 `java -version`）筛选 Java 25+，未找到时不缓存空结果。
- 修复 CI 暴露的测试环境依赖：CLI 帮助测试改用临时 `RedTrace.ini` 固定中文并隔离配置目录，报告窗口测试按内容定位聊天行，避免受系统默认语言和 Windows 临时路径换行影响。
- 完善 CI / Release 质量门禁：`build.yml` 运行 `ciTest` 回归套件，新增 Windows 回归 job，并按 ref 自动取消过时构建；`release.yml` 只复用同一提交的分支 push 成功构建、不再在发布 job 内兜底编译，发布前用 `.github/scripts/check_release.py` 校验 tag、`build.gradle.kts` / `BatchMain.VERSION`、中英文更新日志段落和两个 JAR 文件名；新增 Dependabot 每周检查 Gradle 与 GitHub Actions 依赖。
- GitHub Release 的更新摘要末尾恢复“完整更新日志 / Full Changelog”链接，指向相邻版本的 GitHub compare 页面（如 `v1.2.1...v1.2.2`）；发布脚本从更新日志版本顺序自动推断前一个版本，摘要正文仍不显示文件或提交列表。
- 调试模式启动调试时自动启动 Minecraft 26.3 服务器：需要已安装并校验的服务端、已同意的 EULA 和可用的 Java 25；mode line 最右端 `▣` 从黄色（启动中）变为绿色（运行），窄窗口中也始终保留该指示灯。调试正常结束、取消、重新运行、退出调试模式或退出程序时发送 `stop`（超时强制结束），进程退出后递归删除 `world`、`logs`、`libraries`、`versions` 等运行文件，保留 `server.jar`、`eula.txt`、`server.properties` 和 `server.jar.sha1` 校验标记；每次启动前把设置中的 `mc_server_ip` / `mc_server_port` 写入 `server.properties` 的 `server-ip` / `server-port`，强制 `online-mode=false`、`white-list=false` 和 `enforce-whitelist=false`，并保留其他属性、注释和顺序；服务器就绪后自动执行 `tick freeze`。服务器无法启动（前置条件不满足或进程创建失败）会阻止本次调试并显示原因。

### v1.2.2

- mode line 的 `-- NORMAL --` / `-- DEBUG --` / `-- DIRED --` 模式徽标接入翻译系统：文本由语言文件提供（中文显示 `-- 普通模式 --` / `-- 调试模式 --` / `-- 目录模式 --`），徽标配色改为按缓冲区类型与调试状态判断，不再依赖英文徽标字符串。
- 修复 Windows 传统控制台（conhost）打开设置页时最左一列错位/变黑：返回箭头的 `←` 等东亚宽度不确定字符在 conhost/中文字体中可能按 2 列显示，而 JLine 按 1 列计算，导致整行超出 1 列并触发终端自动换行；内置菜单的装饰统一改成 ASCII 安全字符（`< 返回`、`...`、`|`、`Up/Down`），并同步本地化文案。
- 启动菜单 `设置... → Minecraft 服务器...`：IP、端口、Java 25 路径（留空自动检测）、无认证 HTTP/SOCKS5 下载代理、EULA 明确同意/拒绝（写入 `minecraft-server/26.3/eula.txt`），以及后台下载并校验 Mojang 官方 Minecraft 26.3 服务端（校验大小和 SHA-1，失败清理临时文件）；配置保存到 `RedTrace.ini`，暂不启动或连接服务器。
- 实现底部 minibuffer 的 Emacs `M-x` 命令输入：输入命令名并回车执行，`Tab` 补全（唯一匹配、公共前缀、分页候选）、`C-p`/`C-n` 命令历史、空输入重复上次命令；接入文件、行/字符/单词移动、region/剪贴板、窗口、游戏上下文和 RedTrace 调试命令的命令注册表。
- 拆分 GitHub Actions 工作流避免重复构建：`build.yml` 只在分支 push、PR 和手动触发时构建并上传两个 artifact；tag 推送由 `release.yml` 发布，优先等待并下载该提交已成功的分支构建 artifact，只有没有可用构建时才在发布任务里兜底构建一次；Release 摘要与两个 JAR 资源保持不变。

### v1.2.1

- 首次启动且 `RedTrace.ini` 没有 `language=` 时自动读取系统语言：`zh*` 选择 `zh_cn`、`en*` 选择 `en_us`，其余语言回退 `zh_cn`，并把检测结果写入初始配置；一旦用户通过“设置”→“语言”保存过选择，之后启动以配置为优先，不再被系统语言覆盖。
- 启动菜单新增“设置...”→“语言”：语言页支持 `简体中文` / `English`（当前项标注、可返回），选择后立即重译并重建菜单，同时把 `language=` 写回 `RedTrace.ini` 且保留其他配置行；语言切换失败会提示保存失败。设置和语言页同样复用 `ChoiceMenu` 的字符按钮菜单。
- 新增可复用的字符按钮菜单 `ChoiceMenu`（一列居中、上下方向键/`C-p`/`C-n` 循环选择、当前项反显带 `>`、`Enter` 确认、选项过多自动滚动）；无文件启动页改为 `*RedTrace Menu*`，顶部在终端足够高时显示 `title.txt` 字符拼 RedTrace 标志（空间不足回退文字标题），按钮为打开文件... / 新建空白缓冲区 / 退出 RedTrace。之前的 `title.txt` 字符欢迎页组件保留但当前不再作为启动页。

### v1.2.0-alpha

- GitHub Release 正文改为从更新日志生成用户可读的“更新摘要”：按 tag 精确提取 `README.md` 的 `### vX.Y.Z` 段落作为中文摘要，并把 `README_EN.md` 的对应段落折叠为 English summary；关闭 `generate_release_notes`，不再只显示 `Full Changelog` 或文件/提交列表；若 tag 对应的日志段落缺失，release job 直接失败。
- 新增 Emacs `goto-line`：`M-g g`（也接受 `M-g M-g`）打开“跳转到行”minibuffer，输入 1 起始行号回车后移到行首并滚动可见；空输入用当前行作默认，非法/非正数保留原位并报错，越界夹到最后一行；`C-g`/`Esc` 取消，支持源文件与只读输出缓冲区。
- 修复记分板隐藏虚拟玩家名 `#name`（如 `#leafdecay_hook`）被 lexer 当非法字符的问题：新增 `HASH_HOLDER` token 并加入 `name`，支持 `scoreboard players` 全部现有子命令中的持有者以及 `execute if/unless score`、`execute store result/success score`；保持行首 `#` 注释优先。
- 修复 `M-w` 的文本只进入编辑器内部剪贴板、系统剪贴板没有更新的问题：系统剪贴板桥现在保留 AWT owner、对占用重试并回读确认，AWT 不可用时自动回退 Windows PowerShell `Set-Clipboard`（UTF-8）或 `pbcopy`/`wl-copy`/`xclip`/`xsel`；全部失败时命令明确提示仅进入内部剪贴板；`C-y` 的内部剪贴板为空时也会尝试系统剪贴板（含原生回读）。
- 修复旧版同目录 `language/*.json` 缺少新增键（如 `Mark set`）时回退英文的问题：启动/切换语言时把内置语言的新键合并进已有外部文件（保留已有同名自定义翻译，不覆盖用户文件），并按当前内置语言优先回退，因此旧配置下也会显示“已设置标记”等中文。
- GitHub Actions 的 `Build JAR` 工作流改为任意 `push` 触发构建（不再限定 `v*` 标签），构建后照常上传 CLI 全量 JAR 和 API JAR 两个 artifact；release job 仍只在 `v*` 标签推送时运行并上传 `release/*.jar` 到 GitHub Release，资源不变。
- 统一本地化键为英文源键：将调试摘要中 13 个中文键（如 `返回完成（无返回值）`、`条件不成立，未执行`）改为对应英文 key，更新全部代码调用点；中英文 JSON 键集合保持一致，并修正英文 `Save failed: %s` 中混入的中文。
- 新增 Emacs 风格标记/剪贴：`C-SPC` 设置 mark、`C-x h` 选中整个缓冲区、`M-w` 复制 region、`C-w` 剪切可编辑 region、`C-y` 粘贴多行文本；从只读输出窗口复制得到逻辑纯文本而非终端 ANSI 内容，并尽量同步系统剪贴板；激活 mark 时实际选区显示深灰蓝背景高亮（支持多行、软换行续行、只读输出，保留语法前景色），mode line 同时显示 `[MARK]`，`C-g` 取消。
- 完善记分板持有者语义：`set`/`add`/`remove`/`reset` 的复数 `<targets>` 支持多个选择器目标及 `*`（所有被追踪持有者）；单数 `<target>` 的 `get`/`operation` 只允许 1 个持有者且拒绝 `*`。
- `scoreboard players set <targets> <objective> <score>`：支持选择器匹配多个实体并逐个设分、带点 objective 名称与 32 位分数校验，并加入专属高亮（目标、objective、分数分色，目标名中的 `run` 不再误判）。
- 修复 `scoreboard objectives add vmr.run dummy` 中 `run` 被当作 execute 子命令高亮的问题：`scoreboard objectives add` 使用专属高亮，`<objective>` 亮天蓝、`<criteria>` 桃色、可选 `<displayName>` 按 JSON 着色。
- `scoreboard objectives add <objective> <criteria> [<displayName>]` 完整化：目标名支持 `-+._A-Za-z0-9`，校验简单/统计/队伍准则，解析并持久化可选文本组件显示名；非 dummy 准则与队伍准则行为暂不模拟。
- 新增 `/tag <targets> add|remove|list [<name>]` 命令：直接修改当前游戏上下文实体 NBT 的 `Tags` 列表，支持多目标、去重新增、每实体 1024 标签上限、移除空列表字段和标签列表输出，修改会反映到选择器、上下文保存和调试树。

### v1.1.2

- 选择器中的实体类型标签引用（`type=#namespace:path` / `type=!#namespace:path`）现在是亮青色下划线超链接：`C-c g` 打开 `data/<namespace>/tags/entity_type/<path>.json`，支持悬停预览、Find file 历史和每文件光标恢复。
- 语法高亮支持 `execute as/at/positioned/entity` 关键字与整个 `@e[...]` 目标选择器 token（青绿色，选择器内 `type=!#...`、`tag=!...`、`nbt=!{...}` 中的 `#` 不再被当作注释）；同时修复选择器内 `#` 会截断后续高亮的问题。
- 每个文件保存独立的光标与滚动位置：超链接来回跳转、Find file 打开和窗口缓冲区替换时记录离开文件的位置，再打开时恢复（行、字符偏移、topLine、leftColumn、goalColumn）；首次打开的新文件仍使用默认起点。
- Find file 路径历史不再出现连续重复项：规范化后相同的路径只保留一份，重复提交会移到最前；`C-p`/`C-n` 跳过与当前草稿或当前显示项相同的相邻历史条目。
- 函数超链接新增悬停代码预览：光标在可解析链接上停留约 650ms 后，在当前行下方用字符边框窗口显示目标 `mcfunction`/标签 JSON 的前几行；离开链接、按键、切换模式或空间不足时隐藏，不修改缓冲区和窗口布局。
- 悬停预览内容按目标类型进行语法高亮：函数文件使用命令/关键字/字符串/数字/宏/函数超链接配色，标签 JSON 使用键/字符串/数字/布尔/null 配色，并保持弹窗背景色。
- 函数超链接跳转快捷键从 `M-.` 改为 `C-c g`（`Ctrl-C` 后按小写 `g`），避免终端无法可靠读取 `Esc` 前缀；`M-.` 不再触发跳转。
- 数据包 `data/<namespace>/tags/...` 下的函数标签与实体类型标签 JSON 文件启用 JSON 语法高亮（键、字符串、数字、布尔/null、注释），布局、光标与滚动保持不变。
- 新增基于 `GameContext.entities` 的目标选择器：`@e/@a/@p/@r/@s` 以及 `distance`、`x/y/z`、`dx/dy/dz`、`type`、`nbt`、`limit`、`sort`；支持 `tag`/`tag=!` 匹配实体 `Tags`，以及 `type=#/!#entity_type` 递归读取实体类型标签；`team`、`scores` 等其余参数明确报“尚未实现”。
- `tellraw`、`title`、`scoreboard players` 改为解析目标选择器；实体记分板持有者使用 UUID（没有 UUID 时用 `@e[列表下标]`）。
- `execute` 改为两阶段广度优先处理：先为所有 `as/at` 分支求值条件、选择器并记录 `store`，再执行各上下文的 `run`，最后应用 `store`；增加回归测试确保某个分支的 `run` 不会影响另一分支的条件，且 `run` 对 `store` 目标的修改会被最终写入的结果覆盖。
- `execute` 新增 `as <选择器>`、`at <选择器>`、`positioned <x> <y> <z>` 与 `if/unless entity <选择器>`；顶层默认执行者为实体列表中的第一个玩家，`execute as/at` 每个目标分支计入 `max_command_forks`。

### v1.1.1

- `GameContext` 新增纯数据实体列表 `entities`（`List<NbtCompound>`，遵循 Minecraft 实体 NBT 格式）：支持深拷贝、`withEntities`、上下文 JSON `entities` SNBT 数组保存/加载，并在调试树“游戏上下文 → 实体”分支展示每个实体的字段层级；暂不实现任何实体行为或实体命令。
- 注释语法收紧：只有行首第一个字符为 `#` 才是注释，去掉前导空白后的 `#` 和行中 `#` 都不再算注释；高亮同步调整。
- 新增 `/gamerule <rule> [<value>]` 命令：支持查询/设置上下文中的 Bool/Int 游戏规则，严格校验未知规则、类型与 32 位整数范围，成功返回 1 并输出当前值反馈；修改后的规则值会立即影响后续命令、调试树和上下文保存。
- 函数超链接：可跳转的函数名/标签以亮青色下划线显示，光标处 `M-.`（Emacs 标准跳转定义键）按数据包根打开对应函数 `.mcfunction` 或标签 JSON；跳转来源与目标写入 Find file 历史，可用 `C-x C-f` 的 `C-p`/`C-n` 来回切换。
- `C-x C-f` 默认预填当前文件完整路径（scratch 为当前工作目录），并在 minibuffer 中支持 `C-p`/`C-n` 像 shell 一样翻阅本次会话的路径历史（最多 100 条，保留当前草稿）。
- `max_command_forks` 当前仅在函数标签多目标调用中计数：每个目标函数消耗一个命令上下文，超过规则值抛出 `SimulationLimitException`；`execute as/at` 等实体上下文分叉未实现，错误信息会注明范围。
- `max_command_sequence_length` 仅实现函数执行链方面：主函数与所有嵌套函数累计命令数达到该规则值时中止，默认值 65536、与 `SimulationOptions.maxCommands` 取较小值；错误信息强调函数范围，命令方块链未实现。其余 57 条规则仍未实现。
- 调试树顶层改为“游戏上下文”，其下固定显示“存储”“计分板”“游戏规则”三个分支；规则分支列出 58 条规则名与当前值，存储变化高亮路径迁移到“游戏上下文 → 存储”。
- `GameContext` 增加 Minecraft Java 版 26.3 的 58 条游戏规则默认表与当前值（`gameRules`），支持分类/类型/默认值查询及上下文 JSON 持久化；后续仅 `max_command_sequence_length` 接入函数执行链限制，其余规则仍为未实现数据表并在源码中逐条标注。
- 新增 `GameContext` 记录类：合并 storage、计分板和模拟时间状态；支持 JSON 上下文文件保存/读取，普通与调试模拟共用编辑器当前上下文，暂停调试时可保存中间状态；新增 `C-c C-l` 加载、`C-c C-w` 保存及 minibuffer 路径补全。

### v1.1.0

- 编辑器界面国际化：新增 `RedTrace.ini`（默认 `language=zh_cn`）与 jar 同目录 `language/` 加载机制，内置并自动释放 `zh_cn.json` / `en_us.json`；主控制台帮助、模式行、按键提示和常见界面消息支持中英文，新增语言只需添加 JSON 文件并修改 ini。
- 输出时间戳改为按日志级别着色：信息蓝色背景、警告黄色背景、错误红色背景；聊天/标题事件/数据/跟踪为信息，`[中止]`/取消为警告，`[错误]`/诊断/执行失败为错误。

### v1.0.2

- 扩展 `tellraw` / 文本组件支持：`text`、`translate`/`translatable`（`with`、`fallback`）、`score`、`selector`、`keybind`、`nbt`（storage、`interpret`、`separator`）、`storage` 组件以及 `extra`/`children` 递归子组件。组件 `color`（具名色/`#RRGGBB`）与 `bold`/`italic`/`underlined`/`strikethrough`/`obfuscated` 样式会继承并实际以 ANSI 显示；聊天输出直接显示内容，不再加 `[聊天]` 前缀。
- 调整 `say` 输出为 Java 版默认发送者格式 `[Unknow] 消息`（无执行者模型时固定使用 `Unknow`），消息支持 Java 版 `§` 格式码但不解析 JSON 文本组件。
- 新增 Java 版 `title` 命令：`title`、`subtitle`、`actionbar`、`times`、`clear`、`reset`，支持文本组件样式与 `§` 格式码；使用深紫背景、黄色粗体 `[事件]` 标记的独立事件行输出标题类型、目标、淡入/停留/淡出/持续时间等参数。
- 为所有模拟输出记录增加可注入时钟的日志式时间戳 `[0:0:0#0] `：按级别使用蓝色背景（信息）、黄色背景（警告）、红色背景（错误），默认固定 tick 0，通过 `SimulationClock` / `MinecraftContext.clock(...)` 预留未来按刻延迟的输出接口。
- 支持 Minecraft Java 版 `§` 格式化代码（颜色、RGB、粗体、斜体、下划线、删除线、混淆和重置），遵循 Java 版“颜色码清除此前格式”的语义（需写成 `§c§l` 才能得到红色粗体），聊天输出在批量 CLI 与编辑器右侧输出窗口显示为 ANSI 样式；不把基岩版独有代码当作格式码。
- 中英文 README 顶部醒目标注模拟目标为 Minecraft Java 版 26.3。
## 参与改进

RedTrace 仍在持续完善，很多命令边界和调试交互都是在实际使用中一点点补齐的。使用过程中如果遇到异常、发现模拟结果与预期不符，或对编辑器体验有新的想法，欢迎通过 Issue 一起讨论；如果你愿意直接动手改进，也欢迎提交 PR。

为了让问题更容易定位，反馈时建议附上一段可复现的 `.mcfunction`、必要的 storage 初始值、实际输出以及你期望的结果；涉及界面、快捷键或调试流程的改动，说明操作步骤和使用场景会很有帮助。无论是修正一个小的行为偏差，还是补充新的命令支持，每一份反馈和贡献都很有价值。

## 与原版的差别和限制

RedTrace 的目标是**可预测地验证函数文件的数据逻辑**，因此只实现上面的子集：

- 只有 `storage` 数据源；没有世界、方块、实体、玩家、坐标、选择器、`block` / `entity` NBT、标签、`bossbar`、`schedule`、`tick` / `load` 函数等游戏机制。`random` 支持 `value`/`roll`、完整 int_range 形式、可选命名随机序列与 `reset *|<sequence>` 的 seed/两个布尔参数，但使用固定世界种子的模拟伪随机，不保证和原版随机值逐位一致；`return` 支持整数/`fail`/`run` 返回值；实体条件和其他游戏机制不支持。记分板提供纯内存子集：objectives add/remove/list、players set/add/remove/get/reset/operation/enable（=、+=、-=、*=、/=、%=、><、<、>）、execute if/unless score 比较与 matches 范围、execute store result/success score；支持选择器、字面分数持有者、实体 UUID 和 `*`，不支持团队、display/编号格式或作为 NBT/data 读取。
- 函数命令会读取 `tags/function` 的 JSON（`#namespace:path`）并支持嵌套/`required:false`；`execute if/unless predicate <namespace:path>` 会读取数据包谓词 JSON（`data/<namespace>/predicate/<path>.json`，兼容旧版 `predicates/`，支持 `condition`/`type` 字段及嵌套谓词）；loot table、advancement 等 JSON 资源仍不读取。内联谓词是 RedTrace 的 SNBT 扩展。`function ... with entity` 已支持从实体 NBT 路径读取宏参数；`function ... with block` 依赖方块实体数据，暂不支持；函数标签也没有实现 `#tick`/`#load` 自动调度。
- `say` 只是原样输出文本，不解析 JSON 文本组件、选择器或 `@` 替换；`tellraw` 仅模拟纯文本组件子集（`text`/`translate`/`extra`），不处理颜色、点击/悬停事件和真实接收者。
- `compute`、内联 `predicate` 以及 `data modify ... insert` 的 `index` 处理属于 RedTrace 自己明确规定的语义；版本更新后请以本 README 和测试为准，不要直接假设与原版完全一致。
- 函数文件在每次调用时解析（宏函数会先展开再解析）；没有 Java 热重载、并发调度或持久化。一次普通命令失败后不会回滚已经完成的数据修改，这与逐个执行命令的直觉一致。
- 函数始终整体严格解析：主函数中出现无法解析的命令行会报语法错误并中止本次运行；被调函数或宏展开后的函数中出现无法解析的命令行时，整个函数都不会被识别和执行，调用行报错而调用者继续执行。入口标签中的无效目标函数会被报错并跳过。解析成功但执行阶段返回错误的命令仍按普通错误处理。
- 这是解释器而不是 Minecraft 服务端；即使命令文本碰巧与某个版本的原版一致，也不代表所有原版边界行为都相同。

## 关于 AI 辅助

本项目在代码编写、问题排查、测试补充和文档整理过程中使用了 AI 辅助工具。相关产出均经过维护者审阅、验证和整理后纳入项目；功能设计、最终代码和发布内容由维护者负责。

## 许可证

本项目采用 [MIT License](LICENSE)，版权所有 (c) 2026 BXWBB。你可以自由使用、修改、分发本项目，包括用于商业用途，但需要保留原始版权声明和许可证声明。
