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
        assertStyle(styles, line, "@e[type=!", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "#luisb1202:no_hostil", 0, McFunctionHighlighter.FUNCTION_NAME);
        assertStyle(styles, line, ",tag=!spawn_afijo_setup,nbt=!{Invulnerable:1b}]", 0,
                McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "function", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "luisb1202:afijos/setup_spawn", 0, McFunctionHighlighter.FUNCTION_NAME);
        assertEquals(McFunctionHighlighter.FUNCTION_NAME, styles[line.indexOf('#')],
                "type=!#... 的实体类型标签应作为可跳转超链接高亮，而不是注释");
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
        assertStyle(tagStyles, tagLine, "#minecraft:logs", 0, McFunctionHighlighter.BLOCK_ID);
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
        assertStyle(styles, line, "@e[type=pig]", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "run", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "say", 0, McFunctionHighlighter.COMMAND);
    }

    @Test
    void highlightsTagCommandSelectorAndSubcommand() {
        String line = "tag @e[tag=farm,type=pig] add farm";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "tag", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "@e[tag=farm,type=pig]", 0, McFunctionHighlighter.SELECTOR);
        int add = line.lastIndexOf(" add");
        assertEquals(McFunctionHighlighter.KEYWORD, styles[add + 1],
                "tag 的 add 子命令应高亮为关键字");
        assertStyle(styles, line, "farm", add + 1, McFunctionHighlighter.TAG_NAME);

        String remove = "tag @e[tag=farm] remove farm";
        int[] removeStyles = McFunctionHighlighter.highlight(remove);
        assertStyle(removeStyles, remove, "@e[tag=farm]", 0, McFunctionHighlighter.SELECTOR);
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
    }

    @Test
    void highlightsScoreboardPlayersSetForms() {
        String line = "scoreboard players set @a[type=player] vmr.run -12";
        int[] styles = McFunctionHighlighter.highlight(line);
        assertStyle(styles, line, "scoreboard", 0, McFunctionHighlighter.COMMAND);
        assertStyle(styles, line, "players", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "set", 0, McFunctionHighlighter.KEYWORD);
        assertStyle(styles, line, "@a[type=player]", 0, McFunctionHighlighter.SELECTOR);
        assertStyle(styles, line, "vmr.run", 0, McFunctionHighlighter.OBJECTIVE);
        assertEquals(McFunctionHighlighter.OBJECTIVE, styles[line.indexOf("run")],
                "vmr.run 中的 run 属于 scoreboard objective 名称");
        assertStyle(styles, line, "-12", 0, McFunctionHighlighter.NUMBER);
        String literal = "scoreboard players set Alex points 42";
        assertStyle(McFunctionHighlighter.highlight(literal), literal, "Alex", 0,
                McFunctionHighlighter.OBJECTIVE);
    }

    private static void assertStyle(int[] styles, String line, String token, int fromIndex, int expected) {
        int start = line.indexOf(token, fromIndex);
        assertTrue(start >= 0, "测试文本中找不到 token: " + token);
        for (int i = start; i < start + token.length(); i++) {
            assertEquals(expected, styles[i], "样式错误于 token=" + token + " offset=" + i);
        }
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
        assertEquals(McFunctionHighlighter.PLAIN, styles[line.indexOf("demo:data")]);
        assertEquals(McFunctionHighlighter.PLAIN, styles[line.indexOf("list[")]);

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
        assertEquals(McFunctionHighlighter.PLAIN, literalStyles[literal.indexOf("t:d")]);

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
        // say 后整行是消息，没有宏高亮；只要不越界并且没有把 $ 当命令即可。
        assertEquals(McFunctionHighlighter.STRING, malformedStyles[malformed.indexOf('$')]);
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
}
