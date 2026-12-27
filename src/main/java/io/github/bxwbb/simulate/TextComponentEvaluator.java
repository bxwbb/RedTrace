package io.github.bxwbb.simulate;

import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtByte;
import io.github.bxwbb.storage.NbtCompound;
import io.github.bxwbb.storage.NbtDouble;
import io.github.bxwbb.storage.NbtFloat;
import io.github.bxwbb.storage.NbtInt;
import io.github.bxwbb.storage.NbtList;
import io.github.bxwbb.storage.NbtLong;
import io.github.bxwbb.storage.NbtPath;
import io.github.bxwbb.storage.NbtScalar;
import io.github.bxwbb.storage.NbtShort;
import io.github.bxwbb.storage.NbtStorage;
import io.github.bxwbb.storage.NbtString;
import io.github.bxwbb.storage.NbtTag;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把文本组件求值为带样式的可见文本（tellraw 等聊天输出使用）。
 * 支持文本、翻译、计分板、选择器、按键、NBT 存储以及 extra 子组件；
 * JSON 的 color/bold/italic 等样式字段与 Java 版 § 格式码会一起转为样式区间。
 */
final class TextComponentEvaluator {
    private static final Set<String> STYLE_KEYS = Set.of(
            "color", "colour", "bold", "italic", "underlined", "underline", "strikethrough", "obfuscated",
            "font", "insertion", "clickEvent", "click_event", "hoverEvent", "hover_event",
            "shadow_color", "shadowColor");

    private static final Map<String, Integer> NAMED_COLORS = Map.ofEntries(
            Map.entry("black", 0x000000), Map.entry("dark_blue", 0x0000AA),
            Map.entry("dark_green", 0x00AA00), Map.entry("dark_aqua", 0x00AAAA),
            Map.entry("dark_red", 0xAA0000), Map.entry("dark_purple", 0xAA00AA),
            Map.entry("gold", 0xFFAA00), Map.entry("gray", 0xAAAAAA),
            Map.entry("dark_gray", 0x555555), Map.entry("blue", 0x5555FF),
            Map.entry("green", 0x55FF55), Map.entry("aqua", 0x55FFFF),
            Map.entry("red", 0xFF5555), Map.entry("light_purple", 0xFF55FF),
            Map.entry("yellow", 0xFFFF55), Map.entry("white", 0xFFFFFF));

    private static final Map<String, String> COMMON_TRANSLATIONS = Map.ofEntries(
            Map.entry("chat.type.text", "<%s> %s"),
            Map.entry("chat.type.announcement", "[%s] %s"),
            Map.entry("chat.type.emote", "* %s %s"),
            Map.entry("chat.square_brackets", "[%s]"),
            Map.entry("multiplayer.player.joined", "%s joined the game"),
            Map.entry("multiplayer.player.joined.renamed", "%s (formerly known as %s) joined the game"),
            Map.entry("multiplayer.player.left", "%s left the game"),
            Map.entry("commands.message.display.incoming", "%s whispers to you: %s"),
            Map.entry("commands.message.display.outgoing", "You whisper to %s: %s"),
            Map.entry("death.attack.generic", "%1$s died"));

    private TextComponentEvaluator() {
    }

    static FormattedText evaluate(NbtTag component, NbtStorage storage, Scoreboard scoreboard) {
        return evaluate(component, storage, scoreboard, FormattedText.Style.DEFAULT);
    }

