# 17 · Prometheus、PromQL 与可观测栈速查

> **一句话先懂 4 个主角**：
> - **Micrometer**：Java / Spring Boot 里的**“监控指标门面”**（类似日志界的 SLF4J），业务代码只面向它埋点，底层无缝吐给 Prometheus 等监控系统；
> - **Prometheus**：开源**时序指标数据库（TSDB，Time-Series Database，专门按时间戳存数值曲线的数据库）与拉取式采集引擎**，定时访问应用的 `/actuator/prometheus` 拉数据并支持 PromQL 查询与告警；
> - **Grafana**：开源**可视化监控大盘平台**，把 Prometheus 里冰冷的时序数字画成实时折线图、P99 延迟曲线与仪表盘；
> - **Zipkin**：轻量级**分布式链路追踪系统（APM，Application Performance Monitoring，应用性能监控）**，用同一个 `traceId` 把一次请求穿透 Controller → 缓存 → 数据库的每段耗时串成可视化瀑布图。
>
> **定位**：Prometheus / Grafana / Zipkin 运维 CLI 与 HTTP API、`prometheus.yml` 全量指令逐行精读、四大指标类型、PromQL（Prometheus Query Language，Prometheus 专用时序查询语言）黄金信号与 JVM / HikariCP / A8 实战表达式，以及 **带正反实例对照的 6 大生产高危红线**。
> **返回总览**：[00 · 开发速查手册总索引](./00·总索引.md) ｜ **关联课程**：[A8 · 可观测全栈大盘与性能压测闭环](../高级后端进阶/A8·可观测全栈大盘与性能压测闭环.md) / [L7 · 可观测](../实战需求/L7·可观测.md)

---

## 目录

