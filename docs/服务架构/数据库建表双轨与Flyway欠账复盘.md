# 加表后数据库没同步：建表双轨与 Flyway 欠账复盘

> **现象一句话**：H2 里表存在、Docker 的 PostgreSQL 里没有；接口一调就报 `relation "l1_tag" does not exist`。
> **根因一句话**：`schema-dev.sql`（H2）与 `db/migration`（Flyway/PG）是两条独立建表通道，标签域只改了前者。
> **处理一句话**：补 `V5__add_l1_tag_and_task_tag.sql`，用 Flyway 应用到现有 PG，并把“两边同时改”固化成检查清单。

| 项 | 内容 |
|---|---|
| 首次排查 | 2026-12-06 |
| 复盘整理 | 2026-12-08 |
| 涉及表 | `l1_tag`、`task_tag` |
| 修复版本 | `V5__add_l1_tag_and_task_tag.sql`（Flyway `installed_rank=5`，执行时间 2026-12-06 10:51） |
| 同类前科 | `V3`（`audit_log`）、`V4`（`version` / `idempotency_key`），见 [docker 环境设计文档](../../openspec/changes/add-docker-runtime-environment/design.md) 的「坑 A」 |

---

## 目录

- [一、现象](#现象)
- [二、根因](#根因)
- [三、五分钟定位步骤](#定位)
- [四、本次修复动作](#修复)
- [五、以后怎么做（防再犯）](#防再犯)
- [六、原理补充](#原理)
- [附录 A：涉及文件索引](#文件索引)
- [附录 B：时间线与验证记录](#时间线)

---

<a id="现象"></a>
## 一、现象

1. **Adminer 里少两张表**：打开 `http://localhost:8081`（库 `research_agent`），左侧只有 12 张表，最新迁移是 `V4`，没有 `l1_tag` / `task_tag`。
2. **H2 环境完全正常**：`.\start-dev.ps1`（`dev` profile，H2 文件库）启动后，这两张表存在，标签接口能正常增删改查。
3. **dev-docker 环境启动不报错，调用才报错**：
   ```text
   ERROR: relation "l1_tag" does not exist
   SQLState: 42P01
   ```
   启动阶段没有任何异常，`/api/health` 也是 200，很容易误以为环境没问题。
4. **删库重建也补不回来**：即使 `docker compose down -v` 让 Flyway 从零建库，因为迁移脚本里根本没有这两张表，重建后依旧缺失。

---

<a id="根因"></a>
## 二、根因

### 2.1 项目里存在两条独立的建表通道

| 运行环境 | profile | 建表机制 | 关键配置 |
|---|---|---|---|
| 本地 H2 | `dev` | `spring.sql.init` 每次启动执行 `schema-dev.sql` | [application-dev.yml](../../backend/src/main/resources/application-dev.yml)（`flyway.enabled=false`、`sql.init.mode=always`、`schema-locations=classpath:schema-dev.sql`） |
| Docker / 集群 | `docker`、默认 | Flyway 按版本执行 `db/migration/V*.sql` | [application.yml](../../backend/src/main/resources/application.yml)（`flyway.enabled=true`、`locations=classpath:db/migration`、`ddl-auto=validate`） |
| 本地 mvn + Docker 中间件 | `dev-docker` | **两条都不执行**，表由容器 backend 早已建好 | [application-dev-docker.yml](../../backend/src/main/resources/application-dev-docker.yml)（`flyway.enabled=false`、`sql.init.mode=never`、`ddl-auto=none`） |
| 单元/集成测试 | test | H2 内存库 + Hibernate `create-drop` | [application.properties](../../backend/src/test/resources/application.properties)（`flyway.enabled=false`、`sql.init.mode=never`） |

`dev-docker` 的设计意图是：**表结构所有权归容器 backend 的 Flyway，本地 mvn 只是 PG 的客户端，不碰 DDL**。所以它既关闭 Flyway，也把 `sql.init.mode` 设为 `never`。

### 2.2 直接原因：标签域的两次提交只改了一条通道

| 提交 | 内容 | SQL 侧改动 |
|---|---|---|
| `4ea37f2`（2026-11-26） | L1 标签域最小 CRUD | 只往 `schema-dev.sql` 追加 `l1_tag` 建表与索引 |
| `d9f5934`（2026-12-05） | L3 查询增强 | 只往 `schema-dev.sql` 追加 `task_tag` 建表、复合主键与索引 |

而 `backend/src/main/resources/db/migration/` 当时只有 `V1`–`V4`，全文搜索 `l1_tag` / `task_tag` 零命中。

于是出现“一半有一半没有”的局面：

- **H2**：每次启动都重跑 `schema-dev.sql`（脚本全是 `CREATE ... IF NOT EXISTS`，幂等），新表自动补上 → 欠账被掩盖；
- **PostgreSQL**：只认 `flyway_schema_history` 里记录过的迁移，脚本不存在就永远不建 → 缺表。

### 2.3 为什么启动阶段没拦住

`application.yml` 里 JPA 是 `ddl-auto: validate`，但 **Hibernate 只校验它自己管理的 JPA 实体**。标签域的 `TagEntity` / `TaskTagEntity` 是**纯 MyBatis POJO**，明确没有加 `@Entity`（见 [TagEntity.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/entity/l1Tag/TagEntity.java) 的类注释），Hibernate 根本不知道这两张表的存在。

结果就是：**启动不报错，第一次调用标签接口才炸**，问题暴露被推迟到运行时。

### 2.4 这不是第一次

`add-docker-runtime-environment` 的设计文档已经记录过同源问题：

- 场景④⑤只改 `schema-dev.sql`，没补 Flyway → Docker 首次建库时报 `missing table [audit_log]`、`missing column [idempotency_key]`；
- 当时的补救是补 `V3`、`V4`，但**没有改机制**；
- 这次标签域（L1/L3）又走了同一条路，属于第三次欠账。

结论：这不是偶发失误，而是“双轨建表 + 本地模式不碰结构”这套约定的**机制性风险**。

---

<a id="定位"></a>
## 三、五分钟定位步骤

按下面四步走，基本能区分“迁移欠账”“连错库”“连错实例”。

### 第一步：看表清单

Adminer 左侧直接看；或用 psql：

```powershell
docker exec -it research-postgres psql -U postgres -d research_agent -c "\dt"
```

### 第二步：看 Flyway 账本

```powershell
docker exec research-postgres psql -U postgres -d research_agent `
  -c "select installed_rank, version, description, success, installed_on from flyway_schema_history order by installed_rank;"
```

- 最新版本号小于代码里的迁移文件 → **迁移没跑**；
- 账本里根本没有某张表对应的版本 → **迁移文件没写**（本次就是这种）；
- `success=f` → 迁移执行失败，需要看 backend 日志。

### 第三步：对比两条通道的源码

```powershell
# H2 通道里有没有这张表
Select-String -Path backend\src\main\resources\schema-dev.sql -Pattern "CREATE TABLE IF NOT EXISTS"

# Flyway 通道里有哪些迁移
Get-ChildItem backend\src\main\resources\db\migration
```

判断规则：

- 两边都有 → 正常；
- 只在 `schema-dev.sql` → H2 能用、PG 缺表（本次）；
- 只在 `db/migration` → PG 能用、H2 缺表（同样要修 `schema-dev.sql`）。

### 第四步：看报错类型，别把“缺表”误判成“连错库”

| 报错 / SQLState | 含义 | 排查方向 |
|---|---|---|
| `42P01 relation "xxx" does not exist` | 表不存在 | 迁移欠账、schema 不对 |
| `3D000 database "xxx" does not exist` | 库不存在 | Adminer 里 Database 填错（如填了 `postgres` 而不是 `research_agent`） |
| `28P01 password authentication failed` | 认证失败 | 用户名/密码与 compose 的 `POSTGRES_*` 不一致 |
| `08001 / Connection refused` | 连不上 | 端口映射、容器没起、IPv6 回环干扰 |

> 经验：Adminer 里“登录成功但没表”，最常见就是 Database 选了 `postgres` 默认空库。业务表全在 `research_agent`。

---

<a id="修复"></a>
## 四、本次修复动作

### 4.1 新增 V5 迁移

新增 [V5__add_l1_tag_and_task_tag.sql](../../backend/src/main/resources/db/migration/V5__add_l1_tag_and_task_tag.sql)，内容与 `schema-dev.sql` 的等价 DDL 严格对齐：

- `l1_tag`：UUID 主键、`name` 唯一索引、`status` 普通索引、`create_time` / `update_time` 带时区；
- `task_tag`：`(task_id, tag_id)` 复合主键、`tag_id` 索引；
- 全部 `IF NOT EXISTS`，对已手工建过表的库也可重复执行；
- 索引名保持与 H2 侧一致（包括历史误命名 `uk_l1_tag_name`，它实际索引的是 `status`），避免两种库的 EXPLAIN 对照失去可比性。

### 4.2 让 V5 作用到现有 PG（三种方式）

| 方式 | 命令 | 适用 / 注意 |
|---|---|---|
| A. 容器 backend 执行（推荐） | `cd backend\docker; docker compose up -d --build backend`，然后 `docker compose stop backend` 释放 8080 | 最符合“容器拥有表结构”的设计；`--build` 是为了把新迁移打进镜像 |
| B. 本地 mvn 临时打开 Flyway | 先 `$env:SPRING_FLYWAY_ENABLED = "true"`，再 `cd backend; .\start-dev-docker.ps1` | 只用于一次性补迁移；环境变量优先级高于 profile 的 `enabled: false`，跑完执行 `Remove-Item Env:SPRING_FLYWAY_ENABLED` |
| C. Adminer 手工执行 DDL | 把 V5 内容贴进「SQL命令」 | 最快，但不进 `flyway_schema_history`，`down -v` 重建后丢失，只适合临时救急 |

> ⚠️ 用方式 B 时注意顺序问题：本地 jar 已包含 V5、而容器镜像还是旧的时候，下次启动容器 backend 会因“库里有 V5、jar 里没有”触发 Flyway 校验失败：
> `Detected applied migration not resolved locally: 5`。所以**先 `--build` 重建容器镜像，再启动容器**。

### 4.3 验证

```sql
-- 1) 表是否补齐（预期 14 张）
select count(*) from information_schema.tables
where table_schema = 'public' and table_type = 'BASE TABLE';

-- 2) 迁移账本是否记录 V5
select version, description, success, installed_on
from flyway_schema_history order by installed_rank desc limit 3;

-- 3) 结构是否与 H2 对齐
\d l1_tag
\d task_tag
```

本次实际结果：

- 表数量从 12 变为 **14**，新增 `l1_tag`、`task_tag`；
- `flyway_schema_history` 出现 `version=5 / success=t`；
- 接口验证：`GET /api/tags`、`GET /api/tags/{tagId}/tasks` 不再报 42P01。

---

<a id="防再犯"></a>
## 五、以后怎么做（防再犯）

### 5.1 改表结构时的强制清单

无论是加表、加列、加索引，提交前逐项打勾：

- [ ] 改 `backend/src/main/resources/schema-dev.sql`（H2 通道）；
- [ ] 新增 `backend/src/main/resources/db/migration/Vn__xxx.sql`（PG 通道），**不修改已执行的 V1–V5**；
- [ ] 两份 DDL 的表名、列类型、索引名保持一致；
- [ ] 全部使用 `IF NOT EXISTS`，兼容已手工改过的库；
- [ ] 在 dev-docker 环境实际验证：Adminer 能看到表 / `flyway_schema_history` 有新版本；
- [ ] 如果新增了接口，跑一次真实调用（启动不报错 ≠ 功能可用，纯 MyBatis 表没有 `ddl-auto` 兜底）；
- [ ] 更新相关文档中的表清单（例如 `backend/docker/README.md` 目前的“12 张表”已过期，应为 14 张）。

### 5.2 为什么仍然让 dev-docker 关闭 Flyway

| 方案 | 优点 | 代价 |
|---|---|---|
| **保持关闭（当前决策）**：表结构只由容器 backend 的 Flyway 管理 | 所有权清晰；本地调试进程不会在背后改共享 PG；迁移集始终与镜像一致 | 依赖人工纪律同步两条通道，漏写就会重现本次问题 |
| 打开 dev-docker 的 Flyway | 本地启动时自动补迁移，漏写概率低 | 迁移执行者变成“谁先启动谁执行”；本地 jar 与容器镜像版本不一致时容易出现 `Detected applied migration not resolved locally`；改迁移文件会触发 checksum 校验失败 |

当前选择是前者，并用 5.1 的清单兜底。若以后觉得纪律不可靠，再考虑后者，同时要接受“迁移归属变模糊”的代价。

### 5.3 迁移文件纪律

1. **已执行的迁移不可修改**：Flyway 会校验历史脚本 checksum，改 `V1`–`V5` 会导致启动失败；增量只能新增 `V6`、`V7`。
2. **版本号连续、描述清晰**：`V6__add_xxx.sql`，一个迁移只做一件事。
3. **可重复执行**：DDL 一律 `IF NOT EXISTS`，数据变更用 `ON CONFLICT DO NOTHING` 或先查后写。
4. **与 H2 脚本同源**：同一张表的两份 DDL 尽量复制粘贴，避免手写漂移。

### 5.4 可选增强（尚未实施）

- **自动比对**：写一个测试或脚本，解析 `schema-dev.sql` 里的 `CREATE TABLE` 表名，与 `information_schema.tables`（或 `db/migration` 的表名）做差集，缺表直接失败。
- **启动日志提示**：dev-docker 启动时打印当前 Flyway 版本与代码内最新迁移版本，方便一眼看出“库里落后”。
- **文档表清单自动化**：README 的表清单改为从 `flyway_schema_history` / `information_schema` 生成，避免手写过期。

---

<a id="原理"></a>
## 六、原理补充

### 6.1 Flyway 的工作方式

1. 启动时扫描 `classpath:db/migration`，按 `V{版本}__{描述}.sql` 排序；
2. 读 `flyway_schema_history`，找出未执行的版本；
3. 按顺序执行，每执行一个写入一行记录（版本、描述、checksum、耗时、是否成功）；
4. 对已执行脚本做 checksum 校验，被改动过就报错（默认 `validateOnMigrate=true`）。

因此：**只要迁移文件不存在，PG 永远不会“猜”出该建什么表**。这也是它与 Hibernate `ddl-auto=update` 的根本区别——Flyway 是显式、可审计的版本化迁移。

### 6.2 `spring.sql.init` 与 Flyway 的分工

- `spring.sql.init` 是 Spring Boot 的简单脚本执行器，适合本地 H2 的“每次都重跑幂等脚本”；
- Flyway 是带版本账本的迁移工具，适合 PG/生产；
- 两者同时开启会形成“双写”，本项目通过 profile 严格分开：H2 只走 `sql.init`，PG 只走 Flyway。

### 6.3 配置优先级

`$env:SPRING_FLYWAY_ENABLED="true"` 能覆盖 `application-dev-docker.yml` 的原因：Spring Boot 的外部化配置中，**操作系统环境变量优先级高于 profile 配置文件**；且 `SPRING_FLYWAY_ENABLED` 会按松散绑定映射到 `spring.flyway.enabled`。

### 6.4 `ddl-auto=validate` 的能力边界

- 只校验 JPA 实体映射与表结构是否一致；
- 纯 MyBatis POJO（本项目标签域）不在校验范围内；
- 所以“启动成功”不能证明“表结构齐全”，仍需接口级验证。

---

<a id="文件索引"></a>
## 附录 A：涉及文件索引

| # | 文件 | 作用 | 源码 |
|---|---|---|---|
| 1 | `V5__add_l1_tag_and_task_tag.sql` | 本次修复：标签两表迁移 | [本地](../../backend/src/main/resources/db/migration/V5__add_l1_tag_and_task_tag.sql) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/resources/db/migration/V5__add_l1_tag_and_task_tag.sql) |
| 2 | `schema-dev.sql` | H2 建表脚本（标签 DDL 在 180–208 行） | [本地](../../backend/src/main/resources/schema-dev.sql) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/resources/schema-dev.sql) |
| 3 | `application.yml` | Flyway 主配置 + `ddl-auto=validate` | [本地](../../backend/src/main/resources/application.yml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/resources/application.yml) |
| 4 | `application-dev.yml` | H2 通道：`sql.init` + 关闭 Flyway | [本地](../../backend/src/main/resources/application-dev.yml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/resources/application-dev.yml) |
| 5 | `application-dev-docker.yml` | 本地 mvn 连 Docker PG：Flyway/init 全关 | [本地](../../backend/src/main/resources/application-dev-docker.yml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/resources/application-dev-docker.yml) |
| 6 | `TagEntity.java` | 纯 MyBatis POJO（无 JPA 注解，validate 不覆盖） | [本地](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/entity/l1Tag/TagEntity.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/persistence/entity/l1Tag/TagEntity.java) |
| 7 | `application-docker.yml` | 容器内 profile（继承主配置 Flyway） | [本地](../../backend/src/main/resources/application-docker.yml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/resources/application-docker.yml) |
| 8 | `docker-compose.yml` | PG / Adminer 服务定义 | [本地](../../backend/docker/docker-compose.yml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/docker/docker-compose.yml) |
| 9 | `docker/README.md` | Adminer 登录与表清单（“12 张表”待更新为 14） | [本地](../../backend/docker/README.md) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/docker/README.md) |

---

<a id="时间线"></a>
## 附录 B：时间线与验证记录

| 时间 | 事件 |
|---|---|
| 2026-11-14 | Docker 环境首次建库，暴露 `audit_log` / `version` / `idempotency_key` 欠账，补 `V3`、`V4` |
| 2026-11-26 | L1 标签 CRUD（`4ea37f2`）只改 `schema-dev.sql` |
| 2026-12-05 | L3 查询增强（`d9f5934`）继续只改 `schema-dev.sql` |
| 2026-12-06 | Adminer 发现 PG 缺 `l1_tag` / `task_tag`；新增 V5；Flyway 执行成功（`installed_rank=5`，10:51） |
| 2026-12-08 | 补造演示数据并做 EXPLAIN 验证；整理本文档 |

验证记录（2026-12-08 实测）：

```text
public 库表总数：14
l1_tag 行数：4      （Spring / PostgreSQL / MyBatis / 分布式）
task_tag 行数：12   （3 个任务 × 4 个标签）
research_task 行数：3
flyway_schema_history：V1–V5 全部 success=t
```

补充观察（EXPLAIN 相关，避免误判）：

- 表只有十几行时，PostgreSQL 对 `task_tag` 可能选择 `Seq Scan` 而不是 `idx_task_tag_tag_id`，这是**成本最优**而非索引失效；
- 要演示索引命中，可造几百上千行数据，或临时 `SET LOCAL enable_seqscan = off` 做对照；
- 更新统计信息 `ANALYZE task_tag;` 后，估算行数会从 6 收敛到 3，计划也可能随之改变。
