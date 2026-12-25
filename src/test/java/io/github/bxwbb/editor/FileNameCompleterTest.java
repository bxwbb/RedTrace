package io.github.bxwbb.editor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileNameCompleterTest {

    @TempDir
    Path tempDir;

    private Path work;
    private Path home;
    private FileNameCompleter completer;

    private void touch(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, file.getFileName().toString(), StandardCharsets.UTF_8);
    }

    @BeforeEach
    void setUp() throws IOException {
        work = tempDir.resolve("work");
        home = tempDir.resolve("home");
        Files.createDirectories(work);
        Files.createDirectories(home);
        touch(work.resolve("alpha.mcfunction"));
        touch(work.resolve("alphabet.mcfunction"));
        touch(work.resolve("alpine.mcfunction"));
        touch(work.resolve("beta.txt"));
        touch(work.resolve(".hidden.mcfunction"));
        touch(work.resolve("space name.txt"));
        touch(work.resolve("src/main.mcfunction"));
        touch(work.resolve("src/util.mcfunction"));
        touch(work.resolve("src/nested/deep.txt"));
        touch(home.resolve("notes.txt"));
        touch(home.resolve(".homehidden"));
        touch(home.resolve("docs/notes.txt"));
        touch(home.resolve("docs/other.txt"));
        completer = new FileNameCompleter(work, home, '/', false);
    }

    @Test
    void returnsMatchingFilesAndDirectoriesWithDirectorySuffix() {
        FileNameCompleter.Completion alpha = completer.complete("al");
        assertEquals("", alpha.typedDirectory());
        assertEquals("al", alpha.typedPrefix());
        assertEquals(List.of("alpha.mcfunction", "alphabet.mcfunction", "alpine.mcfunction"),
                alpha.candidates());

        FileNameCompleter.Completion src = completer.complete("sr");
        assertEquals("", src.typedDirectory());
        assertEquals("sr", src.typedPrefix());
        assertEquals(List.of("src/"), src.candidates());

        FileNameCompleter.Completion insideSrc = completer.complete("src/");
        assertEquals("src/", insideSrc.typedDirectory());
        assertEquals("", insideSrc.typedPrefix());
        assertEquals(List.of("main.mcfunction", "nested/", "util.mcfunction"), insideSrc.candidates());
    }

    @Test
    void hidesDotFilesUntilThePrefixStartsWithDotAndReportsNoMatch() {
        FileNameCompleter.Completion all = completer.complete("");
        assertFalse(all.candidates().stream().anyMatch(name -> name.startsWith(".")));
        assertTrue(all.candidates().contains("src/"));
        assertTrue(all.candidates().contains("alpha.mcfunction"));

        FileNameCompleter.Completion hidden = completer.complete(".h");
        assertEquals(List.of(".hidden.mcfunction"), hidden.candidates());

        FileNameCompleter.Completion none = completer.complete("zzz");
        assertTrue(none.candidates().isEmpty());

        FileNameCompleter.Completion notDirectory = completer.complete("beta.txt/");
        assertTrue(notDirectory.candidates().isEmpty());
    }

    @Test
    void expandsTildeOnlyForLookupAndPreservesTypedPrefix() {
        FileNameCompleter.Completion bare = completer.complete("~");
        assertEquals("", bare.typedDirectory());
        assertEquals("~", bare.typedPrefix());
        assertEquals(List.of("~/"), bare.candidates());

        FileNameCompleter.Completion docs = completer.complete("~/do");
        assertEquals("~/", docs.typedDirectory());
        assertEquals("do", docs.typedPrefix());
        assertEquals(List.of("docs/"), docs.candidates());

        FileNameCompleter.Completion inDocs = completer.complete("~/docs/no");
        assertEquals("~/docs/", inDocs.typedDirectory());
        assertEquals("no", inDocs.typedPrefix());
        assertEquals(List.of("notes.txt"), inDocs.candidates());

        FileNameCompleter.Completion homeAll = completer.complete("~/");
        assertEquals("~/", homeAll.typedDirectory());
        assertTrue(homeAll.candidates().contains("notes.txt"));
        assertTrue(homeAll.candidates().contains("docs/"));
        assertFalse(homeAll.candidates().stream().anyMatch(name -> name.startsWith(".")));
    }

    @Test
    void handlesAbsolutePathsSpacesAndPrefixSuffixAtTheCursorBoundary() {
        String rootText = work.toString();
        char separator = rootText.indexOf('\\') >= 0 ? '\\' : '/';
        FileNameCompleter.Completion absolute = completer.complete(rootText + separator + "al");
        assertEquals(rootText + separator, absolute.typedDirectory());
        assertEquals("al", absolute.typedPrefix());
        assertEquals(List.of("alpha.mcfunction", "alphabet.mcfunction", "alpine.mcfunction"),
                absolute.candidates());

        FileNameCompleter.Completion spaced = completer.complete(rootText + separator + "spa");
        assertEquals(List.of("space name.txt"), spaced.candidates());

        // 光标之前的文本用于补全；调用方（EmacsSession）负责保留光标后的后缀。
        FileNameCompleter.Completion beforeCursor = completer.complete(rootText + separator + "bet");
        assertEquals(List.of("beta.txt"), beforeCursor.candidates());
    }

    @Test
    void caseInsensitiveModeMatchesWindowsStyleInputWhilePreservingRealNames() throws IOException {
        touch(work.resolve("AlpineLake.txt"));
        FileNameCompleter windowsStyle = new FileNameCompleter(work, home, '\\', true);

        FileNameCompleter.Completion completion = windowsStyle.complete("alp");
        assertEquals(List.of("alpha.mcfunction", "alphabet.mcfunction", "alpine.mcfunction", "AlpineLake.txt"),
                completion.candidates());

        assertTrue(completion.candidates().contains("AlpineLake.txt"));
        assertTrue(new FileNameCompleter(work, home, '\\', false).complete("AL").candidates().isEmpty());
    }
}
