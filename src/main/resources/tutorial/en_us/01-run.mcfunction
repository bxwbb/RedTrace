# RedTrace interactive tutorial - Lesson 1: Run your first commands
#
# Press C-c C-r to run this file. *RedTrace Output* opens on the right.
# Press C-x o to switch to the output window; press it again to come back.
# Edit a value below, save with C-x C-s, then run again with C-c C-r.
#
# Lines starting with # are comments and are not executed.

data merge storage rt_demo:demo {count:0, message:"Hello from RedTrace!"}
data get storage rt_demo:demo
data modify storage rt_demo:demo count set value 3
data get storage rt_demo:demo count
say Hello from RedTrace!
