package io.github.bxwbb.editor;

import io.github.bxwbb.simulate.FormattedText;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/** 编辑器的一个缓冲区：可编辑的文本文件 / scratch，或只读的 Dired 目录列表。 */
public final class EditorBuffer {

    /** 目录列表中的一个可选项。parent 为 true 时表示合成的 ".." 项。 */
    public record Entry(String name, Path path, boolean directory, boolean parent) {
    }

    private Path path;
    private String displayName;
    private final List<String> lines;
    private final boolean directoryListing;
    private final List<Entry> entries;
    private final String lineSeparator;
    private final boolean bom;
    private final boolean readOnly;
    private final boolean welcome;
    private final boolean wiki;
    private ChoiceMenu menu;
    private boolean modified;
    private long contentVersion;
    private List<FormattedText> formattedLines = List.of();

    private static final Comparator<Entry> ENTRY_ORDER = Comparator
            .comparing((Entry entry) -> !entry.directory())
            .thenComparing(Entry::name, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(Entry::name);

    private EditorBuffer(Path path, String displayName, List<String> lines, boolean directoryListing,
                         List<Entry> entries, String lineSeparator, boolean bom) {
        this(path, displayName, lines, directoryListing, entries, lineSeparator, bom, false);
    }

    private EditorBuffer(Path path, String displayName, List<String> lines, boolean directoryListing,
                         List<Entry> entries, String lineSeparator, boolean bom, boolean readOnly) {
        this(path, displayName, lines, directoryListing, entries, lineSeparator, bom, readOnly, false);
    }

    private EditorBuffer(Path path, String displayName, List<String> lines, boolean directoryListing,
                         List<Entry> entries, String lineSeparator, boolean bom, boolean readOnly,
                         boolean welcome) {
        this(path, displayName, lines, directoryListing, entries, lineSeparator, bom, readOnly,
                welcome, false);
    }

    private EditorBuffer(Path path, String displayName, List<String> lines, boolean directoryListing,
                         List<Entry> entries, String lineSeparator, boolean bom, boolean readOnly,
                         boolean welcome, boolean wiki) {
        this.path = path;
        this.displayName = displayName;
        this.lines = new ArrayList<>(lines);
        this.directoryListing = directoryListing;
        this.entries = List.copyOf(entries);
        this.lineSeparator = lineSeparator;
        this.bom = bom;
        this.readOnly = readOnly;
        this.welcome = welcome;
        this.wiki = wiki;
    }

    public static EditorBuffer scratch() {
        return new EditorBuffer(null, "*scratch*", List.of(""), false, List.of(), "\n", false);
    }

    /** 无文件启动时的只读欢迎页，显示由字符拼成的 RedTrace 标志。 */
    public static EditorBuffer welcome(List<String> lines) {
        return new EditorBuffer(null, "*RedTrace Welcome*", lines, false, List.of(), "\n",
                false, true, true);
    }

    public boolean isWelcome() {
        return welcome;
    }

    /** 只读的内部 wiki 页面。 */
    public static EditorBuffer wiki(String displayName, String text, List<FormattedText> formattedLines) {
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(text, "text");
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        EditorBuffer buffer = new EditorBuffer(null, displayName, List.of(normalized.split("\n", -1)),
                false, List.of(), "\n", false, true, false, true);
        buffer.formattedLines = formattedLines == null ? List.of() : List.copyOf(formattedLines);
        return buffer;
    }

    public boolean isWiki() {
        return wiki;
    }

    /** 只读按钮菜单缓冲区：line(i) 是对应按钮的文本，真正的布局由渲染器负责。 */
    public static EditorBuffer menu(ChoiceMenu menu) {
        List<String> labels = menu.items().stream().map(ChoiceMenu.Item::label).toList();
        EditorBuffer buffer = new EditorBuffer(null, "*RedTrace Menu*", labels, false, List.of(),
                "\n", false, true);
        buffer.menu = menu;
        return buffer;
    }

    public boolean isMenu() {
        return menu != null;
    }

    public ChoiceMenu menu() {
        return menu;
    }

    /** 创建一个不绑定文件的只读文本缓冲区，用于模拟运行结果等程序生成的输出。 */
    public static EditorBuffer output(String displayName, String text) {
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(text, "text");
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        return new EditorBuffer(null, displayName, List.of(normalized.split("\n", -1)), false,
                List.of(), "\n", false, true);
    }

    /** 只读报告缓冲区，同时保留每行的终端样式区间。 */
    public static EditorBuffer outputFormatted(String displayName, String text, List<FormattedText> styledLines) {
        EditorBuffer buffer = output(displayName, text);
        buffer.formattedLines = styledLines == null ? List.of() : List.copyOf(styledLines);
        return buffer;
    }

    FormattedText formattedLine(int index) {
        return index >= 0 && index < formattedLines.size() ? formattedLines.get(index) : null;
    }

    public static EditorBuffer open(Path path) throws IOException {
        return open(path, false);
    }

    /** 只读地打开一个文本文件；用于不能误编辑的教程地图等。 */
    public static EditorBuffer openReadOnly(Path path) throws IOException {
        return open(path, true);
    }

    private static EditorBuffer open(Path path, boolean readOnly) throws IOException {
        Path normalized = path.toAbsolutePath().normalize();
        if (!Files.exists(normalized)) {
            throw new NoSuchFileException(normalized.toString(), null, "文件不存在");
        }
        if (Files.isDirectory(normalized)) {
            throw new IOException("这是一个目录，不是文件：" + normalized);
        }
        String content = Files.readString(normalized, StandardCharsets.UTF_8);
        boolean bom = content.startsWith("\uFEFF");
        if (bom) {
            content = content.substring(1);
        }
        String separator = detectLineSeparator(content);
        content = content.replace("\r\n", "\n").replace('\r', '\n');
        String[] split = content.split("\n", -1);
        String name = normalized.getFileName() == null ? normalized.toString() : normalized.getFileName().toString();
        return new EditorBuffer(normalized, name, List.of(split), false, List.of(), separator, bom,
                readOnly);
    }

    private static String detectLineSeparator(String content) {
        int newline = content.indexOf('\n');
        int carriageReturn = content.indexOf('\r');
        if (carriageReturn >= 0 && (newline < 0 || carriageReturn < newline)) {
            return carriageReturn + 1 < content.length() && content.charAt(carriageReturn + 1) == '\n'
                    ? "\r\n" : "\r";
        }
        return "\n";
    }

    /** 创建一个 Dired 风格的只读目录列表缓冲区。 */
    public static EditorBuffer openDirectory(Path path) throws IOException {
        Path normalized = path.toAbsolutePath().normalize();
        if (!Files.exists(normalized)) {
            throw new NoSuchFileException(normalized.toString(), null, "目录不存在");
        }
        if (!Files.isDirectory(normalized)) {
            throw new IOException("这不是目录：" + normalized);
        }

        List<Entry> entries = new ArrayList<>();
        Path parent = normalized.getParent();
        if (parent != null) {
            entries.add(new Entry("..", parent, true, true));
        }

        List<Entry> children = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(normalized)) {
            for (Path child : stream) {
                Path childName = child.getFileName();
                if (childName == null) {
                    continue;
                }
                Path absoluteChild = child.toAbsolutePath().normalize();
                children.add(new Entry(childName.toString(), absoluteChild,
                        Files.isDirectory(absoluteChild), false));
            }
        }
        children.sort(ENTRY_ORDER);
        entries.addAll(children);

        List<String> lines = new ArrayList<>(entries.size() + 2);
        lines.add("  " + normalized);
        lines.add("");
        for (Entry entry : entries) {
            if (entry.parent()) {
                lines.add("  ../");
            } else if (entry.directory()) {
                lines.add("  " + entry.name() + "/");
            } else {
                lines.add("  " + entry.name());
            }
        }

        String fileName = normalized.getFileName() == null
                ? normalized.toString()
                : normalized.getFileName().toString();
        return new EditorBuffer(normalized, fileName, lines, true, entries, "\n", false);
    }

