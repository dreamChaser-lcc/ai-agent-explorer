# 04 · Redis 命令与排障速查

> **定位**：`redis-cli` 日常键值查询、TTL/过期控制、安全扫描、大 Key / 慢日志 / 连接排查，以及本项目 Docker 与 Windows 双开 6379 排障速查。
> **返回总览**：[00 · 开发速查手册总索引](./00·总索引.md) ｜ **关联课程**：[L5·缓存](../实战需求/L5·缓存.md) / [A5·高并发系统设计与RPC底层](../高级后端进阶/A5·高并发系统设计与RPC底层.md) / [Redis 08·Spring实战整合](../Redis实战/08·Spring实战整合.md)

---

## 目录

- [一、连接 Redis（本项目容器直连）](#redis-1)
- [二、Key 查询与安全扫描（开发环境 vs 线上红线）](#redis-2)
- [三、五大高频数据类型速查](#redis-3)
- [四、TTL、过期时间与清理](#redis-4)
- [五、服务端排查与性能诊断（CLIENT / INFO / SLOWLOG / 大 Key）](#redis-5)
- [六、Windows 6379 端口冲突快速判断](#redis-6)
- [七、Lua 原子脚本与 Pub/Sub 多级缓存广播（高并发实战）](#redis-7)

---

<a id="redis-1"></a>
## 一、连接 Redis（本项目容器直连）

```bash
# 进入本项目 Docker Redis 容器交互终端
docker exec -it research-redis redis-cli

# 带中文不转义（防止中文 Key/Value 显示成 \xe6\xa0\x87\xe7\xad\xbe）
docker exec -it research-redis redis-cli --raw

# 连远程 / 带密码 / 指定 DB（如 1 号库）
redis-cli -h 127.0.0.1 -p 6379 -a <密码> -n 1

# 连通性探活（返回 PONG 即通）
docker exec research-redis redis-cli PING
```

> **可视化替代**：运行 `.\start-dev-docker.ps1` 后可直接打开 **Redis Insight**（`http://localhost:5540`），图形化看 Key 树、TTL 倒计时与 JSON 格式化。

---

<a id="redis-2"></a>
## 二、Key 查询与安全扫描（开发环境 vs 线上红线）

```redis
# ✅ 本地开发 / 测试环境（Key 很少时）
KEYS *                       # 列出当前库所有 Key
KEYS l1Tag*                  # 按前缀模糊查（如查 L5 标签缓存）
EXISTS l1TagById::1          # 判断 Key 是否存在（1=存在，0=不存在）
TYPE l1TagById::1            # 看 Key 的数据结构类型（string/hash/list/set/zset）
DBSIZE                       # 当前库 Key 总数（O(1) 极快，线上安全）

# ✅ 线上生产环境（⚠️ 严禁 KEYS *，单线程阻塞会导致全站雪崩！必须用 SCAN）
SCAN 0 MATCH l1Tag* COUNT 100
#   0      = 游标起点（返回的新游标不为 0 就继续传下去，回到 0 表示扫完）
#   MATCH  = 前缀/通配匹配
#   COUNT  = 每次扫描的槽位提示数量（不是精确返回条数）
```

---

<a id="redis-3"></a>
## 三、五大高频数据类型速查

```redis
# 1. String（缓存对象 JSON、分布式锁、幂等占位、计数器）
GET l1TagById::1
SET mykey "hello" EX 60              # EX 60 = 60 秒过期（等价 SETEX）
SET lock:tag:1 "uuid" NX PX 30000    # NX=不存在才设（原子加锁），PX=毫秒过期
INCR counter:api                     # 原子自增 +1
DEL key1 key2                        # 删除 Key（线上大 Key 建议用 UNLINK 异步删）

# 2. Hash（存结构化对象字段，适合局部更新）
HGETALL user:1001                    # 看所有字段与值
HGET user:1001 name                  # 取单个字段
HSET user:1001 name "lcc" age 25     # 设置字段
HDEL user:1001 age                   # 删除字段

# 3. List（简单队列、最新列表）
LRANGE mylist 0 9                    # 看前 10 条（0 -1 看全部）
LLEN mylist                          # 列表长度
LPUSH / RPUSH / LPOP / RPOP          # 左右推入/弹出

# 4. Set（去重集合、标签交并集）
SMEMBERS tags:post:1                 # 看所有成员（⚠️ 集合很大时改用 SSCAN）
SISMEMBER tags:post:1 "java"         # 判断是否存在
SCARD tags:post:1                    # 元素个数

# 5. ZSet（排行榜、延迟队列）
ZRANGE rank:score 0 9 WITHSCORES     # 正序前 10（高分在前用 ZREVRANGE）
ZSCORE rank:score "user1"            # 查某成员分数
ZCARD rank:score                     # 成员总数
```

---

<a id="redis-4"></a>
## 四、TTL、过期时间与清理

```redis
TTL l1TagById::1          # 剩余过期时间（秒）
#   返回值含义：
#     > 0  : 剩余秒数
#     -1   : 永不过期（没设 TTL）
#     -2   : Key 不存在（或已过期）
PTTL l1TagById::1         # 剩余过期时间（毫秒）
EXPIRE mykey 300          # 给已有 Key 补设 300 秒过期
PERSIST mykey             # 移除过期时间（变成永不过期）

# ⚠️ 高危清理命令（仅限本地测试清缓存，线上严禁！）
FLUSHDB                   # 清空当前 DB
FLUSHALL                  # 清空所有 DB
```

---

<a id="redis-5"></a>
## 五、服务端排查与性能诊断（CLIENT / INFO / SLOWLOG / 大 Key）

```redis
# 1. 看谁连着这个 Redis（判断后端到底连进 Docker 还是本机）
CLIENT LIST
#   关键字段：
#     addr=...       客户端 IP:端口（容器内看到 172.18.0.1 说明是宿主机连进来的）
#     lib-name=...   Redis 7+ 支持客户端上报驱动名（如 Lettuce/Redisson）
#     cmd=...        最近执行的命令（subscribe 通常是 Redisson 看门狗/发布订阅连接）

# 2. 看服务版本、内存、命中率、连接数
INFO server               # redis_version（一眼区分 Windows 5.0 还是 Docker 7.x）
INFO memory               # used_memory_human / maxmemory_human / mem_fragmentation_ratio
INFO stats                # keyspace_hits / keyspace_misses（算缓存命中率）
INFO clients              # connected_clients（当前连接数）

# 3. 查慢查询（定位是谁把 Redis 拖慢了）
SLOWLOG GET 10            # 看最近 10 条慢命令（单位微秒）
SLOWLOG LEN               # 慢日志条数

# 4. 实时抓包看 Redis 正在执行什么命令（⚠️ 仅本地开发用，线上开 MONITOR 性能腰斩）
MONITOR
```

```bash
# 5. 宿主机命令行扫大 Key / 热 Key（不阻塞单线程，-i 0.1 每百条休眠 0.1 秒）
docker exec research-redis redis-cli --bigkeys -i 0.1
docker exec research-redis redis-cli --memkeys -i 0.1
```

---

<a id="redis-6"></a>
## 六、Windows 6379 端口冲突快速判断

> 现象：本机同时装了 Windows 版 Redis 服务和 Docker `research-redis` 时，后端写缓存成功，但 `docker exec research-redis redis-cli KEYS *` 却是空的。

```powershell
# ① 看 6379 被哪些进程监听（同时出现 127.0.0.1:6379 和 [::]:6379 就是双开）
netstat -ano | Select-String ":6379"

# ② 查进程名（redis-server.exe = Windows 本地服务；com.docker.backend = Docker Desktop）
Get-Process -Id <PID> | Select-Object Id, ProcessName, Path

# ③ 停掉冲突的 Windows Redis 服务并改为手动启动（管理员 PowerShell）
Stop-Service Redis
Set-Service Redis -StartupType Manual
```

---

<a id="redis-7"></a>
## 七、Lua 原子脚本与 Pub/Sub 多级缓存广播（高并发实战）

> 适用场景：秒杀扣库存 + 一人一单防超卖、限流计数、Caffeine + Redis 多级缓存跨节点失效通知（详见 [A5·高并发系统设计与RPC底层](../高级后端进阶/A5·高并发系统设计与RPC底层.md#a5-4-2) ｜ Lua 完整语法与脚本模板见 [14·Lua语法与Redis脚本速查](./14·Lua语法与Redis脚本速查.md)）。

| 命令 | 参数格式 | 作用与简明示例 | 适用/注意 |
|---|---|---|---|
| `EVAL` | `EVAL "<lua>" numkeys key... arg...` | 直接上传并原子执行 Lua 脚本 | 调试方便；高频调用反复传脚本费带宽 |
| `SCRIPT LOAD` | `SCRIPT LOAD "<lua>"` | 将 Lua 脚本缓存在服务端并返回 40 位 `SHA1` | 配合 `EVALSHA` 使用（生产标准写法） |
| `EVALSHA` | `EVALSHA <sha1> numkeys key... arg...` | 通过 `SHA1` 执行已缓存的 Lua 脚本 | 若遇 `NOSCRIPT` 错误自动降级 `EVAL` 重新加载 |
| `SCRIPT EXISTS` | `SCRIPT EXISTS <sha1>` | 检查脚本是否已缓存在服务端（`1`=存在） | 排查 `NOSCRIPT` 时使用 |
| `SUBSCRIBE` | `SUBSCRIBE <channel>` | 阻塞订阅频道，实时接收失效广播消息 | 客户端重连期间可能漏消息，需配本地缓存短 TTL 兜底 |
| `PUBLISH` | `PUBLISH <channel> "<msg>"` | 向频道发布广播，返回当前收到的订阅者数量 | 返回 `0` 代表无在线订阅者 |
| `PUBSUB CHANNELS` | `PUBSUB CHANNELS [pattern]` | 查看当前活跃的订阅频道列表 | 线上排查多级缓存广播是否连上 |

```bash
# 1. 注册并执行秒杀 Lua 原子脚本（numkeys=2 表示前 2 个参数是 KEYS，第 3 个是 ARGV）
docker exec research-redis redis-cli SCRIPT LOAD "if redis.call('SISMEMBER',KEYS[2],ARGV[1])==1 then return -1 end; local s=tonumber(redis.call('GET',KEYS[1]) or '0'); if s<=0 then return 0 end; redis.call('DECR',KEYS[1]); redis.call('SADD',KEYS[2],ARGV[1]); return 1"
docker exec research-redis redis-cli EVALSHA <上面返回的SHA1> 2 a5:seckill:stock:sku1 a5:seckill:bought:sku1 user-A

# 2. 多级缓存失效广播（窗口 A 订阅，窗口 B 发布）
docker exec -it research-redis redis-cli SUBSCRIBE a5:cache:evict
docker exec research-redis redis-cli PUBLISH a5:cache:evict "product:sku1"
```

> ⚠️ **线上高危红线**：
> 1. Redis Cluster 集群模式下，Lua 访问多个 Key 必须使用相同的 `{hashTag}`（如 `stock:{sku1}` 与 `bought:{sku1}`），否则直接报 `CROSSSLOT` 错误；
> 2. Lua 在 Redis 主线程独占执行，**严禁在脚本里写耗时循环或大集合全扫**，防止卡死整个 Redis 实例；
> 3. **严禁在线上随意执行 `SCRIPT FLUSH`**，会导致全网正在跑 `EVALSHA` 的客户端瞬间批量报 `NOSCRIPT`。
