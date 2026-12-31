data merge storage rt_demo:demo {count:5}
execute if data storage rt_demo:demo {count:5} run say Condition matched: count is 5
execute if data storage rt_demo:demo {count:1} run say This line should NOT run
execute unless data storage rt_demo:demo {count:5} run say This line should NOT run either
execute store result storage rt_demo:demo doubled int 1 run data get storage rt_demo:demo count
data get storage rt_demo:demo doubled
