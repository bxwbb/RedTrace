parser grammar McFunctionParser;

options { tokenVocab = McFunctionLexer; }

@members {
    /** return 的 <value> 只能是 32 位整数；带小数、类型后缀或越界的 NUMBER 在解析期拒绝。 */
    private boolean returnValueIsInt32() {
        String text = _input.LT(1).getText();
        if (text == null || !text.matches("[+-]?[0-9]+")) {
            return false;
        }
        try {
            Integer.parseInt(text);
            return true;
        } catch (NumberFormatException exception) {
            return false;
        }
    }

    /** 相邻 token 之间不能有空白；用于 foo.bar、name:path 这类单个记分项参数。 */
    private boolean adjacentTokens() {
        org.antlr.v4.runtime.Token previous = _input.LT(-1);
        org.antlr.v4.runtime.Token next = _input.LT(1);
        return previous != null && next != null && previous.getStopIndex() + 1 == next.getStartIndex();
    }
}

// ==================== 顶层 ====================

file
    : line* EOF
    ;

// 供 SnbtParser 单独解析一个字面量时使用
snbtRoot
    : snbt EOF
    ;

line
    : NL                              // 空行
    | command (NL | EOF)              // 命令行（最后一行可以没有换行）
    ;

command
    : com_data
    | com_say
    | com_tellraw
    | com_title
    | com_tag
    | com_team
    | com_effect
    | com_kill
    | com_summon
    | com_tp
    | com_gamerule
    | com_function
    | com_execute
    | com_return
    | com_random
    | com_compute
    | com_scoreboard
    ;

// ==================== data ====================
// data remove (block <pos>|entity <target>|storage <rl>) <path>
// data get    storage <rl> <path>
// data modify storage <rl> <path> set|merge|append|prepend|insert|compute ...
com_data
    : COM_DATA CH_REMOVE CH_STORAGE resourceLocation nbt_expr
    | COM_DATA CH_REMOVE KW_BLOCK position nbt_expr
    | COM_DATA CH_REMOVE KW_ENTITY entityTarget nbt_expr
    | COM_DATA CH_GET    CH_STORAGE resourceLocation (nbt_expr NUMBER?)?
    | COM_DATA CH_GET    KW_BLOCK position (nbt_expr NUMBER?)?
    | COM_DATA CH_GET    KW_ENTITY entityTarget (nbt_expr NUMBER?)?
    | COM_DATA CH_MERGE  CH_STORAGE resourceLocation snbt
    | COM_DATA CH_MERGE  KW_BLOCK position snbt
    | COM_DATA CH_MERGE  KW_ENTITY entityTarget snbt
    | COM_DATA CH_MODIFY CH_STORAGE resourceLocation nbt_expr dataAction
    | COM_DATA CH_MODIFY KW_BLOCK position nbt_expr dataAction
    | COM_DATA CH_MODIFY KW_ENTITY entityTarget nbt_expr dataAction
    ;

dataAction
    : (CH_SET | CH_MERGE | CH_APPEND | CH_PREPEND) dataSource
    | CH_INSERT NUMBER dataSource
    | CH_COMPUTE ID dataSource
    ;

dataSource
    : CH_VALUE snbt
    | CH_FROM (CH_STORAGE resourceLocation | KW_BLOCK position | KW_ENTITY entityTarget) nbt_expr?
    | CH_STRING (CH_STORAGE resourceLocation | KW_BLOCK position | KW_ENTITY entityTarget)
        (nbt_expr (NUMBER (NUMBER)?)?)?
    | CH_COMPUTE (KW_DEFAULT | KW_BLOCK position | KW_ENTITY entityTarget) computeKind snbt
    ;

computeKind
    : ID
    ;

// compute default integer|float <provider> [<scale>]
com_compute
    : CH_COMPUTE KW_DEFAULT computeKind snbt NUMBER?
    ;

// ==================== function ====================
// function <name>
// function <name> <SNBT compound>
// function <name> with storage <rl> [<path>]
// function <name> with entity <target> [<path>]
com_function
    : KW_FUNCTION functionTarget functionArguments?
    ;

functionTarget
    : TAG_ID
    | resourceLocation
    ;

