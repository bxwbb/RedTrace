package io.github.bxwbb.editor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McFunctionHighlighterTest {

    @Test
    void highlightsExecuteAsSelectorAndNegatedTagArguments() {
        String line = "execute as @e[type=!#luisb1202:no_hostil,tag=!spawn_afijo_setup,nbt=!{Invulnerable:1b}]"
                + " run function luisb1202:afijos/setup_spawn";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "as", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "!", line.indexOf("type=!") + 5,
                McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(styles, line, "#luisb1202:no_hostil", 0, McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(styles, line, "tag", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "!spawn_afijo_setup", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(styles, line, "nbt", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "!{Invulnerable:1b}", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(styles, line, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "function", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "luisb1202:afijos/setup_spawn", 0, McFunctionHighlighter.FUNCTION_NAME);
        assertEquals(McFunctionHighlighter.FUNCTION_NAME, styles[line.indexOf('#')],
                "type=!#... 的实体类型标签应作为可跳转超链接高亮，而不是注释");
    }

    @Test
    void highlightsExecuteItemsConditionTagsAndComponents() {
        String line = "execute as @a if items entity @s weapon.mainhand "
                + "#vm:valid_tools[minecraft:enchantments~[{enchantments:\"vm:vein_miner\","
                + "levels:{min:1}}]] run tag @s add vmr.enchanted";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "if", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "items", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "entity", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "@s", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "weapon.mainhand", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(styles, line, "#vm:valid_tools", 0, McFunctionHighlighter.TAG_NAME);
        assertStyle(styles, line, "minecraft:enchantments", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(styles, line, "\"vm:vein_miner\"", 0, McFunctionHighlighter.STRING);
        assertStyle(styles, line, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "tag", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "vmr.enchanted", 0, McFunctionHighlighter.TAG_NAME);
    }

    @Test
    void highlightsSelectorScoresObjectivesAndRanges() {
        String line = "execute as @e[type=pig,scores={myscore=10,bar=1..5,"
                + "negative=-5..-1,baz=..15,qux=5..}] run say ok";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "as", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "pig", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(styles, line, "scores", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "myscore", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(styles, line, "10", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "bar", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(styles, line, "1..5", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "negative", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(styles, line, "-5..-1", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "baz", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(styles, line, "..15", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "qux", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(styles, line, "5..", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "say", 0, McFunctionHighlighter.COMMAND);
    }

    @Test
    void highlightsBlockTestSubcommandCoordinatesAndPredicate() {
        String line = "execute unless block ~ ~1.5 ~-2 minecraft:oak_log"
                + "[axis=y,waterlogged=true]{Stage:0b} run say no";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "unless", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "block", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "~", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "~1.5", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "~-2", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "minecraft:oak_log", 0, McFunctionHighlighter.BLOCK_ID);
        assertStyle(styles, line, "axis", 0, McFunctionHighlighter.BLOCK_STATE);
        int axisValue = line.indexOf("axis=") + "axis=".length();
        assertStyle(styles, line, "y", axisValue, McFunctionHighlighter.STRING);
        assertStyle(styles, line, "waterlogged", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(styles, line, "true", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "Stage", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(styles, line, "0b", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "say", 0, McFunctionHighlighter.COMMAND);

        String tagLine = "execute if block 0 64 0 #minecraft:logs[axis=y] run say found";
        int[] tagStyles = McFunctionHighlighter.highlight(tagLine);
        assertStyle(tagStyles, tagLine, "#minecraft:logs", 0, McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(tagStyles, tagLine, "axis", 0, McFunctionHighlighter.BLOCK_STATE);
        int tagAxisValue = tagLine.indexOf("axis=") + "axis=".length();
        assertStyle(tagStyles, tagLine, "y", tagAxisValue, McFunctionHighlighter.STRING);
        assertStyle(tagStyles, tagLine, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(tagStyles, tagLine, "say", 0, McFunctionHighlighter.COMMAND);

        // 用户常直接翻阅条件片段；即使没写 execute，也按同一套方块谓词规则着色。
        String fragment = "unless block ~ ~ ~ water";
        int[] fragmentStyles = McFunctionHighlighter.highlight(fragment);
        assertStyle(fragmentStyles, fragment, "unless", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(fragmentStyles, fragment, "block", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(fragmentStyles, fragment, "~", 0, McFunctionHighlighter.NUMBER);
        assertStyle(fragmentStyles, fragment, "water", 0, McFunctionHighlighter.BLOCK_ID);
    }

    @Test
    void blockTagsInExecuteConditionsUseLinkStyleAndMacroTagsStayMacro() {
        String line = "$execute unless block ~ ~ ~ #vm:excluded_blocks"
                + " if block ~ ~ ~ #$(match) run function vm:queue/append_here";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "#vm:excluded_blocks", 0, McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(styles, line, "vm:queue/append_here", 0, McFunctionHighlighter.FUNCTION_NAME);
        int macroTagStart = line.indexOf("#$(");
        assertEquals(McFunctionHighlighter.BLOCK_ID, styles[macroTagStart],
                "含宏占位符的方块标签不能按静态标签链接着色");
        assertStyle(styles, line, "$(match)", 0, McFunctionHighlighter.MACRO);

        String fragment = "unless block ~ ~ ~ #vm:excluded_blocks";
        int[] fragmentStyles = McFunctionHighlighter.highlight(fragment);
        assertStyle(fragmentStyles, fragment, "#vm:excluded_blocks", 0,
                McFunctionHighlighter.FUNCTION_NAME);
    }

    @Test
    void highlightsSummonCommandAndExecuteSummonArguments() {
        String line = "summon minecraft:acacia_boat ~ ~1.5 ~-2"
                + " {CustomName:'\"Probe\"',NoAI:1b,Tags:[\"summoned\"]}";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "summon", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "minecraft:acacia_boat", 0, McFunctionHighlighter.ENTITY_ID);
        assertStyle(styles, line, "~", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "~1.5", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "~-2", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "CustomName", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(styles, line, "'\"Probe\"'", 0, McFunctionHighlighter.STRING);
        assertStyle(styles, line, "NoAI", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(styles, line, "1b", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "Tags", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(styles, line, "\"summoned\"", 0, McFunctionHighlighter.STRING);

        String execute = "execute positioned ~ ~ ~ summon acacia_boat"
                + " run data get entity @s";
        int[] executeStyles = McFunctionHighlighter.highlight(execute);
        assertStyle(executeStyles, execute, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(executeStyles, execute, "positioned", 0, McFunctionHighlighter.KEYWORD);
        int firstCoordinate = execute.indexOf("~");
        assertStyle(executeStyles, execute, "~", firstCoordinate, McFunctionHighlighter.NUMBER);
        assertStyle(executeStyles, execute, "~", firstCoordinate + 2, McFunctionHighlighter.NUMBER);
        assertStyle(executeStyles, execute, "~", firstCoordinate + 4, McFunctionHighlighter.NUMBER);
        assertStyle(executeStyles, execute, "summon", 0, McFunctionHighlighter.COMMAND);
        assertStyle(executeStyles, execute, "acacia_boat", 0, McFunctionHighlighter.ENTITY_ID);
        assertStyle(executeStyles, execute, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(executeStyles, execute, "data", 0, McFunctionHighlighter.COMMAND);
        assertStyle(executeStyles, execute, "@s", 0, McFunctionHighlighter.SELECTOR);

        String nested = "execute run execute positioned ~ ~ ~ summon acacia_boat run say hi";
        int[] nestedStyles = McFunctionHighlighter.highlight(nested);
        assertStyle(nestedStyles, nested, "summon", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "acacia_boat", 0, McFunctionHighlighter.ENTITY_ID);
        int nestedCoordinate = nested.lastIndexOf("~ ~ ~");
        assertStyle(nestedStyles, nested, "~", nestedCoordinate, McFunctionHighlighter.NUMBER);

        String macro = "summon $(entity)";
        assertStyle(McFunctionHighlighter.highlight(macro), macro, "$(entity)", 0,
                McFunctionHighlighter.MACRO);
    }

    @Test
    void highlightsTeleportFormsAndAliases() {
        String toEntity = "teleport @s @e[type=pig,limit=1]";
        int[] toEntityStyles = McFunctionHighlighter.highlight(toEntity);
        assertStyle(toEntityStyles, toEntity, "teleport", 0, McFunctionHighlighter.COMMAND);
        assertStyle(toEntityStyles, toEntity, "@s", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(toEntityStyles, toEntity, "@e", toEntity.indexOf(" @e") + 1,
                McFunctionHighlighter.SELECTOR);
        assertStyle(toEntityStyles, toEntity, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(toEntityStyles, toEntity, "pig", 0, McFunctionHighlighter.SELECTOR_VALUE);

        String toLocation = "teleport ~1 64 ~-2";
        int[] toLocationStyles = McFunctionHighlighter.highlight(toLocation);
        assertStyle(toLocationStyles, toLocation, "~1", 0, McFunctionHighlighter.NUMBER);
        assertStyle(toLocationStyles, toLocation, "64", 0, McFunctionHighlighter.NUMBER);
        assertStyle(toLocationStyles, toLocation, "~-2", 0, McFunctionHighlighter.NUMBER);

        String targetsLocation = "tp @e[type=pig] 10 70 -3";
        int[] targetsLocationStyles = McFunctionHighlighter.highlight(targetsLocation);
        assertStyle(targetsLocationStyles, targetsLocation, "tp", 0, McFunctionHighlighter.COMMAND);
        assertStyle(targetsLocationStyles, targetsLocation, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(targetsLocationStyles, targetsLocation, "10", 0, McFunctionHighlighter.NUMBER);
        assertStyle(targetsLocationStyles, targetsLocation, "70", 0, McFunctionHighlighter.NUMBER);
        assertStyle(targetsLocationStyles, targetsLocation, "-3", 0, McFunctionHighlighter.NUMBER);

        String rotation = "teleport @s 11 65 -21 90 -30";
        int[] rotationStyles = McFunctionHighlighter.highlight(rotation);
        assertStyle(rotationStyles, rotation, "11", 0, McFunctionHighlighter.NUMBER);
        assertStyle(rotationStyles, rotation, "65", 0, McFunctionHighlighter.NUMBER);
        assertStyle(rotationStyles, rotation, "-21", 0, McFunctionHighlighter.NUMBER);
        assertStyle(rotationStyles, rotation, "90", 0, McFunctionHighlighter.NUMBER);
        assertStyle(rotationStyles, rotation, "-30", 0, McFunctionHighlighter.NUMBER);

        String facingLocation = "tp @s 12 66 -22 facing 13 67 -23";
        int[] facingLocationStyles = McFunctionHighlighter.highlight(facingLocation);
        assertStyle(facingLocationStyles, facingLocation, "facing", 0,
                McFunctionHighlighter.KEYWORD);
        assertStyle(facingLocationStyles, facingLocation, "13", 0, McFunctionHighlighter.NUMBER);
        assertStyle(facingLocationStyles, facingLocation, "67", 0, McFunctionHighlighter.NUMBER);
        assertStyle(facingLocationStyles, facingLocation, "-23", 0, McFunctionHighlighter.NUMBER);

        String facingEntity = "teleport @e[type=pig] 14 68 -24 facing entity @e[type=cow,limit=1] eyes";
        int[] facingEntityStyles = McFunctionHighlighter.highlight(facingEntity);
        assertStyle(facingEntityStyles, facingEntity, "facing", 0,
                McFunctionHighlighter.KEYWORD);
        assertStyle(facingEntityStyles, facingEntity, "entity", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(facingEntityStyles, facingEntity, "@e", facingEntity.indexOf("entity @e") + 7,
                McFunctionHighlighter.SELECTOR);
        assertStyle(facingEntityStyles, facingEntity, "cow", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(facingEntityStyles, facingEntity, "eyes", 0, McFunctionHighlighter.KEYWORD);

        String nested = "execute as @s run tp @s 15 69 -25 facing 16 70 -26";
        int[] nestedStyles = McFunctionHighlighter.highlight(nested);
        assertStyle(nestedStyles, nested, "tp", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "@s", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(nestedStyles, nested, "15", 0, McFunctionHighlighter.NUMBER);
        assertStyle(nestedStyles, nested, "facing", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "-26", 0, McFunctionHighlighter.NUMBER);

        String name = "tp Steve";
        assertStyle(McFunctionHighlighter.highlight(name), name, "Steve", 0,
                McFunctionHighlighter.SELECTOR);
    }

    @Test
    void highlightsEffectCommandTargetsIdsDurationsAndInfinite() {
        String give = "effect give @e[type=pig,limit=1] speed 60 1 true";
        int[] giveStyles = McFunctionHighlighter.highlight(give);
        assertStyle(giveStyles, give, "effect", 0, McFunctionHighlighter.COMMAND);
        assertStyle(giveStyles, give, "give", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(giveStyles, give, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(giveStyles, give, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(giveStyles, give, "pig", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(giveStyles, give, "limit", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(giveStyles, give, "speed", 0, McFunctionHighlighter.ENTITY_ID);
        assertStyle(giveStyles, give, "60", 0, McFunctionHighlighter.NUMBER);
        int amplifierStart = give.indexOf("speed 60 1") + "speed 60 ".length();
        assertStyle(giveStyles, give, "1", amplifierStart, McFunctionHighlighter.NUMBER);
        assertStyle(giveStyles, give, "true", 0, McFunctionHighlighter.KEYWORD);

        String infinite = "effect give @a minecraft:night_vision infinite 0 false";
        int[] infiniteStyles = McFunctionHighlighter.highlight(infinite);
        assertStyle(infiniteStyles, infinite, "effect", 0, McFunctionHighlighter.COMMAND);
        assertStyle(infiniteStyles, infinite, "give", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(infiniteStyles, infinite, "@a", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(infiniteStyles, infinite, "minecraft:night_vision", 0,
                McFunctionHighlighter.ENTITY_ID);
        assertStyle(infiniteStyles, infinite, "infinite", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(infiniteStyles, infinite, "0",
                infinite.indexOf("infinite ") + "infinite ".length(), McFunctionHighlighter.NUMBER);
        assertStyle(infiniteStyles, infinite, "false", 0, McFunctionHighlighter.KEYWORD);

        String clear = "effect clear @e[type=zombie] poison";
        int[] clearStyles = McFunctionHighlighter.highlight(clear);
        assertStyle(clearStyles, clear, "effect", 0, McFunctionHighlighter.COMMAND);
        assertStyle(clearStyles, clear, "clear", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(clearStyles, clear, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(clearStyles, clear, "zombie", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(clearStyles, clear, "poison", 0, McFunctionHighlighter.ENTITY_ID);

        String nested = "execute as @s run effect give @s speed 5";
        int[] nestedStyles = McFunctionHighlighter.highlight(nested);
        assertStyle(nestedStyles, nested, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "effect", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "give", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "speed", 0, McFunctionHighlighter.ENTITY_ID);
        assertStyle(nestedStyles, nested, "5", 0, McFunctionHighlighter.NUMBER);
    }

    @Test
    void highlightsKillCommandAndTargetSelector() {
        String line = "kill @e[type=pig,scores={pts=1..}]";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "kill", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "pig", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(styles, line, "scores", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "pts", 0, McFunctionHighlighter.OBJECTIVE);

        String nested = "execute as @s run kill @s";
        int[] nestedStyles = McFunctionHighlighter.highlight(nested);
        assertStyle(nestedStyles, nested, "kill", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "@s", nested.indexOf("kill") + "kill ".length(),
                McFunctionHighlighter.SELECTOR);
    }

    @Test
    void highlightsPositionedCoordinatesAndPositionedAsTargets() {
        String line = "execute positioned ~1.5 ~-2 ~ positioned as @e[type=pig] run say hi";
        int[] styles = McFunctionHighlighter.highlight(line);

        int firstPositioned = line.indexOf("positioned");
        assertStyle(styles, line, "positioned", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "~1.5", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "~-2", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "~", firstPositioned + "positioned ~1.5 ~-2 ".length(),
                McFunctionHighlighter.NUMBER);
        int secondPositioned = line.indexOf("positioned", firstPositioned + 1);
        assertStyle(styles, line, "positioned", secondPositioned, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "as", secondPositioned, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "pig", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(styles, line, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "say", 0, McFunctionHighlighter.COMMAND);
    }

    @Test
    void highlightsExecuteInDimensionArgument() {
        String line = "execute in minecraft:the_nether positioned 8 64 -8"
                + " run execute in the_end run say hi";
        int[] styles = McFunctionHighlighter.highlight(line);

        assertStyle(styles, line, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "in", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "minecraft:the_nether", 0, McFunctionHighlighter.ENTITY_ID);
        assertStyle(styles, line, "positioned", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "8", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "64", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "-8", 0, McFunctionHighlighter.NUMBER);
        int secondIn = line.indexOf("in", line.indexOf("run"));
        assertStyle(styles, line, "in", secondIn, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "the_end", 0, McFunctionHighlighter.ENTITY_ID);
        assertStyle(styles, line, "say", 0, McFunctionHighlighter.COMMAND);

        String macro = "execute in $(dim) run say hi";
        int[] macroStyles = McFunctionHighlighter.highlight(macro);
        assertStyle(macroStyles, macro, "in", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(macroStyles, macro, "$(dim)", 0, McFunctionHighlighter.MACRO);
    }

    @Test
    void highlightsTagCommandSelectorAndSubcommand() {
        String line = "tag @e[tag=farm,type=pig] add farm";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "tag", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "tag", line.indexOf("[tag=") + 1,
                McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "farm", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(styles, line, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "pig", 0, McFunctionHighlighter.SELECTOR_VALUE);
        int add = line.lastIndexOf(" add");
        assertEquals(McFunctionHighlighter.KEYWORD, styles[add + 1],
                "tag 的 add 子命令应高亮为关键字");
        assertStyle(styles, line, "farm", add + 1, McFunctionHighlighter.TAG_NAME);

        String remove = "tag @e[tag=farm] remove farm";
        int[] removeStyles = McFunctionHighlighter.highlight(remove);
        assertStyle(removeStyles, remove, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(removeStyles, remove, "tag", remove.indexOf("[tag=") + 1,
                McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(removeStyles, remove, "farm", 0, McFunctionHighlighter.SELECTOR_VALUE);
        int removeIndex = remove.lastIndexOf(" remove");
        assertStyle(removeStyles, remove, "remove", removeIndex + 1, McFunctionHighlighter.KEYWORD);
        assertStyle(removeStyles, remove, "farm", removeIndex + 1, McFunctionHighlighter.TAG_NAME);

        String literalTarget = "tag Alice add marked";
        int[] literalStyles = McFunctionHighlighter.highlight(literalTarget);
        assertStyle(literalStyles, literalTarget, "Alice", 0, McFunctionHighlighter.PLAIN);
        assertStyle(literalStyles, literalTarget, "marked", 0, McFunctionHighlighter.TAG_NAME);

        String nested = "execute run tag @s remove marked";
        int[] nestedStyles = McFunctionHighlighter.highlight(nested);
        assertStyle(nestedStyles, nested, "tag", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "remove", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "marked", 0, McFunctionHighlighter.TAG_NAME);

        String dotted = "tag @e remove my.tag";
        int[] dottedStyles = McFunctionHighlighter.highlight(dotted);
        assertStyle(dottedStyles, dotted, "my.tag", 0, McFunctionHighlighter.TAG_NAME);
    }

    @Test
    void highlightsScoreboardObjectivesAddNameCriteriaAndDisplayName() {
        String line = "scoreboard objectives add vmr.run minecraft.mined:minecraft.oak_log "
                + "{\"text\":\"❤ Health\",\"color\":\"#FF0000\"}";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "scoreboard", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "objectives", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "add", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "vmr.run", 0, McFunctionHighlighter.OBJECTIVE);
        assertEquals(McFunctionHighlighter.OBJECTIVE, styles[line.indexOf("run")],
                "名字 vmr.run 中的 run 属于 objective 名称，不应被高亮成 execute 的 run 子命令");
        assertStyle(styles, line, "minecraft.mined:minecraft.oak_log", 0, McFunctionHighlighter.CRITERIA);
        assertStyle(styles, line, "\"text\"", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "\"❤ Health\"", 0, McFunctionHighlighter.STRING);
        assertStyle(styles, line, "\"#FF0000\"", 0, McFunctionHighlighter.STRING);

        String nested = "execute if entity @a run scoreboard objectives add vmr.run "
                + "minecraft.mined:minecraft.oak_log";
        int[] nestedStyles = McFunctionHighlighter.highlight(nested);
        assertStyle(nestedStyles, nested, "scoreboard", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "objectives", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "add", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "vmr.run", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(nestedStyles, nested, "minecraft.mined:minecraft.oak_log", 0,
                McFunctionHighlighter.CRITERIA);
    }

    @Test
    void highlightsScoreboardObjectivesRemoveObjectiveLikeAdd() {
        String line = "scoreboard objectives remove vmr.run";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "scoreboard", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "objectives", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "remove", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "vmr.run", 0, McFunctionHighlighter.OBJECTIVE);
        assertEquals(McFunctionHighlighter.OBJECTIVE, styles[line.indexOf("run")],
                "objective 名中的 run 不应被当作 execute 子命令");

        String nested = "execute run scoreboard objectives remove vmr.run";
        int[] nestedStyles = McFunctionHighlighter.highlight(nested);
        assertStyle(nestedStyles, nested, "scoreboard", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "objectives", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "remove", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "vmr.run", 0, McFunctionHighlighter.OBJECTIVE);
    }

    @Test
    void highlightsScoreboardPlayersSetAddAndRemoveForms() {
        String line = "scoreboard players set @a[type=player] vmr.run -12";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "scoreboard", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "players", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "set", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "@a", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "player", line.indexOf("type=player") + 5,
                McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(styles, line, "vmr.run", 0, McFunctionHighlighter.OBJECTIVE);
        assertEquals(McFunctionHighlighter.OBJECTIVE, styles[line.indexOf("run")],
                "vmr.run 中的 run 属于 scoreboard objective 名称");
        assertStyle(styles, line, "-12", 0, McFunctionHighlighter.NUMBER);
        String literal = "scoreboard players set Alex points 42";
        assertStyle(McFunctionHighlighter.highlight(literal), literal, "Alex", 0,
                McFunctionHighlighter.OBJECTIVE);

        String add = "scoreboard players add @a[type=player] vmr.run 12";
        int[] addStyles = McFunctionHighlighter.highlight(add);
        assertStyle(addStyles, add, "add", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(addStyles, add, "@a", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(addStyles, add, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(addStyles, add, "player", add.indexOf("type=player") + 5,
                McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(addStyles, add, "vmr.run", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(addStyles, add, "12", 0, McFunctionHighlighter.NUMBER);

        String remove = "scoreboard players remove Alex points 2";
        int[] removeStyles = McFunctionHighlighter.highlight(remove);
        assertStyle(removeStyles, remove, "remove", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(removeStyles, remove, "Alex", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(removeStyles, remove, "points", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(removeStyles, remove, "2", 0, McFunctionHighlighter.NUMBER);

        String nested = "execute if predicate luisb1202:random2 run scoreboard players add "
                + "@s[tag=afijo_aplastante] q_aplastante 3";
        int[] nestedStyles = McFunctionHighlighter.highlight(nested);
        assertStyle(nestedStyles, nested, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "if", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "predicate", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "luisb1202:random2", 0,
                McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(nestedStyles, nested, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "scoreboard", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "players", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "add", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "@s", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(nestedStyles, nested, "tag", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(nestedStyles, nested, "afijo_aplastante", 0,
                McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(nestedStyles, nested, "q_aplastante", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(nestedStyles, nested, "3", 0, McFunctionHighlighter.NUMBER);
    }

    @Test
    void highlightsScoreboardPlayersEnableForm() {
        String line = "scoreboard players enable @a[type=player] vmr.run";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "scoreboard", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "players", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "enable", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "@a", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "player", line.indexOf("type=player") + 5,
                McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(styles, line, "vmr.run", 0, McFunctionHighlighter.OBJECTIVE);
    }

    private static void assertStyle(int[] styles, String line, String token, int fromIndex, int expected) {
        int start = line.indexOf(token, fromIndex);
        assertTrue(start >= 0, "测试文本中找不到 token: " + token);
        for (int i = start; i < start + token.length(); i++) {
            assertEquals(expected, styles[i], "样式错误于 token=" + token + " offset=" + i);
        }
    }

    @Test
    void highlightsScoreboardPlayersOperationTargetsObjectivesAndOperators() {
        String line = "scoreboard players operation @a[type=player] vmr.run += Alex points";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "scoreboard", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "players", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "operation", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "@a", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "vmr.run", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(styles, line, "+=", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "Alex", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(styles, line, "points", 0, McFunctionHighlighter.OBJECTIVE);
        assertEquals(McFunctionHighlighter.OBJECTIVE, styles[line.indexOf("run")],
                "vmr.run 中的 run 属于记分项名称");

        String swap = "execute run scoreboard players operation * points >< Alex points";
        int[] swapStyles = McFunctionHighlighter.highlight(swap);
        assertStyle(swapStyles, swap, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(swapStyles, swap, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(swapStyles, swap, "scoreboard", 0, McFunctionHighlighter.COMMAND);
        assertStyle(swapStyles, swap, "operation", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(swapStyles, swap, "><", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(swapStyles, swap, "Alex", 0, McFunctionHighlighter.OBJECTIVE);
    }

    @Test
    void highlightsCommandsKeywordsStringsNumbersAndComments() {
        String line = "execute if data storage demo:data list[1] run say \"hello\"";
        int[] styles = McFunctionHighlighter.highlight(line);

        assertEquals(line.length(), styles.length);
        assertStyle(styles, line, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "if", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "data", 8, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "storage", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "say", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "\"hello\"", 0, McFunctionHighlighter.STRING);
        assertStyle(styles, line, "1", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "demo:data", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(styles, line, "list", 0, McFunctionHighlighter.BLOCK_STATE);

        String literal = "data modify storage t:d n set value {s:\"a#b\", c:1.5f, flag:true} # tail";
        int[] literalStyles = McFunctionHighlighter.highlight(literal);
        assertStyle(literalStyles, literal, "data", 0, McFunctionHighlighter.COMMAND);
        assertStyle(literalStyles, literal, "modify", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(literalStyles, literal, "storage", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(literalStyles, literal, "set", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(literalStyles, literal, "value", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(literalStyles, literal, "\"a#b\"", 0, McFunctionHighlighter.STRING);
        assertStyle(literalStyles, literal, "1.5f", 0, McFunctionHighlighter.NUMBER);
        assertStyle(literalStyles, literal, "true", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(literalStyles, literal, "# tail", 0, McFunctionHighlighter.PLAIN);
        assertStyle(literalStyles, literal, "t:d", 0, McFunctionHighlighter.OBJECTIVE);

        String commentLine = "# execute is only a comment \"string\" 123";
        int[] commentStyles = McFunctionHighlighter.highlight(commentLine);
        for (int i = 0; i < commentLine.length(); i++) {
            assertEquals(McFunctionHighlighter.COMMENT, commentStyles[i]);
        }

        String leadingWhitespaceHash = "   # execute is only a comment \"string\" 123";
        int[] notCommentStyles = McFunctionHighlighter.highlight(leadingWhitespaceHash);
        for (int i = 0; i < leadingWhitespaceHash.length(); i++) {
            assertEquals(McFunctionHighlighter.PLAIN, notCommentStyles[i]);
        }
    }

    @Test
    void sayRemainderIsMessageAndDoesNotTreatHashAsComment() {
        String line = "say hello # this is still message \"quoted\"";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "say", 0, McFunctionHighlighter.COMMAND);
        for (int i = 3; i < line.length(); i++) {
            assertEquals(McFunctionHighlighter.STRING, styles[i], "say 消息 offset=" + i);
        }
        String emptySay = "say";
        assertEquals(emptySay.length(), McFunctionHighlighter.highlight(emptySay).length);
        assertStyle(McFunctionHighlighter.highlight(emptySay), emptySay, "say", 0, McFunctionHighlighter.COMMAND);
    }

    @Test
    void tellrawTargetsUseSelectorColorsAndTextComponentsUseJsonColors() {
        String line = "tellraw @s {\"text\":\"VeinMiner enabled for you.\",\"color\":\"green\"}";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "tellraw", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "@s", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "\"text\"", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "\"VeinMiner enabled for you.\"", 0, McFunctionHighlighter.STRING);
        assertStyle(styles, line, "\"color\"", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "\"green\"", 0, McFunctionHighlighter.STRING);

        String nested = "execute run tellraw @s {\"text\":\"hi\"}";
        int[] nestedStyles = McFunctionHighlighter.highlight(nested);
        assertStyle(nestedStyles, nested, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "tellraw", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "@s", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(nestedStyles, nested, "\"text\"", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "\"hi\"", 0, McFunctionHighlighter.STRING);
    }

    @Test
    void dataRemoveEntityPathKeysUsePathColorsNotCommandColors() {
        String line = "data remove entity @s data.cursor";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "data", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "remove", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "entity", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "@s", 0, McFunctionHighlighter.SELECTOR);
        int pathStart = line.indexOf("data.cursor");
        assertStyle(styles, line, "data", pathStart, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(styles, line, "cursor", 0, McFunctionHighlighter.BLOCK_STATE);

        String execute = "execute as @s run data remove entity @s data.cursor";
        int[] executeStyles = McFunctionHighlighter.highlight(execute);
        int executePathStart = execute.indexOf("data.cursor");
        assertStyle(executeStyles, execute, "data", executePathStart,
                McFunctionHighlighter.BLOCK_STATE);
        assertStyle(executeStyles, execute, "cursor", 0, McFunctionHighlighter.BLOCK_STATE);

        String macro = "$data remove entity @s data.cursor";
        int[] macroStyles = McFunctionHighlighter.highlight(macro);
        int macroPathStart = macro.indexOf("data.cursor");
        assertStyle(macroStyles, macro, "data", macroPathStart,
                McFunctionHighlighter.BLOCK_STATE);
        assertStyle(macroStyles, macro, "cursor", 0, McFunctionHighlighter.BLOCK_STATE);
    }

    @Test
    void highlightsMacroPlaceholdersAndNumbersWithSuffixes() {
        String line = "data modify storage t:d n compute add value $(amount) 1b -2.5f .5d 1e3";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "$(amount)", 0, McFunctionHighlighter.MACRO);
        assertStyle(styles, line, "compute", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "add", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "value", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "1b", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "-2.5f", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, ".5d", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "1e3", 0, McFunctionHighlighter.NUMBER);

        String malformed = "say $(unfinished rest";
        int[] malformedStyles = McFunctionHighlighter.highlight(malformed);
        // 格式不合法的占位符保持消息字符串样式。
        assertEquals(McFunctionHighlighter.STRING, malformedStyles[malformed.indexOf('$')]);
    }

    @Test
    void highlightsMacroPrefixAndPlaceholdersWithInverseMacroStyle() {
        String line = "$say hello $(name) and $(other)";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "$", 0, McFunctionHighlighter.MACRO);
        assertStyle(styles, line, "say", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "hello", 0, McFunctionHighlighter.STRING);
        assertStyle(styles, line, "$(name)", 0, McFunctionHighlighter.MACRO);
        assertStyle(styles, line, "$(other)", 0, McFunctionHighlighter.MACRO);

        String data = "$data modify storage t:d n compute add value $(amount)";
        int[] dataStyles = McFunctionHighlighter.highlight(data);
        assertStyle(dataStyles, data, "$", 0, McFunctionHighlighter.MACRO);
        assertStyle(dataStyles, data, "data", 0, McFunctionHighlighter.COMMAND);
        assertStyle(dataStyles, data, "modify", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(dataStyles, data, "storage", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(dataStyles, data, "t:d", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(dataStyles, data, "$(amount)", 0, McFunctionHighlighter.MACRO);
    }

    @Test
    void stringsHonorEscapesAndUnterminatedStringsExtendToEnd() {
        String line = "data modify storage t:d n set value \"a\\\"b#c\" 'x\\'y'";
        int[] styles = McFunctionHighlighter.highlight(line);
        for (int i = line.indexOf("\"a"); i < line.indexOf(" 'x"); i++) {
            assertEquals(McFunctionHighlighter.STRING, styles[i], "双引号字符串 offset=" + i);
        }
        for (int i = line.indexOf("'x"); i < line.length(); i++) {
            assertEquals(McFunctionHighlighter.STRING, styles[i], "单引号字符串 offset=" + i);
        }

        String unfinished = "data modify storage t:d n set value \"unterminated # not a comment";
        int[] unfinishedStyles = McFunctionHighlighter.highlight(unfinished);
        for (int i = unfinished.indexOf('"'); i < unfinished.length(); i++) {
            assertEquals(McFunctionHighlighter.STRING, unfinishedStyles[i]);
        }
        assertTrue(unfinishedStyles.length == unfinished.length());
    }

    @Test
    void highlightsFunctionNameAfterDirectFunctionAndInsideExecuteRun() {
        String direct = "function __redscript_tool__:new_class with storage demo:data args";
        int[] directStyles = McFunctionHighlighter.highlight(direct);
        assertStyle(directStyles, direct, "function", 0, McFunctionHighlighter.COMMAND);
        assertStyle(directStyles, direct, "__redscript_tool__:new_class", 0, McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(directStyles, direct, "with", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(directStyles, direct, "storage", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(directStyles, direct, "demo:data", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(directStyles, direct, "args", 0, McFunctionHighlighter.BLOCK_STATE);

        String macroCall = "function vm:detection/scan_owned with storage vm:runtime owner";
        int[] macroCallStyles = McFunctionHighlighter.highlight(macroCall);
        assertStyle(macroCallStyles, macroCall, "function", 0, McFunctionHighlighter.COMMAND);
        assertStyle(macroCallStyles, macroCall, "vm:detection/scan_owned", 0,
                McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(macroCallStyles, macroCall, "with", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(macroCallStyles, macroCall, "storage", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(macroCallStyles, macroCall, "vm:runtime", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(macroCallStyles, macroCall, "owner", 0, McFunctionHighlighter.BLOCK_STATE);

        String entityCall = "function vm:detection/check_present with entity @s data";
        int[] entityCallStyles = McFunctionHighlighter.highlight(entityCall);
        assertStyle(entityCallStyles, entityCall, "function", 0, McFunctionHighlighter.COMMAND);
        assertStyle(entityCallStyles, entityCall, "vm:detection/check_present", 0,
                McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(entityCallStyles, entityCall, "with", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(entityCallStyles, entityCall, "entity", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(entityCallStyles, entityCall, "@s", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(entityCallStyles, entityCall, "data", 0, McFunctionHighlighter.BLOCK_STATE);

        String macroFunction = "$function demo:lib/scan with storage t:d args";
        int[] macroFunctionStyles = McFunctionHighlighter.highlight(macroFunction);
        assertStyle(macroFunctionStyles, macroFunction, "$", 0, McFunctionHighlighter.MACRO);
        assertStyle(macroFunctionStyles, macroFunction, "function", 0, McFunctionHighlighter.COMMAND);
        assertStyle(macroFunctionStyles, macroFunction, "demo:lib/scan", 0,
                McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(macroFunctionStyles, macroFunction, "storage", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(macroFunctionStyles, macroFunction, "t:d", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(macroFunctionStyles, macroFunction, "args", 0, McFunctionHighlighter.BLOCK_STATE);

        String nested = "execute store result storage minecraft:__memory__ new_tmp int 1 run function "
                + "__redscript_tool__:new_class";
        int[] nestedStyles = McFunctionHighlighter.highlight(nested);
        assertStyle(nestedStyles, nested, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(nestedStyles, nested, "function", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "__redscript_tool__:new_class", 0,
                McFunctionHighlighter.FUNCTION_NAME);

        String returned = "return run function __redscript_tool__:new_class_1 with storage demo:data args";
        int[] returnedStyles = McFunctionHighlighter.highlight(returned);
        assertStyle(returnedStyles, returned, "return", 0, McFunctionHighlighter.COMMAND);
        assertStyle(returnedStyles, returned, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(returnedStyles, returned, "function", 0, McFunctionHighlighter.COMMAND);
        assertStyle(returnedStyles, returned, "__redscript_tool__:new_class_1", 0,
                McFunctionHighlighter.FUNCTION_NAME);

        String conditioned = "execute if function demo:lib/check run say ok";
        int[] conditionedStyles = McFunctionHighlighter.highlight(conditioned);
        assertStyle(conditionedStyles, conditioned, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(conditionedStyles, conditioned, "if", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(conditionedStyles, conditioned, "function", 0, McFunctionHighlighter.COMMAND);
        assertStyle(conditionedStyles, conditioned, "demo:lib/check", 0, McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(conditionedStyles, conditioned, "run", 0, McFunctionHighlighter.KEYWORD);

        String tagCall = "function #demo:test # tail";
        int[] tagStyles = McFunctionHighlighter.highlight(tagCall);
        assertStyle(tagStyles, tagCall, "function", 0, McFunctionHighlighter.COMMAND);
        assertStyle(tagStyles, tagCall, "#demo:test", 0, McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(tagStyles, tagCall, "# tail", 0, McFunctionHighlighter.PLAIN);

        String randomRoll = "random roll 5..10 demo:test";
        int[] randomRollStyles = McFunctionHighlighter.highlight(randomRoll);
        assertStyle(randomRollStyles, randomRoll, "random", 0, McFunctionHighlighter.COMMAND);
        assertStyle(randomRollStyles, randomRoll, "roll", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(randomRollStyles, randomRoll, "5..10", 0, McFunctionHighlighter.NUMBER);

        String randomReset = "random reset demo:test 42 false true";
        int[] randomResetStyles = McFunctionHighlighter.highlight(randomReset);
        assertStyle(randomResetStyles, randomReset, "random", 0, McFunctionHighlighter.COMMAND);
        assertStyle(randomResetStyles, randomReset, "reset", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(randomResetStyles, randomReset, "42", 0, McFunctionHighlighter.NUMBER);
        assertStyle(randomResetStyles, randomReset, "false", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(randomResetStyles, randomReset, "true", 0, McFunctionHighlighter.KEYWORD);

        String fake = "say function not_a_call and __redscript_tool__:new_class";
        int[] fakeStyles = McFunctionHighlighter.highlight(fake);
        assertStyle(fakeStyles, fake, "function", 0, McFunctionHighlighter.STRING);
        assertStyle(fakeStyles, fake, "not_a_call", 0, McFunctionHighlighter.STRING);
        for (int i = 0; i < fakeStyles.length; i++) {
            assertTrue(fakeStyles[i] != McFunctionHighlighter.FUNCTION_NAME);
        }

        String commented = "function __redscript_tool__:new_class # tail";
        int[] commentedStyles = McFunctionHighlighter.highlight(commented);
        assertStyle(commentedStyles, commented, "__redscript_tool__:new_class", 0,
                McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(commentedStyles, commented, "# tail", 0, McFunctionHighlighter.PLAIN);
    }

    @Test
    void highlightsGameRuleNameAfterDirectAndNestedGameruleCommands() {
        String camel = "gamerule keepInventory true";
        int[] camelStyles = McFunctionHighlighter.highlight(camel);
        assertStyle(camelStyles, camel, "gamerule", 0, McFunctionHighlighter.COMMAND);
        assertStyle(camelStyles, camel, "keepInventory", 0, McFunctionHighlighter.GAME_RULE);
        assertStyle(camelStyles, camel, "true", 0, McFunctionHighlighter.KEYWORD);

        String snake = "gamerule keep_inventory false";
        int[] snakeStyles = McFunctionHighlighter.highlight(snake);
        assertStyle(snakeStyles, snake, "keep_inventory", 0, McFunctionHighlighter.GAME_RULE);
        assertStyle(snakeStyles, snake, "false", 0, McFunctionHighlighter.KEYWORD);

        String nested = "execute run gamerule random_tick_speed 5";
        int[] nestedStyles = McFunctionHighlighter.highlight(nested);
        assertStyle(nestedStyles, nested, "gamerule", 0, McFunctionHighlighter.COMMAND);
        assertStyle(nestedStyles, nested, "random_tick_speed", 0, McFunctionHighlighter.GAME_RULE);
        assertStyle(nestedStyles, nested, "5", 0, McFunctionHighlighter.NUMBER);

        String unknown = "gamerule not_a_rule true";
        int[] unknownStyles = McFunctionHighlighter.highlight(unknown);
        assertStyle(unknownStyles, unknown, "not_a_rule", 0, McFunctionHighlighter.GAME_RULE);

        String macroName = "gamerule $(rule) true";
        int[] macroStyles = McFunctionHighlighter.highlight(macroName);
        assertStyle(macroStyles, macroName, "$(rule)", 0, McFunctionHighlighter.MACRO);
        assertStyle(macroStyles, macroName, "true", 0, McFunctionHighlighter.KEYWORD);

        String message = "say gamerule keepInventory";
        int[] messageStyles = McFunctionHighlighter.highlight(message);
        for (int i = message.indexOf(' '); i < message.length(); i++) {
            assertEquals(McFunctionHighlighter.STRING, messageStyles[i]);
        }
    }

    @Test
    void highlightsDataTargetsPathsSnbtActionsAndConditions() {
        String storage = "data get storage t:d stack[0].value 2.5";
        int[] storageStyles = McFunctionHighlighter.highlight(storage);
        assertStyle(storageStyles, storage, "data", 0, McFunctionHighlighter.COMMAND);
        assertStyle(storageStyles, storage, "get", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(storageStyles, storage, "storage", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(storageStyles, storage, "t:d", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(storageStyles, storage, "stack", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(storageStyles, storage, "0", 0, McFunctionHighlighter.NUMBER);
        assertStyle(storageStyles, storage, "value", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(storageStyles, storage, "2.5", 0, McFunctionHighlighter.NUMBER);

        String block = "data get block ~ 70 ~-2 Items[0].id";
        int[] blockStyles = McFunctionHighlighter.highlight(block);
        assertStyle(blockStyles, block, "block", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(blockStyles, block, "~", block.indexOf("~"), McFunctionHighlighter.NUMBER);
        assertStyle(blockStyles, block, "70", 0, McFunctionHighlighter.NUMBER);
        assertStyle(blockStyles, block, "~-2", 0, McFunctionHighlighter.NUMBER);
        assertStyle(blockStyles, block, "Items", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(blockStyles, block, "0", 0, McFunctionHighlighter.NUMBER);
        assertStyle(blockStyles, block, "id", 0, McFunctionHighlighter.BLOCK_STATE);

        String entity = "data get entity 00000005-0000-0006-0000-000700000008 Health 2.5";
        int[] entityStyles = McFunctionHighlighter.highlight(entity);
        assertStyle(entityStyles, entity, "entity", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(entityStyles, entity, "00000005-0000-0006-0000-000700000008", 0,
                McFunctionHighlighter.SELECTOR);
        assertStyle(entityStyles, entity, "Health", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(entityStyles, entity, "2.5", 0, McFunctionHighlighter.NUMBER);

        String selector = "data get entity @e[type=!#minecraft:pigs,tag=test] Health";
        int[] selectorStyles = McFunctionHighlighter.highlight(selector);
        assertStyle(selectorStyles, selector, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(selectorStyles, selector, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(selectorStyles, selector, "#minecraft:pigs", 0,
                McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(selectorStyles, selector, "tag", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(selectorStyles, selector, "test", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(selectorStyles, selector, "Health", 0, McFunctionHighlighter.BLOCK_STATE);

        String quoted = "data get entity \"Piggy\" Health";
        int[] quotedStyles = McFunctionHighlighter.highlight(quoted);
        assertStyle(quotedStyles, quoted, "\"Piggy\"", 0, McFunctionHighlighter.STRING);
        assertStyle(quotedStyles, quoted, "Health", 0, McFunctionHighlighter.BLOCK_STATE);

        String remove = "data remove storage t:d list[0,2,-1].value";
        int[] removeStyles = McFunctionHighlighter.highlight(remove);
        assertStyle(removeStyles, remove, "remove", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(removeStyles, remove, "t:d", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(removeStyles, remove, "list", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(removeStyles, remove, "2", remove.indexOf("2"), McFunctionHighlighter.NUMBER);
        assertStyle(removeStyles, remove, "-1", 0, McFunctionHighlighter.NUMBER);
        assertStyle(removeStyles, remove, "value", 0, McFunctionHighlighter.BLOCK_STATE);

        String removeBlock = "data remove block ~1 72 ~-2 Items[0].count";
        int[] removeBlockStyles = McFunctionHighlighter.highlight(removeBlock);
        assertStyle(removeBlockStyles, removeBlock, "remove", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(removeBlockStyles, removeBlock, "block", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(removeBlockStyles, removeBlock, "~1", 0, McFunctionHighlighter.NUMBER);
        assertStyle(removeBlockStyles, removeBlock, "72", 0, McFunctionHighlighter.NUMBER);
        assertStyle(removeBlockStyles, removeBlock, "~-2", 0, McFunctionHighlighter.NUMBER);
        assertStyle(removeBlockStyles, removeBlock, "Items", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(removeBlockStyles, removeBlock, "0", 0, McFunctionHighlighter.NUMBER);
        assertStyle(removeBlockStyles, removeBlock, "count", 0, McFunctionHighlighter.BLOCK_STATE);

        String removeEntity = "data remove entity @s data.items[1]";
        int[] removeEntityStyles = McFunctionHighlighter.highlight(removeEntity);
        assertStyle(removeEntityStyles, removeEntity, "remove", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(removeEntityStyles, removeEntity, "entity", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(removeEntityStyles, removeEntity, "@s", 0, McFunctionHighlighter.SELECTOR);
        int removeEntityPath = removeEntity.indexOf("data.items");
        assertStyle(removeEntityStyles, removeEntity, "data", removeEntityPath,
                McFunctionHighlighter.BLOCK_STATE);
        assertStyle(removeEntityStyles, removeEntity, "items", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(removeEntityStyles, removeEntity, "1", 0, McFunctionHighlighter.NUMBER);

        String merge = "data merge storage t:d {nested:{value:1},flag:true}";
        int[] mergeStyles = McFunctionHighlighter.highlight(merge);
        assertStyle(mergeStyles, merge, "merge", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(mergeStyles, merge, "t:d", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(mergeStyles, merge, "nested", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(mergeStyles, merge, "value", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(mergeStyles, merge, "1", 0, McFunctionHighlighter.NUMBER);
        assertStyle(mergeStyles, merge, "flag", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(mergeStyles, merge, "true", 0, McFunctionHighlighter.KEYWORD);

        String mergeBlock = "data merge block ~ 70 ~-2 {nested:{value:1},flag:true}";
        int[] mergeBlockStyles = McFunctionHighlighter.highlight(mergeBlock);
        assertStyle(mergeBlockStyles, mergeBlock, "merge", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(mergeBlockStyles, mergeBlock, "block", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(mergeBlockStyles, mergeBlock, "~", mergeBlock.indexOf("block ~") + "block ".length(),
                McFunctionHighlighter.NUMBER);
        assertStyle(mergeBlockStyles, mergeBlock, "70", 0, McFunctionHighlighter.NUMBER);
        assertStyle(mergeBlockStyles, mergeBlock, "~-2", 0, McFunctionHighlighter.NUMBER);
        assertStyle(mergeBlockStyles, mergeBlock, "nested", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(mergeBlockStyles, mergeBlock, "value", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(mergeBlockStyles, mergeBlock, "flag", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(mergeBlockStyles, mergeBlock, "true", 0, McFunctionHighlighter.KEYWORD);

        String mergeEntity = "data merge entity @e[type=pig,limit=1] {nested:{value:1}}";
        int[] mergeEntityStyles = McFunctionHighlighter.highlight(mergeEntity);
        assertStyle(mergeEntityStyles, mergeEntity, "merge", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(mergeEntityStyles, mergeEntity, "entity", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(mergeEntityStyles, mergeEntity, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(mergeEntityStyles, mergeEntity, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(mergeEntityStyles, mergeEntity, "pig", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(mergeEntityStyles, mergeEntity, "limit", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(mergeEntityStyles, mergeEntity, "nested", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(mergeEntityStyles, mergeEntity, "value", 0, McFunctionHighlighter.BLOCK_STATE);

        String modifyEntity = "execute if predicate luisb1202:random2.5 run data modify entity "
                + "@s[tag=afijo_infernal,tag=!b4_h8_enem,tag=!no_estigia] "
                + "DeathLootTable set value \"luisb1202:entities/estigia\"";
        int[] modifyEntityStyles = McFunctionHighlighter.highlight(modifyEntity);
        assertStyle(modifyEntityStyles, modifyEntity, "data", 0, McFunctionHighlighter.COMMAND);
        assertStyle(modifyEntityStyles, modifyEntity, "modify", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(modifyEntityStyles, modifyEntity, "entity", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(modifyEntityStyles, modifyEntity, "@s", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(modifyEntityStyles, modifyEntity, "tag", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(modifyEntityStyles, modifyEntity, "afijo_infernal", 0,
                McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(modifyEntityStyles, modifyEntity, "!b4_h8_enem", 0,
                McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(modifyEntityStyles, modifyEntity, "!no_estigia", 0,
                McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(modifyEntityStyles, modifyEntity, "DeathLootTable", 0,
                McFunctionHighlighter.BLOCK_STATE);
        assertStyle(modifyEntityStyles, modifyEntity, "set", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(modifyEntityStyles, modifyEntity, "value", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(modifyEntityStyles, modifyEntity, "\"luisb1202:entities/estigia\"", 0,
                McFunctionHighlighter.STRING);
        assertStyle(modifyEntityStyles, modifyEntity, "luisb1202:random2.5", 0,
                McFunctionHighlighter.FUNCTION_NAME);

        String modifyBlock = "data modify block ~ 70 ~-2 nested.value set value {a:1}";
        int[] modifyBlockStyles = McFunctionHighlighter.highlight(modifyBlock);
        assertStyle(modifyBlockStyles, modifyBlock, "block", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(modifyBlockStyles, modifyBlock, "~", modifyBlock.indexOf("block ~") + "block ".length(),
                McFunctionHighlighter.NUMBER);
        assertStyle(modifyBlockStyles, modifyBlock, "70", 0, McFunctionHighlighter.NUMBER);
        assertStyle(modifyBlockStyles, modifyBlock, "~-2", 0, McFunctionHighlighter.NUMBER);
        assertStyle(modifyBlockStyles, modifyBlock, "nested", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(modifyBlockStyles, modifyBlock, "value", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(modifyBlockStyles, modifyBlock, "set", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(modifyBlockStyles, modifyBlock, "a", modifyBlock.indexOf("{a:") + 1,
                McFunctionHighlighter.BLOCK_STATE);

        String snbt = "data modify storage t:d data.value.set set value "
                + "{data:{get:1},value:2,list:[1,2],flag:true}";
        int[] snbtStyles = McFunctionHighlighter.highlight(snbt);
        assertStyle(snbtStyles, snbt, "modify", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(snbtStyles, snbt, "t:d", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(snbtStyles, snbt, "data", snbt.indexOf("data.value"), McFunctionHighlighter.BLOCK_STATE);
        assertStyle(snbtStyles, snbt, "value", snbt.indexOf("value.set"), McFunctionHighlighter.BLOCK_STATE);
        assertStyle(snbtStyles, snbt, "set", snbt.indexOf("value.set") + 6,
                McFunctionHighlighter.BLOCK_STATE);
        assertStyle(snbtStyles, snbt, "set", snbt.indexOf(".set set") + 5,
                McFunctionHighlighter.KEYWORD);
        assertStyle(snbtStyles, snbt, "data", snbt.indexOf("{data:"), McFunctionHighlighter.BLOCK_STATE);
        assertStyle(snbtStyles, snbt, "get", snbt.indexOf("get:"), McFunctionHighlighter.BLOCK_STATE);
        assertStyle(snbtStyles, snbt, "value", snbt.indexOf("value:2"), McFunctionHighlighter.BLOCK_STATE);
        assertStyle(snbtStyles, snbt, "list", snbt.indexOf("list:"), McFunctionHighlighter.BLOCK_STATE);
        assertStyle(snbtStyles, snbt, "flag", snbt.indexOf("flag:"), McFunctionHighlighter.BLOCK_STATE);
        assertStyle(snbtStyles, snbt, "true", 0, McFunctionHighlighter.KEYWORD);

        String compute = "data modify storage t:d n set compute default integer {value:5}";
        int[] computeStyles = McFunctionHighlighter.highlight(compute);
        assertStyle(computeStyles, compute, "n", compute.indexOf("t:d n") + 4,
                McFunctionHighlighter.BLOCK_STATE);
        assertStyle(computeStyles, compute, "set", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(computeStyles, compute, "compute", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(computeStyles, compute, "default", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(computeStyles, compute, "integer", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(computeStyles, compute, "value", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(computeStyles, compute, "5", 0, McFunctionHighlighter.NUMBER);

        String insert = "data modify storage t:d list insert 0 value {x:1}";
        int[] insertStyles = McFunctionHighlighter.highlight(insert);
        assertStyle(insertStyles, insert, "insert", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(insertStyles, insert, "0", 0, McFunctionHighlighter.NUMBER);
        assertStyle(insertStyles, insert, "value", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(insertStyles, insert, "x", 0, McFunctionHighlighter.BLOCK_STATE);

        String from = "data modify storage t:d n set from storage t:s src.path";
        int[] fromStyles = McFunctionHighlighter.highlight(from);
        assertStyle(fromStyles, from, "set", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(fromStyles, from, "from", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(fromStyles, from, "storage", from.indexOf("from storage"),
                McFunctionHighlighter.KEYWORD);
        assertStyle(fromStyles, from, "t:s", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(fromStyles, from, "src", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(fromStyles, from, "path", 0, McFunctionHighlighter.BLOCK_STATE);

        String slice = "data modify storage t:d s set string storage t:s text 1 3";
        int[] sliceStyles = McFunctionHighlighter.highlight(slice);
        assertStyle(sliceStyles, slice, "string", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(sliceStyles, slice, "storage", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(sliceStyles, slice, "t:s", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(sliceStyles, slice, "text", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(sliceStyles, slice, "1", slice.indexOf("text 1") + 5,
                McFunctionHighlighter.NUMBER);
        assertStyle(sliceStyles, slice, "3", 0, McFunctionHighlighter.NUMBER);

        String condition = "execute if data storage t:d list[1].value run say ok";
        int[] conditionStyles = McFunctionHighlighter.highlight(condition);
        assertStyle(conditionStyles, condition, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(conditionStyles, condition, "if", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(conditionStyles, condition, "data", 0, McFunctionHighlighter.COMMAND);
        assertStyle(conditionStyles, condition, "t:d", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(conditionStyles, condition, "list", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(conditionStyles, condition, "1", 0, McFunctionHighlighter.NUMBER);
        assertStyle(conditionStyles, condition, "value", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(conditionStyles, condition, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(conditionStyles, condition, "say", 0, McFunctionHighlighter.COMMAND);

        String conditionSnbt = "execute unless data storage t:d {value:1} run say ok";
        int[] conditionSnbtStyles = McFunctionHighlighter.highlight(conditionSnbt);
        assertStyle(conditionSnbtStyles, conditionSnbt, "unless", 0,
                McFunctionHighlighter.KEYWORD);
        assertStyle(conditionSnbtStyles, conditionSnbt, "value", 0,
                McFunctionHighlighter.BLOCK_STATE);
        assertStyle(conditionSnbtStyles, conditionSnbt, "1", 0, McFunctionHighlighter.NUMBER);
        assertStyle(conditionSnbtStyles, conditionSnbt, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(conditionSnbtStyles, conditionSnbt, "say", 0, McFunctionHighlighter.COMMAND);

        String store = "execute store result storage t:o count int 1 run data get storage t:d stats[0].value 2.5";
        int[] storeStyles = McFunctionHighlighter.highlight(store);
        assertStyle(storeStyles, store, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(storeStyles, store, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(storeStyles, store, "data", 0, McFunctionHighlighter.COMMAND);
        assertStyle(storeStyles, store, "get", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(storeStyles, store, "t:d", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(storeStyles, store, "stats", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(storeStyles, store, "0", 0, McFunctionHighlighter.NUMBER);
        assertStyle(storeStyles, store, "value", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(storeStyles, store, "2.5", 0, McFunctionHighlighter.NUMBER);
    }

    @Test
    void highlightsExecuteStoreStorageDottedPathWithoutKeywordValueMiscoloring() {
        String line = "execute store result storage vm:runtime owner.value int 1 "
                + "run scoreboard players get @s vmr.owner";
        int[] styles = McFunctionHighlighter.highlight(line);

        assertStyle(styles, line, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "store", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "result", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "storage", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "vm:runtime", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(styles, line, "owner", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(styles, line, "value", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(styles, line, "int", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "1", 0, McFunctionHighlighter.NUMBER);
        assertStyle(styles, line, "run", line.indexOf("1 run") + 2,
                McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "scoreboard", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "players", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "get", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "@s", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "vmr.owner", 0, McFunctionHighlighter.OBJECTIVE);
    }

    @Test
    void highlightsExecuteStoreEntityPathAndIdentityTarget() {
        String[] axes = {"x", "y", "z"};
        for (int coordinate = 0; coordinate < axes.length; coordinate++) {
            String line = "execute store result entity @s data.frontier[-1]." + axes[coordinate]
                    + " int 1 run data get entity @s Pos[" + coordinate + "]";
            int[] styles = McFunctionHighlighter.highlight(line);
            assertStyle(styles, line, "execute", 0, McFunctionHighlighter.COMMAND);
            assertStyle(styles, line, "store", 0, McFunctionHighlighter.KEYWORD);
            assertStyle(styles, line, "result", 0, McFunctionHighlighter.KEYWORD);
            assertStyle(styles, line, "entity", 0, McFunctionHighlighter.KEYWORD);
            assertStyle(styles, line, "@s", 0, McFunctionHighlighter.SELECTOR);
            int pathStart = line.indexOf("data.frontier");
            assertStyle(styles, line, "data", pathStart, McFunctionHighlighter.BLOCK_STATE);
            assertStyle(styles, line, "frontier", 0, McFunctionHighlighter.BLOCK_STATE);
            assertStyle(styles, line, "-1", 0, McFunctionHighlighter.NUMBER);
            assertStyle(styles, line, axes[coordinate],
                    line.indexOf("." + axes[coordinate]) + 1, McFunctionHighlighter.BLOCK_STATE);
            assertStyle(styles, line, "int", 0, McFunctionHighlighter.KEYWORD);
            assertStyle(styles, line, "1", line.indexOf(" int 1") + 5,
                    McFunctionHighlighter.NUMBER);
            assertStyle(styles, line, "run", 0, McFunctionHighlighter.KEYWORD);
            assertStyle(styles, line, "data", line.indexOf("run data") + 4,
                    McFunctionHighlighter.COMMAND);
            assertStyle(styles, line, "get", 0, McFunctionHighlighter.KEYWORD);
            assertStyle(styles, line, "entity", line.indexOf("get entity") + 4,
                    McFunctionHighlighter.KEYWORD);
            assertStyle(styles, line, "@s", line.lastIndexOf("@s"),
                    McFunctionHighlighter.SELECTOR);
            assertStyle(styles, line, "Pos", 0, McFunctionHighlighter.BLOCK_STATE);
            assertStyle(styles, line, String.valueOf(coordinate),
                    line.lastIndexOf("Pos[") + 4, McFunctionHighlighter.NUMBER);
        }

        String success = "execute store success entity @e[type=pig,limit=1] data.frontier[-1].x double 2 run say ok";
        int[] successStyles = McFunctionHighlighter.highlight(success);
        assertStyle(successStyles, success, "success", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(successStyles, success, "entity", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(successStyles, success, "@e", 0, McFunctionHighlighter.SELECTOR);
        int successPath = success.indexOf("data.frontier");
        assertStyle(successStyles, success, "data", successPath, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(successStyles, success, "frontier", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(successStyles, success, "double", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(successStyles, success, "2", 0, McFunctionHighlighter.NUMBER);
    }

    @Test
    void highlightsDataModifyBlockEntityStringAndComputeSources() {
        String fromBlock = "data modify storage t:d n set from block ~ 70 ~-2 nested.value";
        int[] fromBlockStyles = McFunctionHighlighter.highlight(fromBlock);
        assertStyle(fromBlockStyles, fromBlock, "from", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(fromBlockStyles, fromBlock, "block", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(fromBlockStyles, fromBlock, "~", fromBlock.indexOf("block ~") + 6,
                McFunctionHighlighter.NUMBER);
        assertStyle(fromBlockStyles, fromBlock, "70", 0, McFunctionHighlighter.NUMBER);
        assertStyle(fromBlockStyles, fromBlock, "~-2", 0, McFunctionHighlighter.NUMBER);
        assertStyle(fromBlockStyles, fromBlock, "nested", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(fromBlockStyles, fromBlock, "value", 0, McFunctionHighlighter.BLOCK_STATE);

        String fromEntity = "data modify storage t:d n set from entity "
                + "@e[type=pig,limit=1] Nested.Value";
        int[] fromEntityStyles = McFunctionHighlighter.highlight(fromEntity);
        assertStyle(fromEntityStyles, fromEntity, "from", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(fromEntityStyles, fromEntity, "entity", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(fromEntityStyles, fromEntity, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(fromEntityStyles, fromEntity, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(fromEntityStyles, fromEntity, "pig", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(fromEntityStyles, fromEntity, "Nested", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(fromEntityStyles, fromEntity, "Value", 0, McFunctionHighlighter.BLOCK_STATE);

        String stringBlock = "data modify storage t:d s set string block 0 70 0 txt -2 -1";
        int[] stringBlockStyles = McFunctionHighlighter.highlight(stringBlock);
        assertStyle(stringBlockStyles, stringBlock, "string", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(stringBlockStyles, stringBlock, "block", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(stringBlockStyles, stringBlock, "0", stringBlock.indexOf("block 0") + 6,
                McFunctionHighlighter.NUMBER);
        assertStyle(stringBlockStyles, stringBlock, "70", 0, McFunctionHighlighter.NUMBER);
        assertStyle(stringBlockStyles, stringBlock, "txt", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(stringBlockStyles, stringBlock, "-2", 0, McFunctionHighlighter.NUMBER);
        assertStyle(stringBlockStyles, stringBlock, "-1", 0, McFunctionHighlighter.NUMBER);

        String stringEntity = "data modify storage t:d s set string entity "
                + "@e[type=pig,limit=1] CustomName 1 3";
        int[] stringEntityStyles = McFunctionHighlighter.highlight(stringEntity);
        assertStyle(stringEntityStyles, stringEntity, "string", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(stringEntityStyles, stringEntity, "entity", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(stringEntityStyles, stringEntity, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(stringEntityStyles, stringEntity, "CustomName", 0, McFunctionHighlighter.BLOCK_STATE);
        assertStyle(stringEntityStyles, stringEntity, "1", stringEntity.indexOf("CustomName 1") + 11,
                McFunctionHighlighter.NUMBER);
        assertStyle(stringEntityStyles, stringEntity, "3", 0, McFunctionHighlighter.NUMBER);

        String computeBlock = "data modify storage t:d c set compute block 0 70 0 integer "
                + "{\"type\":\"constant\",\"value\":5}";
        int[] computeBlockStyles = McFunctionHighlighter.highlight(computeBlock);
        assertStyle(computeBlockStyles, computeBlock, "compute", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(computeBlockStyles, computeBlock, "block", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(computeBlockStyles, computeBlock, "0", computeBlock.indexOf("block 0") + 6,
                McFunctionHighlighter.NUMBER);
        assertStyle(computeBlockStyles, computeBlock, "70", 0, McFunctionHighlighter.NUMBER);
        assertStyle(computeBlockStyles, computeBlock, "integer", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(computeBlockStyles, computeBlock, "type", 0, McFunctionHighlighter.STRING);
        assertStyle(computeBlockStyles, computeBlock, "constant", 0, McFunctionHighlighter.STRING);
        assertStyle(computeBlockStyles, computeBlock, "value", 0, McFunctionHighlighter.STRING);
        assertStyle(computeBlockStyles, computeBlock, "5", 0, McFunctionHighlighter.NUMBER);

        String computeEntity = "data modify storage t:d c set compute entity "
                + "@e[type=pig,limit=1] float {\"type\":\"constant\",\"value\":2.5f}";
        int[] computeEntityStyles = McFunctionHighlighter.highlight(computeEntity);
        assertStyle(computeEntityStyles, computeEntity, "compute", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(computeEntityStyles, computeEntity, "entity", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(computeEntityStyles, computeEntity, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(computeEntityStyles, computeEntity, "float", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(computeEntityStyles, computeEntity, "value", 0, McFunctionHighlighter.STRING);
        assertStyle(computeEntityStyles, computeEntity, "2.5f", 0, McFunctionHighlighter.NUMBER);
    }

    @Test
    void highlightsSelectorVariableKeysAndValuesSeparately() {
        String line = "execute as @e[type=!#minecraft:pigs,gamemode=!spectator,"
                + "distance=..5,sort=nearest,nbt={Inventory:[{Slot:-106b,tag:{kalcifer:1}}]}]"
                + " run say found";
        int[] styles = McFunctionHighlighter.highlight(line);

        assertStyle(styles, line, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "as", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "type", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "#minecraft:pigs", 0, McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(styles, line, "gamemode", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "!spectator", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(styles, line, "distance", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "..5", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(styles, line, "sort", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "nearest", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(styles, line, "nbt", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(styles, line, "{Inventory:[{Slot:-106b,tag:{kalcifer:1}}]}", 0,
                McFunctionHighlighter.SELECTOR_VALUE);
        assertEquals(McFunctionHighlighter.PLAIN, styles[line.indexOf('[')]);
        assertEquals(McFunctionHighlighter.PLAIN, styles[line.indexOf('=')]);
        assertEquals(McFunctionHighlighter.PLAIN, styles[line.indexOf(',')]);
        assertStyle(styles, line, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "say", 0, McFunctionHighlighter.COMMAND);
    }

    @Test
    void highlightsExecuteStoreScoreTargetAndObjective() {
        String line = "execute as @s run execute store result score @s mobhpmax"
                + " run data get entity @s Health";
        int[] styles = McFunctionHighlighter.highlight(line);

        assertStyle(styles, line, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "as", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "@s", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "store", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "result", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "score", 0, McFunctionHighlighter.KEYWORD);
        int targetStart = line.indexOf("score @s") + "score ".length();
        assertStyle(styles, line, "@s", targetStart, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "mobhpmax", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(styles, line, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "data", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "get", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "entity", 0, McFunctionHighlighter.KEYWORD);
        int entityTarget = line.indexOf("@s", line.indexOf("entity"));
        assertStyle(styles, line, "@s", entityTarget, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "Health", 0, McFunctionHighlighter.BLOCK_STATE);

        String hidden = "execute store success score #temp my.obj run say hi";
        int[] hiddenStyles = McFunctionHighlighter.highlight(hidden);
        assertStyle(hiddenStyles, hidden, "store", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(hiddenStyles, hidden, "success", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(hiddenStyles, hidden, "score", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(hiddenStyles, hidden, "#temp", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(hiddenStyles, hidden, "my.obj", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(hiddenStyles, hidden, "say", 0, McFunctionHighlighter.COMMAND);

        String wildcard = "execute store result score * var run data get storage t:d n";
        int[] wildcardStyles = McFunctionHighlighter.highlight(wildcard);
        assertStyle(wildcardStyles, wildcard, "*", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(wildcardStyles, wildcard, "var", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(wildcardStyles, wildcard, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(wildcardStyles, wildcard, "data", 0, McFunctionHighlighter.COMMAND);

        String macroTarget = "execute store result score $(target) $(objective) run say hi";
        int[] macroStyles = McFunctionHighlighter.highlight(macroTarget);
        assertStyle(macroStyles, macroTarget, "$(target)", 0, McFunctionHighlighter.MACRO);
        assertStyle(macroStyles, macroTarget, "$(objective)", 0, McFunctionHighlighter.MACRO);
        assertStyle(macroStyles, macroTarget, "say", 0, McFunctionHighlighter.COMMAND);
    }

    @Test
    void highlightsExecuteIfUnlessScoreComparisonsAndRanges() {
        String compare = "execute if score @s a = @s b run say ok";
        int[] styles = McFunctionHighlighter.highlight(compare);
        assertStyle(styles, compare, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, compare, "if", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, compare, "score", 0, McFunctionHighlighter.KEYWORD);
        int targetAt = compare.indexOf("score @s") + "score ".length();
        assertStyle(styles, compare, "@s", targetAt, McFunctionHighlighter.SELECTOR);
        int targetObjectiveAt = compare.indexOf(" a ", targetAt) + 1;
        assertStyle(styles, compare, "a", targetObjectiveAt, McFunctionHighlighter.OBJECTIVE);
        int comparatorAt = compare.indexOf("=", targetObjectiveAt);
        assertStyle(styles, compare, "=", comparatorAt, McFunctionHighlighter.KEYWORD);
        int sourceAt = compare.indexOf("@s", comparatorAt);
        assertStyle(styles, compare, "@s", sourceAt, McFunctionHighlighter.SELECTOR);
        int sourceObjectiveAt = compare.indexOf(" b ", sourceAt) + 1;
        assertStyle(styles, compare, "b", sourceObjectiveAt, McFunctionHighlighter.OBJECTIVE);
        assertStyle(styles, compare, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, compare, "say", 0, McFunctionHighlighter.COMMAND);

        for (String operator : new String[]{"<", "<=", ">", ">="}) {
            String line = "execute if score @s a " + operator + " @s b run say ok";
            int[] lineStyles = McFunctionHighlighter.highlight(line);
            assertStyle(lineStyles, line, operator, 0, McFunctionHighlighter.KEYWORD);
            assertStyle(lineStyles, line, "@s", 0, McFunctionHighlighter.SELECTOR);
            int objectiveAt = line.indexOf(" a ", line.indexOf("@s")) + 1;
            assertStyle(lineStyles, line, "a", objectiveAt, McFunctionHighlighter.OBJECTIVE);
        }

        String matches = "execute unless score @e[tag=afijo,tag=!dead,limit=1] points "
                + "matches 1..5 run say ok";
        int[] matchesStyles = McFunctionHighlighter.highlight(matches);
        assertStyle(matchesStyles, matches, "unless", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(matchesStyles, matches, "score", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(matchesStyles, matches, "@e", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(matchesStyles, matches, "tag", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(matchesStyles, matches, "afijo", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(matchesStyles, matches, "!dead", 0, McFunctionHighlighter.SELECTOR_VALUE);
        assertStyle(matchesStyles, matches, "limit", 0, McFunctionHighlighter.SELECTOR_KEY);
        assertStyle(matchesStyles, matches, "points", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(matchesStyles, matches, "matches", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(matchesStyles, matches, "1..5", 0, McFunctionHighlighter.NUMBER);

        String star = "execute if score * target.obj matches ..0 run say never";
        int[] starStyles = McFunctionHighlighter.highlight(star);
        assertStyle(starStyles, star, "*", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(starStyles, star, "target.obj", 0, McFunctionHighlighter.OBJECTIVE);
        assertStyle(starStyles, star, "matches", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(starStyles, star, "..0", 0, McFunctionHighlighter.NUMBER);
    }

    @Test
    void highlightsExternalPredicateIdsAsLinksWithoutSplittingNumericPathSegments() {
        String line = "execute if predicate luisb1202:random2.5 run say ok";
        int[] styles = McFunctionHighlighter.highlight(line);

        assertStyle(styles, line, "execute", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "if", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "predicate", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "luisb1202:random2.5", 0, McFunctionHighlighter.FUNCTION_NAME);
        assertEquals(McFunctionHighlighter.FUNCTION_NAME,
                styles[line.indexOf("random2.5") + "random2.5".length() - 1],
                "谓词 id 末尾的 5 属于 id，不应被当作数字");
        assertStyle(styles, line, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "say", 0, McFunctionHighlighter.COMMAND);

        String inline = "execute unless predicate {type:\"random_chance\",chance:0.5} run say never";
        int[] inlineStyles = McFunctionHighlighter.highlight(inline);
        assertStyle(inlineStyles, inline, "predicate", 0, McFunctionHighlighter.KEYWORD);
        assertEquals(McFunctionHighlighter.NUMBER, inlineStyles[inline.indexOf("0.5")],
                "内联谓词中的小数仍按数字着色");
    }
}
