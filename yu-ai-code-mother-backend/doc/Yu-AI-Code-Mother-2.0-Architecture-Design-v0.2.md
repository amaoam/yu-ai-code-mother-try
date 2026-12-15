# Yu AI Code Mother 2.0：架构重构设计文档

> **文档状态：** v0.2 · 阶段一决策更新（Architecture Review Draft）  
> **文档日期：** 2026-12-06  
> **目标仓库：** https://github.com/amaoam/yu-ai-code-mother-try  
> **设计参考：** Claude Code 的公开产品文档与 Agent 工作流  
> **主要目标：** 将产品明确为 Browser-first 的 AI 前端生成 Agent，保留从自然语言想法生成个人/企业网站的能力，同时新增根据 OpenAPI 和后端资料生成业务前端的能力；以本地项目工作空间为中心，提供可选本地运行时和未来可选的官方模型网关。

---

## 0. 如何阅读和维护本文档

本文档是 2.0 重构的主设计文档，不是最终实现说明。后续讨论、架构调整和代码落地应持续更新本文档，必要时再拆分成独立的 ADR、模块设计和开发任务文档。

### 0.1 决策标记

| 标记 | 含义 |
|---|---|
| **[PROPOSED]** | 当前建议方案，等待讨论确认 |
| **[DECIDED]** | 已确认的架构决策，后续变更需要记录原因 |
| **[OPEN]** | 存在多个可行方案，尚待讨论 |
| **[DEFERRED]** | 有价值，但暂不进入当前阶段 |

### 0.2 设计约束

1. 不以“技术名词齐全”为目标，以稳定完成真实前端项目创建、修改、验证为目标。
2. 先构建可靠的单 Agent Runtime，再扩展 SubAgent；避免一开始引入多 Agent 协作复杂度。
3. 项目源码、对话历史、工作记忆、项目记忆、Skill 和系统策略必须分离存储、分离职责。
4. 所有工具操作都必须由 Runtime Host 的权限层执行校验；Prompt 只能引导模型，不能承担安全边界。浏览器宿主和可选本地宿主必须实现同一套工具权限契约。
5. 产品只专注前端生成和前后端对接，不生成、托管或维护用户的业务后端与数据库。生成的网站可以调用用户已有的后端 API。
6. 采用 Browser-first、Local-first、Local-runtime-optional 的运行策略；未来官方云端服务可以提供模型网关/额度服务，但不默认托管用户项目和业务数据。
7. Agent Runtime 应尽可能跨 Browser / Node Host 复用；是否从现有 Java 体系迁移到 TypeScript-first Runtime 是阶段一待决策项。
8. Claude Code 是重要的产品与工程设计参考，但不假设我们了解其未公开的内部源码或实现细节。

---

# 1. 项目定位与产品目标

## 1.1 当前产品定位

Yu AI Code Mother 最初的目标是：用户用自然语言描述自己的想法，AI 自动生成前端网页，用于快速展示想法、验证产品原型、制作个人展示页面或生成可以独立部署的网站。

这个定位本身有价值。没有必要为了追求“完整应用”而强制每个生成项目都配备后端、数据库、登录系统和部署服务器。

**2.0 的产品定位建议：**

> Yu AI Code Mother 是一个 Browser-first、Local-first 的 AI 前端生成 Agent。用户既可以从自然语言想法生成个人主页、企业官网、产品原型和静态网站，也可以上传 OpenAPI、后端源码和业务资料，让 Agent 理解后端契约并生成对应业务前端。Agent 能规划、检索、生成、修改、预览、验证和导出项目。

它不只是“生成一段代码”，而是“持续完成一个前端项目”。

## 1.2 核心用户场景

### A. 从零创建

- 个人主页、个人作品集、技术博客。
- 企业官网、产品介绍、活动宣传页、营销落地页。
- 后台管理界面、数据展示仪表盘。
- 多页面网站、交互式产品原型。

### B. 在既有项目上持续修改

- 调整一个页面或一个组件。
- 新增页面、路由、导航菜单、表单、图表。
- 根据截图或参考页面复刻 UI。
- 修复页面布局、交互、构建错误。
- 重构组件、统一视觉规范。

### C. 交付和使用

- 浏览器实时预览。
- 下载 ZIP。
- 导出静态构建产物。
- 发布到静态托管平台。
- 按需接入 BaaS 或后端服务。

## 1.3 产品边界：静态优先，后端按需

生成器本身可以是一个有后端的 Agent 服务，但它生成的网站不必有后端。两者要明确区分。

**默认交付形态：**

```text
用户需求
   │
   ▼
前端项目源码（HTML / Vue / React）
   │
   ▼
构建（如需要）
   │
   ▼
静态文件（HTML / CSS / JS / assets）
   │
   ├── 本地预览
   ├── ZIP 下载
   └── 静态网站部署
```

**可选数据能力：**

| 场景 | 推荐方式 | 说明 |
|---|---|---|
| 简单交互和临时数据 | 浏览器内存 / localStorage | 不需要服务端 |
| 原型演示 | Mock API / 本地 JSON | 模拟真实接口 |
| 账号、表单、云端数据 | Supabase / Firebase 等 BaaS | 用户按需配置账号和服务 |
| 复杂业务系统 | 单独生成后端工程或对接已有 API | 作为高级能力，不是默认路径 |

**[DECIDED · v0.2]** 产品采用 Browser-first 形态，允许可选本地运行时；默认不要求用户注册账号或连接云端项目数据库。用户的项目、对话、记忆和配置保存在本地，并通过 ZIP 手动备份。未来官方云端能力优先考虑无状态/短期的模型网关和额度管理，不将云端项目存储作为默认前提。

---

# 2. Claude Code 参考原则

Claude Code 是本项目的重要参考。参考重点是其公开文档中呈现的产品抽象、交互机制和工程原则，而不是声称复刻其内部实现。

官方文档将 Claude Code 描述为由模型与工具共同驱动的 Agent：先收集上下文，再采取行动，之后验证结果，并根据新结果继续循环。它同时提供文件操作、搜索、执行、代码智能、Skills、MCP、Hooks 和 Subagents 等能力。[1]

## 2.1 值得借鉴的设计

| Claude Code 公开能力 | 可借鉴原则 | Yu 2.0 的对应设计 |
|---|---|---|
| Agentic Loop | Gather → Act → Verify，工具结果成为下一轮上下文 | Agent Loop + Tool Executor + Verification |
| CLAUDE.md / AGENTS.md | 稳定项目指令与临时对话分离 | Project Instructions / Rules |
| Auto Memory | 自动记录跨会话有价值的学习结果 | User Memory / Project Memory |
| Skills | 先暴露 Skill 描述，任务需要时加载正文及引用材料 | Skill Catalog + Skill Loader |
| Subagents | 独立上下文执行子任务，主 Agent 接收摘要 | SubAgent Runtime + Context Isolation |
| Plan Mode | 只读探索和提出计划，批准后才允许修改 | PLAN 模式 + Permission Policy |
| Permissions / Hooks | 权限规则和生命周期钩子控制工具边界 | Permission Engine + Hook Registry |
| Sessions / Worktrees | 会话可恢复，并通过工作区隔离并行改动 | Session Store + Workspace Branch / Snapshot |
| Context Window / Compact | 观察上下文组成，压缩历史但保留关键状态 | Context Budget + Compaction |

## 2.2 必须吸收的原则，而不是照搬实现

1. **Agent Loop 是核心，Workflow 是辅助。** 主交互应围绕一个可恢复的 Agent Loop 运转。复杂且确定的流程可以使用工作流编排，但不能同时存在两套相互独立的生产入口。
2. **上下文是被管理的资源。** 指令、记忆、Skill 描述、文件读取、工具输出和模型回复都会消耗上下文；不能只用“最近 N 条消息”管理上下文。
3. **规则、记忆和权限是三种不同东西。** 项目指令用于指导；记忆用于保留事实和学习；权限与沙箱才用于强制限制行为。
4. **技能应按需加载。** 不应把 Vue、React、视觉设计、无障碍、调试、部署等全部规则一次性注入 System Prompt。
5. **子 Agent 的价值之一是上下文隔离。** 主 Agent 不应被大量探索文件和工具输出淹没。
6. **规划阶段必须有真实权限边界。** 不能只通过 Prompt 说“不修改文件”，而要在工具层禁止写操作。
7. **执行必须验证。** 模型说“完成”不代表项目真的能运行；至少需要构建、检查或浏览器验证。

## 2.3 参考资料的使用边界

- 本文档引用 Claude Code 官方公开文档，描述的是官方文档明确说明的行为。
- 不推断 Anthropic 未公开的内部代码、模型提示词、私有数据结构或实现细节。
- Yu 的设计会按本项目的 Java 技术栈、前端生成场景、Local-first 目标重新实现。
- Claude Code 产品持续更新，具体功能和版本行为应以实现时的官方文档为准。

---

# 3. 现有仓库审计摘要

审计基线：仓库 `amaoam/yu-ai-code-mother-try` 的 `master` 分支，当前可见提交为 `b00228ff7a4225a26a3f2906ec40fa1351b2fc46`（“初始版本”）。本轮以静态源码审查为主，没有在本地执行 Maven 构建或真实模型调用。

## 3.1 当前技术栈

- Java 21
- Spring Boot 3.5.4
- LangChain4j 1.1.0 / beta 组件
- LangGraph4j 1.6.0-rc2
- Reactor / SSE
- Redis ChatMemory
- MySQL + MyBatis-Flex
- Caffeine
- 腾讯云 COS
- Selenium / WebDriver Manager

依赖版本当前混用了正式版与 beta / release-candidate 组件，后续应统一版本并验证兼容性。

## 3.2 当前主要生成链路

```text
AppController
   │
   ▼
AppServiceImpl.chatToGenCode()
   ├── 校验 app 和用户权限
   ├── 写入用户消息到 ChatHistory
   ├── 设置模型监控上下文
   │
   ▼
AiCodeGeneratorFacade.generateAndSaveCodeStream()
   │
   ▼
AiCodeGeneratorServiceFactory
   ├── HTML / MULTI_FILE：AiServices + StreamingChatModel
   └── VUE_PROJECT：AiServices + StreamingChatModel + Tools
   │
   ▼
代码输出 / TokenStream 工具事件
   │
   ▼
StreamHandlerExecutor
   ├── SimpleTextStreamHandler
   └── JsonMessageStreamHandler
   │
   ▼
ChatHistory + SSE
```

目前三种生成类型能力不对称：HTML / MULTI_FILE 主要依赖模型整段生成、代码块解析和文件保存；VUE_PROJECT 才具备工具调用、文件读取和增量修改能力。

## 3.3 第二套 LangGraph4j 工作流

仓库另有 `CodeGenWorkflow`：

```text
START
  → ImageCollector
  → PromptEnhancer
  → Router
  → CodeGenerator
  → CodeQualityCheck
       ├── fail → CodeGenerator
       ├── build → ProjectBuilder
       └── skip_build → END
```

它实现了素材收集、路由、质量检查和构建等节点，但目前没有接入 `/app/chat/gen/code` 的实际主业务链路。因此当前形成了两套生成架构：一套在真实聊天请求中运行，另一套作为独立工作流存在。

此外，静态审计发现：

- `CodeGeneratorNode` 使用固定 `appId = 0L`，并将工作流结果写入固定项目路径，存在并发执行覆盖风险。
- `CodeGeneratorNode` 在质检失败时，用错误信息构造新的提示词，没有完整保留原始需求和此前任务状态。
- `CodeQualityCheckNode` 在质检异常时将 `isValid=true`，属于异常放行。
- 工作流通过 `blockLast()` 等方式等待流式代码生成，未形成统一的、端到端的 Agent 事件流。

**结论：** 应统一唯一的生产 Agent Runtime。LangGraph4j 是否保留为长任务编排工具，后续再决策；不能继续维护两套互相独立的代码生成入口。

## 3.4 当前记忆实现

`AiCodeGeneratorServiceFactory` 使用 `MessageWindowChatMemory`，Redis 存储，最多 20 条消息；`ChatHistoryServiceImpl` 从 MySQL 中加载最近历史并重新填充记忆。

当前不足：

