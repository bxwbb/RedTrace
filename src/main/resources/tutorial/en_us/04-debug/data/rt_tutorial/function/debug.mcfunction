data merge storage rt_demo:demo {count:0}
say Before the function call
execute if data storage rt_demo:demo {count:0} run function rt_tutorial:debug_step
say After the function call
data get storage rt_demo:demo count
