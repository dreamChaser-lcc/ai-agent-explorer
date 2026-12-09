# 02 · MyBatis 进阶——resultMap、延迟加载、一级/二级缓存

> **前置**：[03·列表分页与索引](../业务场景实战/③列表分页与索引.md)、[01·SSM 整合](01·SSM整合.md)
> **下一课**：[03·Spring XML 到 Boot 自动装配](03·SpringXML到Boot自动装配.md)
> **定位**：CRUD 会写之后，补齐面试和复杂业务最常问的三块：复杂映射、懒加载、缓存边界。

---

## 一、resultMap：从“列名对上”到“对象图对上”

### 1.1 resultType 与 resultMap

```xml
<!-- resultType：列名/别名 → 属性名，靠自动映射 -->
<select id="selectById" resultType="ResearchTask">
  SELECT id, task_no, title, status, created_at
  FROM research_task
  WHERE id = #{id}
</select>
```

- 列名 `task_no` → 属性 `taskNo`，依赖 `mapUnderscoreToCamelCase=true`；
- 列名和属性完全对不上、或需要嵌套对象/集合时，用 `resultMap`。

```xml
<resultMap id="TaskBaseMap" type="com.example.ssm.entity.ResearchTask">
  <id     column="id"         property="id"/>
  <result column="task_no"    property="taskNo"/>
  <result column="title"      property="title"/>
  <result column="status"     property="status"/>
  <result column="created_at" property="createdAt"/>
</resultMap>

<select id="selectById" resultMap="TaskBaseMap">
  SELECT id, task_no, title, status, created_at
  FROM research_task WHERE id = #{id}
</select>
```

`<id>` 不只是主键映射：**嵌套集合去重/分组时，MyBatis 靠 `<id>` 判断“是不是同一个父对象”**。嵌套映射里漏写 `<id>`，集合可能被拆成多条或覆盖。

### 1.2 一对一：association

```xml
<resultMap id="TaskWithOwnerMap" type="com.example.ssm.entity.ResearchTask">
  <id     column="id"       property="id"/>
  <result column="title"    property="title"/>
  <association property="owner"
               javaType="com.example.ssm.entity.User">
    <id     column="owner_id"   property="id"/>
    <result column="owner_name" property="name"/>
  </association>
</resultMap>

<select id="selectWithOwner" resultMap="TaskWithOwnerMap">
  SELECT t.id, t.title, u.id AS owner_id, u.name AS owner_name
  FROM research_task t
  JOIN users u ON u.id = t.owner_id
  WHERE t.id = #{id}
</select>
```

要点：

- 列名冲突时用别名（`u.id AS owner_id`）；
- 多表字段多时可用 `columnPrefix="owner_"` 自动匹配前缀；
- association 用 **nested result（JOIN）** 时是一次查询，不会懒加载。

### 1.3 一对多：collection

任务-标签多对多：

```xml
<resultMap id="TaskWithTagsMap" type="com.example.ssm.entity.ResearchTask">
  <id     column="task_id" property="id"/>
  <result column="title"   property="title"/>
  <collection property="tags"
              ofType="com.example.ssm.entity.Tag">
    <id     column="tag_id"   property="id"/>
    <result column="tag_name" property="name"/>
  </collection>
</resultMap>

<select id="selectWithTags" resultMap="TaskWithTagsMap">
  SELECT t.id AS task_id, t.title,
         tg.id AS tag_id, tg.name AS tag_name
  FROM research_task t
  JOIN task_tag tt ON tt.task_id = t.id
  JOIN l1_tag  tg ON tg.id = tt.tag_id
  WHERE t.id = #{taskId}
</select>
```

要点：

- `<id column="task_id">` 让 MyBatis 把同一任务的多行合并成一个对象，标签进集合；
- 没有 `<id>` 时，分组合并可能出错；
- 一条 SQL JOIN 出来的集合不会有 N+1，但行数会膨胀（一个任务 × N 个标签），分页要注意。

