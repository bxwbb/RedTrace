package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;

import java.util.List;

/** 启动菜单的主页、设置页和语言页；供启动入口和语言切换后的重建共用。 */
public final class StartMenus {
    public static final String MAIN = "main";
    public static final String SETTINGS = "settings";
    public static final String LANGUAGE = "language";

    private StartMenus() {
    }

    public static EditorBuffer create(String screenId) {
        return switch (screenId) {
            case SETTINGS -> settings();
            case LANGUAGE -> language();
            default -> main();
        };
    }

    public static EditorBuffer main() {
        String version = io.github.bxwbb.cli.ConsoleMain.VERSION;
        return EditorBuffer.menu(new ChoiceMenu(
                MAIN,
                WelcomeScreen.titleArt(),
                "RedTrace",
                EditorLocalization.t("Minecraft Java Edition 26.3 · RedTrace %s", version),
                hint(),
                List.of(
                        new ChoiceMenu.Item("open-file", EditorLocalization.t("Open file…")),
                        new ChoiceMenu.Item("scratch", EditorLocalization.t("New empty *scratch* buffer")),
                        new ChoiceMenu.Item("settings", EditorLocalization.t("Settings…")),
                        new ChoiceMenu.Item("quit", EditorLocalization.t("Quit RedTrace")))));
    }

    public static EditorBuffer settings() {
        String version = io.github.bxwbb.cli.ConsoleMain.VERSION;
        return EditorBuffer.menu(new ChoiceMenu(
                SETTINGS, List.of(), EditorLocalization.t("Settings"), "RedTrace " + version, hint(),
                List.of(
                        new ChoiceMenu.Item("language",
                                EditorLocalization.t("Language: %s", languageName(EditorLocalization.currentLanguage()))),
                        new ChoiceMenu.Item("back", EditorLocalization.t("← Back")))));
    }

    public static EditorBuffer language() {
        String current = EditorLocalization.currentLanguage();
        String chinese = "简体中文" + ("zh_cn".equals(current)
                ? "  " + EditorLocalization.t("(current)") : "");
        String english = "English" + ("en_us".equals(current)
                ? "  " + EditorLocalization.t("(current)") : "");
        return EditorBuffer.menu(new ChoiceMenu(
                LANGUAGE, List.of(), EditorLocalization.t("Language"),
                EditorLocalization.t("Choose the interface language"), hint(),
                List.of(
                        new ChoiceMenu.Item("language:zh_cn", chinese),
                        new ChoiceMenu.Item("language:en_us", english),
                        new ChoiceMenu.Item("back", EditorLocalization.t("← Back")))));
    }

    private static String hint() {
        return EditorLocalization.t("↑/↓ or C-p/C-n  Select    Enter  Confirm");
    }

    private static String languageName(String language) {
        return switch (language) {
            case "zh_cn" -> "简体中文";
            case "en_us" -> "English";
            default -> language;
        };
    }
}
