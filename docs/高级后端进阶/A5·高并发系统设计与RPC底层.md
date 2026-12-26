# A5 · 高并发系统设计与 RPC 底层（秒杀 / 多级缓存 / 分布式 ID / 分库分表 / Dubbo & gRPC）

> **定位**：高级 Java 后端工程师第五课——吃透中大厂面试与真实大流量生产中必考的五大系统设计支柱：**QPS 10 万级秒杀与多级缓存、缓存与数据库最终一致性（Canal）、分布式 ID（Snowflake 与时钟回拨）、分库分表深水区（基因法与不停机扩容）、RPC 底层原理（手写 Mini-RPC + Dubbo 3 / gRPC / OpenFeign 深度对比）**，并在本机通过 `HighConcurrencyRpcLab` 与真实 Docker `research-redis` 逐项跑通验证。
> **返回总纲**：[00 · 高级后端进阶总纲与路线图](./00·进阶总纲与路线图.md) ｜ **关联课程**：[A4 · 分布式事务与最终一致性](./A4·分布式事务与最终一致性实战.md) / [L5 · 缓存](../实战需求/L5·缓存.md) / [L6 · 事件驱动与 MQ](../实战需求/L6·事件驱动与MQ.md) ｜ **命令速查**：[04 · Redis 命令与排障速查](../开发速查手册/04·Redis命令与排障.md) / [14 · Lua 语法与 Redis 脚本速查](../开发速查手册/14·Lua语法与Redis脚本速查.md) / [05 · Kafka 命令与排障速查](../开发速查手册/05·Kafka命令与排障.md)

---

## 目录

