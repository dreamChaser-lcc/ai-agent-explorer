# 06 · 从 URL 到响应——一次 HTTP 请求到 Java 代码运行的全链路解剖

> **定位**：HTTP 网络专题收官大课 & **全站 A1–A9 知识总串联地图**——当你学完 A7 的 `epoll`（IO 多路复用）后，彻底揭开 **“网卡收到字节流 → 到你写的 `@RestController` 第一行 Java 代码跑起来 → 再把 JSON 回给浏览器”** 中间全部 6 层黑盒，并配齐 **“手写零依赖 Mini-Tomcat 透视 + 真实 Spring Boot Arthas 抓栈”** 双实测闭环。
> **状态**：⬜ 未学习（讲义已按 v1.8.0 就绪，待逐课精读）
> **返回总纲**：[00 · HTTP 与网络实战总纲](./00·课程总纲.md) ｜ **高级进阶衔接**：[A7 · 网络底层、Netty 与 Nginx](../高级后端进阶/A7·网络底层Netty与Nginx实战.md) / [A1 · 安全认证与鉴权](../高级后端进阶/A1·安全认证与鉴权实战.md) / [A8 · 可观测全栈大盘](../高级后端进阶/A8·可观测全栈大盘与性能压测闭环.md) ｜ **关联课与词典**：[SP3 · MVC 全流程](../Spring基础实战/SP3·MVC请求处理全流程.md) / [SB4 · 内嵌容器 Tomcat](../SpringBoot实战/SB4·内嵌容器与部署.md) / [18 · 全站高频术语词典](../开发速查手册/18·后端高频术语与英文简写速查词典.md)

---

## 目录

