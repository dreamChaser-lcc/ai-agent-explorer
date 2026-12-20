# SP1 · IoC 容器与 Bean 生命周期

> **课程**：Spring 基础实战 · 模块一（Spring Framework 核心）
> **已会**：构造器注入、`@Bean`/`@Component`、"申请书+外包工"模型（[J7·注解体系](../Java基础实战/J7·注解体系.md)）、场景⑧ 的 `LlmClientConfiguration` 实战（[⑧下游调用治理](../业务场景实战/⑧下游调用治理.md) §三）
> **本次**：容器启动到底做了什么、**Bean 生命周期五阶段**、作用域、多 bean 冲突（@Primary/@Qualifier）、**循环依赖与三级缓存**
> **对标**：廖雪峰 22.1「IoC 容器」
> **状态**：✅ 讲义完成（2026-10-21）

---

## 零、前置知识速查（复习专用 · 完整讲解见链接）

本课依赖的旧知识，核心结论在此**完整写明**；要深入再点链接。

### 速查 1 · "申请书 + 外包工"模型（来自 [J7·注解体系](../Java基础实战/J7·注解体系.md)）

- **注解 = 申请书**：`@Component`/`@Service`/`@Configuration` 都是在向 Spring 容器递交"我要成为一个 bean"的申请；
- **框架 = 执行者**：应用启动时 Spring 扫描所有申请书，创建对象（bean）并按需互相注入；
- **你从来不写 `new`**：依赖靠构造器参数"声明需要"，容器启动时自动塞进来。

### 速查 2 · AOP 审计切面（来自 [⑤AOP操作审计](../业务场景实战/⑤AOP操作审计.md)）

- 项目里有一个自定义注解 `@AuditLog` + 一个切面类 `AuditLogAspect`；
- 标了 `@AuditLog` 的方法被调用时，切面会**自动在方法前后**插入"记录谁、何时、改了什么"的审计日志——**业务方法代码里一行都不用写**；
- SP2 会讲这背后的原理（动态代理）。

### 速查 3 · 事务（来自 [②任务状态机](../业务场景实战/②任务状态机.md)）

- `@Transactional` 标在方法上：方法执行前开启数据库事务，正常返回则提交、抛异常则回滚；
- 场景②用它保证"任务状态 + 步骤 + 事件"要么全成功要么全回滚；
- SP4 会讲传播行为与失效场景。

### 速查 4 · 配置绑定（来自 [⑧下游调用治理](../业务场景实战/⑧下游调用治理.md) §十三 Q5）

- `@ConfigurationProperties(prefix = "app.llm")` 的 record：Spring 启动时把 yml 里 `app.llm.*` 的值按字段名填进对象；
- 键名支持松散绑定（`base-url` ↔ `baseUrl`）；yml 没写的 key 值为 null/0/false。

### 速查 5 · 全局异常处理（来自 [①统一API规范](../业务场景实战/①统一API规范.md)）

- `@RestControllerAdvice` 类里的 `@ExceptionHandler(XxxException.class)` 方法：全局兜底转换——任何 Controller 抛出该异常，自动转成统一的 JSON 错误响应（HTTP 状态码 + 错误体）。

---

## 一、IoC 是什么：从"自己 new"到"容器给你"

### 1.1 前端类比

| 前端世界 | Spring 世界 |
|---|---|
| Angular 的 `Injectable` + 构造器注入 | `@Component` + 构造器注入 |
| NestJS 的 Module/Provider | `@Configuration` + `@Bean` |
| Vuex/Pinia 的全局 store | singleton Bean |
| `new Component()` 手动实例化 | prototype Bean（每次获取都新建） |
| ES Module 循环 import | Bean 循环依赖（Spring 有三级缓存解法） |

### 1.2 控制反转的本质

```java
// 没有 IoC：类自己创建依赖——耦合死了，没法替换/测试
public class SummarizeResearchTool {
    private LlmClient client = new LangChain4jLlmClient();  // ← 写死
}

// 有 IoC：类只声明"我需要什么"，容器决定"给你哪个"
public class SummarizeResearchTool {
    private final LlmClient client;
    public SummarizeResearchTool(LlmClient client) { this.client = client; }  // ← 容器注入
}
```

**"控制"指的是"对象创建权的反转"**：从类自己 new，反转为容器创建再注入。收益三个：可替换（换 LangChain4j 实现上层零改）、可测试（注入 mock）、可管理（生命周期统一调度）。

---

## 二、容器启动流程：`refresh()` 五步简化版

`SpringApplication.run()` 最终调用 `AbstractApplicationContext.refresh()`。源码几十个步骤，抓住五个关键阶段即可：

```text
① 准备环境与环境属性            （读 application.yml、环境变量——SP6 详讲）
② 扫描并注册 BeanDefinition     （扫描 @Component/@Configuration，解析 @Bean 方法）
     ↓ 注意：这一步只是"登记申请书"，还没有实例化任何业务 Bean！
③ 注册 BeanPostProcessor        （生命周期回调的"监听员"先就位——所以要早于业务 Bean）
④ 【实例化所有 singleton Bean】  ← Bean 生命周期从这里开始（见第三节）
⑤ 发布启动完成事件 / ready      （ApplicationRunner 之类在这里执行）
```

**记住一个反直觉的点**：`@Component` 扫描 ≠ 立即创建对象。启动时先全部登记成 `BeanDefinition`（"申请书"），然后在第 ④ 阶段统一实例化。

**项目证据**（`logs/llm-search.log`）：

```text
16:39:45  LLM 使用【LangChain4j】实现：baseUrl=...    ← 这是 LlmClient bean 创建时打的日志（阶段④）
16:39:49  Started ResearchAgentApplication            ← 阶段⑤ 完成
```

两行日志相隔约 4 秒——这正是阶段④"批量实例化所有 singleton"的耗时。

---

## 三、Bean 生命周期五阶段（本课核心）

```text
① 实例化（Instantiation）        调构造器，对象诞生（但依赖可能还没注入完）
② 属性注入（Populate）           @Autowired / @Value 填充字段
③ 初始化（Initialization）       @PostConstruct → InitializingBean.afterPropertiesSet() → init-method
④ 使用中（In Use）               singleton 常驻容器，供所有调用方共享
⑤ 销毁（Destruction）            容器关闭：@PreDestroy → DisposableBean.destroy() → destroy-method
```

**三条规则**：