functionArguments
    : KW_WITH CH_STORAGE resourceLocation nbt_expr?
    | KW_WITH KW_ENTITY entityTarget nbt_expr?
    | snbt
    ;

// ==================== summon ====================
// summon <entity> [<pos>] [<nbt>]
com_summon
    : COM_SUMMON entityType position? snbt?
    ;

// ==================== tp / teleport ====================
// tp|teleport <destination>
// tp|teleport <targets> <destination>
// tp|teleport <location>
// tp|teleport <targets> <location>
// tp|teleport <targets> <location> <rotation>
// tp|teleport <targets> <location> facing <facingLocation>
// tp|teleport <targets> <location> facing entity <facingEntity> [<facingAnchor>]
com_tp
    : (COM_TP | COM_TELEPORT) tpArguments
    ;

tpArguments
    : entityTarget                                                      # tpDestination
    | entityTarget entityTarget                                         # tpTargetsDestination
    | position                                                          # tpLocation
    | entityTarget position                                             # tpTargetsLocation
    | entityTarget position rotation                                    # tpTargetsLocationRotation
    | entityTarget position KW_FACING position                          # tpTargetsLocationFacingLocation
    | entityTarget position KW_FACING KW_ENTITY entityTarget facingAnchor?
                                                                        # tpTargetsLocationFacingEntity
    ;

rotation
    : NUMBER NUMBER
    ;

facingAnchor
    : KW_EYES
    | KW_FEET
    ;

// 实体 ID 允许省略命名空间，例如 acacia_boat 与 minecraft:acacia_boat 等价。
entityType
    : resourceLocation
    | name
    ;

// ==================== execute ====================
// execute [子命令…] run <command>，或 execute [子命令…] if|unless <condition>（结尾条件）
com_execute
    : KW_EXECUTE execPart* KW_RUN command
    | KW_EXECUTE execPart* finalCondition
    ;

// ==================== return / random ====================
// return run <command> / return <int> / return fail
com_return
    : KW_RETURN KW_RUN command
    | KW_RETURN {returnValueIsInt32()}? NUMBER
    | KW_RETURN KW_FAIL
    ;

// random value|roll <range> [<sequence>]
// random reset *|<sequence> [<seed> [<includeWorldSeed> [<includeSequenceId>]]]
com_random
    : KW_RANDOM (CH_VALUE | KW_ROLL) randomRange resourceLocation?
    | KW_RANDOM KW_RESET resetTarget randomResetOptions?
    ;

randomRange
    : INT_RANGE
    | NUMBER
    ;

resetTarget
    : STAR
    | resourceLocation
    ;

randomResetOptions
    : NUMBER (KW_TRUE | KW_FALSE)? (KW_TRUE | KW_FALSE)?
    ;

execPart
    : (KW_IF | KW_UNLESS) condition
    | KW_STORE ID CH_STORAGE resourceLocation nbt_expr ID NUMBER   // store result storage <rl> <path> int 1
    | KW_STORE ID KW_ENTITY entityTarget nbt_expr ID NUMBER         // store result entity <target> <path> int 1
    | KW_STORE ID KW_SCORE scoreHolder scoreObjective
    | KW_AS targetSelector
    | KW_AT targetSelector
    | KW_IN dimensionId
    | KW_POSITIONED (position | KW_AS targetSelector)
    | COM_SUMMON entityType
    ;

targetSelector
    : SELECTOR
    ;

// execute store result|success score <targets> <objective> 的分数持有者：
// 目标选择器、玩家名/UUID/虚拟玩家名、* 或带引号的名称。
scoreHolder
    : targetSelector
    | STAR
    | STRING
    | NUMBER
    | name
    ;

// 记分项名称允许带点和前导点，例如 vmr.run、.hidden。
scoreObjective
    : dotName
    | compoundName
    ;

// data get entity 的目标：选择器、玩家名/UUID，或带引号的名称。
entityTarget
    : SELECTOR
    | STRING
    | NUMBER
    | name
    ;

position
    : coordinate coordinate coordinate
    ;

// 维度 ID：resourceLocation 或省略 minecraft: 命名空间的路径。
dimensionId
    : name (COLON name)? ((SLASH | DOT) name)*
    ;

