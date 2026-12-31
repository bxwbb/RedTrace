# Called with arguments by the Lesson 5 entry function.
# Macro lines starting with $ use the name and amount values from the call.
$say Hello, $(name)!
$data modify storage rt_demo:demo amount set value $(amount)
