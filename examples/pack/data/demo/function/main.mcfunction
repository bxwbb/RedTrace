# RedTrace 功能演示：可直接交给模拟器执行，不需要启动 Minecraft。
# 1. 初始化命令存储。storage 在首次写入时创建。
data modify storage demo:data user set value {name:"Steve", level:1, tags:["admin","builder"]}
data modify storage demo:data counter set value 10

# 2. merge / append / insert
data modify storage demo:data user merge value {level:2}
data modify storage demo:data user.tags append value ["tester"]
data modify storage demo:data user.tags insert 1 value "operator"

# 3. compute 保留目标 NBT 类型
data modify storage demo:data user.level compute add value 1

# 4. 条件命令
execute if data storage demo:data {user:{level:3}} run say 等级提升成功！
execute unless data storage demo:data missing run say unless 分支执行了

# 5. 把子命令结果写入 storage
execute store result storage demo:data snapshot.level int 1 run data get storage demo:data user.level

# 6. 普通函数 + 宏函数
function demo:lib/announce
data modify storage demo:data macro set value {amount:5}
function demo:lib/add_counter with storage demo:data macro

# 7. 输出最终数据
data get storage demo:data user
data get storage demo:data snapshot.level
data get storage demo:data counter

say 演示结束