- [一、先建心智（前端大促视角 → 后端高并发防线）](#a5-1)
- [二、五大核心架构与底层原理深挖](#a5-2)
  - [2.1 高并发秒杀全链路防线与热点多级缓存（Caffeine + Redis + Pub/Sub）](#a5-2-1)
  - [2.2 缓存与数据库最终一致性：延迟双删局限 vs Canal 订阅 Binlog](#a5-2-2)
  - [2.3 分布式 ID 选型与 Snowflake 雪花算法（含时钟回拨 3 大解法）](#a5-2-3)
  - [2.4 分库分表深水区：基因法、跨分片深分页与不停机双写扩容](#a5-2-4)
  - [2.5 RPC 底层原理与协议对比（Mini-RPC / Dubbo 3 / gRPC / OpenFeign）](#a5-2-5)
- [三、最小代码示例与源码拆解](#a5-3)
- [四、双轨真机实测与完整四件套动手演练](#a5-4)
  - [4.1 演练一：`HighConcurrencyRpcLab` 四大高并发与 RPC 底层实验（完整四件套）](#a5-4-1)
  - [4.2 演练二：真实 Docker `research-redis` 执行 Lua 原子秒杀与 `EVALSHA`（完整四件套）](#a5-4-2)
  - [4.3 演练三：真实 Docker `research-redis` 验证 Pub/Sub 多级缓存广播失效（完整四件套）](#a5-4-3)
- [五、高并发架构 ⚠️ 生产避坑红线](#a5-5)
- [六、面试白板必答验收清单](#a5-6)
- [七、涉及文件索引](#a5-7)
- [八、常见疑问与问答记录（Q&A）](#a5-8)

---

<a id="a5-1"></a>
## 一、先建心智（前端大促视角 → 后端高并发防线）

做过前端大促活动页（比如双十一抢券、演唱会抢票）的同学，对“高并发流量治理”其实已经有天然直觉。后端高并发系统设计的本质，就是把**前端的防抖节流、CDN 静态化、本地内存状态缓存**，按漏斗逐层延伸到网关、缓存、消息队列和数据库：

| 高并发痛点 | 前端熟悉的心智类比 | 后端架构对应解法 | 核心目的 |
|---|---|---|---|
| **瞬间 10 万 QPS 洪峰** | 按钮置灰防连点 + 静态页放 CDN + 验证码挡脚本 | 网关限流（令牌桶/Sentinel）+ Redis Lua 内存原子预扣 + Kafka 异步削峰 | **把 99.9% 无效流量拦在数据库门外** |
| **顶流明星/爆款商品热点 Key** | 浏览器内存 `Map` 缓存热数据，避免狂刷接口 | **L1 Caffeine 本地堆内缓存 + L2 Redis + Pub/Sub 广播失效** | 防止单台 Redis 分片网卡/CPU 被单个热 Key 打爆 |
| **分库后主键自增会撞车** | 前端多 Tab 生成唯一 `uuid` 避开局部自增冲突 | **Snowflake 64-bit 雪花算法**（时间戳 + 机房 + 机器 + 序号） | 全局唯一 + 趋势递增（对 MySQL B+ 树友好）+ 零中心节点瓶颈 |
| **单表超 2000 万行查询变慢** | 表格数据太大按字母/页签拆成多个独立数据源 | **分库分表（ShardingSphere）+ 基因法 + 异构索引/ES** | 突破单机磁盘 IO 与 B+ 树层高瓶颈 |
| **微服务间高频内部调用** | 相比每次新建 HTTP 文本请求，用长连接 + 二进制 Protobuf 传数据 | **RPC（Dubbo 3 / gRPC）**：动态代理 + 二进制紧凑帧 + TCP/HTTP2 长连接复用 | 比 HTTP/1.1 + JSON 更低延迟、更省带宽、更强服务治理 |

---

<a id="a5-2"></a>
## 二、五大核心架构与底层原理深挖

<a id="a5-2-1"></a>
### 2.1 高并发秒杀全链路防线与热点多级缓存（Caffeine + Redis + Pub/Sub）

#### 1）QPS 10 万级秒杀系统全链路漏斗（面试白板可直接照画）

核心思想只有六个字：**读静分离、写削峰**——绝对不允许 10 万个请求直接打到 MySQL 执行 `UPDATE stock SET count = count - 1 WHERE count > 0`（单行行锁竞争会把数据库连接池在 1 秒内打满雪崩）。

```mermaid
flowchart TB
    U["10万 QPS 用户流量"] --> F1["第1层：CDN + 静态页\n商品详情/倒计时全静态化\n拦截 80% 静态浏览流量"]
    F1 --> F2["第2层：前端防抖 + 答题/滑块\n隐藏动态秒杀下单地址\n过滤黄牛脚本与无效连点"]
    F2 --> F3["第3层：API 网关 + Sentinel 限流\n令牌桶限流 + IP/UserId 黑名单\n多级本地缓存兜底热点商品"]
    F3 --> F4["第4层：Redis Lua 原子预扣\n单线程一步完成：查重(一人一单)\n判库存 -> DECR -> 记已购集合"]
    F4 -->|"库存不足/重复下单\n毫秒级直接拒绝"| REJ["快速返回：已售罄 / 勿重复抢购"]
    F4 -->|"仅 100~1000 个真实抢中请求"| MQ["第5层：Kafka / RocketMQ 异步削峰\n返回前端：排队中，轮询查单"]
    MQ --> CONS["第6层：订单消费服务\n按 DB 承受能力匀速消费落库\n幂等建单 + 真实扣库存"]
    CONS --> DLQ["第7层：超时未支付自动关单\n延迟队列(15min) -> 关单 + 回补 Redis/DB 库存"]
```

**为什么必须用 Redis Lua 脚本，而不能在 Java 里先 `GET` 再 `DECR`？**
- Java 里 `if (redis.get(stock) > 0) redis.decr(stock)` 是**两次独立网络通信**，高并发下 50 个线程同时读到 `stock = 1`，全冲进 `if` 里执行 `DECR`，直接把库存扣成 `-36`（详见下文 [实验 1](#a5-4-1) 实测现场）；
- Redis 执行 Lua 脚本期间，单线程事件循环会**把整段脚本打包为一个不可被打断的原子指令**，一步完成「查 `SISMEMBER` 防一人多单 → 校验 `GET stock > 0` → `DECR` 扣库存 → `SADD` 记入已购名单」，0 锁竞争、微秒级响应、零超卖。

#### 2）热点 Key 防护：L1 Caffeine + L2 Redis 多级缓存与广播失效

哪怕缓存命中率 99%，遇到“某顶流爆款 SKU”瞬间 20 万 QPS 打到同一个 Redis Key，Redis 单分片（单核极限约 8~10 万 QPS + 网卡带宽上限）依然会被打挂。解法是**在每个微服务 JVM 进程内加一层 Caffeine 本地缓存（L1）**：

```mermaid
flowchart LR
    REQ["高频读请求"] --> L1{"L1：本机 JVM Caffeine\n(纳秒~微秒级, 零网络 IO)"}
    L1 -->|"命中(热 Key 直接消化)"| RET["立即返回"]
    L1 -->|"未命中"| L2{"L2：Redis 集群\n(亚毫秒级)"}
    L2 -->|"命中"| FILL1["回填本机 Caffeine(短 TTL)\n并返回"]
    L2 -->|"未命中(加互斥锁防击穿)"| DB["L3：PostgreSQL / MySQL"]
    DB --> FILL2["回填 Redis + Caffeine"]

    UPD["后台修改商品价格/库存"] --> DBW["1. 更新数据库"]
    DBW --> DELR["2. 删除 Redis 缓存"]
    DELR --> PUB["3. Redis PUBLISH 广播失效频道\na5:cache:evict"]
    PUB --> N1["节点 A 收到广播\n淘汰本地 Caffeine"]
    PUB --> N2["节点 B 收到广播\n淘汰本地 Caffeine"]
```

- **热点 Key 怎么自动发现？** 生产常用京东 `hotkey` 框架、Redis 4+ `redis-cli --hotkeys`（依赖 LFU 淘汰策略），或在网关/客户端做滑动窗口本地计数，一旦某 Key 1 秒内访问超阈值，自动晋升写入 L1 Caffeine 并设置较短 TTL（如 10~30 秒）兜底。
- **为什么要加 Redis Pub/Sub 广播失效？** 节点 A 修改了商品数据并删了自己本地的 Caffeine，但节点 B、C 内存里还留着旧值；通过 `PUBLISH` 广播给所有节点订阅者，各节点毫秒级精准淘汰本机 Caffeine，同时辅以短 TTL 防止广播偶发丢失。

---

<a id="a5-2-2"></a>
### 2.2 缓存与数据库最终一致性：延迟双删局限 vs Canal 订阅 Binlog

在 [L5 · 缓存](../实战需求/L5·缓存.md) 里我们实践过 Cache-Aside（先更新数据库，再删缓存），但高级面试一定会继续追问：**“高并发读写交叉或删缓存失败了怎么办？”**

| 方案 | 执行顺序 | 核心痛点与并发漏洞 | 生产推荐度 |
|---|---|---|---|
| **先删缓存，再改 DB** | `DEL Redis` → `UPDATE DB` | ❌ **极易长期脏数据**：写线程刚删完缓存还没来得及提交 DB，读线程就查到旧 DB 值并写回缓存，之后一直是脏数据 | ❌ 不推荐 |
| **先改 DB，再删缓存（Cache-Aside）** | `UPDATE DB` → `DEL Redis` | ⚠️ 读脏窗口极小（仅当“缓存刚好失效 + 读旧值耗时竟比写 DB 更慢”才会发生），但若 `DEL Redis` 因网络抖动失败仍会脏 | ⭐⭐⭐ 常规 CRUD 够用（配 TTL 兜底） |
| **延迟双删** | `DEL` → `UPDATE DB` → `sleep(500ms)` → `DEL` | ⚠️ `sleep` 多久全靠拍脑袋（短了没用，长了拖吞吐/并发线程卡住），异步延迟删若进程重启依然会丢 | ⭐⭐ 过渡方案，面试知道局限即可 |
| **Canal 订阅 Binlog 异步删缓存** | 业务只管 `UPDATE DB` → **Canal 伪装从库读 Binlog** → 发 Kafka → 消费端幂等 `DEL Redis`（失败自动重试） | ✅ **完全解耦业务代码 + 天然按提交顺序 + MQ 保证至少删成功一次**（唯一代价是引入 Canal 组件与几十~几百毫秒异步延迟） | ⭐⭐⭐⭐⭐ **中大厂高一致性首选** |

```mermaid
flowchart LR
    APP["业务服务"] -->|"1. 只专注事务写库\n零缓存侵入"| DB[("MySQL / PG\n写入 Binlog / WAL")]
    DB -->|"2. 伪装主从复制\n实时监听行级变更"| CANAL["Canal / Debezium"]
    CANAL -->|"3. 投递变更事件"| MQ["Kafka 队列"]
    MQ -->|"4. 消费者幂等删缓存\n失败指数退避重试"| REDIS[("Redis 缓存")]
    REDIS -.->|"兜底：每个 Key 仍配合理 TTL"| TTL["最终一致性双保险"]
```

---

<a id="a5-2-3"></a>
### 2.3 分布式 ID 选型与 Snowflake 雪花算法（含时钟回拨 3 大解法）

分库分表或微服务拆分后，单机数据库的 `AUTO_INCREMENT` 自增主键彻底失效（不同库会撞车）。主流四大分布式 ID 方案对比：

| 方案 | 核心原理 | 优点 | 致命短板 | 典型场景 |
|---|---|---|---|---|
| **UUID / UUIDv7** | 128-bit 随机数（UUIDv7 带时间戳前缀） | 零依赖、本地生成极快 | 传统 UUIDv4 无序导致 MySQL B+ 树频繁**页分裂**，占 36 字节字符串索引膨胀 | 链路追踪 `traceId`、幂等 Token（UUIDv7 可用于非整型主键场景） |
| **数据库号段模式（美团 Leaf-Segment）** | 发号器每次从 DB 批量领一个号段（如 `1000~2000`）放内存自增，用到 10% 时双 Buffer 异步预取下一段 | ID 严格递增、不依赖系统时钟、扛 DB 短暂抖动 | ID 暴露业务增量趋势（可被竞品推算日订单量） | 电商订单号前缀、需要严格紧凑递增的业务 |
| **Redis `INCR` / `INCRBY`** | 利用 Redis 单线程原子自增 | 简单直观、性能高 | 强依赖 Redis 持久化与高可用，主从异步切换瞬间可能丢号导致重复 | 每日流水号、非极端金融级序列 |
| **雪花算法（Snowflake）** | **64-bit `long` 整型**本地位运算拼装 | 单机每秒 400 万+、趋势递增极利好 B+ 树、零外部网络依赖 | **依赖机器时钟，怕“时钟回拨”**；`workerId` 需防集群撞号 | ⭐⭐⭐⭐⭐ **分布式订单 ID / 消息 ID 事实标准** |

#### Snowflake 64-bit 位结构图解与时钟回拨处理

```mermaid
flowchart TD
    subgraph BITS["64-bit long 整型位布局（正整数，天然支持 B+ 树顺序追加）"]
        direction LR
        B1["1 bit\n符号位恒为 0"] --- B2["41 bit\n毫秒级时间戳差\n(约可用 69 年)"] --- B3["5 bit\n机房 datacenterId\n(0~31)"] --- B4["5 bit\n机器 workerId\n(0~31)"] --- B5["12 bit\n同毫秒序列号\n(每毫秒 4096 个)"]
    end

    CHECK{"生成时检测到\nnow < lastTimestamp?\n(NTP 校时导致时钟回拨)"} -->|"否：正常发号"| OK["同一毫秒 seq+1\n超 4095 等下一毫秒"]
    CHECK -->|"回拨 <= 10ms\n(微小抖动)"| WAIT["解法 1：短暂 sleep 等待\n时钟追平 lastTimestamp"]
    CHECK -->|"回拨 > 10ms\n(较严重回拨)"| EXT["解法 2：启用扩展位/备用 workerId\n(如美团 Leaf-Snowflake / 百度 UidGenerator)"]
    CHECK -->|"极端异常回拨"| FAIL["解法 3：快速抛异常熔断 + 告警\n自动从注册中心摘除故障节点，绝不发重号"]
```

> **如何防止容器动态扩缩容导致 `workerId` 撞车？** 严禁写死在配置文件里！生产通常在节点启动时向 **ZooKeeper / Etcd / Redis / DB** 申请一个唯一且带心跳租约的 `workerId`（范围为 `0~1023`，合用 10 bit），并在本地落盘最新时间戳防重启回拨。

---

<a id="a5-2-4"></a>
### 2.4 分库分表深水区：基因法、跨分片深分页与不停机双写扩容

> ⚠️ **先立工程铁律**：**能不分表绝不分表！** 单表在 500 万~2000 万行以内优先靠索引优化、冷热归档、读写分离解决；只有当单库写入 QPS、单表容量/B+ 树层级突破硬件瓶颈（如订单表过亿行）时，才上分库分表（如 Apache ShardingSphere）。

#### 1）高频面试必考：分库分表后，既要按 `user_id` 查，又要按 `order_id` 查怎么办？

假设订单表按 `user_id % 16` 分成 4 库 × 4 表（共 16 分片）：
- 用户看“我的订单”带了 `user_id` → 精准路由 1 张表；
- 客服/支付回调只带 `order_id` → 如果 `order_id` 是普通雪花 ID，ShardingSphere 不知道它在哪张表，只能发 **16 条全分片广播 SQL**，高并发下瞬间把数据库打崩！

**三大标准解法**：
1. **⭐ 基因法（最优雅，零额外存储，下文 [实验 3](#a5-4-1) 真机跑通）**：
   - 共 16 个分片（`2^4`），取出 `user_id` 的低 4 位二进制作为“分片基因”，**直接植入 `order_id` 的低 4 位**；
   - 之后无论对 `user_id` 取模还是对 `order_id` 取模，结果永远一模一样，**双维度 0 广播精准命中同一物理表**！
   - 局限：提前规划好基因位数（如预留 6~8 bit 支持未来 2 的幂次倍成倍扩容：16 → 32 → 64）。
2. **异构索引表 / 映射表**：单独维护一张轻量的 `order_id -> user_id` 路由表（走 Redis + KV/分表），查 `order_id` 时先反查出 `user_id` 再精准落片。
3. **写库 + 查 ES（CQRS 读写分离）**：核心交易走分库分表（只支持精准点查），所有多维度组合筛选、模糊搜索、运营后台深分页统统通过 **Canal/Outbox → Kafka → Elasticsearch**（下一课 A6 实战！）承接。

#### 2）跨分片深分页为什么会炸内存？
执行 `SELECT * FROM t_order ORDER BY create_time DESC LIMIT 100000, 10` 时，跨 16 个分片不能每片只取 10 条（否则全局排序错乱），ShardingSphere 被迫在每个分片都查 `LIMIT 0, 100010`，把 **160 万行**拉进应用 JVM 内存归并排序再扔掉前 10 万行——极易直接触发 OOM！
- **解法**：业务层禁止随意跳页，改用 **游标分页（`WHERE id < last_id ORDER BY id DESC LIMIT 10`）**；后台复杂报表分页改查 ES（`search_after`）或数仓。

#### 3）不停机双写扩容迁移四步法（比如从 4 分片扩到 8 分片）

```mermaid
flowchart LR
    S1["第1步：上线双写\n应用写老库的同时\n同步/MQ 双写新库\n(读仍全走老库)"] --> S2["第2步：迁移历史存量\n离线脚本分批扫老库\n按主键幂等补写进新库\n(只插不覆盖新数据)"]
    S2 --> S3["第3步：全量+增量对账\n抽样/校验和比对新老库\n自动修复差异直至 0 diff"]
    S3 --> S4["第4步：灰度切读 + 下老库\n读流量 1%->10%->100% 切新库\n稳定观察后停写并下线老库"]
```

---

<a id="a5-2-5"></a>
### 2.5 RPC 底层原理与协议对比（Mini-RPC / Dubbo 3 / gRPC / OpenFeign）

#### 1）剥开 RPC 的神秘面纱：本质就是“6 步远程方法透明调用”

在业务代码眼里，`inventoryService.reserveStock("SKU-1", 2)` 像调一个普通本地 Java 方法一样丝滑；底层其实悄悄走了 6 步（下文 [实验 4](#a5-4-1) 我们用 100 多行纯 JDK 代码亲手造出了可跑通的 Mini-RPC）：

```mermaid
sequenceDiagram
    autonumber
    participant Biz as 调用方业务代码
    participant Proxy as Client 动态代理 (JDK Proxy / Javassist)
    participant Wire as 序列化 + 自定义二进制协议帧 (防粘包)
    participant Net as TCP / HTTP2 长连接通道 (Netty)
    participant Server as Provider 协议解码 + 反射/Invoker 分发
    participant Impl as 真实业务实现类

    Biz->>Proxy: 调用 inventoryRpc.reserveStock("SKU-1", 2)
    Proxy->>Wire: 封装接口名/方法名/参数，序列化并加包头 [Magic|Ver|Len|Body]
    Wire->>Net: 通过复用的长连接发送二进制帧（免反复 TCP 握手）
    Net->>Server: 按 Header 里的 BodyLength 精确读满字节（彻底杜绝粘包半包）
    Server->>Impl: 查本地注册表，反射/字节码调用真实方法
    Impl-->>Server: 返回结果 RESERVED[tx=1001...]
    Server-->>Net: 响应结果编码封帧回传
    Net-->>Proxy: 客户端解帧反序列化
    Proxy-->>Biz: 像本地方法一样返回 String 结果
```

#### 2）面试必问：大厂内部微服务为什么大量用 Dubbo / gRPC，而不是一把梭全用 OpenFeign（HTTP/1.1 + JSON）？

| 对比维度 | OpenFeign（HTTP/1.1 + JSON） | gRPC（HTTP/2 + Protobuf） | Dubbo 3（Triple 协议 / 传统 Dubbo 私有协议） |
|---|---|---|---|
| **传输协议与复用** | HTTP/1.1 文本协议，存在**队头阻塞**，高并发下需维护大量连接池 | **HTTP/2 二进制帧 + 单连接多路复用**（一条 TCP 上并发交错跑成百上千请求）+ 头部压缩（HPACK） | Dubbo 2 用私有二进制 TCP 长连接；**Dubbo 3 主推 Triple（基于 HTTP/2，兼容 gRPC 且穿透网关友好）** |
| **序列化效率** | JSON 纯文本，字段名重复传输，体积大、CPU 解析慢 | **Protobuf 二进制**（按字段编号编码 + Varint 变长压缩），体积常只有 JSON 的 **1/3 ~ 1/5**，序列化快 5~10 倍 | 支持 Hessian2 / Fastjson2 / Kryo / Protobuf 按需切换 |
| **跨语言能力** | ⭐⭐⭐⭐⭐ 任意语言、浏览器直接通吃 | ⭐⭐⭐⭐⭐ `.proto` IDL 生成多语言代码，云原生/AI/Go/Python/Java 互联首选 | Dubbo 2 偏 Java 生态；Dubbo 3（Triple）已全面拥抱跨语言与 Service Mesh |
| **服务治理能力** | 需额外组合 Spring Cloud LoadBalancer + Sentinel + Nacos | 偏轻量通信底座，复杂路由/熔断常需配合 Envoy/Istio 网格 | ⭐⭐⭐⭐⭐ 开箱自带**细粒度方法级负载均衡、超时重试、路由规则、优雅上下线、集群容错（Failover/Failfast/Failsafe）** |
| **工程选型结论** | **对外开放 API / 前后端交互 / 低频内部调用**（调试直观、生态成本最低） | **跨语言核心微服务（如 Java 后端 ↔ Python AI 推理引擎）**、流式通信 | **中大型纯 Java / 混合微服务集群内部高频 RPC**（极致性能 + 强治理） |

---

<a id="a5-3"></a>
## 三、最小代码示例与源码拆解

以下节选本课独立实验台里最具代表性的两段核心骨架（**自定义防粘包二进制协议帧** 与 **基因法分片路由**）：

```java
// 1. Mini-RPC 自定义二进制帧协议（与 Dubbo / Netty LengthFieldBasedFrameDecoder 同原理）
//    帧结构：[Magic 4B (0xCAFEBABE)] [Version 1B] [BodyLen 4B] [Payload N Bytes]
static void writeFrame(DataOutputStream out, String payload) throws IOException {
    byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
    out.writeInt(0xCAFEBABE); // ① 魔数校验：非法探测包一眼拒掉
    out.writeByte(1);         // ② 协议版本号：支持未来平滑升级
    out.writeInt(bytes.length); // ③ 显式写入消息体精确字节长度
    out.write(bytes);
    out.flush();
}

static String readFrame(DataInputStream in) throws IOException {
    if (in.readInt() != 0xCAFEBABE) throw new IOException("非法协议魔数");
    in.readByte();            // 校验版本
    int bodyLen = in.readInt();
    byte[] body = new byte[bodyLen];
    in.readFully(body);       // ④ 严格读满 bodyLen 字节，彻底杜绝 TCP 粘包/拆包
    return new String(body, StandardCharsets.UTF_8);
}

// 2. 分库分表基因法：将 userId 低 4 位基因植入 orderId（4 库 × 4 表 = 16 分片）
long geneMask = 16 - 1;       // 0b1111 = 15
long rawSeq = baseIdGen.nextId() >>> 4; // 腾出低 4 位
long geneOrderId = (rawSeq << 4) | (userId & geneMask);
// 无论按 userId 还是按 geneOrderId 取模，永远落入同一物理分片，0 广播查询！
```
> 完整源码：[HighConcurrencyRpcLab.java](../../example-java/HighConcurrencyRpcLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/HighConcurrencyRpcLab.java)

---

<a id="a5-4"></a>
## 四、双轨真机实测与完整四件套动手演练

<a id="a5-4-1"></a>
### 4.1 演练一：`HighConcurrencyRpcLab` 四大高并发与 RPC 底层实验（完整四件套）

#### 1）可复制执行的分步命令（Windows PowerShell 5.1）
```powershell
# ① 进入裸跑实验场并编译
cd d:\project\lcc-github\ai-agent-explorer\example-java
javac -encoding utf-8 HighConcurrencyRpcLab.java

# ② 一次性跑完全部 4 组实验（原生 GBK PowerShell 直接裸跑，无需加 -Dstdout.encoding）
java HighConcurrencyRpcLab all

# ③ 也可按需单独复现其中任意 1 组：
java HighConcurrencyRpcLab seckill     # 实验 1：秒杀超卖 vs Lua 原子预扣
java HighConcurrencyRpcLab snowflake   # 实验 2：20 万雪花 ID 并发压测 + 时钟回拨
java HighConcurrencyRpcLab sharding    # 实验 3：分库分表基因法双维精准路由
java HighConcurrencyRpcLab mini-rpc    # 实验 4：手写 Mini-RPC 动态代理 + TCP 长连接
```

#### 2）本机实测真实输出
```text
=================================================================
[HighConcurrencyRpcLab] Mode = all | Java = 21.0.12
=================================================================
[实验 1：秒杀扣库存] 初始库存 = 10，50 个并发请求（含重复用户刷单）同时抢购
  [错误写法 · 先查后扣] 抢购成功人数 = 50，最终剩余库存 = -36  <-- ❌ 严重超卖！
  [正确写法 · Lua 原子脚本] 成功抢到 = 10，重复下单拦截 = 10，售罄拦截 = 30，剩余库存 = 0  <-- ✅ 零超卖且一人一单！

[实验 2：雪花算法 Snowflake] 8 线程并发生成 200,000 个分布式 ID + 演示时钟回拨处理
  并发生成总数 = 200000，去重后数量 = 200000（冲突数 = 0），总耗时 = 81 ms
  样本 ID 拆解：id=395208867115858437 (64-bit) => tsOffset=94225136546ms | dc=3 | worker=7 | seq=2565
  [微小回拨 3ms] 自动等待追平成功，继续产出单调递增 ID = 395208867141021696
  [大幅回拨 500ms] 触发熔断保护 -> 检测到严重时钟回拨 500ms，拒绝发号（生产建议切备用 workerId 或上报监控摘流）

[实验 3：分库分表基因法] 规划 4 库 × 每库 4 表 = 共 16 个分片（4 bit 基因位）
  userId=10001   -> geneOrderId=395208867149123585 | 按userId路由=分片01 | 按orderId路由=分片01 -> ds_0.t_order_1 (一致=✅ 0广播)
  userId=20086   -> geneOrderId=395208867153317894 | 按userId路由=分片06 | 按orderId路由=分片06 -> ds_1.t_order_2 (一致=✅ 0广播)
  userId=952703  -> geneOrderId=395208867157512207 | 按userId路由=分片15 | 按orderId路由=分片15 -> ds_3.t_order_3 (一致=✅ 0广播)
  userId=888888  -> geneOrderId=395208867157512200 | 按userId路由=分片08 | 按orderId路由=分片08 -> ds_2.t_order_0 (一致=✅ 0广播)

[实验 4：手写 Mini-RPC 底层] JDK 动态代理 + 自定义二进制帧协议 + 本地 TCP 长连接复用
  [RPC Client 透明代理] 127.0.0.1:64568 | 帧长度=78B | 往返耗时=13267μs | 返回=RESERVED[tx=1001, sku=SKU-GPU-4090, qty=2, status=OK]
  [RPC Client 透明代理] 127.0.0.1:64568 | 帧长度=82B | 往返耗时=482μs | 返回=RESERVED[tx=1002, sku=SKU-AI-AGENT-PRO, qty=1, status=OK]
  [RPC Client 透明代理] 127.0.0.1:64568 | 帧长度=80B | 往返耗时=367μs | 返回=RESERVED[tx=1003, sku=SKU-REDIS-BOOK, qty=5, status=OK]
  单条 TCP 长连接连续完成 3 次远程方法调用，业务代码零网络侵入！
```

**📖 这份输出怎么读（逐字段白话翻译）**：

| 输出片段 | 白话含义 | 背后揭示的工程真相 |
|---|---|---|
| `抢购成功人数 = 50，最终剩余库存 = -36` | 10 件库存竟然卖出去 50 份，且库存不仅跌到负数，还因非原子 `stock--` 丢失了 4 次扣减（`10 - 50` 本该是 `-40`，结果是 `-36`） | 一次暴露**超卖 + 写覆盖丢失更新**两大典型并发事故，印证“先读后写”绝不能用于扣库存 |
| `成功抢到 = 10，重复下单拦截 = 10，售罄拦截 = 30` | 25 个用户每人点 2 次共 50 请求，10 人成功、重复点击与抢完后的请求 100% 精准拦截 | 对应 Redis 单线程执行 Lua 脚本时的原子隔离效果 |
| `200000（冲突数 = 0），总耗时 = 81 ms` | 8 线程并发折算单机发号吞吐约 **247 万 ID/秒**；`tsOffset` 是距 `2024-01-01` 的毫秒差，`dc=3 / worker=7` 是机房与机器号，`seq=2565` 是该毫秒内第 2565 个序号 | 验证了 Snowflake 无需中心数据库也能百万级无冲突发号 |
| `按userId路由=分片06 \| 按orderId路由=分片06 -> ds_1.t_order_2` | 分片编号 `6` 拆成 `6 / 4 = 1` 号库、`6 % 4 = 2` 号表；两种查询条件算出完全一致的物理表 | 彻底省去 16 分片广播查询，这就是**基因法**的威力 |
| `帧长度=80B \| 往返耗时=367μs` | 首次调用 `13267μs` 含 JVM 类加载与反射预热；复用同一条 TCP 长连接后，第 2、3 次仅需 **0.36ms** 且总报文仅 80 字节（9B 帧头 + 71B 载荷） | 直观感受为什么高频内部微服务优先用 **RPC 长连接 + 紧凑二进制协议**而非每次带几百字节 Header 的 HTTP/1.1 |

#### 3）异常与边界分支提示
- 若你的终端不是默认 GBK（例如在 IDE 的 UTF-8 终端运行）且看到中文乱码，改为执行 `java "-Dstdout.encoding=UTF-8" HighConcurrencyRpcLab all`（详见 [A2 避坑记录](./A2·JVM深度调优与Arthas线上故障实战.md#a2-5)）；
- `mini-rpc` 实验使用 `new ServerSocket(0)` 由系统自动分配空闲端口，不会与 8080/6379 等端口冲突，但如被本机防火墙拦截，请允许 `127.0.0.1` 回环通信。

#### 4）⚠️ 演练后环境恢复与清理提醒
- 本实验为纯内存与本地回环演示，进程退出即自动释放所有线程与临时端口；生成的 `.class` 文件已在 `.gitignore` 中自动忽略，无需额外清理。

---

<a id="a5-4-2"></a>
### 4.2 演练二：真实 Docker `research-redis` 执行 Lua 原子秒杀与 `EVALSHA`（完整四件套）

#### 1）可复制执行的分步命令（需本地 Docker `research-redis` 运行中）
```powershell
# ① 定义生产级秒杀 Lua 脚本（一人一单 + 扣库存一步原子完成）
# 返回值约定：1 = 抢购成功，-1 = 重复下单，0 = 已售罄
$lua = @'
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
'@

# ② 预热测试库存 = 2（清理旧测试 Key）
docker exec research-redis redis-cli DEL a5:seckill:stock:sku1 a5:seckill:bought:sku1
docker exec research-redis redis-cli SET a5:seckill:stock:sku1 2

# ③ 生产最佳实践：先 SCRIPT LOAD 缓存脚本并拿到 SHA1，后续只传 40 字节 SHA1（省带宽！）
$sha = (docker exec research-redis redis-cli SCRIPT LOAD $lua).Trim()
Write-Host "LUA_SHA1 = $sha"

# ④ 连续发起 4 次真实秒杀请求（2 个 KEYS + 1 个 ARGV）
docker exec research-redis redis-cli EVALSHA $sha 2 a5:seckill:stock:sku1 a5:seckill:bought:sku1 user-A
docker exec research-redis redis-cli EVALSHA $sha 2 a5:seckill:stock:sku1 a5:seckill:bought:sku1 user-A
docker exec research-redis redis-cli EVALSHA $sha 2 a5:seckill:stock:sku1 a5:seckill:bought:sku1 user-B
docker exec research-redis redis-cli EVALSHA $sha 2 a5:seckill:stock:sku1 a5:seckill:bought:sku1 user-C

# ⑤ 核验最终库存与已购用户集合
docker exec research-redis redis-cli GET a5:seckill:stock:sku1
docker exec research-redis redis-cli SMEMBERS a5:seckill:bought:sku1
```

#### 2）本机实测输出与逐阶段预期现象对照
```text
LUA_SHA1 = d25e7eaf870e84649c70f0eb2ff1b1a4af4d1d74
user-A 第1次抢购 -> 1    （✅ 抢购成功，库存 2 -> 1，user-A 加入已购 Set）
user-A 重复狂点  -> -1   （✅ 命中 SISMEMBER，拦截一人多单，库存仍为 1）
user-B 第1次抢购 -> 1    （✅ 抢购成功，库存 1 -> 0，user-B 加入已购 Set）
user-C 售罄抢购  -> 0    （✅ stock <= 0，拦截售罄，绝不扣成负数）
剩余库存=0 | 已购名单=user-A,user-B
```

**📖 这份输出怎么读（参数位拆解）**：
- `EVALSHA $sha 2 a5:seckill:stock:sku1 a5:seckill:bought:sku1 user-A` 中的数字 **`2`** 表示后面紧跟的 **2 个参数属于 `KEYS[]`**（`KEYS[1]` = 库存 Key，`KEYS[2]` = 已购集合 Key），第 3 个参数 `user-A` 自动落入 **`ARGV[1]`**；
- 为什么要显式区分 `KEYS` 和 `ARGV`？因为在 **Redis Cluster 集群模式**下，代理/节点必须根据 `KEYS` 计算 Hash Slot；如果两个 Key 不在同一个槽位，会报 `CROSSSLOT` 错误——生产中要给同一商品的库存 Key 和已购 Key 加上相同 **Hash Tag**（如 `a5:seckill:stock:{sku1}` 与 `a5:seckill:bought:{sku1}`），强制落到同一个 Redis 分片！

#### 3）异常与边界分支提示
- 若容器重启或执行过 `SCRIPT FLUSH`，直接调 `EVALSHA` 会报 `NOSCRIPT No matching script`——Spring `RedisTemplate.execute(DefaultRedisScript, ...)` 底层会自动捕获 `NOSCRIPT` 并降级用 `EVAL` 重新上传注册；
- ⚠️ Lua 脚本在 Redis 主线程里独占执行，严禁在 Lua 里写死循环或长耗时扫描（否则直接卡死整个 Redis 实例）。

#### 4）⚠️ 演练后环境恢复与清理提醒
演练结束后务必执行下面命令删除临时测试 Key，保持本地 `research-redis` 干净：
```powershell
docker exec research-redis redis-cli DEL a5:seckill:stock:sku1 a5:seckill:bought:sku1
```

---

<a id="a5-4-3"></a>
### 4.3 演练三：真实 Docker `research-redis` 验证 Pub/Sub 多级缓存广播失效（完整四件套）

#### 1）可复制执行的分步命令（开 2 个 PowerShell 窗口模拟“双节点微服务集群”）
- **窗口 A（模拟微服务节点 B：订阅缓存失效频道，收到即淘汰本机 Caffeine）**：
  ```powershell
  docker exec -it research-redis redis-cli SUBSCRIBE a5:cache:evict
  ```
- **窗口 B（模拟微服务节点 A：修改商品后广播失效消息）**：
  ```powershell
  docker exec research-redis redis-cli PUBLISH a5:cache:evict "product:sku1"
  ```

#### 2）预期现象对照
- 窗口 A 启动后先打印 `subscribe` / `a5:cache:evict` / `1` 进入阻塞监听状态；
- 窗口 B 执行 `PUBLISH` 后，立即返回整数 **`1`**（表示当前有 1 个在线订阅节点收到了广播）；
- 窗口 A 毫秒级实时弹出 3 行消息：`message` → `a5:cache:evict` → `product:sku1`（真实代码里监听器回调 `caffeineCache.invalidate("product:sku1")`）。

#### 3）异常与边界分支提示
- 若窗口 B 返回 `0`，说明当前没有任何在线节点订阅该频道；
- ⚠️ Redis Pub/Sub 是“发后即忘（Fire-and-Forget）”的**非持久化广播**——如果某节点恰好短时网络闪断会漏掉一次广播，因此 **L1 Caffeine 缓存必须同时设置较短 TTL（如 30s~60s）作为最终一致性兜底**；若要求严格必达，可改用 Redis Streams 或 Kafka 广播消费（每节点独立 Consumer Group）。

#### 4）⚠️ 演练后环境恢复与清理提醒
- 演练结束后在**窗口 A 按 `Ctrl+C`** 退出 `SUBSCRIBE` 阻塞连接即可（Pub/Sub 频道不占用持久化存储空间，无残留 Key）。

---

<a id="a5-5"></a>
## 五、高并发架构 ⚠️ 生产避坑红线

1. **⚠️ Redis Cluster 下 Lua 多 Key 必加 Hash Tag**：
   - `KEYS[1]` 和 `KEYS[2]` 必须带相同的 `{skuId}` 括号标签（如 `seckill:stock:{sku1}`、`seckill:bought:{sku1}`），否则集群模式直接抛 `CROSSSLOT Keys in request don't hash to the same slot`。
2. **⚠️ 缓存三大经典事故（穿透 / 击穿 / 雪崩）切勿混淆**：
   - **穿透**（查根本不存在的 ID，每次直穿 DB）→ 缓存空对象短 TTL + 布隆过滤器（BloomFilter）；
   - **击穿**（单个超高热点 Key 突然过期，瞬时海量请求砸向 DB）→ 逻辑过期异步续期 或 互斥锁（Redisson）单线程回源重建；
   - **雪崩**（大量 Key 同一秒集中过期，或 Redis 整机宕机）→ TTL 加随机抖动（如本项目 L5 的 `600s + 0~120s`）+ 多级缓存（Caffeine 兜底）+ 熔断降级。
3. **⚠️ 分库分表切忌过早引入与乱选分片键**：
   - 分片键一旦定下极难更改，必须选**最高频查询条件 + 分布均匀防倾斜**的字段（如 C 端订单选 `user_id`，绝不选 `status` 这种只有 4~5 个枚举值的低基数字段！）。
4. **⚠️ RPC 调用必须显式配置超时、重试幂等与熔断隔离**：
   - Dubbo 默认对失败调用开启 `retries=2`（共调 3 次），**非幂等写接口（如创建订单、扣款）必须显式设 `retries=0`**，否则超时重试会直接造成重复扣款！

---

<a id="a5-6"></a>
## 六、面试白板必答验收清单

> 对应 [00 · 高级后端进阶总纲与路线图](./00·进阶总纲与路线图.md#adv-a5) 的 A5 验收标准，以下 4 题需能脱离笔记清晰口述并画出关键链路：

1. **请你设计一个 QPS 10 万的秒杀系统（或热门抢购系统），从前端到数据库完整画出来。**
   - 答法骨架（7 层漏斗）：CDN 动静分离 + 前端防抖/隐藏下单路径 → 网关限流（Sentinel 令牌桶）+ Caffeine/Redis 多级缓存扛商品详情读 → **Redis Lua 原子预扣库存 + 一人一单防超卖**（集群注意 `{skuId}` Hash Tag）→ 抢中流量进 **Kafka 异步削峰** → 订单服务匀速消费落库（幂等建单）→ 延迟队列 15 分钟超时未支付自动关单并回补库存。
2. **分库分表后，既要按 `user_id` 查，又要按 `order_id` 查，怎么避免全分片广播扫库？跨分片深分页怎么办？**
   - 双维查询：**首选基因法**（取 `user_id` 低 N 位基因植入 `order_id` 低 N 位，两键取模结果永远一致、0 广播）；其次可用 `order_id -> user_id` 异构索引表，或交易写分库 + 查询走 Canal → Kafka → ES（CQRS）。
   - 深分页：禁用跨分片大偏移 `LIMIT 100000, 10`（会拉 160 万行到应用内存归并导致 OOM），前端改**游标分页（`id < lastId`）**，运营后台复杂检索统一查 ES `search_after`。
3. **Snowflake 雪花算法 64 位怎么划分的？遇到时钟回拨怎么办？**
   - 64 位：`1 bit 符号位(0) + 41 bit 毫秒时间戳差(可用69年) + 5 bit 机房 + 5 bit 机器 + 12 bit 毫秒内序列(4096/ms)`。
   - 时钟回拨 3 级策略：① 微小回拨（≤ 10ms）短暂 `sleep` 等时钟追平；② 中等回拨切换备用 `workerId` / 扩展位；③ 严重异常回拨直接抛异常熔断告警并摘流，绝不发出重复 ID。
4. **大厂内部微服务为什么大量用 Dubbo / gRPC 而不是纯 HTTP/1.1 + OpenFeign？RPC 底层做了哪几件事？**
   - 底层 6 步：动态代理透明化 → 高效二进制序列化（Protobuf/Hessian2）→ 自定义帧协议 `[Magic|Ver|Len|Body]` 防粘包拆包 → TCP/HTTP2 长连接多路复用 → 服务端解帧分发反射调用 → 注册中心 + 负载均衡 + 集群容错治理。
   - 对比优势：省去了 HTTP/1.1 文本 Header 膨胀与队头阻塞，体积缩至 1/3~1/5、延迟降一个数量级，且具备方法级服务治理与跨语言 IDL 能力（Dubbo 3 Triple / gRPC）。

---

<a id="a5-7"></a>
## 七、涉及文件索引

- **站内关联文档（直接点击）**：
  - [00 · 高级后端进阶总纲与路线图](./00·进阶总纲与路线图.md)
  - [04 · Redis 命令与排障速查（已补充 Lua 与 Pub/Sub 章节）](../开发速查手册/04·Redis命令与排障.md)
  - [14 · Lua 语法与 Redis 脚本速查（JS/TS 差异 + 4 套生产模板 + Spring 集成）](../开发速查手册/14·Lua语法与Redis脚本速查.md)
  - [A4 · 分布式事务与最终一致性实战](./A4·分布式事务与最终一致性实战.md)
  - [L5 · 缓存](../实战需求/L5·缓存.md)
  - [L6 · 事件驱动与 MQ](../实战需求/L6·事件驱动与MQ.md)
- **项目源码与实验台（本地 · 网页版双入口）**：
  - A5 高并发与 RPC 独立实验台：[HighConcurrencyRpcLab.java](../../example-java/HighConcurrencyRpcLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/HighConcurrencyRpcLab.java)
  - 裸跑实验场总说明：[example-java/README.md](../../example-java/README.md) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/README.md)
  - 本项目已引入的 Caffeine / Redisson / Redis 依赖：[backend/pom.xml](../../backend/pom.xml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/pom.xml)

---

<a id="a5-8"></a>
## 八、常见疑问与问答记录（Q&A）

> 后续学习与面试演练中，针对秒杀库存回补、Canal 部署细节、分库分表扩容踩坑或 Dubbo/gRPC 源码追问，均按 `Q1 / Q2` 增量沉淀于此。