- [一、四大指标类型速查与最小 Micrometer 埋点代码](#prom-1)
- [二、Docker 可观测栈运维与 HTTP API 命令速查（PowerShell 5.1）](#prom-2)
- [三、`prometheus.yml` 与 Grafana 自动预置配置全量逐行精读](#prom-3)
- [四、⭐ PromQL 高频生产查询语法全解（黄金信号 + JVM + 连接池 + A8 实测）](#prom-4)
  - [4.1 PromQL 核心函数对照表（`rate` / `irate` / `increase` / `histogram_quantile`）](#prom-4-1)
  - [4.2 生产必查 12 条 PromQL 模板（直接复制到 `localhost:9090` 可跑）](#prom-4-2)
- [五、⚠️ 六大可观测生产高危红线（全部配 ❌ 错误 vs ✅ 正确实例对照）](#prom-5)

---

<a id="prom-1"></a>
## 一、四大指标类型速查与最小 Micrometer 埋点代码

Prometheus 世界里，所有监控数据本质都是 **带标签键值对（Labels）的时间戳浮点数序列**，分为 4 种基础类型：

| 指标类型 | 变化规律 | 生活 / 前端类比 | 典型监控项 | 配套 PromQL 核心函数 |
|---|---|---|---|---|
| **Counter（计数器）** | **只增不减**（进程重启才归零） | 汽车总里程表、页面累计 PV | HTTP 请求总数、慢接口次数、DB 查询总数、异常总数 | 必须套 `rate()` / `irate()` / `increase()` 算速率或增量 |
| **Gauge（仪表盘）** | **可升可降**（瞬时快照值） | 汽车当前时速、房间温度计、当前在线人数 | JVM 堆内存已用、HikariCP 活跃连接数、CPU 使用率、活跃线程数 | 直接查瞬时值，或 `avg_over_time()` / `max_over_time()` |
| **Histogram（直方图）⭐** | 服务端按预设耗时桶（`le` = Less or Equal，小于等于某阈值）累计计数 | 把快递耗时按 `<10ms`、`<50ms`、`<200ms` 分类放进不同抽屉 | HTTP 接口耗时（`http_server_requests_seconds_bucket`）、A8 压测耗时 | **`histogram_quantile(0.99, sum by (le) (rate(..._bucket[1m])))`**（支持跨多实例聚合算全局 P99！） |
| **Summary（摘要）** | 客户端本地直接算好分位值上报 | 快递站自己算好自己站点的 P99 写进报表 | 少量单机 SDK 指标 | **不能跨实例加权平均！** 微服务集群首选 Histogram |

```java
// 10~22 行最小 Micrometer 埋点示范（同时自动导出给 /actuator/prometheus 与 Zipkin 子 Span）
// ① Counter：统计数据库 SQL 累计往返次数（只增不减，低基数 mode 标签仅 2 个枚举值！）
Counter.builder("a8.bench.db.queries.total")
        .description("累计执行的数据库 SQL 往返次数")
        .tag("mode", mode) // ⚠️ 严禁放 userId / orderId 等高基数动态值！
        .register(meterRegistry)
        .increment(dbQueries);

// ② Timer + Histogram 桶：开启 publishPercentileHistogram() 才能在 Grafana 用 PromQL 算 P95/P99
Timer.builder("a8.bench.duration")
        .description("压测对比接口业务耗时分布")
        .tag("mode", mode)
        .publishPercentileHistogram()
        .register(meterRegistry)
        .record(elapsedMs, TimeUnit.MILLISECONDS);

// ③ Spring Boot 3 Observation API：一次埋点同时产出 Prometheus 耗时指标 + Zipkin 链路子 Span！
List<TagSummaryPo> rows = Observation.createNotStarted("a8.db.batch-summary", observationRegistry)
        .lowCardinalityKeyValue("mode", "optimized")
        .observe(() -> taskTagMapper.selectTagSummaryBatch(limit));
```
> 完整源码：[A8ObservabilityBenchService.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/observability/A8ObservabilityBenchService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/observability/A8ObservabilityBenchService.java) ｜ [TagMetrics.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/observability/l1Tag/TagMetrics.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/observability/l1Tag/TagMetrics.java)

### 指标来源 3 层与 4 种 Java 手动埋点速选表

| 来源 / 方式 | 典型项 / 核心 API | 适用场景与关键提醒 |
|---|---|---|
| **开箱自带（0 配置）** | `jvm_*`、`system_cpu_usage`、`http_server_requests_seconds_*`、`hikaricp_connections_*` | 引入 `actuator` + `micrometer-registry-prometheus` 即刻拥有，绝不重复造轮子 |
| **`yml` 配置激活** | `percentiles-histogram`（开 P99 桶）、`server.tomcat.mbeanregistry.enabled: true`（开 Tomcat 忙线程）、`management.metrics.tags.*` | 默认关闭的进阶底座能力，只改 `application.yml` 不写 Java 代码 |
| **手动 ① · `MeterRegistry`** | `Counter` / `Gauge` / `Timer` 编程式埋点 | 业务计数（Token / SQL 次数）、瞬时水位（待投递队列数）、自定义耗时 |
| **手动 ② · `ObservationRegistry`** | `Observation.createNotStarted(...).lowCardinalityKeyValue(...).highCardinalityKeyValue(...)` | 一次埋点同时产出 Prometheus 指标 + Zipkin Span，API 层天然隔离高基数 Tag |
| **手动 ③ · `@Observed` / `@Timed`** | 贴在 Spring Bean 方法上声明式埋点 | ⚠️ **必须在配置类注册 `ObservedAspect` / `TimedAspect` Bean 才生效**，且避开 `this` 自调用 |
| **手动 ④ · 自定义 AOP 切面** | `@Around("within(...)")` 统一收口（如 `TagSlowApiAspect`） | 给一整层 Controller / Domain 批量统计耗时与慢接口告警，业务代码零侵入 |

> 完整对比代码与避坑详解见 [A8 讲义 Q6](../高级后端进阶/A8·可观测全栈大盘与性能压测闭环.md#a8-qa-6)。

---

<a id="prom-2"></a>
## 二、Docker 可观测栈运维与 HTTP API 命令速查（PowerShell 5.1）

| 命令 / 接口 | 常用参数 / 写法 | 作用与简明示例 | 适用场景 / 注意事项 |
|---|---|---|---|
| `docker compose --profile observability up -d prometheus grafana zipkin` | `--profile observability` + 显式服务名 | 一键拉起 `research-prometheus`（9090）、`research-grafana`（3001）、`research-zipkin`（9411） | ⚠️ 务必显式写出 3 个服务名，避免 compose 顺手拉起容器版 `research-backend` 抢占宿主机 8080 端口；内存吃紧时先 `docker stop research-elasticsearch` |
| `POST /-/reload` | Prometheus 需启用 `--web.enable-lifecycle` | **零停机热重载 `prometheus.yml`**，无需重启容器 | 改完抓取目标/间隔后执行 `curl.exe --noproxy "*" -X POST http://127.0.0.1:9090/-/reload` |
| `GET /api/v1/targets` | Prometheus HTTP API | 查看全部抓取目标的 `health`（`up`/`down`）、`lastScrape`、`lastError` | Grafana 没数据时**第一步就查它**，确认后端是不是 `health="up"` |
| `GET /api/v1/query` | `--data-urlencode "query=..."` | 命令行即时执行任意 PromQL 表达式并拿 JSON 数值 | 自动化压测脚本采集优化前后 P99 / QPS 极好用 |
| `GET /actuator/prometheus` | Spring Boot Actuator 端点 | 查看应用暴露给 Prometheus 的原始 OpenMetrics 文本指标 | 先用 `Select-String` 确认目标指标名是否已导出 |
| `GET /api/v2/traces` | `?serviceName=...&limit=5` | Zipkin HTTP API 拉取最近 N 条完整分布式调用链 Span 数组 | 命令行秒查某次请求的 Span 数量、耗时与 N+1 阶梯明细 |

```powershell
# 1. 拉起本项目可观测全家桶（显式指定 3 个服务名，不启动容器版 backend 抢占 8080）
cd d:\project\lcc-github\ai-agent-explorer\backend\docker
docker compose --profile observability up -d prometheus grafana zipkin

# 2. 检查 Prometheus 是否成功抓到宿主机 Spring Boot（health 必须为 up）
curl.exe --noproxy "*" -s "http://127.0.0.1:9090/api/v1/targets"

# 3. 零停机热重载 prometheus.yml
curl.exe --noproxy "*" -X POST "http://127.0.0.1:9090/-/reload"

# 4. 命令行查 PromQL：看 A8 优化前/后累计 SQL 往返次数（PowerShell 5.1 含引号的表达式建议用 EscapeDataString 避免剥引号）
$q = [Uri]::EscapeDataString('sum by (mode) (a8_bench_db_queries_total{application="research-agent-backend"})')
curl.exe --noproxy "*" -s "http://127.0.0.1:9090/api/v1/query?query=$q"

# 5. 查 Zipkin 最近 3 条分布式追踪链（确认 Span 已上报）
curl.exe --noproxy "*" -s "http://127.0.0.1:9411/api/v2/traces?serviceName=research-agent-backend&limit=3"

# 6. 用完随时停掉释放内存（数据保留在 prometheus-data / grafana-data 卷中）
docker stop research-prometheus research-grafana research-zipkin
```

---

<a id="prom-3"></a>
## 三、`prometheus.yml` 与 Grafana 自动预置配置全量逐行精读

> 对应真实文件：
> - [backend/docker/observability/prometheus.yml](../../backend/docker/observability/prometheus.yml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/docker/observability/prometheus.yml)
> - [backend/docker/observability/grafana/provisioning/datasources/prometheus.yml](../../backend/docker/observability/grafana/provisioning/datasources/prometheus.yml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/docker/observability/grafana/provisioning/datasources/prometheus.yml)
> - [backend/docker/observability/grafana/dashboards/research-agent-a8.json](../../backend/docker/observability/grafana/dashboards/research-agent-a8.json) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/docker/observability/grafana/dashboards/research-agent-a8.json)

| 配置文件 / 指令 | 本项目写法 | 作用与底层原理 | 生产建议 / 注意事项 |
|---|---|---|---|
| `global.scrape_interval` | `5s` | Prometheus 每隔多久主动发一次 HTTP GET 拉取各目标指标 | 学习/压测设 `5s` 曲线够丝滑；生产常用 `15s~30s`（过短会显著放大 TSDB 磁盘写入与 CPU） |
| `global.evaluation_interval` | `5s` | 告警规则（Alerting Rules）与记录规则（Recording Rules）的评估周期 | 通常与 `scrape_interval` 一致 |
| `scrape_configs[].job_name` | `research-agent-backend` | 采集任务名称，会自动作为 `job="research-agent-backend"` 标签贴在每条抓取指标上 | 按微服务名划分 job，方便多服务聚合查询 |
| `metrics_path` | `'/actuator/prometheus'` | 目标服务的指标路径（Prometheus 默认是 `/metrics`，Spring Boot Actuator 必须显式改为 `/actuator/prometheus`） | 漏改会一直报 404，Target 显示 `DOWN` |
| `scrape_timeout` | `4s` | 单次抓取 HTTP 超时上限（**必须小于 `scrape_interval`**） | 如果应用 Full GC 卡顿超 4s，当次采样记为丢点（`up == 0`） |
| `targets` | `["host.docker.internal:8080"]` | 容器内访问宿主机 8080 端口的标准地址（配合 Compose `extra_hosts: host.docker.internal:host-gateway`） | 若后端也跑在同 Compose 网络内，改用服务名 `backend:8080`；K8s 生产用 `kubernetes_sd_configs` 自动发现 Pod |
| `--storage.tsdb.retention.time` | `7d`（Compose 启动参数） | TSDB 本地块文件保留天数，超期自动删除防撑爆磁盘 | 生产常留 `15d~30d`，长周期历史归档用 Thanos / VictoriaMetrics / Mimir |
| `--web.enable-lifecycle` | Compose 启动参数 | 允许通过 `POST /-/reload` 热加载配置，免重启容器 | ⚠️ 生产务必仅对内网开放 9090 端口，禁止公网访问 `/-/reload` 或 `/-/quit` |
| `Grafana provisioning` | 挂载 `/etc/grafana/provisioning` + `/var/lib/grafana/dashboards` | **“监控即代码（Monitoring as Code）”**：容器一启动就自动创建 Prometheus 数据源并导入 `research-agent-a8.json` 专属大盘，告别每次重建容器重配大盘 | 配合环境变量 `GF_DASHBOARDS_DEFAULT_HOME_DASHBOARD_PATH` 实现打开 `http://127.0.0.1:3001` 首页即直达大盘 |
| `Zipkin STORAGE_TYPE` | `mem` + `JAVA_OPTS="-Xms128m -Xmx256m"` | 纯内存存储链路 Span，零外部库依赖、极省内存 | 生产需改为 `elasticsearch` 或 `mysql`/`cassandra` 持久化 |

---

<a id="prom-4"></a>
## 四、⭐ PromQL 高频生产查询语法全解（黄金信号 + JVM + 连接池 + A8 实测）

<a id="prom-4-1"></a>
### 4.1 PromQL 核心函数对照表（`rate` / `irate` / `increase` / `histogram_quantile`）

| PromQL 函数 / 语法 | 英文含义与白话本质 | 适用指标类型 | 怎么选 / 避坑提醒 |
|---|---|---|---|
| `rate(m[1m])` | 计算区间向量在过去 1 分钟内的**平均每秒增长率**（自动处理进程重启 Counter 归零！） | **仅限 Counter** | **告警与画平滑 QPS 曲线首选**；区间窗口至少是 `scrape_interval` 的 **4 倍**（如 `5s` 采集 → 至少 `[20s]` 或 `[1m]`） |
| `irate(m[1m])` | Instant Rate：只取窗口内**最后 2 个采样点**算瞬时斜率 | **仅限 Counter** | 适合肉眼捕捉**秒级尖峰毛刺**，但⚠️ **绝不用于告警规则**（单个抖动点就会误报！） |
| `increase(m[5m])` | 过去 5 分钟内的**总增量次数**（本质 = `rate(m[5m]) * 300`） | **仅限 Counter** | 看“最近 5 分钟一共报了多少次 500 错误 / 跑了多少次 SQL” |
| `sum by (label) (...)` | 按指定标签分组求和（类比 SQL `GROUP BY label`） | 全部 | 聚合多实例、多 URI 时必用；反向排除用 `sum without (instance)` |
| `histogram_quantile(0.99, ...)` | 根据直方图各 `le` 桶的速率分布插值推算 **P99 分位延迟**（99% 的请求快于该值） | **仅限 Histogram `_bucket`** | ⚠️ 内层**必须保留 `le` 标签**（`sum by (le, ...)`）且套 `rate(...[1m])`，详见下方红线 #2！ |
| `clamp_min(x, 1)` | 下限钳制（如果 `x < 1` 则返回 `1`） | 全部 | 算缓存命中率/错误率时给分母兜底，防止冷启动无流量时除以 0 出现 `NaN` |

<a id="prom-4-2"></a>
### 4.2 生产必查 12 条 PromQL 模板（直接复制到 `localhost:9090` 可跑）

| 监控维度 | PromQL 实战表达式 | 白话作用 | 健康 / 报警判读标准 |
|---|---|---|---|
| **流量 · 总 QPS** | `sum(rate(http_server_requests_seconds_count{application="research-agent-backend"}[1m]))` | 应用每秒处理的 HTTP 请求总数 | 与压测目标/业务高峰趋势一致 |
| **错误 · 5xx 错误率 (%)** | `sum(rate(http_server_requests_seconds_count{status=~"5.."}[1m])) / clamp_min(sum(rate(http_server_requests_seconds_count[1m])), 0.001) * 100` | 服务端 5xx 异常占总请求百分比 | 平时应为 `0%`；生产持续 `> 0.5%` 或 `> 1%` 立刻告警 |
| **延迟 · 接口 P99 (ms)** | `histogram_quantile(0.99, sum by (le, uri) (rate(http_server_requests_seconds_bucket{application="research-agent-backend"}[1m]))) * 1000` | 每个接口最慢的 1% 长尾响应耗时（毫秒） | 普通查询 `< 100ms` 优、`> 500ms` 须排查（比 Avg 真实得多！） |
| **A8 · 前后 P99 对比 (ms)** | `histogram_quantile(0.99, sum by (le, mode) (rate(a8_bench_duration_seconds_bucket[1m]))) * 1000` | 同图直接对比 `naive`（N+1）vs `optimized`（批量+缓存）的 P99 | 优化后曲线断崖式下跌 80%+ |
| **A8 · SQL 往返总次数** | `sum by (mode) (a8_bench_db_queries_total)` | 直观对比优化前/后打到 PostgreSQL 的 SQL 次数 | `naive` 呈千级暴涨，`optimized` 几乎停在 `1` 不动 |
| **A8 · 缓存命中率 (%)** | `sum(a8_bench_cache_requests_total{result="hit"}) / clamp_min(sum(a8_bench_cache_requests_total), 1) * 100` | 优化接口走缓存拦截了多少流量 | 预热后应稳定在 `95% ~ 99.9%` |
| **饱和度 · Hikari 活跃连接** | `hikaricp_connections_active{application="research-agent-backend"}` | 当前正在执行 SQL 的数据库连接数 | 持续贴近 `hikaricp_connections_max`（默认 10）说明 DB 成瓶颈 |
| **饱和度 · Hikari 排队线程** | `hikaricp_connections_pending{application="research-agent-backend"}` | 拿不到数据库连接而被迫阻塞排队的业务线程数 | **正常必须为 `0`！** 只要持续 `> 0` 说明连接池已被慢 SQL / N+1 打满 |
| **JVM · 堆内存使用率 (%)** | `sum(jvm_memory_used_bytes{area="heap"}) / sum(jvm_memory_max_bytes{area="heap"}) * 100` | 当前堆已用占 `-Xmx` 上限百分比 | 正常锯齿状波动 `< 75%`；若 GC 后基线持续单调爬升 = 疑似内存泄漏 |
| **JVM · 每秒 GC 停顿 (ms/s)** | `rate(jvm_gc_pause_seconds_sum[1m]) * 1000` | 平均每秒花在 GC STW（Stop-The-World，全局暂停）上的毫秒数 | `< 20ms/s`（<2%）健康；`> 100ms/s` 说明 GC 抖动严重 |
| **JVM · 活跃线程数** | `jvm_threads_live_threads{application="research-agent-backend"}` | 当前 JVM 内全部存活线程数 | 持续暴涨不回落 = 线程池泄漏或无界新建线程 |
| **存活 · 节点心跳探活** | `up{job="research-agent-backend"}` | Prometheus 最近一次抓取该实例是否成功（`1`=存活，`0`=宕机/超时） | 持续 30s 为 `0` 触发 P0 宕机告警 |

---

<a id="prom-5"></a>
## 五、⚠️ 六大可观测生产高危红线（全部配 ❌ 错误 vs ✅ 正确实例对照）

### 红线 1：高基数标签爆炸（High Cardinality Explosion）打爆 Prometheus 内存
Prometheus 会把「**指标名 + 每一组不同的标签值组合**」当成一条独立时间序列常驻内存倒排索引。
```java
// ❌ 错误写法：把动态 userId / orderId / traceId 塞进 Metric Tag！
// 后果：100 万个用户访问一次 = 在 Prometheus 里炸出 100 万条时间序列 -> TSDB 内存瞬间 OOM 崩溃！
Counter.builder("order.create.total")
        .tag("userId", currentUser.getId().toString())
        .tag("orderNo", orderNo)
        .register(meterRegistry).increment();

// ✅ 正确写法：Metric Tag 只放有限个数的低基数枚举值（通常 < 50 种）；动态 ID 放日志/Trace Span 里！
Counter.builder("order.create.total")
        .tag("channel", "web")       // 枚举值：web / app / miniapp
        .tag("outcome", "success")   // 枚举值：success / failure
        .register(meterRegistry).increment();
```

### 红线 2：算 `histogram_quantile` 漏留 `le` 标签或忘套 `rate()`
```promql
# ❌ 错误写法 1：sum by (mode) 把 le 桶边界标签聚没了 -> PromQL 直接报错/无曲线！
histogram_quantile(0.99, sum by (mode) (rate(a8_bench_duration_seconds_bucket[1m])))

# ❌ 错误写法 2：忘套 rate()，直接对历史累计桶算分位 -> 算的是“从进程启动至今的历史平均 P99”，当前爆发慢查询完全看不出来！
histogram_quantile(0.99, sum by (le, mode) (a8_bench_duration_seconds_bucket))

# ✅ 正确写法：先 rate([1m]) 取最近 1 分钟窗口速率 -> 再 sum by (le, 业务分组) 保留桶边界 -> 最后算 0.99 分位！
histogram_quantile(0.99, sum by (le, mode) (rate(a8_bench_duration_seconds_bucket[1m]))) * 1000
```

### 红线 3：混淆 Counter 与 Gauge 的查询函数
```promql
# ❌ 错误写法：直接画 Counter 原始曲线 -> 是一条永远单调往右上角爬的斜线，根本看不出当前 QPS 是高还是低！
http_server_requests_seconds_count{application="research-agent-backend"}

# ❌ 错误写法：对 Gauge（如内存/活跃连接）套 rate() -> 内存释放下降时算出负数，彻底失去物理意义！
rate(jvm_memory_used_bytes{area="heap"}[1m])

# ✅ 正确写法：Counter 必配 rate()/increase() 算每秒速率；Gauge 直接看瞬时值或 avg_over_time()！
sum(rate(http_server_requests_seconds_count{application="research-agent-backend"}[1m]))
sum(jvm_memory_used_bytes{area="heap"})
```

### 红线 4：把 `/actuator/prometheus` 与 `/actuator/env` 暴露在公网 Nginx 入口
```nginx
# ❌ 错误写法：Nginx 直接把所有路径透传给 Spring Boot，公网黑客可直接 curl 扒走你的内部拓扑与环境变量！
location / {
    proxy_pass http://127.0.0.1:8080;
}

# ✅ 正确写法：边缘网关明确封堵 /actuator/，或用 management.server.port=9001 把监控端点隔离在仅内网可达的运维端口！
location ^~ /actuator/ {
    deny all;
    return 403;
}
```

### 红线 5：`@SpringBootTest` 单测里访问 `/actuator/prometheus` 返回 404（本课真机实测踩坑）
```java
// ❌ 错误写法：Spring Boot 3 为加速单测，默认在测试环境禁用外部 Metrics 导出注册表 -> /actuator/prometheus 直接 404！
@SpringBootTest
@AutoConfigureMockMvc
class MyMetricsTest { ... }

// ✅ 正确写法：测试类显式加上 @AutoConfigureObservability，启用 Prometheus 注册表与观测端点！
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
class A8ObservabilityIntegrationTest { ... }
```

### 红线 6：高并发生产环境把链路追踪采样率写死 `1.0`（100% 全量上报）
```yaml
# ❌ 错误写法：QPS 5,000 的线上服务全量 100% 上报 Span -> 每次请求发几十个 Span 把网卡、应用 CPU 和 Zipkin/ES 直接打垮！
management:
  tracing:
    sampling:
      probability: 1.0

# ✅ 正确写法：本地学习/压测排障用 1.0 看全貌；生产环境按流量调低至 0.01~0.1（1%~10% 头部采样），
#   或在 OpenTelemetry Collector 层开启尾部采样（Tail-Based Sampling：正常请求抽样 1%，报错/慢请求 100% 必留！）
management:
  tracing:
    sampling:
      probability: ${APP_TRACING_SAMPLING_PROBABILITY:0.05}
```