1. **顺序固定**：构造器 → 字段注入 → `@PostConstruct`。所以在构造器里**不要用**被 `@Value` 注入的字段（那时还是 null）——本项目的演示见 [`BeanLifecycleDemo`](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/config/BeanLifecycleDemo.java)（[网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/config/BeanLifecycleDemo.java)）：`@Value` 字段 `applicationName` 在构造器里打印为 `null`，`@PostConstruct` 里才有值。★ 更正：此前此处写的「场景⑧ `LlmProperties` 兜底判空」有误——[`LlmProperties`](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/config/LlmProperties.java) 是 `@ConfigurationProperties` **record（构造器绑定）**，不属于 `@Value` 字段注入；
2. **初始化回调三兄弟**（按序执行），常用 `@PostConstruct`（JSR-250 标准注解，与 Spring 解耦）；
3. **`@PreDestroy` 在容器正常关闭时触发**（Ctrl+C / kill -15），`kill -9` 不会。

### 3.1 动手实验（项目里已加演示 Bean：`BeanLifecycleDemo`）

启动后看日志：

```text
[SP1-生命周期] ① 实例化：构造器执行
[SP1-生命周期] ③ 初始化完成：@PostConstruct，applicationName=research-agent-backend
（应用运行中……）
Ctrl+C 关闭
[SP1-生命周期] ⑤ 销毁：@PreDestroy
```

**注意②去哪了**：演示 Bean 用的是构造器注入（ObjectMapper 直接在构造器参数里），所以"属性注入"和"实例化"合并发生。只有**字段注入**（`@Value` 直接标在字段上）才会表现为独立的第②步。

### 3.2 更贴身的类比：员工入职（2026-10-21 学员复习时补充）

> 学员反馈"生命周期还不是很理解"，这里用"员工入职到退休"的完整时间线重讲一遍。

```text
① 招聘（构造器 new）        —— 签了合同，但工牌/邮箱/权限都还没发
② 办入职手续（依赖注入）     —— HR 发工牌、开权限、配电脑（依赖到齐）
③ 入职培训（@PostConstruct）—— 此时才有全部资源，可以开始干活
④ 正式上班（业务方法）       —— 干了十年还是同一个你（单例，只创建一次）
⑤ 退休（@PreDestroy）        —— 公司关闭时统一办手续
```

**核心问题：为什么构造器里字段是 `null`？**

```java
public BeanLifecycleDemo() {
    log.info("applicationName = {}", applicationName);   // null ← 工牌还没发
}

@PostConstruct
void init() {
    log.info("applicationName = {}", applicationName);   // 有值 ← 手续办完了
}
```

**顺序是死的**（构造 → 注入 → @PostConstruct），不是"可选"的——这就是实验①日志里 `null` → `research-agent-backend` 的原因。

**IoC 与生命周期的关系**（一句话厘清）：

| 概念 | 回答的问题 |
|---|---|
| **IoC** | **谁来做**（容器，而不是你的代码 `new`） |
| **生命周期** | **按什么顺序做**（构造 → 注入 → @PostConstruct → 使用 → @PreDestroy） |

**三个最常见的误解**：

| 误解 | 真相 |
|---|---|
| "每个请求都会 new 一个 Service" | ❌ 单例 bean **只在启动时创建一次**，所有请求共用 |
| "`@PostConstruct` 每用一次就执行一次" | ❌ 只在 bean 创建后执行**一次**（prototype 才每次创建都执行） |
| "字段注入发生在构造器之前" | ❌ **构造器先执行**，注入在之后——这就是 null 的根因 |

### 3.3 前端类比

```text
React 组件：constructor → render → componentDidMount → … → componentWillUnmount
Spring Bean：构造器    → 注入  → @PostConstruct      → … → @PreDestroy
```

`componentDidMount` 里才敢安全用 props/state，正如 `@PostConstruct` 里才敢安全用注入的依赖。

---

### 3.4 构造器参数与 `@Autowired` 的真相（2026-10-21 学员追问）

以 [`BeanLifecycleDemo.java`](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/config/BeanLifecycleDemo.java) [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/config/BeanLifecycleDemo.java) 为例，它同时用了两种注入：

```java
private final ObjectMapper objectMapper;   // 构造器注入（参数）
@Value("${spring.application.name:research-agent-backend}")
private String applicationName;            // 字段注入（配置值）
```

#### ① ★★ 构造器参数的值从哪来（理解 IoC 的核心，2026-10-21 学员强调补讲）

> # ⚠️ 核心机制
>
> ## **构造器参数的值 = 从容器管理的"所有已注册 bean"中，按【类型】匹配到的那个实例**
>
> 如果它**还没被创建**，容器会**先创建它**（递归处理它自己的依赖），创建好后再传入。

**容器内部有两张表**：

| 表 | 内容 | 何时填 |
|---|---|---|
| `beanDefinitionMap`（注册表） | **定义**：类名、作用域、构造器依赖……（"图纸"） | 启动**扫描阶段** |
| `singletonObjects`（单例缓存） | **真正的对象实例** | **实例化阶段** |

**取值流程**：

```text
参数类型：ObjectMapper
   ↓
① 查 singletonObjects（已有实例？） → 有 → 直接传 ✔
   ↓ 没有
② 查 beanDefinitionMap（有定义？） → 有 → 【先创建它】（递归处理其依赖）→ 再传 ✔
                                  → 无 → ❌ NoSuchBeanDefinitionException
```

**"已注册的 bean"包含的全部来源**：

| 来源 | 例子 |
|---|---|
| `@Component` 家族扫描 | `@Service` / `@Repository` / `@Controller` |
| `@Bean` 方法 | `LlmClientConfiguration` 产出的 `LlmClient`、`LlmCallGuard` |
| **自动配置（starter）** | `ObjectMapper`、`DataSource`、`KafkaTemplate` |
| `@Import` / 手动注册 | 少见 |

**完整微观链路**（以 `BeanLifecycleDemo` 为例）：

```text
① 扫描：发现 @Component → 反射读构造器 → 需要 ObjectMapper
        → 写进 beanDefinitionMap
② 实例化：按类型找 ObjectMapper
         ├─ singletonObjects 有（Jackson 自动配置已建）→ 取出
         └─ 没有 → 按 beanDefinitionMap 先创建 → 再回来
③ new BeanLifecycleDemo(objectMapper实例)   ← 参数值就是这个实例
```

