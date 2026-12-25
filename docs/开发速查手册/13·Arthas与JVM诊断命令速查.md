# 13 · Arthas 与 JVM 诊断命令速查

> **定位**：Java 后端线上排障统一速查词典——系统收录 **JDK 原生诊断工具全家桶（`jps`/`jstat`/`jstack`/`jmap`/`jcmd`/`jinfo`）、JVM 内存与 GC 调优参数（G1 / JDK 21 分代 ZGC / `-Xlog:gc*`）、以及 Arthas 热诊断高频命令全参数拆解、OGNL 表达式与 `⚠️` 线上高危红线**。
> **返回总览**：[00 · 开发速查手册总索引](./00·总索引.md) ｜ **关联课程**：[A2 · JVM 深度调优与 Arthas 线上故障实战](../高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md) / [08 · Spring Boot 多环境配置与 Actuator](./08·SpringBoot多环境配置与Actuator速查.md) / [线上排查与运维工具全景](../服务架构/线上排查与运维工具全景（前端视角）.md)

---

## 目录

- [一、线上排障快速决策树（先看症状再选命令）](#jvm-1)
- [二、JDK 原生诊断工具全家桶（零外部依赖）](#jvm-2)
  - [2.1 六大工具核心命令速查表](#jvm-2-1)
  - [2.2 `jstat -gcutil` 全字段释义子表](#jvm-2-2)
  - [2.3 `jstack` 线程状态速判子表](#jvm-2-3)
- [三、JVM 内存、GC 调优与统一 GC 日志参数速查](#jvm-3)
- [四、Arthas 启动参数、生命周期与 ⚠️ 高危红线](#jvm-4)
- [五、Arthas 核心诊断命令全家桶（全参数深拆）](#jvm-5)
  - [5.1 全局监控与线程诊断（`dashboard` / `thread` / `jvm` / `memory`）](#jvm-5-1)
  - [5.2 类加载与字节码反编译（`classloader` / `sc` / `sm` / `jad`）](#jvm-5-2)
  - [5.3 方法耗时追踪与入参观测（`trace` / `watch` / `stack` / `tt` / `monitor`）](#jvm-5-3)
  - [5.4 堆快照、实例观测与火焰图（`heapdump` / `vmtool` / `profiler`）](#jvm-5-4)
- [六、`watch` / `trace` OGNL 表达式与 PowerShell 5.1 避坑](#jvm-6)
- [七、四大线上故障开箱即用最小命令剧本](#jvm-7)

---

<a id="jvm-1"></a>
## 一、线上排障快速决策树（先看症状再选命令）

```text
收到报警 / 线上异常
 ├─ CPU 飙升 100%       ──▶ Arthas: thread -n 3 -i 1000       （无 Arthas：top -Hp → printf "%x" → jstack）
 ├─ 接口卡死 / 线程池满 ──▶ Arthas: thread -b / thread --state BLOCKED （原生：jstack <pid> 拉到底查 deadlock）
 ├─ 内存持续涨 / FullGC ──▶ 原生: jstat -gcutil <pid> 1000 10  → jmap -histo → HeapDump + Eclipse MAT
 ├─ 接口偶发慢 / 无日志 ──▶ Arthas: trace 类名 方法名 '#cost>200' -n 5
 ├─ 想看线上真实入参/异常──▶ Arthas: watch 类名 方法名 '{params,returnObj,throwExp}' -x 2 -n 3
 └─ 怀疑线上跑了旧代码   ──▶ Arthas: sc -d *类名 → jad --source-only 全限定类名
```

---

<a id="jvm-2"></a>
## 二、JDK 原生诊断工具全家桶（零外部依赖）

<a id="jvm-2-1"></a>
### 2.1 六大工具核心命令速查表

| 工具 | 常用参数 | 作用与简明示例 | 实战参考（本地 · 网页版） |
|---|---|---|---|
| **`jps`** | `-l`（全类名/jar 路径）<br>`-v`（显示 JVM 参数）<br>`-m`（显示 main 参数） | 列出本机所有 Java 进程及 PID：<br>`jps -lv` | [JvmTroubleshootLab.java](../../example-java/JvmTroubleshootLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/JvmTroubleshootLab.java) |
| **`jstat`** | `-gcutil <pid> <间隔ms> <次数>`<br>`-gc <pid> <间隔ms>`<br>`-gccause <pid>` | 实时监控各内存代使用率与 GC 次数/耗时（几乎无性能影响）：<br>`jstat -gcutil 25808 1000 10` | [JvmTroubleshootLab.java](../../example-java/JvmTroubleshootLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/JvmTroubleshootLab.java) |
| **`jstack`** | `-l <pid>`（附加锁信息）<br>`<pid> > thread.txt` | 导出全量线程堆栈，自动在末尾标注死锁：<br>`jstack -l 37764` | [JvmTroubleshootLab.java](../../example-java/JvmTroubleshootLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/JvmTroubleshootLab.java) |
| **`jmap`** | `-histo <pid>`（对象统计）<br>`-histo:live`（⚠️ 先触发 Full GC）<br>`-dump:format=b,file=a.hprof` | 查看堆内对象数量/字节排行或导出 `.hprof` 堆转储：<br>`jmap -dump:format=b,file=heap.hprof 25808` | [JvmTroubleshootLab.java](../../example-java/JvmTroubleshootLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/JvmTroubleshootLab.java) |
| **`jcmd`** | `VM.flags` / `VM.uptime`<br>`GC.heap_info` / `GC.heap_dump`<br>`Thread.print` / `VM.native_memory` | **JDK 8+ 官方全能瑞士军刀**（推荐替代老命令）：<br>`jcmd 44476 GC.heap_info` | [Dockerfile](../../backend/Dockerfile) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/Dockerfile) |
| **`jinfo`** | `-flags <pid>`（所有生效参数）<br>`-flag <参数名> <pid>` | 查看运行中 JVM 实际生效的某项参数（如是否开启 G1）：<br>`jinfo -flag MaxRAMPercentage 44476` | [Dockerfile](../../backend/Dockerfile) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/Dockerfile) |

> ⚠️ **生产红线（`jmap`）**：
> - `jmap -histo:live` 与 `jmap -dump:live` 会**强制触发一次全量 Full GC**（STW 卡死服务数秒，大堆甚至几十秒），线上严禁在带流量节点上直接执行！
> - 正确姿势：先在网关/K8s 摘除该 Pod 流量后再 dump，或提前配置 `-XX:+HeapDumpOnOutOfMemoryError` 自动留现场；仅查看对象概况时去掉 `:live`。

<a id="jvm-2-2"></a>
### 2.2 `jstat -gcutil` 全字段释义子表

| 列名 | 含义 | 排障判读标准 |
|---|---|---|
| `S0` / `S1` | Survivor 0 / 1 区使用率（%） | G1 下部分版本显示 `-` 属正常 |
| `E` | Eden 区使用率（%） | 快速涨到 100% 再掉回低位是正常的 Minor GC 循环 |
| **`O`** | **Old 老年代使用率（%）** | **最核心指标**：若每次 GC 后仍一路单调上涨（如 `21%→39%→85%→99%`），高度疑似内存泄漏或大对象直进老年代 |
| **`M`** | **Metaspace 元空间使用率（%）** | 若持续飙升且伴随 `FGC` 增加，排查动态代理/反射类加载泄漏 |
| `CCS` | 压缩类空间（Compressed Class Space）使用率 | 随 Metaspace 联动观察 |
| `YGC` / `YGCT` | Young GC 次数 / 累计总耗时（秒） | 平均单次 `YGCT / YGC` 宜 < 50ms |
| **`FGC` / `FGCT`** | **Full GC 次数 / 累计总耗时（秒）** | **健康系统应接近 0**；若 `FGC` 几分钟涨一次以上必须立即介入 |
| `CGC` / `CGCT` | Concurrent GC（并发标记周期）次数 / 耗时 | G1 / ZGC 下观察并发回收频率 |
| `GCT` | 所有 GC 累计总耗时（秒） | 结合进程运行时间评估 GC 耗时占比（健康应 < 1~3%） |

<a id="jvm-2-3"></a>
### 2.3 `jstack` 线程状态速判子表

| 线程状态 | 含义 | 典型线上问题信号 |
|---|---|---|
| **`RUNNABLE`** | 正在 CPU 上执行或等待 OS 调度（含阻塞在 Socket/IO 读） | 连续多次 dump 同一线程都停在同一个业务计算行 → **死循环/高耗 CPU 算法**；停在 `SocketInputStream.socketRead0` → **下游慢响应** |
| **`BLOCKED`** | 等待进入 `synchronized` 同步代码块（抢锁失败） | 大量线程 `BLOCKED` 在同一把锁对象 → **锁竞争严重或死锁**（直接拉到底看 `Found one Java-level deadlock`） |
| **`WAITING`** | 无限期等待唤醒（`Object.wait()`、`LockSupport.park()`、`Thread.join()`） | 空闲线程池核心线程通常处于此状态（正常）；若业务线程全卡在 `park()` → 查 `ReentrantLock` / 连接池耗尽 |
| **`TIMED_WAITING`** | 限时等待（`Thread.sleep(ms)`、`wait(timeout)`、`poll(timeout)`） | 定时任务、心跳线程、带超时的锁/队列等待 |

---

<a id="jvm-3"></a>
## 三、JVM 内存、GC 调优与统一 GC 日志参数速查

| 参数类别 | 核心参数 | 作用与简明示例 | 项目实处（本地 · 网页版） |
|---|---|---|---|
| **容器堆内存（必配）** | `-XX:MaxRAMPercentage=75.0`<br>`-XX:InitialRAMPercentage=50.0` | 按容器 cgroup 内存上限自动算最大/初始堆，留 25% 给非堆内存防 K8s `OOMKilled (137)` | [Dockerfile](../../backend/Dockerfile) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/Dockerfile) |
| **物理机/实验堆内存** | `-Xms2g -Xmx2g` | 固定初始堆与最大堆相等，避免运行期动态扩缩堆引发抖动 | [JvmTroubleshootLab.java](../../example-java/JvmTroubleshootLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/JvmTroubleshootLab.java) |
| **非堆与栈封顶** | `-XX:MetaspaceSize=256m`<br>`-XX:MaxMetaspaceSize=256m`<br>`-XX:MaxDirectMemorySize=256m`<br>`-Xss512k` | 给元空间（默认无上限 `-1`）和堆外直接内存封顶，防止吃光宿主机内存；调小 `-Xss` 可降低高线程数栈内存开销 | 生产通用最佳实践 |
| **G1 GC 调优（默认）** | `-XX:+UseG1GC`<br>`-XX:MaxGCPauseMillis=200`<br>`-XX:G1HeapRegionSize=8m`<br>`-XX:InitiatingHeapOccupancyPercent=45` | 设最大期望停顿 200ms；遇到频繁 `Humongous Allocation` 时可适当调大 `G1HeapRegionSize`（1m~32m 的 2 的幂） | [Dockerfile](../../backend/Dockerfile) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/Dockerfile) |
| **JDK 21 分代 ZGC** | `-XX:+UseZGC`<br>`-XX:+ZGenerational` | 开启 JDK 21 分代 ZGC，实测 STW 停顿降至 `0.009~0.028ms`（亚毫秒级），适合大堆/低延迟服务 | [JvmTroubleshootLab.java](../../example-java/JvmTroubleshootLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/JvmTroubleshootLab.java) |
| **OOM 自动留现场** | `-XX:+HeapDumpOnOutOfMemoryError`<br>`-XX:HeapDumpPath=/tmp/heap.hprof` | 发生 OOM 瞬间自动落盘堆快照（支持填目录名如 `/var/log/dumps/` 自动按 PID 命名） | [JvmTroubleshootLab.java](../../example-java/JvmTroubleshootLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/JvmTroubleshootLab.java) |
| **JDK 9+ 统一 GC 日志** | `-Xlog:gc*:file=gc.log:time,uptime,level,tags:filecount=5,filesize=20M` | 替代旧版 `-XX:+PrintGCDetails`，支持按文件大小自动滚动防打爆磁盘（本地调试可输出到 `stdout`） | [JvmTroubleshootLab.java](../../example-java/JvmTroubleshootLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/JvmTroubleshootLab.java) |
| **堆外内存追踪（NMT）** | `-XX:NativeMemoryTracking=summary` | 开启本地内存追踪，配合 `jcmd <pid> VM.native_memory summary` 排查堆空但容器内存暴涨的悬案 | 线上排查堆外泄漏 |

**生产容器推荐完整 JVM 参数模板（JDK 21 + Spring Boot 3.5）**：
```bash
java \
  -XX:MaxRAMPercentage=75.0 \
  -XX:MetaspaceSize=256m -XX:MaxMetaspaceSize=256m \
  -XX:+UseG1GC -XX:MaxGCPauseMillis=200 \
  -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/tmp/oom-dump.hprof \
  -Xlog:gc*:file=/tmp/gc.log:time,uptime,level,tags:filecount=5,filesize=20M \
  -Djava.net.preferIPv4Stack=true \
  -jar /app/app.jar
```

---

<a id="jvm-4"></a>
## 四、Arthas 启动参数、生命周期与 ⚠️ 高危红线

### 1）启动与多实例参数速查

| 启动方式 / 参数 | 作用与简明示例 | 适用场景 |
|---|---|---|
| **现拉现用（新电脑/容器）** | `curl.exe -L -O https://arthas.aliyun.com/arthas-boot.jar; java -jar arthas-boot.jar` | 首次下载并交互选择目标 JVM 进程 |
| **`--repo-mirror aliyun`** | `java -jar arthas-boot.jar --repo-mirror aliyun` | 国内首次自动拉取运行库走阿里云镜像提速 |
| **`<pid> -c "cmd1; cmd2; stop"`** | `java -jar arthas-boot.jar 37764 -c "thread -b; stop"` | **非交互批处理模式**：执行完命令立刻退出，适合自动化与脚本 |
| **`--telnet-port` / `--http-port`** | `java -jar arthas-boot.jar --telnet-port 3659 --http-port -1 <pid>` | 同一台机器同时诊断多个 Java 进程时避开默认 `3658` / `8563` 端口冲突（`-1` 关闭端口） |
| **`--arthas-home <dir>`** | `java -jar D:\tools\arthas-boot.jar --arthas-home D:\tools\lib\4.3.6\arthas` | 离线环境或迁移到非 C 盘目录时显式指定核心库位置 |
| **`-Duser.home=<dir>`** | `java "-Duser.home=D:\tools" -jar arthas-boot.jar` | 将缓存目录与 `~/logs/arthas/` 日志一并重定向出 C 盘 |

### 2）生命周期与 ⚠️ 高危红线

| 命令 | 作用 | ⚠️ 生产风险说明 |
|---|---|---|
| **`stop`** | **关闭 Arthas 服务端并自动 `reset` 所有增强过的类** | ✅ **唯一推荐退出方式**！每次查完必须敲 `stop` |
| **`quit` / `exit`** | 仅断开当前客户端会话 | ⚠️ **大坑**：Arthas Server 仍驻留目标 JVM，之前开的监控/端口不会释放 |
| **`reset`** | 还原所有（或指定）被 `trace`/`watch`/`tt` 字节码增强的类 | 交互排查中想清掉之前的字节码改造时敲 `reset` |
| **`session`** | 查看当前会话 ID、目标 PID、监听端口 | 确认当前连的是哪个进程 |

---

<a id="jvm-5"></a>
## 五、Arthas 核心诊断命令全家桶（全参数深拆）

<a id="jvm-5-1"></a>
### 5.1 全局监控与线程诊断（`dashboard` / `thread` / `jvm` / `memory`）

| 命令 | 常用参数 | 作用与简明示例 | 实战参考（本地 · 网页版） |
|---|---|---|---|
| **`dashboard`** | `-i <ms>`（刷新间隔，默认 5000）<br>`-n <次数>`（刷新次数后退出） | 实时大盘：Top 线程、堆/非堆/Metaspace 内存、GC 次数与耗时、OS 信息：<br>`dashboard -i 2000 -n 3` | [A2 4.6 节](../高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md#a2-4-6) |
| **`thread`** | `-n <N>`（最忙前 N 线程）<br>`-i <ms>`（CPU 采样间隔）<br>`-b`（查阻塞源头锁线程）<br>`--state <状态>`（按状态过滤）<br>`<threadId>`（看单线程全栈） | **线上最常用命令**：<br>`thread -n 3 -i 1000`（抓 CPU 100%）<br>`thread -b`（一秒抓死锁/锁阻塞）<br>`thread --state BLOCKED` | [A2 4.2/4.3 节](../高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md#a2-4-2) |
| **`jvm`** | 无 | 查看 JVM 完整启动参数、GC 收集器、文件描述符上限、线程峰值与类加载总数：`jvm` | [A2 讲义](../高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md#a2-2-2) |
| **`memory`** | 无 | 精简打印 Heap / Eden / Survivor / Old / Metaspace / Direct Buffer 实时用量：`memory` | [A2 讲义](../高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md#a2-2-2) |
| **`sysprop` / `sysenv`** | `<key>`（按前缀过滤） | 查看 JVM 系统属性（`-D`）与操作系统环境变量（排查配置生效）：<br>`sysprop java.version` / `sysenv SPRING_PROFILES_ACTIVE` | [08 · 配置速查](./08·SpringBoot多环境配置与Actuator速查.md#sb-3) |

<a id="jvm-5-2"></a>
### 5.2 类加载与字节码反编译（`classloader` / `sc` / `sm` / `jad`）

| 命令 | 常用参数 | 作用与简明示例 | 实战参考（本地 · 网页版） |
|---|---|---|---|
| **`classloader`** | `-t`（打印父子树形层级）<br>`-l`（按实例统计已加载类数）<br>`-c <hash>`（指定加载器查资源） | 查看双亲委派树与类加载数量（排查 Metaspace OOM 与 Jar 包冲突）：<br>`classloader -t` / `classloader -l` | [A2 4.6 节](../高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md#a2-4-6) |
| **`sc`** | `-d`（输出类来源、注解、代理、ClassLoader 详情）<br>`-f`（输出静态字段） | Search Class：查某个类是否加载、从哪个 Jar 加载、是否生成了 CGLIB 代理：<br>`sc -d *TagController` | [TaskTagController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TaskTagController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TaskTagController.java) |
| **`sm`** | `-d`（显示方法参数与返回签名） | Search Method：列出指定类里所有已加载的方法：<br>`sm -d *TagController *` | [TaskTagController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TaskTagController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TaskTagController.java) |
| **`jad`** | `--source-only`（只输出纯 Java 源码，去掉 ClassLoader 头部） | **线上破案神技**：直接反编译运行中 JVM 内存里的字节码，核实线上是否发了旧包：<br>`jad --source-only com.aiexplorer.researchagent.api.controller.l1Tag.TagController` | [TagController.java](../../backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/api/controller/l1Tag/TagController.java) |
| **`mc` + `retransform`** | `mc /tmp/Foo.java -d /tmp`<br>`retransform /tmp/Foo.class` | 在内存中编译并热替换线上类字节码（⚠️ **线上高危红线**：严禁绕过 CI/CD 长期热更生产代码，仅极端应急临时使用且重启即失效） | ⚠️ 仅应急了解 |

<a id="jvm-5-3"></a>
### 5.3 方法耗时追踪与入参观测（`trace` / `watch` / `stack` / `tt` / `monitor`）

| 命令 | 常用参数 | 作用与简明示例 | 实战参考（本地 · 网页版） |
|---|---|---|---|
| **`trace`** | `-n <次数>`（必加！抓取上限）<br>`'#cost>100'`（只抓耗时 > 100ms）<br>`--skipJDKMethod false`（是否包含 JDK 方法，默认 true 跳过） | 打印方法内部逐层调用耗时百分比与源码行号，自动标红最慢子调用与抛异常行：<br>`trace JvmTroubleshootLab$OrderQueryService handleOrderRequest '#cost>100' -n 3` | [A2 4.5 节](../高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md#a2-4-5) |
| **`watch`** | `-b`（调用前） / `-e`（仅异常）<br>`-s`（正常返回） / `-f`（返回或异常，默认）<br>`-x <层级>`（对象展开深度，默认 1，最大 4）<br>`-n <次数>`（必加！） | 无侵入实时抓取方法入参、返回值、抛出异常及 `target` 字段：<br>`watch *OrderQueryService queryDatabaseLegacy '{params,returnObj,throwExp}' -x 2 -n 3` | [A2 4.5 节](../高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md#a2-4-5) |
| **`stack`** | `-n <次数>`<br>条件过滤表达式 | 查“**到底是谁调用了这个方法？**”（输出完整向上调用栈）：<br>`stack *OrderQueryService queryDatabaseLegacy -n 2` | [JvmTroubleshootLab.java](../../example-java/JvmTroubleshootLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/JvmTroubleshootLab.java) |
| **`tt`** | `-t`（录制现场） / `-l`（列历史）<br>`-i <INDEX>`（看某次详情）<br>`-p`（⚠️ 重放调用） / `--delete-all` | TimeTunnel 时间隧道：把每次方法调用的入参/返回值存成历史快照随时回看（⚠️ 录完记得 `tt --delete-all` 防占内存；写接口严禁 `-p` 重放！） | 复杂偶发问题录制 |
| **`monitor`** | `-c <秒>`（统计周期，默认 60s）<br>`-n <次数>` | 周期统计方法的调用总次数、成功/失败数、平均耗时与失败率：<br>`monitor -c 5 *OrderQueryService handleOrderRequest -n 3` | 接口 SLA 快速统计 |

<a id="jvm-5-4"></a>
### 5.4 堆快照、实例观测与火焰图（`heapdump` / `vmtool` / `profiler`）

| 命令 | 常用参数 | 作用与简明示例 | 实战参考（本地 · 网页版） |
|---|---|---|---|
| **`heapdump`** | `--live`（⚠️ 会先触发 Full GC）<br>`<输出文件路径>` | 等价于 `jmap -dump`，在 Arthas 内导出 `.hprof` 供 MAT 分析：<br>`heapdump /tmp/dump.hprof` | [A2 4.4 节](../高级后端进阶/A2·JVM深度调优与Arthas线上故障实战.md#a2-4-4) |
| **`vmtool`** | `--action getInstances`<br>`--className <全类名>`<br>`--limit <N>` / `--express` | 直接从堆里捞出指定类的存活对象实例（例如直接拿 Spring Bean 或检查内存泄漏集合大小）：<br>`vmtool --action getInstances --className JvmTroubleshootLab$LeakySessionPayload --limit 5` | ⚠️ `--action forceGc` 线上严禁随意执行 |
| **`profiler`** | `start`（开始采样，默认 CPU）<br>`stop --format html`（输出火焰图）<br>`-e alloc`（采样内存分配热点） | 内置 `async-profiler` 生成可视化 SVG/HTML 火焰图（低开销，适合深度性能压测定位）：<br>`profiler start` → 等 30 秒 → `profiler stop --format html` | [A8 · 压测可观测](../高级后端进阶/00·进阶总纲与路线图.md#adv-a8) |

---

<a id="jvm-6"></a>
## 六、`watch` / `trace` OGNL 表达式与 PowerShell 5.1 避坑

### 1）`watch` 常用 OGNL 观察与条件过滤写法

| 场景 | 可直接套用的写法 |
|---|---|
| 同时看入参 + 返回值 + 异常 | `watch *FooService bar '{params, returnObj, throwExp}' -x 2 -n 3` |
| 只看某个特定 ID 的请求（按第一个入参过滤） | `watch *OrderQueryService queryDatabaseLegacy '{params, returnObj}' 'params[0]==1011L' -x 2 -n 3` |
| 只看耗时超过 200ms 的慢调用 | `watch *OrderQueryService queryDatabaseLegacy '{params, returnObj}' '#cost>200' -x 2 -n 3` |
| 只抓抛出异常的请求（`-e`）并打印异常信息 | `watch *OrderQueryService queryDatabaseLegacy '{params, throwExp.message}' -e -n 2` |
| 同时看调用前（`-b`）与调用后入参是否被方法内部修改 | `watch *FooService update '{params}' -b -s -x 2 -n 2` |
| 读取当前实例字段（`target`） | `watch *FooService bar '{target.cacheMap.size(), returnObj}' -n 3` |

### 2）Windows PowerShell 5.1 避坑清单

```powershell
# 1. 内部类类名含 $（如 JvmTroubleshootLab$OrderQueryService）：
#    - 在 Arthas 交互终端内部：直接写 $
#    - 在 PowerShell 双引号 -c "..." 参数里：必须用反引号转义成 `$ 防止 PowerShell 当成变量！
java -jar "$env:USERPROFILE\.arthas\arthas-boot.jar" <PID> -c "trace JvmTroubleshootLab`$OrderQueryService handleOrderRequest -n 2; stop"

# 2. JVM 参数包含等号/冒号/点号时（-D、-Xlog、-XX:HeapDumpPath=），必须用双引号包起来：
java "-Xlog:gc:stdout:uptime,level,tags" -Xms64m -Xmx64m JvmTroubleshootLab oom

# 3. Arthas 选进程列表 [1]/[2]/[3] 不支持上下键/Tab 切换，且必须切英文输入法敲半角数字（如 2）回车；
#    也可直接把 <PID> 拼在末尾跳过选单一步直连：
java -jar "$env:USERPROFILE\.arthas\arthas-boot.jar" <PID>
```

---

<a id="jvm-7"></a>
## 七、四大线上故障开箱即用最小命令剧本

```bash
# 剧本 1：CPU 飙升 100%（优先 Arthas，无 Arthas 切 Linux 原生四步）
# [Arthas]
thread -n 3 -i 1000
# [Linux 原生]
top -Hp <PID>                     # 1. 找 CPU 最高的线程十进制 TID
printf "%x\n" <TID>               # 2. 转成 16 进制 nid（如 8728）
jstack <PID> | grep -A 30 0x8728  # 3. 精准打印该线程完整代码堆栈

# 剧本 2：线程死锁
jstack <PID> | tail -n 40         # 原生：直接看底部 Found one Java-level deadlock
# [Arthas]
thread -b                         # 一行揪出阻塞其他线程的源头锁持有者

# 剧本 3：堆内存泄漏 / 频繁 Full GC
jstat -gcutil <PID> 1000 10       # 1. 连续观察 Old 区占比与 FGC 次数变化
jmap -histo <PID> | head -n 20    # 2. 快速看对象数量与字节排行（不加 :live 防触发 Full GC）
# 3. 摘流后导出快照丢给 Eclipse MAT 查 Dominator Tree -> Path to GC Roots
jmap -dump:format=b,file=/tmp/heap.hprof <PID>

# 剧本 4：线上慢接口无日志（Arthas 热诊断，查完务必 stop！）
trace *OrderQueryService handleOrderRequest '#cost>200' -n 3
watch *OrderQueryService queryDatabaseLegacy '{params, returnObj, throwExp}' -x 2 -n 3
stop
```