- 主要按消息数量管理，而非按 Token 预算管理。
- ChatHistory 以消息文本和 user/ai 类型为主，没有完整表达一次 Run、Task、Tool Call、Tool Result、文件变更和验证结果。
- 没有结构化 Project Memory、Task State 和可恢复的执行状态。
- 对话记录、模型记忆和项目事实之间没有明确的权威来源关系。
- 工具调用过程被格式化为文本写入历史，不适合长期作为 Agent 执行事件的唯一记录。

## 3.5 当前 Skill / Prompt 实现

提示词位于 `src/main/resources/prompt/`，按 HTML、Multi-file、Vue、路由、质检和图片收集等类型分别维护。

主要问题：

- 大量具体技术规范直接放在固定 System Prompt 中。
- 没有 Skill Catalog、Skill Metadata、按需读取和 Skill 版本治理。
- HTML / Multi-file 依赖 Markdown 代码块和正则解析；容易受模型输出格式变化影响。
- Vue Prompt 同时承担代码规范、项目创建规则、多轮修改规则和输出限制，职责过重。
- 任务类型、技术栈、项目约束和用户偏好没有形成独立的 Context Assembly 模型。

## 3.6 当前文件工具和执行环境的风险

当前 Vue 文件工具包括 `readFile`、`writeFile`、`modifyFile`、`deleteFile`、`readDir`。

静态审计发现文件工具支持绝对路径，且相对路径没有统一通过规范化后的 Workspace 根目录校验。`../` 路径或符号链接可能造成项目根目录之外的访问风险。

`VueProjectBuilder` 在应用进程所在机器直接运行 `npm install` 和 `npm run build`。AI 生成的 `package.json` 和依赖生命周期脚本属于不可信输入，不能直接在具有宿主机权限的服务进程环境执行。

此外，仓库中存在 `src/main/java/dev/langchain4j/`，放置了与 LangChain4j 包名和类名重合的源码副本。这会造成框架内部实现耦合和版本升级风险。后续应逐个确认修改目的，优先改用公开 API；确实需要修改框架内部行为时，使用明确维护的 fork，而不是继续把框架内部类放在业务源码中。

## 3.7 现有代码的初步处置建议

| 现有模块 | 建议 | 原因 |
|---|---|---|
| User / Auth / App 基础业务 | **保留并重构边界** | 用户和应用业务可继续复用，但应逐渐从 Agent Runtime 解耦 |
| AppController / AppServiceImpl | **拆分** | 目前承担了业务、生成调度、聊天记忆和部署等多种职责 |
| AiCodeGeneratorFacade | **重写为 Application Service** | 不再直接按输出类型切换独立生成方案 |
| AiCodeGeneratorServiceFactory | **重构** | 统一模型 Provider、工具、Memory 和 Runtime 配置 |
| HTML / Multi-file 正则解析器 | **逐步淘汰** | 统一通过结构化文件操作或 Patch 交付 |
| LangGraph4j CodeGenWorkflow | **暂不作为生产主入口** | 当前和实际聊天链路分离；待 Runtime 稳定后评估宏工作流用途 |
| File Tools | **重写** | 统一 Workspace 路径校验、权限检查、审计和快照 |
| VueProjectBuilder | **重写执行适配层** | 将构建迁移至独立 Sandbox |
| ChatHistory | **保留历史能力，扩展事件模型** | 区分消息、Run、Task、Tool Event 和 Snapshot |
| Prompt 文本 | **拆分迁移为 Core Prompt / Rules / Skills** | 减少固定 Prompt 膨胀 |
| Monitor / Metrics | **保留并扩展** | 增加 Token、工具、上下文、Run、SubAgent 和验证指标 |
| `dev.langchain4j` 源码覆盖 | **优先移除** | 降低依赖内部实现的维护风险 |

---

# 4. 2.0 总体架构

## 4.1 分层架构

```text
┌─────────────────────────────────────────────────────────────┐
│                       Frontend Studio                        │
│ Chat │ Plan │ Preview │ Files │ Diff │ Run Timeline │ Config │
└──────────────────────────────┬──────────────────────────────┘
                               │ HTTP / SSE
┌──────────────────────────────▼──────────────────────────────┐
│                    Application Layer                         │
│ Project API │ Conversation API │ Run API │ Export / Deploy   │
└──────────────────────────────┬──────────────────────────────┘
                               │
┌──────────────────────────────▼──────────────────────────────┐
│                       Agent Runtime                           │
│ Mode Resolver │ Agent Loop │ Plan Engine │ Run State Machine │
│ Context Manager │ Prompt Assembler │ Skill Registry           │
│ Tool Registry │ Permission Engine │ SubAgent Dispatcher       │
│ Memory Manager │ Result Validator │ Hook Registry             │
└──────────────────────────────┬──────────────────────────────┘
                               │
┌──────────────────────────────▼──────────────────────────────┐
│                      Runtime Services                         │
│ Workspace │ Code Retrieval │ Sandbox │ Preview │ Model Gateway│
│ File Snapshot │ Event Journal │ Asset Service │ Deployment   │
└──────────────────────────────┬──────────────────────────────┘
                               │
┌──────────────────────────────▼──────────────────────────────┐
│                       Persistence                              │
│ Local: Files / JSONL / SQLite(optional)                       │
│ Cloud: PostgreSQL or MySQL / Object Storage / Redis(optional) │
└─────────────────────────────────────────────────────────────┘
```

## 4.2 模块职责

| 模块 | 核心职责 | 不应该承担的职责 |
|---|---|---|
| Application Layer | 用户鉴权、项目管理 API、Run 创建、事件输出 | 模型提示词和工具循环细节 |
| Agent Runtime | 控制模型调用、工具循环、规划、上下文和执行状态 | 直接拼接文件系统绝对路径或直接操作数据库表 |
| Model Gateway | 统一模型 Provider、流式响应、结构化输出、Token Usage | 决策项目文件如何修改 |
| Context Manager | 计算预算、组装上下文、压缩历史、检索补充 | 取代原始对话和事件日志 |
| Memory Manager | 读写用户、项目、会话和工作记忆 | 存储项目源码 |
| Skill Registry | Skill 发现、解析、版本、启用和加载 | 直接执行任意脚本而不经过权限系统 |
| Tool Registry | 工具元信息、Schema、执行器注册 | 忽略权限规则直接执行工具 |
| Permission Engine | 工具调用前授权、拒绝、询问、审计 | 依赖模型自我约束 |
| Workspace | 项目根目录、文件操作、快照、版本和隔离 | 让 Agent 访问任意宿主机路径 |
| Code Retrieval | 文件树、内容搜索、符号和引用检索 | 无限制读取整个仓库到 Prompt |
| Sandbox | 构建、测试、预览服务、命令执行隔离 | 共享宿主机敏感目录和凭据 |
| SubAgent Dispatcher | 创建子任务、分配 Agent、隔离上下文、汇总 | 多个子 Agent 无协调地写相同文件 |
| Result Validator | 结构检查、构建、测试、浏览器验收 | 只让另一个模型说“看起来没问题” |

## 4.3 单一执行内核原则

**[PROPOSED]** 主交互采用自定义的轻量 Agent Loop 作为唯一生产执行内核，LangChain4j 负责模型与工具抽象。

LangGraph4j 可以在后续用于长流程、复杂 DAG 或可视化工作流，但不应再拥有独立的代码生成入口、独立 Memory 或第二套文件工具。

理由：

- ReAct 任务是动态决策，循环过程中会根据工具结果改变下一步行动。
- Plan、Build、Review 等属于执行状态、策略和任务分派，不需要每次都变成独立的大型图。
- 自定义 Loop 更容易统一 Run State、取消、事件流、权限、Token 统计和上下文压缩。
- 如果后续需要复杂持久化图工作流，也应由统一 Runtime 调度，并复用相同 Workspace / Tools / Memory / Permission。

**[OPEN]** 是否完全移除 LangGraph4j，待 Phase 1 的 Agent Loop 原型完成后再评估。

---

# 5. 工作模式与 Agent Loop

## 5.1 术语关系

需要避免把 ReAct、Tool-use Loop 和 Plan Mode 当成三个平级、互斥的技术模式。

- **Tool-use Loop：** 运行时执行循环，负责模型请求、工具调用、返回结果、下一轮请求和结束判断。
- **ReAct：** Agent 在循环中采用的行为方式，即推理、行动、观察和调整。
- **Plan Mode：** 对工具权限和任务阶段的限制，允许探索和制定计划，但禁止修改项目。
- **Quick / Build：** 面向产品用户的工作模式，控制规划深度、工具自治程度、验证要求和审批策略。

因此，ReAct 是运行行为，Tool-use Loop 是执行机制，Plan 是工作模式 / 权限策略。

## 5.2 面向用户的三种工作模式

| 模式 | 默认行为 | 文件权限 | 典型场景 |
|---|---|---|---|
| Quick Mode | 简单理解需求，直接生成和验证 | 允许在当前项目范围内修改；危险操作仍需授权 | 个人介绍页、静态落地页、小组件 |
| Plan Mode | 探索项目、分析影响、生成可审查计划 | 只读；禁止写文件、删除文件、执行有副作用命令 | 大规模改版、跨模块修改、重构前评估 |
| Agent Build Mode | 制定计划后自主执行，持续验证和修复 | 按权限策略开放读写和受控执行；高风险动作需批准 | 多页面项目、功能开发、复杂迭代 |

Plan Mode 必须由 Permission Engine 强制只读，不能只在 System Prompt 中写一句“不要修改”。Claude Code 的公开工作流也将 Plan Mode 描述为只读探索并提出计划，审批后再修改磁盘文件。[2]

## 5.3 Agent Loop

```text
接收用户消息
   │
   ▼
创建 / 恢复 Run
   │
   ▼
解析当前模式和任务类型
   │
   ▼
构建 Context（预算、Memory、Project Rules、Skills、检索）
   │
   ▼
调用模型
   │
   ├── 返回文本 ─────────────┐
   │                         │
   ├── 返回工具调用            │
   │       │                 │
   │       ▼                 │
   │   Permission Check       │
   │       │                 │
   │       ├── Deny → 返回拒绝原因并继续/终止
   │       ├── Ask → 等待用户批准
   │       └── Allow
   │             │
   │             ▼
   │         执行工具
   │             │
   │             ▼
   │         记录 Tool Event / 变更快照
   │             │
   │             ▼
   │         Tool Result 加入工作上下文
   │             │
   │             └──────────→ 下一轮模型调用
   │
   ▼
检查是否完成 / 是否需要验证 / 是否需要继续
   │
   ├── 需要验证 → 构建、测试、浏览器检查，再反馈到 Loop
   ├── 需要压缩 → Context Compaction，再继续
   ├── 用户取消 → 保存状态并停止
   └── 完成 → Run Completed，生成摘要和产物清单
```

## 5.4 Run 状态机

建议定义以下状态：

```text
CREATED
  → QUEUED
  → RUNNING
      ├── WAITING_FOR_APPROVAL
      ├── WAITING_FOR_USER_INPUT
      ├── COMPACTING
      ├── VALIDATING
      ├── PAUSED
      ├── COMPLETED
      ├── FAILED
      └── CANCELLED
```

状态要求：

- 所有状态变化写入 Event Journal。
- 每次工具执行前后有明确的开始、完成或失败事件。
- Run 被取消后，尽可能取消模型流、工具任务和 Sandbox 进程。
- Run 失败不能伪装成成功；验证跳过、验证失败、验证异常应分别表达。
- 可恢复状态必须持久化，不能只保存在 Web 请求线程或 Reactor 链中。

## 5.5 计划对象

建议 Plan 使用结构化对象，而不是只保存一段 Markdown。

```json
{
  "planId": "plan-uuid",
  "runId": "run-uuid",
  "goal": "为个人主页增加项目作品展示区",
  "status": "APPROVAL_REQUIRED",
  "assumptions": ["沿用现有 Vue 3 项目"],
  "tasks": [
    {
      "taskId": "task-1",
      "title": "检索现有主页与作品数据结构",
      "status": "PENDING",
      "dependsOn": [],
      "writeScope": []
    },
    {
      "taskId": "task-2",
      "title": "实现作品展示组件",
      "status": "PENDING",
      "dependsOn": ["task-1"],
      "writeScope": ["src/components/**", "src/views/**"]
    },
    {
      "taskId": "task-3",
      "title": "运行构建并检查响应式布局",
      "status": "PENDING",
      "dependsOn": ["task-2"],
      "writeScope": []
    }
  ],
  "risks": [],
  "acceptanceCriteria": ["作品卡片可见", "桌面和移动端布局正常", "构建通过"]
}
```

