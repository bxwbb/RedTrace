package io.github.bxwbb.editor;

import io.github.bxwbb.i18n.EditorLocalization;
import io.github.bxwbb.server.MinecraftServerStatus;

import org.jline.utils.AttributedCharSequence;
import org.jline.utils.AttributedString;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 把 EmacsSession 的窗口树、各自 mode line 和全局 echo area 渲染成固定大小的屏幕。 */
public final class EmacsRenderer {

    public static final String REVERSE_VIDEO = "\u001b[7m";
    public static final String RESET = "\u001b[0m";
    static final String NORMAL_MODE_STYLE = "\u001b[48;2;137;180;250m\u001b[38;2;30;30;46m";
    static final String DEBUG_MODE_STYLE = "\u001b[48;2;166;227;161m\u001b[38;2;30;30;46m";
    static final String DIRED_MODE_STYLE = "\u001b[48;2;203;166;247m\u001b[38;2;30;30;46m";
    static final String SERVER_STATUS_INDICATOR = "▣";
    static final String SERVER_STATUS_STOPPED_STYLE = "\u001b[38;2;127;132;156m";
    static final String SERVER_STATUS_STARTING_STYLE = "\u001b[38;2;249;226;175m";
    static final String SERVER_STATUS_RUNNING_STYLE = "\u001b[38;2;166;227;161m";
    /** 相对行号栏中光标所在行的绝对行号：橙色底、白色加粗文字。 */
    static final String CURRENT_LINE_NUMBER_STYLE =
            "\u001b[1;48;2;250;179;135m\u001b[38;2;255;255;255m";
    /** 存在诊断错误的行号：红色底、白色加粗文字。 */
    static final String ERROR_LINE_NUMBER_STYLE =
            "\u001b[1;48;2;183;28;28m\u001b[38;2;255;255;255m";
    /** 非选中窗口的 mode line 不使用反显白底，改为暗灰色文字以便区分活动窗口。 */
    static final String INACTIVE_MODE_LINE_STYLE = "\u001b[38;2;127;132;156m";
    static final String SEPARATOR_STYLE = "\u001b[38;2;108;112;134m";
    /** 调试暂停时当前停止行的整行淡蓝背景（深色文字保证在浅底上可读）。 */
    static final String DEBUG_LINE_HIGHLIGHT_STYLE = "\u001b[48;2;173;216;255m\u001b[38;2;24;34;51m";
    /** 淡蓝暂停行里的函数名：同背景上用更深的青色，保证在浅底上仍清晰可辨。 */
    static final String DEBUG_FUNCTION_NAME_STYLE =
            "\u001b[1;4;48;2;173;216;255m\u001b[38;2;0;105;140m";
    /** 暂停行的其余语法高亮：保留类别，但使用浅蓝背景上更易读的深色配色。 */
    static final String DEBUG_COMMAND_STYLE =
            "\u001b[1;48;2;173;216;255m\u001b[38;2;30;64;175m";
    static final String DEBUG_KEYWORD_STYLE =
            "\u001b[48;2;173;216;255m\u001b[38;2;91;33;182m";
    private static final String DEBUG_STRING_STYLE =
            "\u001b[48;2;173;216;255m\u001b[38;2;22;101;52m";
    static final String DEBUG_NUMBER_STYLE =
            "\u001b[48;2;173;216;255m\u001b[38;2;154;52;18m";
    private static final String DEBUG_COMMENT_STYLE =
            "\u001b[48;2;173;216;255m\u001b[38;2;71;85;105m";
    private static final String DEBUG_MACRO_STYLE =
            "\u001b[30;48;2;249;226;175m";
    private static final String DEBUG_SELECTOR_STYLE =
            "\u001b[48;2;173;216;255m\u001b[38;2;15;118;110m";
    private static final String DEBUG_OBJECTIVE_STYLE =
            "\u001b[1;48;2;173;216;255m\u001b[38;2;12;74;110m";
    private static final String DEBUG_ENTITY_ID_STYLE =
            "\u001b[48;2;173;216;255m\u001b[38;2;157;23;77m";
    /** 存储树中当前选中节点的白色整行背景。 */
    static final String DEBUG_TREE_SELECTED_STYLE = "\u001b[48;2;255;255;255m\u001b[38;2;24;34;51m";
    /** 当前命令改变了该节点：未选中时整行红底白字，选中时保持白底但改为红字。 */
    static final String DEBUG_TREE_CHANGED_STYLE = "\u001b[48;2;183;28;28m\u001b[38;2;255;255;255m";
    static final String DEBUG_TREE_CHANGED_SELECTED_STYLE = "\u001b[48;2;255;255;255m\u001b[38;2;183;28;28m";
    /** execute 树中可跳转到实体条目的 UUID：沿用所在行的背景，用亮青色下划线表示超链接。 */
    static final String DEBUG_TREE_LINK_STYLE =
            "\u001b[1;4;48;2;173;216;255m\u001b[38;2;0;105;140m";
    private static final String DEBUG_TREE_SELECTED_LINK_STYLE =
            "\u001b[1;4;48;2;255;255;255m\u001b[38;2;0;105;140m";
    private static final String DEBUG_TREE_CHANGED_LINK_STYLE =
            "\u001b[1;4;48;2;183;28;28m\u001b[38;2;255;255;255m";
    private static final String DEBUG_TREE_CHANGED_SELECTED_LINK_STYLE =
            "\u001b[1;4;48;2;255;255;255m\u001b[38;2;183;28;28m";
    /** 悬停函数链接时覆盖绘制的预览小窗口。 */
    private static final String HOVER_POPUP_BORDER_STYLE =
            "\u001b[1;48;2;30;30;46m\u001b[38;2;137;180;250m";
    private static final String HOVER_POPUP_BG_STYLE = "\u001b[48;2;30;30;46m";
    private static final String HOVER_POPUP_TEXT_STYLE =
            HOVER_POPUP_BG_STYLE + "\u001b[38;2;205;214;244m";
    /** 出错行的悬浮诊断卡片；与函数预览共用深色底，但用红色边框和错误强调色区分。 */
    private static final String DIAGNOSTIC_POPUP_BORDER_STYLE =
            "\u001b[1;48;2;30;30;46m\u001b[38;2;243;139;168m";
    private static final String DIAGNOSTIC_POPUP_MESSAGE_STYLE =
            HOVER_POPUP_BG_STYLE + "\u001b[1;38;2;243;139;168m";
    private static final String DIAGNOSTIC_POPUP_SUGGESTION_STYLE =
            HOVER_POPUP_BG_STYLE + "\u001b[38;2;166;227;161m";
    private static final String DIAGNOSTIC_POPUP_HINT_STYLE =
            HOVER_POPUP_BG_STYLE + "\u001b[38;2;166;173;200m";
    private static final String DIAGNOSTIC_POPUP_CARET_STYLE =
            HOVER_POPUP_BG_STYLE + "\u001b[1;38;2;243;139;168m";
    private static final String WHITE_TEXT = "\u001b[38;2;255;255;255m";
    static final String REGION_SELECTION_BG = "\u001b[48;2;88;91;112m";
    /** 教程聚光灯：只覆盖目标区域；用亮底深字保证语法色和 mode line 的反色都能看清。 */
    static final String TUTORIAL_SPOTLIGHT_STYLE =
            "\u001b[1;48;2;250;214;120m\u001b[38;2;20;20;20m";
    /** 从教程面板指向目标区域的实心连接线；亮洋红方块，故意做得非常醒目。 */
    static final String TUTORIAL_CONNECTOR_STYLE = "\u001b[1;38;2;255;0;255m";
    static final String TUTORIAL_CONNECTOR_ENDPOINT_STYLE = "\u001b[1;38;2;255;80;80m";
    private static final String REGION_RESET_BG = "\u001b[49m";
    private static final String MENU_TITLE_STYLE = "\u001b[1;38;2;137;180;250m";
    private static final String MENU_TEXT_STYLE = "\u001b[38;2;205;214;244m";
    private static final String MENU_DIM_STYLE = "\u001b[38;2;127;132;156m";
    private static final String MENU_SELECTED_STYLE = "\u001b[1;7;38;2;255;255;255m";
    private static final String TAG_ORANGE_STYLE = "\u001b[48;2;230;126;34m" + WHITE_TEXT;
    private static final String TAG_MAGENTA_STYLE = "\u001b[48;2;194;24;150m" + WHITE_TEXT;
    private static final String TAG_DEEP_PURPLE_STYLE = "\u001b[48;2;94;53;177m" + WHITE_TEXT;
    private static final String TAG_BLUE_STYLE = "\u001b[48;2;21;101;192m" + WHITE_TEXT;
    private static final String TAG_OCHRE_STYLE = "\u001b[48;2;184;138;43m" + WHITE_TEXT;
    private static final String TAG_YELLOW_GREEN_STYLE = "\u001b[48;2;124;179;66m" + WHITE_TEXT;
    private static final String TAG_GRAY_STYLE = "\u001b[48;2;110;119;129m" + WHITE_TEXT;
    private static final String TAG_COMPOUND_STYLE =
            "\u001b[48;2;110;119;129m\u001b[38;2;255;158;64m";
    /** 当前暂停行最左侧的黄色小箭头；只画在暂停行的左侧栏。 */
    static final String DEBUG_PAUSE_ARROW = "\u001b[38;2;255;215;0m▸\u001b[0m";
    private static final int PAUSE_ARROW_WIDTH = Math.max(1, DisplayWidth.widthOf("▸"));
    private static final String PREFIX_C_X_HINT =
            "C-x- 2/3 Split o Other 0/1 Del {/} Width ^/- Height + Balance C-f Find s Save";
    private static final String PREFIX_C_C_HINT =
            "C-c-  C-r Run  s Next  i Into  n Continue  C-d Debug  t Tutorial  C-q Exit  C-g Cancel";
    private static final String PREFIX_C_C_SAVE_HINT =
            "C-c-  C-r Run  s Save  i Into  n Continue  C-d Debug  t Tutorial  C-q Exit  C-g Cancel";
    private static final String BREAKPOINT_DOT = "\u001b[38;2;243;139;168m●\u001b[0m";
    private static final int BREAKPOINT_DOT_WIDTH = Math.max(1, DisplayWidth.widthOf("●"));
    /** gutter 中的函数调用标记：这一行包含 function/execute ... run function/return run function。 */
    private static final String FUNCTION_CALL_MARKER = "\u001b[1;38;2;166;227;161mƒ\u001b[0m";
    private static final int FUNCTION_CALL_MARKER_WIDTH = Math.max(1, DisplayWidth.widthOf("ƒ"));

