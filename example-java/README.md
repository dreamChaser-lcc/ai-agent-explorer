# example-java —— Java 裸跑实验场

**无 Spring、无 Maven**：`javac` 编译 + `java` 直接跑，专门用来“亲眼看见”语法/数据结构的真实行为。

## 文件清单

| 文件 | 内容 | 运行入口 |
|---|---|---|
| `exampleJavaGrammar.java` | J1–J9 六类小实验（多类共文件） | `java ExampleJavaGrammar` / `java EnumLab` / `java AnnotationLab` / `java ThreadPoolLab` / `java BasicsLab` / `java JvmLab` |
| `RedBlackLab.java` | 红黑树（06 课配套） | `java RedBlackLab` |
| `BTreeLab.java` | B 树 2-3 教学版（08 课） | 被 `TreeLab` 调用 |
| `BPlusTreeLab.java` | B+ 树 2-3 教学版（08 课） | 被 `TreeLab` 调用 |
| `NaiveBstLab.java` | 朴素 BST（退化对照组） | 被 `TreeLab` 调用 |
| `TreeLab.java` | **三树 + 查询性能基准** | `java TreeLab` |
| `JvmTroubleshootLab.java` | **A2 · JVM 调优与 Arthas 故障靶场**（类加载器 / CPU100 / 死锁 / 泄漏 / OOM / 慢方法 / G1 vs ZGC） | `java JvmTroubleshootLab <mode>` |
| `JucDeepDiveLab.java` | **A3 · JUC 并发底层实验台**（JMM 可见性与重排 / CAS ABA / 手写 AQS 锁 / CHM 陷阱 / ThreadLocal 串数据 / CompletableFuture） | `java JucDeepDiveLab all` |
| `HighConcurrencyRpcLab.java` | **A5 · 高并发与 RPC 底层实验台**（秒杀超卖 vs Lua 原子预扣 / 64-bit 雪花算法与时钟回拨 / 分库分表基因法 / 手写 Mini-RPC 二进制帧协议） | `java HighConcurrencyRpcLab all` |
| `NetworkNettyLab.java` | **A7 · 网络底层与 IO 多路复用实验台**（TCP 粘包 vs 定长帧拆包 / 单线程 NIO Selector `WEPoll`/`epoll` 扛 20 长连接 / 32MB 零拷贝对比） | `java NetworkNettyLab all` |
| `HttpLoadBenchLab.java` | **A8 · 零依赖 Java 21 高并发 HTTP 压测器**（Keep-Alive 连接池 + 真实 QPS + P50/P90/P95/P99 分位统计 + DB SQL/缓存内省） | `java HttpLoadBenchLab <URL> <total> <concurrency>` |
| `HttpRequestLifecycleLab.java` | **HTTP 06 · 零依赖「Mini-Tomcat + Mini-MVC + Mini-AOP」全链路透明透视器**（NIO Selector → Worker 线程池 → HTTP 解析 → Filter 洋葱与 MDC → 反射路由/AOP → 全局异常 400/401/200 三对照） | `java HttpRequestLifecycleLab demo` / `server` |
| `SkipListGraphLab.java` | **数据结构 09 · 跳表与图实验台**（`p=0.25` 可视化多层跳表与查找轨迹 / `ConcurrentSkipListMap` vs 加锁 `TreeMap` 并发吞吐对决 / DAG 拓扑排序与循环依赖环检测） | `java SkipListGraphLab all` |
| `WebSocketDeepDiveLab.java` | **HTTP 04B · WebSocket 协议与高可靠不丢消息实验台**（JDK 21 真客户端 RFC 6455 `101` 握手与帧头/掩码/Ping-Pong 解码 / 集群单机 Map 50% 丢消息与多标签页误删复现修复 / 断线 `lastMsgId` 补拉与去重闭环） | `java WebSocketDeepDiveLab all` |

## 编译运行