**失败分支**：一个都没有 → `NoSuchBeanDefinitionException`；有多个 → `NoUniqueBeanDefinitionException`（实验③）。

**这就是 IoC 的价值**：调用方只声明类型，不关心"谁创建、依赖什么、何时创建"——换来**可替换**（场景⑧ 三个 LlmClient 实现）、**可测试**（传 mock）、**可复用**（单例只建一次）。

#### ② `@Autowired` 是"声明"，不是"写入"

它只告诉容器"这个位置需要注入"，真正的赋值是容器用**反射**做的。

**本类没写 `@Autowired` 也正常工作**——因为 **Spring 4.3+ 单构造器可省略**。多构造器时才必须标出用哪个：

```java
@Autowired                                   // ← 指定用这个
public Foo(DependencyA a) { ... }

public Foo(DependencyA a, DependencyB b) { ... }   // 不参与注入
```

#### ③ 写入什么内容、定义在哪

| 问题 | 答案 |
|---|---|
| 写入什么 | **同类型 bean 的引用**（对象地址），不是字面值 |
| 写入方式 | 反射（构造器调用 / `Field.set` / setter） |
| 定义位置 | `org.springframework.beans.factory.annotation.Autowired` |
| 源码关键 | `@Target({CONSTRUCTOR, METHOD, PARAMETER, FIELD})` + **`@Retention(RUNTIME)`** |

`RUNTIME` 保留是前提——**注解必须在运行期还存在，容器才能反射读到**（J7「反射读标签」的又一次现身）。

#### ④ 两种注入的时机对比（`null` 的根源）

| | **构造器注入**（`objectMapper`） | **字段注入**（`@Value applicationName`） |
|---|---|---|
| 赋值时机 | **和 `new` 同时**（作为参数） | `new` **之后**（反射赋值） |
| 构造器里能用 | ✅ 可以 | ❌ `null` |
| `@PostConstruct` 里能用 | ✅ | ✅ |

#### ⑤ 完整时序

```text
① 扫描：反射读构造器 → 需要 ObjectMapper → 记进 BeanDefinition
② 实例化 + 构造器注入：找到 ObjectMapper → new BeanLifecycleDemo(它)
③ 字段注入：反射读 @Value → 从 Environment 取值 → 写入字段
④ @PostConstruct 回调
⑤ 运行 → @PreDestroy
```

#### ⑥ 前端类比：Angular 的 DI 与 Spring 几乎一样

```ts
@Injectable()                             // ≈ @Component
export class TaskService {
  constructor(private api: ApiService) {}  // ≈ 构造器注入，参数同样由容器传入
}
```

## 四、作用域：singleton 与 prototype

| 作用域 | 行为 | 前端类比 | 注意 |
|---|---|---|---|
| `singleton`（**默认**） | 整个容器一个实例 | Pinia store / 模块级单例 | 有状态的 Bean 要小心并发（我们所有 Service 都是单例，靠无状态设计保证安全） |
| `prototype` | 每次获取都新建 | `new Component()` | **容器只负责创建，不负责销毁回调**（用完即弃） |

**单例 + 无状态 = 线程安全**。检查项目里的 Service：`SummarizeResearchTool` 等全部只有 `final` 不可变依赖，没有可变实例字段——这就是为什么多线程（Kafka 消费者、HTTP 请求）可以并发调用而不用加锁。

 prototype 的坑：注入进 singleton 时只注入**一次**（之后不再新建）——需要动态获取要用 `ObjectProvider` 或 `@Lookup`（了解即可）。

---

## 五、多 Bean 冲突：`@Primary` 与 `@Qualifier`

**场景**：接口 `LlmClient` 有两个实现 bean 时，构造器注入 `LlmClient client` → 启动直接报错：

```text
NoUniqueBeanDefinitionException:
  expected a single bean but found 2: langChain4jLlmClient, httpClientLlmClient
```

**三种解法**：

| 解法 | 写法 | 适用 |
|---|---|---|
| `@Primary` | 标在其中一个 bean 上：默认选它 | "有一个默认实现，其余是特殊情况" |
| `@Qualifier("名字")` | 注入处指定：`@Qualifier("httpClientLlmClient")` | "这次我明确要某个实现" |
| 按名匹配 | **注入点名字（构造器参数名 / 字段名）= Bean 名** | 隐晦，不推荐 |

**"按名匹配"到底怎么匹配（2026-12-11 学员问）**：

```java
// 有两个同类型 Bean：httpClientLlmClient / langChain4jLlmClient
// 写法 A：构造器注入 → 看【参数名】
@Service
public class A {
    public A(ResearchLlmClient httpClientLlmClient) { ... }   // 参数名 = Bean 名 → 匹配
}

// 写法 B：字段注入 → 看【字段名】
@Service
public class B {
    @Autowired
    private ResearchLlmClient httpClientLlmClient;             // 字段名 = Bean 名 → 匹配
}
```

```text
★ 统一说法：让【注入点的名字】（构造器参数名 / 字段名）与【Bean 名】保持一致
★ 为什么容易对上：默认 Bean 名 = 类名首字母小写（如 TagService → tagService），
  字段/参数常写成同名小写 → 自然匹配
★ 前提：编译保留参数名（Spring Boot 的 maven 插件默认 -parameters）
★ 为什么不推荐：隐式依赖——名字一改就换实现或启动失败（编译不报错）；
  IDE 看不出依赖关系；新人看不懂为什么注入的是这个 → 显式 @Qualifier 更安全
```

### Bean 名是什么？区分大小写吗（2026-12-11 学员问）

```text
Bean 名 = Bean 在 Spring 容器里的唯一标识（类似 Map 的 key）
```

| 来源 | 默认 Bean 名 | 例子 |
|---|---|---|
| `@Component` / `@Service` / `@Repository` / `@Controller` 类 | **类名首字母小写** | `TagService` → `tagService` |
| `@Bean` 方法 | **方法名** | `@Bean public LlmClient llmClient()` → `llmClient` |

```text
显式指定：
  @Component("tagDomain")          → Bean 名 = tagDomain
  @Bean("myClient") / @Bean(name = "myClient")
作用：
  @Qualifier("名字") / 按名匹配 / applicationContext.getBean("名字") / 日志与 Actuator 显示
唯一性：同一容器里 Bean 名不能重复（否则报错或覆盖，spring.main.allow-bean-definition-overriding）
```

**大小写：区分（大小写敏感）**：

