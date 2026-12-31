# RedTrace interactive tutorial - Lesson 6: Breakpoints and debugging
#
# 1. Move the cursor to the say line below and press C-x space to set a
#    breakpoint (a marker appears in the gutter).
# 2. Press C-c C-d to enter debug mode, then C-c C-r to start debugging.
# 3. When paused, use C-c s (step over), C-c i (step into the function),
#    and C-c n (continue to the next breakpoint or the end).
# 4. Press C-c C-q to leave debug mode.
#
# You can also run this file normally with C-c C-r first, then practice debugging.

data merge storage rt_demo:demo {count:0}
say Before the function call
function rt_tutorial:debug_step
say After the function call
data get storage rt_demo:demo count
