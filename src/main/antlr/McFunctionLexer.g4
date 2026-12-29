lexer grammar McFunctionLexer;

// 本文法描述 RedTrace 模拟的 .mcfunction 子集，并不追求覆盖原版全部命令。

@members {
    /** 注释只在行首第一个字符就是 # 时生效；前导空白后的 # 不算注释。 */
    private boolean atLineStartComment() {
        return getCharPositionInLine() == 0;
    }

    private boolean atCommandStart = true;

    /** 消息类命令只在行首或 run 之后进入消息模式，避免把 SNBT 键/普通名称当成命令。 */
    private boolean startsMessageCommand() {
        return atCommandStart;
    }

    private void updateCommandState(int type) {
        if (type == NL) {
            atCommandStart = true;
        } else if (type == KW_RUN) {
            atCommandStart = true;
        } else if (type != WS && type != COMMENT && type != SKIP) {
            atCommandStart = false;
        }
    }

    @Override
    public void emit(org.antlr.v4.runtime.Token token) {
        super.emit(token);
        updateCommandState(token.getType());
    }

    /** 扫描目标选择器的 [...] 部分，允许 NBT/列表里嵌套的方括号与引号。 */
    private void scanSelectorArguments() {
        if (_input.LA(1) != '[') return;
        int depth = 0;
        int quote = 0;
        boolean escaped = false;
        while (true) {
            int c = _input.LA(1);
            if (c == org.antlr.v4.runtime.Token.EOF || c == '\n' || c == '\r') return;
            if (quote != 0) {
                _input.consume();
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == quote) quote = 0;
            } else if (c == '"' || c == '\'') {
                quote = c;
                _input.consume();
            } else if (c == '[') {
                depth++;
                _input.consume();
            } else if (c == ']') {
                depth--;
                _input.consume();
                if (depth == 0) return;
            } else {
                _input.consume();
            }
        }
    }
}

NL      : '\r'? '\n' ;
WS      : [ \t]+ -> skip ;
// 函数标签名（#namespace:path）。带冒号才识别为标签，避免吞掉普通 # 注释。
TAG_ID  : '#' [a-zA-Z0-9_.-]+ ':' [a-zA-Z0-9_./-]+ ;
COMMENT : {atLineStartComment()}? '#' ~[\r\n]* -> skip ;
// 记分板隐藏虚拟玩家名（例如 #leafdecay_hook）；放在 COMMENT 之后，
// 行首的 # 仍优先作为整行注释，只有参数位置的 #name 才是持有者。
HASH_HOLDER : '#' [a-zA-Z0-9_.+-]+ ;
SELECTOR : '@' [aespdr] { scanSelectorArguments(); } ;

// ---- 结构性符号 ----
LBRACE : '{' ;
RBRACE : '}' ;
LBRACK : '[' ;
RBRACK : ']' ;
COLON  : ':' ;
COMMA  : ',' ;
SEMI   : ';' ;
DOT    : '.' ;
SLASH  : '/' ;
STAR   : '*' ;
OP_SET         : '=' ;
OP_LE          : '<=' ;
OP_GE          : '>=' ;
OP_LT          : '<' ;
OP_GT          : '>' ;
OP_ADD_ASSIGN  : '+=' ;
OP_SUB_ASSIGN  : '-=' ;
OP_MUL_ASSIGN  : '*=' ;
OP_DIV_ASSIGN  : '/=' ;
OP_MOD_ASSIGN  : '%=' ;
OP_SWAP        : '><' ;

// ---- 关键字 ----
COM_DATA      : 'data' ;
COM_SCOREBOARD : 'scoreboard' ;
KW_OBJECTIVES : 'objectives' ;
KW_PLAYERS    : 'players' ;
KW_SCORE      : 'score' ;
KW_MATCHES    : 'matches' ;
COM_SAY       : 'say' {startsMessageCommand()}? -> pushMode(MESSAGE_MODE) ;
COM_TELLRAW   : 'tellraw' {startsMessageCommand()}? -> pushMode(MESSAGE_MODE) ;
COM_TITLE     : 'title' {startsMessageCommand()}? -> pushMode(MESSAGE_MODE) ;
COM_GAMERULE  : 'gamerule' ;
COM_TAG       : 'tag' {startsMessageCommand()}? -> pushMode(MESSAGE_MODE) ;
COM_TEAM      : 'team' {startsMessageCommand()}? -> pushMode(MESSAGE_MODE) ;
COM_EFFECT    : 'effect' {startsMessageCommand()}? -> pushMode(MESSAGE_MODE) ;
COM_KILL      : 'kill' {startsMessageCommand()}? -> pushMode(MESSAGE_MODE) ;
COM_SUMMON    : 'summon' ;
COM_TP        : 'tp' ;
COM_TELEPORT  : 'teleport' ;
CH_MODIFY     : 'modify' ;
CH_REMOVE     : 'remove' ;
CH_GET        : 'get' ;
CH_STORAGE    : 'storage' ;
CH_APPEND     : 'append' ;
CH_PREPEND    : 'prepend' ;
CH_INSERT     : 'insert' ;
CH_SET        : 'set' ;
CH_MERGE      : 'merge' ;
CH_FROM       : 'from' ;
CH_VALUE      : 'value' ;
CH_STRING     : 'string' ;
CH_COMPUTE    : 'compute' ;
KW_EXECUTE    : 'execute' ;
KW_RUN        : 'run' ;
KW_IF         : 'if' ;
KW_UNLESS     : 'unless' ;
KW_PREDICATE  : 'predicate' ;
KW_FUNCTION   : 'function' ;
KW_WITH       : 'with' ;
KW_STORE      : 'store' ;
KW_DEFAULT    : 'default' ;
KW_TRUE       : 'true' ;
KW_FALSE      : 'false' ;
KW_RETURN     : 'return' ;
KW_RANDOM     : 'random' ;
KW_ROLL       : 'roll' ;
KW_RESET      : 'reset' ;
KW_FAIL       : 'fail' ;
KW_AS         : 'as' ;
KW_AT         : 'at' ;
KW_IN         : 'in' ;
KW_POSITIONED : 'positioned' ;
KW_ENTITY     : 'entity' ;
KW_BLOCK      : 'block' ;
KW_ITEMS      : 'items' ;
KW_FACING     : 'facing' ;
KW_EYES       : 'eyes' ;
KW_FEET       : 'feet' ;
TILDE         : '~' ;

// ---- 字面量 ----
// 1、-2、3.5、.5、1e3、12b、34L、5.0f 等
INT_RANGE
    : '..' [+-]? [0-9]+
    | [+-]? [0-9]+ '..' [+-]? [0-9]+
    | [+-]? [0-9]+ '..'
    | '..'
    ;
NUMBER : [+-]? ( [0-9]+ ('.' [0-9]*)? | '.' [0-9]+ ) ([eE] [+-]? [0-9]+)? [bBsSlLfFdD]? ;
STRING : '"' ( '\\' . | ~["\\\r\n] )* '"'
       | '\'' ( '\\' . | ~['\\\r\n] )* '\''
       ;
ID     : [a-zA-Z0-9_+-]+ ;

// ==================== say 的贪婪文本模式 ====================

mode MESSAGE_MODE ;

MESSAGE    : ~[\r\n]+ -> popMode ;                    // 整行剩余内容都是消息
MESSAGE_NL : '\r'? '\n' -> popMode, type(NL) ;        // say 后面直接换行（空消息）