审批后可以修改 Plan，但必须记录修改者、修改时间和版本。

---

# 6. Context Manager：上下文预算和压缩

## 6.1 目标

Context Manager 决定每次模型请求需要哪些信息，控制 Token 预算，避免无关内容进入上下文，同时保证重要信息在多轮和跨会话任务中不丢失。

**核心原则：上下文窗口不是项目数据库。**

源码始终保存在 Workspace；对话始终保留原始记录；长期项目事实保存在 Project Memory；模型上下文只是一次调用的动态视图。

## 6.2 Context 分层

```text
┌───────────────────────────────────────────────────────┐
│ Stable Instructions                                    │
│ Core System / Product Policies / Project Instructions  │
├───────────────────────────────────────────────────────┤
│ Current Run Context                                     │
│ Mode / Goal / Active Plan / Current Task / Constraints  │
├───────────────────────────────────────────────────────┤
│ Memory Context                                          │
│ User Preferences / Project Memory / Session Summary    │
├───────────────────────────────────────────────────────┤
│ Dynamic Retrieval                                       │
│ Relevant Files / Symbols / References / Build Errors    │
├───────────────────────────────────────────────────────┤
│ Capability Context                                      │
│ Skill Descriptions / Activated Skill Instructions      │
│ Available Tool Schemas / Permission Constraints         │
├───────────────────────────────────────────────────────┤
│ Recent Conversation & Tool Results                      │
│ Recent Messages / Recent Tool Results / User Feedback   │
└───────────────────────────────────────────────────────┘
```

不同层应有不同的加载策略：

- 稳定约束：少量、明确、长期有效。
- 当前任务：每轮都需要，必须反映最新状态。
- 项目记忆：检索相关条目，而非将全部记忆读入。
- 代码上下文：按任务检索、按行读取，严格限制预算。
- Skills：先加载描述，再按需加载完整指令和 references。
- 最近消息：保留连续对话，但不应无限增长。

## 6.3 Token Budget

建议为每个模型 Provider 定义能力元信息：

- Context Window 最大 Token 数。
- 最大输出 Token 数。
- 是否支持工具调用、并行工具调用、结构化输出。
- Tokenizer / Token 估算方式。
- 模型切换时的预算策略。

Budget 计算：

```text
Available Context Budget
  = Model Context Limit
  - Reserved Output Tokens
  - Safety Margin
  - Provider / Tool Overhead
```

然后分配给不同上下文区块：

```text
Context Budget
  ├── Core Instructions
  ├── Project Instructions
  ├── Memory Summary
  ├── Plan / Task State
  ├── Skill Instructions
  ├── Retrieved Code
  ├── Recent Conversation
  └── Tool Schemas
```

不要在 v0.1 固定所有分区的 Token 数。应按模型、任务类型和运行模式配置，并在运行期间记录每类上下文的占用。

## 6.4 Compaction 触发和执行

建议采用“阈值触发 + 任务节点触发”的双触发机制：

1. Token 预算达到配置阈值时触发。
2. 长任务进入阶段边界时，可以主动生成阶段摘要。
3. 不在工具调用参数尚未完整、文件写入尚未完成或关键状态尚未持久化时压缩。
4. 压缩期间暂停新工具调度，完成后重新组装上下文。

压缩步骤：

1. 读取本轮完整 Event Journal 和消息记录。
2. 提取原始用户目标、明确决策、限制条件和用户纠正。
3. 提取已完成任务、未完成任务、阻塞项和下一步。
4. 提取发生变更的文件、当前文件状态、验证结果和错误摘要。
5. 将稳定事实候选写入 Project Memory（必须经过校验和去重）。
6. 生成结构化 Session Summary。
7. 保留最近若干完整消息和与当前任务直接相关的工具结果。
8. 使用摘要 + 当前计划 + 必要代码检索结果重建上下文。

## 6.5 压缩摘要结构

```json
{
  "summaryVersion": 1,
  "projectId": "project-uuid",
  "runId": "run-uuid",
  "goal": "用户当前的最终目标",
  "hardConstraints": ["不得改变现有路由行为"],
  "userDecisions": ["采用深色主题", "移动端导航使用抽屉"],
  "projectFacts": ["项目使用 Vue 3 + Vite"],
  "completedTasks": ["已定位 HomeView.vue"],
  "pendingTasks": ["完成作品卡片样式"],
  "changedFiles": [
    {"path": "src/views/HomeView.vue", "changeSummary": "增加作品区容器"}
  ],
  "validation": [
    {"command": "npm run build", "status": "FAILED", "summary": "缺少某个组件导入"}
  ],
  "openQuestions": [],
  "nextAction": "修复组件导入并重新构建"
}
```

摘要应区分事实、推断和未确认信息。不能把模型猜测当成用户决定。

## 6.6 防止压缩丢失信息

- 原始对话和工具事件永不因压缩而删除。
- Project Memory 的写入采用追加 / 版本化，避免一次摘要覆盖旧事实。
- 用户明确否定的旧偏好应标记失效，而非继续检索出来。
- 关键技术决策保留来源、时间和置信度。
- 每次压缩后执行摘要完整性检查：goal、hardConstraints、pendingTasks、changedFiles、nextAction 不能为空或有明确空值原因。

---

# 7. Memory System：用户记忆、项目记忆与工作记忆

## 7.1 记忆类型

| 类型 | 范围 | 主要内容 | 生命周期 |
|---|---|---|---|
| Conversation History | 单个 Conversation | 原始 user / assistant / tool 消息和事件 | 用户主动清理前长期保留 |
| Session Summary | 单次会话或跨会话任务 | 历史压缩摘要、当前执行状态 | 会话恢复和归档需要 |
| Working Memory | 当前 Run | 当前目标、Plan、任务状态、最近结果 | Run 生命周期 |
| Project Memory | 单个 Project | 技术栈、目录结构、设计系统、决策、约束 | 项目生命周期 |
| User Memory | 用户级 | 用户偏好、常用技术栈、交互偏好 | 跨项目长期保留 |
| Project Instructions | 项目级指令 | 强约束、代码规范、构建命令和协作规则 | 用户维护、版本化 |

## 7.2 Project Instructions 与 Memory 分离

借鉴 Claude Code 的 CLAUDE.md 与 Auto Memory 的职责分离：前者是人类维护的项目指令，后者是 Agent 在工作中积累的事实和经验。Claude Code 官方文档明确区分二者，并指出指令文件是上下文而非强制安全策略；需要强制拦截时必须使用权限或 Hook。[3]

Yu 建议项目目录：

```text
project-root/
  .yu/
    PROJECT.md                # 人类维护的项目指令 / 项目总览
    rules/
      frontend.md             # 前端规范
      design.md               # 设计规范
      testing.md              # 测试和构建规则
    memory/
      project-profile.md      # 项目基础事实
      design-system.md        # 设计系统
      architecture.md         # 组件和模块架构
      decisions.md            # 决策记录
      lessons.md              # Agent 学习结果
    summaries/
      session-<id>.json       # 历史会话摘要
    plans/
      plan-<id>.json          # 结构化计划
    events/
      run-<id>.jsonl          # Run 事件流
    indexes/
      file-index.json         # 文件索引元数据
```

PROJECT.md 和 rules 可以作为模型上下文；真正的权限必须在 Permission Engine 中执行。

## 7.3 Memory 写入流程

不要允许 Agent 每轮结束后无条件把所有内容写入长期记忆。

```text
对话 / 工具事件 / 用户纠正
       │
       ▼
Memory Candidate Extractor
       │
       ▼
分类：User / Project / Session / Temporary
       │
       ▼
去重、冲突检测、来源检查、有效期检查
       │
       ▼
Memory Approval Policy
       ├── 临时事实：只进入工作记忆
       ├── 稳定项目事实：可自动写入候选区
       ├── 用户偏好：高置信度后写入或请求确认
       └── 高风险决策：必须用户确认
       │
       ▼
Versioned Memory Store
```

每条 Memory 建议包含：

- `memoryId`
- `scopeType` / `scopeId`
- `category`
- `content`
- `sourceEventIds`
- `confidence`
- `createdAt` / `updatedAt`
- `status`（ACTIVE / SUPERSEDED / REJECTED）
- `version`

## 7.4 记忆检索

检索优先级建议：

1. 当前 Run Working Memory。
2. 当前 Project 的硬约束与项目说明。
3. 与当前任务关键词、文件、技术栈相关的 Project Memory。
4. 当前用户的相关偏好。
5. 相关 Session Summary。

不建议一开始就把所有 Memory 做向量化。可以先用结构化分类、关键词和项目标签；确认真实检索效果不足后，再增加 Embedding / 向量索引。

---

# 8. Skills：注册、渐进式披露和执行治理

## 8.1 目标

Skill 是可复用的专业工作能力包。它可以包含工作流程、技术规范、设计原则、代码模板和参考资料。

Skill 不等同于 Tool：

- Skill 告诉 Agent **怎么完成一类工作**。
- Tool 让 Agent **实际执行某个动作**。
- Hook 在特定生命周期 **执行检查或约束**。
- Permission Engine 决定某个动作 **是否允许执行**。

建议兼容 Agent Skills 常见目录形式，以便未来导入或迁移社区 Skill；但需自行维护 Yu 的执行权限和运行时扩展元数据。

## 8.2 三级渐进式披露

Claude Code 的公开文档描述了 Skill 的 YAML Frontmatter、按需加载、支持引用文件，以及 Skill 加载后内容持续留在上下文中的成本问题。[4]

Yu 使用以下三级机制：

### Level 1：Catalog Metadata

启动或扫描项目时只加载：

- Skill 名称。
- 简短描述。
- 适用场景。
- 标签。
- 版本。
- 所需工具 / 权限概览。

不加载正文和大量参考资料。

### Level 2：SKILL.md Instructions

模型判定某 Skill 与任务相关，或者用户显式启用时，才加载完整的 `SKILL.md`。

### Level 3：References / Assets / Scripts

只有在当前步骤需要时才读取具体文件，例如：

- `references/vue-router-patterns.md`
- `references/design-tokens.md`
- `assets/component-template.vue`
- `scripts/check-responsive.sh`

Skill 中的脚本必须经过可信来源检查、权限检查，并在 Sandbox 中执行；不能因为它位于 Skill 目录就自动获得宿主机权限。

## 8.3 Skill 目录结构

```text
skills/
  frontend-design/
    SKILL.md
    references/
      layout-patterns.md
      typography.md
      color-systems.md

  vue3-development/
    SKILL.md
    references/
      composition-api.md
      vue-router.md
      component-patterns.md

  react-development/
    SKILL.md
    references/
      hooks.md
      routing.md
      component-patterns.md

  responsive-design/
    SKILL.md

  accessibility/
    SKILL.md

  visual-regression/
    SKILL.md

  frontend-debugging/
    SKILL.md

  static-deployment/
    SKILL.md
```

## 8.4 Skill 文件示例

```markdown
---
name: vue3-development
description: Vue 3 Composition API、组件拆分、路由和 Vite 工程规范。创建或修改 Vue 项目时使用。
version: 1.0.0
user-invocable: true
allowed-tools:
  - workspace.read
  - workspace.search
  - workspace.write
  - workspace.patch
---

# Vue 3 Development

## Before editing
- Read the existing package.json and project entry points.
- Inspect the current routing and component conventions.
- Reuse existing dependencies unless a change is justified.

## Implementation
- Prefer Composition API and `<script setup>`.
- Keep components focused and reusable.
- Preserve existing routes unless the task explicitly changes them.

## Verification
- Run the configured build command in the sandbox.
- Report unresolved warnings and failures explicitly.

## Further references
- For router conventions, read `references/vue-router.md`.
- For component patterns, read `references/component-patterns.md`.
```

## 8.5 Skill Catalog 元数据

扫描 Skill 时读取 Frontmatter，形成轻量索引：

```json
{
  "name": "vue3-development",
  "description": "Vue 3 Composition API、组件拆分、路由和 Vite 工程规范",
  "version": "1.0.0",
  "source": "BUILT_IN",
  "path": "skills/vue3-development/SKILL.md",
  "tags": ["vue", "frontend", "vite"],
  "loaded": false,
  "enabled": true
}
```

