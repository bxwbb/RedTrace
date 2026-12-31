data merge storage rt_demo:demo {count:0}
say 调用函数之前
execute if data storage rt_demo:demo {count:0} run function rt_tutorial:debug_step
say 调用函数之后
data get storage rt_demo:demo count
