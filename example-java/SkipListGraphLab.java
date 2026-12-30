import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Random;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 数据结构 09 课配套实验：零依赖「可视化跳表 + 并发吞吐对决 + DAG 拓扑排序与环检测」实验台。
 *
 * <p>包含三个核心实验（默认运行 {@code all}，也可传 {@code skiplist} / {@code bench} / {@code dag} 单跑）：</p>
 * <ol>
 *   <li><b>skiplist（可视化跳表）</b>：用与 Redis 相同的 {@code p = 0.25} 抛硬币随机层高策略构建跳表，
 *       打印 L3→L0 多层“高铁/快车/普通车”索引图，并一步步演示查找节点时的跳步路径与比较次数；</li>
 *   <li><b>bench（并发有序 Map 对决）</b>：8 线程高并发混合读写，实测对比
 *       {@link ConcurrentSkipListMap}（跳表无锁 CAS）vs {@code Collections.synchronizedSortedMap(new TreeMap<>())}（红黑树粗锁）；</li>
 *   <li><b>dag（后端图算法实战）</b>：用 Kahn 算法对微服务/Spring 模块依赖图做拓扑排序，
 *       再故意注入一条循环依赖边演示如何秒级检测出死环。</li>
 * </ol>
 *
 * <p>运行方式（Windows PowerShell 5.1）：</p>
 * <pre>
 * cd d:\project\lcc-github\ai-agent-explorer\example-java
 * javac -encoding utf-8 SkipListGraphLab.java
 * java SkipListGraphLab all
 * </pre>
 */
