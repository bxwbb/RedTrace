# RedTrace 交互式教程 · 第 4 课：execute 条件与结果存储
#
# execute 会从左到右检查条件；条件不成立时，run 后面的命令不会执行。
# 按 C-c C-r 运行，观察哪些 say 会出现。
# 试着把 count:5 改成别的值，保存后再运行。

data merge storage rt_demo:demo {count:5}
execute if data storage rt_demo:demo {count:5} run say 条件成立：count 是 5
execute if data storage rt_demo:demo {count:1} run say 这一行不应该出现
execute unless data storage rt_demo:demo {count:5} run say 这一行也不应该出现
execute store result storage rt_demo:demo doubled int 1 run data get storage rt_demo:demo count
data get storage rt_demo:demo doubled
