# RedTrace 交互式教程 · 第 2 课：窗口、前缀键与 M-x
#
# RedTrace 的按键经常以一个“前缀”开始：
#   C-x 是窗口/文件相关命令的前缀
#   C-c 是 RedTrace 功能的前缀
#   M-x 是输入命令名的前缀
# 按下一个前缀后，最下面一行会显示可以接着按哪些键；按 C-g 取消。
#
# 【窗口】
#   C-x 2   把当前窗口上下分成两个
#   C-x 3   把当前窗口左右分成两个
#   C-x o   切换到下一个窗口（再按可切换回来）
#   C-x 0   关闭当前窗口
#   C-x 1   只保留当前窗口
#   C-x ^ / C-x -  增高 / 降低当前窗口
#   C-x } / C-x {  加宽 / 变窄当前窗口
#   C-x +   均匀平衡所有窗口
#
# 试着按 C-x 2，再按 C-x o 在两个窗口间切换；按 C-x 1 恢复单窗口。
#
# 【打开文件与目录】
#   C-x C-f          打开文件或目录（Tab 补全路径）
#   C-x C-s          保存
#   C-x C-w          另存为
#   C-x C-c          退出 RedTrace
# 目录用简单的 Dired 列出；按 Enter 打开文件或进入目录，按 ^ 返回上级。
#
# 【命令面板】
#   M-x              输入命令名；例如 M-x tutorial 回到教程目录
#   Tab              补全命令名
#   C-p / C-n        翻命令历史
#   Enter            执行
#
# 【RedTrace 功能前缀】
#   C-c C-r          运行当前 .mcfunction
#   C-c C-d          进入调试模式（C-c C-q 退出）
#   C-c C-t / C-c t  回到教程目录
#   C-c !            显示当前行诊断卡片
#
# 【练习】
# 1. 按 C-x 2 拆分窗口，按 C-x o 切换，再按 C-x 1 恢复单窗口。
# 2. 按 C-x C-f 并用 Tab 补全路径，打开本目录下的 01-run.mcfunction，再按 C-c C-t 回到教程。
# 3. 按 C-c C-r 运行本文件，看到 "Lesson 2 complete" 就完成。
#
# 提示：按 C-g 可以取消任何前缀或 minibuffer 输入。

say Lesson 2 complete - windows and commands
