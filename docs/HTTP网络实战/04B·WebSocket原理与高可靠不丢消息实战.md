# 04B · WebSocket 原理与生产级高可靠不丢消息实战

> **定位**：HTTP 网络专题核心实战课（紧承 04 课 SSE）——彻底破除“WebSocket 是不是天生不稳定、老丢消息？”的职场困惑：向下拆透 **RFC 6455 协议升级（`101 Switching Protocols`）、2 字节极简二进制帧头、掩码与 Ping/Pong 心跳机制**；向上深度复盘生产中 **“有时收到消息、有时收不到消息”的 6 大真实元凶**（多节点单机 Map、Nginx 静默断连/半开连接、闪断空窗期、多线程写 Session 冲突、多标签页误删、8KB 缓冲区超限），给出 **Redis Pub/Sub 集群广播 + 双端心跳 + 推拉结合 `lastMsgId` 补拉 + ACK 去重** 完整大厂级落地方案与可运行真协议实验。
> **状态**：⬜ 未学习（讲义已按 v1.8.0 就绪，待逐课精读）
> **返回总纲**：[00 · HTTP 与网络实战总纲](./00·课程总纲.md) ｜ **上一课**：[04 · 长连接、HTTP/2/3 与 SSE](./04·长连接与SSE.md) ｜ **下一课**：[05 · HTTPS 握手与证书信任链](./05·HTTPS握手.md) ｜ **关联进阶**：[A7 · 网络底层、Netty 与 Nginx](../高级后端进阶/A7·网络底层Netty与Nginx实战.md) / [A3 · JUC 并发底层](../高级后端进阶/A3·JUC并发底层原理深挖.md) / [18 · 全站高频术语词典](../开发速查手册/18·后端高频术语与英文简写速查词典.md)

---

## 目录

