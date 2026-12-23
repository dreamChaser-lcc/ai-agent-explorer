---
name: project-docs-standard
description: >-
  AI Agent Explorer 项目级文档写作与格式统一规范（v1.3.1）。
  凡在 docs/ 下新建、补充或重构课程讲义、开发速查手册、架构/排障复盘文档，
  或用户要求更新项目文档风格与模板时，必须先读取并严格遵循本 Skill。
---

# 项目级文档写作与格式统一规范（`project-docs-standard`）

> **当前版本**：`v1.3.1`（2026-12-23）
> **唯一真相源**：`.agents/skills/project-docs-standard/SKILL.md`
> **多 Agent 同步**：更新本文件后，务必运行 `.\scripts\sync-agent-skills.ps1` 同步至 `.codebuddy/skills/` 与 `.trae/skills/`，保持多端完全一致。
> **治理策略**：新老划断、渐进式治理——对所有**新写或大改**的文档强制生效；存量旧文档未经用户确认不批量重写。

---

## 一、所有文档通用的 12 条铁律

无论编写哪一类文档，以下 12 条为**强制基线**：

1. **顶部元信息块**：标题 `# ...` 下方必须带 `>` 引用块，写明 `**定位**`、`**返回总纲**`（或 `**返回总览**`）及 `**关联课程 / 关联速查**`。
2. **必须包含可点击目录与显式锚点**：
   - 在第一个 `##` 之前放置 `## 目录`；
   - 每个 `##` / `###` 标题前一行插入 HTML 锚点 `<a id="前缀-N"></a>`，目录用 `- [标题](#前缀-N)` 跳转（兼容 GitHub、IDE 预览与 VitePress）；
   - 锚点前缀在单篇文档内唯一且语义简洁（如 `a1-1`、`ann-1`、`docker-2-1`、`l5-3`）。
3. **前端转后端友好视角**：遇到抽象后端概念（如 IoC、FilterChain、ThreadLocal、Helm、Compose、JWT 认证/授权），优先用**前端开发熟悉的概念做类比**，并善用 ASCII 流程图与对比表格，减少大段纯文字堆砌。
4. **真实可执行性优先**：
   - 涉及本地自测，**默认采用本项目真实 Docker 中间件栈**（`backend/start-dev-docker.ps1`，激活 `dev-docker`），不要主推 `lite` 模拟模式；
   - 命令示例优先使用本项目真实容器名（`research-postgres`、`research-redis`、`research-kafka`、`research-nacos`）；
   - Windows PowerShell 5.1 命令需避开语法坑：不用 `&&`（改用 `;`）、Maven `-D` 参数加双引号（`"-Dtest=..."`）、调用原生 curl 写 `curl.exe`。
5. **高危红线必标 `⚠️`**：涉及线上高危命令或常见生产事故（如 Redis `KEYS *` / `FLUSHALL`、Docker `down -v`、`rm -rf`、生产暴露 `/actuator/env`、PG `EXPLAIN ANALYZE` 写操作、JWT Payload 存敏感信息），必须用 `⚠️` 醒目标注风险与替代方案。
6. **教程与参考分离（联动 `docs/开发速查手册/`）**：
   - 课程或复盘中遇到**新命令参数拆解、核心配置文件逐行精读、新学注解参数说明、高频通用报错定位**，**必须同步沉淀或增量追加到 `docs/开发速查手册/` 对应分册**，并更新 [00·总索引.md](../../../docs/开发速查手册/00·总索引.md)；
   - 长文正文只保留与当前主题强相关的精简片段，通过相对链接指向速查手册，避免重复堆砌大字典。
7. **存量与注释保护**：修改已有文档时坚持**只增不删**，未经用户明确确认不删减已有章节、笔记或代码注释。
8. **最小代码示例原则（v1.1.0 新增）**：
   - 凡讲解核心机制、注解、配置或排障修复方案，均须配一段 **10~25 行的“最小可懂代码示例”**（去掉冗长 import 与无关样板代码，只保留核心注解/逻辑与行内中文注释），不要只贴几百行全文，也不要纯文字空谈；
   - 代码示例下方附上项目真实源码直达双链接，方便读者“先看最小骨架秒懂，再一键跳进真代码看上下文”。
9. **链接二分法规则（v1.1.0 新增，严格区分站内与站外）**：
   - **✅ `docs/` 目录内的 `.md` 文档**：一律**只写相对路径**（如 `./04·Redis命令与排障.md` 或 `../高级后端进阶/A1·安全认证与鉴权实战.md`），因为 IDE、GitHub、VitePress（`srcDir = docs/`）三端均可直接点击跳转，**无需画蛇添足补网页版链接**；
   - **✅ `docs/` 之外的一切文件（源码 `.java` / `.xml` / `.sql` / `.yml` / `Dockerfile` / `.ps1` 以及根目录 `AGENTS.md` / `.agents/...` 等在 VitePress 站内不可直达的文件）**：必须同时提供 **本地相对路径 + GitHub 网页版** 双入口（可按需附 `#L行号`）：
     ```markdown
     [文件名.java](../../backend/.../文件名.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/.../文件名.java)
     ```
