# RedTrace interactive tutorial - Lesson 4: execute conditions and storing results
#
# execute checks conditions from left to right; when a condition is false,
# the command after "run" is skipped.
# Press C-c C-r and watch which say lines appear.
# Try changing count:5 to another value, save, and run again.

data merge storage rt_demo:demo {count:5}
execute if data storage rt_demo:demo {count:5} run say Condition matched: count is 5
execute if data storage rt_demo:demo {count:1} run say This line should NOT run
execute unless data storage rt_demo:demo {count:5} run say This line should NOT run either
execute store result storage rt_demo:demo doubled int 1 run data get storage rt_demo:demo count
data get storage rt_demo:demo doubled
