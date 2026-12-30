# 04 · 长连接、HTTP/2/3 演进与 SSE 流式推送实战

> **定位**：HTTP 网络专题第四课——彻底讲清 HTTP 传输层从 **1.0 短连接 → 1.1 `Keep-Alive`（与队头阻塞）→ HTTP/2 多路复用 → HTTP/3 QUIC** 的演进脉络，并深度解剖 AI 时代与本项目核心在用的 **SSE（Server-Sent Events）单向流式协议**（串联 1.0 基础版 `TaskProgressStreamService` → 2.0 生产版 A9 `A9AiStreamGovernanceService` 断线秒停推理 + `Last-Event-ID` 断点续传 + Nginx `proxy_buffering off` 必改红线）。
> **状态**：⬜ 未学习（讲义已按 v1.8.0 就绪，待逐课精读）
> **返回总纲**：[00 · HTTP 与网络实战总纲](./00·课程总纲.md) ｜ **上一课**：[03 · 状态码全景](./03·状态码全景.md) ｜ **下一课**：[04B · WebSocket 原理与高可靠不丢消息实战](./04B·WebSocket原理与高可靠不丢消息实战.md) ｜ **强关联进阶**：[A7 · 网络底层 Netty 与 Nginx](../高级后端进阶/A7·网络底层Netty与Nginx实战.md) / [A9 · AI 与 Java Agent 生产化](../高级后端进阶/A9·AI与JavaAgent生产化加分项.md)

---

## 目录

