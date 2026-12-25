package io.github.bxwbb.cli;

import io.github.bxwbb.editor.EditorBuffer;
import io.github.bxwbb.editor.EmacsSession;
import io.github.bxwbb.editor.EmacsTerminal;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * RedTrace 的主控制台入口：单终端、Emacs 风格多窗口文本编辑器（Dired 目录列表保持只读）。
 *
 * <p>原批处理命令行执行器保留在 {@link BatchMain}，可通过 {@code java -cp ... io.github.bxwbb.cli.BatchMain}
 * 或 Gradle 的 {@code runBatch} 任务使用。</p>
 */
public final class ConsoleMain {

    public static final String VERSION = BatchMain.VERSION;

    private ConsoleMain() {
    }

    public static void main(String[] args) {
        forceUtf8WhenNoConsole();
        int exitCode = run(args, System.out, System.err);
        if (exitCode != 0) {
            System.exit(exitCode);
        }
    }

    private static void forceUtf8WhenNoConsole() {
        if (System.console() != null) {
            return;
        }
        System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8));
    }

    /** 不直接调用 System.exit 的入口，便于测试帮助、版本和参数错误。 */
    public static int run(String[] args, PrintStream out, PrintStream err) {
        String file = null;
        boolean help = false;
        boolean version = false;
        boolean positionalOnly = false;
        try {
            for (String argument : args) {
                if (!positionalOnly && argument.equals("--")) {
                    positionalOnly = true;
                } else if (!positionalOnly && (argument.equals("-h") || argument.equals("--help"))) {
                    help = true;
                } else if (!positionalOnly && (argument.equals("-V") || argument.equals("--version"))) {
                    version = true;
                } else if (!positionalOnly && argument.startsWith("-") && !argument.equals("-")) {
                    throw new IllegalArgumentException("未知选项 " + argument);
                } else if (file == null) {
                    file = argument;
                } else {
                    throw new IllegalArgumentException("只能打开一个文件，多余参数：" + argument);
                }
            }
        } catch (IllegalArgumentException exception) {
            err.println("参数错误：" + exception.getMessage());
            err.println();
            printUsage(err);
            return 2;
        }

        if (help) {
            printUsage(out);
            return 0;
        }
        if (version) {
            out.println("RedTrace Emacs-like editor " + VERSION);
            return 0;
        }

        EmacsSession session = EmacsSession.persistent(EditorBuffer.scratch());
        if (file != null) {
            // 打开失败时保留 *scratch*，错误信息显示在 echo area。
            session.openFile(file);
        }

        Terminal terminal;
        Logger logger = Logger.getLogger("org.jline.utils.Log");
        Level previousLevel = logger.getLevel();
        try {
            // 非交互终端下 JLine 会退回 dumb terminal；不让它把内部警告写到用户控制台。
            logger.setLevel(Level.OFF);
            terminal = TerminalBuilder.builder()
                    .system(true)
                    .providers("jni,jna,jansi,exec")
                    .dumb(true)
                    // 三个阶段都固定 UTF-8，避免 Windows 默认代码页把 ● 等非 ASCII 字符替换成 U+FFFD。
                    .encoding(StandardCharsets.UTF_8)
                    .stdinEncoding(StandardCharsets.UTF_8)
                    .stdoutEncoding(StandardCharsets.UTF_8)
                    .stderrEncoding(StandardCharsets.UTF_8)
                    .build();
        } catch (IOException exception) {
            err.println("无法初始化终端：" + exception.getMessage());
            return 2;
        } finally {
            logger.setLevel(previousLevel);
        }

        try {
            if (Terminal.TYPE_DUMB.equals(terminal.getType()) || terminal.getHeight() < 3) {
                err.println("RedTrace Emacs 模式需要在交互式终端中运行（当前不是 TTY）。");
                err.println("批处理执行器：java -cp <本 jar> io.github.bxwbb.cli.BatchMain --help");
                return 2;
            }
            try {
                return EmacsTerminal.run(session, terminal);
            } catch (IOException exception) {
                err.println("终端错误：" + exception.getMessage());
                return 1;
            }
        } finally {
            try {
                terminal.close();
            } catch (IOException ignored) {
                // 终端已经退出，关闭失败不再覆盖用户的退出状态。
            }
        }
    }

    private static void printUsage(PrintStream stream) {
        stream.println("""
                RedTrace Emacs 风格多窗口编辑器

                用法:
                  redtrace-emacs [选项] [文件]

                不指定文件时打开 *scratch* 空缓冲区。也可以启动后用 C-x C-f 打开文件。

                按键:
                  C-x C-f          打开文件或目录（Find file；TAB 补全路径名）
                  C-x C-s          保存当前文件（C-s 本身不是保存）
                  C-x s            保存别名（第二键是不带 Ctrl 的小写 s）
                  C-x C-w          另存为（Write file）
                  C-x C-c          退出；有未保存修改时询问 yes/no
                  C-x space        在 .mcfunction 文件中设置 / 清除当前行断点
                  C-x 2            在下方拆分当前窗口
                  C-x 3            在右侧拆分当前窗口
                  C-x o            切换到下一个窗口
                  C-x 0            删除选中窗口
                  C-x 1            只保留选中窗口
                  C-x ^ / C-x -    增高 / 变矮选中窗口一行
                  C-x } / C-x {    加宽 / 变窄选中窗口一列
                  C-x +            均匀平衡所有窗口
                  C-c C-r          普通模式：同步模拟运行；调试模式：异步带断点运行，结果在右侧窗口
                  C-c s            调试暂停时下一步（第二键不带 Ctrl；step over，整体执行被调函数但不进入其内部）
                  C-c i            调试暂停时步入（第二键不带 Ctrl 的小写 i；step into 函数调用）
                  C-c C-n / C-c n  调试暂停时继续执行到下一断点或结束
                  C-c C-d          进入调试模式（mode line 左端显示绿色 -- DEBUG --）
                  C-c C-q          退出调试模式、取消活动调试会话并清除高亮
                  可打印字符        在普通文本缓冲区输入；Enter 换行
                  Backspace/Del/C-d 删除前/后一个字符（可跨行）
                  C-f / C-b        向前 / 向后移动一个字符
                  C-n / C-p        向下一行 / 上一行
                  C-a / C-e        行首 / 行尾
                  M-f / M-b        向前 / 向后移动一个单词
                  M-< / M->        缓冲区开头 / 结尾
                  C-v / M-v        向下 / 向上翻一页
                  C-l              当前行居中（recenter）
                  C-g              取消 C-x 前缀，或退出 minibuffer 输入
                  方向键、Home / End、PageUp / PageDown 也可移动光标
                  Enter            文本缓冲区中换行；目录列表中打开/进入或通过 .. 返回上级
                  ^                在目录列表中返回上级目录（Shift+6）

                说明:
                  打开目录会显示简易 Dired 资源管理器。
                  C-x 2/3 的新窗口初始显示同一缓冲区并被选中；不同窗口可以各自打开不同文件。
                  每个窗口有独立的光标、滚动位置和自己的 mode line；整个终端最底行是全局 echo area。
                  窗口之间用制表符线框分隔：上下是 ─，左右是 │，交接处自动使用 ┬ ┴ ├ ┤ ┼。
                  选中窗口的 mode line 其余部分反显白底，未选中窗口为暗灰色。
                  窗口调整到最小尺寸后会拒绝继续缩小；删除唯一显示未保存缓冲区的窗口会被拒绝。
                  暂无缓冲区列表/切换命令。
                  打开 .mcfunction 文件时会对注释、命令、关键字、字符串、数字和 $(宏) 着色；
                  function 后面的完整函数名（含 execute ... run function 里的）用亮青色高亮，
                  淡蓝暂停行上的函数名用同背景的深青色加粗高亮。
                  断点只允许在 .mcfunction 文件中设置，以左侧红色圆点标记；切换文件后仍保留。
                  调试模式下 C-c C-r 使用 C-x space 的断点异步运行；普通断点行执行完成后才在该行暂停，
                  含 function 的调用行命中断点时先停在执行前，可按 C-c i 步入或 C-c s 整体执行。
                  当前暂停行显示淡蓝色整行背景与黄色小箭头 ▸，断点圆点仍保留在箭头右侧。
                  仅当前暂停行下方显示内联淡蓝摘要，上下各留一行淡蓝空行，内容是该指令的输出、
                  错误和 storage 变化；摘要不累计历史，只随当前暂停行显示。
                  摘要后再空一行，显示可交互的存储树：根节点 ▸ {} 存储 初始折叠，Enter 展开变 ▾；
                  未选中节点淡蓝背景，选中节点整行白色；叶子节点也可选中但没有箭头。
                  名称前有类型徽标：B 橙底白字、S 洋红底白字、I 深紫底白字、L 蓝底白字、
                  F 土黄底白字、D 黄绿底白字；[B]/[I]/[L] 使用数组对应类型的底色和白字；
                  [] 橙底白字、"" 灰底白字、{} 灰底橙字（根节点和 storage id 也用 {}）。
                  C-n / C-p 或上下方向键移动树的选中节点，Enter 展开/折叠有子节点的节点；
                  左右方向键或 C-b / C-f 只在可见且有子节点的节点之间移动选中（跳过叶子）；
                  树显示 storage id -> 子标签 -> 子标签...；除复合标签和列表外，每个节点在名称后
                  显示当前值（如 "" class "io.github.bxwbb.text.Test"、I n 3、[I;1,2]）；
                  复合标签和列表本行不重复整个值。太长时随选中节点滚动。
                  树中移动不改变暂停代码行和编辑器光标；焦点在输出窗口时方向键不操作树。
                  当前暂停命令改变了 storage 时，变化节点标红并显示旧值 → 新值（新增为
                  (不存在) → 新值）；未选中红底白字，选中仍是白底但文字改红；
                  新增非空复合标签/列表/数组时，内部每个后代也各自标红并显示自己的 (不存在) → 新值；
                  删除时仍存在的父复合标签/父列表显示父容器旧值 → 新值。
                  变化路径默认展开到该节点，变化容器本身也展开；标红和值只属于当前命令，下次暂停清除。
                  C-c s 执行下一行并在完成后暂停（step over：完整执行被调函数但不进入其内部调试）；C-c i 步入：
                  下一行是 function（含 execute ... run function）时进入被调函数并打开其文件，停在其
                  第一行执行完成后；进入函数后若下一条目标命令仍是函数调用，会先停在该嵌套调用行
                  执行前，再次 C-c i 可继续步入更深一层；C-c s 会整体执行该调用并在调用行完成后暂停。
                  C-c C-n 继续到下一断点完成后或结束。开始下一步/步入/继续或结束后，
                  高亮、箭头、摘要和树全部立即消失。
                  Windows Terminal 会在终端层吞掉 Ctrl-S；下一步的正式快捷键是 C-c s（不带 Ctrl）。
                  调试会话活动期间会拒绝编辑、打开/替换窗口和另存为；结束后恢复主函数缓冲区与原光标。
                  调试支持 C-c i 步入与 C-c s 整体执行函数但不逐行调试；不支持 step out、变量查看、条件断点或命令缓冲区。
                  return <32位整数> 成功返回该值；return fail 失败返回 0 且不产生错误；
                  return run <命令> 传播内层 success/result（Void 内层按失败 0），并立即结束当前函数；
                  外层 execute store 可以捕获 return 自身输出。普通函数没有 return 时是 Void：
                  execute store 不写入，execute if/unless function 仅当有返回结果且非 0 时为真。
                  return run function ... 也可以被 C-c i 步入。
                  random value|roll <range> [<sequence>] 抽取均匀随机整数；范围至少要有 2 个可能值，
                  否则执行失败返回 0；支持 a..b、..b、a..、..、完整 32 位范围与单个整数。
                  random reset *|<sequence> [<seed> [<includeWorldSeed> [<includeSequenceId>]]]
                  重置随机序列并返回重置数量；随机源用固定种子的模拟实现，不保证逐值与原版一致。
                  execute 支持 if/unless data storage、predicate、function 与 store result/success storage
                  任意顺序组合，可 run <command> 或直接以条件结尾（输出匹配数量或 1）。
                  中途条件不成立会中断且不写入已记录的 store；结尾条件失败时 store 写入 0。
                  依赖世界/实体/记分板的修饰和条件（as/at/positioned/score 等）暂不支持。
                  function 支持直接 SNBT 复合标签参数、with storage <id> [<path>] 和 #函数标签；
                  标签按顺序执行、去重、展开嵌套标签并支持 required:false。直接调用多个函数的
                  result 为非 Void 返回值之和；return run function #tag 在首个非 Void 结果处停止。
                  宏函数由行首 $ 的宏行定义，参数写成 $(key)：字符串去引号、数字去类型后缀、
                  浮点用普通十进制且最多 15 位小数、容器使用 SNBT；非宏函数忽略传入参数。
                  普通文本文件和 *scratch* 可编辑；目录列表只读。
                  普通模式 C-c C-r 同步运行当前函数；结果在右侧 *RedTrace Output* 只读窗口中，
                  首次运行会拆分右侧窗口，之后复用；输出包括 say/tellraw 文本、data get、错误和摘要。
                  tellraw 的 JSON 子集提取 text/translate/extra 为纯文本，目标选择器不参与模拟。
                  mode line 最左端用 Vim 风格彩色徽标显示模式：蓝色 -- NORMAL --、
                  绿色 -- DEBUG --、淡紫 -- DIRED --；选中窗口的其余 mode line 为反显白底。
                  echo area 显示消息、minibuffer 提示或前缀按键提示。
                  mode line 的 -:**- 表示已修改，-:--- 表示未修改；[RW] 可编辑，[RO] 只读。
                  C-x C-s 以 UTF-8 保存并尽量保留原文件的 BOM 与换行风格；有未保存修改时不能切换文件。
                  Windows Terminal 会吞掉 Ctrl-S 作为 XOFF；保存请用 C-x s（第二键不带 Ctrl）。
                  M- 表示先按 Esc 再按对应键。
                  普通 C-c 是调试命令前缀，不是退出键（不会中断进程）；退出请按 C-x C-c。

                Find file 补全:
                  唯一匹配时直接补全文件名；目录末尾补路径分隔符；
                  多个匹配时先补公共前缀。无法继续扩展时再按 TAB 在 echo area 列出候选，
                  继续按 TAB 翻页。

                选项:
                  -h, --help       显示本帮助
                  -V, --version    显示版本

                原来的批处理执行器可通过以下方式使用:
                  java -cp build\\libs\\RedTrace-1.0.0-cli-all.jar io.github.bxwbb.cli.BatchMain --help""");
    }
}
