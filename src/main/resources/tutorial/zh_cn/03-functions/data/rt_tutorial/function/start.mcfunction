# RedTrace 交互式教程 · 第 5 课：函数与宏
#
# 按 C-c C-r 运行这个入口函数。它会调用同目录下的两个函数。
# 把光标放在 function 行的函数名上按 C-c g，可以打开被调函数。
# greet_macro 的调用行带有参数，函数里以 $ 开头的行会在执行前替换 $(...) 占位符。

data merge storage rt_demo:demo {count:0, amount:0, message:""}
function rt_tutorial:greet
function rt_tutorial:greet_macro {"name":"RedTrace","amount":4}
data get storage rt_demo:demo
