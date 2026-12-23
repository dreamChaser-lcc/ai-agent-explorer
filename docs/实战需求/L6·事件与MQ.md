# L6 · 事件与 MQ（标签变更事件 → Kafka / 事务后发送 / 幂等消费 / DLT 死信队列）

> **本级目标**：把标签域的写操作（创建 / 更新 / 删除）升级为**事件驱动架构**——事务提交后发布 `TagChangedEvent` 到 Kafka（`lite` 零依赖环境自动降级为本地事件总线），并在消费端实现**防重幂等消费**与 **DLT 死信队列兜底**。
> **前置**：L5 缓存｜**下一级**：L7 可观测
> **覆盖知识线**：MQ（M4/M5/M6）· 业务场景⑥（异步升级 Kafka）· 观察者/事件模式
> **评审**：**本级强制复核**——重点核验“事务回滚不发消息 / 重复投递只消费 1 次 / 毒消息进 DLT 不卡死分区”

---

## 目录

- [一、现状与目标](#l6-1)
- [二、任务清单（4 项）](#l6-2)
  - [2.1 标签变更事件 + 事务提交后发布（`AFTER_COMMIT`）](#l6-2-1)
  - [2.2 Kafka 生产者（按 `tagId` 分区有序）与 `lite` 降级](#l6-2-2)
  - [2.3 消费者幂等去重表（`tag_event_consumed`）](#l6-2-3)
  - [2.4 毒消息处理与 DLT 死信队列（`l1-tag-events.DLT`）](#l6-2-4)
- [三、验收标准（A1–A5）](#l6-3)
- [四、关联课程](#l6-4)
- [五、核心设计思想与避坑指南](#l6-5)
  - [5.1 为什么必须用 `@TransactionalEventListener(AFTER_COMMIT)`？](#l6-5-1)
  - [5.2 如何保证同一标签的变更事件严格有序？](#l6-5-2)
  - [5.3 Kafka 的 At-Least-Once 与消费端幂等](#l6-5-3)
  - [5.4 毒消息为什么会瘫痪分区？DLT 如何止血？](#l6-5-4)
- [六、注解登记（L6 新增）](#l6-6)
- [七、动手自测指南（怎么测 & 怎么看到效果）](#l6-8)
- [八、L6 涉及文件索引](#l6-7)

---

<a id="l6-1"></a>
## 一、现状与目标

```text
L5 现状（同步紧耦合）：
  ① TagService 的创建/更新/删除完成后，若未来要同步 ES 索引、推送审计、通知下游，全堆在主事务里会拖慢接口响应；
  ② 若直接在 @Transactional 方法里发 Kafka，一旦后面抛异常事务回滚，消息却已发出（数据不一致）。

L6 目标：
  ① 解耦：TagService 发布 TagChangedEvent（Spring 事件），由 AFTER_COMMIT 监听器在事务提交后再发 MQ；
  ② 有序：发 Kafka 时以 tagId 作为消息 Key，同标签的 CREATED → UPDATED → DELETED 进同一分区；
  ③ 幂等：消费端建 tag_event_consumed 表（event_id 主键），重复投递自动跳过；
  ④ 兜底：复用项目 KafkaErrorHandlingConfig（重试 3 次后进 l1-tag-events.DLT），并监听 DLT 落盘告警。
```

---

<a id="l6-2"></a>
## 二、任务清单（4 项）

<a id="l6-2-1"></a>
### 2.1 标签变更事件 + 事务提交后发布（`AFTER_COMMIT`）

- 定义不可变事件对象 `TagChangedEvent`（`eventId` / `eventType` / `tagId` / `tagName` / `version` / `occurredAt`）。
- `TagService` 的 `createTag`、`updateTag`、`deleteTag` 在写库完成后调用 `applicationEventPublisher.publishEvent(...)`。
- `TagEventOutboxBridge` 使用 `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` 监听该事件，确保**只有数据库事务真正提交后**才调用 `TagEventPublisher.publish(event)`。

<a id="l6-2-2"></a>
### 2.2 Kafka 生产者（按 `tagId` 分区有序）与 `lite` 降级

- 策略接口 `TagEventPublisher` + 配置类 `TagMessagingConfiguration`：
  - `app.kafka.enabled=true` → 装配 `KafkaTagEventPublisher`，向 Topic `l1-tag-events` 发送 JSON，**消息 Key 固定为 `event.tagId()`**；
  - `lite` / 无 Kafka 环境（`@ConditionalOnMissingBean` 兜底）→ 装配 `LocalTagEventPublisher`，直接投递到本地 `TagEventConsumer`，零外部依赖即可跑通全链路。

<a id="l6-2-3"></a>
### 2.3 消费者幂等去重表（`tag_event_consumed`）

- 双通道同步建表：`schema-dev.sql` + `V7__l6_tag_event_consumed.sql`。
- 主键为 `event_id`：消费端先插入 `(event_id, event_type, tag_id, consumed_at, status='PROCESSED')`，若触发 `DuplicateKeyException` 说明该消息已消费过，直接打印日志跳过，绝不重复执行下游副作用。

<a id="l6-2-4"></a>
### 2.4 毒消息处理与 DLT 死信队列（`l1-tag-events.DLT`）

- 复用全局 `KafkaErrorHandlingConfig`：消费异常默认间隔 1 秒重试 3 次，仍失败（或抛出 `IllegalArgumentException` 不可重试异常）自动路由到 `l1-tag-events.DLT`。
- `TagEventConsumer` 增加 `@KafkaListener(topics = "l1-tag-events.DLT")` 死信监听器 `handleDlt(...)`，记录告警日志并落盘 `status = 'DLT'` + `error_message` 供人工排查。

---

<a id="l6-3"></a>
## 三、验收标准（A1–A5）

```text
□ A1 事务提交后发事件：createTag / updateTag / deleteTag 成功后，事件被消费并落盘 tag_event_consumed
□ A2 事务回滚不发事件：createTag 抛重名异常回滚 → 不触发事件发布，消费表无新增记录
□ A3 消费端幂等：同一 eventId 重复投递 3 次 → 下游业务只执行 1 次，数据库仅 1 条记录
□ A4 毒消息进 DLT：非法消息触发 IllegalArgumentException → 路由到 DLT 落盘 status='DLT' + error_message
□ A5 分区有序性：KafkaTagEventPublisher 以 tagId 作为消息 Key 投递到 l1-tag-events，全部测试全绿
```

---

<a id="l6-4"></a>
## 四、关联课程

| 卡点 | 回查 |
|---|---|
| Kafka 生产级（分区有序/ACK/幂等） | [M4·Kafka生产级](../MQ消息队列实战/M4·Kafka生产级.md) |
| Spring Kafka 集成与 `@KafkaListener` | [M5·Spring集成实战](../MQ消息队列实战/M5·Spring集成实战.md) / [Kafka监听工厂与错误处理详解](../MQ消息队列实战/Kafka监听工厂与错误处理详解.md) |
| 消息可靠性（不丢/不重/有序/积压） | [M6·消息可靠性四大问题](../MQ消息队列实战/M6·消息可靠性四大问题.md) |
| 异步升级 Kafka 实战 | [场景⑥·异步升级Kafka](../业务场景实战/⑥异步升级Kafka.md) |
| 事务边界与提交时机 | [SP4·事务传播与失效场景](../Spring基础实战/SP4·事务传播与失效场景.md) / [L2·分层重构与事务边界](./L2·分层重构与事务边界.md) |

---

<a id="l6-5"></a>
## 五、核心设计思想与避坑指南

<a id="l6-5-1"></a>
### 5.1 为什么必须用 `@TransactionalEventListener(AFTER_COMMIT)`？

如果在 `@Transactional` 方法里直接调 `kafkaTemplate.send(...)`：
1. 写库成功 → 发 Kafka 成功 → 后面代码抛异常 → **数据库回滚了，但 Kafka 消息收不回来**，下游收到一条“幽灵消息”；
2. 即使没抛异常，消费者速度很快，可能在事务还没 `COMMIT` 时就去查数据库，**查不到刚插入的新记录**。

用 `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` 后，Spring 会在事务真正提交成功后再回调监听器发消息，彻底避免这两类问题。（生产超高可靠场景还可升级为 **Transactional Outbox 本地消息表 + 定时扫表/Debezium CDC**，防止“DB 提交成功但发 MQ 前进程崩溃”的极端丢消息。）

<a id="l6-5-2"></a>
### 5.2 如何保证同一标签的变更事件严格有序？

Kafka 只保证**单个 Partition（分区）内有序**，不保证跨分区有序。
发消息时把 `event.tagId()` 设为 Kafka 消息的 `key`：Kafka 默认按 `murmur2(key) % partitions` 路由，因此**同一个标签的 `CREATED` → `UPDATED` → `DELETED` 必然落在同一个分区**，消费端按顺序拉取，绝不会出现“先消费到删除、再消费到创建”的乱序问题。

<a id="l6-5-3"></a>
### 5.3 Kafka 的 At-Least-Once 与消费端幂等

Kafka 消费端提交 Offset 和业务处理不是同一个事务，遇到 Rebalance 或进程重启时，**同一条消息一定会被重复投递**。
因此消费者必须具备幂等性：每条消息携带全局唯一的 `eventId`，消费端在 `tag_event_consumed` 表以 `event_id` 为主键插入去重；如果主键冲突，直接跳过返回。

<a id="l6-5-4"></a>
### 5.4 毒消息为什么会瘫痪分区？DLT 如何止血？

如果一条格式非法或业务必报错的“毒消息（Poison Pill）”没有错误处理，消费者每次拉取都会抛异常 → 反复重投 → 卡在当前 Offset，导致该分区后面所有正常消息全部积压。
接入 `DefaultErrorHandler` + `DeadLetterPublishingRecoverer` 后：可恢复异常（网络抖动）有限重试 3 次，不可恢复异常（`IllegalArgumentException`）直接转入 `l1-tag-events.DLT` 死信队列，主分区 Offset 立刻推进，保证正常业务不受影响。

### NewTopic 从声明到创建（2026-12-11 学员问：这两个 Bean 在哪里使用）

```java
@Bean public NewTopic tagEventsTopic()    { ... }   // 声明 l1-tag-events（3 分区）
@Bean public NewTopic tagEventsDltTopic() { ... }   // 声明 l1-tag-events.DLT（3 分区）
```

```text
NewTopic = topic 的"声明书"，业务代码【不直接调用】——交给框架
```

**创建链路**：

```text
@Bean NewTopic（容器里所有声明）
  → KafkaAdmin（KafkaAutoConfiguration 自动创建；收集全部 NewTopic Bean）
  → 应用启动时 KafkaAdmin.initialize()
  → AdminClient.createTopics(...)（已存在则跳过）
  → broker 上出现 l1-tag-events / l1-tag-events.DLT
```

**常量（TOPIC / DLT_TOPIC）的使用方**（Bean 与常量是两回事）：

| 引用方 | 用法 |
|---|---|
| `KafkaTagEventPublisher` | `kafkaTemplate.send(TOPIC, partitionKey, payload)` |
| `TagEventConsumer` | `@KafkaListener(topics = TagEventPublisher.TOPIC, groupId = "l1-tag-consumer-group")` |
| `TagEventConsumer`（DLT） | `@KafkaListener(topics = TagEventPublisher.DLT_TOPIC, groupId = "l1-tag-dlt-group")` |

**lite（无 Kafka）**：

```text
类上无 @ConditionalOnProperty → NewTopic Bean 仍创建（无害）
但没有 KafkaAdmin → 没人消费它们 → 不创建 topic，也不影响启动
```

**验证（docker）**：

```powershell
docker exec research-kafka kafka-topics.sh --bootstrap-server localhost:9092 --list
# 应看到 l1-tag-events / l1-tag-events.DLT
docker exec research-kafka kafka-topics.sh --bootstrap-server localhost:9092 --describe --topic l1-tag-events
```

**前端类比**：类似 docker-compose 声明 service——你声明"要 3 分区 topic"，KafkaAdmin 负责创建。

### 澄清 + 声明 topic 的几种方式（2026-12-11 学员追问）

**先澄清一句**：

```text
NewTopic ≠ "可发送 topic 白名单"，而是"预建 topic + 定参数"（分区/副本）
具体发哪个由 send(topic, ...) 的字符串决定（调用时）
→ 建的时候声明，用的时候指定
```

**声明 topic 的方式**：

| 方式 | 写法 | 谁创建 | 评价 |
|---|---|---|---|
| **① `@Bean NewTopic`**（本项目） | `TopicBuilder.name("x").partitions(3).build()` | KafkaAdmin 启动时创建 | ✅ **Spring 官方推荐**：类型安全/可条件装配 |
| ② `KafkaAdmin.setNewTopics(...)` | Java 给 KafkaAdmin 塞 `List<NewTopic>` | KafkaAdmin | 可行但啰嗦，少用 |
| ③ **yml 配置** | ❌ **Spring Boot 不支持 topic 列表** | — | `spring.kafka.admin` 只有行为开关（`auto-create`/`fail-fast`），没有 topic 列表 |
| ④ broker `auto.create.topics.enable=true` | broker 配置 | 首次 send 时自动建 | ❌ 默认 1 分区（丢保序/并发），不可控 |
| ⑤ 运维脚本 `kafka-topics.sh` | 命令行 | 运维/平台 | ✅ **生产大厂常见**（topic 平台预建，应用只读写） |

**yml 能配什么（别混淆）**：

```yaml
spring:
  kafka:
    admin:
      auto-create: true      # KafkaAdmin 是否自动初始化
      fail-fast: false       # 初始化失败是否抛异常
```

```text
这些是 KafkaAdmin 的行为开关，不是"声明 topic 列表"——Spring Boot 无 topic 列表配置项
→ 想声明 topic：@Bean NewTopic / KafkaAdmin.setNewTopics / 运维脚本（三选一）
```

**企业实践**：

```text
开发/单体：@Bean NewTopic（Spring 官方推荐，本项目）
生产大厂：平台/运维用 kafka-topics.sh 预建（统一命名/权限/配额），应用内保留 @Bean 作为自检
小团队：@Bean NewTopic 一键建（省运维）
```

**生产"预建 topic"实操（2026-12-11 学员问）**：

```text
运营/平台在【应用部署之前】用 kafka-topics.sh 把 topic 建好
应用启动时：@Bean NewTopic 发现已存在 → 跳过；@KafkaListener 直接消费
```

```bash
# ① 创建主主题（3 分区、2 副本、保留 7 天）
kafka-topics.sh --bootstrap-server broker:9092 \
  --create --topic l1-tag-events \
  --partitions 3 --replication-factor 2 \
  --config retention.ms=604800000 \
  --config cleanup.policy=delete

# ② 创建 DLT（分区数与主主题一致）
kafka-topics.sh --bootstrap-server broker:9092 \
  --create --topic l1-tag-events.DLT \
  --partitions 3 --replication-factor 2

# ③ 查看列表 / 详情
kafka-topics.sh --bootstrap-server broker:9092 --list
kafka-topics.sh --bootstrap-server broker:9092 --describe --topic l1-tag-events

# ④ 扩分区（只能加，不能减）
kafka-topics.sh --bootstrap-server broker:9092 --alter --topic l1-tag-events --partitions 6

# ⑤ 删除（broker 需开 delete.topic.enable=true）
kafka-topics.sh --bootstrap-server broker:9092 --delete --topic l1-tag-events
```

**平台化流程**：

```text
① 应用侧声明 topic 清单（@Bean NewTopic 或 topics.yaml）
② 平台 CI/CD 读取清单 → 渲染成 kafka-topics.sh 命令（或 Terraform / K8s Operator）
③ 部署前执行（幂等：已存在跳过）
④ 应用启动 → KafkaAdmin 发现已存在 → 跳过；直接消费
```

**为什么生产不让应用建（权限模型）**：

```text
Kafka ACL：
  · 应用账号：只授 Topic:Read / Topic:Write（收发）
  · 平台账号：授 Topic:Create / Topic:Delete（建删）
→ 应用没权限建 → 必须平台预建（安全 + 审计）
★ 生产常见配置：spring.kafka.admin.auto-create=false（应用不尝试建）
```

**平台工具**：kafka-topics.sh（基础）/ Terraform（IaC）/ Strimzi Operator（K8s CRD）/ Control Center·CMAK（Web UI）/ 自研平台

### 平台建了，应用还要建吗？会冲突吗（2026-12-11 学员追问）

```text
答案：应用【可以不建】（生产推荐只发/收）；
     同时建【不会报错】（幂等），但【参数以先建的为准】——这才是真正的坑
```

**① 同时建不会失败（幂等）**：

```text
KafkaAdmin.initialize() 对每个 NewTopic：
  先 describe 查是否存在 → 存在 → 跳过；不存在 → createTopics
  若恰逢平台正在建 → TopicExistsException → KafkaAdmin 忽略（不报错）
```

**② 真正的坑：参数静默不一致**：

```text
平台先建 1 分区；应用声明 3 分区 → 应用发现存在 → 跳过
→ 实际 topic 是 1 分区，应用的"3 分区 + 同 tagId 保序"预期落空（不报错，运行时才暴露）
```

**怎么防**：

```text
① 平台与应用共用一份 topic 清单（单一事实源）
② CI 阶段 describe 实际参数 vs 声明做 diff
③ KafkaAdmin.setModifyTopicConfigs(true) 可改配置（但【不能减分区】）
```

**三种生产策略**：

| 策略 | 应用内 @Bean NewTopic | auto-create | 说明 |
|---|---|---|---|
| A. 平台全权（大厂标准） | 不注册（清单交给平台） | false | 应用完全不建 |
| B. 应用声明 + 平台兜底 | 保留 | true | 平台先建 → 应用跳过（幂等），参数以平台为准 |
| C. 开发/小团队 | 保留 | true | 应用一键建 |

**本项目推荐落地**：

```java
@Bean
@Profile("!prod")           // 生产不注册，避免与平台"抢建"
public NewTopic tagEventsTopic() { ... }
```

```yaml
spring:
  kafka:
    admin:
      auto-create: false    # 生产：应用不尝试建 topic（平台负责）
```

**本项目模拟预建**：

```powershell
# 先手动建（模拟平台预建），再启动应用（KafkaAdmin 发现已存在 → 跳过）
docker exec research-kafka kafka-topics.sh --bootstrap-server localhost:9092 `
  --create --topic l1-tag-events --partitions 3 --replication-factor 1
docker exec research-kafka kafka-topics.sh --bootstrap-server localhost:9092 --describe --topic l1-tag-events
```

**前端类比**：

```text
@Bean NewTopic   ≈ 代码里声明"建这个表/索引"
yml 声明 topic   ≈ 不存在（像 MySQL 没有"在 yml 里建表"）
运维预建         ≈ DBA 提前建好表，应用只读写
```

### MQ 概念地图：共性 + 三产品差异（2026-12-11 学员问：是不是 MQ 都差不多）

```text
大方向对：MQ 都在做"建消息通道 + 发/收 + 消费处理"；概念 70% 通用
但 3 个地方要校准，不能照搬
```

**① 三种 MQ 的概念模型不完全一样**：

| 概念 | **Kafka** | **RabbitMQ** | **RocketMQ** |
|---|---|---|---|
| 通道实体 | **Topic（带分区）** | **Exchange + Queue**（交换机路由到队列） | Topic（队列） |
| 路由方式 | 按 **key 哈希**到分区 | **Exchange 类型**（direct/topic/fanout/headers） | **Tag 标签** + key |
| 消费模型 | 分区被**消费组内**成员瓜分（组内只消费一次） | 队列被消费者**竞争** | 队列被消费组内瓜分 |
| 顺序 | **分区内**有序 | **单队列**有序 | 队列内有序 |
| 死信 | **DLT**（`.DLT`） | **DLX** | **DLQ** |

```text
★ 概念通用 ≠ 术语相同：RabbitMQ 独有 Exchange；Kafka 独有"分区"；
  RocketMQ 用 Tag 过滤 → 先记【共性模型】，再记【产品差异点】
```

**② "代码不会很多"——基础收发少，可靠性代码才是大头**：

```text
基础收发：@KafkaListener + kafkaTemplate.send   → 3 行（确实少）
生产可靠：幂等消费 / 重试 / 死信 / 序列化 / 顺序 / 监控 → 代码不少
  （本项目：TagEventPublisher / TagEventConsumer / DefaultErrorHandler /
    DeadLetterPublishingRecoverer / KafkaErrorHandlingConfig）
★ L6 就证明：Topic 声明几行，但"毒消息不卡分区"要专门写 ErrorHandler + DLT
```

**③ "更多在配置"——拓扑是配置/运维，语义是代码**：

```text
配置/运维：分区数 / 副本数 / 保留期 / ACL / bootstrap 地址 / 消费组名 → yml + 平台工具
应用代码：重试几次 / 什么异常进 DLT / 幂等怎么做 / 顺序怎么保 → 代码（+部分配置）
```

**学习地图（正确顺序）**：

```text
① 概念模型（Topic/分区/消费组/offset/Exchange/队列/DLX）—— 70% 通用，重点记差异
② 基础收发（发/收 + 序列化 + 消费组）—— 代码少，半小时能上手
③ 【可靠性】（幂等/重试/死信/顺序/事务）—— 代码多、面试问得多 ← 真正值钱
④ 运维配置（分区/副本/保留/ACL/监控）—— 平台工具（kafka-topics.sh / Terraform）
```

**前端类比**：MQ ≈ 事件总线（EventBus / postMessage）；Topic/Queue ≈ 频道；消费组 ≈ 多个订阅者；分区 ≈ 频道分片；可靠性（幂等/重试/DLT）≈ 服务端版"重试/防抖/去重"。

### ApplicationEventPublisher 从哪来（2026-12-11 学员问：怎么知道是这个类型）

```java
// org.springframework.context.ApplicationEventPublisher（Spring 的事件发布接口）
void publishEvent(Object event);       // 发一个进程内事件
```

```text
TagService 里：eventPublisher.publishEvent(TagChangedEvent.of(...))（3 处：创建/更新/删除）
```

**归属：Spring Framework（不是 Spring Boot，2026-12-11 学员问）**：

> 系统课程讲解见 [SP12·Spring 事件机制](../Spring基础实战/SP12·Spring事件机制.md)（事件三要素 / 派发原理 / `@EventListener` / `@TransactionalEventListener` / 事件 vs MQ）

```text
机制本身 = Spring Framework（spring-context / spring-tx）：
  · ApplicationEventPublisher        —— org.springframework.context（spring-context）
  · @EventListener / EventListenerMethodProcessor / SimpleApplicationEventMulticaster —— spring-context
  · @TransactionalEventListener      —— org.springframework.transaction.event（spring-tx）

Spring Boot 的角色：
  · 只是自动配置（创建 ApplicationContext 并提供事务管理 / 自动装配）
  · 【没有】自己的事件机制 —— 用的就是 Spring Framework 的
→ 换任何 Spring 项目（非 Boot）都有同样的事件能力
```

**派发/接收原理（一句话版）**：

```text
publishEvent(event)
  → ApplicationContext 内的 ApplicationEventMulticaster.multicastEvent(event)
  → 找出匹配的监听器（@EventListener 由 EventListenerMethodProcessor 注册）
  → 同步执行监听器方法（加 @Async 则异步）
  → @TransactionalEventListener 额外注册到事务同步器：仅 AFTER_COMMIT 才执行
```

```text
★ 事件类不必继承 ApplicationEvent（Spring 4.2+ 支持任意 POJO；本项目 TagChangedEvent 是 record）
★ @EventListener 默认同步（发布线程直接执行）；异步需 @Async 或自定义 Multicaster 的 TaskExecutor
★ @TransactionalEventListener 属于 spring-tx（事务同步器 + 阶段：BEFORE_COMMIT/AFTER_COMMIT/AFTER_ROLLBACK/AFTER_COMPLETION）
```

**注入：按类型找，不用写 @Bean**：

```text
private final ApplicationEventPublisher eventPublisher;   ← 字段类型就是线索
  → 构造器注入时 Spring 按类型找 Bean
  → ApplicationContext implements ApplicationEventPublisher → 唯一命中 → 注入
★ 不用自己定义 Bean：Spring 容器【本身就是】ApplicationEventPublisher
★ 没 @Autowired/@Qualifier 也能注入：构造器单参数 + 类型唯一 → 自动
```

**谁在监听（项目链路）**：

```text
TagService（事务内）→ publishEvent(TagChangedEvent)
  ↓ 事务提交后（@TransactionalEventListener AFTER_COMMIT）
TagEventOutboxBridge → 转投 Kafka（TagEventPublisher）/ 本地事件总线
```

**为什么用事件而不是 Service 里直接发 Kafka**：

```text
① 解耦：Service 不依赖 MQ（只发事件）
② 事务同步：事件在事务内发布 → 监听器 AFTER_COMMIT 才执行
   → 避免"事务回滚了但 Kafka 消息已发出去"
③ 可扩展：加监听器就多一个消费方（不侵入 Service）
```

**事件全家桶注解**：

| 注解/方法 | 作用 |
|---|---|
| `publishEvent(...)` | 发事件 |
| `@EventListener` | 监听器（**同步**，发布线程直接执行） |
| **`@TransactionalEventListener(phase = AFTER_COMMIT)`** | **事务提交后**才执行（本项目 `TagEventOutboxBridge`） |
| `@Async`（配合） | 让监听器异步执行 |

**前端类比**：`eventBus.emit(...)` ≈ `publishEvent(...)`；`eventBus.on(...)` ≈ `@EventListener`（区别：Spring 默认同步）。

### 完整调用链路（2026-12-11 学员问：补充调用链路）

```text
① HTTP 请求（写操作）
POST /api/tags  → TagController.create → TagService.createTag（@Transactional 事务开始）
  ├─ tagRepository.insert(entity)                       数据库写入
  ├─ eventPublisher.publishEvent(TagChangedEvent.of(
  │      "CREATED", tagId, name, version))              ← 发领域事件（不立刻执行监听器）
  └─ 事务 COMMIT 成功
        ↓  ⚡ @TransactionalEventListener(AFTER_COMMIT)（事务提交后才触发）
  ② TagEventOutboxBridge.onTagChangedAfterCommit(event)
        → eventPublisher.publish(event)                （TagEventPublisher 接口）
             ├─ app.kafka.enabled=true → KafkaTagEventPublisher
             │     → kafkaTemplate.send("l1-tag-events", key=tagId, json)
             │       ★ key=tagId：同一标签的变更落同一分区 → 有序
             │     → Kafka broker（3 分区）
             │     → TagEventConsumer.onKafkaMessage（group=l1-tag-consumer-group）
             │         → parseEvent → handleEvent
             │           ├─ 正常：tag_event_consumed 以 eventId 为主键幂等去重 → 执行下游副作用
             │           └─ 毒消息（POISON_MSG 前缀）→ IllegalArgumentException
             │                 → KafkaErrorHandlingConfig：标记不可重试
             │                 → DeadLetterPublishingRecoverer → l1-tag-events.DLT
             │                 → TagEventConsumer.onDltMessage（group=l1-tag-dlt-group）
             │                       → 落盘告警记录（人工排查/重放）
             └─ 否则（lite / app.kafka.enabled=false）→ LocalTagEventPublisher（本地降级）
                   → 直接调 consumer.handleEvent(event)（同步，无需 Kafka）
                   → 异常 → consumer.handleDlt(event, reason)（模拟 DLT 行为）
```

**链路对照（5 个关键节点）**：

| 节点 | 类 | 作用 | 关键点 |
|---|---|---|---|
| ① 发事件 | `TagService` | 事务内 `publishEvent` | 事件挂事务回调队列，**不立刻执行** |
| ② 桥接 | `TagEventOutboxBridge` | `@TransactionalEventListener(AFTER_COMMIT)` | **回滚则根本不触发**（防幽灵消息） |
| ③ 发布 | `TagEventPublisher`（接口） | 策略：Kafka / Local | `@ConditionalOnProperty(app.kafka.enabled)` |
| ④ 落 Kafka | `KafkaTagEventPublisher` | `send(TOPIC, key=tagId, json)` | **同 tagId 同分区 → 有序** |
| ⑤ 消费 | `TagEventConsumer` | `@KafkaListener` 主 + DLT | `eventId` 幂等去重；毒消息 → DLT |

**lite 降级**（无 Kafka 也能跑）：

```text
TagMessagingConfiguration：
  app.kafka.enabled=true + KafkaTemplate → KafkaTagEventPublisher
  否则 → LocalTagEventPublisher → 直接调 consumer.handleEvent（异常 → handleDlt 模拟 DLT）
→ 本地/测试也能验证"事务后发布 → 幂等消费 → 死信落盘"整条链路
```

**前端类比**：`emit` 只是登记 → "事务提交"相当于 commit 成功 → 订阅者才收到 → 处理失败进"死信频道"。

### groupId 从哪来（2026-12-11 学员问：l1-tag-dlt-group 哪里定义的）

| 层面 | 位置 | 说明 |
|---|---|---|
| **代码里**（实际定义点） | `TagEventConsumer.java:58` `@KafkaListener(groupId = "l1-tag-dlt-group")` | **硬编码字面量**（对照 `topics` 用了常量 `DLT_TOPIC`） |
| **yml 全局默认** | `application.yml:44` `spring.kafka.consumer.group-id: research-agent-backend` | 全局默认；注解显式 groupId **覆盖**它 |
| **Kafka broker** | `__consumer_offsets` 内部 topic | **消费组不需预先创建**——首次消费自动注册 |

```text
两个 group 为什么不同：
  l1-tag-consumer-group（主消费） vs l1-tag-dlt-group（死信消费）
  → 独立 offset / 独立语义（业务处理 vs 人工排查告警）/ 独立扩缩容，互不影响
```

```text
★ 可改进：groupId 抽成常量（public static final String GROUP_MAIN/GROUP_DLT）——拼写错误编译期暴露
```

### 消费组要预建吗？企业怎么做（2026-12-11 学员追问）

```text
答案：消费组【不用预建】——首次有 Consumer 用该 group.id 启动时自动注册
```

**机制**：

```text
Consumer 启动 → 发 JoinGroup → broker 上的 Group Coordinator 创建 GroupMetadata（记录在 __consumer_offsets）
→ rebalance 分配分区 → 开始消费 → offset 写入 __consumer_offsets
★ 没有"创建消费组"命令；kafka-consumer-groups.sh --list 只是列出已有（不创建）
```

**Topic vs 消费组**：

| | Topic | 消费组 |
|---|---|---|
| 是什么 | **资源**（有分区/副本/保留） | **逻辑名字**（group.id 字符串） |
| 要预建吗 | ✅ 建议（参数可控） | ❌ **不要**（首次自动注册） |
| 企业怎么管 | 平台预建 / `@Bean NewTopic` / CLI | **命名规范 + 环境隔离 + 监控 lag** |

**企业实际做法（消费组视角）**：

```text
① 命名规范：{环境}.{业务域}.{主题}.{消费者}（如 prod.l1tag.events.consumer）
② 按环境隔离：dev/prod 不能共用 group.id（会互相抢消息/污染 offset）→ 环境前缀 / 不同集群
③ 一个消费方一个 group：同服务多实例同 group（分摊）；不同服务各自 group（都收全量）
④ 配置化不硬编码：yml / 环境变量（spring.kafka.consumer.group-id 或 @Value）
⑤ 监控运维：kafka-consumer-groups.sh --describe --group xxx（看 lag）/ --reset-offsets（重放/跳过）
```

**本项目现状与建议**：groupId 硬编码、无环境前缀 → 建议抽常量 + 带 `${spring.profiles.active}` 前缀或放 yml 按 profile 配。

### 消费组 groupId 有什么作用（2026-12-11 学员问：是不是同一实例共同订阅）

```text
消费组 = "竞争消费单元"——控制消息在多个消费者之间的分配方式
```

**两条核心规则**：

```text
① 同一个 group 内：一条消息只被【组内一个实例】消费（分摊/竞争）→ 水平扩展
② 不同 group 之间：各自消费【全量】消息（独立 offset，互不影响）→ 多业务方订阅
★ 澄清："同组多个实例共同订阅同一事件（分摊）"，不是"一个实例"；
   多个业务方都收到 → 用不同 group（各自一份）
```

**一张图（3 分区 + 2 个消费组）**：

```text
Topic l1-tag-events（p0/p1/p2）
  ├─ 组 A l1-tag-consumer-group（A1、A2）→ 分区瓜分（A1: p0,p1；A2: p2）
  │    → 每条消息只被 A1 或 A2 之一消费；A1 挂了 → rebalance A2 接管
  └─ 组 B audit-group（B1）→ 收到全量 3 分区消息（独立 offset）
```

**4 个作用**：

| 作用 | 说明 |
|---|---|
| 负载均衡（分摊） | 同组多实例瓜分分区 → 水平扩展 |
| offset 管理 | 每组独立记录进度（互不影响） |
| 单播 vs 广播 | 同组=单播（一个实例）；不同组=广播（每组一份） |
| 故障转移（rebalance） | 实例上下线 → 分区自动重分配 |

**本项目**：`l1-tag-consumer-group`（主，同组分摊）/ `l1-tag-dlt-group`（死信，独立组）；将来审计服务要听 → 新建独立 group。

**前端类比**：同组多实例 ≈ 负载均衡（一个请求只打到一台）；不同组 ≈ 多个订阅者都收全量（发布订阅广播）。

---

<a id="l6-6"></a>
## 六、注解登记（L6 新增）

| 注解 | 用在哪 | 全部常用参数 | 示例传值 | 类似注解 |
|---|---|---|---|---|
| `@TransactionalEventListener` | 事务后事件监听 | `phase` / `fallbackExecution` / `classes`/`value` / `condition` / `id` | `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` | `@EventListener` |
| `@KafkaListener` | Kafka 消费者方法 | `id` / `topics` / `topicPattern` / `topicPartitions` / `groupId` / `containerFactory` / `concurrency` / `autoStartup` / `errorHandler` | `@KafkaListener(topics = "l1-tag-events", groupId = "l1-tag-consumer-group")` | `@RabbitListener` |

---

<a id="l6-8"></a>
## 七、动手自测指南（真实 Kafka + PostgreSQL，非模拟）

### 第 1 步：启动真实 Docker 中间件栈与后端

```powershell
cd backend
.\start-dev-docker.ps1
```

> 启动后 `application-dev-docker.yml` 会开启 `app.kafka.enabled=true` 和 `spring.flyway.enabled=true`：
> - 自动连接真实 Kafka（`research-kafka`，`localhost:9092`），自动创建 `l1-tag-events` 与 `l1-tag-events.DLT` 两个 Topic；
> - Flyway 自动在真实 PostgreSQL（`research-postgres`）中建好 `tag_event_consumed` 表。

### 第 2 步：另开终端，直接监听真实 Kafka 主主题与死信主题

```powershell
# 终端 A：实时查看真实 Kafka 主主题 l1-tag-events（打印 Partition + Key + Value）
docker exec -it research-kafka /opt/kafka/bin/kafka-console-consumer.sh `
  --bootstrap-server localhost:9092 --topic l1-tag-events --from-beginning `
  --property print.partition=true --property print.key=true

# 终端 B：实时查看真实 Kafka 死信主题 l1-tag-events.DLT
docker exec -it research-kafka /opt/kafka/bin/kafka-console-consumer.sh `
  --bootstrap-server localhost:9092 --topic l1-tag-events.DLT --from-beginning `
  --property print.partition=true --property print.key=true
```

### 第 3 步：触发真实创建 / 更新 / 删除，观察分区有序与消费落盘

```powershell
$tag = Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/tags" `
  -ContentType "application/json" -Body '{"name":"kafka_real_test","description":"v0"}'
$id = $tag.id
Invoke-RestMethod -Method Put -Uri "http://localhost:8080/api/tags/$id" `
  -ContentType "application/json" -Body '{"description":"v1","version":0}'
Invoke-RestMethod -Method Delete -Uri "http://localhost:8080/api/tags/$id"
```

- **终端 A（Kafka 主主题）**：能看到 3 条 JSON 消息（`CREATED` / `UPDATED` / `DELETED`），它们的 **Key 都是 `$id`，且 Partition 分区号完全相同**（证明同标签严格有序）。
- **后端控制台**：打印 `[L6-Kafka] 已发送标签事件` 和 `[L6-Consumer] 消费标签事件成功`。

### 第 4 步：验证事务回滚绝不发 Kafka

```powershell
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/tags" `
  -ContentType "application/json" -Body '{"name":"kafka_dup_test","description":"1"}'
# 再次提交同名 → 触发 409 回滚
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/tags" `
  -ContentType "application/json" -Body '{"name":"kafka_dup_test","description":"2"}'
```

- **终端 A**：只出现第 1 条消息，第 2 次回滚 **0 条消息发往 Kafka**。

### 第 5 步：验证真实毒消息直入 Kafka `.DLT` 死信队列

```powershell
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/tags" `
  -ContentType "application/json" -Body '{"name":"POISON_MSG_real","description":"真实毒消息"}'
```

- **终端 B（`l1-tag-events.DLT`）**：立刻收到这条毒消息！因为 `TagEventConsumer` 抛出 `IllegalArgumentException`，被 `KafkaErrorHandlingConfig` 跳过重试直接投递到 `.DLT`，随后 `onDltMessage` 落盘告警，主分区不卡死。

### 第 6 步：验证消费端幂等（手工向 Kafka 重放同一条消息）

复制终端 A 里的任意一条完整 JSON（保持 `eventId` 不变），用 `kafka-console-producer.sh` 人工再发一次：

```powershell
docker exec -i research-kafka /opt/kafka/bin/kafka-console-producer.sh `
  --bootstrap-server localhost:9092 --topic l1-tag-events
# 粘贴原 JSON 后回车，Ctrl+C 退出
```

- **后端控制台**：立即打印 `[L6-Consumer] 检测到重复消息，幂等跳过 eventId=...`，不会重复执行下游逻辑。

### 第 7 步：直连真实 PostgreSQL 查 `tag_event_consumed` 表证据

```powershell
docker exec -it research-postgres psql -U postgres -d research_agent -c `
  "SELECT event_id, event_type, tag_id, status, error_message, consumed_at FROM tag_event_consumed ORDER BY consumed_at DESC LIMIT 10;"
```

- 肉眼可见正常事件的 `PROCESSED` 与毒消息的 `DLT` + 错误原因记录。

---

<a id="l6-7"></a>
## 八、L6 涉及文件索引（可点击直达源码）

> 本地链接（IDE 打开）+ 网页版（GitHub 高亮）。

| # | 文件 | 作用 | 源码 |
|---|---|---|---|
| 1 | `schema-dev.sql` | H2 dev 建表脚本（新增 `tag_event_consumed` 表） | [本地](../../backend/src/main/resources/schema-dev.sql) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/resources/schema-dev.sql) |
| 2 | `V7__l6_tag_event_consumed.sql` | Flyway 迁移脚本（PostgreSQL 同步新增 `tag_event_consumed`） | [本地](../../backend/src/main/resources/db/migration/V7__l6_tag_event_consumed.sql) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/resources/db/migration/V7__l6_tag_event_consumed.sql) |
| 3 | `TagChangedEvent.java` | 标签变更领域事件（record，含唯一 `eventId` 与分区 Key `tagId`） | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagChangedEvent.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagChangedEvent.java) |
| 4 | `TagEventPublisher.java` | 事件发布器策略接口（声明主 Topic 与 `.DLT` 死信 Topic） | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventPublisher.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventPublisher.java) |
| 5 | `KafkaTagEventPublisher.java` | Kafka 发布实现（以 `tagId` 作为分区 Key 保同标签有序） | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/KafkaTagEventPublisher.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/KafkaTagEventPublisher.java) |
| 6 | `LocalTagEventPublisher.java` | `lite` 零依赖本地降级发布实现（异常自动转 DLT） | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/LocalTagEventPublisher.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/LocalTagEventPublisher.java) |
| 7 | `TagMessagingConfiguration.java` | Topic（`l1-tag-events` + `.DLT`）声明与发布器条件装配 | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagMessagingConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagMessagingConfiguration.java) |
| 8 | `TagEventOutboxBridge.java` | `@TransactionalEventListener(AFTER_COMMIT)` 事务提交后桥接发消息 | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventOutboxBridge.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventOutboxBridge.java) |
| 9 | `TagEventConsumer.java` | Kafka 主消费 + `tag_event_consumed` 幂等去重 + `.DLT` 死信处理 | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventConsumer.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventConsumer.java) |
| 10 | `TagService.java` | 写方法（create/update/delete）发布 `TagChangedEvent` | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagService.java) |
| 11 | `L6EventAndMqTest.java` | A1–A5 事务提交/回滚、幂等消费、DLT 死信、分区有序性测试 | [本地](../../backend/src/test/java/com/aiexplorer/researchagent/application/service/l1Tag/L6EventAndMqTest.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/test/java/com/aiexplorer/researchagent/application/service/l1Tag/L6EventAndMqTest.java) |

---

## 附：终端 A（kafka-console-consumer）没有输出怎么排查（2026-12-19 学员问）

```text
最可能原因：应用没走 Kafka 模式 —— app.kafka.enabled 不是 true → LocalTagEventPublisher（不发 Kafka）
```

**配置事实**：

```text
application.yml            → app.kafka.enabled 没配 → 默认 false（LocalTagEventPublisher）
application-dev-docker.yml → app.kafka.enabled: true  ✅（只有 dev-docker 开）
application-kafka.yml      → app.kafka.enabled: true  ✅
lite                       → spring.kafka.listener.auto-startup: false（不连 Kafka）
```

**3 步自查**：

```text
① 看应用日志走哪条路：[L6-Kafka] = 发了；[L6-Local] = 本地降级（没发 Kafka → 就是原因）
② 看 topic 是否存在：
   docker exec research-kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list
③ 看消费组 lag：
   docker exec research-kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server localhost:9092 --describe --group l1-tag-consumer-group
```

**两个小坑**：

```text
① PowerShell 里 docker exec -it 可能 TTY 异常 → 改用 docker exec -i（不带 -t）
② --from-beginning 对匿名新 group 有效；加了 --group 且消费过 → 加新 group 名再看
③ 空 topic 时 console-consumer 卡住等待不退出——"没输出"≠报错
```

**正确做法**：

```text
用 start-dev-docker.ps1 启动（才会 app.kafka.enabled=true，连容器 Kafka）
终端 A 用 docker exec -i（不带 -t）：
  docker exec -i research-kafka /opt/kafka/bin/kafka-console-consumer.sh \
    --bootstrap-server localhost:9092 --topic l1-tag-events --from-beginning \
    --property print.partition=true --property print.key=true
再 POST/PUT/DELETE 标签 → 终端 A 应出现 3 条（CREATED/UPDATED/DELETED，同 partition，key=tagId）
```

**快速定位表**：

| 现象 | 原因 | 处理 |
|---|---|---|
| 日志是 `[L6-Local]` | `app.kafka.enabled` 没开 | 用 `start-dev-docker.ps1`（或配 `app.kafka.enabled=true`） |
| 日志有 `[L6-Kafka]` 但终端空 | topic 没建 / consumer 命令问题 | `--list` 看 topic；改用 `docker exec -i` |
| `--list` 没 `l1-tag-events` | KafkaAdmin 没建 topic | 检查 `spring.kafka.admin.auto-create` / 用 dev-docker |
| 终端卡住不动 | 正常（等新消息） | 保持终端开着，去触发事件 |

### start-dev-docker 下仍 0 messages 的排查（2026-12-19 学员实测）

```text
现象：start-dev-docker.ps1 启动（app.kafka.enabled=true）→ console-consumer 仍 Processed 0 messages
→ topic 存在（无 UNKNOWN_TOPIC 报错）但【没有消息】→ 问题在发送端
```

**3 步快速判断**：

```powershell
# ① console-producer 手动发一条（排除 consumer 问题）
"hello-kafka-test" | docker exec -i research-kafka /opt/kafka/bin/kafka-console-producer.sh `
  --bootstrap-server localhost:9092 --topic l1-tag-events
# 看终端 A 能否打印 hello-kafka-test → 能=consumer 正常，问题在应用发送

# ② 看应用日志（启动 start-dev-docker 的终端）
#    [L6-Kafka] 已发送标签事件  → 走了 Kafka（send 被调用）
#    [L6-Local]                 → 本地降级（app.kafka.enabled 没生效）
#    ERROR / Connection to node → 发送失败/连不上 broker

# ③ 看 broker 端
docker exec research-kafka /opt/kafka/bin/kafka-run-class.sh kafka.tools.GetOffsetShell `
  --bootstrap-server localhost:9092 --topic l1-tag-events
docker logs research-kafka --tail 50
```

**compose 端口核对（已确认）**：

```text
ports: 9092:9094（宿主机 9092 → 容器 EXTERNAL 9094）
KAFKA_ADVERTISED_LISTENERS: PLAINTEXT://kafka:9092, EXTERNAL://localhost:9092
→ 宿主机应用连 localhost:9092 应该能通（advertised 回 localhost:9092）
```

**最可能 3 个原因**：

```text
1. 应用实际不是 dev-docker（日志是 [L6-Local]）→ 没发 Kafka
2. 应用连不上 broker（advertised/网络）→ 日志有 Connection to node ... failed
3. send 被调用但 broker 没收到（少见）→ 看 docker logs research-kafka
```

### 手动 hello-kafka-test 能读到，但应用消息没有（2026-12-19 继续排查）

```text
现象：console-consumer 能读到 5 条 hello-kafka-test（手动 console-producer 发的，key=null）
      但应用的 TagChangedEvent（JSON，key=tagId）一条都没有
Kafka 日志：06:08 应用停止（3 个组 LeaveGroup）→ 06:09 重启（3 个组重新加入 + Stabilized ✓）
→ 应用连 Kafka 正常、配置生效 → 问题锁定在「应用发送端」
```

**必看：应用日志（启动 start-dev-docker 的终端搜 `[L6-`）**：

| 日志 | 含义 | 下一步 |
|---|---|---|
| `[L6-Kafka] 已发送标签事件 topic=l1-tag-events ...`（info） | send 被调用 | 看同终端 ERROR/WARN（发送失败） |
| `[L6-Local] ...` | **走了本地降级** → 没发 Kafka | `app.kafka.enabled` 没生效（查实际 profile） |
| **什么都没有** | 事件没触发 | 查 `TagEventOutboxBridge`（AFTER_COMMIT）/ 事务 |

```text
★ [L6-Bridge] 是 log.debug 默认不打印（别拿"没有"当证据）
★ [L6-Kafka] 是 log.info 一定会打（走了 Kafka 就必有）
★ 验证 topic 是否有应用消息（key=uuid 是 tagId，value 是 JSON）：
  docker exec research-kafka /opt/kafka/bin/kafka-console-consumer.sh \
    --bootstrap-server localhost:9092 --topic l1-tag-events --from-beginning \
    --property print.key=true --property print.value=true --max-messages 10
```

### 定位：`[L6-Kafka]` 搜不到 → `@ConditionalOnBean` 评估顺序坑（2026-12-19 修复）

> **★ 更正（最终结论）**：本次真正根因是**幂等重放**（<code v-pre>Idempotency-Key: {{idempotencyKey}}</code> 占位符未解析 → 第一次后全部重放，业务没执行 → 无任何 `[L6-]` 日志，见文末「最终定位」节）。
> `@ConditionalOnBean` 是排查过程中**顺带发现并修掉的潜在坑**（不是本次根因），修复保留（更稳妥）。

```text
现象：
  · 应用日志搜不到 [L6-Kafka]（没走 KafkaTagEventPublisher）
  · 但消费组 06:09 正常加入（Kafka 客户端能连、spring.kafka 配置生效）
  · topic 只有手动 hello-kafka-test，没有应用 TagChangedEvent
```

**根因**：

```text
TagMessagingConfiguration 的 kafkaTagEventPublisher 用了 @ConditionalOnBean(KafkaTemplate.class)
→ Spring Boot 官方：@ConditionalOnBean 只在【自动配置类】里评估顺序可靠
→ 在普通 @Configuration 里评估时，KafkaAutoConfiguration 可能还没注册 KafkaTemplate
→ 条件 false → kafkaTagEventPublisher 不装配 → 落到 localTagEventPublisher（@ConditionalOnMissingBean）
→ 事件走本地直连（TagEventConsumer 直接收，日志 [L6-Consumer]），Kafka 上没有消息
（@KafkaListener 消费者不依赖这个条件 → 消费组能连上 → 造成"消费者能连、生产者没发"的错觉）
```

**修复**：

```java
// TagMessagingConfiguration：去掉 @ConditionalOnBean(KafkaTemplate.class)
@Bean
@ConditionalOnProperty(name = "app.kafka.enabled", havingValue = "true")   // 只靠开关
public TagEventPublisher kafkaTagEventPublisher(KafkaTemplate<String, String> kafkaTemplate, ObjectMapper mapper) { ... }
// app.kafka.enabled=true 只在 docker/kafka profile 开（必有 KafkaTemplate）；lite/dev 不设 → 走 Local
```

**验证**：重启 `start-dev-docker.ps1` → POST/PUT/DELETE 标签 → 启动终端应出现 `[L6-Kafka] 已发送标签事件 ...` → 终端 A 应看到 JSON（key=tagId）。

### 还是没 [L6-Kafka]？用 /actuator/env 30 秒定位（2026-12-19 继续排查）

```text
注意：RetentionCleanupJob 报错（scheduling-1 线程，删 research_step 被 source_document 外键挡）
= 清理任务自己的 bug，与标签创建/事务回滚/Kafka 无关（POST 201 说明事务已提交）
```

**项目已暴露 actuator env 端点**（`management.endpoints.web.exposure.include: health,info,env,metrics`）：

```powershell
# ① 当前 profile
curl.exe -s "http://localhost:8080/actuator/env/spring.profiles.active"
# ② app.kafka.enabled 的值 + 来源文件
curl.exe -s "http://localhost:8080/actuator/env/app.kafka.enabled"
# ③ 再搜 [L6-Consumer]（有 "消费标签事件成功" → 走 Local；也没有 → 事件没触发）
```

**判断表**：

| 结果 | 结论 | 处理 |
|---|---|---|
| `app.kafka.enabled` = 不存在/false | profile 不是 dev-docker → Local → 无 Kafka 日志 | 用 `.\start-dev-docker.ps1` 启动（设 `SPRING_PROFILES_ACTIVE=dev-docker`） |
| `app.kafka.enabled` = true（source=application-dev-docker.yml） | 配置对 | 可能旧进程没重启/代码没生效 → 停干净重起 |
| `[L6-Consumer]` 有日志 | 走 Local（同上） | — |
| 两者都没有 | 事件没触发 | 查 `TagEventOutboxBridge`/事务 |

```text
★ 坑：application.yml 的 spring.kafka.bootstrap-servers 默认就是 localhost:9092
  → 非 dev-docker 也能连 Kafka（消费组能加入）→ 但 app.kafka.enabled 缺省 → Local → 无 [L6-Kafka]
```

### 最终定位：POST 201 但无 `[L6-]` 日志 → 幂等重放（Apifox 占位符事故，2026-12-19）

```text
[L6-Wiring] 装配 TagEventPublisher = KafkaTagEventPublisher ✓（装配对了）
POST /api/tags 日志：
  idempotency_record INSERT  idem_key = {{idempotencyKey}}
  idempotency_record SELECT  idem_key = {{idempotencyKey}} → Total: 1
  → 已有 COMPLETED 记录 → 返回响应快照
  → 没有 l1_tag 的 INSERT → 没有 [L6-Publish]/[L6-Bridge]/[L6-Kafka]
```

**根因**：

```text
Apifox/Postman 里 Idempotency-Key: {{idempotencyKey}} 变量没定义 → 原样当成字符串发送
→ 每次 POST 共用同一个幂等键 "{{idempotencyKey}}"
→ 之前那次 POST（创建 java-backend-1）已做成 COMPLETED + 响应快照
→ 之后所有 POST（同 key + 同 body）都走"重放"→ 不执行 createTag → 无任何事件日志
（POST 返回 201 是"之前的快照"，不是新创建；SQL 日志里没有 l1_tag INSERT 就是铁证）
```

**解决**：

```powershell
# 方式 A：不传 Idempotency-Key 头（直接走 tagService.createTag）
# 方式 B：带新的 Idempotency-Key（不能复用 {{idempotencyKey}}）+ 新的 name
Invoke-RestMethod -Method Post -Uri "http://localhost:8080/api/tags" `
  -ContentType "application/json" -Headers @{"Idempotency-Key"="l6-test-001"} `
  -Body '{"name":"kafka-test-2","description":"v0"}'
```

**成功标志**：`[L6-Publish]` → `[L6-Bridge]` → `[L6-Kafka]` → `[L6-Consumer]` 依次出现 + 终端 A 看到 JSON。

**排查技巧**：看 SQL 日志里的 `idem_key` 是不是字面量（<code v-pre>{{...}}</code>）——一眼发现占位符未解析。
