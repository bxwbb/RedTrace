package io.github.bxwbb.editor;

import io.github.bxwbb.simulate.FormattedText;

import java.util.ArrayList;
import java.util.List;

/** wiki 页面的轻量只读样式：标题蓝色加粗，[wiki:...] 链接青色下划线。 */
final class WikiFormatter {
    private static final FormattedText.Style HEADING = new FormattedText.Style(
            0x89B4FA, null, true, false, false, false, false);
    private static final FormattedText.Style LINK = new FormattedText.Style(
            0x89DCEB, null, true, false, true, false, false);

    private WikiFormatter() {
    }

    static List<FormattedText> format(String text) {
        String[] lines = text.split("\n", -1);
        List<FormattedText> formatted = new ArrayList<>(lines.length);
        for (String line : lines) {
            if (line.isEmpty()) {
                formatted.add(FormattedText.plain(line));
                continue;
            }
            FormattedText.Style style = null;
            if (line.startsWith("==") && line.endsWith("==")) {
                style = HEADING;
            } else if (line.stripLeading().startsWith("[wiki:")) {
                style = LINK;
            }
            formatted.add(style == null
                    ? FormattedText.plain(line)
                    : new FormattedText(line, List.of(
                            new FormattedText.StyleSpan(0, line.length(), style))));
        }
        return List.copyOf(formatted);
    }
}