coordinate
    : TILDE NUMBER?
    | NUMBER
    ;

// execute 的结尾条件直接输出测试结果，不需要 run。
finalCondition
    : (KW_IF | KW_UNLESS) terminalCondition
    ;

terminalCondition
    : COM_DATA CH_STORAGE resourceLocation (nbt_expr | snbt)
    | KW_PREDICATE predicateId
    | KW_PREDICATE snbt
    | KW_ENTITY targetSelector
    | KW_BLOCK position blockPredicate
    | KW_SCORE scoreHolder scoreObjective (scoreComparator scoreHolder scoreObjective | KW_MATCHES randomRange)
    | itemsCondition
    ;

// execute if/unless items block|entity <source> <slots> <item_predicate>
itemsCondition
    : KW_ITEMS (KW_BLOCK position | KW_ENTITY targetSelector) slotRange itemPredicate
    ;

// slotRange 优先解析原版固定名称（weapon.mainhand、armor.*、container.0 等），
// 其他名称/命名空间 ID 与 SNBT 槽位源也按语法接收，由模拟器判断是否可用。
slotRange
    : resourceLocation
    | slotName
    | snbt
    ;

slotName
    // 数字槽位名中的 ".0" 会被词法器整体识别为 NUMBER，而不是 DOT + NUMBER。
    : name (DOT (name | STAR) | NUMBER)*
    ;

// 物品谓词：* / 物品 ID / #物品标签，后接可选的组件测试列表。
itemPredicate
    : (STAR | itemIdentifier) itemComponentTests?
    ;

itemIdentifier
    : TAG_ID
    | HASH_HOLDER
    | resourceLocation
    | name (DOT name)*
    ;

itemComponentTests
    : LBRACK (itemComponentTest (COMMA itemComponentTest)*)? RBRACK
    ;

itemComponentTest
    : (resourceLocation | name) ((OP_SET | TILDE) snbt)?
    ;

// 数据包谓词 id 允许路径包含点和数字段，例如 luisb1202:random2.5。
predicateId
    : predicateNamespace COLON predicatePath
    ;

predicateNamespace
    : (name | NUMBER) ( {adjacentTokens()}? (DOT | name | NUMBER) )*
    ;

predicatePath
    : (name | NUMBER) ( {adjacentTokens()}? (DOT | SLASH | name | NUMBER) )*
    ;

// Java 版方块谓词：方块 ID 或 #方块标签，后面可跟方块状态与方块实体 NBT。
blockPredicate
    : blockIdentifier blockStates? blockNbt?
    ;

blockIdentifier
    : TAG_ID
    | HASH_HOLDER
    | resourceLocation
    | name
    ;

blockStates
    : LBRACK (blockStateEntry (COMMA blockStateEntry)*)? RBRACK
    ;

blockStateEntry
    : (name | STRING) OP_SET snbt
    ;

// 只接受复合标签，避免把后面的 run 当成可选 NBT 谓词。
blockNbt
    : LBRACE (snbtPair (COMMA snbtPair)*)? RBRACE
    ;

scoreComparator
    : OP_SET | OP_LT | OP_LE | OP_GT | OP_GE
    ;

// scoreboard objectives|players 后接参数序列，由 FunctionSimulator 按 action 解析。
com_scoreboard
    : COM_SCOREBOARD (KW_OBJECTIVES | KW_PLAYERS) scoreArg*
    ;

scoreArg
    : compoundName
    | dotName
    | snbt
    | name | NUMBER | STRING
    | SELECTOR
    | OP_SET | OP_LT | OP_LE | OP_GT | OP_GE
    | OP_ADD_ASSIGN | OP_SUB_ASSIGN | OP_MUL_ASSIGN | OP_DIV_ASSIGN | OP_MOD_ASSIGN | OP_SWAP
    | STAR
    ;

// 记分项名称/统计准则/资源位置：foo.bar、minecraft.mined:minecraft.oak_log...
compoundName
    : (name | NUMBER)
      ( {adjacentTokens()}? (DOT | COLON | SLASH) {adjacentTokens()}? (name | NUMBER) )*
    ;

