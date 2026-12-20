---
trigger: always_on
---

# 文档沉淀规范：命令与配置统一归档至 `docs/命令与配置速查/`

1. **统一入口**：后续在项目中新增或补充任何**基础设施/中间件命令行参数拆解**（如 Linux、SSH、Docker/Compose、K8s/kubectl、Helm、Redis、Kafka、PostgreSQL、MySQL、Nginx、Arthas、Git/Maven 等）或**核心配置文件逐行精读**（如 `Dockerfile`、`docker-compose.yml`、`nginx.conf`、K8s YAML 等），必须统一沉淀到 `docs/命令与配置速查/` 对应编号子文档中，并同步更新 `docs/命令与配置速查/00·总索引.md`。
2. **教程与参考分离**：原理课程、实战需求（`docs/实战需求/`）、复盘笔记（`docs/服务架构/`）中若涉及命令或配置细节，只需保留上下文必要片段，并通过相对链接指向 `docs/命令与配置速查/` 对应文档，避免在长文里重复堆砌命令字典。
3. **项目可执行性 & 安全标注**：命令示例优先基于本项目真实容器名（`research-postgres`、`research-redis`、`research-kafka`）给出可直接复制执行的写法；涉及线上高危命令（如 `KEYS *`、`FLUSHALL`、`docker compose down -v`、`rm -rf` 等）必须用 `⚠️` 明确标注风险。