10. **速查文档“反敷衍 · 全参数深拆 + 主动拆册”原则（v1.2.0 新增）**：
    - **严禁为了省篇幅省略高频项或只写半句概括**：凡写注解/命令/配置速查，必须覆盖该领域全部高频成员（如 Lombok 必含 `@Data`/`@Value`/`@Builder`/`@RequiredArgsConstructor`/`@Slf4j` 等；AOP 必含 5 种通知 + 6 大切点指示符语法；`@Transactional` 必含 7 大属性 + 7 种传播行为 + 5 种隔离级别）；
    - **表格列结构全篇严格一致**：同一篇速查内所有主表必须保持统一列（至少包含 `注解/项 | 常用参数 | 作用与简明示例 | 项目实处（本地 · 网页版）`），绝不允许后半段章节省略“作用与简明示例”列；
    - **双层结构**：每节先给速查总表，再对参数多、可选值丰富的核心注解/命令单独展开 **全参数明细子表 + 10~25 行最小综合代码示例 + `⚠️` 避坑红线**；
    - **主动分册阈值**：单篇速查写透后若超过 **~400 行或跨 ≥ 3 个独立子领域**，必须按领域拆分为多篇编号分册（如 `09~12` 四篇注解分册）平铺于 `docs/开发速查手册/`，并在 `00·总索引.md` 统一归组索引——**宁可拆册写透，绝不为了塞单文件而压缩内容质量**。
11. **学习问答沉淀规范（v1.3.0 新增）**：
    - **沉淀位置**：文档末尾设独立章节 **`## 常见疑问与问答记录（Q&A）`**（挂入顶部 `## 目录`，每条按 `Q1 / Q2` 编号并配 `<a id="前缀-qa-N"></a>` 锚点）；
    - **详细讲解要求**：每条 Q&A 必须写清 **提问原意 + 核心原理解析 + 前端/生活类比 + 最小代码示例（如适用）+ 延伸对比或 `⚠️` 安全/避坑红线**，严禁只写一两句敷衍应付；
    - **触发节奏**：对话中遇到有长期复用价值的追问（原理困惑、易错对比、排障破案、选型追问），回答完后**主动询问一句是否补进对应文档的 Q&A 章节**（若用户已明确要求“补充到文档”则直接落盘）；普通闲聊或一次性简单确认不打扰。
12. **文档规则自我进化提醒（Meta-Rule · v1.3.0 新增）**：
    - 后续对话中，只要用户提出了任何新的文档编写风格、排版习惯、结构要求或内容约束，Agent **必须主动向用户确认**：“是否把这条新规则同步升级进 `project-docs-standard` Skill（递增版本号 + 记 Changelog + 同步多 Agent）？”——确保团队与个人文档规范持续演进、永不遗忘。

---

## 二、三套分场景标准模板（按文档类型选用，均含最小代码示例示范）

### 模板 A：实战与原理课程模板

> 适用于：`docs/高级后端进阶/`、`docs/实战需求/`、`docs/Spring*`、`docs/Redis实战/`、`docs/MQ消息队列实战/`、`docs/技术栈补齐实战/` 等。

````markdown
# <编号> · <课程主题>