    /**
     * 文本组件求值是否会读取计分板。覆盖 score 组件（含未写 type 的旧格式）、
     * 可递归解释的 extra/with/children，以及 interpret 为 true 的 NBT/storage 组件。
     * 这些位置以后新增类型时，请在这里补充对应的读取判断。
     */
    static boolean usesScoreboard(NbtTag component) {
        if (component instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) {
                if (usesScoreboard(list.get(i))) {
                    return true;
                }
            }
            return false;
        }
        if (!(component instanceof NbtCompound compound)) {
            return false;
        }
        String typed = null;
        if (compound.get("type") instanceof NbtString type) {
            typed = type.value();
            int colon = typed.indexOf(':');
            if (colon >= 0) {
                typed = typed.substring(colon + 1);
            }
        }
        if ("score".equals(typed) || (typed == null && compound.contains("score"))) {
            return true;
        }
        boolean storageOrNbt = typed == null || typed.equals("nbt") || typed.equals("storage");
        if (storageOrNbt && (compound.contains("nbt") || compound.contains("storage"))
                && interpretIsTrue(compound.get("interpret"))) {
            // interpret 会把 storage 中的字符串重新解析为文本组件，可能包含 score 组件。
            return true;
        }
        for (String key : List.of("text", "value", "with", "extra", "children")) {
            if (usesScoreboard(compound.get(key))) {
                return true;
            }
        }
        return false;
    }

    private static boolean interpretIsTrue(NbtTag tag) {
        if (tag instanceof NbtScalar scalar && !(scalar instanceof NbtString)) {
            return scalar.asDouble() != 0.0d;
        }
        return tag instanceof NbtString string && string.value().equalsIgnoreCase("true");
    }

    private static FormattedText evaluate(NbtTag component, NbtStorage storage, Scoreboard scoreboard,
                                          FormattedText.Style inherited) {
        if (component instanceof NbtString string) {
            return FormattedText.fromLegacy(string.value(), inherited);
        }
        if (component instanceof NbtList list) {
            FormattedText result = FormattedText.plain("");
            for (int i = 0; i < list.size(); i++) {
                result = result.concat(evaluate(list.get(i), storage, scoreboard, inherited));
            }
            return result;
        }
        if (component instanceof NbtScalar scalar) {
            if (scalar instanceof NbtString string) return FormattedText.fromLegacy(string.value(), inherited);
            return FormattedText.fromLegacy(scalarText(scalar), inherited);
        }
        if (component instanceof NbtCompound compound) {
            return evaluateCompound(compound, storage, scoreboard, inherited);
        }
        throw new CommandExecutionException("无效的文本组件：" + component.toSnbt());
    }

    private static FormattedText evaluateCompound(NbtCompound compound, NbtStorage storage,
                                                  Scoreboard scoreboard, FormattedText.Style inherited) {
        FormattedText.Style effective = effectiveStyle(compound, inherited);
        FormattedText main = FormattedText.plain("");
        String typed = optionalString(compound, "type");
        if (typed != null) {
            int colon = typed.indexOf(':');
            if (colon >= 0) typed = typed.substring(colon + 1);
            main = switch (typed) {
                case "text" -> componentContent(compound, "text", "value", storage, scoreboard, effective);
                case "translatable", "translation", "translate" ->
                        evaluateTranslatable(compound, storage, scoreboard, effective);
                case "score" -> evaluateScore(compound, scoreboard, effective);
                case "selector" -> evaluateSelector(compound, effective);
                case "keybind" -> evaluateKeybind(compound, effective);
                case "nbt" -> evaluateNbt(compound, storage, scoreboard, effective);
                case "storage" -> evaluateStorageComponent(compound, storage, scoreboard, effective);
                default -> throw new CommandExecutionException("不支持的文本组件类型：" + typed);
            };
        } else if (compound.contains("text")) {
            main = componentContent(compound, "text", "value", storage, scoreboard, effective);
        } else if (compound.contains("translate") || compound.contains("translatable")) {
            main = evaluateTranslatable(compound, storage, scoreboard, effective);
        } else if (compound.contains("score")) {
            main = evaluateScore(compound, scoreboard, effective);
        } else if (compound.contains("selector")) {
            main = evaluateSelector(compound, effective);
        } else if (compound.contains("keybind")) {
            main = evaluateKeybind(compound, effective);
        } else if (compound.contains("nbt")) {
            main = evaluateNbt(compound, storage, scoreboard, effective);
        } else if (compound.contains("storage") && compound.contains("path")) {
            main = evaluateStorageComponent(compound, storage, scoreboard, effective);
        } else if (compound.keys().stream().anyMatch(key ->
                !STYLE_KEYS.contains(key) && !key.equals("extra") && !key.equals("children"))) {
            throw new CommandExecutionException("无法识别的文本组件：" + compound.toSnbt());
        }
        NbtTag extra = compound.get("extra");
        if (extra == null) extra = compound.get("children");
        if (extra instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) {
                main = main.concat(evaluate(list.get(i), storage, scoreboard, effective));
            }
        } else if (extra != null) {
            main = main.concat(evaluate(extra, storage, scoreboard, effective));
        }
        return main;
    }

    private static FormattedText.Style effectiveStyle(NbtCompound compound, FormattedText.Style inherited) {
        FormattedText.Style style = inherited == null ? FormattedText.Style.DEFAULT : inherited;
        String color = optionalString(compound, "color");
        if (color == null) color = optionalString(compound, "colour");
        if (color != null) {
            Integer rgb = parseColor(color);
            style = new FormattedText.Style(rgb, style.bold(), style.italic(), style.underlined(),
                    style.strikethrough(), style.obfuscated());
        }
        style = new FormattedText.Style(style.rgb(),
                optionalBoolean(compound, "bold", style.bold()),
                optionalBoolean(compound, "italic", style.italic()),
                optionalBoolean(compound, "underlined", optionalBoolean(compound, "underline", style.underlined())),
                optionalBoolean(compound, "strikethrough", style.strikethrough()),
                optionalBoolean(compound, "obfuscated", style.obfuscated()));
        return style;
    }

    private static Integer parseColor(String color) {
        String normalized = color.strip().toLowerCase(java.util.Locale.ROOT);
        if (normalized.equals("reset")) return null;
        Integer named = NAMED_COLORS.get(normalized);
        if (named != null) return named;
        if (normalized.startsWith("#") && normalized.length() == 7) {
            try {
                return Integer.parseInt(normalized.substring(1), 16);
            } catch (NumberFormatException ignored) {
                // 下面统一报错
            }
        }
        throw new CommandExecutionException("无效的文本组件颜色：" + color);
    }

    private static boolean optionalBoolean(NbtCompound compound, String key, boolean fallback) {
        NbtTag value = compound.get(key);
        if (value == null) return fallback;
        if (value instanceof NbtScalar scalar && !(scalar instanceof NbtString)) return scalar.asDouble() != 0;
        if (value instanceof NbtString string) {
            if (string.value().equalsIgnoreCase("true")) return true;
            if (string.value().equalsIgnoreCase("false")) return false;
        }
        throw new CommandExecutionException("文本组件样式字段 " + key + " 必须是布尔值");
    }

    private static FormattedText componentContent(NbtCompound compound, String primaryKey, String aliasKey,
                                                    NbtStorage storage, Scoreboard scoreboard,
                                                    FormattedText.Style effective) {
        NbtTag content = compound.get(primaryKey);
        if (content == null) content = compound.get(aliasKey);
        return content == null ? FormattedText.plain("") : evaluate(content, storage, scoreboard, effective);
    }

    private static FormattedText evaluateTranslatable(NbtCompound compound, NbtStorage storage,
                                                      Scoreboard scoreboard, FormattedText.Style effective) {
        String key = optionalString(compound, "translate");
        if (key == null) key = optionalString(compound, "translatable");
        if (key == null) throw new CommandExecutionException("translate 文本组件需要 translate 字符串字段");
        String fallback = optionalString(compound, "fallback");
        NbtTag with = compound.get("with");
        List<FormattedText> arguments = new ArrayList<>();
        if (with instanceof NbtList list) {
            for (int i = 0; i < list.size(); i++) {
                arguments.add(evaluate(list.get(i), storage, scoreboard, effective));
            }
        } else if (with != null) {
            arguments.add(evaluate(with, storage, scoreboard, effective));
        }
        if (arguments.isEmpty()) {
            return FormattedText.fromLegacy(fallback != null ? fallback : key, effective);
        }
        String pattern = fallback != null ? fallback : COMMON_TRANSLATIONS.get(key);
        if (pattern == null) pattern = key;
        return formatTranslation(pattern, arguments, effective);
    }

    private static FormattedText evaluateScore(NbtCompound compound, Scoreboard scoreboard,
                                               FormattedText.Style effective) {
        NbtTag scoreTag = compound.get("score");
        if (!(scoreTag instanceof NbtCompound score)) {
            throw new CommandExecutionException("score 文本组件需要复合标签字段 score");
        }
        String name = optionalString(score, "name");
        String objective = optionalString(score, "objective");
        if (name == null || objective == null) {
            throw new CommandExecutionException("score 文本组件需要 name 和 objective 字符串字段");
        }
        Integer value = scoreboard == null ? null : scoreboard.get(name, objective);
        return FormattedText.fromLegacy(value == null ? "" : Integer.toString(value), effective);
    }

    private static FormattedText evaluateSelector(NbtCompound compound, FormattedText.Style effective) {
        String selector = optionalString(compound, "selector");
        if (selector == null) throw new CommandExecutionException("selector 文本组件需要 selector 字符串字段");
        return FormattedText.fromLegacy(selector, effective);
    }

    private static FormattedText evaluateKeybind(NbtCompound compound, FormattedText.Style effective) {
        String keybind = optionalString(compound, "keybind");
        if (keybind == null) throw new CommandExecutionException("keybind 文本组件需要 keybind 字符串字段");
        return FormattedText.fromLegacy(keybind, effective);
    }

    private static FormattedText evaluateNbt(NbtCompound compound, NbtStorage storage, Scoreboard scoreboard,
                                             FormattedText.Style effective) {
        String pathText = optionalString(compound, "nbt");
        if (pathText == null) pathText = optionalString(compound, "path");
        String storageId = optionalString(compound, "storage");
        if (pathText == null || storageId == null) {
            throw new CommandExecutionException("nbt 文本组件目前只支持 storage 来源，需要 nbt/path 和 storage 字符串字段");
        }
        return readNbtValues(pathText, storageId, compound, storage, scoreboard, effective);
    }

    private static FormattedText evaluateStorageComponent(NbtCompound compound, NbtStorage storage,
                                                          Scoreboard scoreboard, FormattedText.Style effective) {
        String storageId = optionalString(compound, "storage");
        String pathText = optionalString(compound, "path");
        if (pathText == null) pathText = optionalString(compound, "nbt");
        if (storageId == null || pathText == null) {
            throw new CommandExecutionException("storage 文本组件需要 storage 和 path 字符串字段");
        }
        return readNbtValues(pathText, storageId, compound, storage, scoreboard, effective);
    }

    private static FormattedText readNbtValues(String pathText, String storageId, NbtCompound component,
                                                NbtStorage storage, Scoreboard scoreboard,
                                                FormattedText.Style effective) {
        if (!storageId.contains(":")) storageId = "minecraft:" + storageId;
        NbtCompound root = storage.findRoot(storageId);
        if (root == null) return FormattedText.plain("");
        List<NbtTag> values;
        try {
            values = NbtPath.parse(pathText).get(root);
        } catch (IllegalArgumentException exception) {
            throw new CommandExecutionException("NBT 文本组件路径无效：" + pathText);
        }
        String separatorText = optionalString(component, "separator");
        if (separatorText == null) separatorText = ", ";
        FormattedText separator = FormattedText.fromLegacy(separatorText, effective);
        boolean interpret = optionalBoolean(component, "interpret", false);
        FormattedText result = FormattedText.plain("");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) result = result.concat(separator);
            NbtTag value = values.get(i);
            if (interpret && value instanceof NbtString string) {
                try {
                    result = result.concat(evaluate(SnbtParser.parse(string.value()), storage, scoreboard, effective));
                } catch (RuntimeException exception) {
                    throw new CommandExecutionException("NBT 存储中的文本组件无效：" + string.value());
                }
            } else if (value instanceof NbtString string) {
                result = result.concat(FormattedText.fromLegacy(string.value(), effective));
            } else {
                result = result.concat(FormattedText.fromLegacy(value.toSnbt(), effective));
            }
        }
        return result;
    }

    private static FormattedText formatTranslation(String pattern, List<FormattedText> arguments,
                                                    FormattedText.Style effective) {
        FormattedText result = FormattedText.plain("");
        StringBuilder literal = new StringBuilder();
        int nextArgument = 0;
        for (int i = 0; i < pattern.length(); i++) {
            char current = pattern.charAt(i);
            if (current != '%' || i + 1 >= pattern.length()) {
                literal.append(current);
                continue;
            }
            char next = pattern.charAt(i + 1);
            if (next == '%') {
                literal.append('%');
                i++;
                continue;
            }
            int cursor = i + 1;
            int digitsStart = cursor;
            while (cursor < pattern.length() && Character.isDigit(pattern.charAt(cursor))) cursor++;
            int index;
            if (cursor > digitsStart && cursor < pattern.length() && pattern.charAt(cursor) == '$') {
                index = Integer.parseInt(pattern.substring(digitsStart, cursor)) - 1;
                cursor++;
            } else {
                cursor = i + 1;
                index = nextArgument;
            }
            if (cursor < pattern.length() && (pattern.charAt(cursor) == 's' || pattern.charAt(cursor) == 'd')) {
                if (!literal.isEmpty()) {
                    result = result.concat(FormattedText.fromLegacy(literal.toString(), effective));
                    literal.setLength(0);
                }
                if (index >= 0 && index < arguments.size()) {
                    result = result.concat(arguments.get(index));
                } else {
                    result = result.concat(FormattedText.fromLegacy(pattern.substring(i, cursor + 1), effective));
                }
                if (cursor == i + 1) nextArgument++;
                i = cursor;
            } else {
                literal.append(current);
            }
        }
        if (!literal.isEmpty()) {
            result = result.concat(FormattedText.fromLegacy(literal.toString(), effective));
        }
        return result;
    }

    private static String optionalString(NbtCompound compound, String key) {
        NbtTag tag = compound.get(key);
        return tag instanceof NbtString string ? string.value() : null;
    }

    private static String scalarText(NbtScalar scalar) {
        return switch (scalar) {
            case NbtString string -> string.value();
            case NbtByte value -> value.value() == 1 ? "true" : value.value() == 0 ? "false"
                    : Byte.toString(value.value());
            case NbtShort value -> Short.toString(value.value());
            case NbtInt value -> Integer.toString(value.value());
            case NbtLong value -> Long.toString(value.value());
            case NbtFloat value -> Float.toString(value.value());
            case NbtDouble value -> Double.toString(value.value());
        };
    }
}
