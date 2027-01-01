package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** 内置只读 wiki 的页面目录与按当前界面语言加载的页面正文。 */
final class WikiRepository {
    record Page(String id, String titleKey) {
    }

    private static final List<Page> PAGES = List.of(
            new Page("quickstart", "Quick start and common workflows"),
            new Page("keys", "Shortcut reference"),
            new Page("editing", "Editing, regions and saving"),
            new Page("windows", "Windows, Dired and navigation"),
            new Page("run", "Running commands and output"),
            new Page("debug", "Debugging workflow"),
            new Page("server", "Server, client and game context"),
            new Page("settings", "Language, configuration and terminal"),
            new Page("reference", "Commands and data reference"),
            new Page("tutorial", "Tutorial and this wiki"),
            new Page("commands-output", "Output command reference"),
            new Page("commands-world", "World command reference"),
            new Page("commands-data", "Data and execute reference"),
            new Page("nbt", "SNBT and NBT paths"));

    private WikiRepository() {
    }

    static List<Page> pages() {
        return PAGES;
    }

    static Page page(String id) {
        for (Page page : PAGES) {
            if (page.id().equals(id)) {
                return page;
            }
        }
        return null;
    }

    static String title(Page page) {
        return EditorLocalization.t(page.titleKey());
    }

    static String content(Page page) throws IOException {
        String language = EditorLocalization.currentLanguage();
        byte[] bytes = resource(language, page.id());
        if (bytes == null) {
            bytes = resource(EditorLocalization.FALLBACK_LANGUAGE, page.id());
        }
        if (bytes == null) {
            throw new IOException("Missing wiki resource: " + language + "/" + page.id());
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static byte[] resource(String language, String id) {
        String name = "wiki/" + language + "/" + id + ".txt";
        try (InputStream input = WikiRepository.class.getClassLoader().getResourceAsStream(name)) {
            return input == null ? null : input.readAllBytes();
        } catch (IOException exception) {
            return null;
        }
    }
}