    /** .mcfunction 文本左侧的 gutter 宽度：暂停箭头、断点圆点和函数调用标记各占一列。 */
    public static int breakpointGutterWidth() {
        return Math.max(3, PAUSE_ARROW_WIDTH + BREAKPOINT_DOT_WIDTH + FUNCTION_CALL_MARKER_WIDTH);
    }

    private EmacsRenderer() {
    }

    public static Screen render(EmacsSession session, int rows, int columns) {
        if (rows < 3) {
            throw new IllegalArgumentException("终端至少需要 3 行");
        }
        if (columns < 1) {
            throw new IllegalArgumentException("终端至少需要 1 列");
        }
        session.resize(rows, columns);
        List<WindowLayout.Placement> placements = session.windowPlacements();
        if (placements.isEmpty()) {
            throw new IllegalStateException("窗口布局为空");
        }

        // 每个屏幕行由并列窗口的片段与它们之间的制表符分隔线组成。
        List<List<RowSegment>> windowRows = new ArrayList<>(rows - 1);
        Map<EditorWindow, Integer> bodyCursorRows = new HashMap<>();
        for (int row = 0; row < rows - 1; row++) {
            windowRows.add(new ArrayList<>());
        }
        for (WindowLayout.Placement placement : placements) {
            EditorWindow window = placement.window();
            int gutterWidth = totalGutterWidth(window);
            int textColumns = Math.max(1, placement.columns() - gutterWidth);
            int contentRows = placement.rows() - 1;
            Body body = renderWindowBody(session, window, contentRows, gutterWidth, textColumns,
                    placement.columns());
            List<String> bodyRows = body.rows();
            bodyCursorRows.put(window, body.cursorRow());
            for (int localRow = 0; localRow < contentRows; localRow++) {
                windowRows.get(placement.row() + localRow).add(new RowSegment(
                        placement.column(), placement.columns(), bodyRows.get(localRow)));
            }
            String modeLine = buildModeLine(session, window, placement.columns(), contentRows);
            String modeBadgeKind = window.buffer.isDirectoryListing()
                    ? "DIRED" : session.isDebugMode() ? "DEBUG" : "NORMAL";
            windowRows.get(placement.row() + contentRows).add(new RowSegment(
                    placement.column(), placement.columns(), styleModeLine(
                    modeLine, session.modeBadge(window), window == session.selectedWindow(), modeBadgeKind,
                    session.minecraftServerStatus())));
        }

        boolean[][] verticalLines = new boolean[rows - 1][columns];
        boolean[][] horizontalLines = new boolean[rows - 1][columns];
        for (WindowLayout.Separator separator : session.windowSeparators()) {
            if (separator.vertical()) {
                for (int r = separator.row(); r < separator.row() + separator.length(); r++) {
                    if (r >= 0 && r < rows - 1 && separator.column() >= 0 && separator.column() < columns) {
                        verticalLines[r][separator.column()] = true;
                    }
                }
            } else {
                for (int c = separator.column(); c < separator.column() + separator.length(); c++) {
                    if (separator.row() >= 0 && separator.row() < rows - 1 && c >= 0 && c < columns) {
                        horizontalLines[separator.row()][c] = true;
                    }
                }
            }
        }

        List<String> lines = new ArrayList<>(rows);
        for (int row = 0; row < rows - 1; row++) {
            lines.add(composeWindowRow(windowRows.get(row), verticalLines, horizontalLines,
                    row, rows - 1, columns));
        }

        int cursorRow;
        int cursorColumn;
        if (session.mode() == EmacsSession.InputMode.MINIBUFFER) {
            EchoResult echo = renderMinibuffer(session, columns);
            lines.add(echo.text());
            applyTutorialSpotlight(session, lines, placements, rows, columns);
            cursorRow = rows - 1;
            cursorColumn = Math.max(0, Math.min(columns - 1, echo.cursorColumn()));
        } else {
            String echoText = switch (session.mode()) {
                case PREFIX_C_X -> EditorLocalization.t(PREFIX_C_X_HINT);
                case PREFIX_C_C -> EditorLocalization.t(
                        session.isDebugMode() ? PREFIX_C_C_HINT : PREFIX_C_C_SAVE_HINT);
                default -> DisplayWidth.sanitizeSingleLine(session.message());
            };
            lines.add(DisplayWidth.renderRange(echoText, 0, columns));
            applyTutorialSpotlight(session, lines, placements, rows, columns);

            WindowLayout.Placement selectedPlacement = placements.stream()
                    .filter(placement -> placement.window() == session.selectedWindow())
                    .findFirst().orElse(placements.getFirst());
            EditorWindow selected = selectedPlacement.window();
            int gutterWidth = totalGutterWidth(selected);
            int contentRows = Math.max(1, selectedPlacement.rows() - 1);
            int displayRowOffset = bodyCursorRows.getOrDefault(selected, session.debugDisplayRowOffset(selected));
            cursorRow = selectedPlacement.row()
                    + Math.max(0, Math.min(contentRows - 1, displayRowOffset));
            String selectedLine = selected.buffer.line(selected.lineIndex);
            int wrapColumn = selected.buffer.isMenu()
                    ? menuCursorColumn(selected.buffer.menu(), selectedPlacement.columns())
                    : selected.buffer.isWelcome()
                    ? DisplayWidth.columnAt(selectedLine, selected.charOffset)
                    : wrappedCursorColumn(selectedLine, selected.charOffset,
                            Math.max(1, selectedPlacement.columns() - gutterWidth));
            int absoluteColumn = selectedPlacement.column() + gutterWidth + wrapColumn;
            cursorColumn = Math.max(selectedPlacement.column(),
                    Math.min(selectedPlacement.column() + selectedPlacement.columns() - 1, absoluteColumn));
            int selectedTextColumns = Math.max(1, selectedPlacement.columns() - gutterWidth);
            applyRegionHighlight(session, lines, selectedPlacement, gutterWidth, contentRows,
                    selectedTextColumns, rows, columns);
            applyHoverPreview(session, lines, cursorRow, cursorColumn, rows, columns);
            applyDiagnosticCard(session, lines, cursorRow, cursorColumn, rows, columns);
        }

        return new Screen(lines, cursorRow, cursorColumn);
    }

    /** 在当前教程步骤所属的屏幕区域上覆盖聚光灯；只改渲染结果，不改变光标或缓冲区。 */
    private static void applyTutorialSpotlight(EmacsSession session, List<String> lines,
                                               List<WindowLayout.Placement> placements,
                                               int rows, int columns) {
        EmacsSession.TutorialSpotlight target = session.tutorialSpotlight();
        if (target == null || target == EmacsSession.TutorialSpotlight.NONE) {
            return;
        }
        int startRow;
        int endRow;
        int startColumn;
        int endColumn;
        if (target == EmacsSession.TutorialSpotlight.ECHO_AREA) {
            startRow = rows - 1;
            endRow = rows;
            startColumn = 0;
            endColumn = columns;
        } else if (target == EmacsSession.TutorialSpotlight.MODE_LINE) {
            WindowLayout.Placement placement = placementFor(placements, session.tutorialSourceWindow());
            if (placement == null) {
                return;
            }
            startRow = placement.row() + placement.rows() - 1;
            endRow = startRow + 1;
            startColumn = placement.column();
            endColumn = placement.column() + placement.columns();
        } else {
            EditorWindow window = switch (target) {
                case FILE_WINDOW -> session.tutorialSourceWindow();
                case TUTORIAL_PANEL -> session.tutorialGuideWindow();
                case OUTPUT_WINDOW -> session.tutorialOutputWindow();
                default -> null;
            };
            WindowLayout.Placement placement = placementFor(placements, window);
            if (placement == null) {
                return;
            }
            startRow = placement.row();
            endRow = placement.row() + placement.rows() - 1;
            startColumn = placement.column();
            endColumn = placement.column() + placement.columns();
        }
        startRow = Math.max(0, startRow);
        endRow = Math.min(lines.size(), endRow);
        startColumn = Math.max(0, Math.min(columns, startColumn));
        endColumn = Math.max(startColumn, Math.min(columns, endColumn));
        if (endColumn <= startColumn) {
            return;
        }
        for (int row = startRow; row < endRow; row++) {
            lines.set(row, overlayTutorialRegion(lines.get(row), startColumn, endColumn));
        }
        if (target == EmacsSession.TutorialSpotlight.MODE_LINE
                || target == EmacsSession.TutorialSpotlight.ECHO_AREA) {
            WindowLayout.Placement source = placementFor(placements, session.tutorialSourceWindow());
            int targetRow = target == EmacsSession.TutorialSpotlight.MODE_LINE ? startRow : rows - 1;
            int targetColumn;
            if (target == EmacsSession.TutorialSpotlight.MODE_LINE) {
                targetColumn = startColumn + Math.max(0, endColumn - startColumn - 1) / 2;
            } else if (source != null) {
                targetColumn = source.column() + Math.max(0, source.columns() - 1) / 2;
            } else {
                targetColumn = Math.max(0, columns / 2);
            }
            WindowLayout.Placement guide = placementFor(placements, session.tutorialGuideWindow());
            int anchorRow = guide != null
                    ? guide.row() + Math.min(2, Math.max(0, guide.rows() - 2)) : 0;
            int anchorColumn = guide != null
                    ? Math.max(0, guide.column() - 1) : Math.max(0, columns - 1);
            drawTutorialConnector(lines, anchorRow, anchorColumn, targetRow, targetColumn, rows, columns);
        }
    }