### 1.4 nested select（会触发 N+1）

```xml
<resultMap id="TaskWithTagsSelectMap" type="com.example.ssm.entity.ResearchTask">
  <id column="id" property="id"/>
  <result column="title" property="title"/>
  <collection property="tags"
              column="id"
              select="selectTagsByTaskId"
              fetchType="lazy"/>
</resultMap>

<select id="selectTagsByTaskId" resultType="com.example.ssm.entity.Tag">
  SELECT tg.id, tg.name
  FROM task_tag tt
  JOIN l1_tag tg ON tg.id = tt.tag_id
  WHERE tt.task_id = #{taskId}
</select>
```

- 查任务 1 次，每个任务再查标签 N 次 → **N+1**；
- 只有 nested select 才能懒加载；nested result（JOIN）不行；
- 优化：批量 `IN`、JOIN + `<collection>`、或应用层两段式（见 [⑪ N+1](../业务场景实战/⑪N+1与懒加载.md)）。

---

## 二、延迟加载：用之前才查

### 2.1 开启方式

```xml
<!-- mybatis-config.xml -->
<settings>
  <setting name="lazyLoadingEnabled" value="true"/>
  <setting name="aggressiveLazyLoading" value="false"/>
  <setting name="lazyLoadTriggerMethods" value="equals,clone,hashCode,toString"/>
</settings>
```

```yaml
# Spring Boot
mybatis:
  configuration:
    lazy-loading-enabled: true
    aggressive-lazy-loading: false
    lazy-load-trigger-methods: equals,clone,hashCode,toString
```

单个映射可覆盖：

```xml
<association property="owner" column="owner_id"
             select="selectUserById" fetchType="lazy"/>
<collection property="tags" column="id"
            select="selectTagsByTaskId" fetchType="eager"/>
```

### 2.2 生效条件与坑

```text
① 必须是 nested select（select=...），JOIN 写法无法懒加载
② 访问属性时才触发 SQL；不访问就不查
③ 需要 SqlSession 还活着；Service 方法结束、session 关闭后再访问会失败
④ Spring 下通常靠 @Transactional 让 session 绑定到整个事务
⑤ 懒加载 + 循环访问集合 = N+1
```

`aggressiveLazyLoading`：

- `true`：访问任意属性就加载所有懒加载属性（老版本默认）；
- `false`：真正按属性触发（推荐显式设置）；
- `lazyLoadTriggerMethods` 里的方法（如 `toString`）也会触发加载，日志/调试时容易“莫名其妙查了”。

### 2.3 懒加载不是性能优化，是延迟成本

```text
懒加载把“查询时机”推迟，不减少总查询次数；
如果每个父对象都会访问子集合，懒加载只会把 N+1 藏起来。
```

判断：

- 只偶尔用子数据 → 懒加载合理；
- 列表页每个任务都展示标签 → JOIN/批量 IN，别懒加载。

---

## 三、一级缓存与二级缓存

### 3.1 一级缓存（SqlSession 级）

```text
作用域：同一个 SqlSession
默认：开启（localCacheScope=SESSION）
失效：执行 insert/update/delete、commit、rollback、close、清空缓存
```

- 同一次会话里重复执行**同一条 statement + 相同参数**，第二次可能直接命中；
- Spring 下 `SqlSessionTemplate` 每次 mapper 调用可能拿不同 session，**跨方法不一定命中**；在同一个 `@Transactional` 里才稳定；
- 想关闭：`localCacheScope=STATEMENT`（每条语句结束就清）。

```yaml
mybatis:
  configuration:
    local-cache-scope: STATEMENT   # 关闭跨语句的一级缓存
```

### 3.2 二级缓存（Mapper namespace 级）

开启分两步：

```xml
<!-- 1) 这个 namespace 启用二级缓存 -->
<cache eviction="LRU"
       flushInterval="60000"
       size="1024"
       readOnly="false"/>
```

