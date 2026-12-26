# 15 · Elasticsearch 命令与 DSL 速查

> **定位**：Elasticsearch 8.x 集群与索引运维 REST API、`_analyze` 分词诊断、Mapping 建模、`_bulk` 批量写入格式，以及 `bool` / `highlight` / `aggs` / `search_after` 深度检索 DSL 速查词典（全部附带 Windows PowerShell 5.1 可直接执行的 `curl.exe` 示例）。
> **返回总览**：[00 · 开发速查手册总索引](./00·总索引.md) ｜ **关联课程**：[A6 · Elasticsearch 深度搜索与双写同步实战](../高级后端进阶/A6·Elasticsearch深度搜索与双写同步实战.md) / [E1 · ES 倒排索引入门](../Elastic搜索引擎实战/E1·ES是什么与倒排索引.md)

---

## 目录

- [一、集群与索引运维高频 REST API 速查表](#es-1)
- [二、文档 CRUD、`_bulk` NDJSON 与 `_analyze` 分词诊断](#es-2)
- [三、深度查询 DSL 全家桶（`bool` / `highlight` / `aggs` / `search_after`）](#es-3)
- [四、最小综合 DSL 模板（直接复制可用）](#es-4)
- [五、⚠️ Elasticsearch 生产六大高危红线](#es-5)

---

<a id="es-1"></a>
## 一、集群与索引运维高频 REST API 速查表

> 启动本项目 ES 8 容器：`cd backend/docker; docker compose --profile search up -d elasticsearch`（本地端口 `9200`；Windows 下统一用 `curl.exe --noproxy "*"` 避开代理与别名坑）。

| REST 端点 | HTTP 方法 | 作用与简明示例 | 关键关注指标 / 注意事项 |
|---|---|---|---|
| `/` | `GET` | 查看节点版本、Lucene 版本与集群名 | 确认 `version.number`（本项目为 `8.15.3`） |
| `/_cluster/health?pretty` | `GET` | 查看集群健康红绿灯与分片统计 | `green`=全健康；`yellow`=主分片全在但副本未分配（单节点常见）；`red`=有主分片丢失（⚠️ P0 告警） |
| `/_cat/indices?v` | `GET` | 表格化列出所有索引、文档数、删除数与磁盘体积 | 重点看 `docs.count`、`docs.deleted`（过高说明碎片多）、`store.size` |
| `/_cat/shards?v` | `GET` | 查看每个分片的主/副状态、所在节点与文档数 | 排查 `UNASSIGNED` 未分配分片与数据倾斜 |
| `/{index}/_mapping?pretty` | `GET` | 查看索引字段类型映射与 `dynamic` 策略 | 核对 `text`/`keyword` 与是否设了 `dynamic: strict` |
| `/{index}/_settings?pretty` | `GET` | 查看分片数、副本数与 `refresh_interval` | `number_of_shards` 建好后不可直接改 |
| `/{index}/_count` | `GET` | 精确统计索引总文档数 | 排查双写同步对账差异时最常用 |
| `/{index}/_refresh` | `POST` | 手动触发一次刷新（让 Buffer 立刻可见） | ⚠️ 仅限本地调试，线上切勿高频调用 |
| `/_aliases` | `POST` | 原子切换索引别名（零停机重建索引核心武器） | `remove` 老索引 + `add` 新索引在同一次请求里原子切换 |

```powershell
# 一键检查集群状态与所有索引列表（PowerShell 5.1）
curl.exe -s --noproxy "*" "http://127.0.0.1:9200/_cluster/health?pretty"
curl.exe -s --noproxy "*" "http://127.0.0.1:9200/_cat/indices?v"
curl.exe -s --noproxy "*" "http://127.0.0.1:9200/research_tags/_mapping?pretty"
```

---

<a id="es-2"></a>
## 二、文档 CRUD、`_bulk` NDJSON 与 `_analyze` 分词诊断

| 操作 | 方法与路径 | 核心语义与幂等说明 |
|---|---|---|
| **指定 ID 幂等写入/全量覆盖** | `PUT /{index}/_doc/{id}` | **双写同步首选**：用业务主键作为 `_id`，重复执行天然幂等 |
| **局部字段更新** | `POST /{index}/_update/{id}` | 请求体包在 `{"doc": {...}}` 中，只改指定字段 |
| **按 ID 精确读取** | `GET /{index}/_doc/{id}` | 直接按 `_id` 路由到单个分片，实时可读（不依赖 `refresh`！） |
| **按 ID 删除** | `DELETE /{index}/_doc/{id}` | 逻辑打标 `.del`，段合并时物理清理；不存在返 404 |
| **批量写入（`_bulk`）** | `POST /_bulk` | `Content-Type: application/x-ndjson`；**严格两行一条（元信息行 + 文档行），末尾必须换行 `\n`** |
| **分词器诊断（`_analyze`）** | `POST /_analyze` | 传入 `analyzer` + `text`，实时查看切出的 `token`、`offset`、`position` |

```powershell
# 1. 分词诊断（对比 standard / whitespace / keyword / 安装插件后的 ik_max_word）
'{"analyzer":"standard","text":"Elasticsearch 倒排索引"}' | curl.exe -s --noproxy "*" -X POST "http://127.0.0.1:9200/_analyze?pretty" -H "Content-Type: application/json" --data-binary "@-"

# 2. _bulk 批量导入标准 NDJSON 格式示例（注意每一行不能折行美化，末尾必须留空行）
# {"index":{"_index":"research_tags","_id":"1"}}
# {"id":"1","name":"ES实战","status":"ACTIVE"}
# {"delete":{"_index":"research_tags","_id":"2"}}
```
> 项目真代码实现：[ElasticsearchTagClient.java](../../backend/src/main/java/com/aiexplorer/researchagent/infrastructure/search/ElasticsearchTagClient.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/src/main/java/com/aiexplorer/researchagent/infrastructure/search/ElasticsearchTagClient.java)

---

<a id="es-3"></a>
## 三、深度查询 DSL 全家桶（`bool` / `highlight` / `aggs` / `search_after`）

| DSL 子句 | 所属阶段 / 算分？ | 作用与简明示例 | 避坑提醒 |
|---|---|---|---|
| `match` | Query（算 BM25） | 对输入词先分词再匹配 `text` 字段 | 不要拿 `match` 去搜 `keyword`（虽不报错但语义错位） |
| `multi_match` | Query（算 BM25） | 一词同时搜多字段并加权：`fields: ["name^2", "description"]` | `^2` 表示 `name` 命中分值权重翻倍 |
| `term` / `terms` | Filter/Query | **不分词精确匹配**单值 / 多值列表（类似 SQL `=` / `IN`） | ⚠️ 对 `text` 字段做 `term` 精确查必须查子字段 **`name.keyword`**！ |
| `range` | Filter | 范围过滤：`gte` / `gt` / `lte` / `lt`（数值或日期） | 放进 `bool.filter` 自动走位图缓存 |
| `bool.must` | Query（算分） | 逻辑 **AND**，参与相关性打分 | 仅放全文关键词搜索 |
| `bool.filter` | Filter（**不算分+缓存**） | 逻辑 **AND**，走 Roaring Bitmap 缓存极快 | **所有精确条件（状态/租户/时间范围）一律放 `filter`！** |
| `bool.should` | Query | 逻辑 **OR**；与 `must`/`filter` 共存时需配 `minimum_should_match: 1` 才强制至少中一条 | 漏配 `minimum_should_match` 是高频大坑！ |
| `bool.must_not` | Filter（不算分） | 逻辑 **NOT** 排除 | 不算分可缓存 |
| `highlight` | 展示层 | 给命中词包裹 `<mark>...</mark>` 或 `<em>` 高亮标签 | 默认高亮字段需与查询字段一致 |
| `aggs` | 统计分析 | 桶聚合（`terms`/`date_histogram`）与指标聚合（`avg`/`sum`/`cardinality`） | 仅做聚合不需明细时设 `"size": 0` 省流量 |
| `search_after` | 深分页游标 | 传入上一页最后一条的 `sort` 数组 `[ts, id]` 继续往后翻 | 必须配唯一字段（如 `id`）作为 `sort` 末尾打破并列 |

---

<a id="es-4"></a>
## 四、最小综合 DSL 模板（直接复制可用）

```json
POST /research_tags/_search
{
  "size": 10,
  "track_total_hits": true,
  "query": {
    "bool": {
      "must": [
        { "multi_match": { "query": "倒排索引", "fields": ["name^2", "description"] } }
      ],
      "filter": [
        { "term": { "status": "ACTIVE" } }
      ]
    }
  },
  "sort": [
    { "createTime": { "order": "desc", "missing": "_last" } },
    { "id": { "order": "asc" } }
  ],
  "highlight": {
    "pre_tags": ["<mark>"],
    "post_tags": ["</mark>"],
    "fields": { "name": {}, "description": {} }
  },
  "aggs": {
    "by_status": { "terms": { "field": "status", "size": 10 } }
  }
}
```
> 翻下一页时，只需在顶层追加 `"search_after": [上一页最后一条的createTime毫秒值, "上一页最后一条的id"]`，同时把 `from` 去掉（或设为 `0`）。

---

<a id="es-5"></a>
## 五、⚠️ Elasticsearch 生产六大高危红线

1. **⚠️ 严禁生产裸露 9200 端口且关闭认证**：本地学习设了 `xpack.security.enabled=false`，线上必须开启 HTTPS + 账号权限隔离 + 内网防火墙，防止全库被勒索清空。
2. **⚠️ 严禁使用 `from + size` 深分页超过 10,000**：协调节点会拉取 `分片数 × (from + size)` 条文档进堆内存重排引发 OOM；深分页统一改用 **`search_after`**（或导出大数据集用 `PIT + search_after`）。
3. **⚠️ 严禁放任默认 `dynamic: true` 写入动态随机 Key**：会引发 **Mapping Explosion（字段爆炸）** 拖垮整个集群元数据同步；业务索引应显式声明 Mapping 并设 `dynamic: "strict"` 或 `"false"`。
4. **⚠️ 严禁高并发写请求带 `?refresh=true`**：会疯狂产生碎片 Segment 打爆磁盘与 GC；默认交给 1 秒定时刷新（大批量导数时甚至可临时调大 `refresh_interval` 至 `30s` 提速数倍）。
5. **⚠️ 严禁 `DELETE /*` 或通配符删索引**：线上务必在 `elasticsearch.yml` 开启 `action.destructive_requires_name: true`，禁止通配符误删全部业务索引！
6. **⚠️ 检查 `_bulk` 响应绝不能只看 HTTP 200**：Bulk 只要请求格式合法就返回 HTTP 200，内部个别文档写失败（如字段类型冲突）体现在 JSON 的 `"errors": true` 与 `items[].index.error` 里，消费端务必显式校验。
