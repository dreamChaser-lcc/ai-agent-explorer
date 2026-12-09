# 08 · SQL 优化——先把写法改对（MySQL / PostgreSQL 双栈）

> **状态**：⬜ 未学习 ｜ **前置**：[01·EXPLAIN](01·EXPLAIN实操.md)、[02·索引失效](02·索引失效场景.md)
> **下一课**：[09·索引优化](09·索引优化.md)
> **定位**：01 看计划、02 看失效；本课专讲“不改索引也能先做的 SQL 改写”。**MySQL 为主**，PostgreSQL 给等价写法和差异。

---

## 一、SQL 优化的目标不是“用上索引”

```text
真正要降的是四件事：
① 扫描行数（读了多少行/页）
② 回表次数（二级索引之后又取了多少次整行）
③ 排序/临时表（Using filesort / Using temporary / Sort / HashAggregate）
④ 网络与内存（SELECT *、超大结果集、N+1）
```

“用上索引”只是手段。索引列上套函数、类型不一致时，SQL 再改写也救不了——那属于 [02](02·索引失效场景.md)。

---

## 二、MySQL / PostgreSQL 双栈速查

| 场景 | MySQL | PostgreSQL |
|---|---|---|
| 看计划 | `EXPLAIN`；8.0.18+ `EXPLAIN ANALYZE` | `EXPLAIN (ANALYZE, BUFFERS)` |
| 分页 | `LIMIT offset, count` | `LIMIT count OFFSET offset` |
| 取年份 | `YEAR(created_at)` | `EXTRACT(YEAR FROM created_at)` |
| 转日期 | `DATE(created_at)` | `created_at::date` / `date_trunc` |
| 字符串拼接 | `CONCAT(a,b)` | `a || b`（MySQL 的 `||` 默认是 OR） |
| 标识符引用 | 反引号 `` `col` `` | 双引号 `"col"` |
| 布尔值 | `TINYINT(1)` 的 0/1 | `BOOLEAN` 的 `true/false` |
| Upsert | `ON DUPLICATE KEY UPDATE` | `ON CONFLICT ... DO UPDATE` |
| 大小写 | 取决于 collation | `LIKE` 区分大小写，`ILIKE` 不区分 |

> 语法差异不是重点；重点是**同一类改写思路两边都成立**，只是写法不同。

---

## 三、六类高频改写

### 1. 只取需要的列，别 `SELECT *`

```sql
-- ✗ 把大字段、无关列全查出来，覆盖索引也用不上
SELECT * FROM research_task WHERE status = 'COMPLETED' LIMIT 20;

-- ✓ 只取接口真正需要的列
SELECT id, task_no, title, status, created_at
FROM research_task
WHERE status = 'COMPLETED'
LIMIT 20;
```

收益：

- 网络传输更小；
- 更容易被索引覆盖（MySQL `Using index` / PG `Index Only Scan`）；
- 减少回表取大字段（`goal`、`error_message`）。

### 2. 函数包裹列 → 改写成范围

```sql
-- ✗ 索引列被函数包住：MySQL
WHERE YEAR(created_at) = 2026
-- ✗ PostgreSQL
WHERE EXTRACT(YEAR FROM created_at) = 2026

-- ✓ 两边通用：改成半开区间
WHERE created_at >= '2026-01-01'
  AND created_at <  '2027-01-01'
```

同理：`DATE(created_at)=...`、`created_at::date=...`、`UPPER(name)=...` 都会让普通 B+ 树索引失效；要么改写成范围/原值比较，要么建**表达式索引**（PG 支持，MySQL 8.0.13+ 支持函数索引，但要评估）。

### 3. 类型要一致（两边都别偷懒）

```sql
-- MySQL：varchar 列与数字比较，可能发生隐式转换，索引失效
WHERE task_no = 123          ✗
WHERE task_no = '123'        ✓

-- PostgreSQL：类型不匹配直接报错
WHERE task_no = 123          ✗  operator does not exist: character varying = integer
WHERE task_no = '123'        ✓
WHERE task_id = 'uuid-...'   ✓（UUID 列传字符串字面量）
```

