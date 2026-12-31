# RedTrace 交互式教程 · 第 4 课：断点与单步调试
#
# 1. 把光标移到下面的 say 行，按 C-x space 设置断点（左侧行号旁会出现标记）。
# 2. 按 C-c C-d 进入调试模式，再按 C-c C-r 开始调试。
# 3. 命中断点后，用 C-c s 下一步、C-c i 步入函数、C-c n 继续。
# 4. 按 C-c C-q 退出调试模式。
#
# 也可以先按 C-c C-r 普通运行一次，再回来练习调试。

data merge storage rt_demo:demo {count:0}
say 调用函数之前
function rt_tutorial:debug_step
say 调用函数之后
data get storage rt_demo:demo count