    private static WindowLayout.Placement placementFor(List<WindowLayout.Placement> placements,
                                                       EditorWindow window) {
        if (window == null) {
            return null;
        }
        for (WindowLayout.Placement placement : placements) {
            if (placement.window() == window) {
                return placement;
            }
        }
        return null;
    }

    /** 覆盖目标列范围；范围内统一为亮底深字，范围外原样保留。 */
    private static String overlayTutorialRegion(String ansi, int startColumn, int endColumn) {
        AttributedString original = AttributedString.fromAnsi(ansi);
        int totalColumns = original.columnLength();
        int start = Math.max(0, Math.min(startColumn, totalColumns));
        int end = Math.max(start, Math.min(endColumn, totalColumns));
        if (end <= start) {
            return ansi;
        }
        AttributedString region = original.columnSubSequence(start, end);
        String plain = AttributedString.stripAnsi(
                region.toAnsi(0x1000000, AttributedCharSequence.ForceMode.None));
        String overlay = TUTORIAL_SPOTLIGHT_STYLE + plain + RESET;
        return overlayRow(ansi, start, overlay, end - start);
    }

    /**
     * 用实心方块从教程面板拉一条折线到目标：先在上方横向到目标列，再垂直向下，
     * 最后在目标行的目标列放一个圆点。连接线故意覆盖沿途内容，因为它只是临时的教程指示层。
     */
    private static void drawTutorialConnector(List<String> lines, int anchorRow, int anchorColumn,
                                              int targetRow, int targetColumn, int rows, int columns) {
        if (lines.isEmpty() || columns <= 0) {
            return;
        }
        int lastRow = lines.size() - 1;
        anchorRow = Math.max(0, Math.min(lastRow, anchorRow));
        targetRow = Math.max(0, Math.min(lastRow, targetRow));
        anchorColumn = Math.max(0, Math.min(columns - 1, anchorColumn));
        targetColumn = Math.max(0, Math.min(columns - 1, targetColumn));
        int left = Math.min(anchorColumn, targetColumn);
        int right = Math.max(anchorColumn, targetColumn);
        String horizontal = "█".repeat(right - left + 1);
        lines.set(anchorRow, overlayRow(lines.get(anchorRow), left,
                TUTORIAL_CONNECTOR_STYLE + horizontal + RESET, right - left + 1));
        int verticalWidth = Math.min(2, columns - targetColumn);
        if (verticalWidth > 0 && targetRow > anchorRow) {
            String vertical = "█".repeat(verticalWidth);
            for (int row = anchorRow; row < targetRow; row++) {
                lines.set(row, overlayRow(lines.get(row), targetColumn,
                        TUTORIAL_CONNECTOR_STYLE + vertical + RESET, verticalWidth));
            }
        }
        lines.set(targetRow, overlayRow(lines.get(targetRow), targetColumn,
                TUTORIAL_CONNECTOR_ENDPOINT_STYLE + "●" + RESET, 1));
    }

    /**
     * 给 mark 到光标之间的 region 覆盖选中背景。
     * 只改渲染后的 ANSI 字符串，不改缓冲区；支持只读输出、软换行和多行 region。
     */
    private static void applyRegionHighlight(EmacsSession session, List<String> lines,
                                             WindowLayout.Placement placement, int gutterWidth,
                                             int contentRows, int textColumns, int rows, int columns) {
        EmacsSession.Region region = session.activeRegion();
        if (region == null) return;
        EditorWindow window = placement.window();
        EditorBuffer buffer = window.buffer;
        int baseColumn = placement.column() + gutterWidth;
        int maxColumn = Math.min(columns, placement.column() + placement.columns());
        int localRow = 0;
        int bufferLine = window.topLine;
        while (localRow < contentRows && bufferLine < buffer.lineCount()) {
            String text = buffer.line(bufferLine);
            List<WrapSegment> segments = segmentsFor(window, text, textColumns);
            int visibleSegments = 0;
            boolean onRegionLine = bufferLine >= region.startLine() && bufferLine <= region.endLine();
            int selectedStart = onRegionLine
                    ? (bufferLine == region.startLine() ? region.startOffset() : 0) : 0;
            int selectedEnd = onRegionLine
                    ? (bufferLine == region.endLine() ? region.endOffset() : text.length()) : 0;
            boolean newlineSelected = onRegionLine && bufferLine < region.endLine();
            for (int segmentIndex = 0; segmentIndex < segments.size() && localRow < contentRows; segmentIndex++) {
                WrapSegment segment = segments.get(segmentIndex);
                if (onRegionLine) {
                    int from = Math.max(selectedStart, segment.start());
                    int to = Math.min(selectedEnd, segment.end());
                    String segmentText = text.substring(segment.start(), segment.end());
                    boolean endsAtLineEndSelected = newlineSelected
                            && selectedEnd == text.length() && segment.end() == text.length();
                    int colStart = -1;
                    int colEnd = -1;
                    if (from < to) {
                        colStart = DisplayWidth.columnAt(segmentText, from - segment.start());
                        colEnd = DisplayWidth.columnAt(segmentText, to - segment.start());
                    } else if (endsAtLineEndSelected && from == text.length()) {
                        // 选区只包含行尾换行符时，至少标出文本末尾的一个格子。
                        colStart = DisplayWidth.columnAt(segmentText, segmentText.length());
                        colEnd = colStart;
                    }
                    if (colStart >= 0) {
                        if (endsAtLineEndSelected) colEnd = Math.min(textColumns, colEnd + 1);
                        colStart = Math.max(0, Math.min(textColumns, colStart));
                        colEnd = Math.max(0, Math.min(textColumns, colEnd));
                        if (colEnd > colStart) {
                            int screenRow = placement.row() + localRow;
                            if (screenRow >= 0 && screenRow < lines.size() - 1) {
                                int screenStart = Math.max(placement.column(), baseColumn + colStart);
                                int screenEnd = Math.min(maxColumn, baseColumn + colEnd);
                                if (screenEnd > screenStart) {
                                    lines.set(screenRow, highlightScreenColumns(
                                            lines.get(screenRow), screenStart, screenEnd));
                                }
                            }
                        }
                    }
                }
                localRow++;
                visibleSegments++;
            }
            if (visibleSegments < segments.size() || localRow >= contentRows) {
                bufferLine++;
                continue;
            }
            // 调试摘要和 storage 树也占视觉行；与 renderWindowBody 的行数保持一致。
            List<String> summary = session.debugInlineSummaryLines(window, bufferLine);
            if (!summary.isEmpty()) {
                if (localRow < contentRows) localRow++;
                for (int i = 0; i < summary.size(); i++) {
                    if (localRow < contentRows) localRow++;
                }
                if (localRow < contentRows) localRow++;
            }
            List<DebugStorageTree.Row> treeRows = session.debugStorageTreeRows(window, bufferLine);
            if (!treeRows.isEmpty()) {
                if (localRow < contentRows) localRow++;
                int treeCount = 0;
                while (treeCount < treeRows.size() && localRow < contentRows) {
                    localRow++;
                    treeCount++;
                }
            }
            bufferLine++;
        }
    }

    /**
     * 在已渲染 ANSI 行上给 [startColumn,endColumn) 显示列叠加选中背景。
     * 保留原有前景/语法颜色；选区中的 SGR 序列（包括 reset）后重新压入选区背景。
     */
    private static String highlightScreenColumns(String ansi, int startColumn, int endColumn) {
        if (startColumn >= endColumn) return ansi;
        StringBuilder out = new StringBuilder(ansi.length() + 64);
        int column = 0;
        int index = 0;
        boolean inside = false;
        while (index < ansi.length()) {
            char current = ansi.charAt(index);
            if (current == '\u001b') {
                int end = index + 1;
                if (end < ansi.length() && ansi.charAt(end) == '[') {
                    end++;
                    while (end < ansi.length()
                            && !(ansi.charAt(end) >= '@' && ansi.charAt(end) <= '~')) end++;
                    if (end < ansi.length()) end++;
                } else if (end < ansi.length() && ansi.charAt(end) == ']') {
                    end++;
                    while (end < ansi.length()) {
                        if (ansi.charAt(end) == '\u0007') {
                            end++;
                            break;
                        }
                        if (ansi.charAt(end) == '\u001b' && end + 1 < ansi.length()
                                && ansi.charAt(end + 1) == '\\') {
                            end += 2;
                            break;
                        }
                        end++;
                    }
                } else if (end < ansi.length()) {
                    end++;
                }
                out.append(ansi, index, end);
                if (inside) out.append(REGION_SELECTION_BG);
                index = end;
                continue;
            }
            int codePoint = ansi.codePointAt(index);
            int charCount = Character.charCount(codePoint);
            String glyph = new String(Character.toChars(codePoint));
            int width = Math.max(0, DisplayWidth.widthOf(glyph));
            boolean selected = column >= startColumn && column < endColumn;
            if (selected) {
                if (!inside) {
                    out.append(REGION_SELECTION_BG);
                    inside = true;
                }
            } else if (inside) {
                out.append(REGION_RESET_BG);
                inside = false;
            }
            out.append(glyph);
            column += width;
            index += charCount;
        }
        if (inside) out.append(REGION_RESET_BG);
        return out.toString();
    }

