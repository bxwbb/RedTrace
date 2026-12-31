say Lesson 9 practice: data, scoreboard and execute store
data merge storage rt_cmd:demo {count:3, name:"RedTrace"}
data get storage rt_cmd:demo
scoreboard objectives add rt_cmd dummy
scoreboard players set RedTrace rt_cmd 7
scoreboard players get RedTrace rt_cmd
execute store result storage rt_cmd:demo doubled int 1 run scoreboard players get RedTrace rt_cmd
data get storage rt_cmd:demo doubled
