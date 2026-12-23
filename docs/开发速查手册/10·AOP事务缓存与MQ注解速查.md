# 10 · AOP、事务、缓存、事件与异步/MQ 注解全解

> **定位**：把 Spring 后端最硬核、参数最多、最容易踩坑的 **AOP 切面（5 种通知 + 切点表达式全语法）、`@Transactional` 全部 7 大属性与传播/隔离级别、Spring Cache 全套注解与 SpEL、事务后事件、异步定时与 Kafka/XXL-Job** 彻底拆全讲透。
> **返回总览**：[00 · 开发速查手册总索引](./00·总索引.md) ｜ **姐妹分册**：[09·Spring核心与Web校验](./09·Spring核心与Web校验注解速查.md) / [11·Lombok与持久层映射](./11·Lombok与持久层映射注解速查.md) / [12·安全/文档/测试](./12·安全文档与测试注解速查.md)
> **关联课程**：[SP2·AOP与动态代理](../Spring基础实战/SP2·AOP与动态代理.md) / [SP4·事务传播与失效场景](../Spring基础实战/SP4·事务传播与失效场景.md) / [L5·缓存](../实战需求/L5·缓存.md) / [L6·事件与MQ](../实战需求/L6·事件与MQ.md)

---

## 目录

- [一、Spring AOP 切面注解全解（5 种通知 + 切点表达式全语法）](#s10-1)
  - [1.1 AOP 全部注解与完整参数](#s10-1-1)
  - [1.2 切点表达式 6 大指示符（`execution` / `@annotation` / `within` 等）](#s10-1-2)
  - [1.3 5 种通知的执行顺序与 `ProceedingJoinPoint` 最小示例](#s10-1-3)
- [二、声明式事务 `@Transactional` 全部核心参数与失效红线](#s10-2)
  - [2.1 `@Transactional` 全属性明细表](#s10-2-1)
  - [2.2 7 种事务传播行为（`Propagation`）与 5 种隔离级别（`Isolation`）](#s10-2-2)
  - [2.3 ⚠️ 事务失效 6 大高频红线](#s10-2-3)
- [三、Spring Cache 缓存注解全解与 SpEL 语法](#s10-3)
  - [3.1 缓存全家桶注解与全部参数](#s10-3-1)
  - [3.2 缓存 SpEL 常用变量与最小代码示例](#s10-3-2)
- [四、Spring 事件、异步、定时任务与 Kafka / XXL-Job 注解](#s10-4)
  - [4.1 事件与异步定时注解全表](#s10-4-1)
  - [4.2 Kafka 与 XXL-Job 消费/调度注解](#s10-4-2)

---

<a id="s10-1"></a>
## 一、Spring AOP 切面注解全解（5 种通知 + 切点表达式全语法）

<a id="s10-1-1"></a>
### 1.1 AOP 全部注解与完整参数

| 注解 | 常用参数 | 作用与参数含义详解 | 项目实处（本地 · 网页版） |
|---|---|---|---|
| `@Aspect` | 无 | 声明当前类是一个切面（⚠️ **必须同时加 `@Component`** 才会被 Spring 扫描生效！） | [PreventRepeatSubmitAspect.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/idempotency/l1Tag/PreventRepeatSubmitAspect.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/idempotency/l1Tag/PreventRepeatSubmitAspect.java) |
| `@Pointcut` | `value`（切点表达式） | 抽离可复用的公共切点，标在空方法上，供多个通知引用方法名（如 `@Before("tagControllerMethods()")`） | — |
| **`@Around`** | `value`（切点表达式）、`argNames` | **功能最强的环绕通知**：包裹目标方法前后，可控制**是否放行**（`pjp.proceed()`）、**修改入参/返回值**、**统计耗时**、**吞掉或包装异常** | [TagSlowApiAspect.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/observability/l1Tag/TagSlowApiAspect.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/observability/l1Tag/TagSlowApiAspect.java) |
| **`@Before`** | `value`、`argNames` | **前置通知**：目标方法执行前运行（无法阻止执行，除非主动抛异常；常用于记录入参/鉴权预检） | — |
| **`@After`** | `value`、`argNames` | **最终后置通知（类似 `finally`）**：无论目标方法正常返回还是抛异常，**必定执行**（常用于清理 `ThreadLocal`） | — |
| **`@AfterReturning`** | `value`/`pointcut`、**`returning`**（绑定返回值的形参名） | **返回后通知**：仅目标方法**正常返回**时触发；通过 `returning = "res"` 拿到返回值记录审计日志 | — |
| **`@AfterThrowing`** | `value`/`pointcut`、**`throwing`**（绑定异常对象的形参名） | **异常通知**：仅目标方法**抛出异常**时触发；通过 `throwing = "ex"` 拿到异常上报监控/告警 | — |
| `@Order` | `value`（整数，越小越靠外层） | 多个切面拦截同一方法时决定**洋葱模型嵌套顺序**（外层先进、后出） | — |

<a id="s10-1-2"></a>
### 1.2 切点表达式 6 大指示符（怎么精准“选中”目标方法？）

切点表达式支持用 **`&&`（且）、`||`（或）、`!`（非）** 自由组合：

| 指示符 | 语法模板 | 真实示例与含义 | 推荐度 |
|---|---|---|---|
| **`@annotation(...)`** | `@annotation(全限定注解名)` 或 `@annotation(形参名)` | `@Around("@annotation(preventRepeatSubmit)")`<br>拦截**方法上标了该自定义注解**的方法（若写形参名，Spring 自动把注解对象注入方法参数，直接读注解属性！） | ⭐⭐⭐ **最推荐（解耦精准）** |
| **`execution(...)`** | `execution(修饰符? 返回值 包.类.方法(参数) 异常?)` | `execution(* com.aiexplorer..api.controller.l1Tag.*.*(..))`<br>说明：第一个 `*` = 任意返回值；`..` = 当前包及所有子包；`*(..)` = 任意方法名与任意参数 | ⭐⭐⭐ **按包/层批量拦截最常用** |
| **`within(...)`** | `within(包或类表达式)` | `within(com.aiexplorer..service..*)`<br>匹配指定包或类下的**所有方法**（颗粒度到类，不细到方法签名） | ⭐⭐ 常用 |
| **`@within(...)`** | `@within(全限定注解名)` | `@within(org.springframework.web.bind.annotation.RestController)`<br>匹配**类上标了指定注解**的所有方法 | ⭐⭐ 常用 |
| **`bean(...)`** | `bean(Spring Bean 名称通配)` | `bean(*Controller)`：匹配所有 Bean 名以 `Controller` 结尾的组件 | ⭐ 偶用 |
| **`args(...)`** | `args(参数类型列表)` | `args(java.util.UUID, ..)`：匹配第 1 个实参是 `UUID` 的方法（运行时动态匹配，开销略大） | ⭐ 少用 |

<a id="s10-1-3"></a>
### 1.3 5 种通知执行顺序与 `ProceedingJoinPoint` 最小示例

```text
正常链路：@Around(前) → @Before → 目标方法执行 → @AfterReturning → @After → @Around(后)
异常链路：@Around(前) → @Before → 目标方法抛异常 → @AfterThrowing  → @After → @Around(catch/finally)
```

```java
@Aspect
@Component
public class DemoAuditAspect {
    // ① 定义公共切点：按自定义注解精准选中（最推荐）
    @Pointcut("@annotation(com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag.PreventRepeatSubmit)")
    public void repeatSubmitPointcut() {}

    // ② 环绕通知：统计耗时 + 控制是否放行（形参直接绑定注解对象读取参数！）
    @Around("@annotation(anno)")
    public Object around(ProceedingJoinPoint pjp, PreventRepeatSubmit anno) throws Throwable {
        long start = System.currentTimeMillis();
        String methodName = pjp.getSignature().toShortString(); // 取类.方法名
        Object[] args = pjp.getArgs();                          // 取真实入参
        try {
            return pjp.proceed(); // ⚠️ 必须调用 proceed() 才会真正执行目标方法！不调 = 直接拦截
        } finally {
            log.info("{} 耗时 {}ms, 防重窗口 {}s", methodName, System.currentTimeMillis() - start, anno.windowSeconds());
        }
    }

    // ③ 仅正常返回时拿到返回值（returning 名字必须与形参 result 完全一致）
    @AfterReturning(pointcut = "repeatSubmitPointcut()", returning = "result")
    public void afterOk(JoinPoint jp, Object result) { ... }
}
```
> 项目源码：[PreventRepeatSubmitAspect.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/idempotency/l1Tag/PreventRepeatSubmitAspect.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/idempotency/l1Tag/PreventRepeatSubmitAspect.java)

---

<a id="s10-2"></a>
## 二、声明式事务 `@Transactional` 全部核心参数与失效红线

<a id="s10-2-1"></a>
### 2.1 `@Transactional` 全属性明细表

| 属性 | 类型 / 默认值 | 作用与实战建议 |
|---|---|---|
| **`rollbackFor`** | `Class<? extends Throwable>[]`（默认仅回滚 `RuntimeException` 与 `Error`） | **⚠️ 生产一律显式写 `rollbackFor = Exception.class`**，防止抛出受检异常（如 `IOException`）时不回滚！ |
| `noRollbackFor` | `Class<? extends Throwable>[]` | 指定某些异常抛出时**不要回滚** |
| **`propagation`** | `Propagation`（默认 `REQUIRED`） | 事务传播行为（方法 A 调方法 B 时事务怎么传递，见下表） |
| **`isolation`** | `Isolation`（默认 `DEFAULT`，跟随数据库） | 事务隔离级别（PG 默认 `READ_COMMITTED`，MySQL 默认 `REPEATABLE_READ`） |
| **`readOnly`** | `boolean`（默认 `false`） | 纯查询方法强烈建议设 `readOnly = true`：跳过 Hibernate 脏检查、支持读写分离路由到从库 |
| **`timeout`** | `int`（单位秒，默认 `-1` 不超时） | 防止慢 SQL 长事务拖垮数据库连接池（如 `timeout = 10`） |
| `transactionManager` | `String` | 多数据源项目中显式指定使用哪个事务管理器 Bean |

<a id="s10-2-2"></a>
### 2.2 7 种传播行为（`Propagation`）与 5 种隔离级别（`Isolation`）

| 传播行为 | 外层已有事务时 | 外层无事务时 | 典型业务场景 |
|---|---|---|---|
| **`REQUIRED`**（默认） | 加入外层事务（同生共死） | 新建事务 | 90% 的普通业务写操作 |
| **`REQUIRES_NEW`** | **挂起外层事务，另起一个全新独立事务** | 新建事务 | 记审计日志、发通知记录（外层业务回滚，日志仍要落库） |
| `NESTED` | 在外层事务内建 **Savepoint 保存点**（内层回滚不影响外层，但外层回滚会连带回滚内层） | 新建事务 | 批量导入部分失败降级（依赖 JDBC 支持保存点） |
| `SUPPORTS` | 加入外层事务 | 以非事务方式执行 | 既可单独查、也可参与外层事务的通用查询 |
| `NOT_SUPPORTED` | 挂起外层事务，以非事务运行 | 非事务运行 | 事务内夹杂远程 HTTP/大文件处理（防长事务占连接） |
| `MANDATORY` | 加入外层事务 | **直接抛异常** | 强制要求调用方必须先开启事务的底层方法 |
| `NEVER` | **直接抛异常** | 非事务运行 | 严禁在事务内执行的特殊操作 |

- **5 种隔离级别（`Isolation`）**：`DEFAULT`（用 DB 默认） / `READ_UNCOMMITTED`（读未提交，会脏读） / `READ_COMMITTED`（读已提交，PG/Oracle 默认，解决脏读） / `REPEATABLE_READ`（可重复读，MySQL InnoDB 默认，解决不可重复读） / `SERIALIZABLE`（串行化，性能最低）。

<a id="s10-2-3"></a>
### 2.3 ⚠️ 事务失效 6 大高频红线

1. **同类内部自调用（`this.innerMethod()`）**：绕过 Spring AOP 动态代理 → 失效；
2. **方法不是 `public`**：Spring 事务代理默认只拦截 `public` 方法；
3. **异常被 `try-catch` 吞掉且未重新抛出**：代理感知不到异常 → 正常提交；
4. **抛出了受检异常（`Exception`）却没配 `rollbackFor = Exception.class`**；
5. **新开线程（`@Async` / `new Thread`）**：数据库连接绑定在当前线程 `ThreadLocal`，子线程不在同一事务中；
6. **数据库引擎不支持事务**（如 MySQL 老表用了 MyISAM）。

---

<a id="s10-3"></a>
## 三、Spring Cache 缓存注解全解与 SpEL 语法

<a id="s10-3-1"></a>
### 3.1 缓存全家桶注解与全部参数

| 注解 | 常用参数 | 作用与关键细节 | 项目实处（本地 · 网页版） |
|---|---|---|---|
| `@EnableCaching` | `proxyTargetClass` | 标在配置类上启用 Spring Cache 注解拦截 | [TagCacheConfiguration.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/cache/l1Tag/TagCacheConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/cache/l1Tag/TagCacheConfiguration.java) |
| **`@Cacheable`** | `cacheNames`/`value`、`key`、`condition`、`unless`、`sync`、`cacheManager` | **查缓存 → 未命中查库 → 回填缓存**<br>• `condition`：执行**前**判断，为 `true` 才走缓存<br>• `unless`：执行**后**判断，为 `true` **不缓存**（如 `unless = "#result == null"`）<br>• `sync = true`：单机热点 Key 加同步锁防击穿（⚠️ 与自定义动态 `TtlFunction` 搭配时 `value` 恒为 `null`，见 L5 坑！） | [TagService.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagService.java) |
| **`@CachePut`** | `cacheNames`、`key`、`condition`、`unless` | **每次必执行方法**，并用最新返回值直接覆盖缓存（常用于新增/修改后主动刷新缓存） | — |
| **`@CacheEvict`** | `cacheNames`、`key`、`allEntries`、`beforeInvocation` | **删除缓存**（Cache-Aside 写后删缓存）：<br>• `allEntries = true`：清空该命名空间下所有 Key<br>• `beforeInvocation = false`（默认）：方法正常返回后才删；设为 `true` 即使方法抛异常也先删 | [TagService.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagService.java) |
| **`@Caching`** | `cacheable`、`put`、`evict`（数组） | **组合多个缓存操作**（比如改标签名时同时清理 `l1TagById` 和 `l1TagByName` 两个缓存空间） | [TagService.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagService.java) |
| `@CacheConfig` | `cacheNames`、`cacheManager` | 标在类上，为类内所有缓存方法声明公共 `cacheNames`，避免重复写 | — |

<a id="s10-3-2"></a>
### 3.2 缓存 SpEL 常用变量与最小代码示例

- `#id` / `#p0` / `#a0`：引用第 1 个方法参数（推荐按参数名 `#id`）；
- `#req.name`：引用对象参数的属性；
- `#result`：引用方法返回值（**仅能在 `unless` 和 `@CachePut` 的 `key` 中使用**，`@Cacheable` 的 `key` 在查库前算，不能用 `#result`）；
- `#root.methodName` / `#root.targetClass`：当前方法名与类名。

```java
@Cacheable(cacheNames = "l1TagById", key = "#id", condition = "#id != null", sync = true) // ① 防击穿读缓存
public TagVo getTagById(UUID id) { ... }

@Transactional(rollbackFor = Exception.class)
@Caching(evict = { // ② 更新后同时删掉按 ID 和按 Name 的两条缓存
        @CacheEvict(cacheNames = "l1TagById", key = "#id"),
        @CacheEvict(cacheNames = "l1TagByName", allEntries = true)
})
public TagVo updateTag(UUID id, UpdateTagRequestDto req) { ... }
```

---

<a id="s10-4"></a>
## 四、Spring 事件、异步、定时任务与 Kafka / XXL-Job 注解

<a id="s10-4-1"></a>
### 4.1 事件与异步定时注解全表

| 注解 | 常用参数 | 作用与参数详解 | 项目实处（本地 · 网页版） |
|---|---|---|---|
| `@EventListener` | `classes`、`condition`（SpEL） | 同步监听 Spring `ApplicationEvent`（在发布者同一线程与事务内执行） | — |
| **`@TransactionalEventListener`** | **`phase`**（4 种）、`fallbackExecution`（默认 `false`） | 绑定事务阶段触发：<br>• `AFTER_COMMIT`（默认，**最常用**：DB 提交成功后再发 MQ/邮件）<br>• `AFTER_ROLLBACK`（回滚后补偿）<br>• `AFTER_COMPLETION`（提交或回滚后均触发）<br>• `BEFORE_COMMIT`（提交前校验）<br>• `fallbackExecution = true`：无事务时也照常执行 | [TagEventOutboxBridge.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventOutboxBridge.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventOutboxBridge.java) |
| `@EnableAsync` / `@Async` | `value`（指定线程池 Bean 名） | 开启并异步执行方法（⚠️ 必须指定自定义有界线程池如 `@Async("taskExecutor")`，避免默认无限创建线程 OOM） | [AsyncExecutionConfiguration.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/config/AsyncExecutionConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/config/AsyncExecutionConfiguration.java) |
| `@EnableScheduling` / `@Scheduled` | `cron`、`fixedDelay`、`fixedRate`、`initialDelay`、`zone` | 单机定时任务：<br>• `fixedDelay`：上次**结束后**间隔 N 毫秒再跑（防重叠，推荐）<br>• `fixedRate`：上次**开始后**每隔 N 毫秒跑一次<br>• `cron`：6 位表达式 `秒 分 时 日 月 周`（如 `0 0 2 * * ?` 每天凌晨 2 点） | [RetentionCleanupJob.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/cleanup/RetentionCleanupJob.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/cleanup/RetentionCleanupJob.java) |

<a id="s10-4-2"></a>
### 4.2 Kafka 与 XXL-Job 消费/调度注解

| 注解 | 常用参数 | 作用与简明示例 | 项目实处（本地 · 网页版） |
|---|---|---|---|
| **`@KafkaListener`** | `topics`、`groupId`、`concurrency`、`containerFactory`、`autoStartup` | 消费 Kafka 消息；`concurrency = "3"` 开 3 个并发消费线程（不超过分区数） | [TagEventConsumer.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventConsumer.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventConsumer.java) |
| **`@RetryableTopic`** | `attempts`、`backoff`（`@Backoff(delay, multiplier)`）、`dltTopicSuffix`、`autoCreateTopics` | 声明式非阻塞重试 + 自动路由死信 Topic（`-dlt`），避免单条毒丸消息阻塞整个分区 | [TagEventConsumer.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventConsumer.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventConsumer.java) |
| `@DltHandler` | 无 | 与 `@RetryableTopic` 配对，处理最终落入死信队列的失败消息（写异常表 + 告警） | [TagEventConsumer.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventConsumer.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/messaging/l1Tag/TagEventConsumer.java) |
| `@XxlJob` | `value`（调度中心 JobHandler 名）、`init`、`destroy` | 分布式定时任务处理器（替代多实例下会重复执行的 `@Scheduled`，支持分片广播与失败重试） | 见 [T9·XXL-Job](../技术栈补齐实战/T9·XXL-Job分布式任务调度.md) |

**最小代码示例（事务后发 Kafka + 重试 3 次自动进死信）**：

```java
@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT) // ① 仅 DB 提交成功后发消息
public void onTagChanged(TagChangedEvent event) {
    tagEventPublisher.publish(event);
}

@RetryableTopic(attempts = "3", backoff = @Backoff(delay = 1000, multiplier = 2.0), dltTopicSuffix = "-dlt")
@KafkaListener(topics = "l1.tag.events", groupId = "l1-tag-event-group") // ② 失败按 1s→2s 重试，3 次均失败进 -dlt
public void consume(String payload) { ... }

@DltHandler // ③ 死信兜底记录与告警
public void handleDlt(String payload, @Header(KafkaHeaders.EXCEPTION_MESSAGE) String errorMsg) { ... }
```