    /** 在光标所在行下方覆盖绘制函数目标文件的前几行；预览属于渲染层，不改动实际缓冲区或光标。 */
    private static void applyHoverPreview(EmacsSession session, List<String> lines,
                                          int cursorRow, int cursorColumn, int rows, int columns) {
        EmacsSession.HoverPreview preview = session.hoverPreview();
        if (preview == null) return;
        int top = cursorRow + 1;
        int availableRows = (rows - 1) - top;
        if (availableRows < 3) return;
        // 标题两侧留出基本边距，并至少保留两格横线，避免标题紧贴右上角。
        int naturalWidth = DisplayWidth.widthOf(DisplayWidth.sanitizeSingleLine(preview.token())) + 7;
        for (String text : preview.lines()) {
            naturalWidth = Math.max(naturalWidth,
                    DisplayWidth.widthOf(DisplayWidth.sanitizeSingleLine(text)) + 4);
        }
        int width = Math.min(Math.max(16, naturalWidth), columns);
        if (width < 16) return;
        int height = Math.min(Math.max(3, preview.lines().size() + 2), availableRows);
        int left = Math.max(0, Math.min(cursorColumn, columns - width));
        List<String> popup = buildHoverPopup(preview, width, height);
        for (int row = 0; row < popup.size(); row++) {
            int screenRow = top + row;
            if (screenRow < 0 || screenRow >= rows - 1) break;
            lines.set(screenRow, overlayRow(lines.get(screenRow), left, popup.get(row), width));
        }
    }

    private static List<String> buildHoverPopup(EmacsSession.HoverPreview preview, int width, int height) {
        List<String> popup = new ArrayList<>();
        // fitWidth 会把短标题补满空格；这里只借用它做截断，去掉尾部填充后再用横线补齐到右边框。
        String title = DisplayWidth.fitWidth(DisplayWidth.sanitizeSingleLine(preview.token()), Math.max(0, width - 5))
                .stripTrailing();
        int titleWidth = DisplayWidth.widthOf(title);
        String topBorder = "┌─ " + title + " " + "─".repeat(Math.max(0, width - 5 - titleWidth)) + "┐";
        popup.add(HOVER_POPUP_BORDER_STYLE + topBorder + RESET);
        int contentRows = height - 2;
        for (int i = 0; i < contentRows; i++) {
            String text = i < preview.lines().size() ? preview.lines().get(i) : "";
            if (i == 0 && preview.lines().isEmpty()) text = EditorLocalization.t("(empty)");
            String safe = DisplayWidth.sanitizeSingleLine(text);
            int[] styles = hoverContentStyles(preview.target(), safe);
            String fitted = DisplayWidth.renderRange(safe, 0, Math.max(0, width - 4), styles);
            if (styles != null) {
                // DisplayWidth 的每种样式都以 reset 开头；补回预览窗底色，语法颜色之外仍保持弹窗背景。
                fitted = fitted.replace("\u001b[0m", "\u001b[0m" + HOVER_POPUP_BG_STYLE);
            }
            popup.add(HOVER_POPUP_TEXT_STYLE + "│ " + fitted + " │" + RESET);
        }
        popup.add(HOVER_POPUP_BORDER_STYLE + "└" + "─".repeat(Math.max(0, width - 2)) + "┘" + RESET);
        return popup;
    }

    private static int[] hoverContentStyles(Path target, String text) {
        if (target == null) return null;
        Path name = target.getFileName();
        String fileName = name == null ? "" : name.toString().toLowerCase(java.util.Locale.ROOT);
        if (fileName.endsWith(".mcfunction")) return McFunctionHighlighter.highlight(text);
        if (EditorBuffer.isTagJsonPath(target)) return JsonTagHighlighter.highlight(text);
        return null;
    }

    /** 在光标行附近覆盖绘制诊断卡片；卡片内容不占用缓冲区文本或光标列。 */
    private static void applyDiagnosticCard(EmacsSession session, List<String> lines,
                                             int cursorRow, int cursorColumn, int rows, int columns) {
        EditorDiagnostic diagnostic = session.diagnosticCard();
        if (diagnostic == null || columns < 4 || rows < 4) return;
        String title = diagnosticTitle(diagnostic);
        String footer = EditorLocalization.t("Esc close");
        int naturalWidth = diagnosticNaturalWidth(diagnostic, title, footer);
        int width = Math.min(columns, Math.min(100, Math.max(24, naturalWidth)));
        if (width < 4) return;
        int contentWidth = width - 4;
        List<String> body = buildDiagnosticBody(diagnostic, contentWidth);
        int bodyRows = rows - 1;
        int maxContentRows = Math.max(1, bodyRows - 2);
        if (body.size() > maxContentRows) {
            body = new ArrayList<>(body.subList(0, maxContentRows));
            body.set(body.size() - 1,
                    DIAGNOSTIC_POPUP_HINT_STYLE + DisplayWidth.fitWidth("...", contentWidth));
        }
        int height = body.size() + 2;
        if (height > bodyRows) return;
        int top = cursorRow + 1;
        if (top + height > bodyRows) {
            int above = cursorRow - height;
            top = above >= 0 ? above : Math.max(0, bodyRows - height);
        }
        top = Math.max(0, Math.min(top, bodyRows - height));
        List<String> popup = buildDiagnosticPopup(title, body, footer, width);
        int left = Math.max(0, Math.min(cursorColumn, columns - width));
        for (int row = 0; row < popup.size(); row++) {
            int screenRow = top + row;
            if (screenRow < 0 || screenRow >= bodyRows) break;
            lines.set(screenRow, overlayRow(lines.get(screenRow), left, popup.get(row), width));
        }
    }

    private static int diagnosticNaturalWidth(EditorDiagnostic diagnostic, String title, String footer) {
        int width = Math.max(DisplayWidth.widthOf(title) + 5, DisplayWidth.widthOf(footer) + 5);
        width = Math.max(width, DisplayWidth.widthOf(diagnostic.command()) + 4);
        for (String text : Arrays.asList(diagnostic.message(), diagnostic.suggestion(), diagnostic.hint())) {
            if (text != null) {
                width = Math.max(width,
                        DisplayWidth.widthOf(DisplayWidth.sanitizeSingleLine(text)) + 4);
            }
        }
        return width;
    }

    private static List<String> buildDiagnosticBody(EditorDiagnostic diagnostic, int contentWidth) {
        List<String> rows = new ArrayList<>();
        String command = diagnostic.command();
        List<WrapSegment> segments = wrapSegments(command, contentWidth);
        int[] styles = McFunctionHighlighter.highlight(command);
        int caretColumn = diagnostic.column() > 0
                ? DisplayWidth.columnAt(command,
                charOffsetForDiagnosticColumn(command, diagnostic.column())) : -1;
        int caretSegment = -1;
        if (caretColumn >= 0) {
            for (int i = 0; i < segments.size(); i++) {
                WrapSegment segment = segments.get(i);
                int endColumn = DisplayWidth.columnAt(command, segment.end());
                if (caretColumn < endColumn || i == segments.size() - 1) {
                    caretSegment = i;
                    break;
                }
            }
        }
        for (int i = 0; i < segments.size(); i++) {
            WrapSegment segment = segments.get(i);
            int startColumn = DisplayWidth.columnAt(command, segment.start());
            String rendered = DisplayWidth.renderRange(command, startColumn, contentWidth, styles)
                    .replace(RESET, RESET + HOVER_POPUP_BG_STYLE);
            rows.add(HOVER_POPUP_TEXT_STYLE + rendered);
            if (i == caretSegment) {
                int offset = Math.max(0, Math.min(contentWidth - 1, caretColumn - startColumn));
                rows.add(DIAGNOSTIC_POPUP_CARET_STYLE
                        + DisplayWidth.fitWidth(" ".repeat(offset) + "^", contentWidth));
            }
        }
        appendDiagnosticText(rows, diagnostic.message(), DIAGNOSTIC_POPUP_MESSAGE_STYLE, contentWidth);
        appendDiagnosticText(rows, diagnostic.suggestion(), DIAGNOSTIC_POPUP_SUGGESTION_STYLE,
                contentWidth);
        appendDiagnosticText(rows, diagnostic.hint(), DIAGNOSTIC_POPUP_HINT_STYLE, contentWidth);
        return rows;
    }

    private static void appendDiagnosticText(List<String> rows, String text, String style,
                                             int contentWidth) {
        if (text == null || text.isBlank()) return;
        String safe = DisplayWidth.sanitizeSingleLine(text);
        for (WrapSegment segment : wrapSegments(safe, contentWidth)) {
            String piece = safe.substring(segment.start(), segment.end());
            rows.add(style + DisplayWidth.renderRange(piece, 0, contentWidth));
        }
    }

    private static int charOffsetForDiagnosticColumn(String line, int column) {
        int target = Math.max(0, column - 1);
        int index = 0;
        int seen = 0;
        while (index < line.length() && seen < target) {
            index += Character.charCount(line.codePointAt(index));
            seen++;
        }
        return index;
    }

