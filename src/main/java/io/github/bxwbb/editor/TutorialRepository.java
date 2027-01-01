package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 交互式教程的示例文件和进度。示例以数据包函数形式保存在应用中，
 * 首次打开某课时才从内置资源复制到 {@code tutorial/<language>/}，之后保留用户的修改。
 */
final class TutorialRepository {
    static final String LESSON_BASICS_EDIT = "basics-edit";
    static final String LESSON_CURSOR = "cursor";
    static final String LESSON_BASICS_WINDOWS = "basics-windows";
    static final String LESSON_RUN = "run";
    static final String LESSON_EXECUTE = "execute";
    static final String LESSON_FUNCTIONS = "functions";
    static final String LESSON_DEBUG = "debug";
    static final String LESSON_SERVER = "server";
    static final String LESSON_EDITOR_TOOLS = "editor-tools";
    static final String LESSON_COMMANDS = "commands";

    private static final String[] LANGUAGES = {"zh_cn", "en_us"};
    /**
     * 只读教程课：示例文件是闯关地图或固定参考数据，编辑会破坏流程。
     * 这些课打开时缓冲区带 [RO]，鼠标/键盘无法修改，但仍可运行、移动和搜索。
     */
    private static final Set<String> READ_ONLY_LESSONS = Set.of(LESSON_CURSOR);
    private static final Path FALLBACK_DIRECTORY =
            Path.of(System.getProperty("java.io.tmpdir"), "redtrace-tutorial").toAbsolutePath().normalize();

    /**
     * root 是用于推断课时的路径：单课文件就是文件本身，多文件课时是整个示例目录；
     * entry 是选中该课时时打开的主函数。
     */
    record Lesson(String id, String titleKey, String root, String entry) {
    }

    private static final List<Lesson> LESSONS = List.of(
            new Lesson(LESSON_BASICS_EDIT, "Tutorial 1: Editor basics - move, type and save",
                    "00-basics-edit.mcfunction", "00-basics-edit.mcfunction"),
            new Lesson(LESSON_CURSOR, "Tutorial 2: Cursor quest - master cursor movement",
                    "01-cursor-quest.mcfunction", "01-cursor-quest.mcfunction"),
            new Lesson(LESSON_BASICS_WINDOWS, "Tutorial 3: Windows, prefix keys and M-x",
                    "00-basics-windows.mcfunction", "00-basics-windows.mcfunction"),
            new Lesson(LESSON_RUN, "Tutorial 4: Run your first commands",
                    "01-run.mcfunction", "01-run.mcfunction"),
            new Lesson(LESSON_EXECUTE, "Tutorial 5: Execute and conditions",
                    "02-execute.mcfunction", "02-execute.mcfunction"),
            new Lesson(LESSON_FUNCTIONS, "Tutorial 6: Functions and macros",
                    "03-functions", "03-functions/data/rt_tutorial/function/start.mcfunction"),
            new Lesson(LESSON_DEBUG, "Tutorial 7: Breakpoints and debugging",
                    "04-debug", "04-debug/data/rt_tutorial/function/debug.mcfunction"),
            new Lesson(LESSON_SERVER, "Tutorial 8: Server, client and game context",
                    "05-server.mcfunction", "05-server.mcfunction"),
            new Lesson(LESSON_EDITOR_TOOLS, "Tutorial 9: Editor tools and diagnostics",
                    "06-editor.mcfunction", "06-editor.mcfunction"),
            new Lesson(LESSON_COMMANDS, "Tutorial 10: Commands and data reference",
                    "07-commands.mcfunction", "07-commands.mcfunction"));

    private static final List<String> FILES = List.of(
            "00-basics-edit.mcfunction",
            "01-cursor-quest.mcfunction",
            "00-basics-windows.mcfunction",
            "01-run.mcfunction",
            "02-execute.mcfunction",
            "03-functions/data/rt_tutorial/function/start.mcfunction",
            "03-functions/data/rt_tutorial/function/greet.mcfunction",
            "03-functions/data/rt_tutorial/function/greet_macro.mcfunction",
            "04-debug/data/rt_tutorial/function/debug.mcfunction",
            "04-debug/data/rt_tutorial/function/debug_step.mcfunction",
            "05-server.mcfunction",
            "06-editor.mcfunction",
            "07-commands.mcfunction");

    private TutorialRepository() {
    }

    static List<Lesson> lessons() {
        return LESSONS;
    }

    static String title(String lessonId) {
        for (Lesson lesson : LESSONS) {
            if (lesson.id().equals(lessonId)) {
                return EditorLocalization.t(lesson.titleKey());
            }
        }
        return lessonId;
    }