- [一、先建心智（前端 `EventSource` 打字机效果 → 后端长连接与 SSE 推送引擎）](#http4-1)
- [二、协议演进与 SSE 底层机制](#http4-2)
  - [2.1 HTTP/1.0 → 1.1 Keep-Alive → HTTP/2 多路复用 → HTTP/3 QUIC 全景演化](#http4-2-1)
  - [2.2 关键辨析：HTTP/2 多路复用 vs Linux `epoll` IO 多路复用](#http4-2-2)
  - [2.3 SSE 协议报文解剖（`id / event / data / retry` 与 `Last-Event-ID` 断点续传）](#http4-2-3)
  - [2.4 本项目双代 SSE 引擎演进：基础推送 vs A9 生产流式治理](#http4-2-4)
  - [2.5 实时通信选型矩阵：短轮询 vs 长轮询 vs SSE vs WebSocket](#http4-2-5)
- [三、最小代码示例（本项目 `TaskProgressStreamService` 与 A9 `SseEmitter` 治理骨架）](#http4-3)
- [四、本机真机实测与完整四件套演练（Keep-Alive 同端口复用 + 真机抓本项目真实 SSE 帧）](#http4-4)
- [五、长连接与 SSE ⚠️ 生产避坑红线（正反实例对照）](#http4-5)
- [六、面试必答验收清单](#http4-6)
- [七、涉及文件索引](#http4-7)
- [八、常见疑问与问答记录（Q&A）](#http4-8)
  - [Q1：工作中遇到的 WebSocket 消息经常“有时收到、有时收不到”，是技术难还是协议天生无法避免的缺陷？](#http4-qa-1)

<details>
<summary>📖 <strong>本篇高频术语速查（点击展开，忘词 1 秒复查：Keep-Alive / HOL Blocking / HTTP/2 / QUIC / SSE / Last-Event-ID / TTFT 等）</strong></summary>

| 术语 / 简写 | 英文全称 | 一句大白话记住它 |
|---|---|---|
| **`Keep-Alive`** | HTTP Persistent Connection（长连接复用） | 建好一条 TCP 连接别急着挂断，连续发多个 HTTP 请求共用它，省掉反复三次握手与 TLS 握手 |
| **`HOL Blocking`** | Head-of-Line Blocking（队头阻塞） | 排在队伍最前面的请求/数据包慢了或丢了，后面已经准备好的全得干等它通过 |
| **`HTTP/2` & `HPACK`** | HTTP/2 Binary Framing & Header Compression | 把请求切成带 Stream ID 的二进制小帧，单条 TCP 上真正并发交错收发 + 压缩重复请求头 |
| **`QUIC` / `HTTP/3`** | Quick UDP Internet Connections | 抛弃 TCP 改基于 UDP 实现可靠传输，每个流独立丢包重传，彻底消灭 TCP 层队头阻塞 |
| **`SSE`** | Server-Sent Events（服务端单向流推送） | 本质是一条“不关门的分块 HTTP 响应”，服务端持续往里吐 `data: ...\n\n`（AI 对话打字机标配） |
| **`Last-Event-ID`** | SSE Reconnect Header（断点续传头） | 浏览器 `EventSource` 闪断重连时自动带上的最后事件编号，让服务端从断点无缝续吐 |
| **`SseEmitter`** | Spring MVC SSE Emitter | Spring Web 封装的异步响应发射器，把响应流挂起不阻塞 Tomcat 线程，由后台线程随时 `.send()` |
| **`TTFT`** | Time To First Token（首字延迟） | AI 流式接口从提问到吐出第一个字的等待耗时，决定体感流畅度的头号指标 |

> 完整 100+ 全站术语按字母/领域查：[18 · 后端高频术语与英文简写速查词典](../开发速查手册/18·后端高频术语与英文简写速查词典.md)

</details>

---

<a id="http4-1"></a>
## 一、先建心智（前端 `EventSource` 打字机效果 → 后端长连接与 SSE 推送引擎）

**SSE（Server-Sent Events，服务端发送事件）是什么**：基于标准 HTTP 协议的 **服务端 → 客户端单向持续推送技术**——它不需要升级成 WebSocket，本质上就是 **“把一条普通的 HTTP 响应流保持打开不关闭，服务端算出一段就往里塞一段 `data: ...\n\n`，直到全部吐完再关闭”**。

前端同学写过 ChatGPT / AI 助手的打字机流，一定用过 `new EventSource('/api/tasks/.../stream')` 或 `fetch` 读取 `ReadableStream`。这节课从最底层的 **TCP 连接复用** 讲起，一路拆到本项目两套真实在跑的 Spring Boot SSE 服务。

---

<a id="http4-2"></a>
## 二、协议演进与 SSE 底层机制

<a id="http4-2-1"></a>
### 2.1 HTTP/1.0 → 1.1 Keep-Alive → HTTP/2 多路复用 → HTTP/3 QUIC 全景演化

```mermaid
flowchart TB
    V10["① HTTP/1.0（短连接时代）\n每发 1 个请求 = 建 1 次 TCP 握手 + 断 1 次挥手\n❌ 开销巨大 + 大量 TIME_WAIT 端口耗尽"] --> V11["② HTTP/1.1（Keep-Alive 默认长连接）\n1 条 TCP 复用发多个请求，但必须「排队串行」\n❌ 应用层队头阻塞（前一个慢，后面全干等）\n（浏览器被迫开 6 条并发 TCP 连接硬顶）"]
    V11 --> V2["③ HTTP/2（二进制分帧 + 多路复用 + HPACK）\n1 条 TCP 上拆成带 Stream ID 的小帧并发乱序发\n✅ 彻底解决 HTTP 应用层队头阻塞\n⚠️ 仍残余 TCP 层队头阻塞（丢 1 个 TCP 包全流卡顿）"]
    V2 --> V3["④ HTTP/3（基于 UDP 的 QUIC 协议）\n内置 TLS 1.3（0-RTT/1-RTT 快速建连）+ 流级独立丢包恢复\n✅ 彻底消除 TCP 队头阻塞 + 手机切 Wi-Fi/5G 连接不断！"]

    style V11 fill:#fff3cd,stroke:#f59f00,stroke-width:2px
    style V2 fill:#e7f5ff,stroke:#1971c2,stroke-width:2px
    style V3 fill:#d3f9d8,stroke:#2b8a3e,stroke-width:2px
```

---

<a id="http4-2-2"></a>
### 2.2 关键辨析：HTTP/2 多路复用 vs Linux `epoll` IO 多路复用

这两个词都叫“多路复用”，但**完全处于不同层次**（详见 [A7 课 Q1](../高级后端进阶/A7·网络底层Netty与Nginx实战.md#a7-qa-1)）：

| 维度 | HTTP/2 多路复用（应用层协议） | Linux `epoll` IO 多路复用（操作系统内核） |
|---|---|---|
| **复用的是什么？** | 复用 **1 条 TCP 连接**，在里面并发跑多个 HTTP 请求流（Stream） | 复用 **1 个服务端线程**，同时监控 **10 万条不同客户端的 TCP 连接（FD）** |
| **解决什么痛点？** | 解决单客户端与服务器之间的应用层队头阻塞与建连开销 | 解决服务端“1 连接 1 线程（BIO）”内存爆炸扛不住高并发的问题 |
| **一句话区别** | **“1 条高速公路跑多辆车”** | **“1 个交警盯住 10 万个路口”** |

---

<a id="http4-2-3"></a>
### 2.3 SSE 协议报文解剖（`id / event / data / retry` 与 `Last-Event-ID` 断点续传）

SSE 协议简洁到令人发指——只要响应头声明 **`Content-Type: text/event-stream`**（配合 `Transfer-Encoding: chunked`），正文里每条消息用 **`\n\n`（空行）** 结束，总共只有 4 个标准字段：

```http
HTTP/1.1 200 OK
Content-Type: text/event-stream
Cache-Control: no-cache
Transfer-Encoding: chunked

id: 1
event: token
data: {"delta":"TCP 是无边界字节流","tokens":8}

id: 2
event: token
data: {"delta":"所以需要靠长度头或分隔符拆包","tokens":8}

retry: 3000
event: done
data: {"status":"COMPLETED"}

```

- **`id:`**：本条事件的递增序号；一旦网络闪断，浏览器 `EventSource` 重连时会自动在 HTTP 请求头带上 **`Last-Event-ID: 2`**，服务端即可从第 3 块无缝续吐！
- **`event:`**：自定义事件名（不写默认叫 `message`）；前端用 `eventSource.addEventListener('token', ...)` 分类监听；
- **`data:`**：消息正文（最常放 JSON 字符串；多行正文可连续写多个 `data:` 行）；
- **`retry:`**：服务端建议客户端断线后等待多少毫秒自动重连（如 `3000` 毫秒）。

---

<a id="http4-2-4"></a>
### 2.4 本项目双代 SSE 引擎演进：基础推送 vs A9 生产流式治理

| 维度 | 1.0 基础任务进度版（`TaskProgressStreamService`） | 2.0 生产 AI 流式治理版（A9 `A9AiStreamGovernanceService`） |
|---|---|---|
| **应用场景** | 研究任务进度实时推送（`GET /api/tasks/{id}/stream`） | AI 大模型打字机流式问答（`GET /api/v1/ai/stream/chat`） |
| **核心容器** | `ConcurrentHashMap<UUID, CopyOnWriteArrayList<SseEmitter>>`（支持多页面订阅同一任务） | 有界 Caffeine 会话缓冲（TTL 10min / 上限 64）+ `activeCancelFlags` 取消句柄表 |
| **断线省钱机制** | 注册 `onCompletion / onTimeout / onError` 移除无效 Emitter 防内存泄漏 | 检测到断线立刻置位 `AtomicBoolean cancelled = true` **秒级掐断下游大模型推理，实打实省 Token 账单！** |
| **断点续传与背压** | 无历史事件重放；直接在业务发布线程推送 | 原生支持 **`Last-Event-ID` 断点续传** + 独立有界背压线程池（`core=2, max=16, queue=64`）保护 Tomcat 主线程池 + **TTFT 首字延迟 Prometheus 埋点** |

---

<a id="http4-2-5"></a>
### 2.5 实时通信选型矩阵：短轮询 vs 长轮询 vs SSE vs WebSocket

| 方案 | 通信方向 | 底层协议 | 断线重连 | 网关/代理兼容性 | 最佳业务选型 |
|---|---|---|---|---|---|
| **短轮询（`setInterval`）** | 伪实时（定时拉） | 普通 HTTP | 天然 | 100% | 低频状态查询（如每 10 秒查一次支付结果） |
| **长轮询（Long Polling）** | 服务端有新数据才回 | 普通 HTTP | 客户端手写循环 | 好 | 配置中心热推送（Nacos / Apollo 经典机制） |
| **⭐ SSE** | **单向（服务端 → 客户端）** | **纯 HTTP/1.1 或 HTTP/2** | **浏览器 `EventSource` 自动带 `Last-Event-ID` 重连** | **极佳（Nginx 仅需关 `proxy_buffering off`）** | **AI 打字机对话、任务进度条、系统通知、实时监控流** |
| **WebSocket** | **全双工双向** | `101` 协议升级（`ws://` / `wss://`） | 需客户端手写心跳与重连 | 中（需配置 `Upgrade` / `Connection` 透传） | **多人在线聊天室、协同文档、实时棋牌/音视频信令** |

> **选型黄金法则**：只要业务只需要“服务端单向推、客户端偶发调普通 POST 控制”，**优先选 SSE**——天然走 HTTP、复用 JWT 鉴权、自带断点续传，复杂度比 WebSocket 低一个量级！

---

<a id="http4-3"></a>
## 三、最小代码示例（本项目 `TaskProgressStreamService` SSE 订阅与清理骨架）

```java
@Service
public class TaskProgressStreamService {
    // 多线程并发访问（Tomcat 线程注册、异步执行线程广播推送）-> 必须用 ConcurrentHashMap + CopyOnWriteArrayList！
    private final Map<UUID, List<SseEmitter>> emittersByTaskId = new ConcurrentHashMap<>();

    public SseEmitter subscribe(UUID taskId) {
        SseEmitter emitter = new SseEmitter(0L); // 生产建议按业务设显式超时（如 60_000L~300_000L）防僵尸连接
        emittersByTaskId.computeIfAbsent(taskId, k -> new CopyOnWriteArrayList<>()).add(emitter);

        // ★ 铁律：三个生命周期回调必须全部注册清理，否则断连的 Emitter 永久挂在 Map 里撑爆堆内存 OOM！
        emitter.onCompletion(() -> removeEmitter(taskId, emitter));
        emitter.onTimeout(() -> removeEmitter(taskId, emitter));
        emitter.onError(ex -> removeEmitter(taskId, emitter));

        // 建连后立刻发一条 connected 握手事件，让客户端确认流已通
        sendEvent(taskId, emitter, "connected", Map.of("taskId", taskId, "message", "SSE 连接已建立"));
        return emitter;
    }
}
```
> 完整真源码：
> - [TaskProgressStreamService.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/TaskProgressStreamService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/TaskProgressStreamService.java)
> - [A9AiStreamGovernanceService.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/ai/A9AiStreamGovernanceService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/ai/A9AiStreamGovernanceService.java)

---

<a id="http4-4"></a>
## 四、本机真机实测与完整四件套演练（Keep-Alive 同端口复用 + 真机抓本项目真实 SSE 帧）

### ① 可直接复制执行的分步命令（Windows PowerShell 5.1）

```powershell
# 前置：确保 Docker research-nginx (8088) 与本地 backend (8080) 正在运行

# 实验 1：单条 curl.exe 连续发 2 个请求，亲眼看 HTTP/1.1 Keep-Alive 复用同一条 TCP 连接（只握手 1 次！）
curl.exe --noproxy "*" -v -s -o NUL `
  "http://127.0.0.1:8088/api/v1/observability/bench/optimized?limit=1" `
  "http://127.0.0.1:8088/api/v1/observability/bench/optimized?limit=1" 2>&1 |
  Select-String -Pattern "Established|Connection #0|left intact|> GET|< HTTP"

# 实验 2：订阅本项目真实任务进度 SSE 流（-N 关闭 curl 本地缓冲实现实时流式打印，--max-time 2 两秒后自动断开）
curl.exe --noproxy "*" -s -N -i --max-time 2 "http://127.0.0.1:8080/api/tasks/aaaaaaaa-0000-0000-0000-000000000001/stream"
```

### ② 本机真机实测输出与「📖 逐字段白话解读」

```text
# === 实验 1：Keep-Alive 复用同一条 TCP 连接（注意全过程只出现 1 次 Established connection！）===
* Established connection to 127.0.0.1 (127.0.0.1 port 8088) from 127.0.0.1 port 56527
> GET /api/v1/observability/bench/optimized?limit=1 HTTP/1.1
< HTTP/1.1 200
* Connection #0 to host 127.0.0.1:8088 left intact
> GET /api/v1/observability/bench/optimized?limit=1 HTTP/1.1
< HTTP/1.1 200
* Connection #0 to host 127.0.0.1:8088 left intact

# === 实验 2：本项目 TaskProgressStreamService 真实吐出的 SSE 流 ===
HTTP/1.1 200
Content-Type: text/event-stream
Transfer-Encoding: chunked
Cache-Control: no-cache, no-store, max-age=0, must-revalidate
Date: Wed, 30 Dec 2026 04:09:02 GMT

event:connected
data:{"message":"SSE 连接已建立","taskId":"aaaaaaaa-0000-0000-0000-000000000001"}

```

**📖 这份实测输出怎么读（逐字段白话翻译）**：

| 输出片段 | 白话含义 | 关键判读标准 |
|---|---|---|
| `from 127.0.0.1 port 56527` + 两次 `Connection #0 ... left intact` | 第 1 个请求用本地端口 `56527` 完成三次握手后连接保持打开；第 2 个请求**直接跳过握手复用同一条 `Connection #0`** | 若看到每次都重新 `Established connection` 且换新端口，说明服务端回了 `Connection: close`（或 Nginx 漏配 `proxy_http_version 1.1`），高并发极易炸 `TIME_WAIT`！ |
| `Content-Type: text/event-stream` + `Transfer-Encoding: chunked` | SSE 协议的“黄金双标配”：声明这是持久事件流 + 边产出边分块发送 | 缺 `text/event-stream` 时前端 `new EventSource()` 会直接报协议错误拒绝连接 |
| `event:connected` + `data:{...}` + 末尾空行 | 标准 SSE 帧：事件名 `connected`，负载 JSON，最后双换行 `\n\n` 告诉浏览器“这一帧收齐了，立刻触发回调！” | 必须加 `-N`（`--no-buffer`）参数，否则 `curl` 自己攒够 1KB 才刷屏，看起来像卡住 |

### ③ 异常与边界分支提示
- 实验 2 加了 `--max-time 2`，2 秒后 `curl.exe` 主动退出可能会打印退出码 `28`（Operation timed out），这正是我们预期中“模拟客户端 2 秒后主动断开 SSE 长连接”，此时服务端会立刻触发 `emitter.onCompletion()` 清理连接！
- 若想演练 AI 打字机断线取消省 Token 与 `Last-Event-ID: 3` 断点续传，可直接转战 [A9 课实验二](../高级后端进阶/A9·AI与JavaAgent生产化加分项.md)。

### ④ ⚠️ 演练后环境恢复与清理提醒
- 两组实验均为纯只读查询/订阅，2 秒自动断连释放 `SseEmitter`，无数据残留。

---

<a id="http4-5"></a>
## 五、长连接与 SSE ⚠️ 生产避坑红线（正反实例对照）

### ⚠️ 红线 1：Nginx 反向代理 SSE 接口没关 `proxy_buffering` → 前端打字机卡死 30 秒最后一次性全蹦出来！

- **❌ 错误写法（AI 项目上云第一大坑）**：
  ```nginx
  location ^~ /api/research/stream {
      proxy_pass http://research_backend;
      # ❌ Nginx 默认 proxy_buffering on：会先把后端吐的 SSE 字节死死攒在缓冲区里，
      #    直到攒满 4KB~8KB 或等整条回答结束才一口气发给浏览器 -> 流式体感彻底消失，还极易触发超时断连！
  }
  ```
- **✅ 正确写法（见本项目 `nginx.conf`）**：
  ```nginx
  location ^~ /api/research/stream {
      proxy_pass http://research_backend;
      proxy_http_version 1.1;
      proxy_set_header Connection "";   # 保持上游长连接且不透传 close
      proxy_buffering off;              # ★ 关闭代理缓冲：后端吐 1 个字，Nginx 毫秒级直推前端！
      proxy_cache off;
      chunked_transfer_encoding on;
      proxy_read_timeout 300s;          # 调大流式读超时，防大模型思考超过默认 60s 被 Nginx 误杀 504
  }
  ```

### ⚠️ 红线 2：HTTP/1.1 下同域名打开超过 6 个 SSE 标签页 → 整个网站所有接口全部卡死假死！

- **❌ 踩坑现象**：
  - 浏览器对 **HTTP/1.1 同域名** 强制限制最多 **6 条并发 TCP 连接**；每条 SSE 独占 1 条不关闭的连接，如果用户一口气开 6 个页面都挂着 SSE，第 7 个普通 `GET/POST` 请求会永久排在浏览器队列里转圈假死！
- **✅ 生产标准解法**：
  - **首选开启 HTTP/2（HTTPS 下默认启用）**：HTTP/2 在单条 TCP 连接上默认支持 **100+ 并发 Stream**，彻底打破 6 连接魔咒；
  - 若暂未升级 HTTP/2，可把 SSE 挂到独立子域名（如 `sse.example.com`）或用前端 `SharedWorker / BroadcastChannel` 多标签页复用 1 条 SSE 连接。

### ⚠️ 红线 3：Nginx 反向代理后端漏配 `proxy_http_version 1.1` + `Connection ""` → 悄悄退回 HTTP/1.0 短连接压爆 `TIME_WAIT`！

- **❌ 错误写法**：
  ```nginx
  upstream research_backend {
      server 10.0.0.12:8080;
      keepalive 32; # 配了长连接池，但下面 location 忘了改 HTTP 版本！
  }
  location /api/ {
      proxy_pass http://research_backend; # ❌ 默认按 HTTP/1.0 + Connection: close 发给后端，keepalive 32 形同虚设！
  }
  ```
- **✅ 正确写法**：
  ```nginx
  location /api/ {
      proxy_pass http://research_backend;
      proxy_http_version 1.1;        # 必须显式升 1.1
      proxy_set_header Connection ""; # 清空默认的 close 头，真正激活上游 Keep-Alive 复用！
  }
  ```

---

<a id="http4-6"></a>
## 六、面试必答验收清单

1. **HTTP/1.1、HTTP/2、HTTP/3 分别解决了什么核心性能瓶颈？**
   - HTTP/1.1 靠 `Keep-Alive` 解决 1.0 每次重建 TCP 的开销，但存在应用层队头阻塞；HTTP/2 靠二进制分帧 + 多路复用 + `HPACK` 解决应用层队头阻塞与头部冗余，但底层仍基于 TCP 存在丢包连坐阻塞；HTTP/3 用基于 UDP 的 `QUIC` 实现流级独立恢复 + 内置 TLS 1.3 快速握手 + 连接迁移，彻底消灭队头阻塞。
2. **为什么本项目 `TaskProgressStreamService` 用 `ConcurrentHashMap` + `CopyOnWriteArrayList` 存 `SseEmitter`？**
   - 满足并发风险三要素（共享 + 可变 + 多线程）：Tomcat HTTP 线程负责注册/移除 Emitter，异步编排线程负责遍历广播事件，若用普通 `HashMap/ArrayList` 必然抛 `ConcurrentModificationException` 甚至死循环/丢数据；且推送是读多写少场景，`CopyOnWriteArrayList` 读无锁遍历极安全。
3. **AI 对话场景为什么几乎清一色选 SSE 而不是 WebSocket？**
   - AI 对话天然是“用户发一次短提问（普通 POST）→ 服务端持续吐几百个字（单向流）”；SSE 纯基于 HTTP，天然兼容现有 JWT 鉴权、网关监控、HTTP/2 多路复用，还原生自带断线自动重连和 `Last-Event-ID` 断点续传，服务端运维与连接状态成本远低于双向有状态的 WebSocket。
4. **线上 SSE 用户中途点“停止生成”或直接关掉网页，后端如果不处理会发生什么？怎么防？**
   - 如果不监听断连，后端线程还会傻傻继续调大模型生成剩余 2000 个 Token 再白白扔掉，浪费巨额算力费用与线程池名额；必须像本项目 A9 那样在 `onCompletion / onTimeout / onError` 与写入 `IOException` 时立刻触发取消标记掐断下游推理流！

---

<a id="http4-7"></a>
## 七、涉及文件索引

- **站外核心源码与配置（本地 · 网页版双入口）**：
  - [TaskProgressStreamService.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/TaskProgressStreamService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/TaskProgressStreamService.java)（1.0 任务进度 SSE 广播服务）
  - [A9AiStreamGovernanceService.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/ai/A9AiStreamGovernanceService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/ai/A9AiStreamGovernanceService.java)（2.0 AI 流式背压、断线取消与 `Last-Event-ID` 断点续传）
  - [nginx.conf](../../backend/docker/nginx/nginx.conf) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/docker/nginx/nginx.conf)（`keepalive 32` + SSE `proxy_buffering off` 配置）
- **站内关联讲义**：
  - [00 · HTTP 与网络实战总纲](./00·课程总纲.md) ｜ [03 · 状态码全景](./03·状态码全景.md) ｜ [05 · HTTPS 握手](./05·HTTPS握手.md) ｜ [06 · 从 URL 到响应全链路解剖](./06·从URL到响应.md)
  - [A7 · 网络底层 Netty 与 Nginx](../高级后端进阶/A7·网络底层Netty与Nginx实战.md) ｜ [A9 · AI 与 Java Agent 生产化](../高级后端进阶/A9·AI与JavaAgent生产化加分项.md)

---

<a id="http4-8"></a>
## 八、常见疑问与问答记录（Q&A）

<a id="http4-qa-1"></a>
### Q1：工作中遇到的 WebSocket 消息经常“有时收到、有时收不到”，是技术难还是协议天生无法避免的缺陷？

- **核心结论**：WebSocket 协议本身跑在可靠的 TCP 上，并不存在“随机丢包”的天生缺陷；真正导致线上消息时有时无的，是 WebSocket 属于**强有状态长连接**，一旦直接把单机 Demo 放进公司多节点生产环境，就会撞上 **6 大典型工程坑**：
  1. **多实例集群把 Session 存在单机内存 Map 里**（最常见 50% 丢消息，须用 Redis Pub/Sub / MQ 跨机广播）；
  2. **Nginx 默认 `proxy_read_timeout 60s` 静默掐断 + NAT TCP 半开连接假在线**（须配齐 `Upgrade` 头 + 应用层每 25s `ping/pong` 心跳超时主动判死重连）；
  3. **弱网闪断空窗期 + 后端发完即忘**（物理闪断客观存在，须靠“递增 `seq` 落库 + 重连 `onopen` 调 HTTP 凭 `lastMsgId` 补拉 + 去重/ACK”推拉结合根治）；
  4. **Java 多线程并发调同一个 `Session.sendText()` 抛 `TEXT_FULL_WRITING` 异常被吞**（须用 `ConcurrentWebSocketSessionDecorator` 串行保护）；
  5. **多标签页/多端登录按 `userId` 单值覆盖且 `onClose` 粗暴 `remove(userId)` 误删活连接**（须改用 `Map<userId, Set<Session>>` 精准按 `sessionId` 移除）；
  6. **单条消息超过 Tomcat 默认 8KB 缓冲区触发 `1009` 静默断连**。
- **完整深入专题课**：本问题极其高频且重要，已单独开设完整专题大课配齐 **RFC 6455 帧解码、6 大元凶架构对比图、Spring/Nginx/前端生产代码骨架、Chrome DevTools 3 步破案清单与可运行实验 `WebSocketDeepDiveLab.java`**，详见 👉 **[04B · WebSocket 原理与生产级高可靠不丢消息实战](./04B·WebSocket原理与高可靠不丢消息实战.md)**。
