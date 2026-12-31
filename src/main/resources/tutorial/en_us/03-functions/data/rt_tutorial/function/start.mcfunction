# RedTrace interactive tutorial - Lesson 3: Functions and macros
#
# Press C-c C-r to run this entry function. It calls two other functions.
# Put the cursor on a function name in a function line and press C-c g to open it.
# The greet_macro call passes arguments; $ lines inside that function are
# expanded before execution, replacing the $(...) placeholders.

data merge storage rt_demo:demo {count:0, amount:0, message:""}
function rt_tutorial:greet
function rt_tutorial:greet_macro {"name":"RedTrace","amount":4}
data get storage rt_demo:demo
