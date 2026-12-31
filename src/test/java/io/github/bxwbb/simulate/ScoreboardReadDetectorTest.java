package io.github.bxwbb.simulate;

import io.github.bxwbb.antlr.McFunctionParser;
import io.github.bxwbb.parser.FunctionParser;
import io.github.bxwbb.parser.SnbtParser;
import io.github.bxwbb.storage.NbtTag;
import org.junit.jupiter.api.Test;

import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScoreboardReadDetectorTest {
    private static boolean reads(String source) {
        var parsed = FunctionParser.parse("detector.mcfunction", source + "\n");
        return ScoreboardReadDetector.readsScoreboard(parsed.lines().getFirst().command());
    }

    @Test
    void commandsThatDoNotReadScoresAreNotMarked() {
        assertFalse(reads("say hello"));
        assertFalse(reads("scoreboard objectives add pts dummy"));
        assertFalse(reads("scoreboard objectives list"));
        assertFalse(reads("scoreboard players set Alice pts 5"));
        assertFalse(reads("scoreboard players reset Alice pts"));
        assertFalse(reads("execute as @e[type=pig] run say hi"));
        assertFalse(reads("execute if data storage demo:test value run say hi"));
        assertFalse(reads("execute store result score Alice pts run say hi"));
        assertFalse(reads("execute if function demo:check run say hi"));
        assertFalse(reads("tellraw @a {\"text\":\"hello\"}"));
        assertFalse(reads("title @a title {\"text\":\"hello\"}"));
        assertFalse(reads("compute default integer {\"type\":\"constant\",\"value\":1}"));
        assertFalse(reads("data modify storage demo:test value set value 1"));
        assertFalse(reads("return 5"));
        assertFalse(reads("effect give @e[type=pig] speed 5"));
        assertFalse(reads("effect clear"));
        assertFalse(reads("kill @e[type=pig]"));
        assertFalse(reads("kill"));
    }

    @Test
    void executeScorePredicateAndSelectorScoresAreMarked() {
        assertTrue(reads("execute if score Alice pts matches 1"));
        assertTrue(reads("execute unless score Alice pts = Bob pts"));
        assertTrue(reads("execute if predicate {\"type\":\"entity_scores\",\"entity\":\"Alice\","
                + "\"scores\":{\"pts\":{\"min\":1}}} run say hit"));
        assertTrue(reads("execute unless predicate {\"type\":\"inverted\",\"term\":"
                + "{\"type\":\"entity_scores\",\"entity\":\"Alice\",\"scores\":{\"pts\":1}}}"));
        assertTrue(reads("execute if entity @e[scores={pts=1}]"));
        assertTrue(reads("execute as @a[scores={pts=1..}] run say hi"));
        assertTrue(reads("execute at @e[scores={pts=1}] run say hi"));
    }

    @Test
    void scoreboardCommandsThatReadOrDependOnHolderSetAreMarked() {
        assertTrue(reads("scoreboard players get Alice pts"));
        assertTrue(reads("scoreboard players add Alice pts 1"));
        assertTrue(reads("scoreboard players remove Alice pts 1"));
        assertTrue(reads("scoreboard players operation Alice pts = Bob pts"));
        assertTrue(reads("scoreboard players enable Alice pts"));
        assertTrue(reads("scoreboard players set * pts 1"));
        assertTrue(reads("scoreboard players reset * pts"));
        assertTrue(reads("scoreboard players set @e[scores={pts=1}] pts 1"));
        assertTrue(reads("execute store result score * pts run say hi"));
        assertTrue(reads("execute store success score @e[scores={pts=1}] pts run say hi"));
    }

    @Test
    void textComponentsWithScoresAreMarked() {
        assertTrue(reads("tellraw @a {\"score\":{\"name\":\"Alice\",\"objective\":\"pts\"}}"));
        assertTrue(reads("tellraw @a {\"text\":\"x\",\"extra\":["
                + "{\"type\":\"score\",\"score\":{\"name\":\"Alice\",\"objective\":\"pts\"}}]}"));
        assertTrue(reads("title @a title {\"type\":\"score\","
                + "\"score\":{\"name\":\"Alice\",\"objective\":\"pts\"}}"));
        assertTrue(reads("title @a subtitle [{\"text\":\"x\"},"
                + "{\"score\":{\"name\":\"Alice\",\"objective\":\"pts\"}}]"));
        assertTrue(reads("tellraw @a {\"type\":\"storage\",\"storage\":\"demo:test\","
                + "\"path\":\"message\",\"interpret\":true}"));
    }

    @Test
    void numericProvidersAndFutureSelectorSyntaxAreMarkedForIntegration() {
        assertTrue(reads("compute default integer {\"type\":\"score\","
                + "\"target\":\"@s\",\"score\":\"pts\"}"));
        assertTrue(reads("data modify storage demo:test value set compute default integer "
                + "{\"type\":\"score\",\"target\":\"@s\",\"score\":\"pts\"}"));
        assertTrue(reads("compute default integer {\"type\":\"conditional\","
                + "\"condition\":{\"type\":\"entity_scores\",\"entity\":\"Alice\","
                + "\"scores\":{\"pts\":1}},\"on_true\":{\"type\":\"constant\",\"value\":1}}"));
        assertTrue(reads("tag @e[scores={pts=1}] add selected"));
        assertTrue(reads("effect give @e[scores={pts=1..}] speed 5"));
        assertTrue(reads("effect clear @e[scores={pts=1}] speed"));
        assertTrue(reads("kill @e[scores={pts=1..}]"));
        assertTrue(reads("execute as @s run kill @e[scores={pts=1}]"));
        assertFalse(reads("execute if predicate {\"type\":\"storage\","
                + "\"storage\":\"demo:test\",\"path\":\"value\",\"match\":{\"type\":\"score\"}}"));
    }

    @Test
    void nestedRunCommandsAreMarkedRecursively() {
        assertTrue(reads("return run scoreboard players get Alice pts"));
        assertTrue(reads("execute run return run execute if score Alice pts matches 1 run say hi"));
        assertFalse(reads("execute run return 5"));
    }

    @Test
    void externalPredicateResolverMarksScoreboardReads() {
        var command = FunctionParser.parse("detector.mcfunction",
                "execute if predicate demo:check run say hi\n").lines().getFirst().command();
        assertTrue(ScoreboardReadDetector.readsScoreboard(command,
                id -> SnbtParser.parse(
                        "{condition:\"entity_scores\",entity:\"Alice\",scores:{pts:1}}")));
        assertFalse(ScoreboardReadDetector.readsScoreboard(command,
                id -> SnbtParser.parse("{condition:\"weather_check\",raining:false}")));
        assertFalse(ScoreboardReadDetector.readsScoreboard(command));
    }

    @Test
    void nonDummySyncDetectionSkipsDummyOnlyReadsAndKeepsNonDummyReads() {
        Scoreboard scoreboard = new Scoreboard();
        scoreboard.addObjective("q_aplastante", "dummy");
        scoreboard.addObjective("break_spawner", "minecraft.mined:minecraft.stone");
        scoreboard.addObjective("triggerable", "trigger");
        Function<String, NbtTag> randomPredicate = id -> SnbtParser.parse(
                "{condition:\"minecraft:random_chance\",chance:0.5}");
        Function<String, NbtTag> scorePredicate = id -> SnbtParser.parse(
                "{condition:\"minecraft:entity_scores\",entity:\"Alice\","
                        + "scores:{break_spawner:1}}");

        McFunctionParser.CommandContext userCommand = command(
                "execute if predicate luisb1202:random2 run scoreboard players add "
                        + "@s[tag=afijo_aplastante] q_aplastante 3");
        assertFalse(ScoreboardReadDetector.readsNonDummyScoreboard(
                userCommand, scoreboard, randomPredicate),
                "随机谓词加 dummy 计分项不应刷新无关的 break_spawner");
        assertTrue(ScoreboardReadDetector.readsNonDummyScoreboard(
                userCommand, scoreboard, scorePredicate),
                "谓词读取非 dummy 计分项时仍须刷新");
        assertTrue(readsNonDummy("scoreboard players add Alice break_spawner 1", scoreboard));
        assertFalse(readsNonDummy("scoreboard players add Alice q_aplastante 1", scoreboard));
        assertTrue(readsNonDummy("scoreboard players enable Alice triggerable", scoreboard));
        assertTrue(readsNonDummy("execute if score Alice break_spawner matches 1", scoreboard));
        assertFalse(readsNonDummy("execute if score Alice q_aplastante matches 1", scoreboard));
        assertFalse(readsNonDummy("execute store result score * q_aplastante run say hi",
                scoreboard));
        assertTrue(readsNonDummy("execute store result score * break_spawner run say hi",
                scoreboard));
        assertTrue(readsNonDummy("execute as @e[scores={break_spawner=1}] run say hi", scoreboard));
        assertFalse(readsNonDummy("execute as @e[scores={q_aplastante=1}] run say hi", scoreboard),
                "只按 dummy 记分项筛选时不应触发服务端同步");
        assertFalse(readsNonDummy(
                "execute as @a[scores={q_aplastante=1}] run function demo:noop", scoreboard));
        assertTrue(readsNonDummy(
                "execute as @a if score @s break_spawner > @s q_aplastante run tag @s add x",
                scoreboard));
        assertFalse(readsNonDummy(
                "execute as @a if score @s q_aplastante > @s q_aplastante run tag @s add x",
                scoreboard));
    }

    private static boolean readsNonDummy(String source, Scoreboard scoreboard) {
        return ScoreboardReadDetector.readsNonDummyScoreboard(
                command(source), scoreboard, null);
    }

    private static McFunctionParser.CommandContext command(String source) {
        return FunctionParser.parse("detector.mcfunction", source + "\n")
                .lines().getFirst().command();
    }
}