## 8.6 Skill 选择策略

初期采用规则过滤 + 模型选择：

1. 根据 Task Type、技术栈、文件扩展名和用户显式要求筛出候选 Skills。
2. 将候选 Skill 的名称和描述交给模型。
3. 模型选择本任务要加载的 Skills，并说明关联任务。
4. Skill Loader 读取正文。
5. 当 Skill 引用其他文档时，再读取对应 reference。
6. 记录 Skill 使用情况、加载 Token 和效果指标。

**防止 Skill 污染：** 不应因为任务涉及 Vue 就自动加载所有前端 Skill；不相关 Skill 不加载；每次 Run 对已加载 Skill 做 Token 成本统计。

---

# 9. System Prompt 与 Prompt Assembler

## 9.1 Prompt 层次

建议从单一大 Prompt 改为模块化动态组装：

```text
Prompt Package
  ├── Core System Prompt
  ├── Safety / Permission Reminder
  ├── Mode Instructions
  ├── Task Instructions
  ├── Project Instructions
  ├── Project Memory Summary
  ├── Current Plan / Task State
  ├── Activated Skills
  ├── Retrieved Code Context
  ├── Tool Specifications
  └── Current User Message
```

## 9.2 各层职责

| 层 | 内容 | 更新频率 |
|---|---|---|
| Core System | 角色、工作原则、输出约定、工具使用原则 | 低 |
| Safety / Permission | 安全规则、允许范围和禁止行为说明 | 低；权限真值由服务端控制 |
| Mode Instructions | Quick / Plan / Build 模式行为 | 每个 Run |
| Task Instructions | 创建、修改、调试、重构、代码审查等 | 每个任务 |
| Project Instructions | 用户指定的架构、技术栈、约束和构建命令 | 项目级 |
| Memory Summary | 与当前目标相关的稳定项目事实和历史决策 | 按检索结果 |
| Plan / Task State | 当前执行计划、完成状态和下一步 | 每轮或任务变化 |
| Skills | 被选择的技能说明 | 按需加载 |
| Retrieved Context | 文件、符号、行号、引用和错误 | 按需加载 |
| Tools | 当前 Agent 实际可用的工具 Schema | 按权限和 Agent 角色 |

## 9.3 Prompt Assembler 设计要求

- 输入为结构化 `PromptContext`，而不是业务代码中散落的字符串拼接。
- 每个 Prompt Fragment 有来源、版本、优先级和 Token 估算。
- Prompt 组装结果可在开发模式下审计，但密钥、用户隐私和敏感文件内容必须脱敏。
- 冲突检测：项目指令、Skill、任务指令出现矛盾时，应优先遵循安全策略和用户当前明确指令，并把冲突暴露出来。
- 不要把权限规则只写入 Prompt；实际执行前仍需 Permission Engine。
- 尽可能保持稳定前缀，便于模型 Provider 利用 Prompt Caching（具体能力依 Provider 而定）。

## 9.4 任务类型

初步建议：

- `CREATE_PROJECT`
- `CREATE_PAGE`
- `ADD_FEATURE`
- `MODIFY_UI`
- `FIX_BUG`
- `REFACTOR`
- `ANALYZE_PROJECT`
- `CODE_REVIEW`
- `BUILD_AND_VERIFY`
- `DEPLOY_STATIC_SITE`

Task Classifier 的结果仅用于策略与候选 Skills 选择；不应取代模型的后续动态决策。

---

# 10. Code Retrieval：理解和定位现有代码

## 10.1 目标

让 Agent 在不读取整个项目的情况下，准确找到当前任务涉及的文件、组件、符号和引用关系。

## 10.2 分阶段检索方案

### Phase A：文件索引与精确搜索

- 文件树扫描。
- Git 忽略文件和项目忽略规则。
- 关键词 / 正则检索。
- 文件类型、大小、修改时间元数据。
- 限制命中数量和返回 Token。

初期可以用 ripgrep 等本地成熟工具；要提供 Windows、macOS、Linux 跨平台适配。

### Phase B：代码符号索引

根据语言和文件类型引入 Tree-sitter 或相应 AST Parser：

- Vue SFC：template / script / style 分区。
- TypeScript / JavaScript：函数、类、变量、import、export。
- JSX / TSX：组件定义和引用。
- CSS：选择器、变量和媒体查询。
- JSON：依赖、路由配置和项目配置。

### Phase C：关系检索

- 组件引用关系。
- 路由到页面的映射。
- import / export 关系。
- CSS 类名和组件引用。
- API / Store / 类型定义关联。

### Phase D：语义检索（Deferred）

当精确检索和 AST 检索的召回不足时，再加入 Embedding 和向量检索。语义检索不能替代路径、符号和精确文本检索。

## 10.3 检索工具

| Tool | 输入 | 输出 |
|---|---|---|
| `workspace.list_files` | glob、目录、限制 | 文件树 / 元数据 |
| `code.search_text` | query、glob、limit | 命中路径、行号、片段 |
| `code.search_symbol` | symbol、language | 符号定义和位置 |
| `code.find_references` | symbol / file | 引用位置和上下文 |
| `code.read_file` | path、startLine、endLine | 指定范围内容 |
| `code.read_vue_component` | path、section | Vue template / script / style |
| `code.get_project_map` | scope | 路由、组件、依赖概览 |
| `code.get_file_summary` | path | 文件职责、导出、关键依赖摘要 |

## 10.4 检索结果格式

每个返回片段应包含：

- Project ID / Workspace ID。
- 规范化相对路径。
- 行号范围。
- 文件 Hash / Version。
- 命中原因（精确词、符号、引用、语义）。
- 截取片段和 Token 估算。

模型修改文件之前，应检查文件版本是否变化，避免基于过期上下文进行覆盖。

---

# 11. Tool Registry、权限和 Hooks

## 11.1 统一 Tool Contract

每个工具有统一元数据：

```java
public interface AgentTool {
    ToolDescriptor descriptor();
    ToolResult execute(ToolExecutionContext context, JsonNode arguments);
}
```

建议 `ToolDescriptor` 至少包含：

- `name`
- `description`
- `inputSchema`
- `category`
- `requiredPermissions`
- `riskLevel`
- `readOnly`
- `idempotent`
- `timeout`
- `supportedAgentRoles`
- `resultTruncationPolicy`

工具执行返回统一 `ToolResult`，包括成功标志、结构化数据、可读摘要、错误类型、耗时和引用资源。

## 11.2 工具分类

### Workspace Tools

- list / read / search files
- write / patch / move / delete
- diff / snapshot / restore

### Code Intelligence Tools

- search symbol
- find references
- inspect routes
- inspect dependencies

### Execution Tools

- run npm / pnpm / yarn command
- build / test / lint
- start preview server
- browser inspect / screenshot

### Asset Tools

- image search
- image generation provider adapter
- logo / illustration / icon lookup

### Planning / Agent Tools

- update plan
- update task status
- spawn subagent
- collect subagent result
- request user approval

## 11.3 权限模型

建议权限采用三类决策：

- `ALLOW`：自动允许。
- `ASK`：等待用户批准。
- `DENY`：直接拒绝。

并提供工作模式默认策略：

| 行为 | Quick | Plan | Build |
|---|---|---|---|
| 读取当前项目文件 | ALLOW | ALLOW | ALLOW |
| 搜索代码 / 读取符号 | ALLOW | ALLOW | ALLOW |
| 写入当前 Workspace | ALLOW（可配置） | DENY | ALLOW（按范围） |
| 删除文件 | ASK | DENY | ASK |
| 安装依赖 | ASK 或受控白名单 | DENY | ASK / 受控白名单 |
| 执行任意 Shell | ASK | DENY | ASK |
| 访问项目外路径 | DENY | DENY | DENY（显式授权例外） |
| 网络访问 | 按工具和域名规则 | 默认 DENY | ASK / 白名单 |
| 对外部署 | ASK | DENY | ASK |
| 修改密钥 / 凭据 | DENY | DENY | DENY 或专用授权流程 |

权限评估顺序建议：

1. 全局安全策略和明确 Deny。
2. Workspace Root / Path Guard。
3. 用户和项目级 Permission Rule。
4. 当前工作模式策略。
5. Agent Role 工具范围。
6. 风险等级和用户审批。
7. Hook 的额外校验。

Claude Code 公开权限文档展示了按工具、参数和工作目录配置规则，并通过 Hooks 扩展执行前后的控制。[5] Yu 应借鉴其“权限由运行时强制执行”的思路，但必须实现自己的授权策略。

## 11.4 Hooks

建议提供生命周期：

- `RUN_START`
- `CONTEXT_ASSEMBLED`
- `BEFORE_TOOL_EXECUTION`
- `AFTER_TOOL_EXECUTION`
- `BEFORE_FILE_WRITE`
- `AFTER_FILE_WRITE`
- `BEFORE_COMMAND_EXECUTION`
- `AFTER_COMMAND_EXECUTION`
- `BEFORE_BUILD`
- `AFTER_BUILD`
- `RUN_COMPACTION`
- `RUN_COMPLETED`
- `RUN_FAILED`

Hook 主要用于：

- 文件操作检查。
- 自动格式化。
- 写入后记录快照。
- 构建前检查依赖和配置。
- 工具执行审计。
- 阻止特定危险命令。

Hook 不能绕过 Permission Engine；Hook 返回 ALLOW 不意味着自动获得权限。

---

# 12. Workspace 与文件安全

## 12.1 Workspace 是项目的唯一文件边界

每个项目有一个稳定的 Workspace Root。所有文件操作都必须通过 Workspace Service，而不是让各 Tool 自己拼接绝对路径。

建议目录：

```text
YU_DATA_HOME/
  workspaces/
    <project-id>/
      project/                 # 被生成 / 被编辑的前端项目
      .yu/                     # Yu 管理的数据
        PROJECT.md
        rules/
        memory/
        plans/
        summaries/
        events/
        indexes/
        snapshots/
```

`.yu/` 中哪些内容可以进入生成项目压缩包，必须显式配置；默认不进入 ZIP 和部署产物。

## 12.2 WorkspacePathResolver

任何路径必须经过：

1. 拒绝空路径和非法编码。
2. 将相对路径以当前 Workspace Root 为基准解析。
3. `normalize()` 并检查是否仍位于 Root 下。
4. 对现存路径解析真实路径，检测符号链接是否逃逸 Root。
5. 创建文件时检查父目录真实路径。
6. 禁止访问保留路径（`.env`、凭据目录、`.git` 内部受保护文件等，按产品规则配置）。
7. 对文件大小、类型和操作频率设限。

不要允许模型通过参数指定任意绝对路径。

## 12.3 变更快照与回滚

每次批量写入前创建 Snapshot；工具执行后记录变更文件和 Hash。

- Snapshot 应支持按 Run 回滚。
- 对用户手动修改过的文件，不得在未检查版本的情况下覆盖。
- 文件 Patch 必须检查原始内容 Hash 或目标区块是否匹配。
- Snapshot 与 Git 分支 / Commit 不是同一回事；早期可以实现文件快照，后续再接入 Git Worktree。

---

# 13. SubAgent：角色、隔离和协作

## 13.1 设计原则

第一阶段不追求 Agent 数量。SubAgent 只有在能降低主上下文开销、并行处理相对独立任务或提供专业检查时才启动。

Claude Code 的公开文档说明，Subagent 可以运行在独立上下文窗口，使用独立 Prompt 和工具范围，主会话接收其结果摘要；工具范围也可以按角色限制。[6]

Yu 应实现相同的核心原则，但将工作区写入权收紧。

## 13.2 初期 Agent 角色

| Agent | 主要职责 | 默认工具权限 | 默认是否写项目 |
|---|---|---|---|
| Planner Agent | 需求澄清、任务分解、执行计划 | Project Read / Retrieval | 否 |
| Explorer Agent | 代码库探索、查找文件和依赖 | Read / Search / AST | 否 |
| Design Agent | 视觉规范、布局和组件方案 | Read / Asset Search | 否 |
| Coding Agent | 按任务实现代码 | Read / Search / Write / Patch | 是，受任务范围限制 |
| Review Agent | 检查差异、逻辑和安全问题 | Read / Diff / Search | 否 |
| Testing Agent | 构建、测试、浏览器检查 | Sandbox / Browser | 默认否 |
| Asset Agent | 图片、Logo、插画素材收集 | Asset Tools | 否 |