```powershell
cd d:\project\lcc-github\ai-agent-explorer\example-java

# 一次编译全部
javac -encoding utf-8 *.java

# 跑哪个选哪个
java TreeLab                       # B 树 / B+ 树演示 + 4 结构性能对比
java RedBlackLab                   # 红黑树插 1~7 + 五规则自检
java ExampleJavaGrammar            # Stream 四幕
java JvmLab                        # JVM 体检（OOM 现场演示慎跑）
java "-Dstdout.encoding=UTF-8" JvmTroubleshootLab classloader # A2 靶场（支持 classloader/cpu100/deadlock/leak/oom/slow/gc-bench）
java JucDeepDiveLab all                                       # A3 并发实验台（支持 jmm/cas-aba/aqs/chm/threadlocal/cf/all）
java HighConcurrencyRpcLab all                                # A5 高并发与 RPC 实验台（支持 seckill/snowflake/sharding/mini-rpc/all）
java NetworkNettyLab all                                      # A7 网络底层实验台（支持 sticky/nio-selector/zero-copy/all）
java "-Dstdout.encoding=UTF-8" HttpLoadBenchLab "http://127.0.0.1:8080/api/v1/observability/bench/optimized?limit=20" 400 20 20 # A8 高并发 HTTP 压测器
java HttpRequestLifecycleLab demo                              # HTTP 06 全链路透视（200 穿透 / 401 Filter 拦截 / 400 全局异常；可传 server 18090 常驻监听）
java SkipListGraphLab all                                      # 数据结构 09 跳表与图实验台（支持 skiplist/bench/dag/all）
java WebSocketDeepDiveLab all                                  # HTTP 04B WebSocket 协议帧 + 集群广播 + 零丢消息补拉闭环（支持 rfc/cluster/reliable/all）
```

> 控制台中文乱码时：先 `chcp 65001`，或加 `-Dfile.encoding=UTF-8`。

## 与讲义的关系

| 实验 | 对应讲义 |
|---|---|
| 红黑树 / B 树 / B+ 树 / 基准 | `docs/数据结构实战/06·平衡树`、`08·B树与B+树` |
| Stream / 枚举 / 注解 / 线程池 / 语法 / JVM | `docs/Java基础实战/J1–J9` |
| JVM 调优与 Arthas 四大线上故障实战 | `docs/高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md`、`docs/开发速查手册/13·Arthas与JVM诊断命令速查.md` |
| JUC 并发底层原理深挖（JMM / AQS / 锁升级 / ThreadLocal / CF） | `docs/高级后端进阶/A3·JUC并发底层原理深挖.md` |
| 高并发系统设计与 RPC 底层（秒杀 / 多级缓存 / Snowflake / 分库分表 / Mini-RPC） | `docs/高级后端进阶/A5·高并发系统设计与RPC底层.md`、`docs/开发速查手册/04·Redis命令与排障.md` |
| 网络底层、Netty 与 Nginx 实战（TCP 粘包 / `epoll` Reactor / 零拷贝 / Docker Nginx） | `docs/高级后端进阶/A7·网络底层Netty与Nginx实战.md`、`docs/开发速查手册/16·Nginx命令与配置精读.md` |
| 可观测全栈大盘与性能压测闭环（Prometheus / Grafana / Zipkin / N+1 压测优化） | `docs/高级后端进阶/A8·可观测全栈大盘与性能压测闭环.md`、`docs/开发速查手册/17·Prometheus与PromQL可观测速查.md` |
| 从 URL 到响应全链路解剖（OS 内核 → Tomcat → Filter/MDC/Security → MVC/AOP → DB 回包） | `docs/HTTP网络实战/06·从URL到响应.md` |
| 跳表、图与全栈数据结构收网地图（跳表随机层高 / Redis ZSET / 并发跳表 / DAG 拓扑排序） | `docs/数据结构实战/09·图与收网：知识地图.md` |
| WebSocket 原理与高可靠不丢消息实战（RFC 6455 握手与帧 / 6 大丢消息元凶 / 推拉结合） | `docs/HTTP网络实战/04B·WebSocket原理与高可靠不丢消息实战.md` |

## 约定

- **每个类带 main 就能独立跑**；多类共文件时只编译一次（`javac *.java`）
- `*.class` 已被 `.gitignore` 忽略，不会入库
