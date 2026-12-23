# AGENTS.md

本项目级多 Agent 通用协作指引（兼容 Antigravity、Codex、Cursor、CodeBuddy、Trae、Claude Code 等支持开放标准的 AI Agent）。

## 1. 项目概览
- **AI Agent Explorer**：全栈 AI Research Agent 学习与工程实战仓库（Spring Boot 3.5 + Java 21 + MyBatis/JPA + PostgreSQL + Redis + Kafka + Nacos + Spring Security 6 + Next.js 14 + VitePress 知识库）。
- 本地真实开发栈一键启动：`backend/start-dev-docker.ps1`（`dev-docker` profile，直连本地 Docker 中间件栈）。

## 2. 编码与工程铁律
- **语言**：代码注释与文档统一使用**简体中文**（专有名词、标识符、文件路径可保留英文）。
- **持久化偏好**：新业务域默认使用 **MyBatis（纯 POJO + `@Mapper` + XML SQL）**，遵循 `l1Tag` 与 `security` 包结构约定。
- **API 文档**：对外暴露的 HTTP 边界（Controller / Request DTO / Response VO）统一补齐 SpringDoc OpenAPI 3 注解（`@Tag` / `@Operation` / `@ApiResponses` / `@Parameter` / `@Schema` / `@SecurityRequirement`）；内部 PO / Service / Mapper 不加。
- **注释与文档保护**：未经用户明确确认，不得删除已有注释或存量文档内容。

## 3. 文档规范与跨 Agent Skills（强制）
- **文档统一规范 Skill（唯一真相源）**：`.agents/skills/project-docs-standard/SKILL.md`
  - 凡在 `docs/` 下新建、补充或重构任何课程讲义、速查手册或架构复盘，均须先读取并遵循该 Skill（当前版本见文件顶部与 Changelog）。
  - 凡新增/补充命令参数、配置文件精读、注解参数与示例、高频报错或通用 API 速查，均统一沉淀至 `docs/开发速查手册/` 并更新 `docs/开发速查手册/00·总索引.md`。
- **多 Agent 技能同步**：更新 `.agents/skills/` 下任何项目级 Skill 后，须递增版本号、更新 Changelog，并执行：
  ```powershell
  .\scripts\sync-agent-skills.ps1
  ```
  以同步至 `.codebuddy/skills/` 与 `.trae/skills/`（可用 `-Check` 校验三端一致性）。
- **规则进化与问答沉淀提醒**：每当用户提出新的文档编写规则或风格偏好时，Agent 须**主动确认**是否沉淀升级至 `project-docs-standard` Skill；对有价值的原理/排障追问，解答后主动确认是否详细记录到对应文档末尾的「常见疑问与问答记录（Q&A）」章节。