    public Optional<Path> path() {
        return Optional.ofNullable(path);
    }

    public String displayName() {
        return displayName;
    }

    public int lineCount() {
        return lines.size();
    }

    public String line(int index) {
        return lines.get(index);
    }

    /** 当前缓冲区的完整文本，使用归一化后的 LF 换行。用于解析诊断，不改变保存格式。 */
    String content() {
        return String.join("\n", lines);
    }

    /** 每次文本修改递增；诊断缓存与运行期错误快照据此判断是否过期。 */
    long contentVersion() {
        return contentVersion;
    }

    public boolean isDirectoryListing() {
        return directoryListing;
    }

    /** 只有普通文件和 scratch 缓冲区可以编辑；Dired 目录列表和程序输出缓冲区保持只读。 */
    public boolean isEditable() {
        return !directoryListing && !readOnly;
    }

    public boolean isReadOnly() {
        return !isEditable();
    }

    /** 自上次打开/保存以来文本是否被修改。用于 mode line 的 -:**- 标记。 */
    public boolean isModified() {
        return modified;
    }

    /** 只有普通文件缓冲区且扩展名为 .mcfunction 时才允许调试操作。 */
    public boolean isMcFunction() {
        if (directoryListing || path == null) {
            return false;
        }
        return isMcFunctionPath(path);
    }

    static boolean isMcFunctionPath(Path file) {
        Path name = file.getFileName();
        return name != null && name.toString().toLowerCase(Locale.ROOT).endsWith(".mcfunction");
    }

    /** 数据包 tags 目录下的 JSON 标签文件（函数标签、实体类型标签等）启用只读 JSON 语法高亮。 */
    public boolean isTagJson() {
        if (directoryListing || path == null) return false;
        return isTagJsonPath(path);
    }

    static boolean isTagJsonPath(Path file) {
        if (file == null) return false;
        Path name = file.getFileName();
        if (name == null || !name.toString().toLowerCase(Locale.ROOT).endsWith(".json")) return false;
        for (Path part : file) {
            if (part != null && part.toString().equals("tags")) return true;
        }
        return false;
    }