- [一、先建心智：学完 IO 多路复用，剩下的黑盒究竟是什么？](#http6-1)
- [二、六层全链路全景解剖（贯穿标本：`GET /api/v1/observability/bench/optimized`）](#http6-2)
  - [2.1 第 1 层（浏览器出站简明）：DNS → TCP → TLS → HTTP 报文](#http6-2-1)
  - [2.2 第 2 层（网关与 OS 内核）：Nginx 转发与 `epoll` 的真实边界](#http6-2-2)
  - [2.3 第 3 层（Web 容器层）：Tomcat NIO 线程模型、Coyote 拆包与 Catalina 管道](#http6-2-3)
  - [2.4 第 4 层（Servlet 过滤链层）：MDC 链路注入 + Spring Security 安全滤网](#http6-2-4)
  - [2.5 第 5 层（Spring MVC 与 AOP 层）：路由、反序列化、`@Valid`、反射与动态代理](#http6-2-5)
  - [2.6 第 6 层（JVM 执行、出向 IO 与回程收尾）：查 Redis/PG → 序列化/异常兜底 → 清 ThreadLocal](#http6-2-6)
  - [2.7 一表看全：除了 IO 之外，一次请求到底涉及哪 18 个核心概念？](#http6-2-7)
- [三、最小代码示例（零黑盒骨架 + 项目真源码对照）](#http6-3)
- [四、双真机实测与完整四件套动手演练](#http6-4)
  - [4.1 演练一：手写「Mini-Tomcat + Mini-MVC」透明跑通 200 / 401 / 400（完整四件套）](#http6-4-1)
  - [4.2 演练二：真实项目 `backend` + Nginx + Arthas `stack` 抓拍生产级完整调用栈（完整四件套）](#http6-4-2)
- [五、全链路 ⚠️ 生产避坑红线（正反实例对照）](#http6-5)
- [六、面试必答验收清单（基础 + 进阶 6 题）](#http6-6)
- [七、涉及文件索引](#http6-7)
- [八、常见疑问与问答记录（Q&A）](#http6-8)

<details>
<summary>📖 <strong>本篇高频术语速查（点击展开，忘词 1 秒复查：DNS / sk_buff / Coyote / Valve / Servlet / CGLIB / HikariCP 等）</strong></summary>

| 术语 / 简写 | 英文全称 | 一句大白话记住它 |
|---|---|---|
| **`DNS`** | Domain Name System | 互联网“电话簿”，把人类可读的域名（如 `api.xxx.com`）翻译成机器 IP 地址 |
| **`TLS`** | Transport Layer Security | HTTPS 的加密握手与通道保护协议，防请求在公网裸奔被窃听篡改 |
| **`sk_buff`** | Socket Buffer | Linux 内核里专门装网络数据包的缓冲区结构体，网卡收包后第一站 |
| **`epoll`** | Event Poll | Linux IO 多路复用核心机制：靠回调感知海量连接谁有数据可读（只管高效收发字节） |
| **`Coyote`** | Tomcat Coyote Connector | Tomcat 负责“听网络连接 + 把原始字节流解析成 HTTP 请求对象”的通信引擎 |
| **`Catalina`** | Tomcat Catalina Container | Tomcat 的 Servlet 容器引擎，按 Engine → Host → Context → Wrapper 四级路由给应用 |
| **`Valve`** | Tomcat Pipeline Valve | Tomcat 内部类似洋葱的阀门管道（打日志、错误页兜底、分发到 FilterChain） |
| **`Servlet`** | Java Server Applet | Java Web 规范里处理 HTTP 请求的最小标准接口，Spring MVC 的 `DispatcherServlet` 就是它的唯一总入口 |
| **`Filter` / `Interceptor`** | Servlet Filter / Spring HandlerInterceptor | 两道洋葱拦截层：`Filter` 在容器层管原始报文与安全；`Interceptor` 在 MVC 层认识具体 Controller 方法 |
| **`MDC`** | Mapped Diagnostic Context | 绑在当前 Worker 线程 `ThreadLocal` 上的日志小口袋，自动给每行日志印上 `traceId` |
| **`CGLIB`** | Code Generation Library | Spring AOP 默认的字节码动态代理库，运行期自动生成子类包住你的 Service 加事务/鉴权 |
| **`HikariCP` / `JDBC`** | Hikari Connection Pool / Java Database Connectivity | Java 连接数据库的官方通信规范（JDBC）与 Spring Boot 默认超快数据库连接池（HikariCP） |

> 完整 100+ 全站术语按字母/领域查：[18 · 后端高频术语与英文简写速查词典](../开发速查手册/18·后端高频术语与英文简写速查词典.md)

</details>

---

<a id="http6-1"></a>
## 一、先建心智：学完 IO 多路复用，剩下的黑盒究竟是什么？

很多从前端转后端、或刚学完 [A7 · 网络底层、Netty 与 Nginx](../高级后端进阶/A7·网络底层Netty与Nginx实战.md) 的同学，心里都会有一个非常真实的问题：

> **“我搞懂了 TCP 三次握手和 `epoll`（IO 多路复用），知道单线程怎么扛十万连接了。但除了 IO 收发数据之外，我的 `@RestController` 方法到底是怎么被喊起来干活的？中间还有哪些完全不同的模块和概念？”**

先给一句最核心的定调：
**IO 多路复用（`epoll` / `Selector`）只解决整条链路里的一件事——“怎么用极少线程高效地等网卡来数据，并把一坨原始字节流搬进进程内存”。** 搬完之后，进程手里拿到的是毫无结构的纯二进制字节（例如 `GET /api/v1/observability/bench/optimized?limit=3 HTTP/1.1\r\nHost: ...`），距离你写的那行 `public A8BenchSummaryVo queryOptimized(int limit)` 还有 **4 整层** 截然不同的工作要做！

用前端开发最熟悉的“快递进小区 + Express/Vite 应用”做一次精准类比：

| 后端 6 层链路 | 前端 / 生活心智类比 | 本层到底干了什么（核心职责） |
|---|---|---|
| **第 1 层 · 浏览器出站** | 填快递单 + 打包装箱发顺丰 | URL 拆解 → DNS（域名系统）查 IP → TCP 建连 → TLS（安全传输层）加密 → 组 HTTP 文本/二进制报文 |
| **第 2 层 · 网关与 OS 内核（IO 落脚点）** | 小区门口保安（Nginx）+ 快递驿站货架（内核缓冲区 + `epoll` 叫号器） | Nginx 限流/负载均衡转发 → 网卡中断 → DMA（直接内存访问）写内核 → **`epoll` 通知 Java 进程：有包裹到了！** |
| **第 3 层 · Web 容器层（Tomcat）** | 驿站拆箱工 + 派单调度员 | **Poller 交接给 Worker 线程池** → **Coyote 拆 HTTP 报文**把字节变成 `HttpServletRequest` 对象 → Catalina 容器分发 |
| **第 4 层 · Servlet 过滤链（Filter）** | 办公楼大厅安检门 + 发访客证 | 字符编码 → **A8 `ServerHttpObservationFilter` 塞 `traceId` 进线程口袋** → **A1 Spring Security 验 JWT 查权限** |
| **第 5 层 · Spring MVC + 序列化 + AOP** | 前台按路由表找工位 + 翻译官 + 秘书 | `DispatcherServlet` 查路由表 → `Interceptor` → **Jackson 反序列化 JSON + `@Valid` 校验** → 反射调用 + **AOP 代理开事务/鉴权** |
| **第 6 层 · JVM 执行 + 出向 IO + 逆序回包** | 工程师敲代码查资料 + 打包回寄 + 归还访客证 | JVM 栈帧跑 Java 逻辑 → **再发一次出向 IO 查 Redis / PostgreSQL** → Jackson 序列化（或全局异常兜底）→ **逆序清空 `ThreadLocal`** → 写回网卡 |

---

<a id="http6-2"></a>
## 二、六层全链路全景解剖（贯穿标本：`GET /api/v1/observability/bench/optimized`）

为了告别空谈，我们直接拿本项目正在运行的真实接口作为贯穿全篇的 **“解剖标本”**：
```text
GET http://127.0.0.1:8088/api/v1/observability/bench/optimized?limit=3
```
它经由本机 Docker Nginx（`8088`）反代至 Spring Boot 后端（`8080`），同时穿过 **观察链路（MDC）+ 安全过滤链（Spring Security）+ Spring MVC + Redis 缓存 + PostgreSQL 聚合查询**——一条请求把前 9 课的核心基础设施全串齐！

先看整条 **6 层全景端到端架构图**（重点留意图中虚线标注的 **“IO 多路复用在这里交棒”**）：

```mermaid
flowchart TB
    subgraph L1["第 1 层：客户端 / 浏览器出站（衔接 HTTP 01~05 课）"]
        U["① 敲下 URL / 发起 fetch"] --> DNS["② DNS 查 IP（缓存→hosts→递归）"]
        DNS --> TCP["③ TCP 三次握手（+ HTTPS TLS 握手）"]
        TCP --> HTTP1["④ 组装 HTTP 请求报文发往 8088"]
    end

    subgraph L2["第 2 层：边缘网关 Nginx + OS 内核（★ IO 多路复用的边界）"]
        NGX["⑤ Docker Nginx 8088\n限流 / 负载均衡 / proxy_pass→8080"] --> NIC["⑥ 网卡硬件中断 + DMA 写内核 sk_buff\nTCP/IP 协议栈拆头进 Socket 接收缓冲区"]
        NIC --> EPOLL["⑦ Linux epoll / Windows WEPoll 唤醒\n（★ IO 多路复用在此完成使命：只负责高效拿字节！）"]
    end

    subgraph L3["第 3 层：Web 容器层（Tomcat NIO Endpoint）"]
        ACC["⑧ Acceptor 接新连接 / Poller 盯可读事件"] --> POOL["⑨ 封装 SocketProcessor 扔进\nTomcat Worker 线程池（http-nio-8080-exec-*）"]
        POOL --> COY["⑩ Coyote Http11Processor 解析字节流\n→ 组装 HttpServletRequest / Response"]
        COY --> CAT["⑪ Catalina 四级 Valve 阀门管道分发"]
    end

    subgraph L4["第 4 层：Servlet Filter 洋葱链（安全与可观测防线）"]
        F1["⑫ CharacterEncodingFilter（UTF-8）\n→ ServerHttpObservationFilter（写 MDC traceId）"] --> F2["⑬ Spring Security FilterChainProxy\nSecurityContextHolder / HeaderWriter / JwtAuth / Authorization"]
        F2 --> F3["⑭ 自定义 Filter\nBodyCachingFilter → RequestTraceFilter"]
    end

    subgraph L5["第 5 层：Spring MVC 调度 + 序列化 + AOP 动态代理"]
        DS["⑮ DispatcherServlet.doDispatch 总调度"] --> HM["⑯ HandlerMapping 找 Controller Method\n→ HandlerInterceptor.preHandle"]
        HM --> ARG["⑰ ArgumentResolver / Jackson 反序列化 + @Valid 校验"]
        ARG --> AOP["⑱ 反射 Method.invoke + AOP 动态代理\n（@PreAuthorize / 审计 / @Transactional 开事务）"]
    end

    subgraph L6["第 6 层：JVM 执行 + 出向 IO + 逆序回包清理"]
        CTRL["⑲ Controller → Service（JVM 栈帧 + JIT 执行）"] --> OUTIO["⑳ 出向 IO（临时当客户端）\nLettuce RESP→Redis ｜ HikariCP+MyBatis+JDBC→PG"]
        OUTIO --> SER["㉑ Jackson 序列化 VO→JSON\n（若抛异常→@RestControllerAdvice 转标准错误码）"]
        SER --> CLEAN["㉒ 洋葱逆序退栈：清 SecurityContext & MDC ThreadLocal\n→ 写回 Socket 发送缓冲区 → Nginx → 客户端渲染"]
    end

    HTTP1 --> NGX
    EPOLL --> ACC
    CAT --> F1
    F3 --> DS
    AOP --> CTRL

    style EPOLL fill:#fff3cd,stroke:#f59f00,stroke-width:2px
    style POOL fill:#e7f5ff,stroke:#1971c2,stroke-width:2px
    style F2 fill:#ffe3e3,stroke:#e03131,stroke-width:2px
    style AOP fill:#f3d9fa,stroke:#9c36b5,stroke-width:2px
    style CLEAN fill:#d3f9d8,stroke:#2b8a3e,stroke-width:2px
```

> **精简十步速记版（保留本课经典骨架）**：
> `① URL 解析 → ② DNS 查 IP → ③ TCP 三次握手 → ④ (可选) TLS 握手 → ⑤ 构造 HTTP 报文 → ⑥ 网关 + 内核收包 + Tomcat 拆包 → ⑦ Filter 链（观测/安全）→ ⑧ DispatcherServlet / MVC / AOP → ⑨ Service + DB/Redis 出向 IO → ⑩ 序列化/异常翻译 + 清理 ThreadLocal + 写回响应（Keep-Alive 复用）`。

下面按 6 层顺序，把每一层**到底是什么、解决什么问题、背后有哪些关键概念**全部拆明。

---

<a id="http6-2-1"></a>
### 2.1 第 1 层（浏览器出站简明）：DNS → TCP → TLS → HTTP 报文

这一层已在 [01·报文解剖](./01·报文解剖.md) 至 [05·HTTPS握手](./05·HTTPS握手.md) 详细拆过，本节只抓全链路串联要点：

1. **URL 解析**：拆出协议（`http`）、主机（`127.0.0.1`）、端口（`8088`）、路径（`/api/v1/observability/bench/optimized`）和查询串（`limit=3`）；
2. **DNS（Domain Name System，域名系统）多级解析**：若访问公网域名（如 `api.example.com`），按“浏览器缓存 → OS 本地缓存 → `hosts` 文件 → 路由器 → 运营商 LocalDNS → 根/顶级/权威域名服务器”就近查找，拿到目标 IP（本项目本地 `127.0.0.1` 是纯 IP，直接跳过 DNS）；生产大站还会通过 **CDN（Content Delivery Network，内容分发网络）** 的智能 DNS 把用户就近引流到离他最近的边缘机房；
3. **TCP 三次握手 & TLS（Transport Layer Security，安全传输层）握手**：先 `SYN → SYN+ACK → ACK` 建立可靠双向连接（详见 [A7 · 2.1 节](../高级后端进阶/A7·网络底层Netty与Nginx实战.md#a7-2-1)）；若是 `https://`，再叠加 TLS 1.3 握手协商对称会话密钥加密数据；
4. **封装 HTTP 报文**：按 [01·报文解剖](./01·报文解剖.md) 三段式（请求行 + 请求头 + 空行 + 请求体）拼成字节流，交给操作系统的网卡发往服务端 `8088` 端口。

---

<a id="http6-2-2"></a>
### 2.2 第 2 层（网关与 OS 内核）：Nginx 转发与 `epoll` 的真实边界

请求离开客户端后，首先进入服务端机器的两道硬核底座：

#### ① 边缘网关层：Nginx 反向代理（本项目 Docker `research-nginx` 8088）
**Nginx 是什么**：一款基于 `epoll` 异步事件驱动的高性能反向代理与静态资源服务器（详情见 [16·Nginx命令与配置精读](../开发速查手册/16·Nginx命令与配置精读.md)）。
- 我们的标本请求先打到宿主机 `127.0.0.1:8088`（映射到容器 80 端口）；
- Nginx 匹配 `location /api/` 规则：完成限流检查、补齐 `X-Real-IP` / `X-Forwarded-For`（透传真实用户 IP）头后，通过 `upstream research_backend` 的 **HTTP/1.1 Keep-Alive 长连接池**（`keepalive 32`）把请求转发给宿主机 `host.docker.internal:8080`；
- 生产环境还常在 Nginx 这一层完成 **TLS 证书卸载**（公网 HTTPS 到 Nginx 解密，内网走高效 HTTP）和 **Gzip 文本压缩**。

#### ② 操作系统内核层：数据包从网卡到进程内存（IO 操作的真正范围！）
当 Nginx 发来的 TCP 包到达宿主机 `8080` 端口时，Linux 内核会悄悄走完一套 **纯内核态收包流水线**：
1. **网卡硬中断 + DMA（Direct Memory Access，直接内存访问）**：网卡把电信号还原成数据帧，通过 DMA 直接写进内核预先分配好的内存环形队列（Ring Buffer），再发硬中断通知 CPU；
2. **协议栈逐层剥壳**：内核软中断（`ksoftirqd`）把包封装成 **`sk_buff`（Socket Buffer，内核网络数据包结构体）**，按 **以太网帧头（MAC）→ IP 头（目标 IP）→ TCP 头（目标端口 8080）** 一层层剥掉信封；
3. **落进 Socket 接收缓冲区 + 唤醒 `epoll`**：根据四元组 `(源IP, 源端口, 目标IP, 8080)` 找到监听 8080 的 Java 进程对应的 **FD（File Descriptor，文件描述符/连接句柄）**，把有效字节放进该 Socket 的接收缓冲区，并把该 FD 挂入 `epoll` 的就绪链表 `rdlist`——此时阻塞在 `epoll_wait` 的 Java 线程被瞬间唤醒！

> **💡 划清知识边界（解答核心困惑）**：
> 走到这里，**你在 A7 学过的 IO 多路复用（`epoll` / `Selector`）就功德圆满、正式交棒了！**
> 此时 Java 进程刚刚从内核拷贝出一数组原始字节（如 `244 bytes`）。谁来把字节切成 HTTP 请求？谁来开线程跑业务？谁来查权限、转 JSON、开数据库事务？全靠下面第 3~6 层！

---

<a id="http6-2-3"></a>
### 2.3 第 3 层（Web 容器层）：Tomcat NIO 线程模型、Coyote 拆包与 Catalina 管道

**Tomcat 是什么**：Spring Boot 默认内嵌的 **Servlet 容器（Web 服务器）**，职责是充当 **“操作系统网络世界”与“Java 业务代码世界”之间的翻译官和调度员**。

很多人学完 `epoll` 后会产生一个典型误解：“既然 Tomcat 底层也用 NIO `epoll`，那为什么还要配 `server.tomcat.threads.max: 200` 线程池？”看下面这张图 1 秒就懂：

```mermaid
flowchart LR
    OS["OS 内核 Accept 全连接队列\n（容量由 accept-count 控制，默认 100）"] --> ACC["① Acceptor 线程（默认 1 个）\n循环 accept() 领走新连接\n超过 max-connections(8192) 则阻塞等待"]
    ACC -->|"注册 OP_READ"| POL["② Poller 线程（底层就是 epoll / WEPoll！）\n单线程用 Selector 盯住 8192 条长连接\n谁发数据过来就触发就绪"]
    POL -->|"包装成 SocketProcessor 扔进任务队列"| WORK["③ Tomcat Worker 线程池\n（http-nio-8080-exec-1 ~ 200）\n真正执行 Coyote 拆包 + Filter + Spring MVC + 你的代码!"]
    WORK -->|"Coyote Http11Processor"| REQ["解析出 HttpServletRequest / Response\n送入 Catalina 四级 Valve 管道"]

    style POL fill:#fff3cd,stroke:#f59f00,stroke-width:2px
    style WORK fill:#e7f5ff,stroke:#1971c2,stroke-width:2px
```

拆解 Tomcat 内部 **四大核心概念**（你会立刻在后文 Arthas 真实调用栈里亲眼看见它们！）：

1. **`Acceptor` + `Poller` + `Worker`（主从分工，对应 SB4 三个调优参数）**：
   - **`Acceptor`（迎宾员）**：专职调 `accept()` 从内核全连接队列领新 TCP 连接，用 `LimitLatch` 卡住最大并发连接数（对应 `server.tomcat.max-connections`，默认 `8192`；排队上限对应 `accept-count`，默认 `100`）；
   - **`Poller`（值班监控员，A7 `epoll` 的落脚点）**：内置 Java NIO `Selector`，同时盯住几千条空闲 Keep-Alive 长连接，一旦某条连接发来新请求，立刻封装成 `NioEndpoint$SocketProcessor` 交给线程池，**绝不在 Poller 线程里跑业务代码**，避免慢 SQL 把整个事件循环卡死；
   - **`Worker` 线程池（`http-nio-8080-exec-*`，默认最多 200 个线程）**：从队列领走 `SocketProcessor`，**后面第 3~6 层的全部代码（直到响应写回）都在这同一个 Worker 线程里同步串行跑完**（这也是为什么 `ThreadLocal` / MDC / 事务连接能一路绑在当前线程上传下去！）。
2. **`Coyote`（通信与协议解析引擎）**：
   - 对应真实堆栈里的 `Http11Processor.service()` + `CoyoteAdapter.service()`；
   - 负责从 TCP 字节流里按 `\r\n` 逐行解析出 `GET`、`/api/v1/observability/bench/optimized`、`limit=3`、全部 HTTP Headers，并适配包装成 Java Web 标准对象 **`HttpServletRequest` / `HttpServletResponse`**。
3. **`Catalina` 与 `Valve`（容器层级与阀门管道）**：
   - Catalina 内部把 Web 容器划成 4 级套娃：`Engine`（引擎）→ `Host`（虚拟主机）→ `Context`（你的 Spring Boot 应用）→ `Wrapper`（包裹具体的 `DispatcherServlet`）；
   - 每一级都有自己的 **`Valve`（阀门）** 组成流水线（你在后文堆栈里会看到 `StandardEngineValve → ErrorReportValve → StandardHostValve → StandardContextValve → StandardWrapperValve`），最后一站 `StandardWrapperValve` 会组装出 **`ApplicationFilterChain`**，正式把请求送进第 4 层！

---

<a id="http6-2-4"></a>
### 2.4 第 4 层（Servlet 过滤链层）：MDC 链路注入 + Spring Security 安全滤网

**Servlet Filter（过滤器）是什么**：Java Web 容器标准的**责任链（洋葱模型）拦截机制**——在请求进入 Spring MVC 的 `DispatcherServlet` 之前（以及返回离开之后），所有注册的 Filter 像安检门一样逐层执行 `chain.doFilter(request, response)`。

> **关键特点**：Filter 处于容器边界，**它认识原始 HTTP 请求头/请求体，但还不知道这个 URL 最终要路由给哪个 Java Controller 方法**。

在我们这个真实项目的 `backend` 里，一次标本请求会按精准顺序穿过以下 **5 大关键 Filter**（每一道都能在后文 4.2 节 Arthas 真实调用栈里找到原名和行号！）：

1. **`CharacterEncodingFilter`**：统一设置请求与响应字符集为 `UTF-8`，防止中文 Query/表单乱码；
2. **`ServerHttpObservationFilter`（A8 可观测核心入口）**：
   - 创建本次请求的 Micrometer `Observation` 计时与追踪上下文；
   - 启动一个 Root `Span`（工作步骤节点），并把 **`traceId` / `spanId` 自动塞进当前 Worker 线程的 MDC（Mapped Diagnostic Context，日志诊断上下文，底层是 `ThreadLocal`）**——从此本次请求里每一行 `log.info(...)` 都自动带追踪号；
   - 响应返回时自动记录 `http_server_requests_seconds` 直方图指标（供 Prometheus 算 P99）并上报 Span 给 Zipkin；
3. **`DelegatingFilterProxy` → `FilterChainProxy`（A1 Spring Security 6 安全大闸门）**：
   - Tomcat 本身不认识 Spring Bean，`DelegatingFilterProxy` 是桥梁，把请求委托给 Spring 容器里的 `FilterChainProxy`，里面又套了一整条 **10+ 道安全子滤网**：
     - `SecurityContextHolderFilter`：为当前线程准备空的 `SecurityContext`，并在 `finally` 里确保清干净防串号；
     - `HeaderWriterFilter`：自动给响应补上防点击劫持、防 MIME 嗅探等安全头（`X-Content-Type-Options: nosniff`、`X-Frame-Options: SAMEORIGIN`）；
     - **`JwtAuthenticationFilter`（本项目自研）**：读取 `Authorization: Bearer <jwt>` → 验签名/过期 → 查 Redis 登出黑名单 → 查 DB `tokenVersion` → 写入 `SecurityContextHolder`；如果令牌非法直接写回 `401` 短路（根本不往后放行！）；
     - `AuthorizationFilter`：对照 `SecurityConfiguration` 里的路由白名单决定放行还是拦下（我们的标本 `/api/v1/observability/bench/**` 配置了公开访问，直接放行；若是 `/api/v1/secure/notes/**` 无登录态则直接返回 `401`）；
4. **`BodyCachingFilter`（本项目自研）**：用 `ContentCachingRequestWrapper` 包装原始请求，避免“日志/验签 Filter 读过一次请求体流后，后面 `@RequestBody` 读到空流报错”；
5. **`RequestTraceFilter`（本项目自研）**：记录请求轨迹与耗时日志；放行后正式步入 `DispatcherServlet`！

---

<a id="http6-2-5"></a>
### 2.5 第 5 层（Spring MVC 与 AOP 层）：路由、反序列化、`@Valid`、反射与动态代理

穿过全部 Filter 后，请求终于抵达 Spring MVC 的**唯一总入口 —— `DispatcherServlet`**（它本身就是一个标准 `HttpServlet`）。这一层彻底完成 **“从 HTTP 协议世界 → 到强类型 Java 方法调用”** 的惊险一跃：

1. **`HandlerMapping`（路由查表）**：
   - Spring Boot 启动时早已扫描完所有 `@RestController` 和 `@GetMapping / @PostMapping`，把路径模板和对应 Java `Method` 缓存进 `RequestMappingHandlerMapping` 路由表；
   - 标本路径 `/api/v1/observability/bench/optimized` 毫秒级命中 `A8ObservabilityBenchController#queryOptimized(int)`，返回执行链 `HandlerExecutionChain`（含目标方法 + 匹配的拦截器列表）；
2. **`HandlerInterceptor.preHandle()`（MVC 拦截器前刀）**：
   - 与 Filter 最大区别：**Interceptor 能拿到 `HandlerMethod` 对象**（知道即将调用哪个类的哪个方法、上面贴了什么注解，见项目 [RequestTraceInterceptor.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/web/RequestTraceInterceptor.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/web/RequestTraceInterceptor.java)）；返回 `false` 也可立刻中断请求；
3. **`RequestMappingHandlerAdapter`（参数解析 + 反序列化 + 校验）**：
   - 按方法形参注解调用对应的 **`HandlerMethodArgumentResolver`（参数解析器）**：
     - 标本里的 `@RequestParam(defaultValue = "20") int limit` → 从 `?limit=3` 取出字符串 `"3"`，经类型转换器转为原生 `int 3`；
     - **若是 `POST` 写接口（如 `POST /api/tasks`）**：遇到 `@RequestBody CreateTaskRequest dto` 时，调用 **`HttpMessageConverter`（默认 `MappingJackson2HttpMessageConverter`）**，由 **Jackson** 把 JSON 字节流反序列化成强类型 Java DTO 对象；紧接着遇到 `@Valid` 时触发 **Hibernate Validator** 校验 `@NotBlank / @Min / @Size`，不通过直接抛 `MethodArgumentNotValidException` 跳往第 6 层全局异常处理器转 `400`；
     - **若是带认证接口（如 `GET /api/v1/secure/notes`）**：遇到 `@AuthenticationPrincipal` 时，直接从当前线程的 `SecurityContextHolder` 取出刚才 `JwtAuthenticationFilter` 塞进去的用户对象注入形参！
4. **反射调用（`Method.invoke` / JDK 21 `DirectMethodHandleAccessor`）**：
   - 框架不可能在写死代码里提前知道你定义了哪些 Controller 类，所以统一通过 Java 反射机制 `InvocableHandlerMethod.doInvoke()` 调起你的 `queryOptimized(3)`（JDK 18+ 已全面改用更快的 `MethodHandle` 机制，堆栈里显示为 `DirectMethodHandleAccessor.invoke`）；
5. **Spring AOP 动态代理（切面增强，主要发生在 Controller → Service 边界）**：
   - **动态代理是什么**：Spring 启动时用 **CGLIB（Code Generation Library，字节码生成库，生成目标类子类）** 或 **JDK 动态代理（基于接口）** 给你注入的 Bean 偷偷套了一层“代理外壳”；
   - 当调用带特定注解的方法时，代理外壳会先插手干活再调你的原方法：
     - **`@PreAuthorize("hasAuthority('note:read')")`**（A1 权限切面）：校验当前用户是否具备指定权限点，无权抛 `AccessDeniedException` 转 `403`；
     - **`@AuditLog` / `AuditAspect`**（操作审计切面）：自动记下“谁在何时改了哪条记录”；
     - **`@Transactional`**（数据库事务切面）：执行方法前先向 **HikariCP 连接池**借出 1 条物理数据库连接，关掉 `autoCommit`，并把这条连接绑进当前 Worker 线程的 **`ThreadLocal`（`TransactionSynchronizationManager`）**——保证整个方法里所有 MyBatis SQL 共用同一条连接、同进同退（正常就 `commit`，抛 `RuntimeException` 就 `rollback`）！

---

<a id="http6-2-6"></a>
### 2.6 第 6 层（JVM 执行、出向 IO 与回程收尾）：查 Redis/PG → 序列化/异常兜底 → 清 ThreadLocal

终于！你的 Java 业务代码正式在 JVM 上跑起来了——但故事还没完，**一次看似普通的业务查询，在最后一层还会悄悄触发两件大事：“出向 IO”和“洋葱逆序退栈收尾”**：

1. **JVM 字节码执行与 JIT（Just-In-Time Compiler，即时编译器）加速**：
   - Worker 线程在自己的 **JVM 虚拟机栈** 里为每个方法压入栈帧（局部变量表 + 操作数栈），对象在 **Java 堆**（G1 / ZGC 管理）上分配；
   - 高频被压测调用的热点方法（如标本 `queryTagSummaryOptimized`）会被 JVM **JIT 编译器**从解释执行字节码直接编译成原生机器码（C2 编译），耗时从几十毫秒骤降到毫秒级；
2. **出向 IO（后端临时变成“客户端”去调 Redis 和数据库！）**：
   - 标本代码先调 `stringRedisTemplate.opsForValue().get(...)`：底层 **Lettuce 客户端（基于 Netty NIO！）** 通过 TCP 连接发送 **RESP（Redis 通信协议）** 指令给 Docker `research-redis:6379`；
   - 若缓存未命中（首次穿透），代码加按键局部锁后调用 `taskTagMapper.selectTagSummaryBatch(limit)`：
     - **MyBatis 动态代理（`MapperProxy`）** 拦截接口方法 → 按 namespace+id 找到 `TaskTagMapper.xml` 里的 `LEFT JOIN + GROUP BY` SQL；
     - 向 **HikariCP（数据库连接池）** 借出复用连接 → 通过 **JDBC（Java Database Connectivity，Java 数据库连接驱动）** 按 PostgreSQL Wire 协议把 SQL 发往 `research-postgres:5432`；
     - **注意**：此时当前 Tomcat Worker 线程会在 JDBC 读取结果时短暂阻塞等待数据库回包，拿到 `ResultSet` 后由 MyBatis 映射成 `List<TagSummaryPo>`，把连接归还 HikariCP，再回填 Redis 缓存；
3. **返回值序列化 or 全局异常统一兜底**：
   - **正常返回**：Controller 返回 `A8BenchSummaryVo` Java 对象 → `RequestResponseBodyMethodProcessor` 调用 **Jackson `ObjectMapper`** 把对象序列化成 JSON 字节流并写入 `HttpServletResponse`，设置 `Content-Type: application/json`；
   - **半路抛异常**：如果校验失败、查不到记录、权限不足或业务抛异常，Spring MVC 的 `ExceptionHandlerExceptionResolver` 会把异常拦截下来，交给本项目的 **`@RestControllerAdvice`（[ApiExceptionHandler.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/ApiExceptionHandler.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/ApiExceptionHandler.java)）**，统一翻译成干净的 `400 / 403 / 404 / 409 / 500` 标准错误 JSON，绝不把 Java 堆栈直接甩给前端；
4. **洋葱逆序退栈与 `ThreadLocal` 清理（最易踩坑的收尾！）**：

```mermaid
flowchart RL
    CTRL["Controller 返回 VO / 抛异常"] --> SER["① Jackson 序列化 JSON\n或 @RestControllerAdvice 兜底"]
    SER --> INT["② Interceptor.postHandle / afterCompletion"]
    INT --> SEC["③ SecurityContextHolderFilter finally\n★ 清空当前线程用户身份防串号!"]
    SEC --> MDC["④ ServerHttpObservationFilter finally\n★ 停止计时上报 Prometheus + 清空 MDC traceId!"]
    MDC --> SOCK["⑤ Tomcat 写 HTTP 响应字节回 Socket 发送缓冲区\n→ OS 协议栈封包发回 Nginx → 浏览器渲染"]

    style SEC fill:#ffe3e3,stroke:#e03131,stroke-width:2px
    style MDC fill:#fff3cd,stroke:#f59f00,stroke-width:2px
```

> **为什么第 ③、④ 步的 `finally` 清理极其致命？**
> 因为 Tomcat 的 `http-nio-8080-exec-16` 线程是**池化复用**的！这次服务完管理员张三，1 毫秒后同一个线程就会接手普通用户李四的请求。如果张三的 `SecurityContext` 或 `traceId` 没在 `finally` 里调 `ThreadLocal.remove()`，李四就会直接串用张三的登录态或日志追踪号！

---

<a id="http6-2-7"></a>
### 2.7 一表看全：除了 IO 之外，一次请求到底涉及哪 18 个核心概念？

当你再被问到“除了 IO 多路复用，服务端处理一个请求还有什么？”直接对照这张 **全链路 18 概念速查地图**：

| 序号 | 所属阶段 | 核心概念 / 机制 | 一句话说清它干嘛用 | 站内深挖直达 |
|---|---|---|---|---|
| 1 | 第 1 层 · 出站 | **DNS 多级解析 & CDN** | 域名变 IP + 静态资源就近分发 | [HTTP 01~05](./00·课程总纲.md) |
| 2 | 第 1 层 · 出站 | **TCP 握手挥手 & TLS 加密** | 可靠建连 + HTTPS 加密防窃听 | [HTTP 05](./05·HTTPS握手.md) / [A7](../高级后端进阶/A7·网络底层Netty与Nginx实战.md) |
| 3 | 第 2 层 · 网关 | **Nginx 反向代理 / 限流 / 负载均衡** | 统一流量入口、漏桶防刷、多节点分发 | [16·Nginx速查](../开发速查手册/16·Nginx命令与配置精读.md) |
| 4 | 第 2 层 · 内核 | **中断 / DMA / `sk_buff` / Socket 缓冲区** | 网卡把电信号变成内核态网络字节队列 | [A7](../高级后端进阶/A7·网络底层Netty与Nginx实战.md) |
| 5 | 第 2 层 · 内核 | **IO 多路复用（`epoll` / `Selector`）** | 单线程高效监控海量连接谁可读（IO 到此交棒） | [A7](../高级后端进阶/A7·网络底层Netty与Nginx实战.md#a7-2-3) |
| 6 | 第 3 层 · 容器 | **Tomcat `Acceptor` / `Poller` / `Worker`** | 接连接、盯事件、线程池隔离跑业务 | [SB4·内嵌容器](../SpringBoot实战/SB4·内嵌容器与部署.md) |
| 7 | 第 3 层 · 容器 | **HTTP 协议解析（Coyote）** | 把无边界字节流按 `\r\n` 拆成 `Request` 对象 | [HTTP 01](./01·报文解剖.md) |
| 8 | 第 3 层 · 容器 | **Catalina 四级容器 & Valve 阀门** | Engine→Host→Context→Wrapper 逐级路由 | [SB4·内嵌容器](../SpringBoot实战/SB4·内嵌容器与部署.md) |
| 9 | 第 4 层 · 过滤 | **Servlet Filter 责任链（洋葱模型）** | 容器层拦截原始报文（编码/缓存 Body/跨域） | [SP8·Filter与Interceptor](../Spring基础实战/SP8·Filter与Interceptor深入.md) |
| 10 | 第 4 层 · 观测 | **Micrometer Observation & MDC (`ThreadLocal`)** | 埋点指标 + 全链路 `traceId` 绑定线程日志 | [A8·可观测大盘](../高级后端进阶/A8·可观测全栈大盘与性能压测闭环.md) |
| 11 | 第 4 层 · 安全 | **Spring Security `FilterChainProxy` & JWT** | 无状态验签、黑名单踢人、路由级放行/401 | [A1·安全认证与鉴权](../高级后端进阶/A1·安全认证与鉴权实战.md) |
| 12 | 第 5 层 · MVC | **`DispatcherServlet` & `HandlerMapping`** | Spring MVC 总调度与 URL→Method 路由表 | [SP3·MVC全流程](../Spring基础实战/SP3·MVC请求处理全流程.md) |
| 13 | 第 5 层 · MVC | **`HandlerInterceptor` 拦截器** | 认识具体 `HandlerMethod` 的三段式钩子 | [SP3·MVC全流程](../Spring基础实战/SP3·MVC请求处理全流程.md) |
| 14 | 第 5 层 · 转换 | **`ArgumentResolver` + Jackson + `@Valid`** | 参数提取、JSON 编解码、字段合法性自动拦截 | [①统一API规范](../业务场景实战/①统一API规范.md) |
| 15 | 第 5 层 · 语言 | **Java 反射（`Method.invoke` / `MethodHandle`）** | 框架在运行期动态调起你写的任意 Controller 方法 | [J7·注解与反射](../Java基础实战/J7·注解体系.md) |
| 16 | 第 5 层 · 切面 | **Spring AOP 动态代理（CGLIB / JDK Proxy）** | 无侵入包裹 `@Transactional`、`@PreAuthorize`、审计 | [SP2·AOP与动态代理](../Spring基础实战/SP2·AOP与动态代理.md) |
| 17 | 第 6 层 · 执行 | **JVM 栈帧 / JIT / 类加载（TCCL）与 GC** | 字节码执行、热点机器码编译、堆内存自动回收 | [A2·JVM深度调优](../高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md) |
| 18 | 第 6 层 · 出向 | **连接池（HikariCP）+ MyBatis/JDBC + 全局异常** | 复用 DB/Redis 连接发次级出向 IO + 异常统一转码 + 清理 `ThreadLocal` | [SP9·数据访问与连接池](../Spring基础实战/SP9·数据访问全景与连接池.md) |

---

<a id="http6-3"></a>
## 三、最小代码示例（零黑盒骨架 + 项目真源码对照）

光看名词容易晕，下面用两段 **20 行精简骨架**，把“手写 Mini 版”和“真实项目 Spring Boot 版”直接摆在一起对照。

### 骨架 1：从 `Selector`（IO 多路复用）交棒给 Worker → HTTP 拆包 → Filter → 反射调用（零黑盒版）

```java
// ① 第 1~2 层：Poller 线程只管 Selector（epoll/WEPoll）收原始字节，绝不跑业务，直接扔给 Worker 线程池
if (key.isReadable()) {
    int bytes = client.read(buf);               // IO 多路复用在此完成使命：拿到原始字节
    key.cancel();
    workerPool.submit(() -> handleInWorker(client, toBytes(buf))); // 移交 Worker 线程！
}

// ② 第 3~6 层：在 Worker 线程里跑完 HTTP 解析 -> Filter 洋葱 -> 反射调 Controller -> 回写 Socket
private void handleInWorker(SocketChannel ch, byte[] rawBytes) throws Exception {
    MiniHttpRequest req = parseRawHttp(rawBytes);         // Coyote 拆包：字节流 -> Request 对象
    MiniHttpResponse resp = new MiniHttpResponse();
    // Filter 洋葱链：TraceMdcFilter(进门塞 ThreadLocal, finally remove!) -> SimpleAuthFilter(401 短路) -> DispatcherServlet
    new MiniFilterChain(List.of(new TraceMdcFilter(), new SimpleAuthFilter()), dispatcher)
            .doFilter(req, resp);                         // 内部查 HandlerMapping -> AOP 动态代理 -> Method.invoke
    ch.write(ByteBuffer.wrap(buildHttpResponse(resp)));   // 写回内核发送缓冲区
}
```
> 完整可运行源码：[HttpRequestLifecycleLab.java](../../example-java/HttpRequestLifecycleLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/HttpRequestLifecycleLab.java)

### 骨架 2：本项目真实生产链路（Filter 写上下文 → Controller 接参 → Service 出向 IO 查 Redis/PG）

```java
// 第 4 层（Spring Security Filter）：验签通过后，把身份塞进当前 Worker 线程的 ThreadLocal
SecurityContextHolder.getContext().setAuthentication(authentication);
filterChain.doFilter(request, response); // 放行进下一道 Filter -> 最终抵达 DispatcherServlet

// 第 5~6 层（Controller -> Service）：框架经反射调用本方法，自动把 ?limit=3 转为 int limit
@GetMapping("/optimized")
public A8BenchSummaryVo queryOptimized(@RequestParam(defaultValue = "20") int limit) {
    return benchService.queryTagSummaryOptimized(limit); // 内部先查 Redis，未命中走 HikariCP + MyBatis 聚合 SQL
}
```
> 完整真源码：
> - [JwtAuthenticationFilter.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/JwtAuthenticationFilter.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/JwtAuthenticationFilter.java)
> - [A8ObservabilityBenchController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/observability/A8ObservabilityBenchController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/observability/A8ObservabilityBenchController.java)
> - [A8ObservabilityBenchService.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/observability/A8ObservabilityBenchService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/observability/A8ObservabilityBenchService.java)

---

<a id="http6-4"></a>
## 四、双真机实测与完整四件套动手演练

本节配备两套互补实验：**先跑手写 Mini 版（零黑盒秒懂每一层干了啥）→ 再用 Arthas 透视真 Spring Boot（把 Mini 层的每个角色和真框架类名一一对号入座）**。

---

<a id="http6-4-1"></a>
### 4.1 演练一：手写「Mini-Tomcat + Mini-MVC」透明跑通 200 / 401 / 400（完整四件套）

#### ① 可直接复制执行的分步命令（Windows PowerShell 5.1）

```powershell
# 1. 进入裸跑实验场并编译
cd d:\project\lcc-github\ai-agent-explorer\example-java
javac -encoding utf-8 HttpRequestLifecycleLab.java

# 2. 一键运行 3 组对照实验（正常 200 全穿透 / 无 Token 在 Filter 401 短路 / 非法参数全局异常转 400）
# 提示：在 Windows 普通 PowerShell 直接跑即可（JDK 21 会自动适配 GBK 代码页，无需加 -Dstdout.encoding=UTF-8）；
#       若终端已切过 chcp 65001 出现中文异常，再改用 java "-Dstdout.encoding=UTF-8" HttpRequestLifecycleLab demo
java HttpRequestLifecycleLab demo
```

#### ② 真实运行输出与「📖 逐字段白话解读」

```text
[1-OS/Selector] 启动底层多路复用器: WEPollSelectorImpl | 监听 127.0.0.1:54059

>>> 实验① 正常 200 全链路穿透 | GET http://127.0.0.1:54059/api/demo/tags?limit=3 (带 X-Demo-Token)
  [1-Acceptor/Poller] [thread=mini-tomcat-poller | traceId=-] 收到新 TCP 连接 /127.0.0.1:54060 -> 注册 OP_READ 交给 Selector 监听（IO 多路复用起作用处）
  [2-Poller->Worker] [thread=mini-tomcat-poller | traceId=-] IO 多路复用完成使命：从内核读出 244 字节原始数据，移交给 Worker 线程池处理！
  [3-HTTP解析[Coyote]] [thread=mini-tomcat-worker-1 | traceId=-] 原始字节流 -> 结构化 Request: GET /api/demo/tags query={limit=3}
  [4-Filter[MDC]] [thread=mini-tomcat-worker-1 | traceId=9e476671] 注入 traceId 到当前线程 ThreadLocal，放行进入下一个 Filter
  [4-Filter[Auth]] [thread=mini-tomcat-worker-1 | traceId=9e476671] Token 验签通过 -> 写入安全上下文并放行
  [5-DispatcherServlet] [thread=mini-tomcat-worker-1 | traceId=9e476671] 查 HandlerMapping 路由表，匹配路径: /api/demo/tags
  [5-ArgumentResolver] [thread=mini-tomcat-worker-1 | traceId=9e476671] 将 Query 参数 ?limit=3 绑定为方法入参 int limit，通过反射 invoke 调用 Controller
  [5-Controller] [thread=mini-tomcat-worker-1 | traceId=9e476671] 终于进入你的 Java 业务方法！入参 limit=3
  [5-Stack透视] [thread=mini-tomcat-worker-1 | traceId=9e476671] Controller 内部实时调用栈（自顶向下看谁调用了谁）：
      <- DemoTagController#getTags (line 229)
      <- MiniDispatcherServlet#doDispatch (line 286)
      <- MiniFilterChain#doFilter (line 163)
      <- SimpleAuthFilter#doFilter (line 196)
      <- TraceMdcFilter#doFilter (line 176)
      <- MiniTomcatServer#handleInWorker (line 408)
  [5-AOP代理[前置]] [thread=mini-tomcat-worker-1 | traceId=9e476671] JDK 动态代理拦截 queryTopTags()：模拟开启只读事务 / 记录起始时间
  [6-Service/DB] [thread=mini-tomcat-worker-1 | traceId=9e476671] 执行核心业务逻辑（模拟向 HikariCP 借连接 -> 执行 1 条聚合 SQL 查询 3 条标签）
  [5-AOP代理[后置]] [thread=mini-tomcat-worker-1 | traceId=9e476671] 代理收尾：提交事务并上报耗时 2624 us
  [6-MessageConverter] [thread=mini-tomcat-worker-1 | traceId=9e476671] Controller 返回业务对象 -> 序列化为 JSON，状态码 200
  [6-Filter[MDC-收尾]] [thread=mini-tomcat-worker-1 | traceId=9e476671] 逆序退出洋葱，执行 TRACE_MDC.remove() 清理 ThreadLocal 防 Worker 线程串数据
  [6-Socket写回] [thread=mini-tomcat-worker-1 | traceId=-] HTTP 200 响应字节流写入内核发送缓冲区，请求闭环完成！
[客户端收到响应] HTTP 200 | Body = {"mode":"mini-optimized","limit":3,"sqlCount":1,"traceId":"9e476671"}

>>> 实验② 无 Token 在 Filter 层 401 短路拦截 | GET http://127.0.0.1:54059/api/demo/tags?limit=3 (无 Token)
  ...
  [4-Filter[Auth]] [thread=mini-tomcat-worker-2 | traceId=4197ee20] 缺少或非法 X-Demo-Token -> 直接短路返回 401（不会进入 DispatcherServlet 与 Controller！）
  [6-Filter[MDC-收尾]] [thread=mini-tomcat-worker-2 | traceId=4197ee20] 逆序退出洋葱，执行 TRACE_MDC.remove() 清理 ThreadLocal 防 Worker 线程串数据
[客户端收到响应] HTTP 401 | Body = {"code":"UNAUTHORIZED","message":"Filter层拦截：缺少有效 X-Demo-Token","traceId":"4197ee20"}

>>> 实验③ 非法参数触发全局异常处理器转 400 | GET http://127.0.0.1:54059/api/demo/tags?limit=-1 (带 X-Demo-Token)
  ...
  [5-Controller] [thread=mini-tomcat-worker-3 | traceId=f93f8274] 终于进入你的 Java 业务方法！入参 limit=-1
  [6-ExceptionHandler] [thread=mini-tomcat-worker-3 | traceId=f93f8274] 捕获 Controller 抛出的参数异常 -> 统一翻译为 HTTP 400 JSON: limit 必须在 1~50 之间，当前收到: -1
  [6-Filter[MDC-收尾]] [thread=mini-tomcat-worker-3 | traceId=f93f8274] 逆序退出洋葱，执行 TRACE_MDC.remove() 清理 ThreadLocal 防 Worker 线程串数据
[客户端收到响应] HTTP 400 | Body = {"code":"INVALID_PARAM","message":"limit 必须在 1~50 之间，当前收到: -1","traceId":"f93f8274"}
```

**📖 这份实测输出怎么读（逐字段白话翻译）**：

| 输出片段 | 白话含义 | 关键观察点 / 异常判读 |
|---|---|---|
| `WEPollSelectorImpl` | Windows JDK 21 底层选用的多路复用引擎（Linux 下会打印 `EPollSelectorImpl`） | 印证 A7：Tomcat/Netty 的 NIO 底座就是操作系统的 `epoll`/`WEPoll` |
| `thread=mini-tomcat-poller` → `mini-tomcat-worker-1` | **线程交接分水岭**！第 1~2 层是 Poller 线程，从第 3 层拆包起切换成 Worker 线程 | 若发现业务代码竟然跑在 Poller/EventLoop 线程上，就是高危阻塞 Bug |
| `traceId=-` → `9e476671` → `-` | 进入 `TraceMdcFilter` 前没有追踪号；进门塞进 `ThreadLocal` 后全程自动带上；`finally` 执行 `remove()` 后又回到 `-` | **健康标准**：退栈写 Socket 时必须恢复为 `-`；若仍残留旧 ID 说明 `ThreadLocal` 泄漏！ |
| 实验② 少了整个第 5 层 | 鉴权 Filter 没调 `chain.doFilter()`，直接短路写 `401`，但外层 MDC 的 `finally` 依然正常收尾 | 理解为什么 **Spring Security 拦下的 401 请求永远不会触发 MVC Interceptor 和 `@RestControllerAdvice`** |
| 实验③ `6-ExceptionHandler` | Controller 抛出的异常顺着反射调用向上冒泡，被统一捕获翻译成规范 `400` JSON | 生产绝不可把裸 `500` 异常堆栈直接暴露给客户端 |

#### ③ 扩展玩法与异常分支提示
- 想自己用 `curl.exe` 反复发包体验？可启动常驻模式：
  ```powershell
  # 终端 A 启动常驻服务（监听 18090 端口）
  java HttpRequestLifecycleLab server 18090

  # 终端 B 自行发包对比 200 / 401 / 400 / 404
  curl.exe --noproxy "*" -i -H "X-Demo-Token: secret-demo" "http://127.0.0.1:18090/api/demo/tags?limit=5"
  curl.exe --noproxy "*" -i "http://127.0.0.1:18090/api/demo/tags?limit=5"
  ```
- 若 `18090` 端口被占用，改传任意空闲端口（如 `java HttpRequestLifecycleLab server 18091`）。

#### ④ ⚠️ 演练后环境恢复与清理提醒
- `demo` 模式跑完自动优雅退出，不残留端口和进程；
- 若运行了 `server` 常驻模式，玩完按 **`Ctrl + C`** 结束进程即可；编译生成的 `*.class` 已被 `.gitignore` 忽略，不会污染 Git 提交。

---

<a id="http6-4-2"></a>
### 4.2 演练二：真实项目 `backend` + Nginx + Arthas `stack` 抓拍生产级完整调用栈（完整四件套）

现在把视线切回本项目真实的 **Docker Nginx（8088） + Spring Boot 3.5 `backend`（8080）**，用你在 [A2 · JVM 调优与 Arthas](../高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md) 学过的 **`Arthas stack`** 命令，零代码侵入抓拍一次真实请求的 **完整 JVM 调用栈**！

#### ① 可直接复制执行的分步命令（Windows PowerShell 5.1）

```powershell
# 前置确认：确保 Docker 栈（含 research-nginx）与本地 backend（8080）已启动（backend/start-dev-docker.ps1）
# 步骤 1：查出 ResearchAgentApplication 的进程 PID
jps -l | Select-String "ResearchAgentApplication"

# 步骤 2（终端 A）：用 Arthas 挂载目标 PID（把 <PID> 替换为步骤 1 查到的数字，如 45016）
# 提示：若选序号进入交互式界面，务必切英文输入法敲数字再回车！
java -jar "$env:USERPROFILE\.arthas\arthas-boot.jar" <PID>

# 进入 [arthas@<PID>]$ 交互提示符后，输入以下抓栈命令（-n 1 表示抓到 1 次就自动退出监听）：
stack com.aiexplorer.researchagent.api.controller.observability.A8ObservabilityBenchController queryOptimized -n 1

# 步骤 3（另开终端 B）：先清缓存确保穿透 Redis + PG，再经由 Docker Nginx(8088) 发出标本请求
curl.exe --noproxy "*" -s -X DELETE "http://127.0.0.1:8088/api/v1/observability/bench/cache?limit=3"
curl.exe --noproxy "*" -s -i "http://127.0.0.1:8088/api/v1/observability/bench/optimized?limit=3"

# 步骤 4（终端 B）：查看 Nginx 结构化网关日志（⚠️ 不要用 docker exec tail /var/log/nginx/access.log，会挂死！）
docker logs --tail 5 research-nginx
```

#### ② 本机真机抓拍原貌与「📖 逐层白话解读」

**（1）Nginx 8088 网关日志与 HTTP 响应头（真实抓拍）**：
```text
# Nginx 访问日志（docker logs --tail 5 research-nginx）
172.18.0.1 - [30/Dec/2026:11:55:11 +0800] "GET /api/v1/observability/bench/optimized?limit=3 HTTP/1.1" 200 433 rt=0.105 uaddr="192.168.65.254:8080" urt="0.105"

# 客户端收到的真实 HTTP 响应头（节选）
HTTP/1.1 200
Server: nginx
Content-Type: application/json
Transfer-Encoding: chunked
Connection: keep-alive
X-Content-Type-Options: nosniff
X-Frame-Options: SAMEORIGIN
{"mode":"optimized","cacheHit":false,"dbQueryCount":1,"elapsedMs":37,"itemCount":3,"items":[...]}
```

**（2）Arthas `stack` 真实抓拍到的生产级完整调用栈（从下往上读 = 请求真实进入顺序！）**：
```text
ts=2026-12-30 11:55:11.319;thread_name=http-nio-8080-exec-16;id=223;is_daemon=true;priority=5;TCCL=org.springframework.boot.web.embedded.tomcat.TomcatEmbeddedWebappClassLoader@117be84a
    @com.aiexplorer.researchagent.api.controller.observability.A8ObservabilityBenchController.queryOptimized()  <-- [终点] 你的业务代码！
        at jdk.internal.reflect.DirectMethodHandleAccessor.invoke(DirectMethodHandleAccessor.java:103)          <-- [第 5 层] JDK 21 反射加速调用
        at java.lang.reflect.Method.invoke(Method.java:580)
        at org.springframework.web.method.support.InvocableHandlerMethod.invokeForRequest(...)                  <-- [第 5 层] 参数解析 (?limit=3 -> int 3)
        at org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter.invokeHandlerMethod(...)
        at org.springframework.web.servlet.DispatcherServlet.doDispatch(DispatcherServlet.java:1089)            <-- [第 5 层] Spring MVC 总调度室
        at jakarta.servlet.http.HttpServlet.service(HttpServlet.java:658)
        at com.aiexplorer.researchagent.infrastructure.web.RequestTraceFilter.doFilterInternal(...)             <-- [第 4 层] 本项目请求追踪 Filter
        at com.aiexplorer.researchagent.infrastructure.web.BodyCachingFilter.doFilterInternal(...)              <-- [第 4 层] 本项目缓存 Body Filter
        at org.springframework.security.web.access.intercept.AuthorizationFilter.doFilter(...)                  <-- [第 4 层] Spring Security 路由授权放行
        at org.springframework.security.web.access.ExceptionTranslationFilter.doFilter(...)
        at com.aiexplorer.researchagent.infrastructure.security.JwtAuthenticationFilter.doFilterInternal(...)   <-- [第 4 层] A1 自研 JWT 认证 Filter
        at org.springframework.security.web.header.HeaderWriterFilter.doFilterInternal(...)                     <-- [第 4 层] 写安全响应头 (SAMEORIGIN 等)
        at org.springframework.security.web.context.SecurityContextHolderFilter.doFilter(...)                   <-- [第 4 层] 绑定/清理线程安全上下文
        at org.springframework.security.web.FilterChainProxy.doFilterInternal(FilterChainProxy.java:233)
        at org.springframework.web.filter.DelegatingFilterProxy.doFilter(DelegatingFilterProxy.java:278)        <-- [第 4 层] Tomcat->Spring Security 桥
        at org.springframework.web.filter.ServerHttpObservationFilter.doFilterInternal(...)                     <-- [第 4 层] A8 观测 + 写 MDC traceId!
        at org.springframework.web.filter.CharacterEncodingFilter.doFilterInternal(...)                         <-- [第 4 层] UTF-8 编码防乱码
        at org.apache.catalina.core.ApplicationFilterChain.doFilter(ApplicationFilterChain.java:138)            <-- [第 4 层] Servlet Filter 责任链引擎
        at org.apache.catalina.core.StandardWrapperValve.invoke(StandardWrapperValve.java:165)                  <-- [第 3 层] Catalina 四级 Valve 管道
        at org.apache.catalina.core.StandardContextValve.invoke(...) -> StandardHostValve -> StandardEngineValve
        at org.apache.catalina.connector.CoyoteAdapter.service(CoyoteAdapter.java:342)                          <-- [第 3 层] 适配成 HttpServletRequest
        at org.apache.coyote.http11.Http11Processor.service(Http11Processor.java:399)                           <-- [第 3 层] Coyote 解析原始 HTTP 字节流
        at org.apache.tomcat.util.net.NioEndpoint$SocketProcessor.doRun(NioEndpoint.java:1775)                  <-- [第 3 层] Poller 交接给 Worker 的任务
        at org.apache.tomcat.util.threads.ThreadPoolExecutor.runWorker(ThreadPoolExecutor.java:973)             <-- [第 3 层] Tomcat Worker 线程池启动！
        at java.lang.Thread.run(Thread.java:1583)                                                               <-- [起点] JVM 线程入口
```
*(注：上文为清晰阅读折叠了 Spring Security 内部重复的 `ObservationFilterChainDecorator` 包装帧；原始抓拍总栈深约 130 帧，所有核心类与真实行号均原样保留。)*

**📖 这份真实堆栈 & Nginx 日志怎么读（逐字段白话翻译）**：

| 真实抓拍片段 | 白话含义 | 健康 / 异常判读标准 |
|---|---|---|
| `rt=0.105` 与 `urt="0.105"` | Nginx 总耗时 105ms，其中后端处理耗时 105ms，Nginx 自身开销几乎为 0ms | `rt ≈ urt` 说明健康在后端；若 `rt 远大于 urt` 说明慢在网络传输或 Nginx 排队 |
| `uaddr="192.168.65.254:8080"` | Docker 容器通过 `host.docker.internal` 成功把流量转到了宿主机 8080 | 若出现 `uaddr="-"` 且状态码 `429`，说明请求在 Nginx 限流层直接被挡下，根本没到 Java |
| `X-Frame-Options: SAMEORIGIN` | 正是堆栈里的 **`HeaderWriterFilter`** 偷偷塞进响应头的安全防护标牌 | 看到这几个响应头就证明 Spring Security 过滤链已生效 |
| `thread_name=http-nio-8080-exec-16` | Tomcat 第 16 号 NIO Worker 业务线程正在处理这条请求 | 若压测时看到编号一路飙到 `exec-200` 且响应变慢，说明 Tomcat 线程池快打满了 |
| `TCCL=...TomcatEmbeddedWebappClassLoader` | 当前线程的上下文类加载器（衔接 [A2 课](../高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md)），负责加载应用类与打破双亲委派 | 看到它就能立刻把 A2 的类加载知识和 Web 容器串起来 |
| `NioEndpoint$SocketProcessor` → `Http11Processor` | Poller 通过 `epoll` 收到数据后封装的任务，由 Worker 线程调 Coyote 解析 HTTP/1.1 报文 | **亲眼证实：Tomcat 确实是“Poller 管 IO，Worker 管解析和业务”！** |
| `ServerHttpObservationFilter` → `JwtAuthenticationFilter` → `BodyCachingFilter` | 真实过滤链严格有序：先建观测/MDC → 再做安全鉴权 → 再缓存 Body → 再进 MVC | 顺序绝不能乱！比如安全 Filter 若排在观测之前，401 拦截日志就会丢 `traceId` |
| `cacheHit:false, dbQueryCount:1, elapsedMs:37` | 首次穿透 Redis，仅执行 1 条聚合 SQL 查 PostgreSQL 耗时 37ms；立刻重发一次会变 `cacheHit:true, dbQueryCount:0` | 对比 `elapsedMs=37ms` 与 Nginx `urt=105ms`，差值即首次冷启动反序列化与安全/容器固定开销 |

#### ③ 异常与边界分支提示
- 若 `curl.exe` 访问 `127.0.0.1:8088` 报 `502 Bad Gateway`：检查宿主机 8080 的 Spring Boot 是否已启动，或检查 `docker ps` 确认 `research-nginx` 正在运行；
- 若 `stack` 挂上去一直没输出：确认终端 B 发的是 `optimized`（不是 `naive`），且方法名与完整包名拼写完全一致；
- 想顺便看 **Service → MyBatis → PostgreSQL** 这一段出向 IO 的逐层耗时？可在同一个 Arthas 会话里再敲一条：
  ```text
  trace com.aiexplorer.researchagent.application.service.observability.A8ObservabilityBenchService queryTagSummaryOptimized -n 1
  ```

#### ④ ⚠️ 演练后环境恢复与清理提醒
- **必须卸载 Arthas！** 抓完堆栈后，千万不要直接关掉终端窗口就走（`quit` 只断开客户端，Arthas 服务端和字节码增强还留在你的 Java 进程里占用内存！），务必在 `[arthas@<PID>]$` 里输入：
  ```text
  stop
  ```
  看到 `Resetting all enhanced classes ... Arthas Server is going to shutdown...` 才算彻底恢复干净；
- 若本次演练临时新启了 `research-nginx`，结束后可按需保持运行或 `docker stop research-nginx` 释放内存。

---

<a id="http6-5"></a>
## 五、全链路 ⚠️ 生产避坑红线（正反实例对照）

理解了 6 层全链路，以下 **5 个线上最高发的生产事故** 你一眼就能看穿根因：

### ⚠️ 红线 1：往 `ThreadLocal` 存用户信息 / `traceId` 忘了在 `finally` 清理 → 线程池串数据事故！

- **❌ 错误写法（高危事故）**：
  ```java
  // 某个自定义 Filter 或拦截器里直接 set，没写 try-finally remove()
  public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain) throws Exception {
      UserContextHolder.set(parseUser(req)); // 塞进 Worker 线程 http-nio-8080-exec-16
      chain.doFilter(req, res);
      // 一旦业务抛异常提前中断，或者根本忘了清理：
      // 1ms 后同一个线程 exec-16 接待下一位普通用户，直接读到上一位管理员的 UserContext！
      // 后果：灾难级数据越权串号 + 线程池长生命周期引发 ThreadLocalMap Value 内存泄漏 OOM！
  }
  ```
- **✅ 正确写法**：
  ```java
  public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain) throws Exception {
      UserContextHolder.set(parseUser(req));
      try {
          chain.doFilter(req, res);
      } finally {
          UserContextHolder.clear(); // 无论正常返回还是抛异常，强制执行 ThreadLocal.remove()！
      }
  }
  ```

### ⚠️ 红线 2：在 Filter 里直接读完 `request.getInputStream()` 做签名校验 → Controller `@RequestBody` 直接炸空流！

- **❌ 错误写法（真实高频报错）**：
  ```java
  // 在自定义 Filter 里直接把原始输入流读了一遍算 HMAC 签名
  String body = new String(request.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
  verifySignature(body);
  filterChain.doFilter(request, response);
  // 后果：Socket 字节流默认只能消费一次！流指针已到末尾，请求走到 Controller 的 @RequestBody 时
  // Jackson 读到 0 字节，直接爆 400：HttpMessageNotReadableException: Required request body is missing!
  ```
- **✅ 正确写法**：
  ```java
  // 使用可重复读的 Wrapper 包装（参考本项目 BodyCachingFilter.java）
  ContentCachingRequestWrapper wrapped = new ContentCachingRequestWrapper(request);
  // 或自定义把字节数组缓存在内存并重写 getInputStream() / getReader() 的包装类
  filterChain.doFilter(wrapped, response); // 后续 Jackson 可完整读出 JSON 请求体
  ```

### ⚠️ 红线 3：Tomcat 线程池（200）远大于 HikariCP 连接池（10）且下游无超时 → 整站雪崩 `504`！

- **❌ 错误写法（雪崩常见诱因）**：
  ```yaml
  # 盲目把 Tomcat 线程调大到 500，却放任 HikariCP 只有 10 连接，且调第三方 LLM / 下游 HTTP 不设 readTimeout
  server:
    tomcat:
      threads:
        max: 500
  # 后果：一旦 1 条慢 SQL 或外部接口卡住 30 秒，10 条 DB 连接瞬间被占满，剩下 490 个 Tomcat Worker 线程
  # 全部卡死在 HikariCP 等待队列里 -> 连最轻量的 /actuator/health 探针都拿不到线程，触发 K8s 误杀重启 + Nginx 满屏 504！
  ```
- **✅ 正确写法**：
  ```yaml
  # 1) 合理规划连接池与超时快速失败；2) 慢 IO/LLM 调用切独立隔离线程池或异步队列（衔接 A3 / A9）
  spring:
    datasource:
      hikari:
        maximum-pool-size: 20       # 按 CPU 核数与 DB 承载压测评估，非越大越好
        connection-timeout: 3000    # 借连接超过 3 秒立刻快速失败，不拖死整条 Tomcat 线程池
  ```

### ⚠️ 红线 4：同类内部 `this.method()` 自调用 → Spring AOP 代理（`@Transactional` / `@PreAuthorize`）静默失效！

- **❌ 错误写法（极其隐蔽）**：
  ```java
  @Service
  public class OrderService {
      public void createOrder() {
          this.saveWithTx(); // ❌ 通过 this 直接调原对象方法，完全绕过了第 5 层的 CGLIB AOP 代理外壳！
      }                      // 后果：@Transactional 压根没开事务，中途报错数据只写一半不回滚！

      @Transactional
      public void saveWithTx() { ... }
  }
  ```
- **✅ 正确写法**：
  ```java
  // 将带 @Transactional / @PreAuthorize 的方法拆分到独立协作 Service Bean，经由 Spring 注入的代理对象调用；
  // 或在复杂编排中显式注入 TransactionTemplate 编程式控事务（彻底消除代理盲区）。
  ```

### ⚠️ 红线 5：Docker Nginx 容器里用 `docker exec ... tail /var/log/nginx/access.log` 卡死终端！

- **❌ 错误写法（本课真机踩坑复盘）**：
  ```powershell
  # 官方 nginx Docker 镜像把 /var/log/nginx/access.log 软链接到了 /dev/stdout，
  # 在容器内用 tail 读标准输出设备文件会无限阻塞挂死命令行！
  docker exec research-nginx tail -n 5 /var/log/nginx/access.log
  ```
- **✅ 正确写法**：
  ```powershell
  # 直接读 Docker 引擎接管的标准输出日志流，毫秒返回且永不卡死
  docker logs --tail 5 research-nginx
  ```

---

<a id="http6-6"></a>
## 六、面试必答验收清单（基础 + 进阶 6 题）

1. **【经典总纲题】从浏览器输入 URL 回车到页面拿到 JSON 响应，全过程发生了什么？（高级后端版高分答法）**
   - **高分结构（6 层清晰分层，别只背前端浏览器那半截！）**：① 客户端 URL 解析 → DNS 多级缓存 → TCP 三次握手 / TLS 握手 → 发 HTTP 报文；② 服务端 Nginx 反向代理/限流 → 网卡 DMA 与内核协议栈拆包进 Socket 缓冲区 → `epoll` 唤醒；③ Tomcat `Acceptor` 接连、`Poller` 监听事件、交由 `Worker` 线程池做 `Coyote` HTTP 拆包；④ Servlet Filter 链（编码 → Micrometer/MDC 注入 `traceId` → Spring Security 验 JWT 鉴权）；⑤ `DispatcherServlet` 查 `HandlerMapping` → `Interceptor` → `Jackson` 反序列化 + `@Valid` 校验 → 反射 + AOP 代理（`@Transactional` / 审计）；⑥ JVM 执行业务 + 出向 IO（Redis / HikariCP + MyBatis 查库）→ 序列化回包（或 `@RestControllerAdvice` 异常兜底）→ 洋葱逆序清空 `ThreadLocal` → 写回内核发包，连接按 Keep-Alive 复用。
2. **【衔接 A7 必问】既然 Tomcat 底层用了 NIO `epoll` 多路复用，为什么还需要 200 个 Worker 业务线程池？**
   - **要点**：`epoll`（`Poller` 线程）只解决“用 1 个线程同时监听几千条空闲长连接有没有来数据”的 IO 等待问题；一旦数据到了，后面你的代码里有 **阻塞式 JDBC 查库、复杂 JSON 解析、加解密计算**，如果全挤在 1 个 Poller 线程里跑，1 条慢 SQL 就会把其余 8000 条连接全部卡死。所以必须 **IO 线程（Poller）与业务线程（Worker）解耦**（Netty 遇到耗时 DB 操作同理也要切给业务线程池！）。
3. **【框架边界高频】Filter、Interceptor、Spring AOP 三者执行顺序与选型区别是什么？**
   - **要点**：执行顺序为 **`Filter` → `DispatcherServlet` → `Interceptor.preHandle` → `AOP` → `Controller/Service` → `AOP 后置` → `Interceptor.postHandle / afterCompletion` → `Filter 收尾`**；
   - **一句话分工**：**Filter 管原始 HTTP 报文与全局安全/链路**（不知道 Controller 方法）；**Interceptor 管 MVC 路由级拦截**（拿得到 `HandlerMethod`）；**AOP 管纯 Java 方法级横切**（事务、方法权限、审计，与 HTTP 无关）。
4. **【原理基础题】TCP 三次握手为什么不是两次？为什么 DNS 解析有多级缓存？**
   - **要点**：① 若只两次握手，网络里滞留的失效旧 `SYN` 迟到后，服务端立刻分配资源建立半死不活的无效连接（浪费内存与 FD）；三次握手靠客户端最终 `ACK` 确认双向收发能力正常；② DNS 按 `浏览器 → OS → hosts → 路由器 → 运营商 → 根服务器` 逐级缓存，核心原则是 **“能就近命中绝不跨网递归”**，大幅降低首包建连延迟并保护根域名服务器。
5. **【排障实战题】为什么 Spring Security 拦截的 `401` 错误，我的 `@RestControllerAdvice` 全局异常处理器没抓到？**
   - **要点**：看第 4 层与第 5 层的位置关系！`JwtAuthenticationFilter` / `AuthorizationFilter` 跑在 **Servlet Filter 层**，请求根本还没进到 `DispatcherServlet`，而 `@RestControllerAdvice` 挂在 `DispatcherServlet` 内部，鞭长莫及。401/403 必须配置 Spring Security 专属的 `AuthenticationEntryPoint` 与 `AccessDeniedHandler`（本项目已在 [SecurityConfiguration.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java) 统一处理）。
6. **【线上排障题】一个接口平时 20ms，突然飙到 3 秒，按 6 层链路你怎么 1 分钟内定位慢在哪一层？**
   - **要点**：① 先看 Nginx 日志 `rt` vs `urt`（区分慢在公网/网关还是慢在 Java 后端）；② 再看 Grafana / Zipkin 瀑布图或日志 `traceId`（区分慢在 Tomcat 排队、Spring Security 验签、还是 Service 内某条 SQL/Redis 出向 IO）；③ 若无日志埋点，直接用 **Arthas `trace`** 逐层打印毫秒耗时定位元凶方法行。

---

<a id="http6-7"></a>
## 七、涉及文件索引

### 1. 本课配套实验与核心源码（站外文件：本地 · 网页版双入口）

| 文件 | 所属链路层 | 作用说明 |
|---|---|---|
| [HttpRequestLifecycleLab.java](../../example-java/HttpRequestLifecycleLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/HttpRequestLifecycleLab.java) | 全 6 层透明模拟 | 零依赖手写 Mini-Tomcat + Mini-MVC + Mini-AOP 实验（200 / 401 / 400 三对照） |
| [nginx.conf](../../backend/docker/nginx/nginx.conf) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/docker/nginx/nginx.conf) | 第 2 层（网关） | Docker Nginx 8088 反向代理 `/api/` 至宿主机 8080 与 Keep-Alive 配置 |
| [application.yml](../../backend/src/main/resources/application.yml) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/resources/application.yml) | 第 3/4 层（容器/观测） | 端口 `8080`、优雅停机、Micrometer 指标直方图与 MDC 日志格式配置 |
| [SecurityConfiguration.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/SecurityConfiguration.java) | 第 4 层（安全过滤链） | Spring Security 6 `SecurityFilterChain` 组装与 401/403 兜底配置 |
| [JwtAuthenticationFilter.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/JwtAuthenticationFilter.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/security/JwtAuthenticationFilter.java) | 第 4 层（认证 Filter） | Bearer JWT 验签、黑名单校验与 `SecurityContextHolder` 写入 |
| [BodyCachingFilter.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/web/BodyCachingFilter.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/web/BodyCachingFilter.java) | 第 4 层（自定义 Filter） | 解决请求体输入流只能读一次的 `ContentCachingRequestWrapper` 封装 |
| [RequestTraceFilter.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/web/RequestTraceFilter.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/web/RequestTraceFilter.java) | 第 4 层（自定义 Filter） | 容器级请求轨迹与耗时日志记录 |
| [RequestTraceInterceptor.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/web/RequestTraceInterceptor.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/web/RequestTraceInterceptor.java) | 第 5 层（MVC 拦截器） | 演示 `preHandle / postHandle / afterCompletion` 三段式钩子 |
| [AuditAspect.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/aop/AuditAspect.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/aop/AuditAspect.java) | 第 5 层（AOP 代理） | 操作审计动态代理切面实现 |
| [A8ObservabilityBenchController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/observability/A8ObservabilityBenchController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/observability/A8ObservabilityBenchController.java) | 第 5 层（标本入口） | 本课贯穿标本 `GET /api/v1/observability/bench/optimized` 控制器 |
| [A8ObservabilityBenchService.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/observability/A8ObservabilityBenchService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/observability/A8ObservabilityBenchService.java) | 第 6 层（业务+出向 IO） | Redis 缓存读取、单飞锁防击穿与 MyBatis 批量聚合查 PostgreSQL |
| [ApiExceptionHandler.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/ApiExceptionHandler.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/ApiExceptionHandler.java) | 第 6 层（异常兜底） | `@RestControllerAdvice` 全局异常统一翻译器 |

### 2. 站内关联讲义与速查手册

- [00 · HTTP 与网络实战总纲](./00·课程总纲.md) ｜ [01 · 报文解剖](./01·报文解剖.md) ｜ [04 · 长连接与 SSE](./04·长连接与SSE.md) ｜ [05 · HTTPS 握手](./05·HTTPS握手.md)
- [SP3 · MVC 请求处理全流程](../Spring基础实战/SP3·MVC请求处理全流程.md) ｜ [SP8 · Filter 与 Interceptor 深入](../Spring基础实战/SP8·Filter与Interceptor深入.md) ｜ [SB4 · 内嵌容器 Tomcat 与部署](../SpringBoot实战/SB4·内嵌容器与部署.md)
- [A1 · 安全认证与鉴权实战](../高级后端进阶/A1·安全认证与鉴权实战.md) ｜ [A2 · JVM 深度调优与 Arthas 线上故障实战](../高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md) ｜ [A7 · 网络底层、Netty 与 Nginx 实战](../高级后端进阶/A7·网络底层Netty与Nginx实战.md) ｜ [A8 · 可观测全栈大盘与性能压测闭环](../高级后端进阶/A8·可观测全栈大盘与性能压测闭环.md)
- [13 · Arthas 与 JVM 诊断命令速查](../开发速查手册/13·Arthas与JVM诊断命令速查.md) ｜ [16 · Nginx 命令与配置精读](../开发速查手册/16·Nginx命令与配置精读.md) ｜ [18 · 后端高频术语与英文简写速查词典](../开发速查手册/18·后端高频术语与英文简写速查词典.md)

---

<a id="http6-8"></a>
## 八、常见疑问与问答记录（Q&A）

> 后续阅读本课或动手跑双实验时产生的任何深度原理追问（例如“Tomcat 换成 WebFlux/Netty 这 6 层会怎么变？”、“Java 21 虚拟线程开启后 Worker 线程池会怎样？”等），均将按 `Q1 / Q2` 详细沉淀于此，方便随时复查。