```text
httpClientLlmClient ≠ HttpClientLlmClient
按名匹配要求【完全一致】（含大小写）：字段 httpClientLlmClient ↔ Bean 名 httpClientLlmClient ✓
applicationContext.getBean("LLMClient") → 找不到 llmClient（默认名首字母小写）✗
```

```text
★ 特例：类名前两个字母都大写（如 HTTPClient）→ Introspector.decapitalize 不改名（保持 HTTPClient）
★ 前端类比：Bean 名 ≈ 容器 key（container.get('httpClientLlmClient')，key 区分大小写）
```

**四种解法归类**（3 种消歧 + 1 种绕开）：

| # | 解法 | 性质 |
|---|---|---|
| 1 | `@Primary` | 消歧（默认首选） |
| 2 | `@Qualifier("名")` | 消歧（显式指定） |
| 3 | **注入点名字 = Bean 名**（参数名/字段名） | 消歧（**隐式**，不推荐） |
| 4 | 工厂/条件装配 | **绕开**（不产生多 Bean） |

**项目现状**：我们用"配置条件选择"（[⑧下游调用治理](../业务场景实战/⑧下游调用治理.md) §三：`LlmClientConfiguration` 的单个 `@Bean llmClient(...)` 按 `llmProperties` 返回不同实现），避免了多 bean 冲突——第四种（工厂模式 + 条件装配）。四种思路对比着记。

---

### 5.1 Bean 注入的完整规则与查找流程（总览）

把前面的"按类型找、多 Bean 消歧、按名匹配"串成一条完整的执行流水线，Spring 每次往构造器/字段/方法参数里塞 Bean 时，内部（`DefaultListableBeanFactory.doResolveDependency`）都严格按以下 **4 步** 走：

```text
① 识别注入点
   · 构造器注入（单构造器可省 @Autowired；多构造器必须标 @Autowired 指定）
   · 字段 / Setter 注入（标 @Autowired 或 @Resource）
   · @Bean 方法参数（天然自动注入，无需写 @Autowired）
       ↓
② 特殊容器类型拦截（直接打包，绝不会触发"多 Bean 冲突"）
   · List<T>           → 收集全部 T 实现（按 @Order 排序）
   · Map<String, T>    → 收集全部 T 实现（key = Bean 名，value = 实例，策略模式神器）
   · Optional<T>       → 找不到不报错，返回 Optional.empty()
   · ObjectProvider<T> → 延迟/可选获取（如本项目 PreventRepeatSubmitAspect 注入 Redis）
       ↓（普通单对象 T）
③ 按类型（byType）检索候选 Bean（若标了 @Qualifier("名") 则先按名过滤）
   ├─ 命中 0 个：
   │    ├─ required = true（默认） → ❌ 抛 NoSuchBeanDefinitionException（启动失败）
   │    └─ required = false        → 注入 null
   ├─ 命中 1 个：
   │    └─ 直接取出实例（未创建则先递归实例化，见 3.4 / 第六节）✔
   └─ 命中 ≥ 2 个（进入消歧优先级链）：
        (1) @Primary       → 仅 1 个标了 @Primary 则胜出（多个 @Primary 直接报错）
        (2) @Priority      → 数值越小优先级越高
        (3) 按名兜底(byName)→ 注入点名（参数名/字段名）精确匹配 Bean 名（区分大小写）
        (4) 仍无法唯一确定  → ❌ 抛 NoUniqueBeanDefinitionException
```

#### ① `@Autowired` vs `@Resource` 查找规则对比（高频面试题）

| 维度 | `@Autowired`（Spring 原生） | `@Resource`（Jakarta 标准） |
|---|---|---|
| **默认匹配顺序** | **先 byType** → 多候选再 `@Primary` / `@Qualifier` / byName | 未指定 `name` 时：**先 byName（按字段名）→ 找不到再 byType**；显式指定 `name` 时只按名查 |
| **指定名称写法** | 配合 `@Qualifier("beanName")` | 直接 `@Resource(name = "beanName")` |
| **支持位置** | 构造器、字段、Setter、方法参数 | 字段、Setter（**不支持构造器注入**） |
| **找不到允许为空** | `@Autowired(required = false)` | 不支持 `required = false` |

#### ② 三种注入方式对比与工程推荐

| 注入方式 | 写法 | 优点 | 缺点 / 建议 |
|---|---|---|---|
| **构造器注入（首选）** | `public A(B b) { this.b = b; }` | 依赖可加 `final`（不可变）、单测可直接 `new A(mockB)`、循环依赖启动即暴露 | 构造器参数超过 5~6 个时说明类职责过重（该拆分了） |
| **Setter 注入** | `@Autowired public void setB(B b)` | 适合**可选依赖**或运行期可替换依赖 | 依赖不能加 `final`，可能忘记注入 |
| **字段注入（不推荐）** | `@Autowired private B b;` | 写起来少几行代码 | 无法 `final`、脱离 Spring 难单测、容易掩盖类依赖膨胀（Spring 官方已不推荐） |

#### ③ 本项目中的真实注入范例速查

- **单实现构造器注入**：`TagService(TagRepository, TagConverter, ApplicationEventPublisher)` → 单构造器省略 `@Autowired`，三个参数均按类型唯一命中。
- **可选依赖 `ObjectProvider`**：`PreventRepeatSubmitAspect` 注入 `ObjectProvider<StringRedisTemplate>` → 无 Redis 时 `getIfAvailable()` 安全返回 `null`，不阻断启动。
- **条件装配绕开多 Bean 冲突**：`IdempotencyStoreConfiguration` / `TagLockConfiguration` 通过 `@ConditionalOnProperty` + `@ConditionalOnMissingBean` 确保容器里始终只有 **1 个** 目标实现 Bean，上层只管按接口注入即可。

---

## 六、循环依赖与三级缓存（面试高频）

### 6.1 什么是循环依赖

```java
@Component class A { private final B b; A(B b){this.b=b;} }
@Component class B { private final A a; B(A a){this.a=a;} }
```

启动报错：`BeanCurrentlyInCreationException`——A 创建需要 B，B 创建需要 A，死锁。

### 6.2 三级缓存（Spring 的解法，仅限 singleton）

```text
一级缓存 singletonObjects        成品 Bean
二级缓存 earlySingletonObjects   半成品（已实例化、未完成注入）——早期引用（可能含提前生成的 AOP 代理）
三级缓存 singletonFactories      能生产半成品的工厂（ObjectFactory）
```