> **定位**：一句话说清本课解决什么工程问题、达到什么能力水位。
> **返回总纲**：[00 · 总纲](./00·xxx.md) ｜ **关联速查**：[09~12·注解全解](../开发速查手册/00·总索引.md#ref-3)

---

## 目录
- [一、先建心智（前端视角类比）](#前缀-1)
- [二、核心架构与底层原理](#前缀-2)
- [三、最小代码示例与源码拆解](#前缀-3)
- [四、实测避坑记录](#前缀-4)
- [五、真实 Docker 环境自测全流程](#前缀-5)
- [六、面试必答验收清单](#前缀-6)
- [七、涉及文件索引](#前缀-7)
- [八、常见疑问与问答记录（Q&A）](#前缀-8)  <!-- 后续学习追问按 Q1/Q2 增量详细沉淀于此 -->

<a id="前缀-3"></a>
## 三、最小代码示例与源码拆解

```java
// 最小代码示例（10~25 行：去掉冗余 import，保留核心注解与行内中文注释）
@GetMapping("/{id}")
@PreAuthorize("hasAuthority('note:read')") // ① 方法级 RBAC 权限点校验
public SecureNoteVo getNote(
        @Parameter(hidden = true) @AuthenticationPrincipal AuthUserPrincipal principal, // ② 自动注入当前登录主体
        @PathVariable UUID id) {
    return SecureNoteVo.from(secureNoteService.getNoteById(principal, id)); // ③ Service 层做行级防水平越权
}
```
> 完整源码：[SecureNoteController.java](../../backend/.../SecureNoteController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/.../SecureNoteController.java)
````

**模板 A 必查项**：
- **注解登记**：若本课引入新注解，正文简洁带过，并同步登记**常用参数 + 作用示例 + 真实源码双链接**到 `docs/开发速查手册/` 对应注解分册（`09~12`）；
- **涉及文件索引**：源码文件一律提供 `[本地] · [网页版]` 双入口；站内 `.md` 仅写相对路径；
- **进度同步**：课程验收通过后，同步把对应路线总纲中的 `⬜` 更新为 `✅` 并挂上链接。

---

### 模板 B：开发速查词典模板

> 适用于：`docs/开发速查手册/` 下的全部编号分册（`01~NN`）。

````markdown
# <两位编号> · <工具或主题>速查

> **定位**：一句话说明本词典收录范围与适用排查/编码场景。
> **返回总览**：[00 · 开发速查手册总索引](./00·总索引.md) ｜ **关联课程**：[A1·安全认证与鉴权](../高级后端进阶/A1·安全认证与鉴权实战.md)

---

## 目录
- [一、高频命令 / 注解 / 配置速查表](#前缀-1)
- [二、最小代码示例（配真实源码双入口）](#前缀-2)
- [三、易混对比与 ⚠️ 高危红线](#前缀-3)

<a id="前缀-1"></a>
## 一、高频命令 / 注解 / 配置速查表

| 注解 / 命令 | 常用参数 | 作用与简明示例 | 项目实处（本地 · 网页版） |
|---|---|---|---|
| `@PreAuthorize` | SpEL 表达式 | 方法级 RBAC 鉴权 | [本地](../../backend/.../SecureNoteController.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/.../SecureNoteController.java) |

<a id="前缀-2"></a>
## 二、最小代码示例

```java
// 10~20 行综合展示本节高频注解/API 的真实协作写法
@Configuration
@EnableMethodSecurity // 开启 @PreAuthorize
public class SecurityConfiguration {
    @Bean
    @ConditionalOnMissingBean(TokenRevocationStore.class) // 无 Redis 时自动降级兜底
    public TokenRevocationStore inMemoryTokenRevocationStore() {
        return new InMemoryTokenRevocationStore();
    }
}
```
````

**模板 B 必查项**：
- 每条命令/配置附带 `#` 行内参数拆解注释，做到“直接复制即可执行”；
- 全篇所有主表列结构严格统一，必含「常用参数」「作用与简明示例」「项目实处（本地 · 网页版）」；
- 参数多、枚举值多的核心注解/命令必须采用 **总览表 + 全参数深拆子表 + 最小综合代码示例 + `⚠️` 避坑** 双层结构；超过 ~400 行或 ≥ 3 个子领域时主动拆分为多篇分册；
- 新增分册或大幅扩充主题后，**必须同步更新** `docs/开发速查手册/00·总索引.md`。

---

### 模板 C：架构与排障复盘模板

> 适用于：`docs/服务架构/` 下的复盘笔记、故障破案记录、技术选型对比。

````markdown
# <复盘或专题标题>

> **定位**：一句话说明背景、排查对象或架构主题。
> **关联课程 / 速查**：[04·Redis命令与排障](../开发速查手册/04·Redis命令与排障.md)

---

## 目录
- [一、背景与问题现象（附真实报错/日志特征）](#前缀-1)
- [二、根因定位链路（怎么一步步查出来的）](#前缀-2)
- [三、修复前后最小代码对照](#前缀-3)
- [四、复盘教训与防复发 Checklist](#前缀-4)

<a id="前缀-3"></a>
## 三、修复前后最小代码对照

```java
// ❌ 修复前：@Cacheable(sync = true) 导致 TtlFunction 收到 value == null，正常值被误设 60s
@Cacheable(cacheNames = "l1TagByName", key = "#name", sync = true)
public TagVo getTagByName(String name) { ... }

// ✅ 修复后：移除 sync = true，让 put(key, value) 正确区分空值 60s 与正常值 600~720s
@Cacheable(cacheNames = "l1TagByName", key = "#name")
public TagVo getTagByName(String name) { ... }
```
> 相关源码：[TagService.java](../../backend/.../TagService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/.../TagService.java)
````

---

## 三、链接与排版细节速查

| 链接目标 | VitePress 站内可直达？ | 写法规范 |
|---|---|---|
| `docs/` 内的 `.md` 文档 | ✅ 可直达 | **仅写相对路径**：`[A1·安全实战](../高级后端进阶/A1·安全认证与鉴权实战.md)` |
| `backend/`、`frontend/`、`scripts/` 等源码文件 | ❌ 站外不可直达 | **必须双入口**：`[TagService.java](../../backend/.../TagService.java) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/backend/.../TagService.java)` |
| 根目录 `AGENTS.md` / `CODEBUDDY.md` / `.agents/...` | ❌ 站外不可直达 | **必须双入口**：`[AGENTS.md](../../AGENTS.md) · [网页版](https://github.com/dreamChaser-lcc/ai-agent-explorer/blob/main/AGENTS.md)` |

- **文件名风格**：遵循 `两位编号或模块前缀·中文主题.md`（使用中文间隔号 `·`），VitePress `docs-catalog.mts` 会自动扫描 `docs/` 一级目录生成侧边栏；
- **Mermaid / ASCII 图**：简单请求链路与分层结构优先用清晰的 `text` ASCII 流程图（零渲染兼容问题）；复杂交互可辅以标准 Mermaid 图；
- **⚠️ VitePress Vue 插值避坑（v1.3.1 新增）**：围栏代码块（```` ``` ````）会自动加 `v-pre`，但**正文普通文本或行内反引号（`` `...` ``）里若出现双花括号**（如 Docker 模板 `{{.Server.Version}}`、占位符 `{{idempotencyKey}}`、`{{...}}`），会被 VitePress 的 Vue 编译器当成 JS 表达式导致构建失败！必须改用 `<code v-pre>...</code>` 包裹豁免插值（同时兼容 IDE、GitHub 与 VitePress 渲染）。

---

## 四、如何更新本 Skill（版本迭代流程）

当后续项目文档风格、模板或目录约定发生调整时，按以下 4 步迭代：

1. **只编辑唯一真相源**：`.agents/skills/project-docs-standard/SKILL.md`；
2. **升级语义化版本号**：
   - `PATCH`（如 `1.1.1`）：错别字修正、示例微调、补充单个小条款；
   - `MINOR`（如 `1.2.0`）：新增模板类型、新增强制检查项或新的速查联动板块；
   - `MAJOR`（如 `2.0.0`）：目录体系或核心文档格式发生不兼容重构；
3. **登记 Changelog**：在下方的「五、版本变更记录」顶部追加新版本条目（写清日期、版本号、变更要点）；
4. **同步多 Agent**：在仓库根目录执行 PowerShell 同步脚本，将变更同步到 `.codebuddy/skills/` 与 `.trae/skills/`：
   ```powershell
   .\scripts\sync-agent-skills.ps1
   ```

---

## 五、版本变更记录（Changelog）

| 版本 | 日期 | 变更内容 |
|---|---|---|
| **v1.3.1** | 2026-12-23 | 补充 VitePress 排版避坑规范：正文/行内代码含双花括号（`{{...}}`）时必须使用 `<code v-pre>...</code>` 豁免 Vue 模板插值解析，防止 GitHub Actions 构建报错。 |
| **v1.3.0** | 2026-12-23 | 新增通用铁律 #11「学习问答沉淀规范（文末独立 Q&A 章节 + 详细讲解 + 有价值追问主动询问沉淀）」与 #12「文档规则自我进化提醒（用户提出新文档编写规则时，主动确认是否同步升级本 Skill）」；同步在模板 A 补齐文末 Q&A 章节位。 |
| **v1.2.0** | 2026-12-22 | 新增通用铁律 #10「速查文档反敷衍 · 全参数深拆 + 主动拆册原则」并同步增强模板 B 必查项：强制统一全篇表格列结构（必含作用与简明示例）、要求重点多参数注解/命令采用“总览表 + 全参数明细子表 + 最小代码示例”双层结构、明确超 ~400 行或 ≥ 3 个子领域时按领域拆册并统一索引。 |
| **v1.1.0** | 2026-12-22 | 新增通用铁律 #8「最小代码示例原则（10~25 行精简+中文注释）」与 #9「链接二分法（`docs/` 站内 `.md` 仅相对路径，站外源码与根目录文件强制本地+GitHub 网页版双入口）」；在模板 A/B/C 中全部补齐最小代码示例与双入口示范。 |
| **v1.0.0** | 2026-12-22 | 初始发布：确立全站 7 条文档通用铁律、3 套分场景标准模板（实战课 / 开发速查词典 / 架构排障复盘）、与 `docs/开发速查手册/` 联动沉淀机制，并接入多 Agent（`.agents` / `.codebuddy` / `.trae`）同步体系。 |