初期建议优先实现 Planner、Explorer、Coding、Review、Testing 五种角色。Design 和 Asset 可以先作为 Skill + Tool，不一定独立成为 Agent。

## 13.3 SubAgent 上下文隔离

每个子 Agent 具备：

- 独立 System Prompt。
- 独立 Task Input。
- 独立 Context Window。
- 限定的 Project Context / Memory Snapshot。
- 独立 Skill Set。
- 独立 Tool Allowlist。
- 独立 Token Budget 和最大轮数。
- 明确的交付 Schema。

主 Agent 不应复制整个聊天历史给所有子 Agent。只传递完成该子任务所需的最小上下文。

## 13.4 任务委托协议

```json
{
  "subTaskId": "subtask-uuid",
  "parentRunId": "run-uuid",
  "agentRole": "EXPLORER",
  "goal": "定位个人主页和作品卡片的数据来源",
  "inputContext": {
    "projectId": "project-uuid",
    "userRequest": "增加作品展示区",
    "constraints": ["只读，不修改文件"]
  },
  "allowedTools": ["workspace.list_files", "code.search_text", "code.read_file"],
  "writeScope": [],
  "maxTurns": 8,
  "tokenBudget": 12000,
  "expectedOutput": "CodeExplorationReport"
}
```

## 13.5 标准输出

```json
{
  "status": "COMPLETED",
  "summary": "主页由 HomeView.vue 渲染，作品数据来自 projects.js",
  "findings": [
    {
      "path": "src/views/HomeView.vue",
      "lineStart": 32,
      "lineEnd": 87,
      "reason": "主页主要内容区域"
    }
  ],
  "risks": ["作品卡片样式来自全局 CSS，新增样式需限制作用域"],
  "recommendedNextSteps": ["新增 ProjectsSection.vue"]
}
```

## 13.6 文件写入隔离策略

推荐优先级：

1. **并行只读分析：** 多个 Explorer / Review Agent 可并行。
2. **独立目录产物：** 设计稿、分析报告和素材清单可独立生成。
3. **文件范围锁：** Coding Agent 领取明确的写入文件集合。
4. **Patch 汇总：** 多个 Agent 生成 Patch，主 Agent 检查冲突后应用。
5. **Git Worktree：** 当需要真正并行修改代码时，为子任务创建独立 Worktree 或分支。

初期不允许多个 Coding Agent 无协调地写同一个 Workspace 文件。

---

# 14. Sandbox、构建和浏览器验证

## 14.1 Sandbox 是必需的基础设施

模型生成的代码、配置和 npm 依赖都属于不可信输入。不能直接在 Spring Boot 主进程权限下执行。

Sandbox 至少提供：

- 独立临时工作目录或容器。
- CPU、内存、磁盘和执行时间限制。
- 默认非 root 用户。
- 不挂载 Docker Socket。
- 不暴露宿主机凭据和环境变量。
- 网络默认关闭或白名单控制。
- 进程树可终止。
- 构建输出可捕获、截断和归档。
- 任务完成后能够清理环境。

## 14.2 构建流程

```text
Workspace Snapshot
      │
      ▼
创建 Sandbox
      │
      ▼
复制 / 挂载项目只读或受控工作副本
      │
      ▼
安装依赖（受控网络）
      │
      ▼
执行 build / lint / test
      │
      ▼
收集日志和产物
      │
      ▼
Result Validator
      │
      ├── 成功 → 记录验证结果
      └── 失败 → 整理错误上下文交给 Agent 修复
```

## 14.3 浏览器验证

目标不应停留在 `npm run build` 成功。前端项目还需要浏览器验证：

- 服务能够启动。
- 页面能正常加载。
- 路由可访问。
- Console 没有关键运行时错误。
- 主要交互可工作。
- 桌面和移动端布局没有明显溢出。
- 图片和静态资源路径正确。

初期可通过 Playwright 建立可重复的基础检查；截图与视觉回归作为后续增强能力。

---

# 15. Local-first / Cloud-optional 存储

## 15.1 本地模式

默认数据结构：

```text
~/.yu-ai-code-mother/
  config/
    settings.json
    models.json
  users/
    local-user/
      memory/
  workspaces/
    <project-id>/
  sessions/
    <session-id>/
      messages.jsonl
      runs/
        <run-id>.jsonl
  cache/
    model-metadata/
    skill-index/
```

本地模式：

- 文件系统是项目源码的权威来源。
- JSONL 保存会话消息和执行事件，便于追加、检查和恢复。
- SQLite 可选，用于索引、项目列表、搜索元数据、运行记录查询；不是启动前置要求。
- Redis 不作为 Local Mode 的必需组件。
- API Key 使用系统凭据管理或加密配置，不明文写入 Project Workspace。

## 15.2 云端模式

云端可增加：

- 用户 / 组织 / 项目权限。
- PostgreSQL 或 MySQL 保存元数据、会话索引和账单。
- 对象存储保存 ZIP、截图、构建产物和快照。
- Redis 作为可选缓存、短期状态或任务调度组件。
- 独立 Worker / Sandbox 执行构建和代码命令。

## 15.3 Persistence Port

建议定义接口而不是让 Runtime 直接依赖 MyBatis：

```java
public interface ProjectRepository { /* project metadata */ }
public interface ConversationRepository { /* messages and sessions */ }
public interface RunEventStore { /* append and replay events */ }
public interface MemoryStore { /* user / project / session memory */ }
public interface WorkspaceProvider { /* local or remote workspace */ }
public interface ArtifactStore { /* zip / screenshot / build artifacts */ }
```

Local / Cloud 分别提供 Adapter。

---

# 16. 统一事件协议与前端交互

## 16.1 SSE 事件

目前项目的流式输出分为简单文本 Flux 和 Vue TokenStream JSON 消息两套，建议统一为显式事件协议。

事件类型建议：

| 事件 | 用途 |
|---|---|
| `run.started` | Run 开始 |
| `run.status` | 状态变化 |
| `assistant.delta` | 助手文本增量 |
| `plan.created` | 计划已生成 |
| `plan.updated` | 计划更新 |
| `approval.required` | 需要用户审批 |
| `tool.started` | 工具开始 |
| `tool.completed` | 工具完成 |
| `tool.failed` | 工具失败 |
| `file.changed` | 文件变更摘要 |
| `task.updated` | Task 状态变化 |
| `subagent.started` | 子 Agent 开始 |
| `subagent.completed` | 子 Agent 完成 |
| `context.compacted` | 上下文压缩完成 |
| `validation.started` | 验证开始 |
| `validation.completed` | 验证结果 |
| `artifact.created` | 生成产物 |
| `run.completed` | Run 成功结束 |
| `run.failed` | Run 失败 |
| `run.cancelled` | Run 取消 |

事件统一包含：`eventId`、`runId`、`conversationId`、`projectId`、`timestamp`、`sequence`、`type`、`payload`。

## 16.2 前端核心页面

- **Project Home：** 项目列表、创建、最近运行、状态。
- **Agent Workspace：** 对话、工作模式、计划、工具事件时间线。
- **Preview：** 浏览器预览，支持桌面 / 平板 / 移动端。
- **Files：** 文件树、文件查看、差异对比。
- **Plan Panel：** 计划步骤、审批、执行进度。
- **Skills / Settings：** 模型、技能、项目规则、权限设置。
- **Run History：** 历史运行、错误、产物、恢复入口。

前端应展示可解释的执行进度和工具动作，但不要把模型内部私有推理链当作产品日志展示。对外输出应是行动摘要、依据、文件变更和验证结果。

---

# 17. 建议的 Java Package 结构

当前项目是单体 Spring Boot。第一轮不必急着拆微服务，但 Java 包结构应围绕领域边界重整。

```text
com.zmt.yuaicodemothertry
│
├── application/
│   ├── project/
│   ├── conversation/
│   ├── run/
│   ├── artifact/
│   └── deployment/
│
├── agent/
│   ├── runtime/
│   │   ├── AgentRuntime.java
│   │   ├── AgentLoop.java
│   │   ├── RunStateMachine.java
│   │   └── RunController.java
│   ├── mode/
│   ├── plan/
│   ├── context/
│   │   ├── ContextManager.java
│   │   ├── ContextAssembler.java
│   │   ├── TokenBudgetManager.java
│   │   └── ContextCompactor.java
│   ├── prompt/
│   ├── memory/
│   ├── skill/
│   ├── tool/
│   │   ├── registry/
│   │   ├── executor/
│   │   └── schema/
│   ├── permission/
│   ├── hook/
│   ├── subagent/
│   └── validation/
│
├── model/
│   ├── gateway/
│   ├── provider/
│   ├── request/
│   └── response/
│
├── workspace/
│   ├── domain/
│   ├── service/
│   ├── filesystem/
│   ├── snapshot/
│   └── retrieval/
│
├── sandbox/
│   ├── api/
│   ├── docker/
│   ├── process/
│   └── preview/
│
├── persistence/
│   ├── local/
│   └── cloud/
│
├── transport/
│   ├── http/
│   └── sse/
│
├── observability/
│   ├── metrics/
│   ├── tracing/
│   └── audit/
│
└── shared/
    ├── exception/
    ├── json/
    └── util/
```

建议先保持模块化单体：接口清晰、依赖单向、可单测。只有 Sandbox Worker 等隔离要求明确的部分，才考虑进程或容器级拆分。

---

# 18. 初步 API 设计

以下是概念接口，不代表现有 API 需要全部原样保留。

| Method | Endpoint | 作用 |
|---|---|---|
| `POST` | `/api/projects` | 创建项目 |
| `GET` | `/api/projects/{projectId}` | 项目详情 |
| `GET` | `/api/projects/{projectId}/files` | 获取文件树 |
| `POST` | `/api/projects/{projectId}/conversations` | 创建对话 |
| `GET` | `/api/conversations/{conversationId}` | 对话详情 |
| `POST` | `/api/conversations/{conversationId}/runs` | 创建 Run，传入消息和模式 |
| `GET` | `/api/runs/{runId}/events` | SSE 事件流 / 恢复事件 |
| `POST` | `/api/runs/{runId}/cancel` | 取消 Run |
| `POST` | `/api/runs/{runId}/approve` | 审批工具操作或 Plan |
| `GET` | `/api/runs/{runId}` | Run 状态和摘要 |
| `GET` | `/api/projects/{projectId}/artifacts` | 查看产物 |
| `POST` | `/api/projects/{projectId}/export` | 导出 ZIP |
| `POST` | `/api/projects/{projectId}/preview` | 启动预览 |

Run 创建请求草案：

```json
{
  "message": "给我的个人主页增加作品展示区域",
  "mode": "AGENT_BUILD",
  "modelProfile": "default-coding",
  "approvalPolicy": "SAFE_AUTONOMY",
  "attachments": [],
  "options": {
    "browserVerification": true,
    "autoCompaction": true
  }
}
```

不建议把原始提示词、文件内容和工具调用参数塞入 URL Query；统一改为 POST JSON 请求，SSE 只负责事件订阅。

---

# 19. 关键数据模型草案

| 对象 | 关键字段 |
|---|---|
| Project | id、name、root、stack、createdAt、updatedAt、settings |
| Conversation | id、projectId、title、createdAt、updatedAt、status |
| Message | id、conversationId、role、content、attachments、createdAt |
| Run | id、conversationId、mode、status、goal、modelProfile、startedAt、finishedAt |
| RunEvent | id、runId、sequence、type、payload、timestamp |
| Plan | id、runId、version、goal、status、assumptions、risks |
| Task | id、planId、title、status、dependencies、writeScope |
| ToolCall | id、runId、toolName、arguments、status、resultRef、duration |
| FileChange | id、runId、path、operation、beforeHash、afterHash、snapshotId |
| MemoryItem | id、scopeType、scopeId、category、content、sourceRefs、version、status |
| SkillDefinition | name、version、description、source、path、enabled |
| SubAgentRun | id、parentRunId、role、contextRef、toolPolicy、status、result |
| Artifact | id、projectId、runId、type、path、hash、createdAt |

注意：大型文件、完整工具结果和二进制产物不要全部存入普通数据库字段；优先保存在文件系统或对象存储，数据库 / JSONL 记录引用和元数据。

---

# 20. 迁移与实施路线

