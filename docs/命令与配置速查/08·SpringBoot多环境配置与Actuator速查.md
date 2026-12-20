# 08 · Spring Boot 多环境配置矩阵 + JVM / Actuator 速查

> **定位**：理清本项目 **10 份 `application-*.yml` Profile 配置矩阵** 与 **5 个启动脚本** 各自干什么、Spring Boot 配置覆盖优先级、JVM 高频启动参数（`-X` / `-XX` / `-D`），以及 Actuator 排障 `curl` 命令速查。
> **返回总览**：[00 · 命令与配置速查总索引](./00·总索引.md) ｜ **关联课程**：[SpringBoot配置读取方式全解](../服务架构/SpringBoot配置读取方式全解.md) / [L7·可观测](../实战需求/L7·可观测.md) / [SB5·Actuator与Micrometer可观测性](../SpringBoot实战/SB5·Actuator与Micrometer可观测性.md)

---

## 目录

- [一、本项目 10 份 `application-*.yml` 全景矩阵](#sb-1)
- [二、本项目 5 个启动脚本分工对照](#sb-2)
- [三、配置优先级速记（谁覆盖谁？避坑红线）](#sb-3)
- [四、JVM 高频启动参数速查（`-X` / `-XX` / `-D`）](#sb-4)
- [五、Actuator 可观测与排障 `curl` 命令速查](#sb-5)

---

<a id="sb-1"></a>
## 一、本项目 10 份 `application-*.yml` 全景矩阵

> 目录位置：`backend/src/main/resources/`

| 配置文件 | 定位与作用 | 数据源 / 中间件形态 | 典型激活方式 |
|---|---|---|---|
| **[application.yml](../../backend/src/main/resources/application.yml)** | **全局公共基线配置**（永远加载） | 默认值指向 PG(`5432`) / Redis(`6379`) / Kafka(`9092`) / Nacos(`192.168.157.129:30048`)；Flyway 默认开启；XXL-Job 默认关闭 | 自动加载（基底层） |
| **[application-dev-docker.yml](../../backend/src/main/resources/application-dev-docker.yml)** | ⭐ **日常开发首选**：本机 Maven 直连 Docker 真实中间件栈 | PostgreSQL + Flyway + Redis + Kafka + 本地 Docker Nacos + XXL-Job（MyBatis 持久化） | `.\start-dev-docker.ps1`（`SPRING_PROFILES_ACTIVE=dev-docker`） |
| **[application-docker.yml](../../backend/src/main/resources/application-docker.yml)** | **全容器化运行**（backend 也跑在 Docker 里） | 容器内网服务名互访（`postgres:5432` / `redis:6379` / `kafka:9092` / `nacos:8848`） | `docker compose up -d backend` |
| **[application-dev.yml](../../backend/src/main/resources/application-dev.yml)** | 早期零依赖本地开发模式 | H2 本地文件数据库 + `schema-dev.sql`（不依赖 Docker） | `.\start-dev.ps1` |
| **[application-lite.yml](../../backend/src/main/resources/application-lite.yml)** | **单元测试 / 极速轻量模式** | H2 内存库，关闭 Nacos / Redis / Kafka / XXL-Job | 测试类 `@ActiveProfiles("lite")` |
| `application-jpa.yml` | 持久化切换片段：切回 JPA 模式 | `app.persistence.mode=jpa` | 叠加 profile（如 `dev,jpa`） |
| `application-mybatis.yml` | 持久化切换片段：切到 MyBatis 模式 | `app.persistence.mode=mybatis` | `.\start-dev-mybatis.ps1` |
| `application-redis.yml` | 专项学习片段：单独开启 Redis 缓存 | 配合老模式实验缓存 | 叠加 profile |
| `application-kafka.yml` | 专项学习片段：单独开启 Kafka | 配合老模式实验 MQ | 叠加 profile |
| `application-llm.yml` | LLM 模型相关覆盖配置 | OpenAI / LangChain4j 参数 | 按需叠加 |

---

<a id="sb-2"></a>
## 二、本项目 5 个启动脚本分工对照

> 目录位置：`backend/`

| 脚本 | 激活的 Profile | 特点与推荐使用场景 |
|---|---|---|
| ⭐ **[start-dev-docker.ps1](../../backend/start-dev-docker.ps1)** | `dev-docker` | **主力推荐**：自动拉起全套 Docker 中间件 + Adminer / Redis Insight / Kafka UI，本机跑 Maven（详见 [02·Docker与Compose 第五节](./02·Docker与Compose.md#docker-5)） |
| `start-dev.ps1` | `dev` | 纯 H2 零中间件模式，禁用 Nacos 配置中心 |
| `start-dev-mybatis.ps1` | `dev,mybatis` | H2 + MyBatis 练习模式 |
| `start-dev-mybatis-full.ps1` | `dev,mybatis,...` | MyBatis 完整功能调试脚本 |
| `start.ps1` | 默认 / 通用 | 通用启动封装 |

---

<a id="sb-3"></a>
## 三、配置优先级速记（谁覆盖谁？避坑红线）

Spring Boot 读取同一配置项时，**越靠前优先级越高**（后面的被前面的覆盖）：

```text
1. 命令行参数          --server.port=9090
2. JVM 系统属性        -Dserver.port=9090
3. 操作系统环境变量    SERVER_PORT=9090（或 SPRING_DATASOURCE_URL=...）
4. Nacos 配置中心      optional:nacos:research-agent-backend.yaml
5. 激活的 Profile      application-dev-docker.yml
6. 主配置文件          application.yml
7. 代码里的默认值      @Value("${app.foo:defaultVal}")
```

**三个实测踩坑红线（务必记住）**：
1. **`${ENV_NAME:defaultValue}` 写法**：例如 `server-addr: ${NACOS_ADDR:192.168.157.129:30048}`，意思是“优先读环境变量 `NACOS_ADDR`，没设就用冒号后面的默认值”；
2. **`spring.config.import` 早于 Profile 生效**：连 Nacos 的地址必须靠环境变量 `NACOS_ADDR` 注入，只写在 `application-dev-docker.yml` 里盖不住引导阶段；
3. **非官方 Starter 配置放顶层**：像 `xxl.job.enabled` 不是 Spring Boot 官方配置，必须与 `spring:` 平级写在顶层，错缩进到 `spring:` 下面会永远读不到。

---

<a id="sb-4"></a>
## 四、JVM 高频启动参数速查（`-X` / `-XX` / `-D`）

```bash
# 容器化 Java 生产标准启动模板（本项目 backend/Dockerfile 同款）
java -XX:MaxRAMPercentage=75.0 -XX:+UseG1GC -Djava.net.preferIPv4Stack=true -jar /app/app.jar
```

| 参数类别 | 常见参数 | 作用与场景 |
|---|---|---|
| **堆内存（传统物理机/VM）** | `-Xms512m -Xmx512m` | 初始堆 / 最大堆内存（生产一般设成一样，避免频繁扩缩堆抖动） |
| **堆内存（Docker/K8s 容器必用）** | `-XX:MaxRAMPercentage=75.0` | **容器推荐**：按容器内存上限（`limits.memory`）的 75% 自动算最大堆，留 25% 给元空间/线程栈/堆外内存，防 `OOMKilled` |
| **垃圾回收器** | `-XX:+UseG1GC` | 启用 G1 回收器（JDK 21 默认也是 G1，显式写明更清晰） |
| **OOM 留现场** | `-XX:+HeapDumpOnOutOfMemoryError`<br>`-XX:HeapDumpPath=/tmp/heap.hprof` | 发生 OOM 时自动导出内存快照，供 MAT / JProfiler 事后分析内存泄漏 |
| **网络与代理（`-D` 系统属性）** | `-Djava.net.preferIPv4Stack=true` | 强制走 IPv4，避开 Windows WSL2 `wslrelay` 占用 IPv6 `[::1]` 导致的 `Connection refused` |
| **Spring Profile 覆盖** | `-Dspring.profiles.active=dev-docker` | 启动时指定生效的 Profile |
| **全局注入变量** | `JAVA_TOOL_OPTIONS="..."` | 环境变量：本机或容器里**任何** Java 进程启动时自动附带其中的参数 |

---

<a id="sb-5"></a>
## 五、Actuator 可观测与排障 `curl` 命令速查

本项目 `application.yml` 已暴露 `health, info, env, metrics` 四个端点（⚠️ 线上生产建议关闭 `env`，防止泄露敏感配置）：

```powershell
# 1. 整体健康状态 + 各组件明细（含 DB / Redis / Kafka / 自定义 L7 tagDomain 探针）
curl.exe -s http://localhost:8080/actuator/health

# 2. K8s 探针专用端点（对应 03·K8s 文档中的 readinessProbe / livenessProbe）
curl.exe -s http://localhost:8080/actuator/health/readiness
curl.exe -s http://localhost:8080/actuator/health/liveness

# 3. 查看应用元数据（版本、模块信息）
curl.exe -s http://localhost:8080/actuator/info

# 4. 列出所有已注册的 Micrometer 指标名称（含 L7 自定义指标 l1.tag.*）
curl.exe -s http://localhost:8080/actuator/metrics

# 5. 查询某一个具体指标的数值（如标签查询次数、JVM 已用内存、HTTP 请求耗时）
curl.exe -s http://localhost:8080/actuator/metrics/jvm.memory.used
curl.exe -s http://localhost:8080/actuator/metrics/http.server.requests

# 6. 排查“某个配置项到底从哪读的、当前生效值是什么”（本地排障神器）
curl.exe -s http://localhost:8080/actuator/env/spring.datasource.url
curl.exe -s http://localhost:8080/actuator/env/app.persistence.mode
```

> **PowerShell 提示**：在 Windows PowerShell 5.1 中，裸写 `curl` 默认是 `Invoke-WebRequest` 别名；写 `curl.exe` 才能调用真正带 `-s` / `-i` 参数的原生 curl。
