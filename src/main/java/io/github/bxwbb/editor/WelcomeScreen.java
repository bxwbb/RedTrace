package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 无文件启动时的 Emacs 风格欢迎页：字符图标志、欢迎语和常用快捷键。 */
public final class WelcomeScreen {
    private WelcomeScreen() {
    }

    public static EditorBuffer create(String version) {
        List<String> art = titleArt();
        int width = art.stream().mapToInt(DisplayWidth::widthOf).max().orElse(0);
        List<String> lines = new ArrayList<>(art);
        lines.add("");
        addCentered(lines, width,
                EditorLocalization.t("Welcome to RedTrace — a line-by-line debugger for Minecraft functions."));
        addCentered(lines, width,
                EditorLocalization.t("Minecraft Java Edition 26.3 · RedTrace %s", version));
        lines.add("");
        addCentered(lines, width,
                EditorLocalization.t("C-x C-f  Open file    C-c C-r  Run    C-c C-d  Debug mode    C-x C-c  Quit"));
        addCentered(lines, width,
                EditorLocalization.t("C-x space  Breakpoint    C-c s / C-c i  Step / Step into    Enter  Start *scratch*"));
        return EditorBuffer.welcome(List.copyOf(lines));
    }

    static List<String> compactArt(String raw) {
        String[] source = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        List<String> result = new ArrayList<>();
        boolean previousBlank = true;
        for (String line : source) {
            String rightTrimmed = line.stripTrailing();
            if (rightTrimmed.isEmpty()) {
                if (!previousBlank) result.add("");
                previousBlank = true;
            } else {
                result.add(rightTrimmed);
                previousBlank = false;
            }
        }
        while (!result.isEmpty() && result.getLast().isEmpty()) result.removeLast();
        return result;
    }

    /** title.txt 的字符画（已去掉多余空行和行尾空白），供欢迎页或菜单标题复用。 */
    public static List<String> titleArt() {
        return List.copyOf(compactArt(loadTitle()));
    }

    private static void addCentered(List<String> lines, int width, String text) {
        int padding = Math.max(0, (width - DisplayWidth.widthOf(text)) / 2);
        lines.add(" ".repeat(padding) + text);
    }

    private static String loadTitle() {
        try (InputStream input = WelcomeScreen.class.getResourceAsStream("/title.txt")) {
            if (input == null) return "RedTrace";
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            return "RedTrace";
        }
    }
}