    private static String diagnosticTitle(EditorDiagnostic diagnostic) {
        String kind = switch (diagnostic.kind()) {
            case PARSE_ERROR -> EditorLocalization.t("Parse error");
            case INVALID_ARGUMENT -> EditorLocalization.t("Invalid argument");
            case UNSUPPORTED -> EditorLocalization.t("Not supported");
            case RUNTIME_ERROR -> EditorLocalization.t("Runtime error");
        };
        return diagnostic.column() > 0
                ? EditorLocalization.t("Line %d, column %d · %s",
                diagnostic.line(), diagnostic.column(), kind)
                : EditorLocalization.t("Line %d · %s", diagnostic.line(), kind);
    }

    private static List<String> buildDiagnosticPopup(String title, List<String> body, String footer,
                                                      int width) {
        List<String> popup = new ArrayList<>();
        String fittedTitle = DisplayWidth.fitWidth(title, Math.max(0, width - 5)).stripTrailing();
        String topBorder = "┌─ " + fittedTitle + " "
                + "─".repeat(Math.max(0, width - 5 - DisplayWidth.widthOf(fittedTitle))) + "┐";
        popup.add(DIAGNOSTIC_POPUP_BORDER_STYLE + topBorder + RESET);
        for (String row : body) {
            popup.add(HOVER_POPUP_TEXT_STYLE + "│ " + row + RESET + " │" + RESET);
        }
        String fittedFooter = DisplayWidth.fitWidth(footer, Math.max(0, width - 5)).stripTrailing();
        String bottomBorder = "└─ " + fittedFooter + " "
                + "─".repeat(Math.max(0, width - 5 - DisplayWidth.widthOf(fittedFooter))) + "┘";
        popup.add(DIAGNOSTIC_POPUP_BORDER_STYLE + bottomBorder + RESET);
        return popup;
    }

    private static String overlayRow(String originalAnsi, int left, String overlayAnsi, int width) {
        AttributedString original = AttributedString.fromAnsi(originalAnsi);
        int totalColumns = original.columnLength();
        int prefixEnd = Math.max(0, Math.min(left, totalColumns));
        int suffixStart = Math.max(prefixEnd, Math.min(left + width, totalColumns));
        String prefix = original.columnSubSequence(0, prefixEnd)
                .toAnsi(0x1000000, AttributedCharSequence.ForceMode.None);
        String suffix = original.columnSubSequence(suffixStart, totalColumns)
                .toAnsi(0x1000000, AttributedCharSequence.ForceMode.None);
        return prefix + RESET + overlayAnsi + RESET + suffix;
    }

    private record Body(List<String> rows, int cursorRow) {
    }

    private record WrapSegment(int start, int end) {
    }

private static int lineNumberFieldWidth(EditorWindow window) {
        if (window.buffer.isDirectoryListing() || window.buffer.isWelcome() || window.buffer.isMenu()) {
            return 0;
        }
        int digits = Integer.toString(Math.max(1, window.buffer.lineCount())).length();
        return Math.max(3, digits) + 1;
    }

    private static int markerGutterWidth(EditorWindow window) {
        return window.buffer.isMcFunction() ? breakpointGutterWidth() : 0;
    }

    static int totalGutterWidth(EditorWindow window) {
        return lineNumberFieldWidth(window) + markerGutterWidth(window);
    }

    /** 某逻辑源码行在软换行后占用的基础视觉行数（不含调试摘要/树）。 */
    static int wrappedRowCount(EditorWindow window, int lineIndex) {
        if (window.buffer.isWelcome() || window.buffer.isMenu()) return 1;
        // viewportColumns 已扣除 .mcfunction 的断点/标记栏，这里只需再扣除行号栏。
        int textColumns = Math.max(1, window.viewportColumns - lineNumberFieldWidth(window));
        return wrapSegments(window.buffer.line(lineIndex), textColumns).size();
    }

    /** 欢迎页的字符画按逻辑行裁剪显示，不做软换行，避免破坏图案。 */
    private static List<WrapSegment> segmentsFor(EditorWindow window, String text, int textColumns) {
        if (window.buffer.isWelcome() || window.buffer.isMenu()) {
            return List.of(new WrapSegment(0, text.length()));
        }
        return wrapSegments(text, textColumns);
    }

    private static int menuCursorColumn(ChoiceMenu menu, int columns) {
        int maxLabel = menu.items().stream().mapToInt(item -> DisplayWidth.widthOf(item.label())).max().orElse(0);
        int buttonWidth = maxLabel + 6; // "> " + "[ " + label + " ]"
        return Math.max(0, (columns - buttonWidth) / 2) + 2;
    }

    private static String menuRow(String plain, String style, int columns) {
        int width = DisplayWidth.widthOf(plain);
        if (width > columns) return DisplayWidth.renderRange(plain, 0, columns);
        int left = Math.max(0, (columns - width) / 2);
        return " ".repeat(left) + style + plain + RESET + " ".repeat(columns - width - left);
    }

    private static boolean menuShowsArtwork(ChoiceMenu menu, int contentRows) {
        List<String> art = menu.artwork();
        // 字符画 + 副标题/分隔线/空行共 4 行 + 至少 1 个按钮 + 底部空行/提示 2 行。
        return !art.isEmpty() && contentRows >= art.size() + 7;
    }

    static int menuItemSlots(ChoiceMenu menu, int contentRows) {
        int headerRows = menuShowsArtwork(menu, contentRows) ? menu.artwork().size() + 4 : 5;
        return Math.max(1, contentRows - headerRows - 2);
    }

    private static String menuArtworkRow(String plain, int blockWidth, int columns) {
        int width = DisplayWidth.widthOf(plain);
        if (blockWidth > columns) return DisplayWidth.renderRange(plain, 0, columns);
        int left = Math.max(0, (columns - blockWidth) / 2);
        return " ".repeat(left) + MENU_TITLE_STYLE + plain + RESET + " ".repeat(columns - left - width);
    }

    /** 一列居中的字符按钮菜单；上下选择由模型状态决定，窗口滚动用 topLine 表示首个可见按钮。 */
    private static Body renderMenuBody(EditorWindow window, int contentRows, int totalColumns) {
        ChoiceMenu menu = window.buffer.menu();
        int maxLabel = menu.items().stream().mapToInt(item -> DisplayWidth.widthOf(item.label())).max().orElse(0);
        boolean showArtwork = menuShowsArtwork(menu, contentRows);
        int headerRows = showArtwork ? menu.artwork().size() + 4 : 5;
        int itemSlots = menuItemSlots(menu, contentRows);
        int first = Math.max(0, Math.min(window.topLine, Math.max(0, menu.items().size() - itemSlots)));
        int visible = Math.min(itemSlots, menu.items().size() - first);
        int totalRows = headerRows + visible + 2;
        int topPad = first == 0 && totalRows <= contentRows ? (contentRows - totalRows) / 2 : 0;
        List<String> rows = new ArrayList<>(contentRows);
        for (int i = 0; i < topPad && rows.size() < contentRows; i++) {
            rows.add(" ".repeat(totalColumns));
        }
        if (showArtwork) {
            List<String> artwork = menu.artwork();
            int blockWidth = artwork.stream().mapToInt(DisplayWidth::widthOf).max().orElse(1);
            for (String line : artwork) {
                if (rows.size() >= contentRows) break;
                rows.add(menuArtworkRow(line, blockWidth, totalColumns));
            }
        } else if (rows.size() < contentRows) {
            rows.add(menuRow(menu.title(), MENU_TITLE_STYLE, totalColumns));
        }
        if (rows.size() < contentRows) rows.add(menuRow(menu.subtitle(), MENU_DIM_STYLE, totalColumns));
        if (rows.size() < contentRows) rows.add(" ".repeat(totalColumns));
        if (rows.size() < contentRows) {
            rows.add(menuRow("─".repeat(Math.min(totalColumns, Math.max(18, maxLabel + 10))),
                    MENU_DIM_STYLE, totalColumns));
        }
        if (rows.size() < contentRows) rows.add(" ".repeat(totalColumns));
        for (int index = first; index < first + visible && rows.size() < contentRows; index++) {
            ChoiceMenu.Item item = menu.items().get(index);
            boolean selected = index == menu.selectedIndex();
            String marker = selected ? "> " : "  ";
            String padded = item.label() + " ".repeat(Math.max(0, maxLabel - DisplayWidth.widthOf(item.label())));
            String plain = marker + "[ " + padded + " ]";
            rows.add(menuRow(plain, selected ? MENU_SELECTED_STYLE : MENU_TEXT_STYLE, totalColumns));
        }
        if (rows.size() < contentRows) rows.add(" ".repeat(totalColumns));
        if (rows.size() < contentRows) rows.add(menuRow(menu.hint(), MENU_DIM_STYLE, totalColumns));
        while (rows.size() < contentRows) rows.add(" ".repeat(totalColumns));
        int selectedRow = Math.max(0, Math.min(contentRows - 1,
                topPad + headerRows + menu.selectedIndex() - first));
        return new Body(rows.size() == contentRows ? rows : new ArrayList<>(rows.subList(0, contentRows)),
                selectedRow);
    }

