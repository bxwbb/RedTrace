package io.github.bxwbb.editor;

import java.awt.GraphicsEnvironment;
import java.awt.Toolkit;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.ClipboardOwner;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** 编辑器系统剪贴板桥：优先 AWT，失败时回退到平台原生工具。 */
final class SystemClipboard {
    private static final ClipboardOwner OWNER = (Clipboard clipboard, Transferable contents) -> {
    };
    /** ClipboardOwner 需要持续可达；同时保留最近一次 Transferable。 */
    private static volatile Transferable heldContents;

    private SystemClipboard() {
    }

    static boolean write(String text) {
        if (text == null || text.isEmpty()) return false;
        if (writeAwt(text)) return true;
        return writeNative(text);
    }

    static String read() {
        String text = readAwt();
        if (text != null) return text;
        return readNative();
    }

    static boolean writeAwt(String text) {
        try {
            if (GraphicsEnvironment.isHeadless()) return false;
            Clipboard clipboard = Toolkit.getDefaultToolkit().getSystemClipboard();
            StringSelection contents = new StringSelection(text);
            for (int attempt = 0; attempt < 5; attempt++) {
                try {
                    clipboard.setContents(contents, OWNER);
                    heldContents = contents;
                    if (text.equals(readClipboard(clipboard))) return true;
                } catch (IllegalStateException busy) {
                    Thread.sleep(40L);
                }
            }
        } catch (RuntimeException | java.awt.AWTError ignored) {
            // 无图形/剪贴板被禁用：继续走平台原生回退。
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return false;
    }

    private static String readAwt() {
        try {
            if (GraphicsEnvironment.isHeadless()) return null;
            return readClipboard(Toolkit.getDefaultToolkit().getSystemClipboard());
        } catch (RuntimeException | java.awt.AWTError ignored) {
            return null;
        }
    }

    private static String readClipboard(Clipboard clipboard) {
        try {
            if (!clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) return null;
            Object data = clipboard.getData(DataFlavor.stringFlavor);
            return data instanceof String string ? string : null;
        } catch (UnsupportedFlavorException | IOException | RuntimeException | java.awt.AWTError ignored) {
            return null;
        }
    }

    static boolean writeNative(String text) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            String script = "[Console]::InputEncoding=[System.Text.UTF8Encoding]::new($false); "
                    + "$text=[Console]::In.ReadToEnd(); Set-Clipboard -Value $text";
            for (String shell : List.of("powershell.exe", "pwsh.exe", "pwsh")) {
                if (runPipe(shell, new String[]{"-NoProfile", "-NonInteractive", "-Command", script},
                        text)) return true;
            }
            return false;
        }
        if (os.contains("mac")) return runPipe("pbcopy", new String[0], text);
        for (String[] command : new String[][]{
                {"wl-copy"},
                {"xclip", "-selection", "clipboard"},
                {"xsel", "--clipboard", "--input"}}) {
            if (runPipe(command[0], Arrays.copyOfRange(command, 1, command.length), text)) return true;
        }
        return false;
    }

    private static String readNative() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            String script = "[Console]::OutputEncoding=[System.Text.UTF8Encoding]::new($false); "
                    + "$text=Get-Clipboard -Raw; if ($null -ne $text) { [Console]::Out.Write($text) }";
            for (String shell : List.of("powershell.exe", "pwsh.exe", "pwsh")) {
                String text = runCapture(shell,
                        new String[]{"-NoProfile", "-NonInteractive", "-Command", script}, null);
                if (text != null) return text;
            }
            return null;
        }
        if (os.contains("mac")) return runCapture("pbpaste", new String[0], null);
        for (String[] command : new String[][]{
                {"wl-paste", "--no-newline"},
                {"xclip", "-selection", "clipboard", "-out"},
                {"xsel", "--clipboard", "--output"}}) {
            String text = runCapture(command[0], Arrays.copyOfRange(command, 1, command.length), null);
            if (text != null) return text;
        }
        return null;
    }

    private static boolean runPipe(String command, String[] arguments, String input) {
        return runCapture(command, arguments, input) != null;
    }

    /**
     * 把 UTF-8 文本写入子进程 stdin，返回 UTF-8 stdout；空串表示成功但无输出，null 表示失败。
     */
    private static String runCapture(String command, String[] arguments, String input) {
        Process process = null;
        try {
            List<String> commandLine = new ArrayList<>();
            commandLine.add(command);
            commandLine.addAll(Arrays.asList(arguments));
            ProcessBuilder builder = new ProcessBuilder(commandLine);
            builder.redirectErrorStream(true);
            process = builder.start();
            try (OutputStream stdin = process.getOutputStream()) {
                if (input != null) stdin.write(input.getBytes(StandardCharsets.UTF_8));
            }
            if (!process.waitFor(4, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            if (process.exitValue() != 0) return null;
            byte[] output = process.getInputStream().readAllBytes();
            return new String(output, StandardCharsets.UTF_8);
        } catch (IOException | InterruptedException exception) {
            if (process != null) process.destroyForcibly();
            if (exception instanceof InterruptedException) Thread.currentThread().interrupt();
            return null;
        }
    }
}
