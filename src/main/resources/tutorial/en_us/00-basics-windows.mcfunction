# RedTrace interactive tutorial - Lesson 2: Windows, prefix keys and M-x
#
# Many RedTrace keys start with a prefix:
#   C-x is the prefix for window and file commands
#   C-c is the prefix for RedTrace features
#   M-x is the prefix for entering a command name
# After a prefix, the bottom row lists the keys you can press next; C-g cancels.
#
# 【Windows】
#   C-x 2   split the current window above and below
#   C-x 3   split the current window left and right
#   C-x o   switch to the next window (press again to switch back)
#   C-x 0   close the current window
#   C-x 1   keep only the current window
#   C-x ^ / C-x -  enlarge / shrink the current window
#   C-x } / C-x {  widen / narrow the current window
#   C-x +   balance all windows
#
# Try C-x 2, then C-x o to switch between the two windows; C-x 1 returns to one window.
#
# 【Files and directories】
#   C-x C-f          open a file or directory (Tab completes paths)
#   C-x C-s          save
#   C-x C-w          save as
#   C-x C-c          quit RedTrace
# Directories use a simple Dired view; Enter opens a file or enters a directory, ^ goes up.
#
# 【Command prompt】
#   M-x              enter a command name; for example M-x tutorial returns to the tutorial
#   Tab              complete command names
#   C-p / C-n        browse command history
#   Enter            run the command
#
# 【RedTrace prefixes】
#   C-c C-r          run the current .mcfunction
#   C-c C-d          enter debug mode (C-c C-q leaves it)
#   C-c C-t / C-c t  return to the tutorial menu
#   C-c !            show the diagnostic card at the current line
#
# 【Exercises】
# 1. Press C-x 2 to split, C-x o to switch, then C-x 1 to return to one window.
# 2. Press C-x C-f, use Tab to complete the path, open 01-run.mcfunction in this
#    directory, then press C-c C-t to return to the tutorial.
# 3. Press C-c C-r to run this file. Seeing "Lesson 2 complete" finishes the lesson.
#
# Tip: C-g cancels any prefix or minibuffer prompt.

say Lesson 2 complete - windows and commands
