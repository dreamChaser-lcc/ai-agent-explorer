# 14 · Lua 语法与 Redis 脚本速查

> **定位**：面向后端高并发与前端转后端开发者的 **Lua 核心语法 + Redis Lua 原子脚本实战词典**——先用 JS/TS 对照表 1 分钟避开 Lua 6 大“反直觉”坑，再覆盖变量/控制流/Table/函数、Redis 专属 API（`KEYS`/`ARGV`/`redis.call`/`cjson`）、4 套生产级最小脚本模板与 Spring Boot `DefaultRedisScript` 集成写法。
> **返回总览**：[00 · 开发速查手册总索引](./00·总索引.md) ｜ **关联课程 / 速查**：[A5 · 高并发系统设计与 RPC 底层](../高级后端进阶/A5·高并发系统设计与RPC底层.md) / [04 · Redis 命令与排障速查](./04·Redis命令与排障.md#redis-7)

---

## 目录

- [一、1 分钟速通：JS / TS vs Lua 六大反直觉差异（避坑必看）](#lua-1)
- [二、Lua 核心基础语法速查（变量 / 运算 / 流程控制 / Table / 函数）](#lua-2)
  - [2.1 变量、数据类型与类型转换](#lua-2-1)
  - [2.2 运算符与字符串操作](#lua-2-2)
  - [2.3 条件分支与循环（`if` / `for` / `ipairs` vs `pairs`）](#lua-2-3)
  - [2.4 万能容器 `table`（数组 + 对象二合一）与常用内置函数](#lua-2-4)
  - [2.5 函数定义与多返回值](#lua-2-5)
- [三、Redis Lua 专属桥梁 API 与类型映射（后端核心）](#lua-3)
- [四、四大生产高频 Redis Lua 最小脚本模板（直接复制可用）](#lua-4)
- [五、Spring Boot `DefaultRedisScript` 调用最小代码示例](#lua-5)
- [六、⚠️ Redis Lua 线上高危红线与常见报错速排](#lua-6)

---

<a id="lua-1"></a>
## 一、1 分钟速通：JS / TS vs Lua 六大反直觉差异（避坑必看）

Lua 语法本身非常像轻量版 JavaScript，但以下 **6 个差异**是 JS/Java 开发者写 Redis Lua 脚本时 **90% 踩坑的元凶**：

| 维度 | JavaScript / Java 习惯 | Lua 真实规则 | 极易踩坑示例 |
|---|---|---|---|
| **1. 数组下标起点** | 从 **`0`** 开始：`arr[0]` | **从 `1` 开始**：`KEYS[1]`、`ARGV[1]` | 写 `KEYS[0]` 拿到的是 `nil`！ |
| **2. 不等于符号** | `!=` / `!==` | **`~=`**（波浪号加等号） | 写 `a != b` 直接报语法错 `syntax error` |
| **3. 真假值判定（⚠️ 巨坑）** | `0`、`""`、`null`、`false` 都为假 | **只有 `false` 和 `nil` 为假！数字 `0` 和空串 `""` 都是 `true`！** | `if 0 then` 会进分支！判断数量必须显式写 `if stock > 0 then` |
| **4. 变量作用域（⚠️ 必加 `local`）** | `const` / `let` 局部声明 | 不写 `local` 默认是**全局变量**；**Redis 沙箱禁止写全局变量** | 漏写 `local stock = ...` 在 Redis 里直接报错 `Script attempted to create global variable` |
| **5. 拼接 / 长度 / 注释** | `+` 拼接、`.length`、`//` 注释 | **`..`** 拼接字符串、**`#`** 取长度、**`--`** 单行注释 | `"user:" .. uid`、`#KEYS`、`-- 注释` |
| **6. 语句块结束符** | 花括号 `{ ... }` | **`then ... end`** / **`do ... end`** | `if`、`for`、`while`、`function` 结尾一律配 `end` |

---

<a id="lua-2"></a>
## 二、Lua 核心基础语法速查（变量 / 运算 / 流程控制 / Table / 函数）

<a id="lua-2-1"></a>
### 2.1 变量、数据类型与类型转换

| 类型 / 语法 | 常用写法与示例 | 作用与后端避坑提示 |
|---|---|---|
| `local` 局部变量 | `local stock = 10` | **Redis 脚本里所有变量必须加 `local`**；未赋值默认为 `nil` |
| `nil` | `local x = nil` | 表示“空/不存在”（相当于 JS `null`/`undefined`）；把 table 字段设为 `nil` 等价于删除该字段 |
| `boolean` | `true` / `false` | 只有 `false` 与 `nil` 为假，**`0` 和 `""` 均为真** |
| `number` | `10`、`3.14` | Lua 5.1（Redis 内置版本）所有数字底层均为双精度浮点 `double` |
| `string` | `'hello'` / `"hello"` / `[[多行]]` | 单双引号等价；不可变字符串 |
| `tonumber(v)` | `local n = tonumber(ARGV[1])` | **极高频**：Redis 传进来的 `ARGV[i]` 和 `GET` 返回值全是字符串，做大小比较或加减前**务必先 `tonumber()`** |
| `tostring(v)` | `tostring(123)` | 数字转字符串；若与 `..` 拼接通常会自动转，但显式转更安全 |
| `type(v)` | `type(val)` | 返回 `"nil"` / `"boolean"` / `"number"` / `"string"` / `"table"` / `"function"` |

> ⚠️ **经典陷阱：`redis.call('GET', key)` 在 Key 不存在时返回 `false`（不是 `nil`！）**
> 因此写默认值兜底推荐统一写法：`local stock = tonumber(redis.call('GET', KEYS[1]) or '0')`（因为 `false or '0'` 会短路取 `'0'`，再 `tonumber('0')` 稳稳得到 `0`）。

---

<a id="lua-2-2"></a>
### 2.2 运算符与字符串操作

| 类别 | 运算符 / API | 作用与简明示例 | 备注 |
|---|---|---|---|
| **算术** | `+` `-` `*` `/` `%` `^` | `10 % 3`（取模 `1`）、`2 ^ 3`（乘方 `8`） | 无 `++` / `--` / `+=`！自增必须写 `i = i + 1` |
| **比较** | `==` **`~=`** `<` `<=` `>` `>=` | `if owner ~= ARGV[1] then` | 不会隐式转换类型：`"1" == 1` 为 **`false`** |
| **逻辑** | **`and`** **`or`** **`not`** | `local v = a or 'default'`、`if not ok then` | 模拟三元表达式：`a and b or c`（注意 `b` 不能为 `false`/`nil`） |
| **字符串拼接** | **`..`** | `'stock:' .. skuId` | 不要用 `+`（`+` 会尝试把两边当数字相加，非数字直接报错） |
| **取长度** | **`#`** | `#KEYS`、`#'abc'`（返回 `3`） | 对数组型 table 返回连续元素个数；对字典型 table **`#t` 不可靠（返回 0）** |
| **字符串库** | `string.sub` / `string.find` / `string.format` | `string.format("sku=%s,left=%d", id, n)` | `string.sub("abcdef", 1, 3)` 返回 `"abc"`（下标同样从 1 起） |

---

<a id="lua-2-3"></a>
### 2.3 条件分支与循环（`if` / `for` / `ipairs` vs `pairs`）

| 结构 | 标准语法骨架 | 核心要点 |
|---|---|---|
| **条件分支** | `if cond1 then ... elseif cond2 then ... else ... end` | 注意是连写的 **`elseif`**（不是 `else if`），结尾必配 `end` |
| **数值 `for` 循环** | `for i = 1, #KEYS, 1 do ... end` | 语法 `for 起始, 结束(含), 步长(可省默认1) do`；**包含结束值 `#KEYS`** |
| **数组遍历 `ipairs`** | `for idx, val in ipairs(KEYS) do ... end` | 按 `1, 2, 3...` 顺序遍历数组，**遇到第一个 `nil` 立即停止** |
| **全表遍历 `pairs`** | `for k, v in pairs(dict) do ... end` | 遍历字典/混合表所有键值对（**遍历顺序不保证有序**） |
| **`while` 循环** | `while cond do ... end` | 支持 `break` 跳出循环（Lua 5.1 **没有 `continue` 关键字**） |

---

<a id="lua-2-4"></a>
### 2.4 万能容器 `table`（数组 + 对象二合一）与常用内置函数

Lua 里没有独立的 Array、List、Map 或 Object，**一切复合结构全都是 `table`**：

```lua
-- 1. 当数组用（下标从 1 开始）
local arr = { "apple", "banana", "cherry" }
local first = arr[1]                 -- "apple"
table.insert(arr, "date")            -- 尾部追加（等价 JS push）
local last = table.remove(arr)       -- 尾部弹出（等价 JS pop）
local joined = table.concat(arr, ",")-- 拼成 "apple,banana,cherry"

-- 2. 当字典 / 对象用（等价 JS Object / Java HashMap）
local user = { id = 1001, name = "alice" }
local name = user.name               -- 等价 user["name"]
user.role = "ADMIN"                  -- 动态新增字段
user.role = nil                      -- 置为 nil 即删除该字段

-- 3. 批量拆包传给 Redis 命令（极高频：unpack）
local fields = { "name", "alice", "age", "25" }
redis.call("HSET", KEYS[1], unpack(fields)) -- Lua 5.1(Redis) 用 unpack，Lua 5.2+ 用 table.unpack
```

---

<a id="lua-2-5"></a>
### 2.5 函数定义与多返回值

```lua
-- 局部函数（Redis 中同样务必加 local）
local function calcDiscount(price, rate)
    local finalPrice = price * rate
    local saved = price - finalPrice
    return finalPrice, saved         -- Lua 原生支持一次返回多个值！
end

local pay, discount = calcDiscount(100, 0.8) -- pay = 80, discount = 20
```

---

<a id="lua-3"></a>
## 三、Redis Lua 专属桥梁 API 与类型映射（后端核心）

Redis 内置的是 **Lua 5.1** 沙箱环境，额外注入了以下核心对象和库：

| Redis 注入对象 / API | 参数与用法示例 | 作用与关键差异 |
|---|---|---|
| **`KEYS[1..N]`** | `KEYS[1]`、`KEYS[2]` | 接收 `EVAL/EVALSHA` 传入的 **Redis Key 列表**（从 `1` 开始）；Redis Cluster 靠它算 Hash Slot，**所有要操作的 Key 必须通过 `KEYS` 传入，严禁在脚本内拼接硬编码 Key！** |
| **`ARGV[1..M]`** | `ARGV[1]`、`tonumber(ARGV[2])` | 接收非 Key 的**业务参数**（如 `userId`、扣减数量、过期秒数、锁 UUID），传入时均为字符串 |
| **`redis.call(cmd, ...)`** | `redis.call('DECR', KEYS[1])` | 执行 Redis 命令；**命令报错时直接中断脚本并把异常抛回给客户端**（99% 场景优先用它） |
| **`redis.pcall(cmd, ...)`** | `local res = redis.pcall('GET', KEYS[1])` | 保护模式执行命令；**报错时不中断脚本**，而是返回 `{ err = "..." }` 供你自行捕获兜底 |
| **`cjson.decode(str)`** | `local obj = cjson.decode(jsonStr)` | 把 JSON 字符串解析为 Lua `table`（Redis 内置 `cjson` 库，无需安装） |
| **`cjson.encode(tbl)`** | `local str = cjson.encode(obj)` | 把 Lua `table` 序列化为 JSON 字符串（空表默认编码为 `"{}"`） |
| **`redis.log(level, msg)`** | `redis.log(redis.LOG_WARNING, "debug")` | 向 Redis 服务端日志输出调试信息（级别：`LOG_DEBUG`/`VERBOSE`/`NOTICE`/`WARNING`） |

#### Redis ↔ Lua 类型转换速查（最易丢数据/判错的 4 条规则）

| 方向 | 原始值 | 转换结果 | ⚠️ 必记避坑点 |
|---|---|---|---|
| **Redis → Lua** | `GET` 不存在的 Key（Bulk `nil`） | Lua **`false`** | **不是 `nil`！** 判空用 `if not val then` 或 `val or '0'`（同时兜住 `false` 和 `nil`） |
| **Redis → Lua** | `OK` 状态回复（如 `SET`） | `{ ok = "OK" }` | 是 table，非字符串 `"OK"`；判成功可看 `res.ok == "OK"` |
| **Lua → Redis** | Lua 浮点数字 `3.99` | Redis 整数 **`3`** | ⚠️ **Redis 协议返回数字时直接截断小数！** 要返回小数（如金额/比率）必须先 **`tostring(3.99)`** 当字符串返回！ |
| **Lua → Redis** | Lua `false` / `nil` | Redis `nil`（Java 收到 `null`） | Lua 返回 `true` 会被 Redis 转成整数 **`1`**；建议业务统一显式返回整数状态码（`1` / `0` / `-1`）最清晰 |

---

<a id="lua-4"></a>
## 四、四大生产高频 Redis Lua 最小脚本模板（直接复制可用）

### 模板 1：高并发秒杀 —— 一人一单 + 原子预扣库存（A5 实测同款）
```lua
-- KEYS[1] = stock:{skuId}, KEYS[2] = bought:{skuId}, ARGV[1] = userId
-- 返回值：1 = 预扣成功, -1 = 重复下单, 0 = 库存售罄
if redis.call('SISMEMBER', KEYS[2], ARGV[1]) == 1 then
    return -1
end
local stock = tonumber(redis.call('GET', KEYS[1]) or '0')
if stock <= 0 then
    return 0
end
redis.call('DECR', KEYS[1])
redis.call('SADD', KEYS[2], ARGV[1])
return 1
```

### 模板 2：分布式锁安全释放 —— 防“锁过期误删别人锁”
```lua
-- KEYS[1] = lock:order:{orderId}, ARGV[1] = 当前线程持有的唯一 lockToken(UUID)
-- 返回值：1 = 确认是自己的锁并释放成功, 0 = 锁已过期或已被他人持有（拒绝误删）
if redis.call('GET', KEYS[1]) == ARGV[1] then
    return redis.call('DEL', KEYS[1])
end
return 0
```

### 模板 3：固定时间窗口接口限流（如 60 秒最多 100 次）
```lua
-- KEYS[1] = rate:limit:{userId}, ARGV[1] = 最大次数(100), ARGV[2] = 窗口秒数(60)
-- 返回值：1 = 放行, 0 = 触发限流
local limit = tonumber(ARGV[1])
local windowSec = tonumber(ARGV[2])
local current = redis.call('INCR', KEYS[1])
if current == 1 then
    redis.call('EXPIRE', KEYS[1], windowSec) -- 首次计数原子补设过期时间，防止死 Key
end
if current > limit then
    return 0
end
return 1
```

### 模板 4：滑动窗口精准限流（基于 ZSet 时间戳）
```lua
-- KEYS[1] = rate:sliding:{userId}, ARGV[1] = 当前毫秒时间戳, ARGV[2] = 窗口毫秒(60000), ARGV[3] = 阈值(100), ARGV[4] = 唯一请求ID
-- 返回值：1 = 放行, 0 = 触发限流
local now = tonumber(ARGV[1])
local windowMs = tonumber(ARGV[2])
local limit = tonumber(ARGV[3])
redis.call('ZREMRANGEBYSCORE', KEYS[1], 0, now - windowMs) -- ① 清理窗口外的过期记录
if redis.call('ZCARD', KEYS[1]) >= limit then              -- ② 统计窗口内已有请求数
    return 0
end
redis.call('ZADD', KEYS[1], now, ARGV[4])                  -- ③ 记录本次请求
redis.call('PEXPIRE', KEYS[1], windowMs)                   -- ④ 自动过期防内存泄漏
return 1
```

---

<a id="lua-5"></a>
## 五、Spring Boot `DefaultRedisScript` 调用最小代码示例

在 Spring Boot（本项目已引入 `spring-boot-starter-data-redis`）中，推荐把 `.lua` 脚本放到 `src/main/resources/lua/` 下，并通过单例 `DefaultRedisScript` 执行——Spring 底层会自动优先走 **`EVALSHA`**，仅在首次或遇到 `NOSCRIPT` 时降级 `EVAL` 注册，省带宽又零侵入：

```java
// 1. 启动时加载一次脚本（推荐声明为 Spring Bean，避免每次请求重复读磁盘算 SHA1）
@Bean
public DefaultRedisScript<Long> seckillScript() {
    DefaultRedisScript<Long> script = new DefaultRedisScript<>();
    script.setLocation(new ClassPathResource("lua/seckill_deduct.lua"));
    script.setResultType(Long.class); // 显式指定返回类型（整数状态码统一用 Long）
    return script;
}

// 2. 业务 Service 调用：传入 KEYS 列表 + ARGV 可变参数
public long trySeckill(String skuId, String userId) {
    List<String> keys = List.of(
            "seckill:stock:{" + skuId + "}",  // 相同 {skuId} Hash Tag，兼容 Redis Cluster！
            "seckill:bought:{" + skuId + "}"
    );
    Long code = stringRedisTemplate.execute(seckillScript, keys, userId);
    return code == null ? 0L : code;          // 1=成功, -1=重复下单, 0=售罄
}
```
> 本项目 Redis 依赖配置：[backend/pom.xml](../../backend/pom.xml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/pom.xml) ｜ 本机实测验证步骤见：[A5 演练二](../高级后端进阶/A5·高并发系统设计与RPC底层.md#a5-4-2)

---

<a id="lua-6"></a>
## 六、⚠️ Redis Lua 线上高危红线与常见报错速排

1. **⚠️ 严禁写隐式全局变量**：所有变量、辅助函数前必须加 `local`，否则 Redis 沙箱直接拒绝执行（`Script attempted to create global variable`）。
2. **⚠️ 严禁在 Lua 内写死 Key 或漏加集群 Hash Tag**：所有操作的 Key 必须从 `KEYS[]` 传入；Redis Cluster 模式下多 Key 脚本必须共享同一 `{hashTag}`（如 `a:{sku1}` 与 `b:{sku1}`），否则直接报 `CROSSSLOT`。
3. **⚠️ 严禁执行慢操作 / 死循环 / `KEYS *`**：Lua 独占 Redis 主线程，超时（默认 `lua-time-limit` 5 秒）会阻塞全站请求；只允许做常数级 O(1) 或极小集合的原子判断。
4. **⚠️ 严禁直接返回小数或用 `if 0 then` 判假**：Lua 的 `0` 为真（必须写 `> 0`）；返回浮点会被截断取整（必须 `tostring()`）。
5. **⚠️ 严禁在 Lua 中使用随机数或系统时间导致主从不一致**：纯写逻辑应由 Java 调用方生成时间戳/UUID 通过 `ARGV` 传入，保证主库与从库重放结果 100% 确定（Redis 5+ 默认命令复制已缓解，但传参仍是最佳工程规范）。
6. **⚠️ 高频报错一秒速排**：
   - `NOSCRIPT No matching script` → Redis 重启或执行过 `SCRIPT FLUSH`，用 `EVAL` 重新上传或交给 Spring `DefaultRedisScript` 自动重试；
   - `attempt to compare nil with number` / `attempt to compare string with number` → 忘了对 `ARGV[i]` 或 `GET` 结果做 `tonumber(... or '0')`；
   - `ERR user_script: ... attempt to index global 'KEY'` → 把 `KEYS` 拼错成了 `KEY`（注意复数大写 `KEYS` / `ARGV`）。