**PG 更严格**是好事：错误会在开发期暴露，而不是上线后悄悄全表扫。

### 4. 前导通配 `LIKE '%x%'`

```sql
WHERE title LIKE '%调研%'    -- 两边都难走普通 B+ 树索引
WHERE title LIKE '调研%'     -- 后缀通配，MySQL 可用索引；PG 需 text_pattern_ops/C collation
```

替代方案：

- MySQL：`FULLTEXT` 索引 + `MATCH ... AGAINST`；
- PostgreSQL：`pg_trgm` + GIN，或 `tsvector` 全文检索；
- 数据量大、搜索复杂：交给搜索引擎（Elasticsearch/OpenSearch）。

### 5. `OR` → `UNION ALL`（先测再改）

```sql
-- 原写法：OR 两侧只要有一侧没索引，可能整条放弃索引
SELECT id FROM research_task WHERE status = 'COMPLETED' OR title = 'x';

-- 改写：拆成两个可独立走索引的查询
SELECT id FROM research_task WHERE status = 'COMPLETED'
UNION ALL
SELECT id FROM research_task WHERE title = 'x';
```

MySQL 可能用 index merge，PG 可能用 BitmapOr；**改写不一定更快，必须 EXPLAIN 对比**。

### 6. 深分页：`LIMIT 100000, 20`

```sql
-- ✗ 扫描并丢弃前 10 万行
-- MySQL
SELECT id, title FROM research_task ORDER BY created_at DESC LIMIT 100000, 20;
-- PostgreSQL
SELECT id, title FROM research_task ORDER BY created_at DESC LIMIT 20 OFFSET 100000;

-- ✓ 键集分页（需要唯一 tie-breaker：created_at + id，避免重复/漏行）
-- MySQL
SELECT id, title FROM research_task
WHERE (created_at, id) < ('2026-01-01 00:00:00', 'xxx')
ORDER BY created_at DESC, id DESC
LIMIT 20;
-- PostgreSQL 写法相同（行构造器比较两边都支持）

-- ✓ 延迟关联：先只取主键，再回表取字段
-- MySQL
SELECT t.id, t.title
FROM research_task t
JOIN (
  SELECT id FROM research_task ORDER BY created_at DESC LIMIT 100000, 20
) x ON x.id = t.id;
-- PostgreSQL
SELECT t.id, t.title
FROM research_task t
JOIN (
  SELECT id FROM research_task ORDER BY created_at DESC LIMIT 20 OFFSET 100000
) x ON x.id = t.id;
```

> 深分页的根因是“先扫再丢”；键集分页把“第几页”换成“从哪个位置继续”，索引才有意义。

---

## 四、JOIN 与批量操作

### JOIN

- 小结果集做驱动表，被驱动表的 **JOIN 列必须有索引**；
- 不要在 JOIN 列上套函数/表达式；
- `EXISTS` / `IN` 的选择看优化器，不背口诀，直接对比计划；
- 一次 JOIN 太多表时，先看每张表的访问路径，而不是盲目加索引。

#### 隐式逗号连接 vs 显式 JOIN

`FROM a, b WHERE a.id = b.id` 也能关联，而且能关联多张表；它是**隐式内连接**（旧式逗号连接）：

```sql
-- 隐式内连接：逗号先做笛卡尔积，WHERE 再过滤
SELECT u.id, u.name, o.task_no
FROM users u, research_task o
WHERE u.id = o.owner_id;

-- 等价写法（推荐）
SELECT u.id, u.name, o.task_no
FROM users u
JOIN research_task o ON o.owner_id = u.id;
```

规则与坑：

