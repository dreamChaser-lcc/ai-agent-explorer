# 16 · Nginx 命令与配置精读速查

> **Nginx 是什么**：**Nginx 是一款用 C 语言编写的高性能、异步事件驱动型 Web 服务器与反向代理 / 负载均衡网关（底层基于 Linux `epoll` 多路复用）**，常部署在所有后端应用的最外层，负责静态资源托管、HTTPS 加密卸载、流量分发与限流防刷。
> **定位**：Nginx 运维 CLI（Command-Line Interface，命令行工具）、`backend/docker/nginx/nginx.conf` **全量指令逐块深拆**（`proxy_pass` 斜杠转发规律、`proxy_set_header`、超时三兄弟、`limit_req` 三模式、`upstream` 参数、`root` vs `alias`、`add_header`、`log_format` 变量、SSE（Server-Sent Events，服务端流式推送）四件套）、`location` 5 级优先级、`502/504/499/413` 秒排，以及 **带正反代码对照的 7 大生产高危红线**。
> **返回总览**：[00 · 开发速查手册总索引](./00·总索引.md) ｜ **关联课程**：[A7 · 网络底层、Netty 与 Nginx 实战](../高级后端进阶/A7·网络底层Netty与Nginx实战.md) / [HTTP 04 · 长连接与 SSE](../HTTP网络实战/04·长连接与SSE.md)

---

## 目录

