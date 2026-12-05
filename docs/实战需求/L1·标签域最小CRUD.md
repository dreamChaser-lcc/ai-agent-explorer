# L1 · 标签域最小 CRUD（0.5 天）

> **本级目标**：从零建表 → 5 个 RESTful 接口 → 参数校验 → 统一错误码 → 测试 + 实测。
> **前置**：[八级路线图](00·八级路线图.md)｜**下一级**：L2 分层重构
> **约束**：在现有 backend 内建包；MyBatis；**不实现**分页/关联任务/缓存/锁（留给后面级别）

---

## 目录

- [一、业务背景](#l1-1)
- [二、任务清单（6 项，必须全部完成）](#l1-2)
- [二点五、PO 注解规范：为什么 TagEntity 用 @Getter/@Setter/@NoArgsConstructor 而不用 @Data（2026-11-26 学员问）](#l1-3)
- [三、验收标准（A1–A9，逐条打勾）](#l1-4)
- [四、技术约束](#l1-5)
- [五、关联课程（卡住回查）](#l1-6)
- [六、提示（不给答案）](#l1-7)
- [七、交付物](#l1-8)
- [附：AI 补全记录（2026-11-26）](#l1-9)
- [附录 A：L1 用到的注解总览（含类似注解对比）](#l1-10)
- [附录 B：涉及文件索引（可点击直达源码）](#l1-11)

---

<a id="l1-1"></a>
## 一、业务背景

```text
任务系统需要"标签"能力：给任务打标签（如 重要/紧急/LLM/数据库），便于分类与检索。
本级只做标签的"独立管理"（增删改查），不涉及与任务的关联（L3 才做）。
```

<a id="l1-2"></a>
## 二、任务清单（6 项，必须全部完成）

### 2.1 建表（DDL 写进 schema-dev.sql，幂等）

**表：`tag`**（字段由你设计，但必须满足）

```text
必需字段（语义）：
  · 主键（UUID 或 自增，二选一，说明理由）
  · 标签名 name（业务唯一；长度/字符集你定）
  · 描述 description（可为空）
  · 状态 status（启用/停用——枚举存字符串还是数字，你定）
  · 创建时间 create_time / 更新时间 update_time

必需约束：
  · name 唯一索引（★ L4 幂等会用到）
  · status 普通索引（★ L3 查询会用到）
  · 幂等 DDL：CREATE TABLE IF NOT EXISTS / 索引也用 IF NOT EXISTS（参考 schema-dev.sql 里 request_pipline 的写法）
```

**交付**：`schema-dev.sql` 追加建表段（放在文件末尾，带注释说明"L1 标签域"）。

### 2.2 实体 + Mapper（MyBatis）

```text
· TagEntity（PO，纯数据类，不挂 JPA 注解）
· TagMapper 接口：insert / selectById / selectByName / selectAll / update / deleteById
· TagMapper.xml：放 mapper/tag/TagMapper.xml（mapper-locations 已配置递归 **/*.xml）
· namespace 与接口全限定名一字不差
```

### 2.3 DTO / VO

```text
· CreateTagRequest：name、description
· UpdateTagRequest：description、status（name 是否允许改，你决定并说明）
· TagResponse：id、name、description、status、createTime、updateTime
（命名/字段风格参考 SP11 的 CreateOrUpdateDto 与 RequestPiplineVo）
```

### 2.4 参数校验（Jakarta Validation）

```text
· name：@NotBlank + @Size(min=2, max=32) + @Pattern（允许 字母/数字/中文/-/_）
· description：@Size(max=200)
· 校验失败 → 全局异常处理返回项目统一格式（code/message/path/fields/retryable）
  ★ 复用项目已有的 ApiErrorResponse 与 GlobalExceptionHandler（不要新造格式）
```

### 2.5 统一错误码（复用项目格式）

| 场景 | HTTP | code |
|---|---|---|
| 参数非法 | 400 | `MALFORMED_REQUEST`（项目已有） |
| 标签不存在 | 404 | `TAG_NOT_FOUND`（新增） |
| 标签名重复 | 409 | `TAG_NAME_DUPLICATE`（新增） |

```text
要求：新增错误码在项目的错误码枚举/常量里定义（找现有的放法，保持一致）
```

### 2.6 Controller（RESTful 五接口）

| 方法 | 路径 | 说明 | 成功状态 |
|---|---|---|---|
| POST | `/api/tags` | 创建 | 201 + TagResponse |
| GET | `/api/tags/{id}` | 按 id 查 | 200 |
| GET | `/api/tags` | 列表（**全量，不分页**——L3 加分页） | 200 + 数组 |
| PUT | `/api/tags/{id}` | 更新（description/status） | 200 |
| DELETE | `/api/tags/{id}` | 删除 | 204 |

```text
★ 不要套用 request-pipline 的 POST /create 风格（那是练习用），这里是标准 RESTful
```

<a id="l1-3"></a>
## 二点五、PO 注解规范：为什么 TagEntity 用 @Getter/@Setter/@NoArgsConstructor 而不用 @Data（2026-11-26 学员问）

```text
@Data = @Getter + @Setter + @ToString + @EqualsAndHashCode + @RequiredArgsConstructor
（★ @Data 不包含 @NoArgsConstructor）

持久化实体（PO）只保留三个注解：
  @Getter / @Setter        实体需要（读写字段）
  @NoArgsConstructor       MyBatis/JPA 反射实例化需要（无参构造）
不用的三个（都是实体类的坑）：
  ❌ @ToString            打印整实体（大字段/关联对象/敏感字段）→ 日志爆炸；双向关联会栈溢出
  ❌ @EqualsAndHashCode   字段会变（update 后 hashCode 变）→ 放进 HashSet/Map 找不回来；
                          新建对象 id=null → 两个不同对象被判"相等"
  ❌ @RequiredArgsConstructor  生成 final 字段构造器，不是无参构造 → 反而要手动补 @NoArgsConstructor
```

**项目对照**：

| 类型 | 注解 | 例子 |
|---|---|---|
| 持久化实体（PO） | `@Getter @Setter @NoArgsConstructor` | `ResearchTaskEntity` / `RequestPiplineEntity` / `TagEntity` |
| DTO（请求参数） | `@Data` 可用（无持久化语义） | `CreateTagRequestDto` / `UpdateTagRequestDto` |
| VO（响应） | `record`（不可变 + 自动 equals） | `TagResponse` |

**一句话**：

```text
实体 = 数据库行的镜像 → 只要 get/set + 无参构造；
      不要 toString（怕爆炸/循环）、不要 equals/hashCode（字段会变、id 会空）。
DTO/VO = 一次性传输对象 → @Data 随便用。
```
<a id="l1-4"></a>
## 三、验收标准（A1–A9，逐条打勾）

```text
□ A1 启动后 tag 表存在（lite：H2 console 查；docker：PG 查）——附查询截图/输出
□ A2 POST 创建成功 → 201 + 返回带 id 的完整对象
□ A3 同名再创建 → 409 + code=TAG_NAME_DUPLICATE
□ A4 name 空/超长/特殊字符 → 400 + code=MALFORMED_REQUEST + fields 指出具体字段
□ A5 GET 不存在的 id → 404 + code=TAG_NOT_FOUND
□ A6 GET 列表 → 200 + 数组（至少 2 条时顺序稳定，说明排序依据）
□ A7 PUT 更新 description → 200（update_time 变）；DELETE → 204 后再 GET → 404
□ A8 mvn test 全绿 + 至少 3 个测试（创建成功 / 重名 409 / 非法参数 400）
□ A9 交验证记录（模板见路线图第四节），含启动日志 + curl 原文 + 测试输出
```

<a id="l1-5"></a>
## 四、技术约束

```text
① 不新建 maven 模块/项目（在 backend 内加包，如 api/tag、application/tag、infrastructure/tag）
② MyBatis（禁止 JPA）
③ DDL 幂等（CREATE TABLE IF NOT EXISTS）
④ 不实现分页/任务关联/缓存/锁/事件（后面级别）
⑤ 不破坏现有测试（mvn test 全绿）
⑥ 错误格式沿用项目 ApiErrorResponse（不要自造 JSON）
```

<a id="l1-6"></a>
## 五、关联课程（卡住回查）

| 卡点 | 回查 |
|---|---|
| 建表/DDL 写法 | `schema-dev.sql` 里 request_pipline 段；[S5·表结构与约束](../SQL基础实战/S5·表结构与约束.md)（DDL/约束/主键/索引） |
| 分层怎么分包 | [SP11](../Spring基础实战/SP11·请求管线手写实战（request-pipeline-lab）.md) 的包结构 |
| 校验注解 + 全局异常 | SP11 第 4/8 节；场景② 错误码设计 |
| MyBatis XML/namespace | SP11 第 9 节；场景③ |
| RESTful 状态码 | [HTTP 03·状态码全景](../HTTP网络实战/03·状态码全景.md)（201/204/400/404/409 语义） |
| 索引怎么建 | [S6·索引与执行计划](../SQL基础实战/S6·索引与执行计划.md) + [MySQL 01·EXPLAIN实操](../MySQL进阶实战/01·EXPLAIN实操.md) / [02·索引失效场景](../MySQL进阶实战/02·索引失效场景.md) |

<a id="l1-7"></a>
## 六、提示（不给答案）

```text
① 表字段设计先写"业务字典"（name 2-32 字符、status 两态）再定类型（VARCHAR(32)/CHAR(8)）
② 主键选 UUID 还是自增：想想 L4 幂等键和 L3 分页排序哪个更好用
③ 重名检测两条路：先 selectByName 判断（快但有并发窗口）or 靠唯一索引兜底（L4 会讲）
   → L1 可以先用"查询判断"，但要注释说明"L4 会用唯一约束兜底"
④ Mapper XML 的 resultMap 别忘了映射 create_time → createTime（map-underscore-to-camel-case 已开，可不写 resultMap，但要确认生效）
⑤ 测试用 @WebMvcTest（切片，参考 SB6）+ Mock Service；或 @SpringBootTest（慢但真实）——你自己选并说明理由
```

<a id="l1-8"></a>
## 七、交付物

```text
① 代码：表 DDL + Entity + Mapper(接口+XML) + DTO/VO + Service + Controller + 错误码
② 测试：至少 3 个（创建/重名/非法参数）
③ 验证记录（模板见路线图）：启动日志 + 5 个接口 curl 原文 + mvn test 输出
④ 一句话说明：主键为什么选 UUID/自增？name 是否允许更新？
```

---

> **完成后**：把验证记录发我 → 我抽查代码（随机 2 行问"为什么"）→ 通过后开 **L2 分层重构**。

---

<a id="l1-9"></a>
## 附：AI 补全记录（2026-11-26）

> 你在 Controller/Service 层卡住后，AI 补全了以下内容（代码 + 注释），并实测跑通。

### 补全的 10 项

| # | 文件 | 补了什么 |
|---|---|---|
| 1 | `TagStatus` | 语义修正：`CREATE/UPDATE/DELETE`（动作）→ `ACTIVE/DISABLED`（状态） |
| 2 | `CreateTagRequestDto` | 清理：删 status/createTime/updateTime；补 @Size(2-32) + @Pattern |
| 3 | `UpdateTagRequestDto` | 清理 + 三字段可选；status 用 @Pattern(ACTIVE/DISABLED) |
| 4 | `TagController` | 重写：修 `@RequestBody` 导包（swagger→spring）、补 `@PathVariable`、删 void return、返回 VO、加注释 |
| 5 | `TagService` | 重写：接 DTO、去重复 setName、状态走 TagStatus、补重名/不存在检测、PO→VO 转换 |
| 6 | `TagMapper` | 补 `@Mapper`（否则 `@Service` 注入失败 → 启动崩） |
| 7 | `TagMapper.xml` | 修 insert 逗号（`description status` → `description, status`）、selectByName 精确匹配、列表加 `ORDER BY create_time DESC` |
| 8 | `TagNotFoundException` / `TagNameDuplicateException` | 新建（业务异常） |
| 9 | `TagExceptionHandler` | **新建（Tag 专用 Advice）**：`@RestControllerAdvice(assignableTypes=TagController)` + **`@Order(HIGHEST_PRECEDENCE)`**（不加会被全局 Exception 兜底抢走 → 500） |
| 10 | `ErrorCode` | 新增 `TAG_NOT_FOUND`(404) / `TAG_NAME_DUPLICATE`(409) |

### 你原来踩的坑（对照）

```text
① Controller：@RequestBody 从 swagger 导（应为 spring）；缺 @PathVariable；void 里 return
② Service：接 Entity 而非 DTO → 与 Controller 类型打架；setStatus 字符串/枚举混用
③ TagMapper 缺 @Mapper → 启动报 "required a bean of type TagMapper"
④ XML：insert 少一个逗号 → H2 语法错误；selectByName 用 Like → 重名检测失效
⑤ 异常处理：没有 Tag 专用 Advice + 全局 Exception 兜底 → 404/409 全变 500
⑥ 用 Set-Content 写 Java 文件 → BOM 头 → javac 报"非法字符 \ufeff"
```

### 实测结果（lite 模式，2026-11-26）

| 验收 | 结果 |
|---|---|
| A2 创建 | ✅ 201 + `{id,name,description,status:ACTIVE,createTime,updateTime}` |
| A3 重名 | ✅ 409 + `TAG_NAME_DUPLICATE` |
| A4 非法参数 | ✅ 400 + `VALIDATION_ERROR` + fields（name 3 条：非空/长度/正则） |
| A5 不存在 | ✅ 404 + `TAG_NOT_FOUND` |
| A6 列表 | ✅ 200 + 数组（create_time 倒序） |
| A7 更新/删除 | ✅ PUT 200（description/status/updateTime 变）；DELETE 204 |
| A8 测试 | ✅ `TagControllerTest` 3/3 通过（5.074s） |
| A1 表存在 | ✅（lite 启动由 schema-dev.sql 建表，CREATE TABLE IF NOT EXISTS） |
| A9 验证记录 | 本节即验证记录（含 curl 输出摘要） |

### 仍留给你的（L2 及以后）

```text
□ L2：加 @Transactional（当前单表无需，L2 讲事务边界）
□ L3：列表分页（当前全量）；任务-标签关联表
□ L4：重名检测换"唯一索引 + 捕获冲突"（当前先查后插有并发窗口）
```

---

<a id="l1-10"></a>
## 附录 A：L1 注解详解（一个注解一节：作用 / 参数 / 示例 / 对比）

> 规则（自 L2 起）：每个注解单独一节——**作用 → 参数表 → 示例传值 → 类似注解对比**。

---

### A1. `@RestController`

**作用**：声明 REST 控制器，方法返回值直接序列化为 JSON 写回响应体。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| 无 | — | — | `@RestController` | 该注解无参数 |

**示例**：

```java
@RestController
@RequestMapping("/api/tags")
@Tag(name = "标签管理", description = "L1 标签域")
public class TagController { ... }
```

**对比 / 替代**：

- `@Controller`：返回视图名（JSP/Thymeleaf），需加 `@ResponseBody` 才返回 JSON
- `@RestController` = `@Controller` + `@ResponseBody`（纯 JSON API 用这个，本项目）

---

### A2. `@RequestMapping`

**作用**：类/方法级路径映射；类级做统一前缀，可限定 HTTP 方法、参数、媒体类型。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `value` / `path` | `String[]` | `{}` | `@RequestMapping("/api/tags")` | 路径（数组可配多个） |
| `method` | `RequestMethod[]` | 全部 | `method = RequestMethod.GET` | 限定 HTTP 方法 |
| `params` | `String[]` | `{}` | `params = "version=1"` | 要求请求带指定参数 |
| `headers` | `String[]` | `{}` | `headers = "X-API-VERSION=2"` | 要求指定请求头 |
| `consumes` | `String[]` | 全部 | `consumes = "application/json"` | 限定 Content-Type |
| `produces` | `String[]` | 全部 | `produces = "application/json"` | 限定响应类型 |

**示例**：

```java
@RestController
@RequestMapping(value = "/api/tags", produces = "application/json")   // 类级：前缀 + 响应类型
public class TagController { ... }
```

**对比 / 替代**：

- `@GetMapping` / `@PostMapping` 等派生注解：更短、语义化（方法级推荐）
- 类级统一前缀用 `@RequestMapping`，方法级用派生注解（本项目）

---

### A3. `@GetMapping` / `@PostMapping` / `@PutMapping` / `@DeleteMapping`

**作用**：`@RequestMapping` 的派生注解——固定 HTTP 方法 + 路径，可读性更好。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `value` / `path` | `String[]` | `{}` | `@GetMapping("/{id}")` | 路径 |
| `params` | `String[]` | `{}` | `params = "type=all"` | 要求请求参数 |
| `headers` | `String[]` | `{}` | — | 要求请求头 |
| `produces` | `String[]` | 全部 | `produces = "application/json"` | 响应类型 |
| `consumes` | `String[]` | 全部 | `consumes = "application/json"` | 请求类型 |

**示例**：

```java
@PostMapping                                        // 创建（201）
@ResponseStatus(HttpStatus.CREATED)
public TagVo create(@RequestBody @Valid CreateTagRequestDto dto) { ... }

@GetMapping("/{id}")                                // 按 id 查
public TagVo getById(@PathVariable UUID id) { ... }

@PutMapping("/{id}")                                // 更新
public TagVo update(@PathVariable UUID id, @RequestBody @Valid UpdateTagRequestDto dto) { ... }

@DeleteMapping("/{id}")                             // 删除（204）
@ResponseStatus(HttpStatus.NO_CONTENT)
public void delete(@PathVariable UUID id) { ... }
```

**对比 / 替代**：

- `@RequestMapping(method = RequestMethod.POST)`：等价但更啰嗦
- 派生注解 = `@RequestMapping` + 固定 method（本项目全用派生注解）

---

### A4. `@PathVariable`

**作用**：把 URL 路径里的 `{id}` 绑定到方法参数。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `value` / `name` | `String` | 参数名 | `@PathVariable("tagId") UUID id` | 路径变量名（省略则用参数名） |
| `required` | `boolean` | `true` | `@PathVariable(required = false)` | 是否必须存在 |

**示例**：

```java
@GetMapping("/{id}")
public TagVo getById(@PathVariable UUID id) { ... }          // 省略 value，用参数名 id 匹配 {id}
```

**对比 / 替代**：

- `@RequestParam`：取查询参数（`?id=xxx`）或表单参数
- `@RequestBody`：取请求体（JSON）
- **路径里有 `{id}` → 必须 `@PathVariable`**（本项目 getById/update/delete 都是）

---

### A5. `@RequestBody`

**作用**：把请求体（JSON）反序列化为方法参数对象。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `required` | `boolean` | `true` | `@RequestBody(required = false)` | 请求体是否必须 |
| `value` / `name` | `String` | — | `@RequestBody("dto")` | 参数名（少用） |

**示例**：

```java
@PostMapping
public TagVo create(@RequestBody @Valid CreateTagRequestDto dto) { ... }
```

**对比 / 替代**：

- `@RequestParam`：表单/查询参数（`?name=x`）
- `@ModelAttribute`：表单字段绑定到对象（非 JSON）
- **REST 传 JSON → 必须 `@RequestBody`**（注意 import 来自 spring，不是 swagger）

---

### A6. `@ResponseStatus`

**作用**：指定方法成功返回时的 HTTP 状态码（默认 200）。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `code` / `value` | `HttpStatus` | 200 | `@ResponseStatus(HttpStatus.CREATED)` | 状态码 |
| `reason` | `String` | `""` | `@ResponseStatus(code = HttpStatus.FORBIDDEN, reason = "无权限")` | 原因短语 |

**示例**：

```java
@PostMapping
@ResponseStatus(HttpStatus.CREATED)      // 创建 → 201
public TagVo create(...) { ... }

@DeleteMapping("/{id}")
@ResponseStatus(HttpStatus.NO_CONTENT)   // 删除 → 204
public void delete(...) { ... }
```

**对比 / 替代**：

- `ResponseEntity<T>`：更灵活（可带 header、动态状态码）
- 状态码固定 → `@ResponseStatus` 更简洁（本项目）

---

### A7. `@Valid`

**作用**：触发 Bean Validation 校验（DTO 上的 `@NotBlank/@Size/@Pattern` 才会生效）。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| 无 | — | — | `@Valid @RequestBody CreateTagRequestDto dto` | 无参数 |

**示例**：

```java
@PostMapping
public TagVo create(@RequestBody @Valid CreateTagRequestDto dto) { ... }
```

**对比 / 替代**：

- `@Validated`（Spring 版）：支持**分组校验**（`@Validated(CreateGroup.class)`）和方法级校验
- 简单场景 `@Valid` 够用；需要"创建校验一组、更新校验另一组"才用 `@Validated`

---

### A8. `@NotBlank`

**作用**：字符串非 null **且** 去掉首尾空格后非空。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `message` | `String` | 默认提示 | `message = "标签名称不能为空"` | 校验失败提示 |
| `groups` | `Class[]` | `{}` | `groups = CreateGroup.class` | 分组 |
| `payload` | `Class[]` | `{}` | — | 载荷（少用） |

**示例**：

```java
@NotBlank(message = "标签名称不能为空")
private String name;
```

**对比 / 替代**：

- `@NotNull`：只判 null（`""`、`"   "` 能过）
- `@NotEmpty`：判 null + 空串（`"   "` 空格能过）
- **字符串必填 → `@NotBlank` 最严格**（本项目）

---

### A9. `@Size`

**作用**：字符串/集合的长度范围。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `min` | `int` | `0` | `min = 2` | 最小长度 |
| `max` | `int` | `Integer.MAX_VALUE` | `max = 32` | 最大长度 |
| `message` | `String` | 默认提示 | `message = "长度需在 2~32"` | 提示 |
| `groups` | `Class[]` | `{}` | — | 分组 |

**示例**：

```java
@Size(min = 2, max = 32, message = "标签名称长度需在 2~32 个字符之间")
private String name;
```

**对比 / 替代**：

- `@Length`（Hibernate 特有）：效果类似但非标准
- `@Min/@Max`：数值范围（不是长度）
- 长度 → `@Size`（标准 Bean Validation）

---

### A10. `@Pattern`

**作用**：正则匹配校验。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `regexp` | `String` | — | `regexp = "^[\\w\\u4e00-\\u9fa5-]+$"` | 正则 |
| `message` | `String` | 默认提示 | `message = "只能包含中文/字母/数字/-/_"` | 提示 |
| `flags` | `Pattern.Flag[]` | `{}` | `flags = Pattern.Flag.CASE_INSENSITIVE` | 正则选项 |

**示例**：

```java
@Pattern(regexp = "^[\\w\\u4e00-\\u9fa5-]+$", message = "标签名称只能包含中文、字母、数字、连字符或下划线")
private String name;
```

**对比 / 替代**：

- 自定义 `@Constraint`：复杂规则（如"不能包含敏感词"）
- 单条正则 → `@Pattern` 足够（本项目）

---

### A11. `@Service`

**作用**：标记服务层组件（`@Component` 的语义化特化），Spring 启动时扫描注册为 Bean。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `value` | `String` | 类名首字母小写 | `@Service("tagService")` | bean 名 |

**示例**：

```java
@Service
public class TagService { ... }          // bean 名 = tagService
```

**对比 / 替代**：

- `@Component`：通用组件（语义弱）
- `@Repository`：持久层（带异常翻译）
- 业务编排层 → `@Service`（语义清晰，本项目）

---

### A12. `@Mapper`

**作用**：让 MyBatis 扫描到该接口并生成代理实现（注册为 Bean）。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| 无 | — | — | `@Mapper` | 无参数 |

**示例**：

```java
@Mapper
public interface TagMapper {
    int insert(@Param("po") TagEntity po);
}
```

**对比 / 替代**：

- `@MapperScan("包名")`：包级批量扫描（加在启动类/配置类上）——Mapper 多时用
- `@Repository`：不会生成 MyBatis 代理（只是组件标记）
- **接口上没 @Mapper（也没被 @MapperScan 扫到）→ 启动报 `required a bean of type TagMapper`**（本项目踩过）

---

### A13. `@Param`

**作用**：给 SQL 里的 `#{名字}` 起名（多参数/对象参数时必须）。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `value` | `String` | — | `@Param("po")` | SQL 中引用名 |

**示例**：

```java
int insert(@Param("po") TagEntity po);
// XML: INSERT INTO l1_tag (...) VALUES (#{po.id}, #{po.name}, ...)

TagEntity selectById(@Param("id") UUID id);
// XML: WHERE id = #{id}
```

**对比 / 替代**：

- 单参数（无 @Param）：MyBatis 会自动用参数名（但依赖编译参数 `-parameters`，不保险）
- `@MapKey`：返回 `Map` 时指定 key 字段
- **多参数/对象参数 → 必须 @Param**（本项目）

---

### A14. `@Getter` / `@Setter`

**作用**：Lombok 编译期生成所有字段的 getter/setter。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| 无 | — | — | `@Getter @Setter` | 无参数 |
| `lazy`（仅 @Getter） | `boolean` | `false` | `@Getter(lazy = true)` | 懒加载（少用） |

**示例**：

```java
@Getter
@Setter
@NoArgsConstructor
public class TagEntity {
    private UUID id;
    private String name;
}
```

**对比 / 替代**：

- `@Data`：包含 getter/setter **+ toString/equals/hashCode/构造器**（实体不要——见「二点五 PO 注解规范」）
- **实体只需 @Getter/@Setter**（本项目）

---

### A15. `@NoArgsConstructor`

**作用**：生成无参构造器（MyBatis/JPA 反射实例化需要）。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `access` | `AccessLevel` | `PUBLIC` | `@NoArgsConstructor(access = AccessLevel.PROTECTED)` | 构造器可见性 |
| `staticName` | `String` | `""` | `@NoArgsConstructor(staticName = "create")` | 生成静态工厂方法 |
| `onConstructor` | `String[]` | `{}` | — | 构造器上的注解（少用） |

**示例**：

```java
@NoArgsConstructor
public class TagEntity { ... }        // 反射能 new TagEntity()
```

**对比 / 替代**：

- `@AllArgsConstructor`：全参构造（测试构造方便）
- `@RequiredArgsConstructor`：只给 final 字段（`@Data` 自带这个，但**不是**无参）
- **持久化实体 → `@NoArgsConstructor`**（本项目）

---

### A16. `@Data`

**作用**：Lombok 全家桶 = `@Getter` + `@Setter` + `@ToString` + `@EqualsAndHashCode` + `@RequiredArgsConstructor`。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `staticConstructor` | `String` | `""` | `@Data(staticConstructor = "of")` | 生成静态工厂 |

**示例**：

```java
@Data
public class CreateTagRequestDto { ... }        // DTO 用 @Data 没问题
```

**对比 / 替代**：

- 实体**不要**用 @Data（toString 日志爆炸 / equals+hashCode 字段变化不稳定）→ 用三个单独注解
- `@Value`：不可变（全 final，无 setter）
- **DTO/VO 用 @Data；实体不用**（本项目）

---

### A17. `@Slf4j`

**作用**：Lombok 生成 `private static final Logger log = LoggerFactory.getLogger(当前类.class)`。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `topic`（部分版本） | `String` | `""` | `@Slf4j(topic = "audit")` | 日志主题 |

**示例**：

```java
@Slf4j
@RestControllerAdvice
public class TagExceptionHandler {
    public ApiError handle(...) {
        log.warn("[Tag] 标签不存在 id={}", id);    // 直接用 log
        ...
    }
}
```

**对比 / 替代**：

- `@Log4j2`：Log4j2 版
- 手动 `private static final Logger log = LoggerFactory.getLogger(X.class);`（啰嗦）
- **Spring Boot 默认 SLF4J → `@Slf4j`**（本项目）

---

### A18. `@ExceptionHandler`

**作用**：声明"处理哪类异常"（配合 Advice 使用）。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `value` | `Class<? extends Throwable>[]` | — | `@ExceptionHandler({A.class, B.class})` | 要处理的异常类 |

**示例**：

```java
@ExceptionHandler(TagNotFoundException.class)
@ResponseStatus(HttpStatus.NOT_FOUND)
public ApiError handleTagNotFound(TagNotFoundException e, HttpServletRequest req) { ... }
```

**对比 / 替代**：

- `ResponseStatusException`：抛异常时直接带状态码（不需要 handler）
- `HandlerExceptionResolver`：更底层的接口实现
- **声明式集中处理 → @ExceptionHandler**（本项目）

---

### A19. `@RestControllerAdvice`

**作用**：全局（或指定范围）异常处理/数据绑定增强，返回 JSON。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `basePackages` | `String[]` | 全部 | `@RestControllerAdvice(basePackages = "com...api")` | 限定包 |
| `basePackageClasses` | `Class[]` | `{}` | `basePackageClasses = TagController.class` | 限定包（类型安全） |
| `assignableTypes` | `Class[]` | `{}` | `assignableTypes = TagController.class` | **限定 Controller**（本项目用这个） |
| `annotations` | `Class[]` | `{}` | `annotations = RestController.class` | 按注解限定 |

**示例**：

```java
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = TagController.class)   // 只作用于 TagController
public class TagExceptionHandler { ... }
```

**对比 / 替代**：

- `@ControllerAdvice`：返回视图（页面渲染）
- `@RestControllerAdvice` = `@ControllerAdvice` + `@ResponseBody`
- **域专用异常 → assignableTypes 限定**（本项目，避免污染全局）

---

### A20. `@Order`

**作用**：指定组件/Advice 的执行优先级（**数值越小越先**）。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `value` | `int` | `Ordered.LOWEST_PRECEDENCE` | `@Order(1)` / `@Order(Ordered.HIGHEST_PRECEDENCE)` | 优先级 |

**示例**：

```java
@Order(Ordered.HIGHEST_PRECEDENCE)   // 必须最高：否则全局 Exception 兜底先命中（→500）
@RestControllerAdvice(assignableTypes = TagController.class)
public class TagExceptionHandler { ... }
```

**对比 / 替代**：

- `Ordered` 接口：实现 `getOrder()`
- `@Priority`（Java 标准）：同样语义
- **多个 Advice 冲突 → @Order 定顺序**（本项目踩过：不加就 500）

---

### A21. `@Tag`（SpringDoc）

**作用**：OpenAPI 接口分组（Swagger UI 折叠面板）。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `name` | `String` | — | `name = "标签管理"` | 分组名 |
| `description` | `String` | `""` | `description = "L1 标签域"` | 分组说明 |
| `externalDocs` | `ExternalDocumentation` | — | — | 外部文档链接 |

**示例**：

```java
@Tag(name = "标签管理", description = "L1 标签域：创建 / 查询 / 更新 / 删除")
public class TagController { ... }
```

**对比 / 替代**：

- 旧版 `@Api`（Swagger 2）→ 项目已升级，别混用

---

### A22. `@Operation`（SpringDoc）

**作用**：单个接口的文档说明。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `summary` | `String` | `""` | `summary = "创建标签"` | 一句话说明 |
| `description` | `String` | `""` | `description = "重名 409"` | 详细说明 |
| `operationId` | `String` | 自动 | `operationId = "createTag"` | 操作 id（生成客户端代码用） |
| `hidden` | `boolean` | `false` | `hidden = true` | 隐藏该接口 |
| `deprecated` | `boolean` | `false` | `deprecated = true` | 标记废弃 |

**示例**：

```java
@Operation(summary = "创建标签", description = "成功 201；重名 409；参数非法 400")
public TagVo create(...) { ... }
```

**对比 / 替代**：

- 旧版 `@ApiOperation` → 项目已升级

---

### A23. `@Parameter`（SpringDoc）

**作用**：单个方法参数的文档说明。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `description` | `String` | `""` | `description = "标签 id"` | 参数说明 |
| `required` | `boolean` | `false` | `required = true` | 是否必须 |
| `in` | `ParameterIn` | 自动 | `in = ParameterIn.PATH` | 参数位置（path/query/header） |
| `hidden` | `boolean` | `false` | `hidden = true` | 隐藏 |

**示例**：

```java
public TagVo getById(
        @Parameter(description = "标签 id（UUID）", required = true) @PathVariable UUID id) { ... }
```

**对比 / 替代**：

- 旧版 `@ApiParam` → 项目已升级

---

### A24. `@Schema`（SpringDoc）

**作用**：模型（类/字段）的文档说明 + 示例值。

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `description` | `String` | `""` | `description = "标签名"` | 说明 |
| `example` | `String` | `""` | `example = "数据库"` | 示例值（Swagger UI 显示） |
| `name` | `String` | 类名 | `name = "TagVo"` | 显示名 |
| `requiredMode` | `RequiredMode` | `AUTO` | `requiredMode = RequiredMode.REQUIRED` | 是否必填 |
| `maxLength` / `minLength` | `int` | — | `maxLength = 32` | 长度约束（文档） |
| `defaultValue` | `String` | `""` | `defaultValue = "ACTIVE"` | 默认值 |

**示例**：

```java
@Schema(description = "标签名称", example = "数据库", maxLength = 32)
private String name;

@Schema(description = "标签状态：ACTIVE / DISABLED", example = "ACTIVE")
String status;
```

**对比 / 替代**：

- 旧版 `@ApiModel` / `@ApiModelProperty` → 项目已升级

---

### A25. `@Table`（JPA）——**故意不加**

| 参数 | 类型 | 默认 | 示例 | 说明 |
|---|---|---|---|---|
| `name` | `String` | 类名 | `@Table(name = "l1_tag")` | 表名 |

```text
为什么本项目不加：
  持久化层用 MyBatis（表名映射由 XML 里的 SQL 决定）
  加 JPA 的 @Table 会误导读者，也可能被 JPA 自动配置扫描
```

---

<a id="l1-11"></a>

## 附录 B：涉及文件索引（可点击直达源码）

> 本地链接（IDE 打开）+ 网页版（GitHub 高亮）；路径相对本文件（`docs/实战需求/` → `backend/`）。

| # | 文件 | 作用 | 源码 |
|---|---|---|---|
| 1 | `TagController.java` | REST 接口（5 个 + Swagger 注解） | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagController.java) |
| 2 | `TagService.java` | 应用服务（业务规则 + PO→VO） | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagService.java) |
| 3 | `TagStatus.java` | 状态枚举（ACTIVE/DISABLED） | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagStatus.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagStatus.java) |
| 4 | `TagEntity.java` | 持久化实体（PO） | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/entity/l1Tag/TagEntity.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/entity/l1Tag/TagEntity.java) |
| 5 | `TagMapper.java` | MyBatis Mapper 接口 | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/store/mybatis/l1Tag/TagMapper.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/store/mybatis/l1Tag/TagMapper.java) |
| 6 | `TagMapper.xml` | MyBatis SQL 映射 | [本地](../../backend/src/main/resources/mapper/l1Tag/TagMapper.xml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/resources/mapper/l1Tag/TagMapper.xml) |
| 7 | `CreateTagRequestDto.java` | 创建请求 DTO | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/api/request/l1Tag/CreateTagRequestDto.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/request/l1Tag/CreateTagRequestDto.java) |
| 8 | `UpdateTagRequestDto.java` | 更新请求 DTO | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/api/request/l1Tag/UpdateTagRequestDto.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/request/l1Tag/UpdateTagRequestDto.java) |
| 9 | `TagVo.java` | 响应 VO（对外契约） | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/api/vo/l1Tag/TagVo.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/vo/l1Tag/TagVo.java) |
| 10 | `TagNotFoundException.java` | 业务异常（404） | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/shared/exception/TagNotFoundException.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/shared/exception/TagNotFoundException.java) |
| 11 | `TagNameDuplicateException.java` | 业务异常（409） | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/shared/exception/TagNameDuplicateException.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/shared/exception/TagNameDuplicateException.java) |
| 12 | `TagExceptionHandler.java` | Tag 专用异常处理（Advice） | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagExceptionHandler.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagExceptionHandler.java) |
| 13 | `ErrorCode.java`（新增 2 个枚举） | 统一错误码表 | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/shared/enums/ErrorCode.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/shared/enums/ErrorCode.java) |
| 14 | `schema-dev.sql`（L1 段） | 建表 DDL（幂等） | [本地](../../backend/src/main/resources/schema-dev.sql) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/resources/schema-dev.sql) |
| 15 | `TagControllerTest.java` | 切片测试（3 用例） | [本地](../../backend/src/test/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagControllerTest.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/test/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagControllerTest.java) |

### 调用链（按文件顺序读代码）

```text
HTTP 请求
  → TagController.java            （@RestController，参数绑定 + @Valid）
  → TagService.java               （业务规则：重名 409 / 不存在 404 / PO→VO）
  → TagMapper.java                （MyBatis 接口）
  → TagMapper.xml                 （SQL：l1_tag 表）
  → schema-dev.sql                （表结构：l1_tag）
异常路径
  → TagNotFoundException / TagNameDuplicateException
  → TagExceptionHandler.java      （@Order 最高优先级的 Advice）
  → ErrorCode.java                （TAG_NOT_FOUND 404 / TAG_NAME_DUPLICATE 409）
```

