# 02 · Docker 与 Compose 命令及配置精读

> **定位**：Docker 镜像/容器/卷管理命令逐参数拆解、`Dockerfile` 多阶段构建逐行精读、`docker-compose.yml` 逐行精读，以及本项目本地开发环境常用 Compose 命令速查。
> **返回总览**：[00 · 开发速查手册总索引](./00·总索引.md) ｜ **关联实战**：[虚拟机 / Docker / K8s 全链路实战复盘](../服务架构/虚拟机DockerK8s实战复盘.md)

---

## 目录

- [一、Docker 命令详解（按用途分组，`-x` 逐个拆）](#docker-1)
  - [1.1 镜像（Image）](#docker-1-1)
  - [1.2 容器（Container）](#docker-1-2)
  - [1.3 管理（开机自启 / 空间清理 / 卷）](#docker-1-3)
  - [1.4 一个完整的“上生产”命令串](#docker-1-4)
- [二、Docker Compose 常用命令与参数详解](#docker-2)
  - [2.1 高频子命令速查](#docker-2-1)
  - [2.2 关键参数与易混命令对比（stop vs down / --profile / -f）](#docker-2-2)
  - [2.3 `docker run -d` vs `docker compose up -d` 彻底对比](#docker-2-3)
- [三、Dockerfile 逐行精读（backend/Dockerfile）](#docker-3)
- [四、docker-compose.yml 逐行精读](#docker-4)
- [五、start-dev-docker.ps1 启动脚本逐段精读](#docker-5)
  - [5.1 脚本整体执行流程图](#docker-5-1)
  - [5.2 阶段 0：Docker daemon 守卫](#docker-5-2)
  - [5.3 阶段 1：安全释放 8080 端口 + 拉起中间件栈 + 端口就绪轮询](#docker-5-3)
  - [5.4 阶段 2：环境变量、.env 读取与 IPv4/代理避坑](#docker-5-4)
  - [5.5 阶段 3：mvn spring-boot:run 启动后端](#docker-5-5)

---

<a id="docker-1"></a>
## 一、Docker 命令详解（按用途分组，`-x` 逐个拆）

<a id="docker-1-1"></a>
### 1.1 镜像（Image）

```bash
docker images                    # 看本地镜像列表（含大小/创建时间）
docker search <名字>             # 搜 Docker Hub 上的镜像
docker pull <镜像名:tag>         # 只拉不跑
docker pull mysql:8.0            # 具体化：不写 tag 默认 latest（生产要写死版本！）
docker build -t 名字:版本 .      # 用当前目录 Dockerfile 构建
#   -t = tag：给镜像起名 名字:tag
#   .  = 构建上下文路径（把哪个目录发给 Docker daemon 做原料）
docker build -f Dockerfile.dev -t xx:1.0 .   # -f 指定别的 Dockerfile 文件名

# 镜像迁移（离线交付）
docker save -o research-agent-1.0.tar research-agent:1.0
#   -o = output：导出到文件
docker load -i research-agent-1.0.tar
#   -i = input：从文件导入
docker rmi <镜像名>              # 删镜像（remove image）
docker image prune -f            # 删悬空镜像（<none> 那种，-f 不询问）
docker tag 旧名:旧tag 新名:新tag  # 改镜像标签
```

<a id="docker-1-2"></a>
### 1.2 容器（Container）

```bash
docker run <镜像>                # 创建并启动
docker run -it ubuntu bash       # 交互进容器
docker run -d --name web -p 80:80 nginx   # 后台 + 命名 + 端口（实战模板）
docker ps                        # 运行中的容器
docker ps -a                     # 所有容器（含 Exited；-a = all）
docker ps -aq                    # 只打印容器 ID（配 xargs 批量删用）
docker start/stop/restart <容器> # 启/停/重启（start 作用于已存在容器）
docker rm <容器>                 # 删容器（先 stop）
docker rm -f <容器>              # 强制删（运行中也删）
docker rm $(docker ps -aq)       # 删掉所有容器（清理用）

# 交互与日志
docker exec -it <容器> bash      # 进容器（-i 交互 -t 终端；bash 没有的镜像用 sh）
docker exec -it <容器> mysql -uroot -p123456   # 直接执行容器内程序
docker logs <容器>               # 看全部日志
docker logs -f <容器>            # 实时跟踪（-f follow，Ctrl+C 退出）
docker logs --tail 100 <容器>    # 只看最后 100 行
docker logs -f --tail 50 名字    # 组合：从末尾 50 行开始实时跟

# 信息查看
docker inspect <容器>            # 看容器全部配置（Mounts / PortBindings / Env...）
docker inspect --format '{{.HostConfig.RestartPolicy.Name}}' <容器>   # 格式化取单字段
docker port <容器>               # 看端口映射
docker stats                     # 实时资源占用（Ctrl+C 退出）
docker top <容器>                # 看容器内进程
docker diff <容器>               # 容器和镜像的差异（改了哪些文件）
```

<a id="docker-1-3"></a>
### 1.3 管理（开机自启 / 空间清理 / 卷）

```bash
docker update --restart=always <容器>   # 给已运行容器加开机自启
#   --restart 可选值：no(默认) / always(挂了就重启，企业标配)
#                    / on-failure:3(仅失败重启，最多 3 次) / unless-stopped(除非手动停)
docker system df                 # 看空间都被谁占了
docker system prune              # 清理（停止的容器/网络/悬空镜像，交互确认）
docker system prune -a           # 更狠：连没用到的镜像也删（-a all）
docker builder prune             # 只清构建缓存
docker volume ls / volume rm     # 管理命名卷
```

<a id="docker-1-4"></a>
### 1.4 一个完整的“上生产”命令串

```bash
# 构建 → 导出 → 传服务器 → 导入 → 带自启运行 → 验证
docker build -t my-app:1.0 .                     # ① 本机构建
docker save -o my-app.tar my-app:1.0             # ② 导出
scp my-app.tar lcc@<服务器IP>:/tmp/               # ③ 传输
docker load -i /tmp/my-app.tar                   # ④ 服务器导入
docker run -d --name my-app -p 8080:8080 \
  --restart=always --memory=1g my-app:1.0        # ⑤ 限资源 + 自启运行
curl -s http://localhost:8080/api/health          # ⑥ 健康检查
```

---

<a id="docker-2"></a>
## 二、Docker Compose 常用命令与参数详解

<a id="docker-2-1"></a>
### 2.1 高频子命令速查

```bash
docker compose up -d              # 按 yml 创建并启动全部服务（-d = detached 后台运行）
docker compose up -d --build      # 先重新按 Dockerfile build 镜像再启动（后端代码改了用它）
docker compose up -d redis kafka  # 只启动指定的几个服务（及其 depends_on 依赖）
docker compose stop               # 只停止容器，不删除容器和网络（下次 start 秒起）
docker compose stop backend       # 只停止某一个服务（如让出 8080 给本机 IDEA/Maven）
docker compose down               # 停止并删除全部容器和默认网络（命名卷默认保留，数据不丢）
docker compose down -v            # ⚠️ 连命名卷一起删除（数据库数据全清，慎用！）
docker compose ps                 # 看当前 compose 项目下运行中的服务状态与端口映射
docker compose ps -a              # 看全部服务（含已停止的 Exited 容器）
docker compose logs -f backend    # 实时跟踪某个服务的日志（Ctrl+C 退出）
docker compose logs --tail 100 postgres  # 只看最后 100 行日志
docker compose exec backend bash  # 进正在运行的容器终端（= docker exec -it，找不到 bash 换 sh）
docker compose config             # 渲染合并后的最终 YAML（排查变量替换/语法错神器）
docker compose config --services  # 校验语法并列出所有服务名
```

<a id="docker-2-2"></a>
### 2.2 关键参数与易混命令对比（stop vs down / `--profile` / `-f`）

| 命令 / 参数 | 详细作用与使用场景 |
|---|---|
| `-f <路径>` | 指定 compose 文件路径（默认只找当前目录的 `docker-compose.yml`）。例如在 `backend/` 目录下运行，就必须写 `-f "docker\docker-compose.yml"` |
| `--profile <组名>` | **按分组开关可选服务**。本项目把可视化工具（`adminer`、`redis-insight`、`kafka-ui`）挂在 `profiles: [tools]` 下，平时不加 `--profile tools` 不会自动启动，省内存；需要 UI 时加上 `--profile tools` 即可一并拉起 |
| `stop` vs `down` | `stop` 只停进程、保留容器壳子；`down` 会**停并删除容器+网络**（但保留 `volumes` 命名卷）；`down -v` 连命名卷一起删（⚠️ 清库重来才用） |
| `up -d` 后跟服务名 | 例如 `up -d postgres redis` 只启动这两个服务，**不会**启动未列出的 `backend` 容器 |

**本项目常用完整命令（带 `--profile tools` 可选工具组）**：

```powershell
# 在 backend/docker 目录执行：拉起全套中间件 + 可视化控制台（不启动容器版 backend）
docker compose --profile tools up -d postgres redis kafka nacos mysql-xxl xxl-job-admin adminer redis-insight kafka-ui

# 查看包含 tools 组在内的所有容器状态
docker compose --profile tools ps

# 校验语法并查看全部服务清单（含 tools 组共 10 个服务）
docker compose --profile tools config --services
```

<a id="docker-2-3"></a>
### 2.3 `docker run -d` vs `docker compose up -d` 彻底对比

> **前端视角一句话秒懂**：
> - **`docker run -d`** = 每次手动在终端敲一大长串 `node server.js --port 8080 --env ...` 启**单个进程**；
> - **`docker compose up -d`** = 把所有服务的启动参数写成一份 **`package.json`（即 `docker-compose.yml`）**，一条命令把**一整套互相协作的服务全家桶**一起拉起来。

#### ① 直观感受：同样启动 Postgres + Redis + Kafka

- **用 `docker run -d`（逐个手敲，纯体力活）**：
  ```bash
  # 必须先手动建网络，否则容器间不能用名字互访
  docker network create research-net
  # 再逐个敲 3 条超长命令（少抄一个 -v 或 -e 就出错）
  docker run -d --name research-postgres --network research-net -p 5432:5432 -e POSTGRES_PASSWORD=postgres -v pg-data:/var/lib/postgresql/data postgres:16-alpine
  docker run -d --name research-redis    --network research-net -p 6379:6379 redis:7-alpine
  docker run -d --name research-kafka    --network research-net -p 9092:9092 -e KAFKA_NODE_ID=1 ... apache/kafka:3.9.0
  # 下次停/删还得逐个 docker rm -f research-postgres research-redis research-kafka
  ```
- **用 `docker compose up -d`（写一次 YAML，一辈子一条命令）**：
  ```bash
  docker compose up -d          # 自动建网络、建卷、按 depends_on 顺序拉起全部容器
  docker compose down           # 一条命令全部停掉并清理容器和网络（卷数据保留）
  ```

#### ② 六大核心区别对照表

| 对比维度 | `docker run -d` | `docker compose up -d` |
|---|---|---|
| **管理粒度** | 一次只启动 **1 个**容器 | 一次编排 **一组（多个）**互相依赖的容器 |
| **配置保存方式** | 参数散落在命令历史里，换电脑/给同事很难复现 | 全部声明在 `docker-compose.yml`，**可以进 Git 版本管理** |
| **容器间网络通信** | 默认 `bridge` 网络不能直接用容器名互访，需手动建网络 | **自动创建专属私有网络**，容器内直接用服务名互访（如 `postgres:5432`、`redis:6379`、`kafka:9092`） |
| **启动顺序控制** | 无，只能人肉先起 DB 再起后端 | 支持 `depends_on` + `healthcheck`（等数据库健康后再起应用） |
| **重复执行的行为（幂等性）** | 重复跑同名 `docker run --name xxx` 会**直接报错**（名字冲突） | **幂等且智能**：已运行且配置没变的容器跳过；只改了某个服务配置，就只重建那 1 个容器 |
| **适用场景** | 临时跑 1 个独立工具/单容器实验（如随手起个 `nginx` 测试） | **真实项目开发/测试环境**（本项目 10 个容器全家桶全靠它） |

> **底层真相**：`docker compose` 并不是替代 Docker 的新容器引擎，它只是 Docker 官方的**上层编排指挥官**——你在 `docker-compose.yml` 里写的 `ports / volumes / environment / restart`，执行 `docker compose up -d` 时，底层依然是调用 Docker Daemon 创建普通的 Docker 容器（所以你用 `docker ps`、`docker logs`、`docker exec` 照样能看到并操作它们）。

---

<a id="docker-3"></a>
## 三、Dockerfile 逐行精读（backend/Dockerfile）

> 对应文件：[Dockerfile](../../backend/Dockerfile) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/Dockerfile)

| 行 | 代码 | 说明 |
|----|------|------|
| 7-9 | `# ---------- 第1阶段：编译 ----------` | 注释（多阶段文件的段落分隔） |
| 10 | `FROM docker.m.daocloud.io/library/maven:3.9-eclipse-temurin-21 AS builder` | **第 1 阶段起点**：拉自带 Maven 3.9 + JDK 21 的编译镜像；`docker.m.daocloud.io` 走国内加速源；`AS builder` 给本阶段起名，后面 `COPY --from` 要用 |
| 13 | `WORKDIR /build` | 切换工作目录为 `/build`（后续 COPY/RUN 都在这里，不存在会自动建） |
| 17 | `COPY pom.xml ./` | 只复制 `pom.xml`（不复制源码）→ 让下一步下载依赖时【源码变更不影响缓存】 |
| 18 | `COPY docker/maven-settings.xml /root/.m2/settings.xml` | 把阿里云 Maven 镜像配置放到容器 Maven 配置位置 → 下载依赖走国内源 |
| 19 | `RUN mvn dependency:go-offline -B` | 先下载全部依赖并离线缓存（`-B` batch 安静模式）→ 这层是"依赖层"，代码改了这层不重建 |
| 22 | `COPY src ./src` | **源码才进场**：源码一变，只有这层及之后重建，前面依赖层命中缓存 |
| 23 | `RUN mvn clean package -DskipTests -B` | 编译打包出 `target/*.jar`（`-DskipTests` 跳过单测，构建不卡测试） |
| 26 | `# ---------- 第2阶段：运行 ----------` | 注释分隔 |
| 27 | `FROM docker.m.daocloud.io/library/eclipse-temurin:21-jre-alpine` | **第 2 阶段起点**（新 FROM = 新镜像）：只带 JRE 21 的 alpine 精简系统（几十 MB），**编译工具链（Maven/JDK）不进来** → 最终镜像小 |
| 30 | `ENV TZ=Asia/Shanghai` | 设时区：容器日志时间与本地一致（不设默认 UTC，日志差 8 小时） |
| 33 | `RUN addgroup -S appgroup && adduser -S appuser -G appgroup` | 建非 root 用户/组（`-S` system 系统级账号） |
| 36 | `WORKDIR /app` | 运行阶段工作目录 |
| 37 | `COPY --from=builder /build/target/*.jar app.jar` | **跨阶段复制**：把第 1 阶段产出的 jar 拷进运行镜像 → 只带成品不带工具链 |
| 38 | `RUN chown -R appuser:appgroup /app` | jar 归属 app 用户（否则非 root 用户没权限读） |
| 41 | `USER appuser` | **切换非 root 运行**（安全规范：容器被打穿也是低权限） |
| 44 | `EXPOSE 8080` | 只是"说明书"声明应用监听 8080；**不做映射**，映射靠 `docker run -p` |
| 48-49 | `ENV SPRING_PROFILES_ACTIVE=dev JAVA_OPTS="..."` | 环境变量进镜像（可被 run 时 `-e` 覆盖）；`MaxRAMPercentage` 让 JVM 自动按容器内存限额取堆 |
| 52 | `ENTRYPOINT ["sh","-c","java $JAVA_OPTS -jar /app/app.jar"]` | 容器启动时执行的命令；用 `sh -c` 是为了能展开 `$JAVA_OPTS` 变量 |

> **分层缓存核心**：整份 Dockerfile 的"层"结构 = 基础镜像 → 依赖层 → 源码层 → jar 拷贝层 → 配置层 → 启动命令。层越靠后，改动成本越低。

---

<a id="docker-4"></a>
## 四、docker-compose.yml 逐行精读

> 本项目真实编排文件：[docker-compose.yml](../../backend/docker/docker-compose.yml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/docker/docker-compose.yml)

```yaml
# docker-compose 把多个 docker run 写进一份 yml 统一声明管理
services:                                # 定义一组服务（每个服务 = 一个容器）
  mysql:                                 # 服务名（也是容器名前缀 + 内网域名）
    image: mysql:8.0                     # 用的镜像（本地没有会自动拉）
    container_name: dev-mysql            # 容器名（可选，起名后 docker ps 好认）
    restart: always                      # 挂了/重启自动拉起（= run 的 --restart=always）
    ports:                               # 端口映射数组（= 多个 -p）
      - "3306:3306"                      # 宿主机 3306 : 容器 3306
    environment:                         # 环境变量数组（= 多个 -e）
      MYSQL_ROOT_PASSWORD: "123456"      # 首次初始化 root 密码
    volumes:                             # 挂载数组（= 多个 -v）
      - mysql-data:/var/lib/mysql        # 命名卷:容器数据目录（数据持久化，删容器不丢）
    networks:                            # 加入哪个自定义网络（可省略 = 默认网络）
      - app-net                          # 同一网络的容器能用【服务名】互相访问

  redis:                                 # 第二个服务
    image: redis:7
    container_name: dev-redis
    restart: always
    ports:
      - "6379:6379"
    networks:
      - app-net

  backend:                               # 第三个服务：你的 Spring Boot
    build:                               # 不用现成镜像，用 build 现场构建
      context: ./backend                 # 构建上下文 = backend 目录（找它的 Dockerfile）
      dockerfile: Dockerfile             # 指定 Dockerfile 名（默认就是这个名字）
    image: research-agent:1.0            # 构建产物镜像名（build 结果打这个 tag）
    container_name: research-agent-dev
    restart: always
    depends_on:                          # 启动顺序依赖（先起依赖的服务）
      - mysql                            # 等 mysql/redis 容器先启动
      - redis
    ports:
      - "8080:8080"
    environment:                         # 覆盖/新增容器内环境变量
      SPRING_PROFILES_ACTIVE: dev        # = docker run -e SPRING_PROFILES_ACTIVE=dev
      SPRING_DATASOURCE_URL: jdbc:mysql://mysql:3306/testdb?useSSL=false
      # ↑ 数据库地址写 mysql = compose 内的服务域名，compose 会自动解析到 mysql 容器
    networks:
      - app-net

volumes:                                 # 顶层声明"命名卷"（容器删了卷还在）
  mysql-data:                            # 名字要和上面 services 里引用的一致
```

> **Compose 与 K8s 对照**：Compose 的 `services / volumes / networks` ≈ K8s 的 `Deployment / PersistentVolume / NetworkPolicy`，都是“声明式描述”，只是编排层级不同（单机 vs 集群）。

---

<a id="docker-5"></a>
## 五、start-dev-docker.ps1 启动脚本逐段精读

> 对应文件：[start-dev-docker.ps1](../../backend/start-dev-docker.ps1) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/start-dev-docker.ps1)
> **定位**：本项目本地真实环境一键启动脚本——**中间件全跑在 Docker 里，Java 后端跑在本机 Maven（改代码热重跑最快）**。

<a id="docker-5-1"></a>
### 5.1 脚本整体执行流程图

```text
[0/3] 检查 Docker Desktop 是否已运行
  ↓
[1/3] 停掉容器版 backend → 只杀占用 8080 的 java 进程 → docker compose 拉起 9 个中间件/工具容器 → 轮询等 8 个端口就绪
  ↓
[2/3] 注入环境变量（dev-docker / NACOS_ADDR / docker/.env 的 OPENAI_API_KEY / IPv4 强制开关 + LLM 出网代理）
  ↓
[3/3] 执行 mvn spring-boot:run 启动本机后端（端口 8080）
```

<a id="docker-5-2"></a>
### 5.2 阶段 0：Docker daemon 守卫

```powershell
$ErrorActionPreference = "Continue"   # 遇到非致命错误不直接中断脚本，由我们自己检查 $LASTEXITCODE
Set-Location $PSScriptRoot            # 切到脚本所在目录（backend/），避免从根目录调用时相对路径错位

if (-not (docker version --format "{{.Server.Version}}" 2>$null)) {
    exit 1
}
```

- <code v-pre>docker version --format "{{.Server.Version}}"</code>：只询问 Docker 服务端版本号。如果 Docker Desktop 没启动，服务端连不上，这行返回空；
- `2>$null`：把连接失败时的报错 stderr 丢进黑洞（不刷红字），由后面的友好中文提示接管；
- `$PSScriptRoot`：PowerShell 内置变量，永远等于**当前 `.ps1` 文件所在的目录**（即 `backend/`）。

<a id="docker-5-3"></a>
### 5.3 阶段 1：安全释放 8080 端口 + 拉起中间件栈 + 端口就绪轮询

#### ① 停掉容器版 `backend` 并只清理本机 `java` 进程

```powershell
# 先优雅停掉 compose 里的容器化 backend，避免它占着 8080
docker compose -f "docker\docker-compose.yml" stop backend 2>&1 | Out-Null

# 查找本机所有正在监听 8080 的行，提取最后一列 PID 并去重
$lines = netstat -ano | Select-String ":8080\s" | Select-String "LISTENING"
$pids = $lines | ForEach-Object { ($_.Line -split '\s+')[-1] } | Sort-Object -Unique
```

- `2>&1 | Out-Null`：把标准错误（2）合并到标准输出（1）再整体丢弃，静默执行；
- `netstat -ano`：`-a` 所有连接、`-n` 数字显示 IP/端口、`-o` 带上进程 PID；
- `($_.Line -split '\s+')[-1]`：按空白切分每行，`[-1]` 取最后一列（也就是 PID）；
- **⚠️ 关键避坑**：后面 `if ($proc.ProcessName -match '^(java|javaw)$')` **只杀 Java 进程，绝不杀 `com.docker.backend` 或 `wslrelay`**——因为 Docker 端口转发进程也是挂在宿主机上的，误杀会直接搞崩整个 Docker Desktop。

#### ② 一键拉起中间件与可视化工具

```powershell
$composeOutput = docker compose -f "docker\docker-compose.yml" --profile tools up -d `
  nacos postgres redis kafka mysql-xxl xxl-job-admin adminer redis-insight kafka-ui 2>&1 | Out-String

if ($LASTEXITCODE -ne 0) {
    Write-Host $composeOutput -ForegroundColor Red
    exit 1
}
```

- **为什么要把输出先存进 `$composeOutput`？**
  Docker CLI 习惯把正常的进度日志（`Container xxx Started`）打印到 **stderr**，而 PowerShell 看到原生命令写 stderr 容易包一层红字错误；先 `2>&1 | Out-String` 接住，再通过 `$LASTEXITCODE -ne 0`（上一条外部命令退出码是否非 0）判断是否真失败——失败才打印完整日志，成功只输出清爽摘要。
- **为什么显式列 9 个服务名？**
  刻意排除 `backend` 服务，让中间件和 3 个 UI 工具跑在容器里，而后端跑在本机。

#### ③ 端口轮询等待就绪（最多 30 秒）

```powershell
$targetPorts = 5432, 6379, 9092, 8848, 8081, 8082, 5540, 8090
```

Docker `up -d` 返回成功只代表容器进程启动了，但宿主机端口转发与服务初始化往往有 2~15 秒延迟。脚本循环检查以下 8 个端口进入 `LISTENING` 才继续起 Spring Boot：

| 端口 | 对应服务 | 用途 |
|---|---|---|
| `5432` | PostgreSQL (`research-postgres`) | 主业务数据库（Flyway 自动建表） |
| `6379` | Redis (`research-redis`) | 缓存 / 分布式锁 / 幂等 |
| `9092` | Kafka (`research-kafka`) | 消息队列（KRaft 模式） |
| `8848` | Nacos (`research-nacos`) | 注册中心与配置中心 |
| `8081` | Adminer | PostgreSQL 网页数据库工具 |
| `8082` | XXL-Job Admin | 分布式定时任务调度中心 |
| `5540` | Redis Insight | Redis 官方可视化工具 |
| `8090` | Kafka UI | Kafka 可视化控制台 |

<a id="docker-5-4"></a>
### 5.4 阶段 2：环境变量、`.env` 读取与 IPv4 / 代理避坑

```powershell
$env:SPRING_PROFILES_ACTIVE = "dev-docker"
$env:NACOS_ADDR = "localhost:8848"
```

- `$env:XXX = "..."`：设置**当前 PowerShell 进程临时环境变量**（只对本次启动的子进程 `mvn` 生效，关闭窗口自动失效，不污染系统全局环境）；
- **为什么 `NACOS_ADDR` 必须靠环境变量注入？** Spring Boot 解析 `spring.config.import`（连接 Nacos）的时机**早于** `application-dev-docker.yml` 生效，如果只写在 profile 文件里会来不及，必须通过环境变量提前给到。

```powershell
# 从 backend/docker/.env 读取 OPENAI_API_KEY（不硬编码进脚本，防密钥泄露到 Git）
$dotenvPath = Join-Path $PSScriptRoot "docker\.env"
if ($line -match '^\s*OPENAI_API_KEY\s*=\s*(.+)\s*$') {
    $env:OPENAI_API_KEY = $Matches[1].Trim()
}
```

- `$Matches[1]`：PowerShell 正则 `-match` 命中后，自动把第 1 个括号捕获组存进 `$Matches[1]`。

```powershell
$env:JAVA_TOOL_OPTIONS = "-Djava.net.preferIPv4Stack=true -Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=7897 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=7897 -Dhttp.nonProxyHosts=localhost|127.*|192.168.*"
```

- **`JAVA_TOOL_OPTIONS`**：JVM 标准环境变量，只要启动任何 Java 进程（包括 `mvn spring-boot:run` 拉起的后端进程），JVM 都会自动把里面的 `-D` 参数拼上去；
- **`-Djava.net.preferIPv4Stack=true`（非常关键的 WSL2 避坑）**：Windows 上的 WSL2 `wslrelay.exe` 经常在 IPv6 回环 `[::1]` 上占坑，Java 默认优先用 IPv6 连 `localhost` 时容易撞墙报 `Connection refused`；加上它强制走 IPv4 `127.0.0.1`，精准命中 Docker 端口映射；
- **`-Dhttp.nonProxyHosts=localhost|127.*|192.168.*`**：访问外网 LLM API 走本地代理 `7897`，但访问本地 Nacos / XXL-Job / 中间件一律直连，不绕代理。

<a id="docker-5-5"></a>
### 5.5 阶段 3：`mvn spring-boot:run` 启动后端

```powershell
mvn spring-boot:run
```

- 在当前 `backend/` 目录下直接编译并启动 Spring Boot 应用，自动读取上面注入的 `SPRING_PROFILES_ACTIVE=dev-docker`、`NACOS_ADDR`、`OPENAI_API_KEY` 和 `JAVA_TOOL_OPTIONS`；
- 按 `Ctrl+C` 只会停掉本机 Java 后端，**Docker 里的中间件和可视化工具继续在后台跑**，下次再跑 `.\start-dev-docker.ps1` 时容器已在运行，几秒就能重启完后端。
