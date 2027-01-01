package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.server.MinecraftClientInstaller;
import io.github.bxwbb.server.MinecraftServerInstaller;
import io.github.bxwbb.server.MinecraftServerJava;
import io.github.bxwbb.server.MinecraftServerSettings;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 启动菜单的主页、设置页和语言页；供启动入口和语言切换后的重建共用。 */
public final class StartMenus {
    public static final String MAIN = "main";
    public static final String SETTINGS = "settings";
    public static final String LANGUAGE = "language";
    public static final String SERVER = "minecraft-server";
    public static final String TUTORIAL = "tutorial";
    public static final String TUTORIAL_RESET = "tutorial-reset";
    public static final String WIKI = "wiki";

    private StartMenus() {
    }

    public static EditorBuffer create(String screenId) {
        return switch (screenId) {
            case SETTINGS -> settings();
            case LANGUAGE -> language();
            case SERVER -> server();
            case TUTORIAL -> tutorial();
            case TUTORIAL_RESET -> tutorialReset();
            case WIKI -> wiki();
            default -> main();
        };
    }

    public static EditorBuffer main() {
        String version = io.github.bxwbb.cli.ConsoleMain.VERSION;
        return EditorBuffer.menu(new ChoiceMenu(
                MAIN,
                WelcomeScreen.titleArt(),
                "RedTrace",
                EditorLocalization.t("Minecraft Java Edition 26.3 | RedTrace %s", version),
                hint(),
                List.of(
                        new ChoiceMenu.Item("open-file", EditorLocalization.t("Open file...")),
                        new ChoiceMenu.Item("scratch", EditorLocalization.t("New empty *scratch* buffer")),
                        new ChoiceMenu.Item("tutorial", EditorLocalization.t("Interactive tutorial...")),
                        new ChoiceMenu.Item("wiki", EditorLocalization.t("Internal wiki...")),
                        new ChoiceMenu.Item("settings", EditorLocalization.t("Settings...")),
                        new ChoiceMenu.Item("quit", EditorLocalization.t("Quit RedTrace")))));
    }

    public static EditorBuffer tutorial() {
        Set<String> completed = TutorialRepository.completed();
        List<ChoiceMenu.Item> items = new ArrayList<>();
        for (TutorialRepository.Lesson lesson : TutorialRepository.lessons()) {
            String label = TutorialRepository.title(lesson.id());
            if (completed.contains(lesson.id())) {
                label = label + "  [" + EditorLocalization.t("done") + "]";
            }
            items.add(new ChoiceMenu.Item("tutorial:" + lesson.id(), label));
        }
        items.add(new ChoiceMenu.Item("tutorial-reset",
                EditorLocalization.t("Reset tutorial examples")));
        items.add(new ChoiceMenu.Item("back", EditorLocalization.t("< Back")));
        return EditorBuffer.menu(new ChoiceMenu(
                TUTORIAL, List.of(),
                EditorLocalization.t("RedTrace interactive tutorial"),
                EditorLocalization.t("%d of %d lessons completed",
                        completed.size(), TutorialRepository.lessons().size()),
                EditorLocalization.t("Up/Down Select  Enter Open  C-c C-t Tutorial"),
                items));
    }

    public static EditorBuffer tutorialReset() {
        return EditorBuffer.menu(new ChoiceMenu(
                TUTORIAL_RESET, List.of(),
                EditorLocalization.t("Reset tutorial examples?"),
                EditorLocalization.t("This overwrites your edits to the tutorial files and clears progress."),
                hint(),
                List.of(
                        new ChoiceMenu.Item("tutorial-reset-confirm",
                                EditorLocalization.t("Yes, reset")),
                        new ChoiceMenu.Item("back", EditorLocalization.t("< Back")))));
    }