public class SkipListGraphLab {

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0].toLowerCase() : "all";
        switch (mode) {
            case "skiplist" -> runVisualSkipList();
            case "bench" -> runConcurrentBenchmark();
            case "dag" -> runDagTopologicalSort();
            case "all" -> {
                runVisualSkipList();
                runConcurrentBenchmark();
                runDagTopologicalSort();
            }
            default -> System.out.println("用法: java SkipListGraphLab [skiplist|bench|dag|all]");
        }
    }

    // =========================================================================
    // 实验 1：手写极简可视化跳表（固定种子保证每次清晰展示 4 层高铁/快车结构）
    // =========================================================================

    static class MiniSkipList {
        private static final int MAX_LEVEL = 6;
        /** 与 Redis zskiplist 相同的晋升概率 p = 0.25（每高一层节点数约缩减为 1/4） */
        private static final double PROMOTE_P = 0.25;

        private final Node head = new Node(Integer.MIN_VALUE, MAX_LEVEL);
        private int currentMaxLevel = 1;
        private final Random random = new Random(20261230L);

        static class Node {
            final int key;
            final Node[] forward;

            Node(int key, int level) {
                this.key = key;
                this.forward = new Node[level];
            }
        }

        private int randomLevel() {
            int level = 1;
            while (level < MAX_LEVEL && random.nextDouble() < PROMOTE_P) {
                level++;
            }
            return level;
        }

        void insert(int key) {
            Node[] update = new Node[MAX_LEVEL];
            Node curr = head;
            // 从最高层一路向右找前驱，走不动就切到下一层，同时记下每层需要改指针的前驱节点 update[lvl]
            for (int lvl = currentMaxLevel - 1; lvl >= 0; lvl--) {
                while (curr.forward[lvl] != null && curr.forward[lvl].key < key) {
                    curr = curr.forward[lvl];
                }
                update[lvl] = curr;
            }
            curr = curr.forward[0];
            if (curr != null && curr.key == key) {
                return; // 已存在则忽略
            }

            int newLevel = randomLevel();
            if (newLevel > currentMaxLevel) {
                for (int lvl = currentMaxLevel; lvl < newLevel; lvl++) {
                    update[lvl] = head;
                }
                currentMaxLevel = newLevel;
            }
            Node newNode = new Node(key, newLevel);
            // 只改局部每层前驱的 forward 指针，无需像红黑树那样整棵树左旋/右旋/变色！
            for (int lvl = 0; lvl < newLevel; lvl++) {
                newNode.forward[lvl] = update[lvl].forward[lvl];
                update[lvl].forward[lvl] = newNode;
            }
        }

        boolean searchWithTrace(int target) {
            Node curr = head;
            int comparisons = 0;
            StringBuilder trace = new StringBuilder();
            for (int lvl = currentMaxLevel - 1; lvl >= 0; lvl--) {
                while (curr.forward[lvl] != null && curr.forward[lvl].key < target) {
                    comparisons++;
                    curr = curr.forward[lvl];
                    trace.append(String.format("L%d->[%d] ", lvl, curr.key));
                }
                if (curr.forward[lvl] != null) {
                    comparisons++;
                }
                if (lvl > 0) {
                    trace.append(String.format("(切L%d) ", lvl - 1));
                }
            }
            Node candidate = curr.forward[0];
            boolean found = candidate != null && candidate.key == target;
            System.out.printf("  查找 target=%2d | 结果=%s | 比较次数=%2d | 跳步轨迹: %s-> %s%n",
                    target, found ? "命中" : "未命中", comparisons,
                    trace, found ? ("HIT[" + candidate.key + "]") : "MISS");
            return found;
        }

        void printLayers() {
            // 先收集 L0 所有元素用于列对齐展示
            List<Integer> allKeys = new ArrayList<>();
            for (Node p = head.forward[0]; p != null; p = p.forward[0]) {
                allKeys.add(p.key);
            }
            for (int lvl = currentMaxLevel - 1; lvl >= 0; lvl--) {
                StringBuilder row = new StringBuilder(String.format("  L%d | HEAD", lvl));
                Node p = head.forward[lvl];
                for (int k : allKeys) {
                    if (p != null && p.key == k) {
                        row.append(String.format(" -> %2d", k));
                        p = p.forward[lvl];
                    } else {
                        row.append(" ------");
                    }
                }
                row.append(" -> NIL");
                System.out.println(row);
            }
        }
    }

    private static void runVisualSkipList() {
        System.out.println("======================================================================");
        System.out.println("[实验 1] 手写可视化跳表（p=0.25 抛硬币随机层高 + 电梯跳步轨迹）");
        System.out.println("======================================================================");
        MiniSkipList skipList = new MiniSkipList();
        int[] data = {1, 3, 5, 7, 9, 11, 13, 15, 17, 19, 21, 23, 25, 27, 29, 31};
        for (int v : data) {
            skipList.insert(v);
        }
        System.out.println("插入 16 个有序节点后的多层索引结构（L0=站站停普通车，高层=跨站高铁）：");
        skipList.printLayers();
        System.out.println("\n对比查找路径（若用普通单链表找 29 需要逐个扫描 15 次）：");
        skipList.searchWithTrace(29);
        skipList.searchWithTrace(13);
        skipList.searchWithTrace(20);
    }

    // =========================================================================
    // 实验 2：并发吞吐硬核对决（ConcurrentSkipListMap 无锁跳表 vs 加锁 TreeMap 红黑树）
    // =========================================================================

    private static void runConcurrentBenchmark() throws Exception {
        System.out.println("\n======================================================================");
        System.out.println("[实验 2] 8 线程并发混合读写对决：跳表无锁 CAS vs 红黑树全局粗锁");
        System.out.println("======================================================================");
        int threads = 8;
        int opsPerThread = 25_000; // 共 20 万次混合操作（60% 读 / 20% 范围扫 / 20% 写）

        // 预热
        benchmarkSortedMap(new ConcurrentSkipListMap<>(), 4, 5_000);
        benchmarkSortedMap(Collections.synchronizedSortedMap(new TreeMap<>()), 4, 5_000);

        long skipMs = benchmarkSortedMap(new ConcurrentSkipListMap<>(), threads, opsPerThread);
        long treeMs = benchmarkSortedMap(Collections.synchronizedSortedMap(new TreeMap<>()), threads, opsPerThread);

        double speedup = treeMs / Math.max(1.0, (double) skipMs);
        System.out.printf("  总操作数 = %,d（%d 线程并发，含 60%% get + 20%% subMap 范围查询 + 20%% put）%n",
                threads * opsPerThread, threads);
        System.out.printf("  1) ConcurrentSkipListMap（跳表 + 无锁 CAS）      : %4d ms%n", skipMs);
        System.out.printf("  2) synchronizedSortedMap(TreeMap)（红黑树粗锁）  : %4d ms%n", treeMs);
        System.out.printf("  结论：跳表并发吞吐约为加锁红黑树的 %.2f 倍（红黑树旋转重平衡需全局锁，跳表只需局部 CAS）！%n", speedup);
    }

    private static long benchmarkSortedMap(SortedMap<Integer, Integer> map, int threads, int opsPerThread)
            throws Exception {
        for (int i = 0; i < 4000; i++) {
            map.put(i, i);
        }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                try {
                    startGate.await();
                    ThreadLocalRandom rnd = ThreadLocalRandom.current();
                    for (int i = 0; i < opsPerThread; i++) {
                        int key = rnd.nextInt(8000);
                        int dice = rnd.nextInt(10);
                        if (dice < 6) {
                            map.get(key);
                        } else if (dice < 8) {
                            // 模拟排行榜/区间分页范围遍历
                            int end = Math.min(8000, key + 20);
                            if (map instanceof ConcurrentSkipListMap<Integer, Integer> cslm) {
                                int cnt = 0;
                                for (Integer ignored : cslm.subMap(key, end).values()) {
                                    cnt++;
                                }
                                if (cnt < 0) {
                                    System.out.print("");
                                }
                            } else {
                                synchronized (map) {
                                    int cnt = 0;
                                    for (Integer ignored : map.subMap(key, end).values()) {
                                        cnt++;
                                    }
                                    if (cnt < 0) {
                                        System.out.print("");
                                    }
                                }
                            }
                        } else {
                            map.put(key, i);
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneGate.countDown();
                }
            });
        }
        long start = System.nanoTime();
        startGate.countDown();
        doneGate.await();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        pool.shutdownNow();
        return elapsedMs;
    }

    // =========================================================================
    // 实验 3：后端实用图 —— DAG 依赖拓扑排序（Kahn 入度队列 BFS）与循环依赖环检测
    // =========================================================================

    private static void runDagTopologicalSort() {
        System.out.println("\n======================================================================");
        System.out.println("[实验 3] 后端图实战：模块依赖 DAG 拓扑排序（Kahn 算法）与循环依赖检测");
        System.out.println("======================================================================");

        // 场景 A：正常的后端启动/构建依赖图（A -> B 表示 B 依赖 A，必须先启动 A 再启动 B）
        Map<String, List<String>> normalGraph = new LinkedHashMap<>();
        addEdge(normalGraph, "postgres", "flyway");
        addEdge(normalGraph, "flyway", "mybatis");
        addEdge(normalGraph, "mybatis", "service");
        addEdge(normalGraph, "redis", "cache");
        addEdge(normalGraph, "cache", "service");
        addEdge(normalGraph, "service", "controller");
        addEdge(normalGraph, "security", "controller");

        System.out.println("场景 A（正常无环 DAG 依赖图）：");
        kahnTopoSort(normalGraph);

        // 场景 B：故意制造循环依赖（controller -> flyway 形成闭环！）
        Map<String, List<String>> cyclicGraph = new LinkedHashMap<>();
        normalGraph.forEach((k, v) -> cyclicGraph.put(k, new ArrayList<>(v)));
        addEdge(cyclicGraph, "controller", "flyway");

        System.out.println("\n场景 B（故意注入循环依赖边 controller -> flyway）：");
        kahnTopoSort(cyclicGraph);
    }

    private static void addEdge(Map<String, List<String>> adj, String from, String to) {
        adj.computeIfAbsent(from, k -> new ArrayList<>()).add(to);
        adj.computeIfAbsent(to, k -> new ArrayList<>());
    }

    /** Kahn 拓扑排序：不断把入度为 0 的节点出队；若最终出队节点数 < 总节点数，必存在循环依赖环！ */
    private static void kahnTopoSort(Map<String, List<String>> adj) {
        Map<String, Integer> inDegree = new HashMap<>();
        for (String node : adj.keySet()) {
            inDegree.put(node, 0);
        }
        for (List<String> neighbors : adj.values()) {
            for (String next : neighbors) {
                inDegree.merge(next, 1, Integer::sum);
            }
        }

        Queue<String> queue = new ArrayDeque<>();
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                queue.offer(entry.getKey());
            }
        }

        List<String> order = new ArrayList<>();
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            order.add(cur);
            for (String next : adj.getOrDefault(cur, List.of())) {
                int remain = inDegree.merge(next, -1, Integer::sum);
                if (remain == 0) {
                    queue.offer(next);
                }
            }
        }

        if (order.size() == adj.size()) {
            System.out.println("  ✅ 无环校验通过！合法启动/编译拓扑序：" + String.join(" -> ", order));
        } else {
            List<String> stuck = inDegree.entrySet().stream()
                    .filter(e -> e.getValue() > 0)
                    .map(Map.Entry::getKey)
                    .toList();
            System.out.println("  ❌ 检测到循环依赖死环！已排节点=" + order
                    + " | 卡死在环内的节点（入度永不为 0）=" + stuck);
        }
    }
}