    /** 1 起始的课程序号，用于教程提示中的“第 N / M 课”。 */
    static int lessonNumber(String lessonId) {
        for (int i = 0; i < LESSONS.size(); i++) {
            if (LESSONS.get(i).id().equals(lessonId)) {
                return i + 1;
            }
        }
        return 1;
    }

    /** 教程根目录；测试或未初始化应用目录时退回系统临时目录，避免写入源码目录。 */
    static Path tutorialRoot() {
        Path applicationDir = EditorLocalization.applicationDirectory();
        return (applicationDir == null ? FALLBACK_DIRECTORY : applicationDir.resolve("tutorial"))
                .toAbsolutePath().normalize();
    }

    static Path languageDirectory() {
        return tutorialRoot().resolve(EditorLocalization.currentLanguage());
    }

    static Path progressFile() {
        return tutorialRoot().resolve("progress");
    }

    static Path entryFile(String lessonId) throws IOException {
        Lesson lesson = lesson(lessonId);
        if (lesson == null) {
            throw new IOException("Unknown tutorial lesson: " + lessonId);
        }
        ensureInstalled();
        return languageDirectory().resolve(lesson.entry());
    }

    static void ensureInstalled() throws IOException {
        install(false);
    }

    /** 用内置示例覆盖当前语言的教程文件，并清空所有语言的完成进度。 */
    static void reset() throws IOException {
        install(true);
        Files.deleteIfExists(progressFile());
    }

    private static void install(boolean replace) throws IOException {
        String language = EditorLocalization.currentLanguage();
        Path directory = languageDirectory();
        for (String file : FILES) {
            Path target = directory.resolve(file);
            if (!replace && Files.exists(target)) {
                continue;
            }
            String resourceName = "tutorial/" + language + "/" + file;
            try (InputStream input = TutorialRepository.class.getClassLoader()
                    .getResourceAsStream(resourceName)) {
                if (input == null) {
                    throw new IOException("Missing tutorial resource: " + resourceName);
                }
                if (target.getParent() != null) {
                    Files.createDirectories(target.getParent());
                }
                Files.write(target, input.readAllBytes());
            }
        }
    }

    static Set<String> completed() {
        Set<String> completed = new LinkedHashSet<>();
        Path file = progressFile();
        if (!Files.isRegularFile(file)) {
            return completed;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String id = line.strip();
                if (!id.isEmpty() && lesson(id) != null) {
                    completed.add(id);
                }
            }
        } catch (IOException ignored) {
            // 进度只是辅助信息；读取失败时按未完成处理，不影响教程使用。
        }
        return completed;
    }

    static boolean markCompleted(String lessonId) {
        if (lesson(lessonId) == null) {
            return false;
        }
        Set<String> completed = new LinkedHashSet<>(completed());
        if (!completed.add(lessonId)) {
            return false;
        }
        try {
            Files.createDirectories(tutorialRoot());
            Files.writeString(progressFile(), String.join("\n", completed) + "\n",
                    StandardCharsets.UTF_8);
            return true;
        } catch (IOException exception) {
            return false;
        }
    }

    /** 根据文件路径识别课时；同一课时内的被调函数也计入该课时。 */
    static String lessonIdFor(Path file) {
        if (file == null) {
            return null;
        }
        Path normalized = file.toAbsolutePath().normalize();
        Path root = tutorialRoot();
        if (!normalized.startsWith(root)) {
            return null;
        }
        Path relative = root.relativize(normalized);
        if (relative.getNameCount() < 2) {
            return null;
        }
        String language = relative.getName(0).toString();
        boolean knownLanguage = false;
        for (String candidate : LANGUAGES) {
            if (candidate.equals(language)) {
                knownLanguage = true;
                break;
            }
        }
        if (!knownLanguage) {
            return null;
        }
        Path languageRelative = relative.subpath(1, relative.getNameCount());
        for (Lesson lesson : LESSONS) {
            Path lessonRoot = Path.of(lesson.root());
            if (languageRelative.equals(lessonRoot) || languageRelative.startsWith(lessonRoot)) {
                return lesson.id();
            }
        }
        return null;
    }

    private static Lesson lesson(String id) {
        for (Lesson lesson : LESSONS) {
            if (lesson.id().equals(id)) {
                return lesson;
            }
        }
        return null;
    }

    static boolean isReadOnlyLesson(String lessonId) {
        return READ_ONLY_LESSONS.contains(lessonId);
    }

    /** 文件属于只读教程课时，无论从教程目录还是 C-x C-f 打开都使用只读缓冲区。 */
    static boolean isReadOnlyFile(Path file) {
        String lessonId = lessonIdFor(file);
        return lessonId != null && isReadOnlyLesson(lessonId);
    }
}
