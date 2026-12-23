# CODEBUDDY.md

此文件为 CodeBuddy 提供项目上下文指引，AI 每次对话都会自动读取。

## 项目概述

AI Agent Explorer — 一个面向学习与工程实践的 AI Research Agent 全栈项目。MVP 已实现完整的研究任务流程：创建任务 → 生成研究计划并人工确认 → 按步骤执行（搜索、抓取、总结、引用提取、报告生成）→ 通过 SSE 实时推送进度 → 查看任务详情、时间线、事件日志与最终报告。

## 技术栈

### 前端
- Next.js 14（App Router）
- React 18
- TypeScript 5.6
- 原生 `fetch` + `EventSource`（未使用 axios）

### 后端
- Spring Boot 3.5
- Java 21
- Maven 3.9
- Spring Data JPA + Flyway
- LangChain4j
- H2（开发环境）/ PostgreSQL（生产环境）

## 项目结构

```
backend/src/main/java/com/aiexplorer/researchagent/
  api/                # 控制器、请求/响应 DTO
  application/service # 应用服务、任务编排、事件推送
  infrastructure/     # 配置、持久化、工具适配
  shared/             # 枚举、异常、共享定义

frontend/
  app/                # Next.js 页面
  lib/api.ts          # 前端 API 调用与 SSE 封装
```

## 常用命令

### 后端（dev 模式，使用 H2 内存数据库）
```powershell
cd backend
mvn spring-boot:run "-Dspring-boot.run.profiles=dev"
```

### 前端
```powershell
cd frontend
npm install
npm run dev
```

## 编码约定

- **语言**：代码注释和文档统一使用中文。
- **CSS 规范**：不使用行内样式。避免 `gap` 属性（webview 兼容性差）。优先复用已有样式类，没有则新建 class。
- **命名规范**：函数和变量使用多词大驼峰命名，避免单字母或单一单词，命名需语义明确。
- **注释保护**：未经明确确认，不得删除已有注释或文档内容。
- **组件化**：代码编写需具备组件化、模块化思想。

## 架构说明

- 后端采用类 DDD 分层架构：api → application → infrastructure → shared
- 任务编排流程：`ResearchTaskController` → `ResearchTaskCommandService` → `ResearchTaskOrchestrator` → `ResearchPlanningService` / `ResearchTaskControlService`
- SSE 进度推送：`TaskProgressStreamService`
- 事件日志：`TaskEventService`
- 报告生成：`ResearchReportAssemblyService`
- dev 配置（`application-dev.yml`）使用 H2 内存数据库（PostgreSQL 兼容模式），无需安装 PostgreSQL 即可本地开发
- dev 模式下 Flyway 禁用，通过 `schema-dev.sql` 初始化表结构

## OpenSpec

本项目使用 OpenSpec 进行规范驱动开发，可用斜杠命令：
- `/opsx:propose` — 提出新变更
- `/opsx:apply` — 实施变更
- `/opsx:archive` — 归档已完成变更
- `/opsx:explore` — 探索/梳理思路
- `/opsx:sync` — 同步 delta spec 到主 spec
- `/opsx:update` — 更新变更规划

## 文档规范与速查沉淀约定（多 Agent 统一）

- **项目级文档写作规范 Skill**：`.agents/skills/project-docs-standard/SKILL.md`（已同步至 `.codebuddy/skills/project-docs-standard/SKILL.md` 与 `.trae/skills/project-docs-standard/SKILL.md`）。凡在 `docs/` 下新建、补充或重构文档，均须先读取并遵循该 Skill；若更新文档规范，只改 `.agents/skills/` 主源、更新版本号与 Changelog，再执行 `.\scripts\sync-agent-skills.ps1` 同步多端。
- **统一开发速查中心**：所有基础设施/中间件的 **CLI 命令参数拆解**、**核心配置文件逐行精读**、**Java/Spring 生态注解大全（参数+示例）** 以及高频报错与通用 API 速查，统一沉淀到 `docs/开发速查手册/` 对应编号分册，并同步登记到 `docs/开发速查手册/00·总索引.md`。
- **教程与参考分离**：原理课程与实战复盘（`docs/高级后端进阶/`、`docs/实战需求/`、`docs/服务架构/` 等）通过相对链接引用 `docs/开发速查手册/`，不再在长文中重复堆砌命令或注解字典。
- **规则进化与问答沉淀**：每当用户提出新的文档编写规则时，须主动确认是否同步升级至 `project-docs-standard` Skill；有价值的课程追问解答后主动确认是否详细沉淀至对应文档末尾的「常见疑问与问答记录（Q&A）」章节。