    /** 按显示宽度软换行；返回的区间是 UTF-16 下标，空行也占一个视觉行。 */
    private static List<WrapSegment> wrapSegments(String text, int textColumns) {
        if (text.isEmpty()) {
            return List.of(new WrapSegment(0, 0));
        }
        List<WrapSegment> result = new ArrayList<>();
        List<DisplayWidth.Glyph> glyphs = DisplayWidth.layout(text);
        int index = 0;
        while (index < glyphs.size()) {
            int start = index;
            int width = 0;
            while (index < glyphs.size()) {
                int glyphWidth = Math.max(1, glyphs.get(index).width());
                if (index > start && width + glyphWidth > textColumns) {
                    break;
                }
                width += glyphWidth;
                index++;
            }
            int startOffset = glyphs.get(start).sourceOffset();
            int endOffset = index < glyphs.size()
                    ? glyphs.get(index).sourceOffset() : text.length();
            result.add(new WrapSegment(startOffset, Math.max(startOffset, endOffset)));
        }
        return result;
    }

    private static int cursorWrapRow(EditorWindow window, int textColumns) {
        List<WrapSegment> segments = segmentsFor(window, window.buffer.line(window.lineIndex), textColumns);
        for (int i = 0; i < segments.size(); i++) {
            if (window.charOffset < segments.get(i).end() || i == segments.size() - 1) {
                return i;
            }
        }
        return 0;
    }

    private static int wrappedCursorColumn(String text, int charOffset, int textColumns) {
        List<WrapSegment> segments = wrapSegments(text, textColumns);
        for (WrapSegment segment : segments) {
            if (charOffset <= segment.end() || segment == segments.getLast()) {
                int within = Math.max(segment.start(), Math.min(charOffset, segment.end()));
                return DisplayWidth.columnAt(text.substring(segment.start(), segment.end()), within - segment.start());
            }
        }
        return 0;
    }

    /** 渲染一个窗口的文本区，带相对行号、软换行、调试摘要和 storage 树。 */
    private static Body renderWindowBody(EmacsSession session, EditorWindow window, int contentRows,
                                         int gutterWidth, int textColumns, int totalColumns) {
        if (window.buffer.isMenu()) {
            return renderMenuBody(window, contentRows, totalColumns);
        }
        List<String> rows = new ArrayList<>(contentRows);
        int cursorRowInBody = 0;
        int bufferLine = window.topLine;
        while (rows.size() < contentRows && bufferLine < window.buffer.lineCount()) {
            String originalText = window.buffer.line(bufferLine);
            String macroText = session.macroHoverText(window, bufferLine);
            String text = macroText != null ? macroText : originalText;
            int[] styles = window.buffer.isMcFunction() ? McFunctionHighlighter.highlight(text)
                    : window.buffer.isTagJson() ? JsonTagHighlighter.highlight(text) : null;
            List<WrapSegment> segments = segmentsFor(window, text, textColumns);
            int firstVisualRow = rows.size();
            int visibleSegments = 0;
            for (int segmentIndex = 0; segmentIndex < segments.size() && rows.size() < contentRows; segmentIndex++) {
                WrapSegment segment = segments.get(segmentIndex);
                rows.add(renderTextSegment(session, window, bufferLine, text, segment, segmentIndex == 0,
                        styles, gutterWidth, textColumns));
                visibleSegments++;
            }
            if (bufferLine == window.lineIndex) {
                int cursorSegment = macroText != null ? 0 : cursorWrapRow(window, textColumns);
                cursorRowInBody = Math.min(contentRows - 1, firstVisualRow + cursorSegment);
            }
            // 摘要与树只在整条逻辑行（包括所有换行后的视觉行）之后显示。
            if (visibleSegments < segments.size() || rows.size() >= contentRows) {
                bufferLine++;
                continue;
            }
            List<String> summary = session.debugInlineSummaryLines(window, bufferLine);
            if (!summary.isEmpty()) {
                if (rows.size() < contentRows) rows.add(renderTraceRow("", gutterWidth, textColumns));
                for (String line : summary) {
                    if (rows.size() < contentRows) rows.add(renderTraceRow("  " + line, gutterWidth, textColumns));
                }
                if (rows.size() < contentRows) rows.add(renderTraceRow("", gutterWidth, textColumns));
            }
            List<DebugStorageTree.Row> treeRows = session.debugStorageTreeRows(window, bufferLine);
            if (!treeRows.isEmpty()) {
                if (rows.size() < contentRows) rows.add(renderTraceRow("", gutterWidth, textColumns));
                String selectedPath = session.debugSelectedStorageTreePath();
                for (DebugStorageTree.Row row : treeRows) {
                    if (rows.size() >= contentRows) break;
                    rows.add(renderTreeNodeRow(row, row.path().equals(selectedPath),
                            session.debugTreeMutation(row.path()), gutterWidth, textColumns));
                }
            }
            bufferLine++;
        }
        while (rows.size() < contentRows) rows.add(" ".repeat(totalColumns));
        return new Body(rows.size() == contentRows ? rows : new ArrayList<>(rows.subList(0, contentRows)),
                cursorRowInBody);
    }

    private static String gutterPrefix(EmacsSession session, EditorWindow window, int bufferLine,
                                       boolean firstVisualRow, int totalGutterWidth) {
        if (totalGutterWidth <= 0) return "";
        int markerWidth = markerGutterWidth(window);
        int numberWidth = totalGutterWidth - markerWidth;
        StringBuilder gutter = new StringBuilder();
        if (firstVisualRow && numberWidth > 0) {
            boolean current = bufferLine == window.lineIndex;
            int number = current ? bufferLine + 1 : Math.abs(bufferLine - window.lineIndex);
            String text = Integer.toString(number);
            gutter.append(" ".repeat(Math.max(0, numberWidth - 1 - text.length())));
            if (session.hasDiagnosticAt(window, bufferLine)) {
                gutter.append(ERROR_LINE_NUMBER_STYLE).append(text).append(RESET);
            } else if (current) {
                gutter.append(CURRENT_LINE_NUMBER_STYLE).append(text).append(RESET);
            } else {
                gutter.append(text);
            }
            gutter.append(' ');
        } else {
            gutter.append(" ".repeat(Math.max(0, numberWidth)));
        }
        if (markerWidth > 0) {
            gutter.append(firstVisualRow ? lineGutter(session, window, bufferLine, markerWidth)
                    : " ".repeat(markerWidth));
        }
        return gutter.toString();
    }

    private static String renderTextSegment(EmacsSession session, EditorWindow window, int bufferLine,
                                            String fullText, WrapSegment segment, boolean firstVisualRow,
                                            int[] fullStyles, int gutterWidth, int textColumns) {
        String text = fullText.substring(segment.start(), segment.end());
        int[] styles = fullStyles == null ? null : Arrays.copyOfRange(fullStyles, segment.start(), segment.end());
        String gutter = gutterPrefix(session, window, bufferLine, firstVisualRow, gutterWidth);
        if (session.isDebugLineHighlighted(window, bufferLine)) {
            return gutter + renderDebugHighlightedText(text, 0, textColumns, styles);
        }
        if (window.buffer.isMcFunction() || window.buffer.isTagJson()) {
            return gutter + DisplayWidth.renderRange(text, 0, textColumns, styles);
        }
        var formattedLine = window.buffer.formattedLine(bufferLine);
        if (formattedLine != null) {
            return gutter + DisplayWidth.renderFormatted(
                    formattedLine.substring(segment.start(), segment.end()), textColumns);
        }
        return gutter + DisplayWidth.renderRange(text, 0, textColumns);
    }

    private static String renderTraceRow(String text, int gutterWidth, int textColumns) {
        String rendered = text.isEmpty()
                ? " ".repeat(textColumns)
                : DisplayWidth.fitWidth(text, textColumns);
        return " ".repeat(gutterWidth) + DEBUG_LINE_HIGHLIGHT_STYLE + rendered + RESET;
    }

    /** 节点名称前的类型徽标文字，例如字节 B、字节数组 [B]、列表 []、字符串 ""。 */
    static String tagBadgeText(DebugStorageTree.TagType type) {
        return switch (type) {
            case BYTE -> "B";
            case SHORT -> "S";
            case INT -> "I";
            case LONG -> "L";
            case FLOAT -> "F";
            case DOUBLE -> "D";
            case BYTE_ARRAY -> "[B]";
            case INT_ARRAY -> "[I]";
            case LONG_ARRAY -> "[L]";
            case LIST -> "[]";
            case STRING -> "\"\"";
            case COMPOUND -> "{}";
        };
    }

    static String tagBadgeStyle(DebugStorageTree.TagType type) {
        return switch (type) {
            case BYTE, LIST -> TAG_ORANGE_STYLE;
            case SHORT -> TAG_MAGENTA_STYLE;
            case INT -> TAG_DEEP_PURPLE_STYLE;
            case LONG -> TAG_BLUE_STYLE;
            case FLOAT -> TAG_OCHRE_STYLE;
            case DOUBLE -> TAG_YELLOW_GREEN_STYLE;
            case BYTE_ARRAY -> TAG_ORANGE_STYLE;
            case INT_ARRAY -> TAG_DEEP_PURPLE_STYLE;
            case LONG_ARRAY -> TAG_BLUE_STYLE;
            case STRING -> TAG_GRAY_STYLE;
            case COMPOUND -> TAG_COMPOUND_STYLE;
        };
    }

