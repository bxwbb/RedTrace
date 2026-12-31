data merge storage rt_demo:demo {count:5}
execute if data storage rt_demo:demo {count:5} run say 条件成立：count 是 5
execute if data storage rt_demo:demo {count:1} run say 这一行不应该出现
execute unless data storage rt_demo:demo {count:5} run say 这一行也不应该出现
execute store result storage rt_demo:demo doubled int 1 run data get storage rt_demo:demo count
data get storage rt_demo:demo doubled
