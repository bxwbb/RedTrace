lexer grammar McFunctionLexer;

// 本文法描述 RedTrace 模拟的 .mcfunction 子集，并不追求覆盖原版全部命令。

@members {
    /** Minecraft 的函数注释只允许作为行首（可带前导空白）的整行注释。 */
    private boolean atLineStartComment() {
        int column = getCharPositionInLine();
        if (column == 0) {
            return true;
        }
        int start = _tokenStartCharIndex - column;
        String prefix = _input.getText(org.antlr.v4.runtime.misc.Interval.of(start, _tokenStartCharIndex - 1));
        for (int i = 0; i < prefix.length(); i++) {
            char c = prefix.charAt(i);
            if (c != ' ' && c != '\t') {
                return false;
            }
        }
        return true;
    }
}

NL      : '\r'? '\n' ;
WS      : [ \t]+ -> skip ;
// 函数标签名（#namespace:path）。带冒号才识别为标签，避免吞掉普通 # 注释。
TAG_ID  : '#' [a-zA-Z0-9_.-]+ ':' [a-zA-Z0-9_./-]+ ;
COMMENT : {atLineStartComment()}? '#' ~[\r\n]* -> skip ;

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
COM_SAY       : 'say' -> pushMode(MESSAGE_MODE) ;
COM_TELLRAW   : 'tellraw' -> pushMode(MESSAGE_MODE) ;
COM_TITLE     : 'title' -> pushMode(MESSAGE_MODE) ;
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
