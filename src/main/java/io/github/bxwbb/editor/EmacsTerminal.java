package io.github.bxwbb.editor;

import org.jline.terminal.Attributes;
import org.jline.terminal.Size;
import org.jline.terminal.Terminal;
import org.jline.utils.AttributedString;
import org.jline.utils.Display;
import org.jline.utils.InfoCmp;
import org.jline.utils.NonBlockingReader;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** JLine 终端循环：raw 模式、全屏 Display、按键轮询和尺寸变化重绘。 */
public final class EmacsTerminal {

    private EmacsTerminal() {
    }

    public static int run(EmacsSession session, Terminal terminal) throws IOException {
        Display display = new Display(terminal, true);
        // 全屏编辑器的内容刷新很频繁；禁用 JLine 的插入/删除行“滚动优化”，避免 Windows
        // 终端在高频刷新时因中间滚动状态留下上一帧的字符残影。
        display.setScrollOptimization(false);
        Attributes originalAttributes = terminal.enterRawMode();
        Attributes rawAttributes = new Attributes(originalAttributes);
        // JLine 的 enterRawMode 不一定会关闭 ISIG。ISIG 打开时 C-c 会成为 SIGINT 直接杀掉 JVM，
        // 编辑器和 C-x C-c 都看不到这个按键。关闭它后 C-c 才会作为普通字节 3 到达 KeyDecoder。
        rawAttributes.setLocalFlag(Attributes.LocalFlag.ISIG, false);
        // 同时关闭软件流控，避免 C-s / C-q 被终端吞掉或冻结输出。
        rawAttributes.setInputFlag(Attributes.InputFlag.IXON, false);
        terminal.setAttributes(rawAttributes);
        boolean alternateScreen = false;
        try {
            terminal.puts(InfoCmp.Capability.enter_ca_mode);
            terminal.puts(InfoCmp.Capability.keypad_xmit);
            alternateScreen = true;
            display.clear();
            terminal.flush();

            NonBlockingReader reader = terminal.reader();
            KeyDecoder decoder = new KeyDecoder(new KeyDecoder.KeySource() {
                @Override
                public int read() throws IOException {
                    return reader.read();
                }

                @Override
                public int read(long timeoutMillis) throws IOException {
                    return reader.read(timeoutMillis);
                }
            });

            // 输入轮询要比 100ms 的后台 tick/重绘周期更密：光标移动和教程检查点必须在按键后
            // 立即处理并刷新画面，不能等到下一次定时刷新。
            final long inputPollMillis = 16;
            final long idleRefreshMillis = 100;
            long lastTickMillis = 0;
            renderFrame(session, terminal, display);
            long lastRenderMillis = System.currentTimeMillis();
            while (!session.isQuitRequested()) {
                long nowMillis = System.currentTimeMillis();
                if (nowMillis - lastTickMillis >= idleRefreshMillis) {
                    session.processDebugEvents();
                    session.tickHover(nowMillis);
                    session.tickServerDownload();
                    session.tickMinecraftServer();
                    session.tickMinecraftClientProgress();
                    lastTickMillis = nowMillis;
                }

                KeyEvent key = decoder.poll(inputPollMillis);
                boolean keyHandled = key != null;
                if (keyHandled) {
                    session.handleKey(key);
                    if (session.isQuitRequested()) {
                        break;
                    }
                }

                long renderNowMillis = System.currentTimeMillis();
                if (!keyHandled && renderNowMillis - lastRenderMillis < idleRefreshMillis) {
                    continue;
                }
                if (renderFrame(session, terminal, display)) {
                    lastRenderMillis = renderNowMillis;
                }
            }
            return 0;
        } finally {
            try {
                if (alternateScreen) {
                    terminal.puts(InfoCmp.Capability.keypad_local);
                    terminal.puts(InfoCmp.Capability.exit_ca_mode);
                    display.reset();
                    terminal.flush();
                }
            } finally {
                try {
                    terminal.setAttributes(originalAttributes);
                } finally {
                    session.close();
                }
            }
        }
    }

    private static boolean renderFrame(EmacsSession session, Terminal terminal, Display display) {
        Size size = terminal.getSize();
        int rows = size.getRows() > 0 ? size.getRows() : 24;
        int columns = size.getColumns() > 0 ? size.getColumns() : 80;
        if (rows < 3 || columns < 20) {
            return false;
        }
        Screen screen = EmacsRenderer.render(session, rows, columns);
        List<AttributedString> rendered = new ArrayList<>(screen.lines().size());
        for (String line : screen.lines()) {
            rendered.add(AttributedString.fromAnsi(line));
        }
        display.resize(rows, columns);
        display.update(rendered, screen.jlineCursorPosition(columns));
        terminal.flush();
        return true;
    }
}