**三级缓存都用吗？为什么要三级而不是两级（2026-12-11 学员问）**：

```text
① 纯"解决循环依赖"：两级就够（A 的半成品放二级缓存 → B 能拿到）
② 三级缓存存在的真正原因：AOP 代理（@Transactional / @Async 等会生成代理）
   · 若 A 是代理对象，B 拿到的 A 必须是【代理】（否则事务/切面不生效——生命周期不一致）
   · 但代理应该"A 初始化完成后"再生成；只有在【出现循环依赖时】才需要提前生成
③ 三级缓存（singletonFactories）= "延迟决定要不要提前生成代理"的工厂：
   · 无循环依赖 → 工厂不触发，不提前生成代理
   · 有循环依赖 → B 要 A 时调用工厂 getEarlyBeanReference() → 必要时提前生成 A 的代理
     → 把"早期引用"放二级缓存 earlySingletonObjects → 返回给 B
④ 二级缓存 = 缓存"已生成的早期引用"（保证多次获取拿到同一个代理对象，避免重复生成）
```

```text
★ Spring 内部：三个缓存都参与（一级成品 / 二级早期引用 / 三级工厂）
★ 简化记忆：三级 = 工厂（能造半成品）；二级 = 半成品（早期引用）；一级 = 成品
★ 如果没有 AOP：三级工厂返回的就是原始半成品，放二级 → 效果等同"两级"
```

**能解的场景：字段 / setter 注入的循环依赖**（代码）：

```java
@Service
public class FieldA {
    @Autowired
    private FieldB fieldB;      // ① A 先 new 出来（无参构造）→ 对象已存在 → 再注入 B
}

@Service
public class FieldB {
    @Autowired
    private FieldA fieldA;      // ② B 注入 A 时，从三级缓存拿到 A 的半成品
}
// → 启动成功（"能跑" ≠ "该这么写"，见 6.4）
```

**流程**（字段/setter 注入时）：

```text
① 创建 A：new FieldA()（无参构造）→ 对象存在但依赖没注入
   → 把 A 的"工厂"放进三级缓存 singletonFactories
② A 注入 B：发现要创建 FieldB
   → new FieldB()（无参构造）
③ B 注入 A：从三级缓存拿到 A 的半成品（早期引用）→ B 完成 → 放一级缓存（成品）
④ 回到 A：注入 B（成品）→ A 完成 → 放一级缓存
```

前端类比：ES Module 循环 import 时，JS 也会先给出"占位导出"再填充——同一个思想：**先给半成品引用，事后再补全**。

### 6.3 为什么构造器注入的循环依赖无解

**代码（启动直接报错）**：

```java
@Service
public class CtorA {
    private final CtorB ctorB;
    public CtorA(CtorB ctorB) { this.ctorB = ctorB; }   // 创建 A 前，B 必须已存在
}

@Service
public class CtorB {
    private final CtorA ctorA;
    public CtorB(CtorA ctorA) { this.ctorA = ctorA; }   // 创建 B 前，A 必须已存在
}
// → BeanCurrentlyInCreationException：鸡生蛋蛋生鸡
```

构造器注入要求"创建 A 之前 B 必须就绪"，而三级缓存的解法是"先把半成品 A 给 B"——但半成品 A 还没诞生（构造器没执行完），无物可给。所以：**构造器注入的循环依赖，Spring 直接报错，这是提醒你重新设计**（通常意味着两个类职责纠缠，应抽出第三个类）。

**为什么不矛盾（对比表）**：

| | 字段/setter 注入 | 构造器注入 |
|---|---|---|
| 创建顺序 | **先 new（无参）→ 再注入** | **参数就绪才能 new** |
| 有没有半成品 | **有**（对象已存在、依赖未注入） | **没有**（构造器没跑完） |
| 三级缓存 | ✅ **能解** | ❌ **无物可给** → 报错 |
| Spring 行为 | 正常启动 | `BeanCurrentlyInCreationException` |

```text
★ 不是"有解 vs 无解"矛盾，而是"两种注入方式的创建时机不同"：
  字段注入 → 半成品先诞生 → 交给别人 → 事后补全
  构造器注入 → 没有半成品 → 根本没有"先给引用"的机会 → 无解（提醒重新设计）
```

### 6.4 实际建议

- 默认**构造器注入**（不可变、能及早暴露问题）；
- 出现循环依赖报错时，**先想设计是否该拆**，其次才是 `@Lazy` 注入打破环。

---

### 6.5 构造器循环依赖的四种解法（2026-10-21 学员追问）

**前提**：三级缓存只能救**字段/setter 注入**；构造器注入的死锁**没有框架解法**，只能改。

```java
@Component class A { private final B b; A(B b){this.b=b;} }
@Component class B { private final A a; B(A a){this.a=a;} }   // ❌ BeanCurrentlyInCreationException
```

#### 解法 ① 抽第三个类（★★★ 最推荐）

互相依赖通常意味着**共享一份职责**，把它独立出来：

```java
@Component class A { private final C c; A(C c){this.c=c;} }
@Component class B { private final C c; B(C c){this.c=c;} }
@Component class C { /* A、B 共享的那部分逻辑 */ }
```

> **环是设计问题的信号**，不是配置问题——看到环先问"这俩为什么会互相需要"。

#### 解法 ② `@Lazy` 一方（★★ 应急）

```java
@Component class A { private final B b; A(@Lazy B b){this.b=b;} }   // 只改这一处
```

**原理**：注入的是 B 的**代理占位**，真正创建 B 推迟到第一次调用方法时：

```text
创建 A → 拿 B 的代理（不真创建）→ A 成功
  → 首次调 b.xxx() → 此时 A 已存在 → 创建 B（能拿到 A）→ 成功
```

**代价**：延迟初始化、多一层代理、**环还在（只是绕过）**。

#### 解法 ③ 改成字段注入（★ 有效但不推荐）

```java
@Component class A { @Autowired private B b; }
@Component class B { @Autowired private A a; }
```

**原理**：字段注入允许"先 new、后补依赖"，A 的半成品先进三级缓存，创建 B 时能取到。
**代价**：失去 `final`、官方不推荐、环仍存在。

#### 解法 ④ 事件解耦（★★ 适合"双向通知"场景）