- [一、Nginx 高频运维 CLI 命令速查（含本项目 Docker 写法）](#nginx-1)
- [二、`nginx.conf` 全量指令逐块精读（对照本项目真实配置）](#nginx-2)
  - [2.1 全局块、`events` 块与基础传输优化](#nginx-2-1)
  - [2.2 `log_format` 结构化日志全部内置变量拆解](#nginx-2-2)
  - [2.3 Gzip 压缩与 `limit_req` 漏桶限流三模式对比](#nginx-2-3)
  - [2.4 `upstream` 负载均衡集群与全参数明细](#nginx-2-4)
  - [2.5 ⭐ 反向代理核心指令全解（`proxy_pass` / 请求头 / 超时三兄弟 / SSE 四件套）](#nginx-2-5)
  - [2.6 静态托管、响应头与直接返回（`root` vs `alias` / `add_header` / `return`）](#nginx-2-6)
- [三、`location` 5 种匹配优先级速记](#nginx-3)
- [四、线上高频错误码秒排表（502 / 504 / 499 / 413 / 429）](#nginx-4)
- [五、⚠️ 七大线上高危红线（全部配 ❌ 错误 vs ✅ 正确实例对照）](#nginx-5)

---

<a id="nginx-1"></a>
## 一、Nginx 高频运维 CLI 命令速查（含本项目 Docker 写法）

| 命令 | 常用参数 / 写法 | 作用与简明示例 | 适用场景 / 注意事项 |
|---|---|---|---|
| `nginx -t` | `-t`（test） | **校验配置文件语法与引用路径是否正确** | ⚠️ 改完 `nginx.conf` 必先跑它，看到 `syntax is ok` + `test is successful` 再重载 |
| `nginx -T` | `-T`（大写 T） | 校验并把合并后的全部生效配置打印出来 | 排查多个 `include conf.d/*.conf` 谁覆盖了谁时极好用 |
| `nginx -s reload` | `-s`（signal） | **零停机热重载配置** | Master 起新 Worker 接新请求，老 Worker 处理完存量连接后优雅退出 |
| `nginx -s quit` | `quit` vs `stop` | 优雅停止（处理完当前请求再退）；`stop` 是立刻暴力强杀 | 生产发版/维护用 `quit`，绝不随便 `kill -9` |
| `nginx -V` | `-V`（大写 V） | 查看版本 + 编译启用的模块列表 | 检查是否含 `--with-http_ssl_module`、`--with-http_v2_module` |
| `docker logs` | `--tail 20 -f` | 查看 Docker 官方 Nginx 访问与错误日志 | ⚠️ 官方镜像把 `/var/log/nginx/*.log` 软链到 `/dev/stdout` 与 `/dev/stderr`，不要在容器内 `tail` |

```powershell
# 本项目 Docker Nginx 一键操作（PowerShell 5.1）
cd d:\project\lcc-github\ai-agent-explorer\backend\docker
docker compose --profile gateway up -d nginx       # 拉起 research-nginx（监听 8088）
docker exec research-nginx nginx -t                # ① 校验 nginx.conf 语法
docker exec research-nginx nginx -s reload         # ② 零停机热重载
docker logs --tail 20 research-nginx               # ③ 查看结构化访问与限流日志
docker stop research-nginx                         # ④ 不用时释放端口与内存
```

---

<a id="nginx-2"></a>
## 二、`nginx.conf` 全量指令逐块精读（对照本项目真实配置）

> 对应真实文件：[backend/docker/nginx/nginx.conf](../../backend/docker/nginx/nginx.conf) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/docker/nginx/nginx.conf)

<a id="nginx-2-1"></a>
### 2.1 全局块、`events` 块与基础传输优化

| 指令 | 本项目写法 | 作用与底层原理 | 生产建议 / 注意事项 |
|---|---|---|---|
| `worker_processes` | `worker_processes auto;` | 启动多少个处理请求的 Worker 子进程；`auto` 自动匹配 CPU 核数 | 不建议大于 CPU 核数（多余进程只会抢占上下文切换） |
| `error_log` | `error_log /var/log/nginx/error.log warn;` | 错误日志路径与最低记录级别 | 级别由低到高：`debug < info < notice < warn < error < crit`；排障可临时开 `info`，平时用 `warn` 防打爆磁盘 |
| `pid` | `pid /var/run/nginx.pid;` | 保存 Master 主进程 PID（Process ID，进程号）的文件路径 | `nginx -s reload` 靠读这个文件知道该向哪个主进程发 `SIGHUP`（Signal Hangup，Linux 热重载配置信号） |
| `use epoll;` | `events { use epoll; }` | 显式声明在 Linux 上使用高效 `epoll` 事件驱动模型 | 不写时 Linux 也会自动选 `epoll`，显式写更清晰 |
| `worker_connections` | `worker_connections 1024;` | **单个 Worker** 允许同时打开的最大连接数 | **最大并发估算**：静态站点 = `workers × connections`；**反向代理要 `÷ 2`**（1 个用户请求同时占“用户↔Nginx”和“Nginx↔后端”2 条连接！生产常设为 `10240` 并同步调大 OS（Operating System，操作系统）`ulimit -n`（单进程最大打开文件句柄数上限）） |
| `include mime.types;` | `include /etc/nginx/mime.types;` | 引入 MIME（Multipurpose Internet Mail Extensions，媒体资源内容类型）后缀映射表（如 `.css` → `text/css`） | 漏掉它会导致浏览器收到静态 JS/CSS 全部当成未知二进制文件触发下载！ |
| `default_type` | `default_type application/octet-stream;` | 找不到后缀映射时的兜底 `Content-Type` | 在直接 `return 200 '{...}'` 的路由里常局部覆盖为 `default_type application/json;` |
| `sendfile` | `sendfile on;` | 开启 Linux 内核级零拷贝发送静态文件（磁盘 → Page Cache → 网卡，不经用户态） | 托管静态站点/下载文件必开，大幅降 CPU |
| `tcp_nopush` | `tcp_nopush on;` | 配合 `sendfile on` 使用：等数据包凑满一个 TCP MSS（Maximum Segment Size，TCP 单段最大有效载荷，约 1460B）再发送 | 减少碎片小包头开销（⚠️ 仅在 `sendfile on` 时生效） |
| `keepalive_timeout` | `keepalive_timeout 65;` | 客户端与 Nginx 之间的 HTTP 长连接空闲多久后自动关闭（秒） | 减少客户端反复 TCP 三次握手；过长会占内存，通常 `30s~65s` |
| `server_tokens` | `server_tokens off;` | 隐藏响应头 `Server: nginx` 和错误页里的具体版本号（如 `1.27.3`） | 生产必开安全基线，防止扫描器针对特定版本 CVE（Common Vulnerabilities and Exposures，公开安全漏洞编号）精准攻击 |

---

<a id="nginx-2-2"></a>
### 2.2 `log_format` 结构化日志全部内置变量拆解

本项目配置（L28~30）：
```nginx
log_format main '$remote_addr - [$time_local] "$request" $status $body_bytes_sent '
                'rt=$request_time uaddr="$upstream_addr" urt="$upstream_response_time"';
access_log /var/log/nginx/access.log main;
```

| 变量 | 白话含义 | 实测日志示例值 | 线上排障用途 |
|---|---|---|---|
| `$remote_addr` | 直接连到 Nginx 的客户端 IP | `172.18.0.1` | 排查刷接口来源 IP（若有前一层 CDN（Content Delivery Network，内容分发网络）或 SLB（Server Load Balancer，云负载均衡器），这里是 SLB IP，真实用户看 `$http_x_forwarded_for`） |
| `$time_local` | 请求完成时的本地时间 | `26/Dec/2026:22:18:12 +0800` | 对齐前端报错时间点 |
| `$request` | 完整请求行（方法 + URI（Uniform Resource Identifier，域名后的资源路径与参数）+ 协议） | `GET /demo/limited HTTP/1.1` | 快速 `grep` 定位具体慢接口 |
| `$status` | Nginx 最终返回给客户端的 HTTP 状态码 | `200` / `429` / `502` / `504` | 一秒筛出异常请求 |
| `$body_bytes_sent` | 实际发给客户端的响应体字节数（不含 Header） | `162` | 排查响应体过大或被截断 |
| **`$request_time`**（日志简写 `rt`） | **Nginx 视角总耗时（秒）**：从收到用户第一个字节到发完最后一个字节 | `0.002` | 包含用户慢网速上传/下载时间 |
| **`$upstream_addr`**（日志简写 `uaddr`） | **实际转发到的后端节点 IP:端口**（没打到后端时显示 `-`） | `127.0.0.1:9001` 或 `-` | 看到 `"-"` 说明请求在 Nginx 层就被限流/缓存挡住了；看到两个 IP（逗号分隔）说明第一台失败触发了重试！ |
| **`$upstream_response_time`**（日志简写 `urt`） | **纯后端应用处理耗时（秒）** | `0.001` 或 `30.001` | **黄金定责对比**：`rt` 大且 `urt` 同样大 = **后端慢**；`rt` 大但 `urt` 很小 = **用户网络慢或 Nginx 排队**！ |

---

<a id="nginx-2-3"></a>
### 2.3 Gzip 压缩与 `limit_req` 漏桶限流三模式对比

#### 1）Gzip 压缩 5 条指令（L40~44）

| 指令 | 本项目写法 | 作用与调优要点 |
|---|---|---|
| `gzip` | `gzip on;` | 全局开启 Gzip 响应压缩 |
| `gzip_min_length` | `gzip_min_length 256;` | 小于 256 字节的极短响应不压缩（太短压缩后加上头反而更大） |
| `gzip_comp_level` | `gzip_comp_level 5;` | 压缩等级 `1~9`（1 最快体积最大，9 最慢体积最小）；**生产选 `4~6` 性价比最高** |
| `gzip_vary` | `gzip_vary on;` | 添加响应头 `Vary: Accept-Encoding`，告诉 CDN/代理按客户端是否支持 gzip 分别缓存 |
| `gzip_types` | `gzip_types text/plain text/css application/json ...;` | 指定额外压缩的 MIME 类型（`text/html` 默认总是压缩）；⚠️ **切勿把 `.jpg/.png/.mp4/.pdf` 加进来**（已压缩格式再压纯烧 CPU！） |

#### 2）漏桶限流 3 条指令与 `burst`/`nodelay` 三模式实战对比（L47~49 & L91）

```nginx
# http 块定义限流桶规则：按二进制客户端 IP 限速 2 次/秒，共享内存区 10MB（约存 16 万个 IP）
limit_req_zone $binary_remote_addr zone=api_rate_limit:10m rate=2r/s;
limit_req_status 429; # 超限时返回 429 Too Many Requests（Nginx 默认是 503，生产务必改 429）

# location 块挂载限流：允许 3 个突发容量且突发请求 0 延迟立即放行
limit_req zone=api_rate_limit burst=3 nodelay;
```

**假设 `rate=2r/s`（即每 500ms 释放 1 个名额），某用户同一毫秒瞬间连发 5 个请求，3 种写法的结果截然不同**：

| 配置写法 | 请求 #1 | 请求 #2 / #3 / #4（在 `burst=3` 内） | 请求 #5（超出桶容量） | 适用场景 |
|---|---|---|---|---|
| `limit_req zone=api_rate_limit;`（**无 `burst`**） | 0ms 放行 `200` | ❌ **全部瞬间 `429`**（极其死板，连点 2 下就报错） | ❌ 瞬间 `429` | 几乎不用 |
| `limit_req zone=api_rate_limit burst=3;`（**有 `burst` 无 `nodelay`**） | 0ms 放行 `200` | ⏳ 进桶排队，分别在 **500ms / 1000ms / 1500ms** 匀速放行 `200` | ❌ 瞬间 `429` | 绝对平滑匀速保护脆弱下游（牺牲用户延迟） |
| **`limit_req zone=api_rate_limit burst=3 nodelay;`**（**本项目写法 · 推荐**） | 0ms 放行 `200` | ✅ **0 延迟瞬间放行 `200`**（但立刻占满桶内 3 个槽位，需等 1.5s 漏完才能再进新突发） | ❌ 瞬间 `429` | **Web/API 生产首选**：允许短瞬正常并发不卡顿，超额立刻快速失败防雪崩 |

---

<a id="nginx-2-4"></a>
### 2.4 `upstream` 负载均衡集群与全参数明细

本项目配置（L52~63）：
```nginx
upstream demo_lb_cluster {
    zone demo_lb_zone 64k;
    server 127.0.0.1:9001 weight=2 max_fails=2 fail_timeout=10s;
    server 127.0.0.1:9002 weight=1 max_fails=2 fail_timeout=10s;
    keepalive 16;
}
```

| 指令 / 参数 | 作用与简明示例 | 底层细节与生产用法 |
|---|---|---|
| `zone <名> <大小>` | `zone demo_lb_zone 64k;` | 在共享内存中保存上游节点的轮询权重与健康失败计数，**让多核 `worker_processes` 共享同一份状态** |
| `weight=N` | `weight=2`（默认 1） | 权重值；Nginx 用**平滑加权轮询**算法打散分发（2:1 顺序为 `A → B → A`，不会连砸 2 下 A） |
| `max_fails=N` + `fail_timeout=T` | `max_fails=2 fail_timeout=10s` | **被动健康检查（熔断）**：在 `10s` 内连续失败 `2` 次，标记该节点不可用并自动摘除 `10s`，10s 后放少量探测流量试探恢复 |
| `backup` | `server 10.0.0.99:8080 backup;` | 备用灾备节点：只有所有非 backup 节点全挂掉时才把流量切给它 |
| `down` | `server 10.0.0.11:8080 down;` | 手动标记下线维护，不分配任何新流量（配合 `nginx -s reload` 优雅摘流） |
| `keepalive N` | `keepalive 32;` | 每个 Worker 保留到上游服务器的最大**空闲长连接缓存数**（⚠️ 必须同时在 `location` 里配 `proxy_http_version 1.1` + `Connection ""` 才真正生效！） |

#### `upstream` 五大负载均衡策略全拆解（是什么 + 怎么配 + 工作原理 + 适用场景）

| 策略与配置写法 | 英文原意 / 它到底是什么（大白话 + 生活类比） | 工作机制与示例 | 适合场景与踩坑局限 |
|---|---|---|---|
| **轮询**<br>（默认，不写任何指令） | **Round-Robin**：最朴素的“轮流点名”——1 号请求给 A，2 号给 B，3 号再给 A | `A → B → A → B` 严格轮流 | 适合所有后端配置一致、接口耗时相近的常规业务 |
| **加权轮询**<br>`server ... weight=2;` | **Weighted Round-Robin**：按机器配置强弱分比例（强机器多干活、弱机器少干活） | A(`weight=2`)、B(`weight=1`) 时，Nginx 采用**平滑加权算法**交错发 `A → B → A`（避免连砸 2 炮打爆 A） | 适合新老机器硬件不均，或灰度发布（如旧版 `weight=9`、新版 `weight=1`） |
| **`least_conn;`**<br>（写在 `upstream` 块首行） | **Least Connections（最少连接数）**：实时盯着每台后端此刻**“正在处理、还没返回”的活跃连接数**，谁最闲就派给谁（类比：**超市结账看哪队人最少就排哪队**） | A 正卡在 10s 慢报表，B 的 10ms 查询已空闲 → 新请求自动全部导给空闲的 B；可与 `weight` 叠加按 `活跃连接/权重` 选最小 | ⭐ **接口耗时差异极大**（既有 10ms 查标签又有 15s AI 推理）时强烈推荐，防慢机器被雪崩压死 |
| **`ip_hash;`**<br>（写在 `upstream` 块首行） | **IP Hash（按源 IP 固定分配）**：取客户端 IP（IPv4 取前 3 段网段）做 Hash 取模，**同一个 IP 每次都固定落到同一台后端**（类比：银行按姓氏分配固定专属柜员） | 同一 IP 无论刷 100 次永远进 `node-A`，用来维持早期本地内存 Session 不掉登录 | ⚠️ **NAT（Network Address Translation，网络地址转换）倾斜大坑**：公司/学校几千人经 NAT 共用 1 个公网出口 IP，全算成一个 Hash 砸死单台后端！现代 JWT / Redis 共享 Session 架构基本淘汰 |
| **`hash $request_uri consistent;`**<br>（写在 `upstream` 块首行） | **Consistent Hashing（一致性哈希）**：按自定义键（如 URL `$request_uri` 或用户 ID `$arg_uid`）映射到一个 **`0 ~ 2^32-1` 的虚拟哈希环**，顺时针找环上**第一个后端节点** | 普通取模 `hash % 3` 挂 1 台变 `% 2` 时几乎所有路由全乱、本地缓存全穿透；加 `consistent` 后挂 1 台**只有相邻 `1/N` 的 Key 会漂移**，其余 `(N-1)/N` 继续精准命中原节点 | ⭐ **后端带本机缓存（Caffeine）/ 文件缓存 / 分布式存储代理** 场景首选，扩缩容或单机故障不引发全站缓存雪崩 |

```nginx
# 示例：把负载均衡切换为“最少连接数”或“按 URL 一致性哈希”只需在 upstream 块加一行指令
upstream ai_backend_cluster {
    zone ai_backend_zone 64k;
    least_conn;                       # ← 按“当前活跃连接最少”智能派单（换成 ip_hash; 或 hash $request_uri consistent; 同理）
    server 10.0.0.11:8080 weight=2 max_fails=2 fail_timeout=10s;
    server 10.0.0.12:8080 weight=1 max_fails=2 fail_timeout=10s;
    keepalive 32;
}
```

---

<a id="nginx-2-5"></a>
### 2.5 ⭐ 反向代理核心指令全解（`proxy_pass` / 请求头 / 超时三兄弟 / SSE 四件套）

#### 1）`proxy_pass` 最核心规则：末尾有没有 `/` 决定命运！（4 组真实案例对照）

假设前端浏览器访问的统一地址是：**`GET http://127.0.0.1:8088/api/tags?page=1`**，匹配到了 **`location /api/`**：

| `proxy_pass` 写法 | 末尾特征 | 实际转发给后端的 URL | 记忆铁律 |
|---|---|---|---|
| `proxy_pass http://research_backend;` | **不带任何路径/斜杠**（本项目写法 ✅） | **`http://research_backend/api/tags?page=1`** | **原封不动透传完整 URI**（保留 `/api/` 前缀） |
| `proxy_pass http://research_backend/;` | **末尾带单个 `/`** | **`http://research_backend/tags?page=1`** | **剥离 `location` 匹配的 `/api/`**，只拼接剩余部分 `tags` |
| `proxy_pass http://research_backend/v2/;` | **带自定义路径且以 `/` 结尾** | **`http://research_backend/v2/tags?page=1`** | 把 `/api/` **替换**为 `/v2/`（常用于网关去前缀或版本映射） |
| `proxy_pass http://research_backend/v2;` | **带路径但漏了末尾 `/`** ⚠️ | **`http://research_backend/v2tags?page=1`** | ❌ 极易拼丢斜杠变成 `/v2tags` 报 404！带路径时 `location` 与 `proxy_pass` 末尾斜杠必须成对对齐 |

> **一句话口诀**：`proxy_pass` 只要在主机名/端口（或 upstream 名）后面**出现任何 URI 字符（哪怕只是一个 `/`）**，Nginx 就会把 `location` 匹配到的那段前缀**替换掉**；如果主机名后面**光秃秃什么都不写**，Nginx 就**原样透传**浏览器发来的完整路径！

#### 2）反向代理必配请求头与长连接复用（L114~120）

| 指令 | 本项目写法 | 不写它会出什么真实 Bug？ |
|---|---|---|
| `proxy_http_version` | `proxy_http_version 1.1;` | Nginx 转发给上游**默认降级用 HTTP/1.0 短连接**！不改为 1.1，`upstream` 里的 `keepalive 32` 完全失效 |
| `proxy_set_header Connection` | `proxy_set_header Connection "";` | HTTP/1.0 代理默认带上 `Connection: close` 要求后端每次响应完直接关连接；清空它才能真正复用长连接防 `TIME_WAIT` |
| `proxy_set_header Host` | `proxy_set_header Host $host;` | 不写时 Nginx 默认把 `Host` 改成 `upstream` 名字（`research_backend`），导致后端 Spring Security/OAuth2/Swagger 生成的跳转地址变成 `http://research_backend/...` |
| `proxy_set_header X-Real-IP` | `proxy_set_header X-Real-IP $remote_addr;` | 不写时后端 `request.getRemoteAddr()` 拿到的全是 Nginx 容器内网 IP（如 `172.18.0.1`），限流/风控/审计日志全废 |
| `proxy_set_header X-Forwarded-For` | `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;` | 自动把 `$remote_addr` 追加到已有链路末尾，形成完整代理链 `用户真实IP, CDN_IP, 网关IP` |
| `proxy_set_header X-Forwarded-Proto` | `proxy_set_header X-Forwarded-Proto $scheme;` | 生产中 Nginx 卸载 HTTPS 后用 HTTP 转给后端；不传 `$scheme`（`https`），后端重定向时会错误把用户跳回 `http://` |

#### 3）超时三兄弟（各自卡哪一段？超时返回什么码？）（L121~123）

```mermaid
sequenceDiagram
    participant N as Nginx
    participant B as Spring Boot 后端

    N->>B: 1. TCP 三次握手建连
    Note over N,B: ⏱️ proxy_connect_timeout 3s<br/>连不上/超3s -> 切换下一台节点或返 502/504

    N->>B: 2. 转发 HTTP 请求头 + Body
    Note over N,B: ⏱️ proxy_send_timeout 15s<br/>连续两次写操作间隔超15s(非总上传时间) -> 断开

    B-->>N: 3. 后端查库/算AI并返回响应数据
    Note over N,B: ⏱️ proxy_read_timeout 30s (SSE配 300s)<br/>连续两次收到后端字节间隔超阈值 -> 返 504 Gateway Timeout!
```

- **`proxy_connect_timeout 3s`**（默认 60s 太长！）：连内网后端正常 < 5ms，设 `3s` 可在某台后端宕机时快速失败并摘流切到健康节点；
- **`proxy_send_timeout 15s`**：Nginx 往上游发送请求数据时，**两次成功写操作之间**的最大等待间隔；
- **`proxy_read_timeout 30s`**：Nginx 等上游发回响应数据时，**两次成功读到字节之间**的最大等待间隔（超了立刻给前端返 **504**！普通接口设 `15s~30s`，长耗时/AI SSE 流式路由必须单独放大到 `300s`）。

#### 4）AI SSE 流式接口专属四件套（L98~109）

| 指令 | 本项目写法 | 为什么 AI 大模型流式输出缺一不可？ |
|---|---|---|
| `proxy_buffering` | `proxy_buffering off;` | **最核心！** 默认 `on` 时 Nginx 会攒够 4KB~8KB 响应才吐给浏览器，直接把打字机流式体验卡成“憋死十几秒突然砸一整屏” |
| `proxy_cache` | `proxy_cache off;` | 明确关闭代理缓存，保证流式实时分块直通 |
| `chunked_transfer_encoding` | `chunked_transfer_encoding on;` | 允许 HTTP/1.1 分块传输（SSE 响应无固定 `Content-Length`） |
| `proxy_read_timeout` | `proxy_read_timeout 300s;` | 大模型深度思考（Reasoning）首字延迟或中间停顿可能超过 60s 默认值，调大至 300s 防中途被网关误掐断 |

---

<a id="nginx-2-6"></a>
### 2.6 静态托管、响应头与直接返回（`root` vs `alias` / `add_header` / `return`）

| 指令 | 本项目写法 | 作用与极易踩坑细节 |
|---|---|---|
| `root` | `root /usr/share/nginx/html;` | **拼接模式**：最终磁盘路径 = `root路径 + 完整locationURI`（如 `/static/a.png` → `/data/static/a.png`） |
| `alias` | `location /static/ { alias /data/assets/; }` | **替换模式**：把 `/static/` 替换为 `/data/assets/`（`/static/a.png` → `/data/assets/a.png`）；⚠️ **`alias` 目录末尾必须加 `/`** 且只能写在 `location` 内 |
| `index` | `index index.html index.htm;` | 访问目录（如 `/`）时按顺序查找的默认首页文件 |
| `add_header` | `add_header X-Upstream-Addr $upstream_addr always;` | 向 HTTP 响应追加自定义头；**不加 `always` 时仅对 `200/201/204/206/301/302/304` 生效，401/403/500 报错时不会加这个头！** |
| `return` | `return 200 '{"node":"node-A"}';` 或 `return 301 https://$host$request_uri;` | 在早期的 `REWRITE` 阶段立刻终止请求并返回状态码与内容/重定向（⚠️ 会直接绕过 `limit_req`！） |

---

<a id="nginx-3"></a>
## 三、`location` 5 种匹配优先级速记

Nginx 匹配路径绝不是“谁写在上面选谁”，而是严格按以下优先级从高到低：

| 优先级 | 修饰符与本项目示例 | 匹配规则 | 命中后是否继续试正则？ |
|---|---|---|---|
| **1（最高）** | `location = /demo/lb` | **精确全等匹配** | ❌ 立刻终止生效 |
| **2** | `location ^~ /api/research/stream` | **高优前缀匹配**（压制后续正则） | ❌ 立刻终止生效 |
| **3** | `location ~ \.png$`（区分大小写）<br>`location ~* \.jpg$`（忽略大小写） | **正则匹配**（多个正则按配置文件**从上到下**谁先中用谁） | ❌ 首个命中的正则生效 |
| **4** | `location /api/` | **普通前缀匹配**（按**最长前缀**胜出） | ✅ 会先记下最长前缀，但若命中第 3 级正则会被正则抢走！ |
| **5（兜底）** | `location /` | 通用兜底 | 同第 4 级 |

> **口诀**：**精确 `=` > 优先前缀 `^~` > 正则 `~`/`~*`（按顺序） > 最长普通前缀 `/api/` > 兜底 `/`**。

---

<a id="nginx-4"></a>
## 四、线上高频错误码秒排表（502 / 504 / 499 / 413 / 429）

| 状态码 | 含义 | 最常见真实元凶 | 一分钟排查动作 |
|---|---|---|---|
| **502 Bad Gateway** | 连不上上游，或上游未返合法 HTTP 就断连 | ① 后端没启动/OOM（Out Of Memory，内存溢出）崩溃；② `proxy_pass` 端口错；③ 后端响应 Header 过大撑爆 `proxy_buffer_size` | 查 `error.log`：`Connection refused` = 后端挂了；`upstream prematurely closed` = 后端异常断连 |
| **504 Gateway Timeout** | 连上了上游，但等后端吐数据超时 | 后端慢 SQL / 死锁 / 调外部 LLM（Large Language Model，大语言模型）超 `proxy_read_timeout` | 查 `access.log` 里的 `urt` 是否刚好等于 `30.000`/`60.000`；优化慢接口或调大超时 |
| **499 Client Closed Request** | Nginx 特有码：**前端等不及主动断开了连接** | 前端 Axios 设了 5s 超时，后端跑了 8s，前端先撤了 | 看 `rt` 是否恰好等于前端超时值；根因在后端慢，别盲目改 Nginx |
| **413 Request Entity Too Large** | 上传文件超 Nginx 默认 `1MB` 上限 | 上传大 PDF/图片直接报错 | 在 `http`/`server` 块调大 `client_max_body_size 50m;` |
| **429 Too Many Requests** | 命中 `limit_req` 限流保护 | 突发刷量超 `rate + burst` | 看 `error.log` 的 `limiting requests, excess: ... by zone`，核对是恶意脚本还是正常大促 |

---

<a id="nginx-5"></a>
## 五、⚠️ 七大线上高危红线（全部配 ❌ 错误 vs ✅ 正确实例对照）

### 红线 1：`proxy_pass` 末尾多写或少写一个 `/`，导致全线接口 404！
- **场景**：后端 Spring Boot 真实接口路径是 `/api/tags`，前端请求 `GET /api/tags`。
```nginx
# ❌ 错误写法：proxy_pass 末尾多加了一个斜杠 "/"
location /api/ {
    proxy_pass http://research_backend/;
    # 真实后果：Nginx 会把 /api/ 吃掉，转发给后端的是 GET /tags -> 后端全线报 404 Not Found！
}

# ✅ 正确写法：不写末尾斜杠，原封不动保留 /api/ 前缀转发 GET /api/tags
location /api/ {
    proxy_pass http://research_backend;
}
```
> 反之，如果你的前端统一加了 `/gateway/api/tags` 前缀，而后端真实路由是 `/api/tags`，这时才应该故意在 `proxy_pass http://research_backend/;` 末尾加 `/` 把 `/gateway/` 剥掉！

### 红线 2：在同一个 `location` 里用 `return` 测试 `limit_req`，限流直接被绕过失效！
- **原理解析（A7 本机真机亲踩）**：Nginx 处理请求分 11 个阶段，`return` 在较早的 **`REWRITE` 阶段**就直接结束返回了，而 `limit_req` 位于更晚的 **`PREACCESS` 阶段**——所以连发 100 次也永远返回 `200`！
```nginx
# ❌ 错误写法：return 提前拦截，根本走不到 limit_req！
location = /demo/limited {
    limit_req zone=api_rate_limit burst=3 nodelay;
    return 200 '{"ok":true}'; # ← REWRITE 阶段提前返回，限流形同虚设！
}

# ✅ 正确写法：走 proxy_pass 或静态文件（CONTENT 阶段），请求必然穿过 PREACCESS 限流关口
location = /demo/limited {
    limit_req zone=api_rate_limit burst=3 nodelay;
    proxy_pass http://demo_lb_cluster;
}
```

### 红线 3：`upstream` 漏加 `zone` 且反代漏配长连接三件套，高并发打爆 `TIME_WAIT` + 流量偏斜！
```nginx
# ❌ 错误写法：无 zone（多核 Worker 各算各的权重）+ 漏了 HTTP/1.1 与清空 Connection（强制降级 HTTP/1.0 短连接）
upstream backend {
    server 10.0.0.11:8080 weight=2;
    server 10.0.0.12:8080 weight=1;
    keepalive 32; # ← 下面没配 proxy_http_version 1.1，这行等于白写！高并发瞬间打光 2.8 万个端口报 502！
}
location /api/ {
    proxy_pass http://backend;
}

# ✅ 正确写法：zone 跨 Worker 共享状态 + HTTP/1.1 + 清空 Connection 真正激活连接池复用
upstream backend {
    zone backend_zone 64k;
    server 10.0.0.11:8080 weight=2 max_fails=2 fail_timeout=10s;
    server 10.0.0.12:8080 weight=1 max_fails=2 fail_timeout=10s;
    keepalive 32;
}
location /api/ {
    proxy_pass http://backend;
    proxy_http_version 1.1;
    proxy_set_header Connection "";
}
```

### 红线 4：AI SSE 流式接口漏关 `proxy_buffering off`，前端打字机卡死十几秒突然蹦一整屏！
```nginx
# ❌ 错误写法：套用普通 /api/ 反代（默认 proxy_buffering on + proxy_read_timeout 60s）
# 真实后果：① Nginx 攒满 4KB~8KB 缓冲区才吐一次，流式输出变成“卡顿一整坨”；② 深度思考超 60s 被强切 504！
location /api/ {
    proxy_pass http://research_backend;
}

# ✅ 正确写法：用 ^~ 高优前缀单独给 SSE 路径关掉缓冲并延长读超时
location ^~ /api/research/stream {
    proxy_pass http://research_backend;
    proxy_http_version 1.1;
    proxy_set_header Connection "";
    proxy_buffering off;       # 收到后端 1 个 Token 立刻吐给前端！
    proxy_cache off;
    proxy_read_timeout 300s;
}
```

### 红线 5：`add_header` 两大惊天隐坑 —— “子块覆盖清空父块” & “报错响应丢头引发假跨域”！
```nginx
# ❌ 错误写法：
server {
    # 在 server 层统一配了安全头 / CORS（Cross-Origin Resource Sharing，浏览器跨域资源共享）头
    add_header X-Frame-Options "SAMEORIGIN";
    add_header Access-Control-Allow-Origin "https://app.example.com";

    location /api/ {
        # 坑①：只要子 location 里写了哪怕 1 行 add_header，父层 server 里所有的 add_header 都会被全部清空覆盖！
        # 坑②：没加 always 参数，后端返回 401/500 时不会带此头，前端控制台直接报 CORS 跨域，掩盖真实的 401/500 错误！
        add_header X-Trace-Gateway "nginx";
        proxy_pass http://research_backend;
    }
}

# ✅ 正确写法：子块加了 add_header 就把需要的公共头一并显式补齐（或通过 include snippets/cors.conf 复用），且一律带 always
location /api/ {
    add_header X-Frame-Options "SAMEORIGIN" always;
    add_header Access-Control-Allow-Origin "https://app.example.com" always;
    add_header X-Trace-Gateway "nginx" always;
    proxy_pass http://research_backend;
}
```

### 红线 6：`root` vs `alias` 路径拼接混用，以及 `alias` 漏写末尾 `/` 报 404！
- **场景**：访问 `GET /assets/logo.png`，文件真实存放在磁盘 `/var/www/static/logo.png`。
```nginx
# ❌ 错误写法 A（误用 root）：Nginx 会把 /assets/ 拼进去，去找 /var/www/static/assets/logo.png -> 404！
location /assets/ {
    root /var/www/static;
}

# ❌ 错误写法 B（alias 漏末尾斜杠）：Nginx 拼出 /var/www/staticlogo.png -> 404！
location /assets/ {
    alias /var/www/static;
}

# ✅ 正确写法（用 alias 替换前缀，且两边末尾斜杠成对保留）-> 精确命中 /var/www/static/logo.png！
location /assets/ {
    alias /var/www/static/;
}
```

### 红线 7：改完配置不跑 `nginx -t` 就直接暴力重启，瞬间掐断线上全站长连接！
```powershell
# ❌ 错误做法：直接重启容器/服务 —— 一旦少了个分号 Nginx 起不来全站直接宕机；即使语法对也会粗暴掐断所有在线 SSE/上传连接！
docker restart research-nginx   # 或 Linux: systemctl restart nginx

# ✅ 正确做法：永远“先语法校验，再零停机平滑热重载”（PowerShell 5.1 可直接复制）
docker exec research-nginx nginx -t
if ($LASTEXITCODE -eq 0) { docker exec research-nginx nginx -s reload }
```
