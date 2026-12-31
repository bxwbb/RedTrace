# RedTrace interactive tutorial - Lesson 1: Editor basics
#
# You do not need any Minecraft knowledge for this lesson. First get used to
# moving around and editing text in RedTrace.
#
# 【Screen】
# - The bottom row is the echo area: it shows prompts, commands and results.
# - Each window has a mode line at the bottom: -- NORMAL -- means editable,
#   -:**- means unsaved changes, and -:--- means saved.
# - Line numbers on the left are only a reference; they are not file content.
#
# 【Moving the cursor】
#   Arrow keys or C-n / C-p   next / previous line
#   C-f / C-b                 forward / backward one character
#   C-a / C-e                 beginning / end of line
#   M-f / M-b                 forward / backward one word (M- means press Esc first)
#   M-< / M->                 beginning / end of the buffer
#   C-v / M-v                 page down / page up
#
# 【Typing and deleting】
#   Type characters to insert them; Enter starts a new line.
#   Backspace / Delete / C-d deletes.
#   Note: RedTrace currently has no undo, so edit carefully.
#
# 【Saving】
#   Start a new line below this comment and type:
#     # I can move and save
#   Then press C-x C-s to save. The mode line changes from -:**- back to -:---.
#   If you press a prefix key by mistake, press C-g to cancel it.
#
# Finally press C-c C-r to run this file. Seeing "Lesson 1 complete" finishes the lesson.
# To look at the output window, press C-x o and press C-x o again to come back.

say Lesson 1 complete - editor basics