```java
// A 变更 → 发布事件 → B 监听；B 变更 → 发布事件 → A 监听
// 两者都只依赖 ApplicationEventPublisher，互不依赖
// 注：ApplicationEventPublisher / @EventListener 都属于 Spring Framework（spring-context），
//     不是 Spring Boot 的；容器自动提供，构造器注入即可
// → 系统讲解见 [SP12·Spring 事件机制](SP12·Spring事件机制.md)；
//   项目落地见 [L6·事件与MQ](../实战需求/L6·事件与MQ.md)
```

#### 对比表

| 方案 | 改动量 | 推荐度 | 代价 |
|---|---|---|---|
| **抽第三个类** | 中（改设计） | ★★★ | 无，结构更清晰 |
| `@Lazy` | 小（一个注解） | ★★ 应急 | 延迟初始化、代理、藏环 |
| 字段注入 | 小 | ★ 不推荐 | 失去不可变、官方不推荐 |
| 事件解耦 | 大 | ★★（双向通知） | 引入事件机制 |

#### 项目里的健康示范

我们的依赖链**严格单向**，所以从没踩过这个坑：

```text
LlmClientConfiguration → LlmClient → LlmCallGuard → LlmPlanGenerator → ResearchPlanningService
（每层只依赖下一层，没有任何回边）
```

## 七、动手实验清单（✅ 三实验全部实测 2026-10-21）

| 实验 | 验证什么 | 实测结果 |
|---|---|---|
| ① 生命周期五阶段 | 启动/关闭日志顺序（`BeanLifecycleDemo`） | ✅ **铁证**：①构造器时 `applicationName=null` → ③@PostConstruct 时=`research-agent-backend`（字段注入发生在构造器之后） |
| ② 构造器循环依赖 | 临时加 `CycleA`/`CycleB` 互注 | ✅ 报错原文：`cycleA ← cycleB ← Requested bean is currently in creation: Is there an unresolvable circular reference?`（Spring 还打印了循环链可视化） |
| ③ 多 bean 冲突 | 加第二个 `LlmClient` bean | ⭐ **意外发现（本课最大彩蛋）**：第一次**没报错**！因为 `@Bean` 方法名 `llmClient` 恰好等于注入参数名 `llmClient` → Spring 按"名字匹配"消解了歧义（§五表格"按名匹配"的活案例）。把参数名改成 `client` 后立即报错：`expected single matching bean but found 2: llmClient, httpClientLlmClient`；加 `@Primary` 恢复正常。实验后已恢复原状 |

**实验③的教训**：**多 bean 冲突可以被"名字巧合"掩盖**——生产里加了一个同名 bean 后系统"看起来正常"，实际依赖关系已经变了。排查这类问题用 `getBeanNamesForType(接口.class)` 或启动加 `--debug` 看条件报告。

### 7.1 本课实验文件清单

| 文件 | 作用 | 是否可删 |
|---|---|---|
| [`BeanLifecycleDemo.java`](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/config/BeanLifecycleDemo.java) [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/config/BeanLifecycleDemo.java) | 生命周期五阶段日志演示（构造器/@PostConstruct/@PreDestroy） | ✅ 可删（纯教学） |

> 实验②③ 的临时类（`CycleA`/`CycleB`、第二个 `LlmClient` bean）**已全部删除恢复**，不在代码库中。

---

## 八、项目关联地图

| 概念 | 项目位置（代码） | 讲解文档 |
|---|---|---|
| @Bean 配置类 | `LlmClientConfiguration`（场景⑧） | [⑧下游调用治理](../业务场景实战/⑧下游调用治理.md) §三 |
| 集合注入 | `ResearchToolRegistry(List<ResearchTool>)` | 本文档 §二 阶段④ |
| 条件装配 | `LlmClientConfiguration` 按 `clientImpl`/`simulated` 选择 | [⑧下游调用治理](../业务场景实战/⑧下游调用治理.md) §三 |
| 单例无状态 | 所有 Service/Tool（并发安全的根基） | 本文档 §四 |
| @ConfigurationProperties | `LlmProperties`（场景⑧ Q5） | [⑧下游调用治理](../业务场景实战/⑧下游调用治理.md) §十三 |

---

## 九、思考题（自查 + 参考答案）

1. 为什么 `@PostConstruct` 里可以安全用注入的依赖，而构造器里用字段注入的依赖会 NPE？<br>
   **参考答案**：生命周期顺序是"构造器 → 属性注入 → @PostConstruct"。构造器执行时字段注入还没发生（本次实验实测：构造器里 `applicationName=null`）；`@PostConstruct` 在属性注入**之后**，依赖已就绪，可以安全使用。**结论：构造器里只用构造器参数里的依赖，别用字段注入的值。**
2. 为什么我们的 Service 全是 singleton 却线程安全？如果往 Service 里加一个可变实例字段会发生什么？<br>
   **参考答案**：singleton 只保证"一个实例"，**不保证线程安全**——安全来自"**无状态**"（所有字段都是 final 的依赖，没有可变状态）。若加 `private int count`（可变实例字段），多个请求线程共享同一个实例 → 计数错乱/竞态，需要加锁或改为局部变量/`ThreadLocal`。
3. 两个 Bean 用构造器互相注入，Spring 能用三级缓存救活吗？为什么？<br>
   **参考答案**：**不能**。三级缓存的前提是"对象已经实例化完成（构造器执行完），只是依赖没注入"——它能提前暴露"半成品"。构造器注入要求创建 A **之前** B 必须就绪，而 B 又要求 A 就绪，连"半成品 A"都不存在，无物可暴露 → `BeanCurrentlyInCreationException`（本次实验实测）。正确做法是**重新设计**（抽第三个类），把循环依赖当设计信号。
4. `prototype` Bean 的 `@PreDestroy` 会执行吗？为什么？<br>
   **参考答案**：**不会**。容器只负责 prototype bean 的**创建**，不跟踪实例（创建后交给调用方），因此无法在容器关闭时回调销毁。需要清理时：调用方手动调用清理方法，或实现 `DisposableBean` 并自行触发。

---

## 十、现场排障实录（2026-10-21，验证实验①时连环踩三坑）

### 坑 1：启动报 `localhost:5432 refused`，Flyway 连 PostgreSQL——**但 dev 用的是 H2！**

**现象**：加演示 Bean 后启动失败，`FlywayInitializer` 连 `localhost:5432`（PG）被拒。

**排查**：`git diff` yml 无改动 → target/classes 的 dev yml 正常（flyway.enabled=false）→ 但日志有：