```xml
<!-- 或者在 Mapper 接口上用注解 -->
@CacheNamespace(eviction = LruCache.class, flushInterval = 60000,
                size = 1024, readOnly = false)
public interface ResearchTaskMapper { ... }
```

```yaml
# Boot 全局开关默认 true；没有 <cache/> 的 mapper 仍然不会启用二级缓存
mybatis:
  configuration:
    cache-enabled: true
```

规则：

| 配置 | 含义 |
|---|---|
| `eviction` | LRU / FIFO / SOFT / WEAK |
| `flushInterval` | 定时清空（毫秒） |
| `size` | 最多缓存多少个结果对象 |
| `readOnly=true` | 直接返回缓存对象引用，性能高但**不能修改** |
| `readOnly=false` | 序列化副本，要求对象 `Serializable` |

语句级开关：

```xml
<select id="selectById" useCache="true" flushCache="false" .../>
<insert id="insert" flushCache="true" .../>   <!-- 默认就是 true -->
```

- `useCache`：select 默认 true；
- `flushCache`：select 默认 false；insert/update/delete 默认 true；
- 写操作会清空**当前 namespace** 的二级缓存；
- 跨 namespace 共用缓存用 `<cache-ref namespace="..."/>`，但会带来“一个 Mapper 更新、另一个 Mapper 缓存不失效”的风险。

### 3.3 一级 vs 二级 vs Redis

| | 一级缓存 | 二级缓存 | Redis |
|---|---|---|---|
| 作用域 | 单个 SqlSession | 单个 namespace / JVM | 多实例共享 |
| 默认 | 开启 | 需 `<cache/>` | 需集成 |
| 跨请求 | 不一定 | 是（同 JVM） | 是 |
| 多实例一致 | 不涉及 | ❌ 各 JVM 一份 | ✅ |
| 适合 | 同事务重复查 | 读多写少、单实例 | 分布式缓存 |

### 3.4 二级缓存的五个坑

1. **多实例不一致**：二级缓存是 JVM 本地缓存，A 实例更新后 B 实例不知道；集群下别用它做强一致缓存。
2. **跨 namespace 更新不失效**：`cache-ref` 共用缓存时，别的 mapper 更新数据，当前缓存可能仍是旧值。
3. **事务提交才写入**：缓存写入发生在事务提交后，没提交的查询不会进二级缓存。
4. **对象可变**：`readOnly=true` 返回的是同一对象引用，调用方改了字段，缓存也脏了。
5. **缓存 key 不包含“业务维度”**：分页、租户、权限等维度要自己保证；不要把用户相关数据放进公共 namespace 缓存。

---

## 四、Boot 下的推荐配置

```yaml
mybatis:
  mapper-locations: classpath*:mapper/**/*.xml
  type-aliases-package: com.example.ssm.entity
  configuration:
    map-underscore-to-camel-case: true
    lazy-loading-enabled: true
    aggressive-lazy-loading: false
    local-cache-scope: session
    cache-enabled: false       # 默认关闭二级缓存，需要时再按 namespace 开
```

建议：

- 业务简单、单实例：可以不用二级缓存；
- 读多写少、能接受短暂不一致：按 namespace 小范围开启；
- 多实例/强一致：用 Redis 等分布式缓存，并明确失效策略；
- 列表页优先 JOIN/批量 IN，不要靠懒加载“看起来只查了一次”。

---

## 五、验收清单

```text
□ 能写 association / collection 的 resultMap，并解释 <id> 的作用
□ 能说出 nested select 与 nested result 的区别，以及哪个能懒加载
□ 能解释为什么懒加载可能变成 N+1
□ 能说清一级缓存的作用域和失效时机
□ 能说出二级缓存开启的两个步骤和三个坑
□ 能在 Boot 里用 mybatis.configuration.* 覆盖 XML settings
```

---

## 一句话

```text
resultMap 解决“对象图怎么映射”，懒加载解决“什么时候查”，缓存解决“能不能不查”；
三者都能提升性能，但懒加载和二级缓存也最容易把 N+1 和脏数据藏起来。
```