- [一、先建心智：WebSocket 经常“时收时收不到”，是技术难还是协议天生缺陷？](#http4b-1)
- [二、WebSocket 协议底层深度剖析（RFC 6455）](#http4b-2)
  - [2.1 借 HTTP 敲门升级：`101 Switching Protocols` 握手时序图](#http4b-2-1)
  - [2.2 切协议后的极简二进制帧结构：Opcode 与客户端 XOR 掩码](#http4b-2-2)
  - [2.3 排障必背：WebSocket 关闭状态码（`1000 / 1006 / 1008 / 1009`）速查表](#http4b-2-3)
- [三、生产级排障核心：为什么消息“有时收到、有时收不到”？（6 大真实元凶全解剖）](#http4b-3)
  - [3.1 架构对比图：单机 Demo 丢消息灾难 vs 生产高可靠零丢消息全景](#http4b-3-1)
  - [3.2 按职场命中率拆透 6 大经典天坑（现象 + 根因 + 标准解法）](#http4b-3-2)
  - [3.3 职场 3 步 1 分钟破案 Checklist（前端用 Chrome DevTools 直接定责）](#http4b-3-3)
- [四、生产级最小代码示例（Spring WebSocket + Nginx 代理 + 前端保活重连补拉）](#http4b-4)
- [五、本机真机实测与完整四件套演练（`WebSocketDeepDiveLab` 3 组硬核实测）](#http4b-5)
- [六、WebSocket ⚠️ 生产避坑红线（正反实例对照）](#http4b-6)
- [七、面试必答验收清单（含高并发 IM / 推送系统设计压轴题）](#http4b-7)
- [八、涉及文件索引](#http4b-8)
- [九、常见疑问与问答记录（Q&A）](#http4b-9)
  - [Q1：“指数退避（指数避让）”是什么意思？为什么光做指数退避还不够，还要加“随机抖动（Jitter）”？](#http4b-qa-1)

<details>
<summary>📖 <strong>本篇高频术语速查（点击展开，忘词 1 秒复查：RFC 6455 / Opcode / Half-Open / Close 1006 / Pub-Sub / STOMP 等）</strong></summary>

| 术语 / 简写 | 英文全称 | 一句大白话记住它 |
|---|---|---|
| **`WebSocket`** | WebSocket Protocol（RFC 6455） | 借 HTTP `101` 敲门升级后，在单条 TCP 上实现的**全双工双向持久二进制通信协议** |
| **`Opcode`** | Operation Code（帧操作码） | WebSocket 二进制帧头里的 4 比特类型标记：`0x1` 文本、`0x2` 二进制、`0x8` 关闭、`0x9` Ping、`0xA` Pong |
| **`Masking`** | Frame Masking（客户端帧掩码） | 规范强制客户端发给服务端的每帧都用随机 4 字节做 XOR 异或混淆，防止老旧透明代理误解析缓存投毒 |
| **`Half-Open`** | TCP Half-Open Connection（半开连接） | 客户端已断网/路由器 NAT 已清理，但服务端没收到 FIN 仍误以为对方在线——导致消息发进黑洞的“假在线” |
| **`Heartbeat`** | Application Heartbeat（应用层心跳） | 双端每 20~30s 互发 `ping/pong` 验活；连续超时主动判死重连，专治半开连接与网关 60s 静默断连 |
| **`Close 1006`** | Abnormal Closure（异常关闭码） | 浏览器没收到服务端正常 Close 帧连接就突然断了（Nginx 超时掐断、网络闪断、后端崩溃最常见代码） |
| **`Close 1009`** | Message Too Big（消息体过大） | 单帧超过 Tomcat（默认 8KB）或 Spring 缓冲区上限触发的强制断连码 |
| **`Pub/Sub`** | Publish / Subscribe（发布订阅模式） | Redis/MQ 广播机制：解决多台后端集群下“业务落在 B 机器、WS 连在 A 机器”找不到人的跨机推送方案 |
| **`Pull + Push`** | 推拉结合架构 | 微信/钉钉不丢消息终极哲学：在线靠 WS 实时推，断线重连后靠 HTTP 带 `lastMsgId` 补拉空窗消息 + 幂等去重 |
| **`STOMP`** | Simple Text Oriented Messaging Protocol | 跑在 WebSocket 之上的发布/订阅子协议（Spring 常用），自带 `/topic` 广播和 `/user` 点对点语义 |

> 完整 115+ 全站术语按字母/领域查：[18 · 后端高频术语与英文简写速查词典](../开发速查手册/18·后端高频术语与英文简写速查词典.md)

</details>

---

<a id="http4b-1"></a>
## 一、先建心智：WebSocket 经常“时收时收不到”，是技术难还是协议天生缺陷？

很多前后端同学在真实公司项目里都被 WebSocket 折磨过——**明明代码看着没报错、连上也能通，可线上用着用着就是“有时收到消息，有时收不到”**。先给一句最透彻的定论：

> **WebSocket 协议本身非常成熟、并不难，它底层跑在可靠的 TCP 上，只要连接活着，TCP 保证字节 0 丢失、0 乱序！**
> 真正让它线上“不稳定”的根本原因只有一个：**HTTP 是“无状态短平快”（哪台机器处理都一样），而 WebSocket 是“强有状态长连接”（连接死死绑在某一台机器的内存里）！**
> 只要后端照着单机 Demo 写完直接扔进公司的 **多节点集群 + Nginx 网关 + 弱网 NAT + 多线程推送** 环境，就会立刻触发一系列工程暗坑。

用生活场景对比三种通信模型：
- **普通 HTTP**：像**寄挂号信**——你问一句、对方回一句，每回完一次就结束；
- **SSE（04 课）**：像**收音机广播**——电台单向一直播，你只管听（极简，AI 打字机首选）；
- **WebSocket（本课）**：像**打通一通不挂断的双向语音电话**——两边随时同时开口说话；代价是**你必须操心：信号断了怎么立刻发现（心跳）、断线那 3 秒漏听的话怎么补回来（推拉结合）、公司有 10 个接线员时怎么把电话转到正跟你通话的那个人手里（集群广播路由）！**

---

<a id="http4b-2"></a>
## 二、WebSocket 协议底层深度剖析（RFC 6455）

<a id="http4b-2-1"></a>
### 2.1 借 HTTP 敲门升级：`101 Switching Protocols` 握手时序图

为了能 100% 穿透公司防火墙和 80/443 端口，WebSocket 巧妙地选择 **先用一条标准 HTTP/1.1 请求敲门**，双方谈妥后立刻在同一条 TCP 连接上“换衣服”升级成二进制协议：

```mermaid
sequenceDiagram
    autonumber
    participant C as 客户端 (浏览器 / JDK WebSocket)
    participant N as Nginx 边缘网关
    participant S as Java 后端 (Tomcat / Netty)

    C->>N: ① 普通 HTTP/1.1 GET /ws/chat<br/>Upgrade: websocket<br/>Connection: Upgrade<br/>Sec-WebSocket-Key: N75sAigq...（随机 16B Base64）<br/>Sec-WebSocket-Version: 13
    Note over N: ⚠️ Nginx 必须显式透传 Upgrade 和 Connection 头！<br/>否则会把它当普通 HTTP 转发导致握手 400 失败！
    N->>S: 透传 Upgrade 升级请求（HTTP/1.1）

    Note right of S: 服务端把 Key + 规范写死的 GUID<br/>"258EAFA5-E914-47DA-95CA-C5AB0DC85B11"<br/>拼起来算 SHA-1 再 Base64 = Sec-WebSocket-Accept
    S-->>N: ② HTTP/1.1 101 Switching Protocols<br/>Upgrade: websocket<br/>Connection: Upgrade<br/>Sec-WebSocket-Accept: dNejVq3X...
    N-->>C: 透传 101 升级成功

    Note over C,S: === 协议切换完成！从此不再有 HTTP Header，进入全双工二进制帧通道 ===
    C->>S: ③ 文本帧（Opcode=0x1, 客户端必须 4B XOR 掩码）"hello-websocket"
    S-->>C: ④ 文本帧（Opcode=0x1, 服务端不掩码, 帧头仅 2 字节!）"ACK:hello-websocket"
    C->>S: ⑤ 心跳 Ping 帧（Opcode=0x9）"hb-01"
    S-->>C: ⑥ 心跳 Pong 帧（Opcode=0xA）"hb-01"
    C->>S: ⑦ 关闭帧（Opcode=0x8, code=1000 Normal Closure）
    S-->>C: ⑧ 回发关闭确认帧（Opcode=0x8, code=1000）→ 优雅挥手
```

> **为什么握手要算那个看似多余的 `Sec-WebSocket-Accept`？**
> 目的不是加密（加密靠 `wss://` 的 TLS！），而是 **防误解校验**：证明对端服务器真的懂 RFC 6455 WebSocket 协议，而不是某个糊涂的普通 HTTP 缓存代理随便回了个缓存响应。

---

<a id="http4b-2-2"></a>
### 2.2 切协议后的极简二进制帧结构：Opcode 与客户端 XOR 掩码

握手升级成功后，每次收发一条短消息（`< 126` 字节），服务端发出的数据帧头**最小只要 2 个字节**（对比 HTTP/1.1 动辄 400~800 字节的 Header，高并发高频聊天/行情推送带宽骤降 95%！）：

```text
 0                   1                   2                   3
 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1 2 3 4 5 6 7 8 9 0 1
+-+-+-+-+-------+-+-------------+-------------------------------+
|F|R|R|R| opcode|M| Payload len |   Masking-key (仅客户端发带4B) |
|I|S|S|S| (4bit)|A|   (7 bit)   |   服务端发给客户端不带掩码!    |
|N|V|V|V|       |S|             |                               |
| |1|2|3|       |K|             |                               |
+-+-+-+-+-------+-+-------------+-------------------------------+
|                   Payload Data（实际业务字节）                 |
+---------------------------------------------------------------+
```

- **`FIN`（1 bit）**：`1` 表示这是完整消息的最后一帧（大消息可拆分多帧流式传）；
- **`Opcode`（4 bit）**：决定这帧数据的身份：

| Opcode | 含义 | 说明 |
|---|---|---|
| **`0x1`** | 文本帧（UTF-8） | 最常用，传 JSON 字符串 |
| **`0x2`** | 二进制帧 | 传 Protobuf、音频流、图片字节（比 JSON 更省流） |
| **`0x8`** | Close 关闭帧 | 携带 2 字节关闭状态码（如 `1000`）与关闭原因 |
| **`0x9`** | Ping 控制帧 | 协议原生心跳探测帧 |
| **`0xA`** | Pong 控制帧 | 收到 Ping 后必须原样回带载荷的保活响应帧 |

- **`MASK` 掩码铁律**：RFC 6455 强制规定 **客户端 → 服务端必须带 4 字节随机 Masking-Key 做逐字节 XOR 异或**（防老旧透明代理把伪造的载荷误当新 HTTP 请求导致缓存投毒），**服务端 → 客户端禁止掩码**（省服务端 CPU 开销！）。

---

<a id="http4b-2-3"></a>
### 2.3 排障必背：WebSocket 关闭状态码（`1000 / 1006 / 1008 / 1009`）速查表

就像排障 HTTP 先看 `401/502/504`，排查 WebSocket 断连第一时间看 `event.code`：

| Close Code | 英文名 | 一句白话与职场高频根因 |
|---|---|---|
| **`1000`** | Normal Closure | **正常优雅关闭**（用户点退出或任务完成主动关闭） |
| **`1001`** | Going Away | **客户端离开**（用户关掉浏览器标签页、刷新页面或服务端优雅停机） |
| **`1006`** | Abnormal Closure | **⭐ 线上最高频报警码！** 浏览器没收到 Close 帧连接就硬断了——常见元凶：**Nginx `proxy_read_timeout 60s` 掐断、无心跳、弱网闪断、后端崩溃/重启** |
| **`1008`** | Policy Violation | **策略/鉴权违规**（JWT 令牌过期、非法 Origin、异地顶号踢下线） |
| **`1009`** | Message Too Big | **单条消息超容器缓冲区上限**（Tomcat 默认仅 **8KB**！一发大 JSON 直接断线） |
| **`1011`** | Internal Error | 服务端代码抛未捕获异常导致强制断开 |

---

<a id="http4b-3"></a>
## 三、生产级排障核心：为什么消息“有时收到、有时收不到”？（6 大真实元凶全解剖）

<a id="http4b-3-1"></a>
### 3.1 架构对比图：单机 Demo 丢消息灾难 vs 生产高可靠零丢消息全景

```mermaid
flowchart TB
    subgraph BAD["❌ 职场常见反面架构（必出现“有时收到、有时收不到”）"]
        direction LR
        B_FE["前端开 2 个标签页\n(无心跳/无补拉)"] --> B_NGX["Nginx 默认 60s 超时\n轮询分发"]
        B_NGX -->|"WS 连在 A"| B_NA["Node-A\n单机 Map&lt;userId, Session&gt;"]
        B_NGX -.->|"业务请求落到 B!\n查 B 内存 Map 为空 -> 丢消息!"| B_NB["Node-B\n本地 Map 查无此人!"]
    end

    subgraph GOOD["✅ 生产级高可靠零丢消息架构（大厂 IM / 通知标准解法）"]
        direction LR
        G_FE["前端客户端\n① 每 25s 应用层 ping/pong 心跳\n② 指数退避自动重连\n③ onopen 携 lastMsgId 调 HTTP 补拉\n④ 本地按 seq 幂等去重"] -->|"wss:// + Upgrade + timeout 300s"| G_NGX["Nginx 边缘网关"]
        G_NGX --> G_NA["Node-A\nMap&lt;userId, Set&lt;ConcurrentSession&gt;&gt;"]
        G_NGX --> G_NB["Node-B\nMap&lt;userId, Set&lt;ConcurrentSession&gt;&gt;"]
        G_NB -->|"① 先落库/Redis Stream 拿递增 seq"| G_DB["PG / Redis Stream\n(支撑断线 HTTP 补拉!)"]
        G_NB -->|"② 广播 {userId, seq, payload}"| G_PUB["Redis Pub/Sub 或 MQ 广播总线"]
        G_PUB -->|"全节点订阅，只推本机真实在线 Set"| G_NA
        G_PUB --> G_NB
    end

    style B_NB fill:#ffe3e3,stroke:#e03131,stroke-width:2px
    style G_PUB fill:#fff3cd,stroke:#f59f00,stroke-width:2px
    style G_DB fill:#d3f9d8,stroke:#2b8a3e,stroke-width:2px
```

---

<a id="http4b-3-2"></a>
### 3.2 按职场命中率拆透 6 大经典天坑（现象 + 根因 + 标准解法）

| 排名 | 真实元凶 | 为什么表现成“时有时无”？ | 生产标准解法 |
|---|---|---|---|
| **🏆 #1**<br>(~50%) | **多实例集群，把 Session 存在单机内存 `Map` 里** | 线上 2 台机器 `Node-A / Node-B`。你的 WS 连在 A 的内存里；触发推送的业务请求经 Nginx 轮询落到了 B，B 查自己内存 `Map` 找不到你直接跳过！打到 A 那 50% 收到、打到 B 那 50% 蒸发！ | **引入 Redis Pub/Sub（或 MQ）广播路由**：任何节点要推送，先发布到广播频道，所有节点各自查本地在线表，只有真正握着该连接的节点下发（超大规模用独立长连网关 + Redis 路由表点对点 RPC 推送） |
| **🥈 #2**<br>(~25%) | **Nginx 默认 60s 超时掐断 + NAT 半开连接（假在线）** | Nginx 默认 `proxy_read_timeout 60s` 没流量就静默断开；或路由器 NAT 过期/电脑休眠后服务端没收到 TCP FIN（半开连接），服务端继续往死连接里写消息、前端也没收到 `onclose`，双双静默失联！ | ① Nginx 配 `Upgrade`、`Connection "upgrade"` 与 `proxy_read_timeout 300s`；② **双端应用层心跳**：前端每 `25s` 发 `ping`，连续 2 次收不到 `pong` **主动判死并指数退避重连**（不要傻等浏览器 `onclose`！） |
| **🥉 #3**<br>(物理客观) | **弱网闪断空窗期 + 后端“发完即忘（Fire-and-Forget）”** | **这是唯一客观无法单靠 WS 避免的环节**：进电梯、切 5G/Wi-Fi、后端发版滚动重启必然有 1~3 秒断连窗口。若后端不落库、不编序号，这几秒推的消息永远蒸发！ | **大厂“推拉结合 + ACK”三板斧**：① 重要消息先落库/Redis Stream 分配递增 **`seq`**；② 客户端每次重连 `onopen` 立刻用 HTTP 拉取 `afterSeq = lastMsgId` 的漏网消息；③ 关键消息要求前端回 `ACK`，前端按 `seq` 幂等去重！ |
| **#4** | **Java 多线程并发调同一个 `Session.sendText()` 抛异常被吞** | Tomcat 原生 `session.getBasicRemote().sendText()` **不是线程安全的**！两线程同一毫秒给同一用户发消息，容器直接抛 **`IllegalStateException: TEXT_FULL_WRITING`**；代码里 `try-catch` 一吞，第二条消息凭空消失！ | 用 Spring 官方 **`ConcurrentWebSocketSessionDecorator`** 包装每个 Session（内置锁串行化 + 发送超时与缓冲上限保护），或单 Session 串行发送队列 |
| **#5** | **多标签页/多端登录：`Map<userId, Session>` 覆盖与误删** | 用户顺手开 2 个浏览器标签页（或 PC + 手机），后端按 `userId` 只存 1 个 Session：标签页 B 覆盖了 A；用户随手关掉标签页 A，触发 `onClose` 里粗暴执行 **`map.remove(userId)`** —— 直接把活着的标签页 B 也从在线表抹了！ | 用 **`ConcurrentHashMap<String, CopyOnWriteArraySet<Session>>`** 支持同用户多端在线；`onClose` 时按当前 `session` 引用精准移除，绝不粗暴 `remove(userId)`！ |
| **#6** | **单条消息超过容器默认缓冲区上限（Tomcat 8KB）** | 推一条稍大的 JSON（> 8KB），容器直接回 **`1009 Message Too Big`** 强行断开连接；若前端没做自动重连，后面所有小消息也就全收不到了！ | 调大 `ServletServerContainerFactoryBean` 的 `maxTextMessageBufferSize`（如 `64KB~256KB`），且**严禁往 WS 里硬塞大报文**（WS 只推轻量通知 ID，详情让前端调 HTTP 拉取！） |

---

<a id="http4b-3-3"></a>
### 3.3 职场 3 步 1 分钟破案 Checklist（前端用 Chrome DevTools 直接定责）

下次工作中再遇到 WS 不稳定，直接打开 **Chrome DevTools → `Network` → 筛选 `WS` → 点开连接看 `Messages`**：

1. **查断连时间与 Close Code**：
   - 是否隔固定 `60s` 出现红色断连 / `1006`？ → **秒定元凶 #2（Nginx `proxy_read_timeout` 或缺少心跳）**；
   - 是否在发某条长 JSON 后出现 `1009`？ → **秒定元凶 #6（超出 8KB 缓冲区）**；
2. **做“双标签页关闭”自测**：
   - 开标签页 A 和 B → 关掉 A → 看 B 还能不能收到推送；如果立刻收不到 → **100% 命中元凶 #5（`onClose` 误删 `userId`）**；
3. **单标签页在线且绿灯不断连，依然随机一半收不到**：
   - 直接发消息问后端同事两句话：① **“线上是不是多实例集群，推消息走没走 Redis Pub/Sub 广播？”（元凶 #1）**；② **“搜一下后台日志里有没有 `TEXT_FULL_WRITING` 报错？”（元凶 #4）**。

---

<a id="http4b-4"></a>
## 四、生产级最小代码示例（Spring WebSocket + Nginx 代理 + 前端保活重连补拉）

### 骨架 1：Spring Boot 生产级多端 Session 管理 + 并发安全发送 + Redis Pub/Sub

```java
// 1. 解决元凶 #4（并发写冲突）& 元凶 #5（多标签页互相踢/误删）
private final Map<String, Set<WebSocketSession>> sessionsByUser = new ConcurrentHashMap<>();

@Override
public void afterConnectionEstablished(WebSocketSession rawSession) {
    String userId = extractUserId(rawSession); // 从握手鉴权拦截器放入的 attributes 获取
    // ★ 必须用 ConcurrentWebSocketSessionDecorator 包装：发送超时 5s、单连接缓冲上限 64KB，防并发 TEXT_FULL_WRITING 报错！
    WebSocketSession safeSession = new ConcurrentWebSocketSessionDecorator(rawSession, 5_000, 64 * 1024);
    sessionsByUser.computeIfAbsent(userId, k -> new CopyOnWriteArraySet<>()).add(safeSession);
}

@Override
public void afterConnectionClosed(WebSocketSession rawSession, CloseStatus status) {
    String userId = extractUserId(rawSession);
    Set<WebSocketSession> userSessions = sessionsByUser.get(userId);
    if (userSessions != null) {
        // ★ 只按 sessionId 精准移除断开的那一条，绝不粗暴 sessionsByUser.remove(userId) 误杀其他活着的标签页！
        userSessions.removeIf(s -> s.getId().equals(rawSession.getId()));
    }
}

// 2. 解决元凶 #1（多节点集群推送）：发消息不直接查本地 Map，统一发往 Redis Pub/Sub 频道广播！
public void pushToUserClusterWide(String userId, WsMessage msg) {
    stringRedisTemplate.convertAndSend("ws:cluster:push", objectMapper.writeValueAsString(msg));
}
// 所有集群节点订阅 "ws:cluster:push" -> 收到后只推本机 sessionsByUser.get(userId) 里真实在线的连接！
```

### 骨架 2：Nginx 生产级 WebSocket 反向代理必配 5 行

```nginx
# 需先在 http{} 块顶部声明连接升级映射（普通 HTTP 保持 keep-alive，WS 升级为 upgrade）
map $http_upgrade $connection_upgrade {
    default upgrade;
    ''      close;
}

location ^~ /ws/ {
    proxy_pass http://research_backend;
    proxy_http_version 1.1;                          # ① 必须 1.1（1.0 不支持 Upgrade！）
    proxy_set_header Upgrade $http_upgrade;          # ② 透传 Upgrade: websocket
    proxy_set_header Connection $connection_upgrade; # ③ 透传 Connection: upgrade
    proxy_read_timeout 300s;                         # ④ 调大静默超时（务必大于双端心跳周期！）
    proxy_send_timeout 300s;
}
```

### 骨架 3：前端“应用层心跳 + 指数退避重连 + `onopen` 增量补拉”核心骨架

```javascript
let ws, lastMsgId = 0, retryDelay = 1000, hbTimer, pongTimeout;

function connect() {
  ws = new WebSocket('wss://api.example.com/ws/chat');
  ws.onopen = async () => {
    retryDelay = 1000;                                      // 连上即重置退避间隔
    const missed = await fetch(`/api/messages?afterSeq=${lastMsgId}`).then(r => r.json());
    missed.forEach(handleMessageWithDedupe);                // ★ 元凶 #3 终结者：断线空窗期 HTTP 补拉！
    startHeartbeat();
  };
  ws.onmessage = (e) => {
    const data = JSON.parse(e.data);
    if (data.type === 'pong') { clearTimeout(pongTimeout); return; } // 收到保活回包，取消判死闹钟
    handleMessageWithDedupe(data);                          // 内部按 data.seq 去重并更新 lastMsgId
  };
  ws.onclose = () => scheduleReconnect();                   // 指数退避：1s -> 2s -> 4s -> 最大 30s + 随机抖动
}

function startHeartbeat() {
  clearInterval(hbTimer);
  hbTimer = setInterval(() => {
    ws.send(JSON.stringify({ type: 'ping' }));
    pongTimeout = setTimeout(() => ws.close(), 5000);       // ★ 5 秒内没收到 pong -> 主动判死重连破假在线！
  }, 25000);
}
```
> 本课零依赖真协议实验完整源码：[WebSocketDeepDiveLab.java](../../example-java/WebSocketDeepDiveLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/WebSocketDeepDiveLab.java)

---

<a id="http4b-5"></a>
## 五、本机真机实测与完整四件套演练（`WebSocketDeepDiveLab` 3 组硬核实测）

### ① 可直接复制执行的分步命令（Windows PowerShell 5.1）

```powershell
# 1. 进入裸跑实验场并编译
cd d:\project\lcc-github\ai-agent-explorer\example-java
javac -encoding utf-8 WebSocketDeepDiveLab.java

# 2. 一键跑完 3 组实验（也可单独传 rfc / cluster / reliable）
# 提示：普通 Windows PowerShell 直接运行即可；若终端已切 chcp 65001 出现中文乱码，改用 java "-Dstdout.encoding=UTF-8" WebSocketDeepDiveLab all
java WebSocketDeepDiveLab all
```

### ② 本机真机实测输出与「📖 逐字段白话解读」

```text
=== [实验 1] 真实 RFC 6455 握手（HTTP 101 升级）+ 二进制数据帧解析 + Ping/Pong ===
  [RFC6455服务端] 收到 HTTP 升级请求: GET /ws/chat HTTP/1.1
  [RFC6455服务端] 收到 Sec-WebSocket-Key=N75sAigqJlserhxiCB0n6A== -> 算出 Accept=dNejVq3XVwuitooI5kLDAdDAYUw=
  [RFC6455服务端] 已返回 HTTP/1.1 101 Switching Protocols，切换至二进制帧循环
  [JDK标准客户端] 握手成功！TCP 已升级为 WebSocket 全双工二进制通道
  [RFC6455服务端] 解码二进制帧: FIN=true | Opcode=0x1(TEXT) | MASKED=true | Len=15B | 原文="hello-websocket"
  [JDK标准客户端] 收到服务端主动推送的文本帧: "ACK:hello-websocket"
  [RFC6455服务端] 收到心跳 Ping (Opcode=0x9, Len=5B, "hb-01") -> 立即回复 Pong (0xA)
  [JDK标准客户端] 收到服务端 Pong 保活回包 (Opcode=0xA): "hb-01"
  [RFC6455服务端] 收到关闭帧 (Opcode=0x8, code=1000, reason="bye") -> 回发 Close 帧收尾
  [JDK标准客户端] 收到服务端 Close 确认帧: code=1000 reason="bye"

=== [实验 2] 职场高频故障复现：单机 Map 集群丢消息 & 多标签页误删 vs Pub/Sub 修复 ===
  ❌ [错误单机版] 发出 5 条消息 -> tab-2 实收 2 条（丢了 3 条！） | tab-2 收到=[订单通知#1, 订单通知#3]
  ✅ [生产集群版] 发出 5 条消息 -> 跨节点活着的 tab-2 实收 5 条（0 丢失！）| tab-2 收到=[订单通知#1, 订单通知#2, 订单通知#3, 订单通知#4, 关闭tab1后的关键消息#5]

=== [实验 3] 弱网闪断空窗期 0 丢消息闭环：递增 seq + WS 推送 + HTTP 补拉 + 去重 ===
  [在线实时推] WS 送达 seq=1 ("任务创建成功") -> 客户端回 ACK
  [在线实时推] WS 送达 seq=2 ("大纲规划完成") -> 客户端回 ACK
  [断线空窗期] 客户端离线，WS 推 seq=3..5 未达，但已安全落库等待补拉！
  [重连HTTP补拉] onopen 触发 GET /messages?afterSeq=2 -> 补回 3 条空窗消息
  [幂等去重检验] 服务端重试再推 seq=5 -> 客户端去重拦截（是否重复展示=false）
  [在线实时推] WS 送达 seq=6 ("任务全部完结") -> 客户端回 ACK
  ✅ 最终客户端完整消息序（0 丢失、0 重复、严格保序）：[1, 2, 3, 4, 5, 6]
```

**📖 这份实测输出怎么读（逐字段白话翻译）**：

| 输出片段 | 白话含义 | 关键验证点 |
|---|---|---|
| `JDK标准客户端` 握手成功 | 我们不是假模拟——这是 JDK 21 官方内置标准 `WebSocket` 客户端严格验完 `101` 和 `Sec-WebSocket-Accept` 才放行的真协议握手！ | 任意算错 1 个字符客户端都会当场抛 `WebSocketHandshakeException` |
| `FIN=true \| Opcode=0x1 \| MASKED=true \| Len=15B` | 客户端发来的真实 2 字节帧头 + 4 字节掩码解出 15 字节文本 | 直观印证 WebSocket 切协议后不再带几百字节的 HTTP Header |
| `tab-2 实收 2 条（丢了 3 条）` vs `实收 5 条（0 丢失）` | 复现了你工作中“一半收不到（偶数落在 Node-B 丢了 #2/#4）+ 关掉一个标签页把活着的另一个也误删了（丢了 #5）”的完整现场 | 对比一眼看出集群广播 + `Set<Session>` 精准移除的必要性 |
| `最终客户端完整消息序：[1, 2, 3, 4, 5, 6]` | 哪怕中途离线错过了 `3, 4, 5` 且服务端重复推了 `5`，靠 `afterSeq` 补拉 + `seq` 去重实现真正的不丢不重！ | 这就是生产级不丢消息架构的最小完备闭环 |

### ③ 异常与边界分支提示
- 若只关注其中某一个主题，可直接运行 `java WebSocketDeepDiveLab rfc`、`java WebSocketDeepDiveLab cluster` 或 `java WebSocketDeepDiveLab reliable` 单跑；
- 真实线上重连必须做 **指数退避 + 随机抖动（Jitter）**（如 `1s, 2s, 4s... + random(0~1000ms)`），避免后端刚重启瞬间 10 万个客户端在同一毫秒疯狂重连把服务器直接踩死（惊群效应 / 重连风暴）！

### ④ ⚠️ 演练后环境恢复与清理提醒
- 本实验使用系统临时空闲端口并在 `try-with-resources` 中自动关闭 `ServerSocket`，3 秒跑完自动优雅退出，零端口与数据残留。

---

<a id="http4b-6"></a>
## 六、WebSocket ⚠️ 生产避坑红线（正反实例对照）

### ⚠️ 红线 1：客户端断线重连写死固定 `setTimeout(connect, 1000)` 无退避无抖动 → 后端刚重启瞬间引发“重连风暴”雪崩！

- **❌ 错误写法**：
  ```javascript
  // 线上 5 万在线用户，后端发版重启 10 秒：5 万人每秒整齐划一同时冲锋 5 万次 TCP+TLS+JWT 握手 -> 后端刚启动就被瞬间打挂循环重启！
  ws.onclose = () => setTimeout(connect, 1000);
  ```
- **✅ 正确写法**：
  ```javascript
  // 指数退避（封顶 30s）+ 0~2s 随机抖动，把 5 万次重连平滑打散到几十秒内
  const delay = Math.min(30000, retryDelay) + Math.random() * 2000;
  retryDelay = Math.min(30000, retryDelay * 2);
  setTimeout(connect, delay);
  ```

### ⚠️ 红线 2：把 JWT Token 拼在 `ws://.../ws?token=eyJ...` URL 里却不做脱敏与短效限制 → 访问日志全量泄露用户凭证！

- **❌ 错误做法**：因为浏览器原生 `new WebSocket(url)` 不能自定义 `Authorization` 请求头，很多项目直接把 7 天有效的长效 JWT 拼在 Query 参数里，结果 Nginx `access.log`、CDN 日志、代理监控全明文永久留存用户 Token！
- **✅ 生产标准做法**：
  - 方案 A（推荐）：先调普通 HTTPS 接口 `POST /api/ws-ticket`（带正常 `Authorization` Header）换一张 **30 秒有效、用完即毁的一次性短期票据 `ticket`**，再用 `wss://.../ws?ticket=xxx` 建连；
  - 方案 B：建连成功后在第一帧发送认证消息 `{type: "auth", token: "..."}`，服务端 5 秒内未认证通过立刻关闭连接（`1008`）。

### ⚠️ 红线 3：多线程直接调 `session.getBasicRemote().sendText()` → 并发撞 `TEXT_FULL_WRITING` 吞异常静默丢消息！

- **❌ 错误写法**：
  ```java
  // 多个业务线程共享同一 rawSession 并发调用 sendText -> 抛出 IllegalStateException 被 catch 吞掉 -> 丢消息！
  rawSession.getBasicRemote().sendText(json);
  ```
- **✅ 正确写法**：
  ```java
  // Spring 环境下统一使用 ConcurrentWebSocketSessionDecorator 包装（带超时与缓冲区上限熔断保护）
  safeSession.sendMessage(new TextMessage(json));
  ```

### ⚠️ 红线 4：把 WebSocket 当“大文件/大报表传输管道”或单向通知过度设计

- **❌ 错误做法**：把 500KB 的列表全量 JSON 直接塞进 WS 推（触发 `1009` 断连 + 阻塞发送队列），或者仅仅为了推个 AI 回答/导入进度条就硬上整套复杂 WebSocket；
- **✅ 正确做法**：① 仅需服务端单向推送，优先选 04 课 **SSE + `Last-Event-ID`**（省心一半！）；② 必须用 WebSocket 时，**大内容只推轻量变更事件 `{type:"REPORT_READY", id:123}`**，由前端按需调普通 HTTP 分页拉详情！

---

<a id="http4b-7"></a>
## 七、面试必答验收清单（含高并发 IM / 推送系统设计压轴题）

1. **WebSocket 是怎么建立连接的？握手完成后和 HTTP 还有关系吗？**
   - 客户端发普通 HTTP/1.1 请求带 `Upgrade: websocket`、`Connection: Upgrade`、`Sec-WebSocket-Key`，服务端校验并返回 **`HTTP/1.1 101 Switching Protocols`** 与 `Sec-WebSocket-Accept`；握手完成后就彻底脱离 HTTP 文本协议，在同一条 TCP 上进入最小 2 字节帧头的全双工二进制帧通道。
2. **线上 WebSocket 经常出现“消息有时收到、有时收不到”，怎么排查与根治？**
   - 按 6 层系统定位：① **多实例集群单机 Map 找不到连接** → 改用 Redis Pub/Sub / MQ 广播或独立长连网关 + 路由表；② **Nginx 默认 60s 超时 & TCP 半开假在线** → 配齐 `Upgrade/Connection/proxy_read_timeout` + 双端应用层心跳超时主动重连；③ **闪断空窗期** → 递增 `seq` 落库 + 重连 `onopen` 调 HTTP 补拉 + 客户端按 `seq` 去重 + 关键消息 `ACK`；④ **Java 并发写 Session 冲突** → `ConcurrentWebSocketSessionDecorator` 串行化；⑤ **多标签页覆盖误删** → `Map<userId, Set<Session>>` 按 `sessionId` 精准清理；⑥ **超 8KB 报 `1009`** → 调大缓冲 + 只推轻量通知。
3. **既然 TCP 协议自己有 `TCP Keepalive`，为什么 WebSocket 还要在应用层自己写 `ping/pong` 心跳？**
   - ① Linux 默认 `tcp_keepalive_time` 长达 **2 小时（7200 秒）**，根本来不及发现死连接；② TCP Keepalive 只检测“内核 TCP 活着没”，检测不到 **Java 应用进程假死 / 线程池卡死 / Nginx 上游死锁**；③ 中间 Nginx / 运营商 NAT 网关只认应用层有数据流动，不认裸 TCP 探测包。因此**应用层 20~30s 心跳不可替代**！
4. **让你设计一个 10 万并发在线、绝不丢消息的实时通知/聊天系统，核心架构怎么画？**
   - **架构 5 要素**：① 接入层用 **Netty（A7 主从 Reactor `epoll`）** 独立承接海量长连接（与无状态业务微服务解耦，避免业务发版踢断全部在线用户！）；② Redis 维护路由表 `userId → 所在 Netty 网关节点 IP`；③ 业务服务发消息先落库/MQ 生成单调递增 `seq`，再查路由表通过 RPC/MQ 精准推给对应网关节点下发；④ 网关配双端心跳 + 写缓冲高水位背压保护；⑤ 客户端采用 **推拉结合（在线 WS 推 + 断线 HTTP 补拉 + `seq` 去重 + 指数退避带抖动重连）**。
5. **浏览器原生 `WebSocket` API 无法自定义 `Authorization` 请求头，生产怎么优雅做身份鉴权？**
   - 首选 **一次性短期 Ticket 换票模式**：前端先用正常带 `Authorization: Bearer <jwt>` 的 HTTPS 接口申请 30 秒单次有效 `ticket`，再以 `wss://.../ws?ticket=xxx` 建连（服务端校验后立刻删除 ticket 防重放，也不怕日志泄露长效 JWT）。

---

<a id="http4b-8"></a>
## 八、涉及文件索引

- **站外配套实验与关联配置（本地 · 网页版双入口）**：
  - [WebSocketDeepDiveLab.java](../../example-java/WebSocketDeepDiveLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/WebSocketDeepDiveLab.java)（RFC 6455 真协议握手/帧解析 + 集群/多标签页故障复现修复 + 断线补拉零丢消息闭环）
  - [TaskProgressStreamService.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/TaskProgressStreamService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/TaskProgressStreamService.java)（参考其 `ConcurrentHashMap + CopyOnWriteArrayList` 多端安全管理设计）
  - [nginx.conf](../../backend/docker/nginx/nginx.conf) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/docker/nginx/nginx.conf)（本项目边缘网关配置参考）
- **站内关联讲义与速查**：
  - [00 · HTTP 与网络实战总纲](./00·课程总纲.md) ｜ [04 · 长连接、HTTP/2/3 与 SSE](./04·长连接与SSE.md) ｜ [05 · HTTPS 握手](./05·HTTPS握手.md) ｜ [06 · 从 URL 到响应全链路解剖](./06·从URL到响应.md)
  - [A7 · 网络底层、Netty 与 Nginx](../高级后端进阶/A7·网络底层Netty与Nginx实战.md) ｜ [16 · Nginx 命令与配置精读](../开发速查手册/16·Nginx命令与配置精读.md) ｜ [18 · 全站高频术语词典](../开发速查手册/18·后端高频术语与英文简写速查词典.md)

---

<a id="http4b-9"></a>
## 九、常见疑问与问答记录（Q&A）

<a id="http4b-qa-1"></a>
### Q1：“指数退避（指数避让）”是什么意思？为什么光做指数退避还不够，还要加“随机抖动（Jitter）”？

- **提问背景**：看到重连策略里写“指数退避 + 随机抖动”，不确定它具体怎么算、和普通定时器重连有什么区别。
- **一句大白话定位**：**指数退避（Exponential Backoff，又称指数避让）** 就是“**重试失败时，每次等待时间按 2 的倍数越拉越长（`1s → 2s → 4s → 8s → 16s → 封顶 30s`），绝不死缠烂打每秒狂试；一旦重连成功，立刻重置回 `1s`**”。
- **生活类比**：给朋友打电话占线/没接——
  - **固定间隔重连（无退避）**：每隔 1 秒疯狂重拨 60 次，把对方手机打到卡死；
  - **指数退避**：第 1 次等 1 秒再拨 → 还没通等 2 秒 → 等 4 秒 → 等 8 秒 → 最多每 30 秒试一次，留出喘息恢复窗口。
- **为什么线上必须“指数退避 + 封顶上限 + 随机抖动（Jitter）”三件套？**
  1. **防雪崩踩踏**：若线上 5 万在线用户同时断线（如后端重启 10 秒），固定每秒重连会导致每秒 5 万次 TCP + TLS + JWT 握手狂涌，把刚启动的服务器瞬间再次踩死（重连风暴 / 惊群效应）；
  2. **为什么要加随机抖动（Jitter）？** 如果 5 万人是**同一秒**掉线的，光按精准 `1s、2s、4s、8s` 退避，在第 1s、3s、7s、15s 时 5 万人依然会像队列齐步走一样**同一毫秒同时撞向服务器**！叠加上 `0~2s` 的随机抖动后，就能把瞬时波峰平滑打散成均匀细流；
  3. **为什么要设封顶上限（Cap，如 `30s`）？** 防止用户进地铁没信号 5 分钟后，退避间隔涨到几十分钟，出地铁有网了还要干等半小时以为页面死机。
- **最小代码示例（前后端通用）**：
  ```javascript
  let attempt = 0;
  function getNextReconnectDelayMs() {
    const expDelay = Math.min(30_000, 1000 * Math.pow(2, attempt++)); // 1s -> 2s -> 4s -> ... -> 封顶 30s
    const jitter = Math.floor(Math.random() * 2000);                  // 叠加 0~2s 随机抖动打散并发波峰
    return expDelay + jitter;
  }
  // ⚠️ 别忘了：一旦 ws.onopen 重连成功，必须立刻执行 attempt = 0 重置计数！
  ```
- **全站延伸场景（一招通吃分布式系统）**：除 WebSocket 断线重连外，本项目 [A4 · Outbox 本地消息表重试](../高级后端进阶/A4·分布式事务与最终一致性实战.md)、前端 `axios` / 后端调大模型 LLM 接口超时重试、乃至底层以太网冲突检测（CSMA/CD）全都在用这套经典算法。