    private static String renderTreeNodeRow(DebugStorageTree.Row row, boolean selected,
                                            DebugTreeChange mutation, int gutterWidth, int textColumns) {
        boolean changed = mutation != null;
        String rowStyle = changed
                ? (selected ? DEBUG_TREE_CHANGED_SELECTED_STYLE : DEBUG_TREE_CHANGED_STYLE)
                : (selected ? DEBUG_TREE_SELECTED_STYLE : DEBUG_LINE_HIGHLIGHT_STYLE);
        String marker = row.hasChildren() ? (row.expanded() ? "▾ " : "▸ ") : "  ";
        String prefix = "  ".repeat(row.depth()) + marker;
        String badge = tagBadgeText(row.type());
        int available = Math.max(0, textColumns - DisplayWidth.widthOf(prefix) - badge.length() - 1);
        String valueText = treeRowValueText(row, mutation);
        int labelWidth = available;
        int valueWidth = 0;
        if (valueText != null && available > 0) {
            int naturalLabel = DisplayWidth.widthOf(row.label());
            int naturalValue = DisplayWidth.widthOf(valueText);
            int reservedValue = Math.min(naturalValue, Math.max(4, available / 2));
            labelWidth = Math.min(naturalLabel, Math.max(1, available - 1 - reservedValue));
            valueWidth = Math.max(0, available - labelWidth - 1);
            if (valueWidth == 0) {
                labelWidth = available;
            }
        }
        String label = DisplayWidth.fitWidth(row.label(), labelWidth);
        String linkLabel = null;
        String linkPadding = "";
        if (row.linkTarget() != null) {
            int naturalLabel = DisplayWidth.widthOf(row.label());
            if (naturalLabel <= labelWidth) {
                linkLabel = row.label();
                linkPadding = " ".repeat(labelWidth - naturalLabel);
            } else {
                linkLabel = label;
            }
        }
        StringBuilder rendered = new StringBuilder();
        rendered.append(" ".repeat(gutterWidth)).append(rowStyle).append(prefix)
                .append(tagBadgeStyle(row.type())).append(badge).append(RESET).append(rowStyle)
                .append(' ');
        if (linkLabel != null) {
            rendered.append(RESET).append(debugTreeLinkStyle(selected, changed))
                    .append(linkLabel).append(RESET).append(rowStyle).append(linkPadding);
        } else {
            rendered.append(label);
        }
        rendered.append(rowStyle);
        if (valueText != null && valueWidth > 0) {
            rendered.append(' ');
            if (mutation != null) {
                rendered.append(fitTreeChangeText(mutation, valueWidth));
            } else {
                rendered.append(fitCurrentTreeValue(valueText, valueWidth));
            }
        }
        rendered.append(RESET);
        return rendered.toString();
    }

    private static String debugTreeLinkStyle(boolean selected, boolean changed) {
        if (selected) {
            return changed ? DEBUG_TREE_CHANGED_SELECTED_LINK_STYLE : DEBUG_TREE_SELECTED_LINK_STYLE;
        }
        return changed ? DEBUG_TREE_CHANGED_LINK_STYLE : DEBUG_TREE_LINK_STYLE;
    }

    /** 变化行始终显示旧值 → 新值（新增为“(不存在) → 新值”）；普通行显示标签当前值。 */
    private static String treeRowValueText(DebugStorageTree.Row row, DebugTreeChange mutation) {
        if (mutation == null) {
            return row.valueText();
        }
            String oldText = mutation.oldValue() == null ? EditorLocalization.t("(missing)")
                    : mutation.oldValue();
            String newText = mutation.newValue() == null ? EditorLocalization.t("(deleted)")
                    : mutation.newValue();
        return oldText + " → " + newText;
    }

    private static String fitCurrentTreeValue(String text, int width) {
        return DisplayWidth.fitWidth(truncateForTree(text, width), width);
    }

    private static String fitTreeChangeText(DebugTreeChange mutation, int width) {
            String oldText = mutation.oldValue() == null ? EditorLocalization.t("(missing)")
                    : mutation.oldValue();
            String newText = mutation.newValue() == null ? EditorLocalization.t("(deleted)")
                    : mutation.newValue();
        String full = oldText + " → " + newText;
        if (DisplayWidth.widthOf(full) <= width) {
            return DisplayWidth.fitWidth(full, width);
        }
        if (width <= 3) {
            return DisplayWidth.fitWidth(full, width);
        }
        int budget = width - 3;
        int oldWidth = DisplayWidth.widthOf(oldText);
        int newWidth = DisplayWidth.widthOf(newText);
        int oldBudget;
        int newBudget;
        if (mutation.oldValue() == null && oldWidth <= budget) {
            // 新增时优先完整保留“(不存在)”，剩余宽度留给新值，避免把占位文字截成难读的片段。
            oldBudget = oldWidth;
            newBudget = budget - oldBudget;
        } else if (mutation.newValue() == null && newWidth <= budget) {
            newBudget = newWidth;
            oldBudget = budget - newBudget;
        } else if (oldWidth <= budget / 2) {
            oldBudget = oldWidth;
            newBudget = budget - oldBudget;
        } else if (newWidth <= budget / 2) {
            newBudget = newWidth;
            oldBudget = budget - newBudget;
        } else {
            oldBudget = Math.max(1, budget / 2);
            newBudget = Math.max(1, budget - oldBudget);
        }
        return DisplayWidth.fitWidth(
                truncateForTree(oldText, oldBudget) + " → " + truncateForTree(newText, newBudget), width);
    }

    private static String truncateForTree(String text, int width) {
        if (width <= 0) {
            return "";
        }
        if (DisplayWidth.widthOf(text) <= width) {
            return text;
        }
        if (width == 1) {
            return "…";
        }
        return DisplayWidth.fitWidth(text, width - 1) + "…";
    }

    private record RowSegment(int column, int columns, String text) {
    }

    private static String composeWindowRow(List<RowSegment> segments, boolean[][] verticalLines,
                                           boolean[][] horizontalLines, int row, int totalRows, int columns) {
        segments.sort(Comparator.comparingInt(RowSegment::column));
        StringBuilder line = new StringBuilder();
        int cursor = 0;
        for (RowSegment segment : segments) {
            if (segment.column() > cursor) {
                line.append(renderSeparatorRun(row, cursor, segment.column() - cursor,
                        verticalLines, horizontalLines, totalRows, columns));
            }
            line.append(segment.text());
            cursor = segment.column() + segment.columns();
        }
        if (cursor < columns) {
            line.append(renderSeparatorRun(row, cursor, columns - cursor,
                    verticalLines, horizontalLines, totalRows, columns));
        }
        return line.toString();
    }

    private static String renderSeparatorRun(int row, int startColumn, int length, boolean[][] verticalLines,
                                             boolean[][] horizontalLines, int totalRows, int columns) {
        StringBuilder characters = new StringBuilder(length);
        for (int column = startColumn; column < startColumn + length; column++) {
            boolean isLine = verticalLines[row][column] || horizontalLines[row][column];
            if (!isLine) {
                characters.append(' ');
                continue;
            }
            boolean up = row > 0 && verticalLines[row - 1][column];
            boolean down = row + 1 < totalRows && verticalLines[row + 1][column];
            boolean left = column > 0 && horizontalLines[row][column - 1];
            boolean right = column + 1 < columns && horizontalLines[row][column + 1];
            characters.append(junctionCharacter(up, down, left, right, horizontalLines[row][column]));
        }
        return SEPARATOR_STYLE + characters + RESET;
    }

    private static char junctionCharacter(boolean up, boolean down, boolean left, boolean right,
                                          boolean horizontal) {
        if (up && down) {
            if (left && right) {
                return '┼';
            }
            if (right) {
                return '├';
            }
            if (left) {
                return '┤';
            }
            return '│';
        }
        if (left && right) {
            if (down) {
                return '┬';
            }
            if (up) {
                return '┴';
            }
            return '─';
        }
        if (up || down) {
            if (horizontal) {
                return '─';
            }
            return '│';
        }
        if (left || right) {
            return '─';
        }
        return horizontal ? '─' : '│';
    }

    private static String renderTextRow(EmacsSession session, EditorWindow window, int bufferLine,
                                        int gutterWidth, int textColumns, int totalColumns) {
        EditorBuffer buffer = window.buffer;
        if (bufferLine >= buffer.lineCount()) {
            return " ".repeat(totalColumns);
        }
        String text = buffer.line(bufferLine);
        if (session.isDebugLineHighlighted(window, bufferLine)) {
            int[] styles = buffer.isMcFunction() ? McFunctionHighlighter.highlight(text) : null;
            String rendered = renderDebugHighlightedText(text, window.leftColumn, textColumns, styles);
            String gutter = buffer.isMcFunction()
                    ? lineGutter(session, window, bufferLine, gutterWidth) : "";
            return gutter + rendered;
        }
        if (buffer.isMcFunction()) {
            int[] styles = McFunctionHighlighter.highlight(text);
            String rendered = DisplayWidth.renderRange(text, window.leftColumn, textColumns, styles);
            return lineGutter(session, window, bufferLine, gutterWidth) + rendered;
        }
        if (buffer.isTagJson()) {
            int[] styles = JsonTagHighlighter.highlight(text);
            String rendered = DisplayWidth.renderRange(text, window.leftColumn, textColumns, styles);
            return lineGutter(session, window, bufferLine, gutterWidth) + rendered;
        }
        return DisplayWidth.renderRange(text, window.leftColumn, totalColumns);
    }

