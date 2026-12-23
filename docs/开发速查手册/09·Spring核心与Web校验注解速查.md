# 09 · Spring Core / Boot 条件装配 / Web MVC 与校验注解速查

> **定位**：全面拆解 **Spring IoC 装配、Spring Boot 自动配置条件注解、Spring MVC 路由入参、全局异常处理与 Bean Validation 参数校验** 的全部常用参数、可选值、最小代码示例与项目源码直达入口。
> **返回总览**：[00 · 开发速查手册总索引](./00·总索引.md) ｜ **姐妹分册**：[10·AOP/事务/缓存/MQ](./10·AOP事务缓存与MQ注解速查.md) / [11·Lombok与持久层映射](./11·Lombok与持久层映射注解速查.md) / [12·安全/文档/测试](./12·安全文档与测试注解速查.md)
> **关联课程**：[SP1·IoC与Bean生命周期](../Spring基础实战/SP1·IoC容器与Bean生命周期.md) / [SB1·自动配置原理深入](../SpringBoot实战/SB1·自动配置原理深入.md) / [SP3·MVC请求处理全流程](../Spring基础实战/SP3·MVC请求处理全流程.md)

---

## 目录

- [一、Spring Core / IoC 与配置绑定注解](#s9-1)
  - [1.1 常用注解总览](#s9-1-1)
  - [1.2 重点深拆：`@ConfigurationProperties` vs `@Value` 与 `@Bean` 全参数](#s9-1-2)
- [二、Spring Boot 自动装配与 `@ConditionalOn*` 条件注解全家桶](#s9-2)
  - [2.1 条件注解全表](#s9-2-1)
  - [2.2 重点深拆：`@ConditionalOnProperty` 全参数与多态装配最小示例](#s9-2-2)
- [三、Spring Web / MVC 路由、入参与全局异常注解](#s9-3)
  - [3.1 路由与参数提取总览](#s9-3-1)
  - [3.2 重点深拆：`@RestControllerAdvice` + `@ExceptionHandler` 优先级](#s9-3-2)
- [四、Bean Validation 参数校验注解大全（`jakarta.validation`）](#s9-4)
  - [4.1 全部高频校验注解对照表](#s9-4-1)
  - [4.2 `@Valid` vs `@Validated` 分组校验最小示例](#s9-4-2)

---

<a id="s9-1"></a>
## 一、Spring Core / IoC 与配置绑定注解

<a id="s9-1-1"></a>
### 1.1 常用注解总览

| 注解 | 标在哪里 | 核心参数 | 作用与简明示例 | 项目实处（本地 · 网页版） |
|---|---|---|---|---|
| `@Component` | 类 | `value`（自定义 Bean 名） | 通用组件注册进 IoC 容器 | [JwtTokenProvider.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/JwtTokenProvider.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/JwtTokenProvider.java) |
| `@Service` | 类 | `value` | 业务服务层组件（语义标记，底层等价 `@Component`） | [TagService.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagService.java) |
| `@Repository` | 类 | `value` | 持久层组件，并自动将底层 JDBC/SQL 异常翻译为 Spring `DataAccessException` | [DatabaseIdempotencyStore.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/idempotency/l1Tag/DatabaseIdempotencyStore.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/idempotency/l1Tag/DatabaseIdempotencyStore.java) |
| `@RestController` | 类 | `value` | 组合 `@Controller + @ResponseBody`，方法返回值直接走 Jackson 序列化为 JSON | [AuthController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/AuthController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/AuthController.java) |
| `@Configuration` | 类 | `proxyBeanMethods`（默认 `true`） | 声明配置类；设为 `false`（Lite 模式）可跳过 CGLIB 代理提速，但方法互调不再保单例 | [SecurityConfiguration.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java) |
| `@Bean` | 配置类方法 | `name`、`initMethod`、`destroyMethod` | 将方法返回值注册为 Bean（装配第三方类、接口多态实现的标准姿势） | [SecurityConfiguration.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java) |
| `@Autowired` | 构造器/字段/方法 | `required`（默认 `true`） | 按类型注入依赖；**类只有一个构造器时可省略**（项目推荐构造器注入，便于单测） | [TagController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagController.java) |
| `@Qualifier` / `@Primary` | 参数/字段 / Bean 上 | `value`（Bean 名） | 同接口多个实现 Bean 时，`@Qualifier("beanA")` 精准选型；`@Primary` 指定默认首选 | [TagLockConfiguration.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/lock/l1Tag/TagLockConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/lock/l1Tag/TagLockConfiguration.java) |
| `@Scope` | 类 / `@Bean` | `value`：`singleton`（默认）/`prototype`/`request`/`session` | 控制 Bean 生命周期作用域（⚠️ 多实例 `prototype` 慎用，默认单例须无状态） | — |
| `@Lazy` | 类 / `@Bean` / 注入点 | `value`（默认 `true`） | 延迟到首次使用时再初始化（可用于打破非必要的启动耗时或临时缓解循环依赖） | — |
| `@Order` | 类 / `@Bean` | `value`（整数，越小越优先） | 控制同类型 `Filter` / `Advice` / `ApplicationRunner` 执行顺序（如 `Ordered.HIGHEST_PRECEDENCE`） | [SecurityExceptionHandler.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/SecurityExceptionHandler.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/SecurityExceptionHandler.java) |
| `@Profile` | 类 / `@Bean` | `"dev"`、`"!lite"` | 仅当指定 Spring Profile 激活（或未激活）时注册 Bean | — |
| `@PostConstruct` / `@PreDestroy` | 无参方法 | 无 | Bean 依赖注入完成后执行初始化 / 容器销毁前释放资源（`jakarta.annotation`） | — |

<a id="s9-1-2"></a>
### 1.2 重点深拆：`@ConfigurationProperties` vs `@Value`

| 对比维度 | `@Value("${app.lock.type:local}")` | `@ConfigurationProperties(prefix = "app.security")` |
|---|---|---|
| **适用场景** | 零星读取 1~2 个简单配置 | 批量读取一整组带层级/嵌套对象/List/Duration 的模块配置 |
| **宽松绑定（Relaxed Binding）** | ❌ 必须严格匹配大小写与横线 | ✅ 自动兼容 `access-token-ttl`、`accessTokenTtl`、`ACCESS_TOKEN_TTL` |
| **SpEL 表达式** | ✅ 支持 `#{T(java.lang.Math).random()}` | ❌ 不支持 SpEL，但支持 `@Validated` 对配置本身做启动校验 |
| **注册方式** | 标在任意 Bean 字段/构造器参数即可 | 配合 `@EnableConfigurationProperties(XxxProperties.class)` 或类上加 `@Component` |

**最小代码示例**：

```java
@ConfigurationProperties(prefix = "app.security") // ① 自动把 app.security.access-token-ttl 绑定到 Duration
public class SecurityProperties {
    private String jwtSecret;
    private Duration accessTokenTtl = Duration.ofMinutes(15); // 支持 15m / 900s 字符串自动转换
}

@Configuration
@EnableConfigurationProperties(SecurityProperties.class) // ② 注册属性 Bean
public class SecurityConfiguration {
    @Bean(name = "passwordEncoder") // ③ 自定义 Bean 名，返回第三方类实例
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
```
> 项目源码：[SecurityProperties.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityProperties.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityProperties.java)

---

<a id="s9-2"></a>
## 二、Spring Boot 自动装配与 `@ConditionalOn*` 条件注解全家桶

<a id="s9-2-1"></a>
### 2.1 条件注解全表

| 注解 | 常用参数 | 何时生效（装配条件） | 项目实处（本地 · 网页版） |
|---|---|---|---|
| `@SpringBootApplication` | `scanBasePackages`、`exclude` | 组合 `@SpringBootConfiguration + @EnableAutoConfiguration + @ComponentScan` | [ResearchAgentApplication.java](../../backend/src/main/java/com/aiexplorer/researchagent/ResearchAgentApplication.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/ResearchAgentApplication.java) |
| `@AutoConfiguration` | `before`、`after`、`beforeName`、`afterName` | Spring Boot 3 Starter 自动配置类（需在 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` 注册） | [TagModuleAutoConfiguration.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/starter/l1Tag/TagModuleAutoConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/starter/l1Tag/TagModuleAutoConfiguration.java) |
| `@ConditionalOnProperty` | `prefix`、`name`/`value`、`havingValue`、`matchIfMissing` | 配置文件中指定项等于 `havingValue`（或未配置且 `matchIfMissing=true`）时生效 | [TagLockConfiguration.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/lock/l1Tag/TagLockConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/lock/l1Tag/TagLockConfiguration.java) |
| `@ConditionalOnBean` | `value`（Class）、`name`（Bean 名） | 容器中**已存在**指定 Bean 时才生效（如先有 `StringRedisTemplate` 再装 Redis 实现） | [SecurityConfiguration.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java) |
| `@ConditionalOnMissingBean` | `value`（Class）、`name` | 容器中**不存在**指定 Bean 时作为默认兜底（允许业务方自定义覆盖） | [SecurityConfiguration.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java) |
| `@ConditionalOnClass` / `@ConditionalOnMissingClass` | `value`（Class）/ 全限定类名字符串 | Classpath 存在（或缺失）某个依赖 Jar 中的类时才生效 | [TagModuleAutoConfiguration.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/starter/l1Tag/TagModuleAutoConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/starter/l1Tag/TagModuleAutoConfiguration.java) |
| `@ConditionalOnWebApplication` | `type`：`SERVLET` / `REACTIVE` | 仅在 Servlet MVC（或 WebFlux 响应式）应用中生效 | — |
| `@ConditionalOnExpression` | SpEL 字符串 | 复杂组合逻辑判断，如 `"${app.a:false} and !'${app.b}'.isEmpty()"` | — |

<a id="s9-2-2"></a>
### 2.2 重点深拆：`@ConditionalOnProperty` 全参数与多态装配避坑

| 参数 | 含义 | 踩坑说明 |
|---|---|---|
| `prefix` | 配置前缀（如 `"app.tag"`） | 与 `name` 拼接成完整键 `app.tag.enabled` |
| `name` / `value` | 配置项名（支持数组同时校验多个键） | 不可同时填写 `name` 和 `value` |
| `havingValue` | 期望值（如 `"true"`、`"redisson"`） | 不填时：只要配置存在且**不等于 `"false"`** 就匹配 |
| `matchIfMissing` | 配置未写时是否默认匹配（默认 `false`） | 做“默认开启、可手动关闭”的模块开关时务必设 `true` |

> ⚠️ **经典避坑（本项目 L4 实测踩过）**：`@ConditionalOnMissingBean` **绝对不要直接标在 `@Component` 类上**（类扫描顺序不可控，可能导致兜底实现抢先注册），正确姿势是统一写在 `@Configuration` 的 `@Bean` 方法里！

**最小代码示例（同一接口按环境自动切换 Redis / 内存实现）**：

```java
@Bean
@ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true", matchIfMissing = true)
@ConditionalOnBean(StringRedisTemplate.class) // ① 有 Redis 时优先装分布式黑名单
public TokenRevocationStore redisTokenRevocationStore(StringRedisTemplate template) {
    return new RedisTokenRevocationStore(template);
}

@Bean
@ConditionalOnMissingBean(TokenRevocationStore.class) // ② 无 Redis（如 lite 单测）自动降级内存版
public TokenRevocationStore inMemoryTokenRevocationStore() {
    return new InMemoryTokenRevocationStore();
}
```
> 项目源码：[SecurityConfiguration.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java)

---

<a id="s9-3"></a>
## 三、Spring Web / MVC 路由、入参与全局异常注解

<a id="s9-3-1"></a>
### 3.1 路由与参数提取总览

| 注解 | 常用参数 | 作用与简明示例 | 项目实处（本地 · 网页版） |
|---|---|---|---|
| `@RequestMapping` | `value`/`path`、`method`、`consumes`、`produces` | 声明公共路径前缀或限制请求/响应媒体类型 | [TagController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagController.java) |
| `@GetMapping` / `@PostMapping` / `@PutMapping` / `@DeleteMapping` / `@PatchMapping` | `value`、`produces` | 对应 HTTP 动词的快捷路由；SSE 流式接口可加 `produces = MediaType.TEXT_EVENT_STREAM_VALUE` | [SecureNoteController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/SecureNoteController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/SecureNoteController.java) |
| `@PathVariable` | `value`/`name`、`required` | 提取 URL 路径占位符，如 `/notes/{id}` → `@PathVariable UUID id` | [SecureNoteController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/SecureNoteController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/SecureNoteController.java) |
| `@RequestParam` | `value`、`required`、`defaultValue` | 提取 Query 参数（`?page=1&size=20`）或表单字段 | [TagController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagController.java) |
| `@RequestBody` | `required`（默认 `true`） | 读取 HTTP Body 并反序列化为 Java DTO；可选 Body 可配 `required = false` | [AuthController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/AuthController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/AuthController.java) |
| `@RequestHeader` | `value`、`required`、`defaultValue` | 提取自定义请求头，如 `@RequestHeader(value = "Idempotency-Key", required = false)` | [TagController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagController.java) |
| `@ResponseStatus` | `value`/`code`（`HttpStatus`）、`reason` | 指定方法或异常类默认返回的 HTTP 状态码（如 `HttpStatus.CREATED`） | — |
| `@CrossOrigin` | `origins`、`allowedHeaders`、`methods`、`allowCredentials` | 接口或类级临时跨域配置（生产推荐统一在 `WebMvcConfigurer` 或 Nginx/网关配置） | — |

<a id="s9-3-2"></a>
### 3.2 重点深拆：`@RestControllerAdvice` + `@ExceptionHandler`

- **`@RestControllerAdvice` 常用作用域参数**（不填则拦截全局所有 Controller）：
  - `basePackages = "com.aiexplorer...security"`：只拦截指定包下的 Controller（本项目各业务域解耦推荐做法）；
  - `assignableTypes = {TagController.class}`：只拦截指定类；
  - 配合 **`@Order(Ordered.HIGHEST_PRECEDENCE)`**：保证模块专用处理器优先于全局兜底 `ApiExceptionHandler` 生效（例如防止 Spring Security 403 `AccessDeniedException` 被全局 `Exception.class` 吞成 500）。

**最小代码示例**：

```java
@Order(Ordered.HIGHEST_PRECEDENCE) // ① 优先级高于全局兜底处理器
@RestControllerAdvice(basePackages = "com.aiexplorer.researchagent.api.controller.security")
public class SecurityExceptionHandler {
    @ExceptionHandler(AccessDeniedException.class) // ② 显式接住 403，避免被全局 Exception 吞成 500
    public ResponseEntity<ApiError> handleDenied(AccessDeniedException ex, HttpServletRequest req) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiError.of(ErrorCode.FORBIDDEN, ex.getMessage(), req.getRequestURI()));
    }
}
```
> 项目源码：[SecurityExceptionHandler.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/SecurityExceptionHandler.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/SecurityExceptionHandler.java)

---

<a id="s9-4"></a>
## 四、Bean Validation 参数校验注解大全（`jakarta.validation`）

<a id="s9-4-1"></a>
### 4.1 全部高频校验注解对照表

| 注解 | 适用类型 | 常用参数 | 校验规则与示例 |
|---|---|---|---|
| `@NotNull` | 任意引用类型 | `message`、`groups` | 不能为 `null`（允许 `""` 和空集合） |
| `@NotEmpty` | `String` / 集合 / Map / 数组 | `message`、`groups` | 不能为 `null` 且长度/元素数 > 0（⚠️ 允许纯空格 `"   "`） |
| `@NotBlank` | 仅 `String` | `message`、`groups` | 不能为 `null` 且 `trim()` 后长度 > 0（**字符串必填首选**） |
| `@Size` | `String` / 集合 / Map / 数组 | `min`、`max`、`message` | 长度/元素数在 `[min, max]` 之间，如 `@Size(min = 6, max = 64)` |
| `@Min` / `@Max` | 整数类型（`int`/`long`） | `value`、`message` | 数值上下限，如 `@Min(1) @Max(100)` |
| `@DecimalMin` / `@DecimalMax` | `BigDecimal` / 数值 / 字符串 | `value`、`inclusive`（是否含边界） | 金额/高精度小数范围校验，如 `@DecimalMin(value = "0.01", inclusive = true)` |
| `@Positive` / `@PositiveOrZero` | 数值类型 | `message` | 必须严格大于 0 / 大于等于 0 |
| `@Pattern` | `String` | `regexp`、`message` | 正则匹配，如 `@Pattern(regexp = "^1[3-9]\\d{9}$", message = "手机号格式错误")` |
| `@Email` | `String` | `regexp`、`message` | 邮箱格式校验 |
| `@Past` / `@Future` | 日期时间类型 | `message` | 必须是过去时间 / 未来时间（如定时发送时间必须 `@Future`） |
| `@Valid` | 方法参数 / **嵌套子对象字段** | 无 | 触发级联校验（DTO 内嵌套子对象或 `List<Item>` 时，字段上也必须加 `@Valid` 才会递归校验！） |

<a id="s9-4-2"></a>
### 4.2 `@Valid` vs `@Validated` 分组校验最小示例

| 对比维度 | `@Valid`（Jakarta 标准） | `@Validated`（Spring 扩展） |
|---|---|---|
| **级联校验嵌套属性** | ✅ 支持标在字段上递归校验子对象 | ❌ 不能标在成员字段上 |
| **分组校验（新增 vs 更新）** | ❌ 不支持 | ✅ 支持 `@Validated(CreateGroup.class)` |
| **Service 方法参数校验** | ❌ 单独标不生效 | ✅ 标在 Service 类上即可校验 `@NotNull` 方法入参 |

```java
// 定义两个空接口作为校验分组
public interface CreateGroup {}
public interface UpdateGroup {}

public record TagForm(
        @NotNull(groups = UpdateGroup.class, message = "更新时必须传 id") UUID id, // ① 仅更新组校验
        @NotBlank(groups = {CreateGroup.class, UpdateGroup.class}) @Size(max = 32) String name,
        @Valid List<SubItem> items) {} // ② 嵌套集合字段加 @Valid 才会校验子项

@PutMapping
public void update(@Validated(UpdateGroup.class) @RequestBody TagForm form) { ... } // ③ 激活更新组
```
> 项目源码参考：[AuthController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/AuthController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/security/AuthController.java)
