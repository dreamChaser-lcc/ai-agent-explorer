# 05 · Kafka 命令与排障速查

> **定位**：Kafka CLI（`kafka-topics.sh` / `kafka-console-producer.sh` / `kafka-console-consumer.sh` / `kafka-consumer-groups.sh`）高频参数逐个拆解，全部基于本项目 `research-kafka`（`apache/kafka:3.9.0` KRaft 单节点）可直接复制执行。
> **返回总览**：[00 · 命令与配置速查总索引](./00·总索引.md) ｜ **关联课程**：[L6·事件与MQ](../实战需求/L6·事件与MQ.md) / [MQ消息队列实战](../MQ消息队列实战/00·课程总纲.md)

---

## 目录

- [一、先看可视化 vs CLI 的分工](#kafka-1)
- [二、Topic 管理（创建 / 列表 / 分区详情 / 删除）](#kafka-2)
- [三、生产者与消费者命令行调试（发消息 / 看消息）](#kafka-3)
- [四、消费组与积压排查（LAG / 重置 Offset）](#kafka-4)
- [五、死信队列（DLT）专项排查](#kafka-5)

---

<a id="kafka-1"></a>
## 一、先看可视化 vs CLI 的分工

- **日常开发看 JSON 消息、分区分布、消费组 Lag**：直接打开本项目 **Kafka UI**（`http://localhost:8090`，由 `.\start-dev-docker.ps1` 自动拉起）。
- **脚本自动化、无 UI 的服务器排障、重置消费位点**：使用容器内 `/opt/kafka/bin/` 下的官方 CLI 脚本。

> **参数说明**：以下命令均在宿主机 PowerShell / Bash 中通过 `docker exec` 调用容器内脚本；容器内 Kafka 地址为 `localhost:9092`。

---

<a id="kafka-2"></a>
## 二、Topic 管理（创建 / 列表 / 分区详情 / 删除）

```bash
# 1. 列出所有 Topic
docker exec research-kafka /opt/kafka/bin/kafka-topics.sh \
  --bootstrap-server localhost:9092 \
  --list

# 2. 查看某个 Topic 的详细结构（分区数、副本因子、Leader、ISR 同步副本）
docker exec research-kafka /opt/kafka/bin/kafka-topics.sh \
  --bootstrap-server localhost:9092 \
  --describe --topic l1.tag.events

# 3. 手动创建 Topic（指定 3 分区、1 副本）
docker exec research-kafka /opt/kafka/bin/kafka-topics.sh \
  --bootstrap-server localhost:9092 \
  --create --topic demo.topic \
  --partitions 3 --replication-factor 1

# 4. 扩容分区数（⚠️ 分区只能增加，不能减少！）
docker exec research-kafka /opt/kafka/bin/kafka-topics.sh \
  --bootstrap-server localhost:9092 \
  --alter --topic demo.topic --partitions 6

# 5. 删除 Topic
docker exec research-kafka /opt/kafka/bin/kafka-topics.sh \
  --bootstrap-server localhost:9092 \
  --delete --topic demo.topic
```

---

<a id="kafka-3"></a>
## 三、生产者与消费者命令行调试（发消息 / 看消息）

```bash
# 1. 从头读取 Topic 里的所有历史消息（带分区、Offset、Key 打印，查数据最常用）
docker exec research-kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 \
  --topic l1.tag.events \
  --from-beginning \
  --property print.partition=true \
  --property print.offset=true \
  --property print.key=true \
  --property print.timestamp=true

# 2. 只看最新 10 条（不挂起，读完自动退出）
docker exec research-kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 \
  --topic l1.tag.events \
  --from-beginning --max-messages 10 --timeout-ms 5000

# 3. 命令行手动发一条带 Key 的测试消息（回车发送，Ctrl+C 退出）
docker exec -it research-kafka /opt/kafka/bin/kafka-console-producer.sh \
  --bootstrap-server localhost:9092 \
  --topic l1.tag.events \
  --property parse.key=true \
  --property key.separator=:
# 输入示例：tag-1:{"eventId":"evt-001","action":"CREATED"}
```

**高频参数速记**：
- `--from-beginning`：从最早未过期的消息开始读（不加则只读启动之后新来的消息）；
- `--max-messages N`：读够 N 条就自动退出，避免一直阻塞；
- `print.partition / print.offset / print.key`：排障必开，能一眼看出消息落在哪个分区、Offset 是多少、分区 Key 对不对。

---

<a id="kafka-4"></a>
## 四、消费组与积压排查（LAG / 重置 Offset）

```bash
# 1. 列出所有消费组
docker exec research-kafka /opt/kafka/bin/kafka-consumer-groups.sh \
  --bootstrap-server localhost:9092 \
  --list

# 2. 查看某个消费组的消费进度与积压量（线上排障最高频命令！）
docker exec research-kafka /opt/kafka/bin/kafka-consumer-groups.sh \
  --bootstrap-server localhost:9092 \
  --describe --group l1-tag-event-group
```

**输出关键列解读**：
| 列名 | 含义 | 排查关注点 |
|---|---|---|
| `PARTITION` | 分区编号 | 是否所有分区都有消费者认领 |
| `CURRENT-OFFSET` | 当前已提交消费到哪一条 | 是否在往前走（不走说明卡死或消费者下线） |
| `LOG-END-OFFSET` | 该分区最新消息位置（LEO） | 生产端是否在持续写入 |
| **`LAG`** | **`LEO - CURRENT-OFFSET`（积压条数）** | **核心指标！持续上涨说明消费速度跟不上或消费异常** |
| `CONSUMER-ID / HOST` | 当前消费该分区的实例 | 为空表示没有活跃消费者 |

```bash
# 3. 重置消费位点（⚠️ 必须先停掉该消费组下的所有消费者实例！）
#    --dry-run 先演练不真改；确认无误后换成 --execute
docker exec research-kafka /opt/kafka/bin/kafka-consumer-groups.sh \
  --bootstrap-server localhost:9092 \
  --group l1-tag-event-group \
  --topic l1.tag.events \
  --reset-offsets --to-earliest --dry-run
#   可选重置目标：
#     --to-earliest               回退到最早（全量重放）
#     --to-latest                 直接跳到最新（跳过积压垃圾消息）
#     --to-offset 100             精准跳到指定 offset
#     --to-datetime 2026-12-20T10:00:00.000  按时间点回放
```

---

<a id="kafka-5"></a>
## 五、死信队列（DLT）专项排查

本项目 L6 中，消费重试全部失败的消息会自动路由到死信 Topic（如 `l1.tag.events-dlt`）：

```bash
# 查看死信队列中的失败消息（含异常头信息）
docker exec research-kafka /opt/kafka/bin/kafka-console-consumer.sh \
  --bootstrap-server localhost:9092 \
  --topic l1.tag.events-dlt \
  --from-beginning \
  --property print.headers=true \
  --property print.key=true \
  --property print.offset=true
```

> `print.headers=true` 会打印 Spring Kafka 自动写入的 `kafka_dlt-exception-message` 和 `kafka_dlt-exception-stacktrace`，一眼就能看出这条消息当年为什么进了死信队列。