    public static EditorBuffer wiki() {
        List<ChoiceMenu.Item> items = new ArrayList<>();
        for (WikiRepository.Page page : WikiRepository.pages()) {
            items.add(new ChoiceMenu.Item("wiki:" + page.id(), WikiRepository.title(page)));
        }
        items.add(new ChoiceMenu.Item("back", EditorLocalization.t("< Back")));
        return EditorBuffer.menu(new ChoiceMenu(
                WIKI, List.of(),
                EditorLocalization.t("RedTrace internal wiki"),
                EditorLocalization.t("Operation flows and shortcuts"),
                EditorLocalization.t("Up/Down Select  Enter Open  M-x wiki Home"),
                items));
    }

    public static EditorBuffer settings() {
        String version = io.github.bxwbb.cli.ConsoleMain.VERSION;
        return EditorBuffer.menu(new ChoiceMenu(
                SETTINGS, List.of(), EditorLocalization.t("Settings"), "RedTrace " + version, hint(),
                List.of(
                        new ChoiceMenu.Item("language",
                                EditorLocalization.t("Language: %s", languageName(EditorLocalization.currentLanguage()))),
                        new ChoiceMenu.Item("minecraft-server", EditorLocalization.t("Minecraft server...")),
                        new ChoiceMenu.Item("back", EditorLocalization.t("< Back")))));
    }

    public static EditorBuffer server() {
        Path applicationDir = EditorLocalization.applicationDirectory();
        MinecraftServerSettings settings = MinecraftServerSettings.load(applicationDir);
        String java = settings.javaPath().isBlank() ? MinecraftServerJava.configuredOrDetected("") : settings.javaPath();
        if (java.isBlank()) java = EditorLocalization.t("auto (Java 25 not found)");
        String proxy = settings.proxy().isBlank()
                ? EditorLocalization.t("direct") : settings.proxy();
        String clientDirectory = settings.clientDirectory().isBlank()
                ? "minecraft-client" : settings.clientDirectory();
        if (applicationDir != null) {
            try {
                clientDirectory = MinecraftClientInstaller.clientDirectory(
                        applicationDir, settings.clientDirectory()).toString();
            } catch (IOException ignored) {
            }
        }
        String eula = settings.eulaAccepted()
                ? EditorLocalization.t("accepted") : EditorLocalization.t("not accepted");
        String download = applicationDir != null && MinecraftServerInstaller.isInstalled(applicationDir)
                ? EditorLocalization.t("Minecraft 26.3 server installed and verified")
                : EditorLocalization.t("Download and verify Minecraft 26.3 server");
        return EditorBuffer.menu(new ChoiceMenu(
                SERVER, List.of(), EditorLocalization.t("Minecraft server"),
                EditorLocalization.t("Minecraft Java Edition 26.3 server settings"),
                hint(),
                List.of(
                        new ChoiceMenu.Item("server-ip",
                                EditorLocalization.t("Server IP: %s", settings.ip())),
                        new ChoiceMenu.Item("server-port",
                                EditorLocalization.t("Port: %d", settings.port())),
                        new ChoiceMenu.Item("server-java",
                                EditorLocalization.t("Java 25 path: %s", java)),
                        new ChoiceMenu.Item("server-proxy",
                                EditorLocalization.t("Download proxy: %s", proxy)),
                        new ChoiceMenu.Item("server-client-dir",
                                EditorLocalization.t("Client directory: %s", clientDirectory)),
                        new ChoiceMenu.Item("server-eula",
                                EditorLocalization.t("EULA: %s", eula)),
                        new ChoiceMenu.Item("server-download", download),
                        new ChoiceMenu.Item("back", EditorLocalization.t("< Back")))));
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
                        new ChoiceMenu.Item("back", EditorLocalization.t("< Back")))));
    }

    private static String hint() {
        return EditorLocalization.t("Up/Down or C-p/C-n  Select    Enter  Confirm");
    }

    private static String languageName(String language) {
        return switch (language) {
            case "zh_cn" -> "简体中文";
            case "en_us" -> "English";
            default -> language;
        };
    }
}
