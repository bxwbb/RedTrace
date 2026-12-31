# 由第 5 课的入口函数带参数调用。
# 以 $ 开头的宏行会使用调用时传入的 name 和 amount。
$say 你好，$(name)！
$data modify storage rt_demo:demo amount set value $(amount)
