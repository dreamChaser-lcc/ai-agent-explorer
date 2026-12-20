# SP12 · Spring 事件机制（publishEvent / @EventListener / @TransactionalEventListener）

> **课程**：Spring 基础实战 · 追加课（2026-12-11，学员问"事件派发机制是不是 Spring 的"）
> **已会**：L6 标签事件里用过 `ApplicationEventPublisher.publishEvent(...)`（[L6·事件与MQ](../实战需求/L6·事件与MQ.md)）
> **本次**：**事件三要素**、派发原理（Multicaster）、`@EventListener` 接收、`@TransactionalEventListener` 事务阶段、**事件 vs MQ**、常见坑
> **归属**：**Spring Framework**（spring-context + spring-tx），不是 Spring Boot——Boot 只做自动配置
> **状态**：✅ 讲义完成

---

## 目录

- [零、前置知识速查](#sp12-0)
- [一、事件三要素（事件 / 发布者 / 监听器）](#sp12-1)
- [二、publishEvent 派发原理](#sp12-2)
- [三、@EventListener 接收](#sp12-3)
- [四、@TransactionalEventListener（事务阶段）](#sp12-4)
- [五、事件 vs MQ：进程内 vs 跨进程](#sp12-5)
- [六、项目落地：L6 标签事件链路](#sp12-6)
- [七、常见坑](#sp12-7)
- [八、小结](#sp12-8)

---

<a id="sp12-0"></a>
## 零、前置知识速查

```text
事件机制 = 观察者模式（进程内发布-订阅）：
  发布者 publishEvent(事件)  →  监听器 @EventListener 收到
  不用互相依赖：发布者不知道谁在听

包归属（Spring Framework，不是 Boot）：
  · ApplicationEventPublisher        → org.springframework.context          （spring-context）
  · @EventListener                   → org.springframework.context.event     （spring-context）
  · @TransactionalEventListener      → org.springframework.transaction.event （spring-tx）
```

```text
★ Spring Boot 只是自动配置（创建 ApplicationContext / 事务管理）——没有自己的事件机制
★ 事件类不必继承 ApplicationEvent（Spring 4.2+ 支持任意 POJO；L6 的 TagChangedEvent 是 record）
```

---

<a id="sp12-1"></a>
## 一、事件三要素（事件 / 发布者 / 监听器）

| 要素 | 是什么 | L6 里的例子 |
|---|---|---|
| **事件**（Event） | 描述"发生了什么"的不可变对象（推荐 record） | `TagChangedEvent(eventId, eventType, tagId, tagName, version, occurredAt)` |
| **发布者**（Publisher） | 调用 `publishEvent(event)` 的一方 | `TagService`（事务内） |
| **监听器**（Listener） | `@EventListener` / `@TransactionalEventListener` 方法 | `TagEventOutboxBridge.onTagChangedAfterCommit` |

### 1.1 完整可复制代码（含 import / 注入 / 监听 Bean 注册）

**① 事件类（record）**：

```java
import java.time.OffsetDateTime;
import java.util.UUID;

/** 事件：描述"标签变了"（record 不可变；不需要继承 ApplicationEvent） */
public record TagChangedEvent(
        String eventId,
        String eventType,
        String tagId,
        String tagName,
        Integer version,
        String occurredAt) {

    public static TagChangedEvent of(String eventType, UUID tagId, String tagName, Integer version) {
        return new TagChangedEvent(
                UUID.randomUUID().toString(),
                eventType,
                tagId == null ? null : tagId.toString(),
                tagName,
                version,
                OffsetDateTime.now().toString());
    }
}
```

**② 发布者：注入 `ApplicationEventPublisher`（构造器注入，容器自动提供）**：

```java
import org.springframework.context.ApplicationEventPublisher;   // ← spring-context（不是 Boot）
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TagService {

    /** 事件发布器：由 Spring 容器自动提供（ApplicationContext 实现了它），不用自己定义 Bean */
    private final ApplicationEventPublisher eventPublisher;

    // ★ 注入点：构造器参数 —— 按类型 ApplicationEventPublisher 匹配（唯一 Bean = ApplicationContext）
    public TagService(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @Transactional
    public void createTag(UUID tagId, String name) {
        // ... 业务写库 ...
        eventPublisher.publishEvent(TagChangedEvent.of("CREATED", tagId, name, 0));
    }
}
```

**③ 监听器：`@Component` 注册 Bean + `@EventListener` / `@TransactionalEventListener`**：

```java
import org.springframework.context.event.EventListener;                 // ← spring-context
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;            // ← spring-tx
import org.springframework.transaction.event.TransactionalEventListener; // ← spring-tx

@Component                       // ★ 监听器必须注册为 Bean（Spring 才能发现 @EventListener 方法）
public class TagEventListener {

    /** 同步监听：发布线程直接执行 */
    @EventListener
    public void onTagChanged(TagChangedEvent event) {
        System.out.println("收到事件: " + event.eventType() + " tagId=" + event.tagId());
    }

    /** 事务提交后才执行（回滚则不触发） */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTagChangedAfterCommit(TagChangedEvent event) {
        System.out.println("事务已提交，再发 MQ: " + event.eventId());
    }
}
```

### 1.2 三个 import 对应的包（归属 Spring Framework）

| 代码 | 包 | 所属模块 |
|---|---|---|
| `ApplicationEventPublisher` | `org.springframework.context` | spring-context |
| `@EventListener` | `org.springframework.context.event` | spring-context |
| `@TransactionalEventListener` / `TransactionPhase` | `org.springframework.transaction.event` | spring-tx |

```text
★ 注入点在哪：发布者类里的【构造器参数】private final ApplicationEventPublisher eventPublisher
    → Spring 按类型找 Bean → 唯一匹配 ApplicationContext（它 implements ApplicationEventPublisher）
    → 自动传入，不需要 @Autowired / @Qualifier
★ 监听器为什么要 @Component：EventListenerMethodProcessor 只扫描【Spring Bean】里的 @EventListener 方法
    → 监听器类必须是 Bean（@Component / @Service）才会被注册
```

---

<a id="sp12-2"></a>
## 二、publishEvent 派发原理

```text
publishEvent(event)
  → ApplicationContext 内置的 ApplicationEventMulticaster.multicastEvent(event)
  → 找出匹配的监听器（@EventListener 由 EventListenerMethodProcessor 在启动时注册）
  → 【同步】逐个执行监听器方法（发布线程直接跑）
  → @TransactionalEventListener 额外挂到事务同步器：等事务阶段到了才执行
```

**关键点**：

```text
① 默认【同步】：监听器在发布者线程执行 → 监听器慢会拖慢发布方
   （异步：监听器加 @Async，或自定义 Multicaster 的 TaskExecutor）
② 事件类型匹配：按方法参数类型（不是继承 ApplicationEvent 也可以）
③ 监听器可以多个：同一个事件多个监听器都会执行（顺序可用 @Order）
④ 发布者在事务内 + @TransactionalEventListener → 只在事务完成后执行
```

**前端类比**：

```text
EventBus.emit(event)  ≈  publishEvent(event)
EventBus.on(type, fn) ≈  @EventListener
区别：Spring 默认同步；前端 EventBus 通常也是同步回调
```

---

<a id="sp12-3"></a>
## 三、@EventListener 接收

```java
@EventListener
public void onTagChanged(TagChangedEvent event) { ... }
```

**可用的写法**：

| 写法 | 说明 |
|---|---|
| 参数 = 事件对象 | 按类型匹配（最常用） |
| `@EventListener(condition = "#event.eventType == 'CREATED'")` | SpEL 条件过滤 |
| `@Order(1)` | 多个监听器顺序（越小越先） |
| `@Async` | 异步执行（监听器不阻塞发布者） |
| 无参方法 | 任意事件都触发（不推荐） |

```text
★ 典型用途：解耦（AuditAspect 审计 / 缓存失效 / 发通知）
```

---

<a id="sp12-4"></a>
## 四、@TransactionalEventListener（事务阶段）——L6 的关键

```java
@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
public void onTagChangedAfterCommit(TagChangedEvent event) { ... }
```

**四个阶段**：

| 阶段 | 时机 | 用途 |
|---|---|---|
| `BEFORE_COMMIT` | 提交前 | 提交前校验/补数据 |
| **`AFTER_COMMIT`**（默认） | **提交成功后** | **发 MQ / 缓存失效 / 通知（L6 用这个）** |
| `AFTER_ROLLBACK` | 回滚后 | 记录失败 |
| `AFTER_COMPLETION` | 完成（提交或回滚） | 清理资源 |

```text
★ 为什么用 AFTER_COMMIT：
  事务内直接发 Kafka → 如果事务随后回滚 → 消息已发出去（幽灵消息，数据不一致）
  AFTER_COMMIT → 事务回滚则监听器【根本不执行】→ 彻底杜绝
```

```text
★ 注意：没有事务时 @TransactionalEventListener 默认不执行
  （fallbackExecution = true 可改为"无事务也执行"）
```

---

<a id="sp12-5"></a>
## 五、事件 vs MQ：进程内 vs 跨进程

| 维度 | **Spring 事件**（本课） | **MQ**（Kafka/RocketMQ/RabbitMQ） |
|---|---|---|
| 范围 | **单个 JVM 进程内** | **跨进程/跨服务** |
| 持久化 | ❌ 内存（进程重启就丢） | ✅ broker 持久存储 |
| 可靠性 | 无重试/无死信 | 重试/死信/持久化/顺序 |
| 性能 | 同步直接调用（极快） | 网络 + 序列化 |
| 典型用途 | 进程内解耦（审计/缓存失效/事务后动作） | 跨服务异步（事件驱动/削峰） |

```text
★ 两者常常【串联】：Spring 事件（事务后）→ 监听器 → 发 MQ（L6 就是这个模式）
  Service 只发事件，不直接依赖 Kafka → 解耦 + 事务安全 + 可加监听器扩展
```

---

<a id="sp12-6"></a>
## 六、项目落地：L6 标签事件链路

> 完整链路见 [L6·事件与MQ](../实战需求/L6·事件与MQ.md) 的「完整调用链路」节。

```text
TagService.createTag（@Transactional）
  → eventPublisher.publishEvent(TagChangedEvent.of("CREATED", ...))   ← ① 发事件（事务内）
  → 事务 COMMIT 成功
  → TagEventOutboxBridge.onTagChangedAfterCommit                      ← ② AFTER_COMMIT（回滚则不触发）
      → TagEventPublisher.publish(event)                              ← ③ 策略：Kafka / Local
          ├─ KafkaTagEventPublisher → send("l1-tag-events", key=tagId, json)  ← ④ 同 tagId 同分区有序
          │    → TagEventConsumer.onKafkaMessage（@KafkaListener）           ← ⑤ 幂等（eventId）+ 毒消息 → DLT
          └─ LocalTagEventPublisher（lite 降级）→ 直接调 consumer.handleEvent
```

**对照本课知识点**：

| L6 代码 | 本课知识点 |
|---|---|
| `TagChangedEvent`（record） | 事件类（任意 POJO） |
| `eventPublisher.publishEvent(...)` | 发布者（容器自动提供 ApplicationEventPublisher） |
| `TagEventOutboxBridge` 的 `@TransactionalEventListener(AFTER_COMMIT)` | 事务阶段监听（防幽灵消息） |
| `TagEventOutboxBridge` → `TagEventPublisher` | 事件 → MQ 串联 |

---

<a id="sp12-7"></a>
## 七、常见坑

```text
① 事务回滚却发了消息 → 用 @TransactionalEventListener(AFTER_COMMIT)（而不是 @EventListener）
② 监听器同步慢拖垮接口 → 加 @Async（或自定义 Multicaster 的 TaskExecutor）
③ 无事务方法里 @TransactionalEventListener 不触发 → fallbackExecution = true（或改 @EventListener）
④ 事件类继承 ApplicationEvent 太重 → Spring 4.2+ 任意 POJO 即可（推荐 record）
⑤ 同一事件多个监听器顺序不确定 → @Order
⑥ 期望事件跨进程/持久化 → ❌ 事件只在本进程；跨进程用 MQ
```

---

<a id="sp12-8"></a>
## 八、小结

```text
Spring 事件机制 = 进程内观察者模式（属于 Spring Framework，不是 Boot）：
  事件（POJO/record）+ publishEvent + @EventListener / @TransactionalEventListener
派发：ApplicationEventMulticaster → 同步执行（@Async 才异步）
事务后执行：@TransactionalEventListener(AFTER_COMMIT) → 回滚不发（防幽灵消息）
事件 vs MQ：进程内 vs 跨进程；常串联（事件 → 监听器 → MQ，L6 就是）
```