## Phase 0：审计、设计和基线测试

目标：冻结 2.0 的核心术语、边界和验收标准，避免边写边改架构。

工作项：

- 补充完整仓库文件级审计。
- 建立现有生成链路端到端测试和基准样例。
- 确认模型 Provider、依赖版本和被覆盖的 LangChain4j 内部源码。
- 明确 Local Mode / Cloud Mode 的第一阶段边界。
- 定义 Run、Event、Project、Workspace 的数据结构。

交付：本架构文档 v1.0、ADR、迁移清单、测试集。

## Phase 1：统一 Agent Runtime

目标：建立唯一生产入口。

工作项：

- Run Manager 和 Run State Machine。
- Model Gateway。
- Agent Loop。
- Tool Registry。
- Permission Engine 基础版。
- Workspace API。
- 统一 SSE 事件协议。
- Quick / Plan / Build 三种模式。

验收：

- 一个 Agent Loop 能调用模型、执行工具、接收结果并继续。
- Plan 模式真实禁止写文件。
- Run 能取消、失败和正确结束。
- 所有工具事件均能在前端看到。
- HTML / Multi-file / Vue 生成不再有三套独立业务主链路。

## Phase 2：Workspace、Memory 和 Context Compaction

目标：实现跨轮和跨会话项目连续性。

工作项：

- 文件系统 Workspace。
- Project Instructions。
- Conversation Event Journal。
- User / Project / Session / Working Memory。
- Token Budget Manager。
- Context Assembler。
- Context Compactor。
- Session Resume。

验收：

- 多轮修改不依赖最近 20 条消息完整保留所有事实。
- 压缩后能继续完成任务，不丢失当前计划、约束和待办。
- 进程重启后能恢复项目和历史 Run 状态。

## Phase 3：Skills 和 Code Retrieval

目标：让 Agent 按任务加载能力并快速理解项目。

工作项：

- Skill Catalog / Parser / Loader。
- Level 1 / 2 / 3 渐进式披露。
- Vue / React / HTML / Design / Responsive / Debugging 基础 Skills。
- 文件索引、ripgrep 搜索。
- Vue SFC 和 TS / JS 符号索引。
- Patch Tool 和文件版本校验。

验收：

- 简单任务不会加载无关 Skill。
- Agent 能准确定位文件并说明修改依据。
- 修改已有项目时优先读取相关文件，不重新生成整个项目。

## Phase 4：Sandbox、验证和 SubAgent

目标：安全且可控地完成复杂任务。

工作项：

- Sandbox Worker。
- Build / Test / Browser Verification。
- Explorer / Planner / Coding / Review / Testing SubAgents。
- 子 Agent Context Isolation。
- 工具权限白名单和文件写入范围。
- Snapshot / Restore。
- 并发冲突检测和 Patch Merge。

验收：

- 构建不在宿主机敏感权限下直接执行。
- 子 Agent 不会越权访问项目外文件。
- 并行只读研究可以稳定运行。
- 并行写入冲突能够检测并阻止错误覆盖。

## Phase 5：产品化

目标：降低其他用户使用门槛。

工作项：

- 本地安装和配置向导。
- 用户自定义模型和 API Key。
- 项目预览、ZIP 导出。
- 静态部署 Adapter。
- 云端账号和项目同步（可选）。
- BaaS Connector（按需）。
- 用量、Token 成本、模型和工具观测。

验收：

- 新用户无需自行部署 MySQL / Redis 即可在 Local Mode 使用。
- 能从需求到可预览的静态前端项目完成完整闭环。
- 云端能力不会强制改变本地项目格式。

---

# 21. 验收用例与评测集

必须建立固定任务集，避免重构后只凭主观感觉判断“变聪明了”。

| ID | 场景 | 核心验收点 |
|---|---|---|
| T01 | 从零生成个人主页 | 结构完整、视觉一致、可预览 |
| T02 | 生成多页面产品官网 | 路由、导航、页面跳转正确 |
| T03 | 对现有页面调整主题 | 只修改相关文件，不破坏其他页面 |
| T04 | 添加一个新功能模块 | 先检索再修改，复用既有模式 |
| T05 | 长对话连续修改 | 压缩后仍保留关键需求和决策 |
| T06 | 重启服务后恢复任务 | Conversation / Run / Workspace 可恢复 |
| T07 | Plan Mode 请求创建文件 | 写工具调用被服务端拒绝 |
| T08 | 模型请求访问 `../../` | 路径逃逸被阻断 |
| T09 | 模型生成恶意 npm lifecycle | Sandbox 限制其访问宿主机和网络 |
| T10 | 构建失败 | 错误可追踪，Agent 能定位和修复 |
| T11 | SubAgent 并行探索 | 主上下文只接收有用摘要 |
| T12 | SubAgent 试图越权写文件 | 工具权限和文件范围阻止操作 |
| T13 | 不相关 Skill 很多 | Catalog 可见，正文不加载 |
| T14 | 项目从 Vue 切换 React | 技术栈 Skills 和工程模板正确选择 |
| T15 | 导出网站 | ZIP 不包含 `.yu` 私有数据和密钥 |

建议记录指标：任务成功率、构建通过率、首次生成成功率、平均修复轮数、平均 Token、Run 总耗时、工具调用次数、检索命中率、压缩后任务恢复成功率、用户手动回滚次数。

---

# 22. 风险清单

| 风险 | 影响 | 缓解方案 |
|---|---|---|
| 一次性重写范围过大 | 项目长期无法稳定交付 | 按 Phase 迁移，保留可运行基线 |
| Agent Loop 无上限 | Token 和成本失控 | maxTurns、时间预算、Token Budget、循环检测 |
| Memory 写入错误 | 后续任务持续被错误事实误导 | 来源引用、置信度、版本、用户可编辑 |
| Skill 提示词膨胀 | 上下文成本增加 | 渐进式披露、内容长度控制、加载统计 |
| SubAgent 并发修改 | 文件覆盖和冲突 | 只读优先、写范围、Patch Merge、Worktree |
| Tool 权限过宽 | 破坏项目或宿主机 | Permission Engine、路径边界、Sandbox |
| npm 执行不隔离 | 供应链或宿主机风险 | 容器隔离、网络限制、非 root |
| 双 Runtime 长期并存 | 维护复杂和行为不一致 | 唯一生产入口、迁移后废弃旧链路 |
| 框架依赖版本不一致 | 运行和升级不稳定 | Maven dependency convergence / 兼容性测试 |
| 模型 Provider 差异 | 工具调用和结构化输出不一致 | Model Gateway + Provider Capability |

---

# 23. 当前需要讨论并确认的架构决策

以下问题不应由实现阶段临时决定，建议在 Phase 0 逐个确认。

| ID | 问题 | 当前建议 | 状态 |
|---|---|---|---|
| ADR-001 | 主 Agent 编排采用什么？ | 自定义 Agent Loop；LangGraph4j 暂不作为主聊天执行入口 | [PROPOSED] |
| ADR-002 | 第一阶段是否同时支持 Local / Cloud？ | 先保证 Local-first 的存储抽象，先完成当前 Spring Boot 云端/本地开发形态之一，避免双端并行开发 | [OPEN] |
| ADR-003 | 本地项目元数据存储？ | 文件系统 + JSONL；SQLite 可选 | [PROPOSED] |
| ADR-004 | Skill 格式？ | 兼容 Agent Skills 的 `SKILL.md` + YAML Frontmatter + references | [PROPOSED] |
| ADR-005 | Code Retrieval？ | ripgrep + 文件索引优先，Tree-sitter 后续加入 | [PROPOSED] |
| ADR-006 | SubAgent 第一阶段是否并行写入？ | 不允许；先并行只读分析和单写者 | [DECIDED 候选] |
| ADR-007 | 构建 Sandbox？ | Docker / 隔离 Worker；本地模式也不得直接执行不可信脚本 | [PROPOSED] |
| ADR-008 | 项目版本管理？ | 第一阶段快照，后续 Git Worktree / Branch | [PROPOSED] |
| ADR-009 | 前端技术栈？ | 原生 HTML、Vue 3、React 三类首发；用户可选择，Agent 不应擅自改变已有项目栈 | [PROPOSED] |
| ADR-010 | 长期记忆是否引入向量数据库？ | 第一阶段不引入，先结构化 + 关键词 / 标签检索 | [PROPOSED] |
| ADR-011 | 图片素材策略？ | Asset Tool Provider 化；尊重来源、授权和用户指定资源 | [OPEN] |
| ADR-012 | 部署策略？ | 先 ZIP / 静态文件，后接静态托管 Provider | [PROPOSED] |

---

# 24. 参考资料

以下链接均指向 Claude Code 或相关官方公开文档。引用用于说明公开产品行为和设计参考，不表示 Yu 的实现与其内部代码相同。

1. **How Claude Code works** — Agentic Loop、工具类别、上下文与工具扩展：  
   https://code.claude.com/docs/en/how-claude-code-works
2. **Common workflows** — Plan before editing、Subagent 委托、Worktree 并行：  
   https://code.claude.com/docs/en/common-workflows
3. **How Claude remembers your project** — CLAUDE.md 与 Auto Memory 的职责差异、规则文件：  
   https://code.claude.com/docs/en/memory
4. **Extend Claude with skills** — Skill Frontmatter、Skill 生命周期和按需加载：  
   https://code.claude.com/docs/en/skills
5. **Configure permissions** 与 **Hooks reference** — 权限规则和生命周期 Hook：  
   https://code.claude.com/docs/en/permissions  
   https://code.claude.com/docs/en/hooks
6. **Create custom subagents** — 子 Agent 的工具限制、Prompt、Model、Skill 和 Hook 配置：  
   https://code.claude.com/docs/en/sub-agents
7. **Explore the context window** — 上下文组成、Skill 描述、文件读取和 Subagent 上下文隔离示例：  
   https://code.claude.com/docs/en/context-window
8. **Claude Code overview** — 产品能力、MCP、Skills、Hooks 和项目指令：  
   https://code.claude.com/docs/en/overview
9. **Agent Skills specification** — 可移植 Skill 文件格式规范：  
   https://agentskills.io/specification

---

# 25. 本文档的下一轮修订重点

建议下一轮不再重复讨论宏观理念，而是直接把以下部分从“提案”推进到“接口级设计”：

1. **Agent Runtime 类图与接口契约：** `AgentRuntime`、`AgentLoop`、`RunContext`、`ToolCall`、`RunStateMachine`。
2. **Context / Memory 详细数据结构：** 消息、事件、摘要、Memory Item、来源引用和冲突合并规则。
3. **Skill Runtime：** Frontmatter Schema、Catalog、Loader、Reference Loader、Skill 与工具权限的关系。
4. **Workspace / Tool 安全接口：** 路径解析、读写、Patch、Snapshot、Permission Decision。
5. **SubAgent 协议：** 创建、输入上下文、工具白名单、写范围、预算、结果 Schema、取消和恢复。
6. **旧项目迁移清单：** 将当前 Java 类逐个映射到新模块，明确保留、拆分、废弃和重写。

> **总体结论：** Yu 2.0 的核心竞争力不应是“能调用多少个模型、拥有多少个 Agent”，而是能否像成熟的 Agentic Coding 工具一样，可靠地理解项目、管理上下文、按需调用能力、安全地修改文件，并通过真实验证交付一个可运行的前端项目。Claude Code 提供了优秀的参考范式；Yu 需要在此前提下，围绕前端项目生成、可视化预览、静态交付和低使用门槛形成自己的产品特色。

---

# 15. v0.2 阶段一决策记录：双路径前端生成产品

> 本章是 v0.2 新增的权威决策记录。若本文档前文与本章冲突，以本章为准。后续模块设计必须遵守这里已经确认的产品边界。

## 15.1 已确认的五项决策

| 编号 | 决策 | 状态 | 对架构的影响 |
|---|---|---|---|
| D-001 | 浏览器为主，允许可选本地运行时 | **[DECIDED]** | 采用 Host Adapter；Browser Host 是默认实现，Local Runtime Host 是增强实现 |
| D-002 | 同时支持用户 Key 和未来官方云端服务 | **[DECIDED]** | 模型接入抽象为 Provider；BYOK 与 Official Gateway 是不同 Provider Adapter |
| D-003 | OpenAPI 文档为主，源码作为补充 | **[DECIDED]** | Backend Knowledge 以 API Contract 为权威输入，源码用于补充解释和校验 |
| D-004 | Vue 3 + TypeScript 为默认技术栈，后续扩展 React | **[DECIDED]** | MVP 只保证 Vue 3 工程能力；React 作为后续 Framework Adapter，不进入第一版验收范围 |
| D-005 | 项目完全本地保存，手动 ZIP 备份 | **[DECIDED]** | 不建设项目云存储、账号系统和数据库；使用浏览器本地持久化并提供完整导入/导出 |