    /** 目录列表中的可选项（包含合成的 ".."）；普通文件缓冲区返回空列表。 */
    public List<Entry> entries() {
        return entries;
    }

    /** 指定逻辑行对应的目录项；标题、空行或普通文件缓冲区返回空。 */
    public Optional<Entry> entryAtLine(int lineIndex) {
        if (!directoryListing || lineIndex < 2) {
            return Optional.empty();
        }
        int index = lineIndex - 2;
        return index < entries.size() ? Optional.of(entries.get(index)) : Optional.empty();
    }

    /** 打开缓冲区后首次放置光标的行：目录列表放在第一项（通常是 ".."），文本文件放在第 0 行。 */
    public int initialCursorLine() {
        return directoryListing && !entries.isEmpty() ? 2 : 0;
    }

    // ------------------------------------------------------------------
    // 基本行编辑操作（由 EmacsSession 调用，仅在可编辑缓冲区上使用）
    // ------------------------------------------------------------------

    void replaceLine(int lineIndex, String content) {
        requireEditable();
        lines.set(lineIndex, content);
        modified = true;
        contentVersion++;
    }

    void insertLine(int lineIndex, String content) {
        requireEditable();
        lines.add(lineIndex, content);
        modified = true;
        contentVersion++;
    }

    void removeLine(int lineIndex) {
        requireEditable();
        lines.remove(lineIndex);
        modified = true;
        contentVersion++;
    }

    void insertInLine(int lineIndex, int charOffset, String text) {
        requireEditable();
        String line = lines.get(lineIndex);
        lines.set(lineIndex, line.substring(0, charOffset) + text + line.substring(charOffset));
        modified = true;
        contentVersion++;
    }

    void splitLine(int lineIndex, int charOffset) {
        requireEditable();
        String line = lines.get(lineIndex);
        lines.set(lineIndex, line.substring(0, charOffset));
        lines.add(lineIndex + 1, line.substring(charOffset));
        modified = true;
        contentVersion++;
    }

    /** 用 replacement 替换从 (startLine,startOffset) 到 (endLine,endOffset) 的区域。 */
    void replaceRange(int startLine, int startOffset, int endLine, int endOffset, String replacement) {
        requireEditable();
        if (startLine < 0 || endLine >= lines.size() || endLine < startLine) {
            throw new IllegalArgumentException("无效的替换范围");
        }
        String startText = lines.get(startLine);
        String endText = lines.get(endLine);
        if (startOffset < 0 || startOffset > startText.length()
                || endOffset < 0 || endOffset > endText.length()
                || (startLine == endLine && endOffset < startOffset)) {
            throw new IllegalArgumentException("无效的替换偏移");
        }
        String prefix = startText.substring(0, startOffset);
        String suffix = endText.substring(endOffset);
        String[] parts = replacement.split("\n", -1);
        List<String> replacementLines = new ArrayList<>(parts.length);
        replacementLines.add(prefix + parts[0]);
        for (int i = 1; i < parts.length - 1; i++) {
            replacementLines.add(parts[i]);
        }
        if (parts.length == 1) {
            replacementLines.set(0, prefix + parts[0] + suffix);
        } else {
            replacementLines.add(parts[parts.length - 1] + suffix);
        }
        lines.subList(startLine, endLine + 1).clear();
        lines.addAll(startLine, replacementLines);
        modified = true;
        contentVersion++;
    }

    private void requireEditable() {
        if (!isEditable()) {
            throw new IllegalStateException("缓冲区是只读的");
        }
    }

    // ------------------------------------------------------------------
    // 保存
    // ------------------------------------------------------------------

    /** 写回当前文件路径。scratch 缓冲区没有路径时由调用方先走另存为。 */
    public void save() throws IOException {
        if (!isEditable()) {
            throw new IOException("只读缓冲区不能保存为文本文件");
        }
        if (path == null) {
            throw new IOException("缓冲区没有文件名，请先另存为");
        }
        writeTo(path);
        modified = false;
    }

    /** 以 UTF-8 写入 target，并把当前缓冲区绑定到新路径。写入成功前不会改变路径或 modified。 */
    public void saveAs(Path target) throws IOException {
        if (!isEditable()) {
            throw new IOException("只读缓冲区不能另存为文本文件");
        }
        Path normalized = target.toAbsolutePath().normalize();
        if (Files.exists(normalized) && Files.isDirectory(normalized)) {
            throw new IOException("这是一个目录，不是文件：" + normalized);
        }
        writeTo(normalized);
        path = normalized;
        displayName = normalized.getFileName() == null
                ? normalized.toString() : normalized.getFileName().toString();
        modified = false;
    }

    private void writeTo(Path target) throws IOException {
        StringBuilder content = new StringBuilder();
        if (bom) {
            content.append('\uFEFF');
        }
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                content.append(lineSeparator);
            }
            content.append(lines.get(i));
        }
        Files.writeString(target, content.toString(), StandardCharsets.UTF_8);
    }
}