```text
① FROM a, b 语义上先产生 a × b，WHERE 条件再过滤成内连接
② 漏写关联条件 → 笛卡尔积（行数 = A 行数 × B 行数）
③ 逗号只能表达内连接，LEFT/RIGHT JOIN 写不出来
④ 连接条件和过滤条件混在 WHERE，阅读和维护都差
⑤ MySQL 中 JOIN 优先级高于逗号：
   FROM a, b JOIN c ON ... 实际是 a, (b JOIN c)，混用容易看错
```

```sql
-- ✗ 笛卡尔积：条件没有关联两张表
SELECT * FROM users, research_task WHERE 1 = 1;

-- ✓ 显式 JOIN：连接条件放 ON，过滤条件放 WHERE
SELECT u.id, u.name, o.task_no
FROM users u
JOIN research_task o ON o.owner_id = u.id
WHERE o.status = 'COMPLETED';
```

#### 多表 JOIN 与“超过三张表禁止 join”

阿里巴巴 Java 开发手册的 MySQL 规约大意是：

```text
【强制】超过三个表禁止 join。
需要 join 的字段，数据类型必须一致；
多表关联查询时，保证被关联的字段需要有索引。
说明：即使双表 join 也要注意表索引、SQL 性能。
```

要点：

- **这是 OLTP 的风险规范，不是数据库语法限制**：MySQL / PostgreSQL 语法上都能 join 很多张表；
- “超过三个表”= 4 张及以上禁止；2~3 张可以，但关联列必须有索引、类型/字符集一致；
- 原因：多表 join 容易选错驱动表、中间结果集爆炸、无索引时嵌套循环全表扫、join buffer/临时表开销大；分库分表后跨库 join 也做不了；
- 报表/OLAP 可以放宽，但不要在生产 OLTP 主库跑大 join，走只读副本/数仓。

#### 多表 join 的优化动作

```text
① 关联列有索引，类型/字符集/排序规则一致；不在 JOIN 列上套函数
② 先用 WHERE 缩小驱动表，再 join；小结果集驱动
③ 只 SELECT 需要的列，争取覆盖索引，避免 SELECT *
④ 2~3 张表内做 join；超过 3 张考虑拆查询/冗余字段/读模型/ES
⑤ 用 EXPLAIN 看驱动表、扫描行数、是否命中索引，不靠猜
```

拆查询示例（注意用批量 IN，避免 N+1）：

```sql
-- 第一次：查任务
SELECT id, title, owner_id
FROM research_task
WHERE status = 'COMPLETED'
LIMIT 20;

-- 第二次：批量查用户
SELECT id, name FROM users WHERE id IN (?, ?, ?, ...);
```

| 维度 | MySQL | PostgreSQL |
|---|---|---|
| 逗号连接 | 支持，等价 INNER JOIN | 支持，等价 CROSS JOIN + WHERE |
| 外连接逗号写法 | 不支持 | 不支持 |
| JOIN 算法 | 嵌套循环、hash join（8.0） | Nested Loop / Hash Join / Merge Join |
| 强制驱动表 | `STRAIGHT_JOIN` | 一般无等价 hint，靠统计信息 |

> 一句话：逗号写法能 join，但工程上统一用显式 `JOIN ... ON`；“三张表”是 OLTP 的风险规范，核心仍是**关联列索引、结果集大小、必要时拆分**。

### 批量与 N+1

**N+1 是总查询次数，不是循环次数：**

```text
N+1 = 1 次“查列表” + N 次“逐条补查”
N   = 列表返回的行数（不是查询次数）
```

对应到代码：

```java
List<Task> tasks = taskMapper.list();              // 1 次：查列表
for (Task task : tasks) {                          // N 次：每条再查一次
    User user = userMapper.findById(task.getOwnerId());
}
// 总数据库往返 = 1 + N
```

对应到 SQL：

```sql
-- ① 先查列表：1 次
SELECT id, owner_id FROM research_task LIMIT 100;

-- ② 再对每条记录查一次：N 次
SELECT * FROM research_task WHERE id = ?;   -- × N

-- 总共 1 + N 次；N=100 时就是 101 次
```

