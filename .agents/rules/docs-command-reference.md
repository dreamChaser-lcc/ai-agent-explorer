---
trigger: always_on
---

# 文档沉淀与规范约束（`docs/开发速查手册/` + `project-docs-standard`）

1. **写作前先读项目级文档规范 Skill**：凡在 `docs/` 下新建、补充或重构任何文档，必须遵循项目级 Skill `.agents/skills/project-docs-standard/SKILL.md`（统一顶部元信息、可点击 `## 目录` 与 `<a id="前缀-N"></a>` 锚点、3 套分场景模板、前端友好类比、真实 Docker 自测流程、涉及文件双链接索引）。
2. **统一速查中心（教程与参考分离）**：后续新增或补充任何**基础设施/中间件命令参数拆解**（Linux、SSH、Docker/Compose、K8s/kubectl、Helm、Redis、Kafka、PostgreSQL、MySQL、Nginx、Arthas、Git/Maven 等）、**核心配置文件逐行精读**、**Java/Spring 生态注解参数与示例**或**高频报错与通用 API 速查**，必须统一沉淀到 `docs/开发速查手册/` 对应编号分册，并同步更新 `docs/开发速查手册/00·总索引.md`。
3. **长文引用原则**：原理课程、实战需求（`docs/实战需求/`、`docs/高级后端进阶/`）与复盘笔记（`docs/服务架构/`）只保留上下文必要片段，并通过相对链接指向 `docs/开发速查手册/` 对应文档。
4. **项目可执行性 & 安全标注**：命令示例优先基于本项目真实容器名（`research-postgres`、`research-redis`、`research-kafka`）；涉及线上高危操作（如 `KEYS *`、`FLUSHALL`、`docker compose down -v`、`rm -rf` 等）必须用 `⚠️` 明确标注风险。
5. **多 Agent Skill 同步**：若迭代升级了 `.agents/skills/` 下的项目级 Skill，必须递增版本号、登记 Changelog，并执行 `.\scripts\sync-agent-skills.ps1` 同步至 `.codebuddy/skills/` 与 `.trae/skills/`。
