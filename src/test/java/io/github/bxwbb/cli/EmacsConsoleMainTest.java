package io.github.bxwbb.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmacsConsoleMainTest {

    @TempDir
    Path configDir;

    @BeforeEach
    void selectChineseForDeterministicHelpAssertions() throws IOException {
        Files.writeString(configDir.resolve("RedTrace.ini"), "language=zh_cn\n", StandardCharsets.UTF_8);
    }

    private record CliRun(int exitCode, String out, String err) {
    }

    private CliRun run(String... args) {
        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
        int exitCode = ConsoleMain.run(args, out, err, configDir);
        out.flush();
        err.flush();
        return new CliRun(exitCode, outBytes.toString(StandardCharsets.UTF_8),
                errBytes.toString(StandardCharsets.UTF_8));
    }

    @Test
    void helpDescribesEmacsEditorKeysEditingAndReadOnlyDiredScope() {
        CliRun help = run("--help");

        assertEquals(0, help.exitCode());
        assertTrue(help.out().contains("RedTrace Emacs 风格多窗口编辑器"));
        assertTrue(help.out().contains("C-x C-f"));
        assertTrue(help.out().contains("C-x C-c"));
        assertTrue(help.out().contains("C-x C-s"));
        assertTrue(help.out().contains("C-x C-w"));
        assertTrue(help.out().contains("C-x space"));
        assertTrue(help.out().contains("C-x 2"));
        assertTrue(help.out().contains("C-x 3"));
        assertTrue(help.out().contains("C-x o"));
        assertTrue(help.out().contains("C-x 0"));
        assertTrue(help.out().contains("C-x 1"));
        assertTrue(help.out().contains("C-x ^"));
        assertTrue(help.out().contains("C-x }"));
        assertTrue(help.out().contains("C-x +"));
        assertTrue(help.out().contains("┬ ┴ ├ ┤ ┼"));
        assertTrue(help.out().contains("C-c C-d"));
        assertTrue(help.out().contains("C-c C-q"));
        assertTrue(help.out().contains("C-c C-r"));
        assertTrue(help.out().contains("C-c s"));
        assertTrue(help.out().contains("C-c i"));
        assertFalse(help.out().contains("C-c C-s"));
        assertTrue(help.out().contains("C-c C-n"));
        assertTrue(help.out().contains("模拟运行"));
        assertTrue(help.out().contains("*RedTrace Output*"));
        assertTrue(help.out().contains("淡蓝色整行背景"));
        assertTrue(help.out().contains("黄色小箭头"));
        assertTrue(help.out().contains("内联淡蓝摘要"));
        assertTrue(help.out().contains("storage 变化"));
        assertTrue(help.out().contains("存储树"));
        assertTrue(help.out().contains("选中节点整行白色"));
        assertTrue(help.out().contains("展开/折叠有子节点的节点"));
        assertTrue(help.out().contains("叶子节点也可选中"));
        assertTrue(help.out().contains("类型徽标"));
        assertTrue(help.out().contains("左右方向键或 C-b / C-f"));
        assertTrue(help.out().contains("跳过叶子"));
        assertTrue(help.out().contains("旧值 → 新值"));
        assertTrue(help.out().contains("(不存在) → 新值"));
        assertTrue(help.out().contains("未选中红底白字"));
        assertTrue(help.out().contains("变化路径默认展开"));
        assertTrue(help.out().contains("显示当前值"));
        assertTrue(help.out().contains("\"\" class \"io.github.bxwbb.text.Test\""));
        assertTrue(help.out().contains("I n 3"));
        assertTrue(help.out().contains("下一步"));
        assertTrue(help.out().contains("调试模式"));
        assertTrue(help.out().contains("-- DEBUG --"));
        assertTrue(help.out().contains("-- NORMAL --"));
        assertTrue(help.out().contains("-- DIRED --"));
        assertTrue(help.out().contains("step over"));
        assertTrue(help.out().contains("整体执行被调函数"));
        assertTrue(help.out().contains("不进入其内部"));
        assertTrue(help.out().contains("支持 C-c i 步入"));
        assertTrue(help.out().contains("再次 C-c i 可继续步入更深一层"));
        assertTrue(help.out().contains("先停在执行前"));
        assertTrue(help.out().contains("return run <命令> 传播内层 success/result"));
        assertTrue(help.out().contains("execute if/unless function"));
        assertTrue(help.out().contains("random value|roll <range>"));
        assertTrue(help.out().contains("random reset *|<sequence>"));
        assertTrue(help.out().contains("直接以条件结尾"));
        assertTrue(help.out().contains("中途条件不成立会中断且不写入已记录的 store"));
        assertTrue(help.out().contains("with storage <id> [<path>]"));
        assertTrue(help.out().contains("return run function #tag"));
        assertTrue(help.out().contains("宏函数由行首 $ 的宏行定义"));
        assertFalse(help.out().contains("不支持 step into"));
        assertTrue(help.out().contains("亮青色高亮"));
        assertTrue(help.out().contains("深青色加粗高亮"));
        assertFalse(help.out().contains("storage 变量"));
        assertTrue(help.out().contains("C-n / C-p"));
        assertTrue(help.out().contains("可编辑"));
        assertTrue(help.out().contains("目录列表只读"));
        assertTrue(help.out().contains("Dired"));
        assertTrue(help.out().contains("Enter"));
        assertTrue(help.out().contains("BatchMain"));
        assertEquals("", help.err());
        assertEquals(0, run("-h").exitCode());
    }

    @Test
    void versionIdentifiesEmacsEditor() {
        CliRun version = run("--version");

        assertEquals(0, version.exitCode());
        assertEquals("RedTrace Emacs-like editor " + ConsoleMain.VERSION, version.out().strip());
        assertEquals("", version.err());
        assertEquals(version, run("-V"));
    }

    @Test
    void invalidOptionsAndMultipleFilesExitWithUsageError() {
        CliRun unknown = run("--not-an-option");
        assertEquals(2, unknown.exitCode());
        assertTrue(unknown.err().contains("未知选项"));
        assertTrue(unknown.err().contains("用法:"));

        CliRun extra = run("a.mcfunction", "b.mcfunction");
        assertEquals(2, extra.exitCode());
        assertTrue(extra.err().contains("只能打开一个文件"));
        assertTrue(extra.out().isEmpty());
    }
}