```text
[Nacos Config] Load config[dataId=research-agent-backend.yaml, group=DEFAULT_GROUP] success
```

**根因**：**Nacos 远程配置拉取成功了**——`research-agent-backend.yaml` 是当年"数据层进集群"课程留在配置中心的**集群版配置**（PG 数据源 + Flyway）。而 Spring 配置优先级：**远程配置 > 本地 yml**——它把本地 dev 的 H2 覆盖成了 PG（且 `localhost:5432` 在本地机器上根本没有 PG）。

**为什么以前没炸**：以前启动时 Nacos 经常连不上（`Fail to connect server, after trying 13 times`）→ 跳过远程配置 → 用本地 H2。**这次 Nacos 连通了**（虚拟机开着 + 代理的 `nonProxyHosts` 排除了内网 `192.168.*`）→ 远程配置生效 → 炸。

**修复**：本地启动禁用 Nacos 配置中心：

```powershell
-Dspring.cloud.nacos.config.enabled=false   # 已写入 start-dev.ps1
```

**这正是 SP6（配置优先级）的活教材**：远程配置 > 本地 yml > 默认值。

### 坑 2：修复后又报 `ApiExceptionHandler.class cannot be opened`

**根因**：应用运行中 `Stop-Process -Force` 强杀 → `target/classes` 里的 class 文件被截断损坏。

**修复**：`mvn clean compile` 重建。

### 坑 3：再修又报**测试代码编译失败**（4 个错误）

**根因**：场景⑥ 把 `Orchestrator` 的依赖从 `Executor` 换成 `Producer`、`createTask` 返回类型改成 `CreateTaskOutcome`——**主代码改了，测试没跟着改**。`spring-boot:run` 会执行到 test-compile 阶段，所以炸了。

**临时处理**：启动参数加 `-Dmaven.test.skip=true`（跳过测试编译与运行）。

**正式欠账**：→ **场景⑫ 测试体系开课时第一件事就是修它**——而且这本身就是"没有测试网"的最好证据：主代码改了两个月，测试早就编译不过了，却没有任何东西报警。

### 坑 4（连续两轮"杀进程"的教训）

**`Stop-Process -Force` 强杀 Java 时，如果正在编译/写文件，产物会损坏**——先等应用空闲，杀完最好 `clean`。杀进程是钝刀，会留烂摊子。

---

## 十一、本课问答记录（2026-10-21）

| # | 提问（原话） | 落档位置 |
|---|---|---|
| **Q1** | "bean 的生命周期我还不是很理解，还有 IoC，给我复习下" | 本文 §3.2「员工入职类比」——入职场时间线（招聘→办手续→培训→上班→退休）、IoC 与生命周期的分工（谁来做 / 按什么顺序）、三个常见误解（每请求 new / @PostConstruct 重复执行 / 注入早于构造器）；另配"自查三问"（构造器用依赖 → NPE；预热缓存写 @PostConstruct；prototype 的 @PreDestroy 不执行） |
| **Q2** | "构造函数里的参数是从哪里传入的？@Autowired 又是什么时候写入的、写入什么内容、从哪里定义的" | 本文 §3.4「构造器参数与 @Autowired 的真相」——容器在 `new` 时**作为参数传入**；`@Autowired` 是**声明**（非写入），单构造器可省略（Spring 4.3+）；写入的是**同类型 bean 的引用**；注解定义在 `org.springframework.beans.factory.annotation.Autowired`（`@Retention(RUNTIME)` → 反射可见） |
| **Q3** | "所以 IoC 构造函数的参数，是从 bean 里面查找的，如果 bean 不存在，会报错，是这个意思吗" | 本文 §3.4 ④/⑤ 的补充：**按类型查找**（非按名）；找不到时看"必需性"——默认报 `NoSuchBeanDefinitionException`，而 `Optional<Xxx>` / `ObjectProvider<Xxx>` / `@Autowired(required=false)` 注入空不报错（项目实例：`LlmCallGuard(LlmClient)` 必须存在；`GreetingDemoRunner(ObjectProvider<GreetingService>)` 可缺省）；另注意 `String` 等基础类型不是 bean，需用 `@Value` |
| **Q4** | "构造函数的参数从注册过 bean 里找，@Component/@Service 注册为 bean，所以会有 @Qualifier/@Primary，还有循环依赖，是这个意思吗" | 前半 ✅（bean 来源清单见下）；**后半需纠正**：多候选 → `@Primary`/`@Qualifier`（SP1 实验③）；**循环依赖的成因是"依赖成环"（A→B→A），与候选数量无关**（即使全容器只有 A、B 两个 bean 也爆炸）。另澄清"注册过 ≠ 已创建"——注册阶段只登记 BeanDefinition，实例化阶段按依赖排序（被依赖的先建），成环则排不出顺序。 |
| **Q5** | "构造器参数从哪来：容器在 new 时传进去的——这个回答不够正确，应该是所有已注册的 bean 吧？我知道是容器 new 时传入的，只是传入的值从哪来" | **学员指出讲解未答到点**（问的是"值从哪来"，答成了"何时传入"）。已在 §3.4 ① 重写为 **★★ 核心机制**：**值是"容器管理的所有已注册 bean 中，按类型匹配到的实例"**；容器两张表（`beanDefinitionMap` 图纸 / `singletonObjects` 实例）；**还没创建时容器先递归创建它再传入**；来源清单（@Component 家族 / @Bean / 自动配置 / @Import）。 |
| **Q6** | "`@Component class A { A(B b) }` / `@Component class B { B(A a) }` 这种循环依赖可以怎么解" | 本文 §6.5「构造器循环依赖的四种解法」——**三级缓存救不了构造器注入**，必须改：① **抽第三个类**（最推荐，环是设计信号）② `@Lazy` 一方（代理占位、延迟创建，应急）③ 改字段注入（三级缓存可救，不推荐）④ 事件解耦（双向通知场景）；附对比表与项目"单向依赖链"示范。 |

### 补充：bean 作用域 singleton / prototype（2026-10-27 课堂问答）

#### 一、两种核心作用域

| 作用域 | 行为 | 默认 |
|---|---|---|
| **singleton** | 整个容器只有一个实例，所有注入者共享同一个 | ✅ 默认 |
| **prototype** | 每次 getBean() 都新建一个实例 | |

（Web 环境另有 request / session / application，日常极少用）

