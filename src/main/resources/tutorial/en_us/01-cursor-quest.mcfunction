# ==================== CURSOR QUEST ====================
# Reach each checkpoint. The cursor must sit on the LEFTMOST character of its [label], the [ character itself.
# C-e stops at the line end after the end label; C-a stops at column 1 (the leading #). Each step states the exact target.
#
#       [2UP] .... [4LEFT] .................... [3RIGHT]
#         |
#         +---- [1DOWN]
#
# Long-line checkpoint on the next line: use C-e for the far end, C-a to return to the start.
# [6BOL] one two three four five six seven eight nine TENGOAL§ ---- C-e reaches the end of this line ---- [5EOL]
#
# M-f jumps forward by words and stops on the symbol after TENGOAL (the section sign).
# M-b jumps backward by words and stops at the start of TENGOAL.
#
#   +----------------------- top page -----------------------+
#   |                                                       |
#   |   [12PAGEUP]   <- after M-v this is the upper checkpoint
#   |                                                       |
#   |   M-< goes to the buffer start (line 1, column 1)     |
#   |   M-> goes to the buffer end (end of the last line)   |
#   |                                                       |
#   +-------------------------------------------------------+
#
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
#   +---------------------- lower page ----------------------+
#   |                                                       |
#   |   [11PAGEDOWN]  <- press C-v, then fine-tune here      |
#   |                                                       |
#   +-------------------------------------------------------+
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
# . . . . . . . . . . . . . . . . . . . . . . . . . . . . .
#   +-------------------------------------------------------+
# [10BOTTOM] END OF CURSOR QUEST - press M-> to jump to the very end of the buffer
