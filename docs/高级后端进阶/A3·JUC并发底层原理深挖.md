# A3 · JUC 并发底层原理深挖（JMM / AQS / 锁升级 / ThreadLocal / CompletableFuture）

> **定位**：高级 Java 后端工程师第三课（第一阶段「硬门槛铁三角」收官之战）——承接 `J11·并发进阶` 的“会用 API”，彻底打通大厂 P6+ 面试与高并发排障最硬的 6 块底层内功：**JMM 与 `volatile` 内存屏障、`synchronized` 锁升级全过程、AQS（`state` + CLH 双向队列）源码原理、`ConcurrentHashMap`（JDK 8）桶锁与协同扩容、`ThreadLocal` 弱引用内存泄漏与线程池串数据事故、`CompletableFuture` 异步编排与线程池隔离**。
> **返回总纲**：[00 · 高级后端进阶总纲与路线图](./00·进阶总纲与路线图.md) ｜ **前置衔接**：[J8 · 并发基础](../Java基础实战/J8·并发基础.md) / [J11 · 并发进阶](../Java基础实战/J11·并发进阶——可见性、互斥与原子类.md) / [J13 · 有界线程池与背压](../Java基础实战/J13·有界线程池与背压——拒绝策略与失败兜底.md)

---

## 目录

