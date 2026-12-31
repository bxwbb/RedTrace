# RedTrace 交互式教程 · 第 1 课：运行第一条命令
#
# 按 C-c C-r 运行本文件，右侧会打开 *RedTrace Output*。
# 按 C-x o 可以切换到输出窗口，再按一次可切回本文件。
# 修改下面的内容后，按 C-x C-s 保存，再按 C-c C-r 重新运行。
#
# 提示：以 # 开头的行是注释，不会执行。

data merge storage rt_demo:demo {count:0, message:"Hello from RedTrace!"}
data get storage rt_demo:demo
data modify storage rt_demo:demo count set value 3
data get storage rt_demo:demo count
say Hello from RedTrace!