// 允许 . 开头的记分项名称（Minecraft 准则/记分项名允许的字符集包含前导点）
dotName
    : DOT {adjacentTokens()}? (name | NUMBER)
      ( {adjacentTokens()}? (DOT | COLON | SLASH) {adjacentTokens()}? (name | NUMBER) )*
    ;

condition
    : terminalCondition                                            // data storage / predicate
    | KW_FUNCTION functionTarget                                   // if function <id|#tag>
    ;

// ==================== say ====================
com_say
    : COM_SAY MESSAGE?                     // 空消息（say 后直接换行）时没有 MESSAGE token
    ;

// ==================== tellraw ====================
// tellraw <targets> <JSON text component>；目标选择器不参与模拟，文本组件提取为纯文本输出。
com_tellraw
    : COM_TELLRAW MESSAGE?
    ;

// title <targets> (title|subtitle|actionbar|times|clear|reset) ...；子命令和参数在模拟器中按原始文本解析。
com_title
    : COM_TITLE MESSAGE?
    ;

com_tag
    : COM_TAG MESSAGE?
    ;

com_team
    : COM_TEAM MESSAGE?
    ;

com_effect
    : COM_EFFECT MESSAGE?
    ;

com_kill
    : COM_KILL MESSAGE?
    ;

com_gamerule
    : COM_GAMERULE ID (ID | KW_TRUE | KW_FALSE | NUMBER)?
    ;

// ==================== 名称 ====================
// 原版允许资源路径、NBT 路径等使用与命令关键字相同的单词。集中列在一个规则里，
// 解析器在期待名称的位置就不会把 data / set / value 等误判为语法错误。
name
    : ID
    | COM_DATA | COM_SCOREBOARD | COM_SAY | COM_TELLRAW | CH_MODIFY | CH_REMOVE | CH_GET | CH_STORAGE
    | CH_APPEND | CH_PREPEND | CH_INSERT | CH_SET | CH_MERGE | CH_FROM
    | CH_VALUE | CH_STRING | CH_COMPUTE | KW_EXECUTE | KW_RUN | KW_IF | KW_UNLESS
    | KW_PREDICATE | KW_FUNCTION | KW_WITH | KW_STORE | KW_TRUE | KW_FALSE
    | KW_RETURN | KW_RANDOM | KW_ROLL | KW_RESET | KW_FAIL | KW_DEFAULT
    | KW_OBJECTIVES | KW_PLAYERS | KW_SCORE | KW_MATCHES
    | KW_AS | KW_AT | KW_IN | KW_POSITIONED | KW_ENTITY | KW_BLOCK | COM_TAG | COM_TEAM | COM_EFFECT | COM_KILL | COM_SUMMON | HASH_HOLDER
    | KW_ITEMS | COM_TP | COM_TELEPORT | KW_FACING | KW_EYES | KW_FEET
    ;

// ==================== 资源位置 ====================
// minecraft:__memory__ / redscript:test_ctor / ns:dir/file
resourceLocation
    : name COLON name ((SLASH | DOT) name)*
    ;

// ==================== NBT 路径 ====================
// stack / new_class.class / stack[-1][-2][-1] / param_tmp[0] / a.b[1] / list[] / list[0,2]
nbt_expr
    : nbt_key (DOT nbt_key | {_input.LT(1).getText().startsWith(".")}? NUMBER)*
    ;

nbt_key
    : nbt_key_name (LBRACK (NUMBER (COMMA NUMBER)*)? RBRACK)*
    ;

nbt_key_name
    : name
    | STRING
    | NUMBER
    ;

// ==================== SNBT ====================
// [] / {} / [1,2] / {continue_0:1} / {"type":"all_of","terms":[...]}
// [B;1b,2b] / [I;1,2] / [L;1L,2L]
snbt
    : LBRACE (snbtPair (COMMA snbtPair)*)? RBRACE
    | LBRACK (snbt (COMMA snbt)*)? RBRACK
    | typedArray
    | STRING
    | NUMBER
    | name (DOT name)*
    ;

typedArray
    : LBRACK ID SEMI (snbt (COMMA snbt)*)? RBRACK
    ;

snbtPair
    : (STRING | name | NUMBER) COLON snbt
    ;
