data merge storage rt_demo:demo {count:0, message:"Hello from RedTrace!"}
data get storage rt_demo:demo
data modify storage rt_demo:demo count set value 3
data get storage rt_demo:demo count
say Hello from RedTrace!
