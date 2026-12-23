# 11 · Lombok、MapStruct、MyBatis 与 JPA 注解全解

> **定位**：彻底讲透 **Lombok 全部高频注解（含 `@Data` / `@Value` / `@Builder` / `@RequiredArgsConstructor` / `@Slf4j` / `@Accessors` 及字节码生成物与避坑）**、**MapStruct 编译期映射全参数**，以及 **MyBatis 与 JPA 持久层注解对照**。
> **返回总览**：[00 · 开发速查手册总索引](./00·总索引.md) ｜ **姐妹分册**：[09·Spring核心与Web校验](./09·Spring核心与Web校验注解速查.md) / [10·AOP/事务/缓存/MQ](./10·AOP事务缓存与MQ注解速查.md) / [12·安全/文档/测试](./12·安全文档与测试注解速查.md)
> **关联课程**：[T1·Lombok](../技术栈补齐实战/T1·Lombok.md) / [T2·MapStruct映射](../技术栈补齐实战/T2·MapStruct映射.md) / [L5·缓存（MapStruct对照）](../实战需求/L5·缓存.md)

---

## 目录

- [一、Lombok 完整注解全家桶（含 `@Data` 深度避坑）](#s11-1)
  - [1.1 Lombok 13 个高频注解全表](#s11-1-1)
  - [1.2 重点深拆：`@Data` 到底生成了什么？什么时候能用、什么时候禁用？](#s11-1-2)
  - [1.3 重点深拆：`@Builder` + Jackson 反序列化避坑最小示例](#s11-1-3)
- [二、MapStruct 编译期对象映射注解全解](#s11-2)
  - [2.1 MapStruct 全部核心注解与参数](#s11-2-1)
  - [2.2 最小代码示例（配 Lombok 协同避坑）](#s11-2-2)
- [三、MyBatis 与 JPA 持久层注解速查与对照](#s11-3)
  - [3.1 MyBatis 注解全表（本项目主力）](#s11-3-1)
  - [3.2 JPA / Hibernate 常见注解速查（阅读历史代码/跨项目必知）](#s11-3-2)

---

<a id="s11-1"></a>
## 一、Lombok 完整注解全家桶（含 `@Data` 深度避坑）

<a id="s11-1-1"></a>
### 1.1 Lombok 13 个高频注解全表

| 注解 | 标在哪里 | 常用参数 | 编译期生成什么 & 适用场景 | 项目实处（本地 · 网页版） |
|---|---|---|---|---|
| **`@Data`** | 类 | `staticConstructor` | **五合一组合注解** = `@Getter + @Setter + @ToString + @EqualsAndHashCode + @RequiredArgsConstructor`。最适合**简单 DTO / VO / 临时载体**（⚠️ 实体类慎用，见 §1.2） | 见 [T1·Lombok](../技术栈补齐实战/T1·Lombok.md) |
| **`@Value`** | 类 | `staticConstructor` | **不可变版 `@Data`**：所有字段自动加 `private final`、不生成 setter、类自动 `final`（Java 17+ 简单场景可直接用 `record` 替代） | — |
| `@Getter` / `@Setter` | 类 / 字段 | `value = AccessLevel.PROTECTED`（控制访问权限） | 生成所有（或单个）字段的 `getXxx()` / `setXxx()`；`boolean` 字段生成 `isXxx()` | [SecUserEntity.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/entity/security/SecUserEntity.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/entity/security/SecUserEntity.java) |
| `@NoArgsConstructor` | 类 | `access`、`force = true`（强制给 final 字段赋默认值） | 生成无参构造器（**MyBatis / JPA / Jackson 反射实例化必配**） | [TagEntity.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/entity/l1Tag/TagEntity.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/entity/l1Tag/TagEntity.java) |
| `@AllArgsConstructor` | 类 | `access`、`staticName` | 生成包含全部非静态字段的全参构造器（⚠️ 字段顺序一变，外部按位置传参可能串值） | — |
| **`@RequiredArgsConstructor`** | 类 | `access`、`onConstructor_` | 为所有 **`final` 字段与 `@NonNull` 字段**生成构造器——**Spring 构造器依赖注入神器**（写 `private final TagMapper tagMapper;` 省去手写构造函数！） | 见 [T1·Lombok](../技术栈补齐实战/T1·Lombok.md) |
| **`@Builder`** | 类 / 构造器 / 静态方法 | `toBuilder = true`（允许基于旧对象 `.toBuilder().xxx().build()` 拷贝修改） | 生成建造者模式链式构造代码；带默认值字段必须加 **`@Builder.Default`**，否则构建时默认初始值会被忽略成 `null/0`！ | — |
| **`@Slf4j`** | 类 | `topic`（自定义 logger 名） | 自动生成 `private static final org.slf4j.Logger log = LoggerFactory.getLogger(当前类.class);`（打日志绝对首选） | — |
| `@ToString` | 类 | `exclude`、`callSuper = true`（打印父类字段）、`onlyExplicitlyIncluded = true` | 生成 `toString()`；⚠️ **密码/Token 字段必须用 `@ToString.Exclude` 排除**，防止打日志泄密！ | — |
| `@EqualsAndHashCode` | 类 | `callSuper = true`、`exclude`、`onlyExplicitlyIncluded = true` | 生成 `equals()` 与 `hashCode()`；有继承关系的类务必检查 `callSuper` | — |
| `@Accessors` | 类 / 字段 | `chain = true`（setter 返回 `this` 支持链式调用）、`fluent = true`（去掉 get/set 前缀） | 开启链式 setter（如 `user.setName("a").setAge(18)`）；⚠️ `fluent = true` 可能破坏 Jackson/MyBatis 标准 JavaBean 反射 | — |
| `@NonNull` | 参数 / 字段 | 无 | 编译期在方法开头自动插 `if (param == null) throw new NullPointerException(...)` | — |
| `@SneakyThrows` | 方法 | 指定异常 Class | 绕过编译器受检异常检查直接抛出（⚠️ 慎用，会掩盖方法签名上的真实异常契约） | — |

<a id="s11-1-2"></a>
### 1.2 重点深拆：`@Data` 到底生成了什么？什么时候能用、什么时候禁用？

`@Data` 虽然爽，但在企业后端有 **3 个必须牢记的禁用/慎用场景**：
1. **⚠️ 禁用在 JPA 双向关联实体上**：`@Data` 自带的 `@ToString` 和 `@EqualsAndHashCode` 会遍历关联集合触发 **懒加载 N+1 查询**，甚至双向引用直接 **`StackOverflowError` 栈溢出**；
2. **⚠️ 慎用在有继承关系的子类上**：默认 `callSuper = false`，只对比子类自己的字段，两个父类 ID 不同的对象会被 `equals` 误判为相等！必须显式补 `@EqualsAndHashCode(callSuper = true)`；
3. **⚠️ 慎用在含敏感字段（如 `password` / `refreshToken`）的类上**：默认 `toString()` 会把明文密码打印到日志里，必须对敏感字段加 `@ToString.Exclude`。

> **本项目 PO 黄金规范**：数据库实体 PO（如 `TagEntity`、`SecUserEntity`）统一使用 **`@Getter @Setter @NoArgsConstructor`**，明确可控；纯数据 DTO / VO 在 Java 21 下优先用 **`record`**（天然不可变 + 零样板代码）。

<a id="s11-1-3"></a>
### 1.3 重点深拆：`@Builder` + Jackson 反序列化避坑最小示例

```java
@Slf4j                               // ① 自动生成 log 对象
@Getter @Setter
@Builder(toBuilder = true)           // ② 支持 UserDto.builder().name("a").build() 及拷贝修改
@NoArgsConstructor                   // ③ ⚠️ 加了 @Builder 会吞掉默认无参构造！Jackson/MyBatis 必补这俩
@AllArgsConstructor
public class UserProfileDto {
    private String username;
    @Builder.Default                 // ④ ⚠️ 不加 @Builder.Default，builder() 构建时默认值 "t1" 会变成 null！
    private String tenantId = "t1";
    @ToString.Exclude                // ⑤ 防止密码进日志
    private String password;
}
```

---

<a id="s11-2"></a>
## 二、MapStruct 编译期对象映射注解全解

<a id="s11-2-1"></a>
### 2.1 MapStruct 全部核心注解与参数

| 注解 | 常用参数 | 作用与参数详解 | 项目实处（本地 · 网页版） |
|---|---|---|---|
| **`@Mapper`**<br>（`org.mapstruct.Mapper`） | • `componentModel = "spring"`（生成 Spring Bean）<br>• `unmappedTargetPolicy = ReportingPolicy.IGNORE`（未映射字段不报编译警告：`ERROR`/`WARN`/`IGNORE`）<br>• `uses = {DateMapper.class}`（引入辅助转换器类）<br>• `nullValuePropertyMappingStrategy = IGNORE`（局部更新时源字段为 `null` 不覆盖目标原值） | 编译期在 `target/generated-sources/annotations` 自动生成纯 `getter/setter` 转换实现类（**零反射、性能等同手写**） | [TagMapStructMapper.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagMapStructMapper.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagMapStructMapper.java) |
| **`@Mapping`** | • `source`（源字段名，支持嵌套 `"user.name"`）<br>• `target`（目标字段名）<br>• `ignore = true`（跳过不映射该字段）<br>• `constant = "ACTIVE"`（写死常量值）<br>• `defaultValue = "t1"`（源为 `null` 时给默认值）<br>• `dateFormat = "yyyy-MM-dd HH:mm:ss"`（日期↔字符串格式）<br>• `expression = "java(entity.getId().toString())"`（自定义 Java 表达式） | 声明同名自动映射之外的定制转换规则；同一方法可写多个 `@Mapping` | [TagMapStructMapper.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagMapStructMapper.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/l1Tag/TagMapStructMapper.java) |
| `@MappingTarget` | 无（标在方法参数上） | **原地更新已有目标对象**（如 PATCH 局部更新实体：`void patch(@MappingTarget TagEntity entity, UpdateReq req)`） | — |
| `@BeanMapping` | `nullValuePropertyMappingStrategy = IGNORE`、`ignoreByDefault = true` | 方法级精细控制映射策略（如局部更新时忽略所有 `null` 字段） | — |
| `@BeforeMapping` / `@AfterMapping` | 无（标在 `default` 方法上） | 映射前/映射后执行的自定义钩子（如拼装衍生字段） | — |

<a id="s11-2-2"></a>
### 2.2 最小代码示例（配 Lombok 协同避坑）

```java
@org.mapstruct.Mapper(
        componentModel = "spring",                           // ① 注册为 Spring Bean 可直接注入
        unmappedTargetPolicy = ReportingPolicy.IGNORE)       // ② 忽略未映射字段警告
public interface TagMapStructMapper {

    @Mapping(target = "id", expression = "java(entity.getId().toString())") // ③ 自定义表达式
    @Mapping(target = "createTime", dateFormat = "yyyy-MM-dd'T'HH:mm:ss")   // ④ 时间格式化
    TagVo toVo(TagEntity entity);

    @BeanMapping(nullValuePropertyMappingStrategy = NullValuePropertyMappingStrategy.IGNORE)
    void patchEntity(UpdateTagRequestDto req, @MappingTarget TagEntity target); // ⑤ 局部非空更新
}
```
> ⚠️ **Maven 编译必配**：项目同时用 Lombok 与 MapStruct 时，必须在 `pom.xml` 的 `maven-compiler-plugin` 中配置 `lombok` + `mapstruct-processor` + `lombok-mapstruct-binding` 三个 `annotationProcessorPaths`（见 [07·Maven命令与pom配置精读](./07·Maven命令与pom配置精读.md#mvn-3-4)）。

---

<a id="s11-3"></a>
## 三、MyBatis 与 JPA 持久层注解速查与对照

<a id="s11-3-1"></a>
### 3.1 MyBatis 注解全表（本项目主力）

| 注解 | 常用参数 | 作用与简明示例 | 项目实处（本地 · 网页版） |
|---|---|---|---|
| **`@Mapper`**<br>（`org.apache.ibatis.annotations.Mapper`） | 无 | 标记 MyBatis Mapper 接口，Spring Boot 自动生成代理实现 Bean 供 Service 注入（⚠️ 别和 MapStruct `@Mapper` 导混包） | [SecUserMapper.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/store/mybatis/security/SecUserMapper.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/store/mybatis/security/SecUserMapper.java) |
| **`@Param`** | `value`（XML 占位名） | 给方法参数起名供 XML 中 `#{名字}` / `${名字}` 引用；**2 个及以上参数必加**，单对象也建议加 `@Param("po")` 统一风格 | [TagMapper.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/store/mybatis/l1Tag/TagMapper.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/store/mybatis/l1Tag/TagMapper.java) |
| `@MapperScan` | `value` / `basePackages` | 标在启动类/配置类上批量扫描整个 Mapper 包（配了它接口上可省略 `@Mapper`，但建议仍显式标 `@Mapper` 一目了然） | — |
| `@Select` / `@Insert` / `@Update` / `@Delete` | SQL 字符串 | 极简固定 SQL 可直接写在接口上；**动态 SQL（`<if>`/`<foreach>`/多表 JOIN）一律写 XML** | — |
| `@Options` | `useGeneratedKeys = true`、`keyProperty = "id"` | 自增主键插入后自动把新生成的 ID 回填到 Java 对象中 | — |

<a id="s11-3-2"></a>
### 3.2 JPA / Hibernate 常见注解速查（对照阅读历史代码）

| 注解 | 常用参数 | 作用与说明 |
|---|---|---|
| `@Entity` / `@Table` | `name = "research_task"` | 声明为 JPA 实体并绑定数据库表名（⚠️ **纯 MyBatis PO 绝不要加这两个注解**） |
| `@Id` / `@GeneratedValue` | `strategy = GenerationType.IDENTITY` | 主键与自增策略 |
| `@Column` | `name`、`nullable`、`unique`、`length`、`updatable` | 映射列属性与 DDL 约束 |
| `@Version` | 无 | JPA 乐观锁版本号字段（更新时自动拼 `WHERE version = ?` 并在冲突时抛 `OptimisticLockException`） |
| `@Enumerated` | `EnumType.STRING`（⚠️ **千万别用默认的 `ORDINAL` 下标！**） | 枚举入库存字符串名，避免调整枚举顺序导致历史数据全错 |
| `@Transient` | 无 | 声明该字段不映射数据库列（仅内存临时计算用） |