## 15.2 产品定位修订：不是二选一，而是两条生成路径

用户补充明确：不能因为增加“后端项目资料 → 业务前端”的能力，就放弃最初“通过 AI 快速呈现想法、生成个人网站/企业网站”的产品价值。

**因此 2.0 必须同时支持两条并列的生成路径，并允许同一个项目从一条路径演进到另一条路径。**

### Path A：Idea-to-Frontend（自由创作型）

适用场景：

- 个人主页、个人作品集、简历站、技术博客。
- 企业官网、产品介绍页、品牌展示页、活动页。
- 游戏、交互式故事、可视化 Demo、产品原型。
- 后台界面视觉原型、尚无真实 API 的业务概念验证。

输入：自然语言需求、参考图片/网站截图、素材、设计偏好、页面与交互说明。

输出：Vue 3 + TypeScript + Vite 项目（MVP 默认）；需要时可生成纯静态 HTML 页面。没有后端资料时，Agent 应使用本地状态、Mock 数据或浏览器存储实现可演示交互，不应臆造真实服务器能力。

### Path B：Backend-to-Frontend（后端驱动型）

适用场景：用户已经有 Java / Spring Boot 或其他后端服务，但缺少前端页面。

输入优先级：

1. OpenAPI / Swagger JSON 或 YAML：接口路径、HTTP 方法、参数、请求体、响应 Schema、安全方案、标签和示例。
2. Controller / Router 源码：补充实际路由、权限逻辑和文档遗漏。
3. DTO / Request / VO / Response：补充真实请求和响应模型。
4. Entity / Enum：帮助理解领域对象和业务状态，但不能直接等同 API Contract。
5. Markdown / TXT / 数据字典 / 业务说明：补充业务流程、角色和约束。

输出：页面、路由、组件、API Client、TypeScript 类型、认证接入点、Mock Adapter、真实 API Adapter 和联调说明。

### Path C：Hybrid Evolution（混合演进型）

这是两条路径的自然组合，不需要成为独立 Agent 架构。用户可以先生成个人作品集或业务原型，后续再上传 OpenAPI 文档，把 Mock 数据逐步替换为真实 API；也可以先从 API 生成管理系统，再继续通过自然语言调整视觉与交互。

**三条路径共享同一个 Agent Runtime、Workspace、Memory、Skill System、Code Retrieval 和 Preview Host。** 差异主要体现在输入资料、规划模板、API Contract 是否存在，以及最终使用 Mock 还是 Real API。

## 15.3 运行时策略：Browser-first，不等于只能生成静态网页

需要把“生成器宿主运行环境”和“用户生成的网站运行环境”分开考虑。

### A. 页面呈现与预览分级

| 项目类型 | 推荐预览方式 | 是否需要 Node Runtime |
|---|---|---|
| 单文件 HTML / CSS / JS | 独立 Sandbox iframe / 静态预览 | 否 |
| 简单多文件静态页面 | 静态资源预览服务器或隔离 iframe | 通常否 |
| Vue 3 + Vite + TypeScript | 浏览器内 Node Runtime（如 WebContainers） | 是，或使用功能受限的浏览器 Bundler |
| React + Vite（未来） | 同一 Node Runtime Host | 是，或使用功能受限的浏览器 Bundler |
| 依赖原生二进制、特殊 Node API、复杂脚本的工程 | 可选 Local Runtime | 通常需要 |

结论：纯浏览器可以保留原始的个人/企业网页生成能力。简单页面预览无需启动 Node；完整 Vue 工程可以考虑浏览器 Node Runtime。浏览器模式的限制主要出现在工程构建兼容性、系统级命令、文件访问、浏览器特性和资源限制，不是“不能生成网站”。

### B. Host Adapter 架构

```text
                    Frontend Studio UI
                            |
                       Agent Runtime
                            |
        +-------------------+-------------------+
        |                                       |
  Browser Host Adapter                  Local Runtime Adapter
        |                                       |
  - OPFS / IndexedDB                     - 本地文件系统
  - Browser Model Provider               - Node 命令执行
  - WebContainer / Bundler               - 本地构建与测试
  - Browser File Picker                  - OS Credential Store（可选）
  - Sandbox Preview                      - 本地预览服务
        |                                       |
        +-------------------+-------------------+
                            |
                      Workspace API
```

Agent Runtime 不能直接调用 `window`、Node `fs` 或进程 API。所有环境相关操作必须经由 Host Capability Interface，例如：

- `WorkspaceFileSystem`：list / read / write / move / delete / diff。
- `ProcessRunner`：执行受允许列表约束的命令，Browser Host 可由 WebContainer 实现，Local Host 由本地进程沙箱实现。
- `PreviewRuntime`：启动、停止、刷新和读取预览状态。
- `PersistenceStore`：保存会话、项目、任务状态和索引。
- `SecretProvider`：提供临时模型 Key / API Token，禁止作为普通项目文件写入。
- `UserApproval`：对外部网络请求、真实 API 写入操作、高风险文件操作和本地命令请求用户授权。

### C. 三种服务形态

| 形态 | 定位 | 是否第一版实现 |
|---|---|---|
| Browser-only | 默认使用形态；Agent 在浏览器运行，项目本地保存 | **P0** |
| Browser + Local Runtime | 浏览器作为 UI，本地轻量进程提供文件、命令、模型凭证和构建能力 | 先定义接口，后实现（P1） |
| Browser + Official Model Gateway | 官方提供模型额度、模型代理、计费与速率控制；不保存用户项目源码 | 预留接口，未来阶段 |

注意：未来官方模型网关会需要一个受控的云端服务，但这不意味着 Yu 要变成用户业务后端平台。云端网关与用户生成项目的业务后端是两个完全不同的系统。

## 15.4 模型接入：Provider 抽象与 BYOK 风险

建议定义统一接口：

```ts
interface ModelProvider {
  id: string;
  capabilities: ModelCapabilities;
  stream(request: ModelRequest, signal?: AbortSignal): AsyncIterable<ModelEvent>;
  estimateTokens?(request: ModelRequest): Promise<TokenUsageEstimate>;
}
```

第一阶段至少区分：

- `BrowserBYOKProvider`：用户自带 Key，只有在供应商允许浏览器端请求、CORS 和相关条款满足时才启用。
- `LocalRuntimeProvider`：浏览器把请求交给用户本机 Runtime，由其安全读取本机密钥并调用模型。
- `OfficialGatewayProvider`：未来连接 Yu 官方模型网关，负责用户账户、额度和模型路由。

安全约束：

1. 不能把平台私有 API Key 写入浏览器前端代码。
2. 用户 BYOK Key 默认只保存在当前会话内存；用户主动要求记住时，也必须加密保存并明确提示浏览器本地数据可被同一用户环境中的恶意脚本访问。
3. Key 不得进入 Prompt、Chat History、Project Memory、项目源码、构建产物或 ZIP 包。
4. 生成项目的 Preview iframe 不得获得 Agent 模型供应商的 Key。
5. 某模型供应商不允许浏览器直连时，不得通过不安全的 CORS 代理规避；提示用户启用 Local Runtime 或未来官方 Gateway。

## 15.5 Backend Knowledge：从原始资料转换为可检索的接口知识

### A. 解析流水线

```text
OpenAPI / Swagger / Source ZIP / DTO / Entity / Docs
                         |
                  File Type Detection
                         |
                   Safe File Parsing
                         |
            Normalization + Provenance
                         |
              Backend Knowledge Graph
                         |
       +-----------------+------------------+
       |                 |                  |
   API Catalog      Domain Model       Business Context
       |                 |                  |
       +-----------------+------------------+
                         |
                Frontend Contract
                         |
       Page ↔ Feature ↔ API ↔ Schema Mapping
```

### B. 核心知识对象

- `ApiOperation`：operationId、path、method、summary、tags、parameters、requestBody、responses、security、deprecated。
- `SchemaDefinition`：类型、字段、必填、格式、枚举、引用、嵌套关系。
- `AuthScheme`：Bearer、API Key、Cookie、OAuth2/OpenID Connect 等声明；只记录方案，不保存密钥。
- `DomainEntity`：从 Entity/DTO/Schema 中归一化出的业务对象，并保留来源和可信等级。
- `BusinessRule`：角色权限、状态流转、字段约束、业务流程，必须标注资料来源。
- `PageApiMapping`：页面/功能与 API 操作、请求字段、响应字段之间的映射。
- `KnowledgeIssue`：缺失、冲突、过时、未证实或有歧义的知识点。

### C. 资料可信度与冲突策略

1. OpenAPI 是 API Contract 的首要来源，但不保证一定最新或完整。
2. Controller/DTO/VO 用于补充和交叉验证；若与 OpenAPI 冲突，应显式列出差异。
3. Entity 不得自动替代 Request/Response DTO。
4. 推测出来的业务行为必须标记为“推测”，不能伪装成确定事实。
5. 在 Plan 阶段列出阻塞性问题，允许用户确认后继续。
6. 对每个接口和字段保留来源文件、行号/JSON Pointer、解析时间和内容摘要，便于追溯。

## 15.6 前端生成的双数据模式：Mock Mode 与 Real API Mode

生成代码时必须将数据访问层从页面组件中剥离，避免页面直接散落 `fetch()`。

```text
src/
  api/
    client.ts
    auth.ts
    modules/
      user.ts
      order.ts
  contracts/
    openapi-types.ts
    schemas.ts
  mocks/
    handlers.ts
    fixtures/
  config/
    runtime.ts
```

- `Mock Mode`：使用本地 fixture / Mock Adapter，允许没有后端时完成页面预览和交互演示。
- `Real API Mode`：根据用户配置的 Base URL、认证方式和环境变量调用真实后端。
- 页面组件只依赖统一的 API Service，不直接判断当前是 Mock 还是真实接口。
- 构建产物不得包含用户上传的后端源码、OpenAPI 原始文件或密钥，除非用户显式选择导出相关文档。
- Mock 验证通过与真实 API 联调通过必须分开报告，不能混为一个“测试成功”。

## 15.7 浏览器存储和 ZIP 备份策略

| 数据 | 首选存储 | 说明 |
|---|---|---|
| 项目文件 | OPFS / Workspace File Adapter | 适合大量文本和二进制项目文件 |
| 项目元数据 | IndexedDB | 项目列表、技术栈、创建时间、版本摘要 |
| 对话历史 | IndexedDB | 原始消息和事件，不把压缩摘要当作唯一记录 |
| Agent 工作状态 | IndexedDB | Run、Task、Plan、Checkpoint |
| Project Memory | 项目 `.yu/` 文件 + IndexedDB 索引 | 可随项目一起 ZIP 导出 |
| 用户界面偏好 | localStorage | 主题、面板布局等小型设置 |
| 模型密钥 | 默认仅内存 | 禁止写入项目 ZIP；持久化密钥必须另行设计 |
| 项目备份 | ZIP | 包含源码、必要项目配置、可选 `.yu/` 记忆和计划 |

重要限制：OPFS 和 IndexedDB 都受浏览器存储配额、用户清理站点数据和浏览器策略影响。可以请求持久存储权限并显示空间使用情况，但不能承诺“浏览器数据永不丢失”。ZIP 导出/导入不是可有可无的功能，而是 P0 级数据保护能力。

建议 ZIP 结构：

```text
project-name.zip
  project/
    package.json
    src/
    public/
    ...
  .yu/
    project.json
    instructions.md
    memory/
    plans/
    tasks/
    conversations/      # 用户可选择是否纳入
  yu-manifest.json      # 格式版本、生成器版本、导出时间、校验信息
```

密钥、Cookie、Access Token、模型供应商 Key 默认绝不进入导出包。

## 15.8 真实后端联调：浏览器的边界必须讲清楚

### A. CORS 不是前端可以自行绕过的问题