> 文档里如果只看到 `-- × N`，容易误以为总共 N 次；经典 N+1 一定包含前面那次“查列表”的 1。

修复：把 N 次单查换成 1 次批量查。

```sql
-- ① 列表：1 次
SELECT id, owner_id FROM research_task LIMIT 100;

-- ② 批量取关联数据：1 次 IN，而不是循环 N 次
SELECT id, name FROM users WHERE id IN (?, ?, ?, ...);

-- 总查询数从 1 + N 降到 2，与 N 无关
```

几个边界：

- 列表返回 0 条（N=0）→ 只有 1 次列表查询，仍是 N+1 的“1”；
- 如果根本没有列表查询、只是逐个 ID 查，那只是 N 次，不叫经典 N+1；
- ORM 的懒加载（lazy loading）最容易触发 N+1：查父对象 1 次，访问每个子集合再各查 1 次；用批量预加载 / `IN` / JOIN 解决。

**批量操作注意：**

- 批量插入用多 values（两边都支持），PG 大批量可考虑 `COPY`；
- 批量更新避免逐行 `UPDATE`，但要注意锁范围；
- 结果集确实很大时，分页/流式读取，别一次性 `fetchAll`。

---

## 五、执行计划：两边看什么不同

| 维度 | MySQL | PostgreSQL |
|---|---|---|
| 形态 | 表格（id/select_type/table/type/key/rows/Extra） | 树（节点/cost/actual rows/Buffers） |
| 是否执行 | `EXPLAIN` 不执行；`EXPLAIN ANALYZE` 执行 | `EXPLAIN` 不执行；加 `ANALYZE` 执行 |
| 危险信号 | `type=ALL`、`key=NULL`、`Using filesort/temporary` | `Seq Scan` 大表、`Sort`、`Nested Loop` 大行数、`Buffers read` 高 |
| 覆盖 | `Extra: Using index` | `Index Only Scan` + `Heap Fetches: 0` |

详细读法：MySQL 看 [01](01·EXPLAIN实操.md)；PG 用 `EXPLAIN (ANALYZE, BUFFERS)`，重点看实际行数、`Buffers` 和节点类型。

---

## 六、项目案例：任务列表

```sql
-- 目标：状态筛选 + 时间范围 + 创建时间倒序 + 前 20 条
SELECT id, task_no, title, status, created_at
FROM research_task
WHERE status = 'COMPLETED'
  AND created_at >= '2026-01-01'
ORDER BY created_at DESC
LIMIT 20;
```

先做 SQL 层检查：

```text
① 有没有 SELECT *？→ 去掉大字段
② 有没有函数包裹 created_at？→ 改成范围
③ 类型是否一致？→ status 用字符串，task_id 用 UUID 字符串
④ 分页方式是否深 offset？→ 深分页改键集
⑤ JOIN 列是否有索引？→ 留给 09 课
```

> 索引怎么配，下一课 [09·索引优化](09·索引优化.md) 专门讲；本课先把“写法”改对。

---

## 七、改写 Checklist

```text
□ SELECT 只取需要的列
□ 不在索引列上套函数/表达式
□ 类型与列定义一致（尤其 PG）
□ LIKE 不做前导通配；需要就上全文/搜索引擎
□ OR 改写后对比计划
□ 深分页改键集或延迟关联
□ 用显式 JOIN ... ON，不混用逗号连接
□ JOIN 列有索引、类型一致、驱动表尽量小
□ 超过 3 张表考虑拆查询/冗余/读模型
□ 批量代替 N+1
□ 改写前后 EXPLAIN / 耗时对比，不只凭感觉
```

---

## 一句话

```text
SQL 优化先做“减法”：少查列、少扫行、少排序、少回表；
MySQL 和 PostgreSQL 语法不同，但“把列还原成可比较的原值”这条思路一样。
```