- [一、先建心智（前端单线程 Event Loop vs Java 多核共享内存）](#a3-1)
- [二、JMM 内存模型、`volatile` 屏障与 `happens-before`](#a3-2)
  - [2.1 JMM 架构图解与三大特性](#a3-2-1)
  - [2.2 实验 1：可见性死循环与第 4 轮秒抓 CPU 指令重排](#a3-2-2)
- [三、`synchronized` 锁升级全过程与 CAS / ABA 漏洞](#a3-3)
  - [3.1 对象头 Mark Word 与锁升级状态机图解](#a3-3-1)
  - [3.2 实验 2：CAS ABA 漏洞复现与版本号破局](#a3-3-2)
- [四、AQS 核心源码精读（`state` + CLH 双向队列）](#a3-4)
  - [4.1 AQS 抢锁、入队阻塞与唤醒全流程图](#a3-4-1)
  - [4.2 AQS 四大核心派生工具速览](#a3-4-2)
  - [4.3 实验 3：手写 20 行 AQS 独占锁 + 公平/非公平 22 倍性能差](#a3-4-3)
- [五、`ConcurrentHashMap`（JDK 8）底层架构与复合操作坑](#a3-5)
  - [5.1 抛弃 Segment：CAS + 桶头 `synchronized` + 协同扩容图解](#a3-5-1)
  - [5.2 实验 4：`get + put` 狂丢 3 万次更新 vs `merge()` 原子解法](#a3-5-2)
- [六、`ThreadLocal` 弱引用之谜、线程池串数据与跨线程传递](#a3-6)
  - [6.1 为什么 Key 是弱引用而 Value 是强引用？（引用链图解）](#a3-6-1)
  - [6.2 实验 5：线程池复用串数据 P0 事故复现与跨线程传递](#a3-6-2)
- [七、`CompletableFuture` 高级编排与公共池拖死陷阱](#a3-7)
  - [7.1 实验 6：共用 `ForkJoinPool.commonPool()` 被拖死 vs 隔离池超时兜底](#a3-7-1)
- [八、实测避坑记录与 ⚠️ 线上高危红线](#a3-8)
- [九、面试必答验收清单](#a3-9)
- [十、涉及文件索引](#a3-10)
- [十一、常见疑问与问答记录（Q&A）](#a3-11)
  - [Q1：CAS 到底是什么？底层凭什么保证原子性？它和锁有什么区别？](#a3-qa-1)

---

<a id="a3-1"></a>
## 一、先建心智（前端单线程 Event Loop vs Java 多核共享内存）

前端同学初学 Java 并发底层时，最容易困惑：“写 JS 写了好几年，怎么从没听过可见性、指令重排、锁升级、AQS？”

| 维度 | 前端 JS（浏览器 / Node 主线程） | Java 后端（多核 JVM 进程） |
|---|---|---|
| **执行模型** | **单线程 Event Loop**：同一时刻只有一段 JS 代码在读写堆里的变量 | **真多线程并发**：12 核 CPU 上 12 条线程在同一纳秒读写同一个共享对象 |
| **异步编排** | `Promise` / `Promise.all` / `AbortController` | **`CompletableFuture`**（但必须手动隔离线程池，否则会拖死全局公共池） |
| **共享状态安全** | 天然无竞态（顶多有 `async/await` 交错） | 必须用 **JMM（`volatile`）+ 锁（`synchronized` / AQS）+ 无锁 CAS + 线程安全容器** 共同兜底 |
| **请求上下文** | 往往靠闭包参数透传（Node 有 `AsyncLocalStorage`） | **`ThreadLocal`**（挂在每个工作线程身上，用完不 `remove()` 会串给下一个用户！） |

> **一句话串起本课 6 大模块**：多核并发先靠 **JMM/`volatile`** 解决“看得见、不乱序”，再靠 **`synchronized` 锁升级** 与 **AQS** 解决“互斥排队”，集合高频读写用 **`ConcurrentHashMap`**，线程私有上下文用 **`ThreadLocal`**，跨服务并行聚合用 **`CompletableFuture`**。

---

<a id="a3-2"></a>
## 二、JMM 内存模型、`volatile` 屏障与 `happens-before`

<a id="a3-2-1"></a>
### 2.1 JMM 架构图解与三大特性

Java 内存模型（JMM）是一种抽象规范，用来屏蔽不同 CPU（x86 / ARM）多级缓存（L1/L2/Store Buffer）与编译器优化的差异：

```mermaid
flowchart LR
    subgraph T1["线程 A（CPU Core 1）"]
        W1["工作内存\n（寄存器 / L1 Cache / StoreBuffer）\n副本: stop = false"]
    end

    subgraph MAIN["主内存 Main Memory（物理 RAM）"]
        M1["共享变量本体\nstop = false → true"]
    end

    subgraph T2["线程 B（CPU Core 2）"]
        W2["工作内存\n（寄存器 / L1 Cache）\n副本: stop = false"]
    end

    W1 -->|"写变量（普通写先暂存 StoreBuffer\n加 volatile 触发 StoreLoad 屏障立刻刷回）"| M1
    M1 -->|"MESI 缓存一致性协议\n令其他核该缓存行失效"| W2
    M1 -->|"读变量（加 volatile 强制回主内存重读最新值）"| W2
```

- **三大核心保障**：
  1. **可见性**：线程 A 改了共享变量，线程 B 能否立刻看到？（`volatile` / `synchronized` / `Lock` / `final` 均可保证）；
  2. **有序性**：为了榨干 CPU 流水线，编译器和 CPU 会对**单线程下看似无依赖**的指令重排（如先写 `a=1` 后读 `b`，CPU 写缓冲 `StoreBuffer` 会让读 `b` 先跑完）。`volatile` 靠插入 **内存屏障（LoadLoad / LoadStore / StoreStore / StoreLoad）** 禁止越界重排；
  3. **原子性**：`volatile` **不保证**复合操作（如 `count++`）的原子性！必须靠 `AtomicInteger`（CAS）或锁。
- **面试常考 `happens-before` 核心规则（背 4 条最实用）**：
  1. **程序次序规则**：单线程内按代码顺序，前面操作 happens-before 后面；
  2. **volatile 变量规则**：对一个 `volatile` 变量的**写**，happens-before 后续任意线程对它的**读**；
  3. **监视器锁规则**：对同一把锁的 **unlock**，happens-before 后续任意线程的 **lock**；
  4. **传递性**：A happens-before B 且 B happens-before C ⇒ A happens-before C（这就是 `volatile` 为什么能保住“单例双检锁 DCL”里对象构造不半初始化逸出的底层依据！）。

<a id="a3-2-2"></a>
### 2.2 实验 1：可见性死循环与第 4 轮秒抓 CPU 指令重排

**最小代码示例（可见性 + 经典重排骨架）**：
```java
// 1. 可见性失效：JIT 把 nonVolatileStop 提升到寄存器，死循环永远不退出
private static boolean nonVolatileStop = false;
private static volatile boolean volatileStop = false; // ✅ 加 volatile 立刻可见

// 2. 指令重排经典测试（两线程同时执行）：
// 线程 1：reorderA = 1; reorderX = reorderB;
// 线程 2：reorderB = 1; reorderY = reorderA;
// 直觉上至少有一个先执行赋值，不可能出现 x==0 && y==0；但 CPU StoreBuffer 重排会打破直觉！
```
> 完整源码：[JucDeepDiveLab.java](../../example-java/JucDeepDiveLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/JucDeepDiveLab.java)

**运行命令**（原生 Windows PowerShell 936 直接裸跑，不加 `-Dstdout.encoding`）：
```powershell
cd d:\project\lcc-github\ai-agent-explorer\example-java
javac -encoding utf-8 JucDeepDiveLab.java
java JucDeepDiveLab jmm
```

**本机真实输出**：
```text
>>> [实验 1A] JMM 可见性对照（无 volatile vs 有 volatile）
  [无 volatile] 实锤可见性失效！主线程已置 true，等待 600ms 子线程仍在死循环（已设 Daemon 自动回收）
  [有 volatile] 子线程瞬间感知并退出！spin=388577228, 写后响应延迟约 63 us

>>> [实验 1B] JMM 有序性：捕获 CPU 经典指令重排 (x=0 且 y=0)
  [实锤重排] 第 4 轮捕获到反直觉结果: x = 0, y = 0！（CPU StoreBuffer 导致读写重排）
```

**📖 这份输出怎么读（逐字段白话翻译）**：

| 输出片段 | 白话含义 | 背后底层原理 |
|---|---|---|
| `等待 600ms 子线程仍在死循环` | 主线程早就把 `nonVolatileStop` 改成 `true` 了，但子线程完全装没看见 | JIT（C2 编译器）发现循环体内没人改这个字段，直接优化成 `if (!nonVolatileStop) while (true) {}` 缓存进寄存器 |
| `spin=388577228, 写后响应延迟约 63 us` | 子线程空转了 3.88 亿次，但主线程改 `volatileStop=true` 后仅 **63 微秒（0.063ms）** 就停下 | `volatile` 写触发 CPU `lock addl` 屏障立刻刷主存并广播失效，子线程下一次循环立刻读到新值 |
| `第 4 轮捕获到反直觉结果: x = 0, y = 0` | 两个线程都没看到对方写的 `1` | x86 CPU 写变量时先塞进各自私有的 **Store Buffer（写缓冲）** 再异步刷 L1，导致后面的“读对方变量”抢跑到了“写生效”之前 |

---

<a id="a3-3"></a>
## 三、`synchronized` 锁升级全过程与 CAS / ABA 漏洞

<a id="a3-3-1"></a>
### 3.1 对象头 Mark Word 与锁升级状态机图解

Java 中每个对象在堆里都由三部分组成：**对象头（Mark Word + Klass Pointer）+ 实例数据 + 对齐填充**。64 位 JVM 的 **Mark Word（8 字节）** 末尾 2~3 位用来实时记录当前对象处于哪种锁状态。

```mermaid
flowchart LR
    U["无锁\nMark Word 存 HashCode / GC 分代年龄\n锁标志位: 01（无偏向 0）"] -->|"单线程首次进入\n（JDK 6~14 生效；JDK 15+ 默认跳过）"| B["偏向锁 Biased Lock\nMark Word 记录线程 ID\n⚠️ JDK 15+ JEP 374 默认废弃"]
    U -->|"JDK 15+ 直接进入\n或无激烈竞争时"| L["轻量级锁 Lightweight Lock\n线程栈建 Lock Record\n通过 CAS 把 Mark Word 指向栈帧\n锁标志位: 00"]
    B -->|"出现第二个线程来竞争\n撤销偏向锁（需全局安全点 STW）"| L
    L -->|"多线程激烈争抢 / CAS 自旋失败\n锁膨胀（不可逆降级）"| H["重量级锁 Heavyweight Lock\nMark Word 指向 C++ ObjectMonitor\n未抢到线程进 EntryList 挂起阻塞\n锁标志位: 10"]
```

**高频面试追问拆解**：
1. **为什么 JDK 15+（含本项目使用的 JDK 21）默认废弃了偏向锁（JEP 374）？**
   - 偏向锁诞生于 20 年前单核/大量 `Vector`/`Hashtable` 单线程无竞争的时代；
   - 现代后端几乎全是高并发多线程（且集合早已换成了非同步 `ArrayList` / `HashMap`），**撤销偏向锁需要等待全局安全点（STW）并暂停持有线程，维护与撤销成本反而远高于收益**！因此 JDK 15 起默认关闭偏向锁，JDK 21 直接跳过偏向锁从 **无锁 → 轻量级锁 → 重量级锁**。
2. **重量级锁的 `ObjectMonitor` 管程内部有哪 3 个核心区域？**
   - `_owner`（当前持有锁的线程）、`_EntryList`（抢锁失败进入 `BLOCKED` 排队的线程队列）、`_WaitSet`（调用 `obj.wait()` 主动释放锁进入 `WAITING` 等待被 `notify()` 唤醒的队列）。
3. **CAS 的三大固有缺陷**：
   - **ABA 问题**（值从 A→B→A，CAS 以为没动过）→ 解法：**`AtomicStampedReference`** 加版本号；
   - **高竞争下自旋空烧 CPU** → 解法：计数场景改用 **`LongAdder`**（分段热点 Cell 数组，写分散、读汇总，吞吐比 `AtomicLong` 高数倍）；
   - **只能保证单个共享变量的原子性** → 多字段联动改用 `AtomicReference` 封装成不可变对象，或直接加锁。

<a id="a3-3-2"></a>
### 3.2 实验 2：CAS ABA 漏洞复现与版本号破局

**运行命令**：
```powershell
java JucDeepDiveLab cas-aba
```

**本机真实输出**：
```text
>>> [实验 2] CAS ABA 漏洞复现 vs AtomicStampedReference 版本号破局
  [AtomicReference] 线程B偷偷完成 100元 -> 200元 -> 100元 (step1=true, step2=true，ABA发生)
  [AtomicReference] 线程A执行 CAS(100元 -> 50元): success=true, 当前值=50元（被 ABA 骗过！）
  [AtomicStampedReference] 线程B完成 100元(v1)->200元(v2)->100元(v3)
  [AtomicStampedReference] 线程A持旧版本(v1)执行 CAS(100元 -> 50元): success=false, 实际版本=v3（成功识破 ABA！）
```

**📖 这份输出怎么读（逐字段白话翻译）**：
- `AtomicReference` 中，线程 A 休眠前看到 `"100元"`，醒来只比对“当前是不是 `"100元"`”，对中间被线程 B 改成 `"200元"` 又改回 `"100元"` 一无所知，于是 `success=true` 误扣成 `"50元"`；
- `AtomicStampedReference` 每次修改同步递增版本号 `stamp`（`v1 → v2 → v3`），类似数据库乐观锁 `UPDATE ... WHERE id=? AND version=1`；线程 A 拿旧版本号 `v1` 对比 `v3` 直接 `success=false`，精准拦截 ABA！

---

<a id="a3-4"></a>
## 四、AQS 核心源码精读（`state` + CLH 双向队列）

<a id="a3-4-1"></a>
### 4.1 AQS 抢锁、入队阻塞与唤醒全流程图

**AQS（`AbstractQueuedSynchronizer`）** 是整个 `java.util.concurrent.locks` 的公共骨架。它只干两件事：**维护一个 `private volatile int state` 原子状态整数** + **维护一条 CLH 变体双向等待队列**，至于 `state` 代表什么（独占锁重入次数、还是信号量剩余许可数），交给子类重写 `tryAcquire` / `tryRelease`（模板方法模式！）。

```mermaid
flowchart TD
    S["业务线程调用 lock() → AQS.acquire(1)"] --> T1{"tryAcquire(1)\n尝试 CAS 修改 state: 0 → 1"}
    T1 -->|"成功（拿到锁）"| OK["setExclusiveOwnerThread(当前线程)\n直接进入临界区执行业务"]
    T1 -->|"失败（锁被别人占着）"| ENQ["addWaiter()\n将当前线程封装为 Node\n通过 CAS 原子尾插到 CLH 双向队列尾部"]
    ENQ --> SPIN{"acquireQueued() 自旋检查\n我的前驱节点是 head 吗？"}
    SPIN -->|"是 head，再试一次 tryAcquire()"| RETRY{"抢锁成功?"}
    RETRY -->|"成功"| PROMOTE["把当前节点设为新 head\n旧 head 脱队等待 GC → 进入临界区"]
    RETRY -->|"失败"| PARK["前驱状态置为 SIGNAL\n调用 LockSupport.park(this) 挂起休眠\n（不烧 CPU！）"]
    SPIN -->|"不是 head（前面还有人排队）"| PARK

    REL["持锁线程调用 unlock() → AQS.release(1)"] --> T2["tryRelease(1)\nstate 减 1，归零后清空 owner"]
    T2 --> UNPARK["唤醒 head 后的首个有效等待节点\nLockSupport.unpark(next.thread)"]
    UNPARK -.->|"被唤醒继续循环抢锁"| SPIN
```

**看懂公平锁 vs 非公平锁（`ReentrantLock` 源码仅差一行判断！）**：
- **非公平锁（默认 `new ReentrantLock(false)`）**：新来的线程调用 `lock()` 时，**不管 CLH 队列里有没有人排队，先直接 CAS 抢一次 `state`**！如果刚好碰上持锁线程刚释放完还没来得及唤醒队头，新线程就能“零切换插队成功”，极大减少线程挂起/唤醒的内核切换开销，因此**吞吐量远高于公平锁**；
- **公平锁（`new ReentrantLock(true)`）**：`tryAcquire` 抢锁前多调了一句 **`!hasQueuedPredecessors()`**——只要发现 CLH 队列里有人排在前面，就老老实实排到队尾挂起，杜绝线程饥饿，但每次切换都伴随 `park/unpark` 上下文切换，性能大幅下降。

<a id="a3-4-2"></a>
### 4.2 AQS 四大核心派生工具速览

| 工具类 | AQS 模式 | `state` 含义 | 典型业务场景 |
|---|---|---|---|
| **`ReentrantLock`** | 独占（Exclusive） | `0`=空闲；`>=1`=被同一线程重入次数 | 替代 `synchronized`，支持可中断、超时 `tryLock`、多条件队列 `Condition` |
| **`ReentrantReadWriteLock`** | 共享 + 独占 | **高 16 位**存读锁计数，**低 16 位**存写锁重入次数 | 读多写少本地缓存（读读并行、读写/写写互斥） |
| **`Semaphore`** | 共享（Shared） | 当前剩余可用许可数（Permits） | 并发限流（如控制同时只能有 N 个请求访问下游大模型或连接池） |
| **`CountDownLatch`** | 共享（Shared） | 倒计时剩余任务数，`countDown()` 减至 0 一次性唤醒所有 `await()` 线程 | 主线程等待多个并行初始化/压测线程全部就绪或结束 |

<a id="a3-4-3"></a>
### 4.3 实验 3：手写 20 行 AQS 独占锁 + 公平/非公平 22 倍性能差

**最小代码示例（继承 AQS 仅 20 行实现一把可用的互斥锁）**：
```java
static class SimpleAqsMutex extends AbstractQueuedSynchronizer {
    @Override
    protected boolean tryAcquire(int acquires) {
        if (compareAndSetState(0, 1)) {          // ① CAS 抢占 state: 0 -> 1
            setExclusiveOwnerThread(Thread.currentThread());
            return true;
        }
        return false;                            // ② 返回 false 后，AQS 自动入 CLH 队列并 park 阻塞
    }
    @Override
    protected boolean tryRelease(int releases) {
        setExclusiveOwnerThread(null);
        setState(0);                             // ③ volatile 写归零，保证 happens-before 可见性
        return true;                             // ④ 返回 true 后，AQS 自动 unpark 队头后继线程
    }
    public void lock()   { acquire(1); }
    public void unlock() { release(1); }
}
```
> 完整源码：[JucDeepDiveLab.java](../../example-java/JucDeepDiveLab.java#L186-L280) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/JucDeepDiveLab.java#L186-L280)

**运行命令**：
```powershell
java JucDeepDiveLab aqs
```

**本机真实输出**：
```text
>>> [实验 3A] 手写极简 AQS 独占锁（state + CLH 队列）并发累加验证
  理论值=160000 | 无锁结果=159861（丢失 139 次） | 手写 AQS 锁结果=160000（精确一致）

>>> [实验 3B] ReentrantLock 非公平锁（默认）vs 公平锁 抢锁顺序与耗时对比
  [非公平锁(默认, 允许插队)] 总耗时=22 ms | 中段12次抢锁序列=[T2, T2, T2, T2, T2, T2, T2, T2, T2, T2, T2, T2]
  [公平锁(严格FIFO排队)] 总耗时=500 ms | 中段12次抢锁序列=[T4, T2, T4, T1, T3, T2, T4, T1, T3, T2, T4, T1]

>>> [实验 3C] AQS 共享模式：Semaphore(2) 并发限流演示
  [Semaphore] 请求#2 拿到许可（当前并发=2/2）
  [Semaphore] 请求#1 拿到许可（当前并发=1/2）
  ...
  [Semaphore] 5 个请求全部放行完毕，实测最大同时并发=2（严格不超过许可数 2）
```

**📖 这份输出怎么读（逐字段白话翻译）**：

| 输出片段 | 白话含义 | 架构/面试价值 |
|---|---|---|
| `无锁结果=159861` vs `手写 AQS=160000` | 仅 20 行重写 `tryAcquire/tryRelease` 就实现了完整线程安全互斥与排队 | 直观证明 AQS 已把所有脏活累活（队列、CAS、阻塞唤醒）封装在父类模板里 |
| `非公平 22ms` `[T2, T2, T2, ...]` | 线程 `T2` 释放后马上插队连庄，省去了 OS 线程上下文切换 | 解释了为什么 JDK 默认 `ReentrantLock` 和 `synchronized` 都是**非公平锁** |
| `公平 500ms` `[T4, T1, T3, T2, T4, T1...]` | 严格按 FIFO 轮流拿锁，每次释放都唤醒下一个线程，耗时暴涨 **22 倍** | 除非业务强要求绝对防饥饿，否则生产不要盲目传 `true` 开公平锁 |
| `最大同时并发=2` | `Semaphore(2)` 通过 AQS 共享模式把 5 个并发请求严格压在 2 路并行以内 | 常用于单机限流、控制下游慢接口/LLM 并发度 |

---

<a id="a3-5"></a>
## 五、`ConcurrentHashMap`（JDK 8）底层架构与复合操作坑

<a id="a3-5-1"></a>
### 5.1 抛弃 Segment：CAS + 桶头 `synchronized` + 协同扩容图解

JDK 7 的 `ConcurrentHashMap` 使用“16 个固定 `Segment` 分段锁”，并发度受限且二次哈希开销大；**JDK 8 彻底重写为与 `HashMap` 同构的 `Node[]` 数组 + 链表 + 红黑树**：

```mermaid
flowchart TB
    PUT["put(key, val) 计算 spread(hash)"] --> INIT{"table 数组是否已初始化?"}
    INIT -->|"否"| CAS_INIT["sizeCtl CAS 设为 -1\n单线程初始化数组（默认 16）"]
    INIT -->|"是"| BUCKET{"定位桶 table[i]\n当前桶是否为空?"}
    BUCKET -->|"为空（无碰撞）"| CAS_PUT["✅ 纯无锁 CAS 直接放入 Node\n零加锁开销！"]
    BUCKET -->|"节点 hash == MOVED(-1)\n说明正在扩容！"| HELP["🚀 helpTransfer()\n当前线程不干等，直接领一段区间\n多线程协同搬运数据到新数组！"]
    BUCKET -->|"已有头节点（发生哈希冲突）"| SYNC["🔒 synchronized 仅锁住这 1 个桶头节点 f\n其他桶完全并发互不干扰！"]
    SYNC --> STRUCT{"链表长度 >= 8\n且数组长度 >= 64 ?"}
    STRUCT -->|"否"| LINK["尾插法挂到链表末尾"]
    STRUCT -->|"是"| TREE["转换为红黑树 TreeBin\n查询从 O(n) 降为 O(log n)"]
```

**三个面试必问细节**：
1. **为什么 JDK 8 从 `ReentrantLock` 改回 `synchronized` 锁桶头？**
   - 经过 JDK 6+ 锁升级优化，`synchronized` 在低冲突下性能已与 `ReentrantLock` 持平，且**直接复用对象头 Mark Word，无需为每个桶节点额外分配一个 `ReentrantLock` 对象，极大节省内存**！
2. **`get(key)` 需要加锁吗？**
   - **完全不需要加锁！** 因为 `Node` 的 `val` 和 `next` 以及 `table` 数组本身全都用 **`volatile`** 修饰，天然保证读可见性。
3. **为什么 `ConcurrentHashMap` 不允许 `key == null` 或 `value == null`？**
   - 消除二义性！在并发场景下，如果 `map.get(k)` 返回 `null`，你无法判断是“这个 key 从来不存在”还是“这个 key 存在且 value 就是 null”（因为并发时没法像单线程 `HashMap` 那样先 `get` 再 `containsKey` 来确认，两步之间可能被别人改了）。

<a id="a3-5-2"></a>
### 5.2 实验 4：`get + put` 狂丢 3 万次更新 vs `merge()` 原子解法

**运行命令**：
```powershell
java JucDeepDiveLab chm
```

**本机真实输出**：
```text
>>> [实验 4] ConcurrentHashMap 复合操作陷阱（get+put 非原子 vs merge 原子）
  理论值=80000 | ❌ get+put 复合结果=48573（丢失 31427 次） | ✅ merge 原子结果=80000
```

**📖 这份输出怎么读（逐字段白话翻译）**：
- 即使容器本身是线程安全的 `ConcurrentHashMap`，写成 `old = map.get("pv"); map.put("pv", old + 1);` 依然会在两行之间发生线程切换导致丢数据（8 万次累加**狂丢 31,427 次，丢了近 40%！**）；
- 正确姿势：凡涉及“先查再改再写”的复合操作，必须使用内置原子方法 **`merge()` / `compute()` / `computeIfAbsent()`**（或者 value 直接存 `LongAdder`）。

---

<a id="a3-6"></a>
## 六、`ThreadLocal` 弱引用之谜、线程池串数据与跨线程传递

<a id="a3-6-1"></a>
### 6.1 为什么 Key 是弱引用而 Value 是强引用？（引用链图解）

每个 `Thread` 线程对象内部都藏着一张专属哈希表 `ThreadLocal.ThreadLocalMap`，它里面每个格子 `Entry` 继承自 `WeakReference<ThreadLocal<?>>`：

```mermaid
flowchart LR
    subgraph STACK["线程栈 Stack"]
        REF["业务变量 userCtx\n（置 null 或方法结束时断开）"]
        TH["当前工作线程 Thread Ref\n（⚠️ 线程池核心线程永不销毁！）"]
    end

    subgraph HEAP["Java 堆 Heap"]
        TL["ThreadLocal 实例"]
        TM["ThreadLocalMap\n（挂在 Thread 对象内部）"]
        ENTRY["Entry 节点"]
        VAL["Value 业务对象\n（如用户身份 / 几 MB 缓存）"]
    end

    REF -->|"强引用（可断开）"| TL
    TH -->|"强引用（线程池里一直存在）"| TM
    TM -->|"强引用"| ENTRY
    ENTRY -.->|"弱引用 WeakReference\nKey 没强引用时下次 GC 自动变 null"| TL
    ENTRY -->|"⚠️ 强引用！\nKey 变 null 后 Value 依然可达无法 GC！"| VAL
```

**面试必答三连击**：
1. **为什么 Key 要设计成弱引用（`WeakReference`）？**
   - 假设 Key 是强引用：当业务代码把 `userCtx = null` 打算废弃这个 `ThreadLocal` 时，由于线程池里的 `Thread → ThreadLocalMap → Entry → Key` 仍死死攥着强引用，**连 `ThreadLocal` 对象自己都永远无法被 GC 回收**！改成弱引用后，只要外部强引用断开，下次 GC 就能顺利回收 Key（变成 `key == null` 的“陈旧 Entry”）。
2. **那为什么 Value 不能也改成弱引用？**
   - 因为通常情况下，Value 对象（比如你在拦截器里 `USER_CONTEXT.set(new LoginUser(...))`）**除了挂在 `ThreadLocalMap` 里之外，没有任何外部强引用指向它**！如果 Value 也是弱引用，业务方法还没执行完，刚发生一次 Young GC 你的 `LoginUser` 就凭空消失报 `NullPointerException` 了！
3. **不调 `remove()` 在 Tomcat 线程池里会酿成哪两起线上事故？**
   - **事故 1（内存泄漏）**：线程长期存活，大量 `key == null` 的陈旧 Entry 一直强引用着 Value 无法释放，最终撑爆老年代触发 OOM；
   - **事故 2（P0 级安全串数据事故！）**：哪怕 Key 没变 null（静态 `private static final ThreadLocal`），当请求 A 结束没 `remove()`、请求 B 复用同一条 Tomcat 线程时，**请求 B 直接读到了请求 A 的用户登录态/租户 ID（水平越权/数据错乱）**！
   - **铁律**：**永远在 `try { tl.set(...); ... } finally { tl.remove(); }` 中成对使用！**（可对照本项目 Spring Security / MDC 过滤器中 `finally` 清理上下文的写法）。

<a id="a3-6-2"></a>
### 6.2 实验 5：线程池复用串数据 P0 事故复现与跨线程传递

**运行命令**：
```powershell
java JucDeepDiveLab threadlocal
```

**本机真实输出**：
```text
>>> [实验 5] ThreadLocal 线程池复用串数据（P0 级事故复现）vs try-finally remove
  [脏池-请求1] 线程=pool-1-thread-1 写入 Alice，故意忘记 remove()
  [脏池-请求2] 线程=pool-1-thread-2 写入 Bob，故意忘记 remove()
  ❌ [脏池-游客请求3] 线程=pool-1-thread-2 未登录，却读到残留身份: Bob(财务)（串数据事故！）
  ❌ [脏池-游客请求4] 线程=pool-1-thread-1 未登录，却读到残留身份: Alice(管理员)（串数据事故！）
  ✅ [干净池-后续游客] 线程=pool-1-thread-1 读到身份: null（零串数据、零泄漏）
  [InheritableThreadLocal] 新建子线程读取父 traceId=trace-NEW-999（有效）
```

**📖 这份输出怎么读（逐字段白话翻译）**：
- 看线程名：`游客请求3` 复用了刚才服务完 Bob 的 `pool-1-thread-2`，直接拿到了 `Bob(财务)` 的身份！这就是为什么生产接口用 `ThreadLocal` 存租户/用户上下文忘写 `finally { remove(); }` 会酿成灾难；
- **跨线程池传递延伸**：JDK 自带的 `InheritableThreadLocal` **只在 `new Thread()` 创建子线程那一刻**拷贝一次父线程上下文；到了**线程池复用旧线程**场景下它会完全失效或串用旧值——企业生产必须使用阿里开源的 **`TransmittableThreadLocal`（TTL）** 配合 `TtlExecutors.getTtlExecutorService(pool)`，在每次 `submit()` 提交任务瞬间抓快照、执行完自动恢复现场！

---

<a id="a3-7"></a>
## 七、`CompletableFuture` 高级编排与公共池拖死陷阱

<a id="a3-7-1"></a>
### 7.1 实验 6：共用 `ForkJoinPool.commonPool()` 被拖死 vs 隔离池超时兜底

前端 `Promise.all` 在单线程事件循环里是纯非阻塞 IO，不用担心“抢线程”；但 Java 的 `CompletableFuture.supplyAsync(fn)` **如果不传第二个线程池参数**，默认全 JVM 共用一条 **`ForkJoinPool.commonPool()`**（线程数仅为 `CPU 核数 - 1`，且面向 CPU 密集计算设计）。一旦有某个业务往里扔了慢 DB/HTTP/LLM 阻塞调用，**整台微服务里所有默认异步任务、并行流 `parallelStream()` 会全部被堵死！**

**最小代码示例（生产推荐：自定义隔离池 + 并行聚合 + 超时降级）**：
```java
// ✅ 生产黄金模板：指定独立业务线程池 + orTimeout 超时控制 + exceptionally 降级兜底
CompletableFuture<String> itemF  = CompletableFuture.supplyAsync(() -> queryItem(), bizPool);
CompletableFuture<String> priceF = CompletableFuture.supplyAsync(() -> queryPrice(), bizPool);
CompletableFuture<String> recF   = CompletableFuture.supplyAsync(() -> querySlowRec(), bizPool)
        .orTimeout(250, TimeUnit.MILLISECONDS)             // ① JDK 9+ 超时立刻触发 TimeoutException
        .exceptionally(ex -> "默认热销兜底(超时触发)");     // ② 单个非核心下游故障不拖垮主页面

// ③ 并行等待全部结束（总耗时 ≈ 最慢有效分支，而非各分支累加）
String result = CompletableFuture.allOf(itemF, priceF, recF)
        .thenApply(v -> String.join(" | ", itemF.join(), priceF.join(), recF.join()))
        .get();
```
> 完整源码：[JucDeepDiveLab.java](../../example-java/JucDeepDiveLab.java#L345-L405) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/JucDeepDiveLab.java#L345-L405)

**运行命令**：
```powershell
java JucDeepDiveLab cf
```

**本机真实输出**：
```text
>>> [实验 6] CompletableFuture 公共池拖死陷阱 vs 自定义隔离线程池 + 超时兜底
  当前机器 ForkJoinPool.commonPool 并行度 = 11
  ❌ [共用 commonPool] 本只需 20ms 的轻任务被慢 IO 拖死，实际耗时=454 ms！
  ✅ [自定义隔离池 + 超时兜底] 聚合结果=[商品:AI手册 | 价格:¥99 | 默认热销兜底(超时触发)], 总耗时=261 ms（不受 commonPool 拥堵与 1500ms 慢下游拖累）
```

**📖 这份输出怎么读（逐字段白话翻译）**：
- 本机 12 核 CPU，`commonPool` 并行度只有 `11`；当 13 个 450ms 的慢 IO 任务挤进公共池后，原本只需 20ms 的轻任务被迫排到最后，暴涨到 **`454 ms`**（放大 22 倍！）；
- 使用 `bizPool` 隔离后，哪怕公共池已堵死且推荐下游故障卡顿 `1500ms`，整个聚合接口依然稳稳在 **`261 ms`** 返回带降级兜底的完整结果！

---

<a id="a3-8"></a>
## 八、实测避坑记录与 ⚠️ 线上高危红线

1. **⚠️ 实测真坑：`AtomicReference<Integer>` 传 `200` 引发 CAS 意外失败**：
   - Java 对 `Integer` 的自动装箱缓存仅覆盖 **`-128 ~ 127`**；如果写成 `ref.compareAndSet(100, 200); ref.compareAndSet(200, 100);`，两次装箱的 `200` 是堆里两个不同地址的 `new Integer(200)`，而 `AtomicReference` 底层用 **`==` 比较引用地址**，导致第二次 CAS 静默返回 `false`！整数累加务必用 **`AtomicInteger` / `LongAdder`**，不要用 `AtomicReference<Integer>`。
2. **⚠️ `CompletableFuture` 嵌套父子任务共用同一个小线程池会直接线程饥饿死锁**：
   - 若父任务占满了线程池全部 4 个核心线程，又在父任务内部阻塞 `.get()` 等待提交到**同一个线程池队列**里的子任务 → 父等子执行、子等父释放线程 = **线程池死锁！** 解决：父子任务拆分不同线程池，或改用非阻塞回调 `thenCompose` 串联。
3. **⚠️ `ThreadLocal` 严禁漏写 `finally { remove(); }`**，且切勿在 `parallelStream()` 或默认 `CompletableFuture` 中放任何网络/DB 阻塞 IO。
4. **⚠️ 严禁对 `ConcurrentHashMap` 做 `get + put` 非原子复合读写**，必须统一改用 `merge` / `compute` / `computeIfAbsent`。

---

<a id="a3-9"></a>
## 九、面试必答验收清单

> 对应 [00 · 高级后端进阶总纲与路线图](./00·进阶总纲与路线图.md#adv-a3) 的 A3 验收标准：

1. **手画/口述 AQS 抢锁与入队阻塞唤醒全过程？**
   - 详见 [4.1 节流程图](#a3-4-1)：`acquire(1)` 先调子类 `tryAcquire`（CAS 改 `volatile int state`）→ 失败则 `addWaiter` CAS 尾插 CLH 双向队列 → `acquireQueued` 检查前驱是否为 `head`（是则再抢一次，失败则将前驱状态置 `SIGNAL` 后调用 `LockSupport.park()` 挂起）→ 持锁线程 `release(1)` 将 `state` 归零后，调用 `LockSupport.unpark()` 唤醒队头后继节点继续竞争。
2. **`ThreadLocal` 为什么 Key 是弱引用而 Value 是强引用？不 `remove()` 在线程池里会出什么线上事故？**
   - 详见 [6.1 节引用链图解](#a3-6-1)：Key 弱引用是为了外部断开对 `ThreadLocal` 的强引用后允许 GC 回收 Key，防止 `ThreadLocal` 自身泄漏；Value 强引用是因为业务代码在调用链期间通常没有其他强引用指着 Value，若弱引用会被 Young GC 误杀导致 NPE。线程池线程复用且不销毁，不 `remove()` 会引发 **内存泄漏（陈旧 Entry 的 Value 永不回收）+ 跨请求串数据（用户 B 读到用户 A 身份的 P0 安全事故）**。
3. **`CompletableFuture` 不指定线程池有什么坑？**
   - 详见 [7.1 节](#a3-7-1)：默认共用全局 `ForkJoinPool.commonPool()`（并行度仅为 CPU 核数 - 1，且与 `parallelStream()` 共享），一旦放入慢 IO 阻塞任务会把全 JVM 其他异步逻辑一起拖死；正确做法是按业务域隔离独立有界线程池 + 配置 `orTimeout` 与 `exceptionally` 兜底，并防范父子任务共池导致的线程饥饿死锁。
4. **`synchronized` 锁升级路径及为什么 JDK 15+ 默认废弃偏向锁？**
   - 详见 [3.1 节状态机](#a3-3-1)：无锁 →（JDK 6~14 偏向锁）→ 轻量级锁（CAS 自旋）→ 重量级锁（ObjectMonitor 阻塞）；废弃原因：现代应用高并发多线程是常态，偏向锁的撤销需要全局安全点（STW）暂停线程，撤销成本反而大于收益。
5. **JDK 8 `ConcurrentHashMap` 如何实现高并发安全？为什么禁止 null 键值？**
   - 详见 [5.1 节](#a3-5-1)：空桶 CAS 无锁插入、冲突桶仅 `synchronized` 锁单个桶头节点、链表 ≥ 8 且数组 ≥ 64 转红黑树、扩容时遇到 `MOVED` 节点触发 `helpTransfer` 多线程协同搬运、`get` 靠 `volatile` 全程无锁；禁止 null 是为了消除并发下 `get(k) == null` 到底是“key 不存在”还是“value 为 null”的二义性。

---

<a id="a3-10"></a>
## 十、涉及文件索引

- **站内关联文档（直接点击）**：
  - [00 · 高级后端进阶总纲与路线图](./00·进阶总纲与路线图.md)
  - [J11 · 并发进阶——可见性、互斥与原子类](../Java基础实战/J11·并发进阶——可见性、互斥与原子类.md)
  - [J13 · 有界线程池与背压——拒绝策略与失败兜底](../Java基础实战/J13·有界线程池与背压——拒绝策略与失败兜底.md)
- **项目源码与实验台（本地 · 网页版双入口）**：
  - 本课 6 组并发底层实验台：[JucDeepDiveLab.java](../../example-java/JucDeepDiveLab.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/JucDeepDiveLab.java)
  - 裸跑实验场说明：[example-java/README.md](../../example-java/README.md) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/example-java/README.md)
  - 项目真实并发流式服务：[TaskProgressStreamService.java](../../backend/src/main/java/com/aiexplorer/researchagent/application/service/TaskProgressStreamService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/application/service/TaskProgressStreamService.java)

---

<a id="a3-11"></a>
## 十一、常见疑问与问答记录（Q&A）

<a id="a3-qa-1"></a>
### Q1：CAS 到底是什么？底层凭什么保证原子性？它和锁有什么区别？

**提问背景**：在阅读 `synchronized` 轻量级锁、AQS 抢锁以及 `ConcurrentHashMap` 空桶插入时频繁看到 **CAS**，希望从零讲透它是什么、硬件底层怎么实现以及和传统锁的区别。

**1. 一句话定义**：
**CAS = Compare And Swap（比较并交换）**，是 Java 实现 **“不加重量级锁也能保证多线程安全修改共享变量”** 的核心机制（俗称**乐观锁 / 无锁编程**）。

**2. 前端 / Git 类比**：
- **悲观锁（`synchronized`）**：像上公厕反锁门——只要我进去了，外面所有线程必须挂起排队干等，线程切换（用户态 ↔ 内核态）开销大；
- **乐观锁（CAS）**：像 **`git push`**（或数据库乐观锁 `UPDATE ... WHERE version = 1`）——不锁门，先假设没人跟我撞车；真正提交修改的那一瞬间原子核对：“现在内存里的真实值还是我之前读到的旧值 `A` 吗？”
  - ✅ 还是 `A`：没人动过，直接替换成新值 `B` 并返回 `true`；
  - ❌ 已经被别人改了：放弃覆盖并返回 `false`，重新读最新值再重试（即 **CAS 自旋**）。

**3. 最小核心代码示例（`AtomicInteger.incrementAndGet()` 底层思路）**：
```java
// CAS(内存地址 V, 预期旧值 A, 目标新值 B)
int oldVal;
do {
    oldVal = this.value;                      // ① 读取当前最新值（例如 10）
} while (!compareAndSet(oldVal, oldVal + 1)); // ② 原子核对并交换：还是 10 就改成 11，被改过则自旋重试
```

**4. 底层凭什么保证“先比较、再交换”不被打断？**
靠的不是 Java 语法，而是 **CPU 硬件级单条原子指令**：Java 通过 `Unsafe` / `VarHandle` 调用 JVM 本地方法，在 x86 架构下编译为单条带前缀的汇编指令 **`LOCK CMPXCHG`**。`LOCK` 前缀会锁住对应变量的 CPU 缓存行（缓存锁），从硬件层面保证“读-比-写”一步完成、不可分割。

**5. CAS 在 JUC 中的统治地位与三大固有缺点**：
- **处处是 CAS**：`Atomic*` / `LongAdder` 原子类、`synchronized` 轻量级锁抢 Mark Word、AQS 修改 `state` 与尾插 CLH 队列、`ConcurrentHashMap` 空桶无锁插入全部建立在 CAS 之上；
- **⚠️ 三大缺点（面试必答）**：
  1. **ABA 问题**（值 `100→200→100` 逃过值比对）→ 用 **`AtomicStampedReference`** 加版本号解决（见 [3.2 节实验 2](#a3-3-2)）；
  2. **高竞争下自旋空转烧 CPU** → 高并发计数改用 **`LongAdder`**（分段热点 Cell 数组），强互斥场景改用阻塞锁；
  3. **仅支持单个变量原子更新** → 多字段联动需封装成不可变对象交由 `AtomicReference` 或直接加锁。