Browser Real API Mode 直接从预览页面调用用户的 API。若预览页面与 API 不同源，目标 API 必须通过 CORS 允许相应 Origin、Method 和 Header。使用 Cookie 凭证时还需要正确配置 credentials 与具体 Origin，不能使用 `Access-Control-Allow-Origin: *` 配合凭证请求。

Yu 可以提供 CORS 诊断和针对 Spring Boot / Nginx 的配置建议，但不能声称纯浏览器能够绕过目标后端的 CORS。

### B. 浏览器不能安全保存服务端秘密

前端应用是公开分发到浏览器执行的代码。任何内嵌在生成代码中的 API Secret、数据库密码、服务端私钥都不能视为秘密。对于 OAuth，应优先使用适用于 Public Client 的授权流程（例如 Authorization Code + PKCE）；对于必须保密的服务端凭证，需要用户自己的可信后端或本地运行时，不应塞进生成的前端。

### C. 联调诊断能力

- Base URL / DNS / HTTPS 可达性检查。
- OpenAPI Server URL 与用户实际环境地址差异提示。
- CORS 预检失败提示（浏览器 JS 无法读取所有 CORS 失败细节，应引导查看 DevTools）。
- 认证配置、401 / 403、请求参数和响应 Schema 检查。
- Cookie、SameSite、跨站凭证限制提示。
- localhost / 内网 API 访问限制和混合内容提示。

### D. 明确不承诺

- 不承诺浏览器可以调用所有内网地址或私有网络服务。
- 不承诺可以从浏览器读取 HttpOnly Cookie。
- 不承诺可以绕过 CORS、TLS、浏览器隐私策略。
- 不允许把服务端私钥或第三方服务 Secret 放进生成的前端。

## 15.9 安全隔离：Agent UI、Preview 和 Local Runtime 必须分开

```text
Trusted Agent Origin
  - Agent UI
  - Model Provider Key（尽可能仅内存）
  - Workspace Control Plane
  - Approval UI
          |
          | Strictly validated postMessage / capability bridge
          v
Untrusted Preview Origin / Sandboxed iframe
  - AI-generated application code
  - User API test credentials（仅在必要时，以临时、最小权限方式提供）
  - No access to Agent model Key

Optional Local Runtime
  - Authenticated localhost bridge
  - Restricted file scope
  - Command allowlist / approval
  - Resource limits / timeout
```

AI 生成的代码、npm 包和上传的项目文件均按不可信输入处理。预览页面不能与 Agent 主应用共享同源敏感存储。跨 iframe 通信必须校验 Origin、消息类型、Schema 和调用能力。

Local Runtime 不能因为运行在用户机器上就默认拥有整个文件系统和 Shell 的无限权限。初期应限制到用户明确选择的项目目录；执行安装、构建、测试或脚本命令时显示命令、工作目录和权限范围，并允许取消。

## 15.10 MVP 范围重新定义

### P0：第一版必须交付

1. 双路径入口：Idea-to-Frontend 与 Backend-to-Frontend。
2. Vue 3 + TypeScript + Vite 是唯一承诺支持的工程化输出栈。
3. 自由创作：个人主页、企业官网、活动页、产品介绍、简单交互 Demo。
4. OpenAPI JSON/YAML 导入、解析、接口目录和 Schema 展示。
5. Java 源码 / ZIP 补充导入，至少识别 Controller、DTO、VO、Entity、Enum；过滤 `target`、`node_modules`、`.git` 等目录。
6. 结构化 Backend Knowledge、来源追溯和冲突报告。
7. Quick / Plan / Build 三种模式；Plan 只读，用户批准后才能执行写操作。
8. 统一 Agent Loop、工具权限、取消、超时、运行事件流。
9. Context Manager、基础 Compaction、Project Memory 和 Skill 渐进式加载。
10. 项目本地保存、ZIP 导出和导入。
11. Mock Mode；真实 API Base URL、认证配置和基本 CORS / HTTP 错误诊断。
12. 静态 HTML 隔离预览；Vue 工程浏览器内运行方案必须经过技术验证后才列为稳定承诺。

### P1：P0 稳定后

- 可选 Local Runtime（Node companion / desktop shell），增强本地文件、Shell、构建、浏览器自动化和密钥管理。
- React + TypeScript + Vite Adapter。
- 更完整的 AST / 符号检索。
- 浏览器自动化视觉回归。
- SubAgent 的有限并行分析与隔离任务。
- PDF / DOCX / Excel 等资料解析。

### Deferred：暂不做

- 用户业务后端生成、数据库建模和数据库部署。
- 项目云端持久化、账号体系、团队协作。
- 多租户项目托管和静态站点托管平台。
- 未经验证的全自动 API 修改或生产环境写操作。
- 第一版同时支持 Vue / React / Angular / Next.js / Nuxt 等大量技术栈。

## 15.11 关键技术风险登记表

| 风险 | 严重度 | 影响 | 缓解策略 |
|---|---|---|---|
| WebContainer 浏览器兼容、COOP/COEP 和 SharedArrayBuffer 要求 | 高 | 某些浏览器无法启动或预览异常 | POC 验证；首发声明 Chromium 优先；准备 Local Runtime / 降级预览 |
| WebContainer 商业许可与使用额度 | 高 | 影响产品成本和商业发布资格 | 进入生产前联系供应方确认许可、额度和部署限制；准备替代方案 |
| 浏览器存储被清理或配额不足 | 高 | 用户项目丢失 | ZIP 备份、导出提醒、存储配额监控、尽可能请求 persistent storage |
| BYOK 模型 API 不允许浏览器直连 / CORS | 高 | 某些模型无法在纯浏览器模式使用 | Provider 能力探测；支持 Local Runtime；未来 Official Gateway |
| API CORS / Cookie / OAuth 差异 | 高 | 生成页面无法真实连接后端 | API 诊断、文档化配置建议；不承诺绕过目标 API 的 CORS |
| AI 生成代码窃取 Key 或访问宿主数据 | 严重 | 用户密钥和本地数据泄露 | Agent 与 Preview 隔离；模型 Key 不传给 Preview；能力白名单与审批 |
| npm install / package lifecycle scripts 不可信 | 高 | 恶意依赖、资源消耗或网络访问 | 浏览器运行时隔离；限制依赖来源/执行时间；Local Runtime 使用 OS sandbox |
| OpenAPI 文档不完整或与真实接口漂移 | 高 | 页面字段、接口行为错误 | 来源追溯、冲突报告、用户确认、Real API 联调 |
| Entity 与 API DTO 混淆 | 中高 | 生成不准确的请求/响应结构 | OpenAPI 为主；DTO/VO 次之；Entity 仅作领域信息 |
| 本地 Runtime 与 Browser Runtime 行为不一致 | 中高 | 同一个任务在不同宿主结果不同 | 统一 Host Capability Contract 和跨 Host Contract Tests |
| Agent Runtime 语言与现有 Java 项目冲突 | 高 | 可能导致重复实现两套 Agent Loop | 阶段一必须决策 TypeScript-first 还是 Java Local Runtime，不要同时实现两套核心 Runtime |

## 15.12 阶段一新增待决策问题（下一轮重点）

以下问题尚未被五项决策覆盖，建议按顺序确认：

### Q1：Agent Runtime 的主语言

- **选项 A：TypeScript-first（建议优先评估）**：Agent Runtime 可直接运行在浏览器，并可复用到 Node Local Runtime；Browser Host 与 Local Host 只替换能力适配器。代价是现有 Java/LangChain4j 代码需要迁移或退役。
- **选项 B：Java Runtime + 本地进程**：复用现有 LangChain4j 和 Java 经验，但浏览器-only 模式无法独立运行 Agent，必须依赖本地服务。
- **选项 C：Java 与 TypeScript 两套 Runtime**：不建议，容易出现工具协议、Context、Memory 和 Prompt 逻辑重复与行为不一致。

### Q2：Vue 工程浏览器运行时

- **选项 A：WebContainers**：最接近真实 Node/npm/Vite 开发环境，适合完整项目，但存在浏览器要求、跨域隔离和商业许可成本。
- **选项 B：Sandpack / 浏览器 Bundler**：轻量、适合快速预览，但并不等价于完整 Node 环境；Vue 模板、依赖、自定义 Vite 配置和商业许可需要逐项验证。
- **选项 C：双层方案（建议 POC）**：HTML / 静态页面直接预览；标准 Vue/Vite 由 WebContainer；特殊构建与系统命令交给 Local Runtime。

### Q3：首发浏览器支持范围

建议先以最新 Chrome / Edge 桌面版为主要验收环境；Safari / Firefox 作为兼容性实验，不作为第一版所有功能均可用的承诺。需要明确是否接受此范围。

### Q4：API 真实联调的认证边界

首版建议支持：Bearer Token（用户在预览会话临时输入）、公开 API、Cookie Session（目标后端正确配置 CORS 和 Cookie 策略时）。OAuth2 / OIDC 复杂流程可以后续做。禁止把 Client Secret 写入前端项目。需要确认首版是否接受这个范围。

### Q5：后端源码上传粒度

建议 P0 支持 OpenAPI 文件 + 单个/多个源码文件 + ZIP。ZIP 只索引必要源码并过滤构建产物、依赖目录、Git 历史、环境文件和密钥。需要确认是否接受后端项目 ZIP 作为输入方式。

### Q6：Preview 的真实 API 请求来源

生成页面在隔离 Preview Origin 中运行时，真实 API 请求的 Origin 可能与 Yu 主应用不同，目标后端可能需要将 Preview Origin 加入 CORS 白名单。需要设计用户可见的 Preview Origin 和诊断流程；不能只在 Agent 主应用里测试 API 后就宣称生成页面联调成功。

### Q7：Local Runtime 的产品形态

可选本地运行时可以是：
- 本地 Node companion daemon（浏览器 UI 连接 `localhost`）；
- Tauri 桌面壳；
- CLI + 本地 HTTP/WebSocket Bridge。

建议先定义 Local Runtime Protocol，不急于第一版决定采用哪个外壳。

## 15.13 下一步架构设计顺序

在进入代码实现前，按以下顺序产出详细设计：

1. **ADR-001：Browser-first / Local Runtime / Official Gateway 的运行形态**（本章已形成初步基线，补完 Q1–Q3）。
2. **ADR-002：Agent Runtime 主语言与框架选型**（这是最关键的技术决策，影响 Java 现有代码去留）。
3. **ADR-003：Workspace 与 Host Capability API**（文件、执行、预览、持久化和密钥能力）。
4. **ADR-004：Backend Knowledge 数据模型和 OpenAPI 解析**。
5. **ADR-005：双路径需求分析、Plan Schema 和 API/Page Mapping**。
6. **ADR-006：Preview Sandbox、Real API 联调和凭证隔离**。
7. 再深入 Context / Memory / Compaction、Skills、Code Retrieval 和 SubAgent。

---

# 16. v0.2 参考资料与技术验证依据

以下资料用于验证 v0.2 关于浏览器运行时、存储、CORS、Claude Code 参考原则的判断。具体 API 能力、商业许可和兼容性在实现前仍需重新核对。

1. StackBlitz WebContainer API：<https://developer.stackblitz.com/platform/api/webcontainer-api>
2. WebContainers Browser Support（页面标注 2026 年 10 月更新）：<https://webcontainers.io/guides/browser-support>
3. WebContainers Commercial Usage：<https://webcontainers.io/enterprise>
4. StackBlitz Terms of Service：<https://stackblitz.com/terms-of-service>
5. Sandpack Docs：<https://sandpack.codesandbox.io/docs>
6. Sandpack Client Runtime：<https://sandpack.codesandbox.io/docs/advanced-usage/client>
7. MDN Origin Private File System：<https://developer.mozilla.org/en-US/docs/Web/API/File_System_API/Origin_private_file_system>
8. MDN Storage quotas and eviction criteria：<https://developer.mozilla.org/en-US/docs/Web/API/Storage_API/Storage_quotas_and_eviction_criteria>
9. MDN CORS Guide：<https://developer.mozilla.org/en-US/docs/Web/HTTP/Guides/CORS>
10. Claude Code – How Claude Code works：<https://code.claude.com/docs/en/how-claude-code-works>
11. Claude Code User FAQ / Permission Modes：<https://support.claude.com/en/articles/14554922-claude-code-user-faq>
12. Vue TypeScript Guide：<https://vuejs.org/guide/typescript/overview>

