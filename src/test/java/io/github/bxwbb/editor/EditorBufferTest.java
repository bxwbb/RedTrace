package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EditorBufferTest {

    @TempDir
    Path tempDir;

    @Test
    void opensUtf8TextStripsBomAndNormalizesLineEndings() throws IOException {
        Path file = tempDir.resolve("sample.mcfunction");
        Files.writeString(file, "\uFEFFsay one\r\nsay two\rsay 你好\n", StandardCharsets.UTF_8);

        EditorBuffer buffer = EditorBuffer.open(file);

        assertEquals(file.toAbsolutePath().normalize(), buffer.path().orElseThrow());
        assertEquals("sample.mcfunction", buffer.displayName());
        assertEquals(4, buffer.lineCount());
        assertEquals("say one", buffer.line(0));
        assertEquals("say two", buffer.line(1));
        assertEquals("say 你好", buffer.line(2));
        assertEquals("", buffer.line(3));
    }

    @Test
    void emptyFileHasOneEmptyLineAndMissingFinalNewlineIsFine() throws IOException {
        Path empty = tempDir.resolve("empty.txt");
        Files.writeString(empty, "", StandardCharsets.UTF_8);
        EditorBuffer emptyBuffer = EditorBuffer.open(empty);
        assertEquals(1, emptyBuffer.lineCount());
        assertEquals("", emptyBuffer.line(0));

        Path noFinalNewline = tempDir.resolve("one-line.txt");
        Files.writeString(noFinalNewline, "hello", StandardCharsets.UTF_8);
        EditorBuffer oneLine = EditorBuffer.open(noFinalNewline);
        assertEquals(1, oneLine.lineCount());
        assertEquals("hello", oneLine.line(0));
    }

    @Test
    void scratchHasNoPathAndMissingOrDirectoryFails() throws IOException {
        EditorBuffer scratch = EditorBuffer.scratch();
        assertTrue(scratch.path().isEmpty());
        assertEquals("*scratch*", scratch.displayName());
        assertEquals(1, scratch.lineCount());

        Path missing = tempDir.resolve("missing.txt");
        assertThrows(NoSuchFileException.class, () -> EditorBuffer.open(missing));

        Path directory = tempDir.resolve("folder");
        Files.createDirectory(directory);
        assertThrows(IOException.class, () -> EditorBuffer.open(directory));
        assertFalse(directory.toFile().isFile());
    }

    @Test
    void directoryListingIsAReadOnlyEntriesBufferWithParentDirectoriesFirstAndHiddenFiles() throws IOException {
        Path work = tempDir.resolve("work");
        Files.createDirectories(work.resolve("src"));
        Files.writeString(work.resolve("alpha.mcfunction"), "say alpha\n", StandardCharsets.UTF_8);
        Files.writeString(work.resolve("beta.txt"), "beta", StandardCharsets.UTF_8);
        Files.writeString(work.resolve(".hidden"), "hidden", StandardCharsets.UTF_8);
        Files.writeString(work.resolve("src/child.mcfunction"), "say child\n", StandardCharsets.UTF_8);

        EditorBuffer listing = EditorBuffer.openDirectory(work);

        assertTrue(listing.isDirectoryListing());
        assertEquals(work.toAbsolutePath().normalize(), listing.path().orElseThrow());
        assertEquals("work", listing.displayName());
        assertEquals(7, listing.lineCount()); // 标题、空行、..、src/、隐藏文件、alpha、beta
        assertEquals("  " + work.toAbsolutePath().normalize(), listing.line(0));
        assertEquals("", listing.line(1));
        // .. 在最前，其后目录优先，再按名称排序。
        assertEquals("  ../", listing.line(2));
        assertEquals("  src/", listing.line(3));
        assertEquals("  .hidden", listing.line(4));
        assertEquals("  alpha.mcfunction", listing.line(5));
        assertEquals("  beta.txt", listing.line(6));

        assertEquals(5, listing.entries().size());
        EditorBuffer.Entry parent = listing.entries().getFirst();
        assertEquals("..", parent.name());
        assertTrue(parent.directory());
        assertTrue(parent.parent());
        assertEquals(work.toAbsolutePath().normalize().getParent(), parent.path());
        EditorBuffer.Entry source = listing.entries().get(1);
        assertEquals("src", source.name());
        assertTrue(source.directory());
        assertFalse(source.parent());
        assertEquals(work.resolve("src").toAbsolutePath().normalize(), source.path());
        assertFalse(listing.entries().get(2).directory());

        assertTrue(listing.entryAtLine(0).isEmpty());
        assertTrue(listing.entryAtLine(1).isEmpty());
        assertEquals("..", listing.entryAtLine(2).orElseThrow().name());
        assertEquals("src", listing.entryAtLine(3).orElseThrow().name());
        assertEquals("beta.txt", listing.entryAtLine(6).orElseThrow().name());
        assertTrue(listing.entryAtLine(7).isEmpty());
        assertEquals(2, listing.initialCursorLine());

        assertThrows(IOException.class, () -> EditorBuffer.openDirectory(work.resolve("alpha.mcfunction")));
        assertThrows(IOException.class, () -> EditorBuffer.open(work));
    }
}