#### 二、项目实测：@Scope = 0 处

```text
全项目所有 bean（32 @Component + 19 @Service + 4 @Repository + ...）
一个 @Scope 都没标 → 100% singleton
```

**为什么 singleton 够用**：bean 是【无状态】的——
Service/Controller 不把"某次请求的数据"存在字段里，数据全部走方法参数 →
多线程共享同一个实例也安全。

**反例（经典事故）**：如果 Service 写了 `private User currentUser;` 存"当前用户"
→ 并发下 A 请求的数据会被 B 看到 → 隐蔽事故。

#### 三、prototype 的两个大坑

1. **注入即定格**：singleton A 注入 prototype B → B 只注入一次，之后 A 用的
   永远是同一个 B（想要"每次新的"得用 `ObjectProvider<B>` 或 `@Lookup`）。
2. **容器不管销毁**：prototype 的 @PreDestroy 不会被 Spring 调用。

#### 四、决策

```text
无状态组件（99% 场景）→ singleton（默认，什么都不用标）
真有状态、每个使用者要独立副本 → 先考虑重新设计成无状态，
                                   确实需要再用 prototype + ObjectProvider
```

#### 五、一句话

```text
Spring bean 默认全是单例 → 所以"bean 必须无状态"是铁律
（本项目 0 处 @Scope 正是这个纪律的体现）
```

#### 六、多例 Bean 场景 + 能不能用多个单例变相 + 解法（2026-12-11 学员问）

**场景**：

```text
① 有状态、且【每个使用者要一份独立状态】的对象
   （一次任务/请求的上下文、任务处理器、状态机）
② 非线程安全、有可变字段的对象（不能单例共享）
③ "每次获取都需要全新对象"（本质 = 依赖容器的 new）
```

**"用多个单例变相形成"——不行**：

```text
多例 ≠ 多个单例：
  单例：启动时创建【固定一个】，所有人共享
  多例：每次【获取】时新建，数量动态
"多个单例" = 固定 N 个实例（仍共享）→ 解决不了"每次一个"
★ 单例可以有状态（AtomicLong/ConcurrentHashMap），但那是【全局共享】状态；
  多例要的是【按使用者隔离】的状态
```

**"按维度隔离状态"的替代方案（单例 + 隔离手段）**：

| 需求 | 方案 |
|---|---|
| 每请求一个状态 | **ThreadLocal**（单例 + ThreadLocal）——Web 请求一线程，常替代多例 |
| 按 ID 隔离 | 单例 + `ConcurrentHashMap<id, 状态>`（要清理，防泄漏） |
| 一次任务状态 | **方法内局部变量**（最简单最推荐——根本不用 Bean） |
| 会话状态 | `@SessionScope` / Redis |
| 对象复用 | **对象池**（HikariCP 等） |

**多例的"解法"（每次获取新实例）**：

| 解法 | 写法 | 说明 |
|---|---|---|
| **`ObjectProvider<T>`**（Spring 推荐） | `ObjectProvider<TaskContext> p; p.getObject()` | 每次新实例 |
| **`@Lookup`**（方法注入） | `@Lookup protected abstract TaskContext createContext();` | Spring 生成子类，每次新建 |
| **代理模式** | `@Scope(value="prototype", proxyMode=ScopedProxyMode.TARGET_CLASS)` | 注入代理，调用转发到新实例 |
| `ApplicationContext.getBean(Class)` | 每次 getBean 新实例 | 不推荐（强依赖容器） |
| JSR-330 `Provider<T>` | 类似 ObjectProvider | 可选 |

**销毁注意**：`@PreDestroy` 不会调（容器不保存引用）→ 手动清理（try-with-resources / close）。

**企业实践优先级**：

```text
方法局部变量 > ThreadLocal（请求级） > Map/Redis（跨请求） > 多例 Bean（最后考虑）
多例 Bean 不要直接注入单例（会变单例）——最经典的坑
```

**前端类比**：单例 ≈ 全局模块实例；多例 ≈ 每次 new；ObjectProvider ≈ 传工厂函数 `() => new X()`。

#### 七、企业项目里 Bean 会有状态吗（2026-12-11 学员问）

```text
结论：99% 的 Bean 是无状态的；"有状态"也存在，但必须【可控】（不可变 / 线程安全 / 隔离）
```

| 类型 | 例子 | 线程安全 | 企业常见度 |
|---|---|---|---|
| **无状态（主流）** | Controller / Service / Repository | ✅ 天然安全 | **99%** |
| **不可变状态** | `@ConfigurationProperties` record、ObjectMapper、RestTemplate | ✅ 只读 | 常见 |
| **线程安全共享状态** | `AtomicLong`、`ConcurrentHashMap`、`MeterRegistry`、Caffeine | ✅ 并发容器保证 | 监控/缓存 |
| **隔离状态** | `ThreadLocal`、`@RequestScope`、`@SessionScope` | ✅ 每请求/线程一份 | Web 场景 |
| **可变共享状态（危险）** | Service 里 `private User currentUser;` | ❌ 并发串数据 | **反模式** |
| **多例 Bean** | `@Scope("prototype")` | — | 少 |

**判断标准**：

```text
问："这个 Bean 的字段会不会被并发请求同时读写？"
  · 不会（无字段/只读字段）→ 无状态 ✓
  · 会（可写字段）→ 必须选：不可变 / 线程安全 / 隔离（ThreadLocal / RequestScope）
```

**真实事故（经典）**：

```java
@Service
public class OrderService {
    private User currentUser;   // ❌ 单例 + 可变字段 → A 请求写入，B 请求读走 A 的数据
}
```

**企业实践**：

```text
【规范】Controller/Service/Repository 默认无状态（Spring 默认单例成立的前提）
【有状态需求的正解】
  · 配置     → @ConfigurationProperties（record/不可变）
  · 计数监控 → AtomicLong / Micrometer MeterRegistry
  · 缓存     → ConcurrentHashMap / Caffeine / Redis
  · 请求上下文 → ThreadLocal / @RequestScope
  · 任务状态 → 方法局部变量（首选）/ 多例 Bean（少）
【同样要小心】static 字段 = 类级共享（同单例可变字段的坑）——常量没问题，可变 static 慎用
```

**前端类比**：单例 Bean 有状态 ≈ 模块级变量（let currentUser）；无状态 ≈ 纯函数；ThreadLocal ≈ 请求上下文。