    /** 暂停行保留淡蓝底，并按 token 类型保留语法高亮；函数名继续显示为可跳转的深青色下划线。 */
    private static String renderDebugHighlightedText(String text, int leftColumn, int width, int[] styles) {
        StringBuilder out = new StringBuilder();
        out.append(RESET).append(DEBUG_LINE_HIGHLIGHT_STYLE);
        int activeStyle = McFunctionHighlighter.PLAIN;
        int used = 0;
        int column = 0;
        for (DisplayWidth.Glyph glyph : DisplayWidth.layout(text)) {
            if (column + glyph.width() <= leftColumn) {
                column += glyph.width();
                continue;
            }
            if (column < leftColumn) {
                int remaining = glyph.width() - (leftColumn - column);
                int take = Math.min(remaining, width - used);
                if (take > 0) {
                    if (activeStyle != McFunctionHighlighter.PLAIN) {
                        out.append(debugHighlightStyle(McFunctionHighlighter.PLAIN));
                        activeStyle = McFunctionHighlighter.PLAIN;
                    }
                    out.append(" ".repeat(take));
                    used += take;
                }
                column += glyph.width();
                continue;
            }
            if (column >= leftColumn + width || used + glyph.width() > width) {
                break;
            }
            int style = styles != null && glyph.sourceOffset() < styles.length
                    ? styles[glyph.sourceOffset()] : McFunctionHighlighter.PLAIN;
            if (style != activeStyle) {
                out.append(debugHighlightStyle(style));
                activeStyle = style;
            }
            out.append(glyph.text());
            used += glyph.width();
            column += glyph.width();
        }
        if (used < width) {
            if (activeStyle != McFunctionHighlighter.PLAIN) {
                out.append(debugHighlightStyle(McFunctionHighlighter.PLAIN));
            }
            out.append(" ".repeat(width - used));
        }
        out.append(RESET);
        return out.toString();
    }

    private static String debugHighlightStyle(int style) {
        String tokenStyle = switch (style) {
            case McFunctionHighlighter.COMMAND -> DEBUG_COMMAND_STYLE;
            case McFunctionHighlighter.KEYWORD -> DEBUG_KEYWORD_STYLE;
            case McFunctionHighlighter.STRING -> DEBUG_STRING_STYLE;
            case McFunctionHighlighter.NUMBER -> DEBUG_NUMBER_STYLE;
            case McFunctionHighlighter.COMMENT -> DEBUG_COMMENT_STYLE;
            case McFunctionHighlighter.MACRO -> DEBUG_MACRO_STYLE;
            case McFunctionHighlighter.FUNCTION_NAME -> DEBUG_FUNCTION_NAME_STYLE;
            case McFunctionHighlighter.SELECTOR -> DEBUG_SELECTOR_STYLE;
            case McFunctionHighlighter.OBJECTIVE -> DEBUG_OBJECTIVE_STYLE;
            case McFunctionHighlighter.CRITERIA -> DEBUG_NUMBER_STYLE;
            case McFunctionHighlighter.GAME_RULE -> DEBUG_OBJECTIVE_STYLE;
            case McFunctionHighlighter.TAG_NAME -> DEBUG_OBJECTIVE_STYLE;
            case McFunctionHighlighter.BLOCK_ID -> DEBUG_SELECTOR_STYLE;
            case McFunctionHighlighter.BLOCK_STATE -> DEBUG_OBJECTIVE_STYLE;
            case McFunctionHighlighter.ENTITY_ID -> DEBUG_ENTITY_ID_STYLE;
            case McFunctionHighlighter.SELECTOR_KEY -> DEBUG_KEYWORD_STYLE;
            case McFunctionHighlighter.SELECTOR_VALUE -> DEBUG_STRING_STYLE;
            default -> DEBUG_LINE_HIGHLIGHT_STYLE;
        };
        return RESET + tokenStyle;
    }

    /** 当前暂停行在断点栏最左侧显示黄色箭头；断点圆点仍然保留。 */
    private static String lineGutter(EmacsSession session, EditorWindow window, int bufferLine, int gutterWidth) {
        boolean marked = session.hasBreakpointAt(window, bufferLine);
        if (gutterWidth <= 0) {
            return "";
        }
        boolean call = hasFunctionCall(window.buffer.line(bufferLine));
        boolean paused = session.isDebugCurrentLine(window, bufferLine);
        StringBuilder gutter = new StringBuilder();
        int remaining = gutterWidth;
        if (paused) {
            gutter.append(DEBUG_PAUSE_ARROW);
            remaining -= PAUSE_ARROW_WIDTH;
        }
        if (marked && remaining >= BREAKPOINT_DOT_WIDTH) {
            gutter.append(BREAKPOINT_DOT);
            remaining -= BREAKPOINT_DOT_WIDTH;
        }
        if (call && remaining >= FUNCTION_CALL_MARKER_WIDTH) {
            gutter.append(FUNCTION_CALL_MARKER);
            remaining -= FUNCTION_CALL_MARKER_WIDTH;
        }
        gutter.append(" ".repeat(Math.max(0, remaining)));
        return gutter.toString();
    }

    private static boolean hasFunctionCall(String line) {
        if (line == null || !line.contains("function")) {
            return false;
        }
        for (int style : McFunctionHighlighter.highlight(line)) {
            if (style == McFunctionHighlighter.FUNCTION_NAME) {
                return true;
            }
        }
        return false;
    }

    /** mode line 最左端的 Vim 风格模式徽标单独着色；选中窗口其余部分反显，非选中窗口为暗灰。 */
    private static String styleModeLine(String modeLine, String badge, boolean active, String badgeKind,
                                        MinecraftServerStatus serverStatus) {
        int badgeLength = Math.min(badge.length(), modeLine.length());
        String displayedBadge = modeLine.substring(0, badgeLength);
        boolean hasIndicator = modeLine.length() > badgeLength && modeLine.endsWith(SERVER_STATUS_INDICATOR);
        int restEnd = hasIndicator ? modeLine.length() - SERVER_STATUS_INDICATOR.length() : modeLine.length();
        String rest = modeLine.substring(badgeLength, Math.max(badgeLength, restEnd));
        String style = switch (badgeKind) {
            case "DEBUG" -> DEBUG_MODE_STYLE;
            case "DIRED" -> DIRED_MODE_STYLE;
            default -> NORMAL_MODE_STYLE;
        };
        String restStyle = active ? REVERSE_VIDEO : INACTIVE_MODE_LINE_STYLE;
        String indicatorStyle = switch (serverStatus) {
            case STARTING -> SERVER_STATUS_STARTING_STYLE;
            case RUNNING -> SERVER_STATUS_RUNNING_STYLE;
            default -> SERVER_STATUS_STOPPED_STYLE;
        };
        return style + displayedBadge + RESET + restStyle + rest + RESET
                + (hasIndicator ? indicatorStyle + SERVER_STATUS_INDICATOR + RESET : "");
    }

    private static String buildModeLine(EmacsSession session, EditorWindow window, int columns, int textRows) {
        EditorBuffer buffer = window.buffer;
        int lineCount = buffer.lineCount();
        String position;
        if (lineCount <= textRows) {
            position = EditorLocalization.t("All");
        } else if (window.topLine == 0) {
            position = EditorLocalization.t("Top");
        } else if (window.topLine + textRows >= lineCount) {
            position = EditorLocalization.t("Bot");
        } else {
            int percent = (int) Math.round((window.lineIndex + 1) * 100.0 / lineCount);
            position = percent + "%";
        }

        String statePrefix = buffer.isModified() ? "-:**-" : "-:---";
        String mark = session.markActiveIn(window) ? "  [MARK]" : "";
        String left = session.modeBadge(window) + "  " + statePrefix + "  " + buffer.displayName() + mark + "  ";
        String access = buffer.isEditable() ? "[RW]" : "[RO]";
        int visualColumn = DisplayWidth.columnAt(buffer.line(window.lineIndex), window.charOffset);
        String right = EditorLocalization.t("%s L%d C%d", position, window.lineIndex + 1, visualColumn)
                + "  " + access;
        int leftWidth = DisplayWidth.widthOf(left);
        int rightWidth = DisplayWidth.widthOf(right);
        String indicatorSuffix = "  " + SERVER_STATUS_INDICATOR;
        int suffixWidth = DisplayWidth.widthOf(indicatorSuffix);
        if (columns <= suffixWidth) {
            int indicatorWidth = DisplayWidth.widthOf(SERVER_STATUS_INDICATOR);
            if (columns <= indicatorWidth) {
                return DisplayWidth.fitWidth(SERVER_STATUS_INDICATOR, columns);
            }
            return " ".repeat(columns - indicatorWidth) + SERVER_STATUS_INDICATOR;
        }
        int contentColumns = columns - suffixWidth;
        String content;
        if (leftWidth + rightWidth <= contentColumns) {
            content = left + " ".repeat(contentColumns - leftWidth - rightWidth) + right;
        } else {
            content = DisplayWidth.fitWidth(left + right, contentColumns);
        }
        return DisplayWidth.fitWidth(content, contentColumns) + indicatorSuffix;
    }

    private record EchoResult(String text, int cursorColumn) {
    }

    private static EchoResult renderMinibuffer(EmacsSession session, int columns) {
        if (!session.message().isEmpty()) {
            String notice = DisplayWidth.sanitizeSingleLine(session.message());
            return new EchoResult(DisplayWidth.renderRange(notice, 0, columns),
                    Math.min(columns - 1, DisplayWidth.widthOf(notice)));
        }
        String prompt = DisplayWidth.sanitizeSingleLine(session.prompt());
        int promptWidth = DisplayWidth.widthOf(prompt);
        String input = session.minibuffer();
        int cursorBefore = DisplayWidth.columnAt(input, session.minibufferCursor());

        if (promptWidth >= columns) {
            return new EchoResult(DisplayWidth.fitWidth(prompt, columns), columns - 1);
        }
        int available = columns - promptWidth;
        int inputStart = Math.max(0, cursorBefore - available + 1);
        String visibleInput = DisplayWidth.renderRange(input, inputStart, available);
        String visiblePrompt = DisplayWidth.fitWidth(prompt, promptWidth);
        int cursorColumn = promptWidth + (cursorBefore - inputStart);
        return new EchoResult(visiblePrompt + visibleInput,
                Math.max(0, Math.min(columns - 1, cursorColumn)));
    }
}
