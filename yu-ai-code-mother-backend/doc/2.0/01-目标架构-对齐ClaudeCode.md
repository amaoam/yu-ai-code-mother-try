# 01 · 目标架构（对齐 Claude Code 设计）

> 前提：Java 21 + Spring Boot 3.5.x 不变；只重写 Agent 编排层，保留用户/应用/会话 CRUD、鉴权、限流、监控、SSE 传输。
> 本文给的是**接口与边界**，不是完整实现；具体类在 B1 板块落地。

## 1. 对齐清单：Claude Code 的设计 → Java 落点

| # | Claude Code 的设计 | 在本项目的落点 | 现状差距 |
|---|---|---|---|
| 1 | 单一 Agent Loop（tool-use 循环，非链式编排） | `runtime.AgentLoop` | 现在靠 LangChain4j `AiServices` 隐式循环，无法插入压缩/预算/取消 |
| 2 | 工具即契约（name/description/JSON Schema/风险级） | `tools.Tool` + `ToolRegistry` | 现在是 `@Tool` 注解，无 Schema 校验、无风险级、无超时 |
| 3 | 稳定前缀 + 变化区（prompt cache 友好） | `context.PromptBundle` 三段式 | 现在无装配顺序概念 |
| 4 | 自动压缩（阈值触发 + 专用压缩提示词） | `context.Compactor` | 无 |
| 5 | microcompact（旧 tool_result 折叠为引用） | `Compactor.microCompact` | 无，20 条窗口直接丢 |
| 6 | transcript 落盘是真相源，可 resume | `context.TranscriptStore`（append-only） | 只有 `chat_history` 文本 |
| 7 | 结构化消息块（tool_use / tool_result 配对） | `context.ContentBlock` 密封接口 | 工具调用被拼成文本 |
| 8 | Skills 渐进披露（只暴露 name+description，命中再读正文） | `skills.SkillRegistry` | 无 |
| 9 | Subagent（独立上下文 + 工具白名单 + 只回最终文本） | `subagent.SubagentRunner` | 无 |
| 10 | Plan 模式（只读工具集 + ExitPlanMode 工具 + 等待批准） | `runtime.mode.PlanMode` | 无 |
| 11 | 记忆文件（项目级 / 用户级，自动注入） | `memory.ProjectMemory` / `UserMemory` | 无 |
| 12 | 代码检索靠 Glob/Grep/Read 由模型自主驱动，不用向量库 | `retrieval.CodeSearchTool` 族 | 无，只有 `FileDirReadTool` |
| 13 | 工具结果引用化（大输出落盘，上下文存引用） | `tools.ToolResultRef` | 无，全量塞回上下文 |
| 14 | 权限分级 + 路径沙箱 | `workspace.WorkspaceRoot` + `ToolExecutor` | 6 个工具全部无根校验 |

## 2. 分层与模块

```
controller/            § 传输层，薄：鉴权、参数、订阅事件流、SSE/Flux 输出
  ChatController, RunController, StaticResourceController, ProjectController

runtime/               § 内核：唯一编排入口
  AgentLoop            单循环：assemble → model → tool? → execute → append → loop → finish
  RunContext           一次 Run 的不可变快照（runId, projectId, userId, mode, budget, model）
  RunStateMachine      CREATED → RUNNING → WAITING_TOOL → WAITING_APPROVAL → BUILDING → SUCCEEDED/FAILED/CANCELLED
  RunEventBus          事件序列化（SSE + 持久化双写）
  CancelToken          协作式取消（每步检查）
  BudgetGuard          steps / input tokens / output tokens / wallclock / tool timeout

context/               § 上下文工程
  MessageStore         结构化 AgentMessage + ContentBlock
  TranscriptStore      append-only（DB 或 JSONL），resume 的真相源
  ContextBuilder       装配 PromptBundle
  Compactor            autoCompact + microCompact
  TokenEstimator       估算（模型无关的近似 + 实测校准）
  ContextUsage         使用率快照

prompt/                § 提示词
  SystemPromptAssembler 分段拼装：core + 环境 + 工具说明 + 记忆 + skills catalog
  PromptTemplateRepository 资源文件 + 版本号 + 校验
  PromptVersionRegistry 版本与 diff 记录

tools/                 § 工具
  Tool / ToolContract  name, description, inputSchema, risk, timeout
  ToolRegistry         按 mode + 权限过滤可见集
  ToolExecutor         schema 校验 → 权限校验 → 沙箱 → 执行 → 结果引用化
  impl/                ReadFile, WriteFile, EditFile, Glob, Grep, TodoWrite, Task, Skill, ExitPlanMode

workspace/             § 文件边界
  WorkspaceRoot        规范化 + realpath + 越界拒绝
  SandboxedFileSystem  原子写、大小上限、二进制拒绝、符号链接拒绝

skills/                § 技能
  SkillRegistry        扫描 SKILL.md，解析 frontmatter，只暴露元数据
  SkillLoader          命中后加载正文 + 资源

memory/                § 记忆
  ProjectMemory        <base>/.meta/<projectId>/MEMORY.md
  UserMemory           用户级记忆文件
  MemoryWriter         显式写入 + 压缩摘要回写（需确认）

retrieval/             § 检索
  CodeIndex            目录/文件名/符号（正则），无向量
  RelevantFileSet      相关文件集（供 ContextBuilder 提示）

subagent/              § 子代理
  SubagentDefinition   md + frontmatter(tools, model, maxTurns, description)
  SubagentRunner       独立 context、工具白名单、目录白名单、只回最终文本

delivery/              § 交付（保留旧实现，加隔离）
  BuildRunner          进程/容器隔离执行 npm
  ArtifactStore        不可变产物
  DeploymentService    版本化发布 + 回滚指针
  ZipPackager          与 Source Revision 绑定

observe/               § 可观测
  RunLog, ToolCallLog, Metrics, SecretMasking
```

## 3. 核心接口（先用签名固定边界）

```java
public interface AgentLoop {
    RunHandle start(RunRequest request);
}

public record RunRequest(
        String runId,
        Long projectId,
        Long userId,
        RunMode mode,            // REACT | PLAN
        String userInput,
        Budget budget,
        CancelToken cancelToken) {}

public record Budget(
        int maxSteps,            // 工具轮数上限
        long maxInputTokens,
        long maxOutputTokens,
        Duration wallClock,
        Duration toolTimeout) {}

public interface Tool {
    String name();
    String description();
    JsonSchemaNode inputSchema();
    RiskLevel risk();             // READ_ONLY | WRITE_WORKSPACE | EXECUTE | DELEGATE
    Duration timeout();
    ToolResult execute(ToolInput input, ToolContext ctx);
}

public sealed interface ContentBlock
        permits TextBlock, ToolUseBlock, ToolResultBlock, SummaryBlock, ImageBlock {}

public interface ContextBuilder {
    PromptBundle build(ContextRequest request);
}

public record PromptBundle(
        List<ToolSchema> tools,       // 稳定前缀 1
        String systemPrompt,          // 稳定前缀 2：core + 环境 + 记忆 + skills catalog
        List<AgentMessage> messages)  // 变化区：summary + 最近 N 轮原文
{}

public interface Compactor {
    boolean shouldCompact(ContextUsage usage);
    CompactionOutcome compact(CompactionRequest request);   // 返回替换区间与被折叠的块
    int microCompact(List<AgentMessage> messages);          // 返回折叠条数
}

public interface SkillRegistry {
    List<SkillMetadata> catalog();          // 只有 name / description / whenToUse
    SkillDocument load(String name);        // 命中后加载正文 + 资源清单
}

public interface SubagentRunner {
    SubagentResult run(SubagentSpec spec, CancelToken token);
}

public record SubagentSpec(
        String name,
        String taskPrompt,
        List<String> allowedTools,
        List<String> allowedPaths,
        int maxTurns,
        Duration timeout,
        Long tokenBudget) {}
```

## 3.1 模型层边界（D6：LangChain4j 只做客户端）

```
runtime.AgentLoop
   ├─ llm.ModelClient        <- 唯一出网口：ChatModel.chat(ChatRequest) / 流式
   │    ├─ langchain4j 的 ChatRequest / ChatResponse / ToolSpecification / ToolExecutionRequest 作为数据原语
   │    └─ 不使用 AiServices、不使用 TokenStream、不使用 MessageWindowChatMemory
   ├─ 工具调用拼装           <- 自己处理流式增量（tool_call id/name/arguments 分片）
   └─ 续写决策               <- 有 tool_use 就执行并继续，无则终结
```

为什么不用 `AiServices`：它把「调模型 → 执行工具 → 再调模型」封在 `AiServiceTokenStream` 里，
重试、memory 裁剪、流式回调都由它决定。项目为此 fork 了 16 个类，其中
`dev/langchain4j/service/AiServiceTokenStream.java:184` 直接把 memory 改成
`withMaxMessages(Integer.MAX_VALUE)` 绕过裁剪——这说明框架的隐式行为已经在跟需求对抗。
B2 要把压缩插进这段循环，A/B 两条路都绕不开重写，所以直接自写循环，框架只承担 HTTP 与消息模型。

代价与验收：自写循环约 3~5 天（流式增量、tool_call 分片拼接、重试与超时）。B0 先做 fork 与上游 1.1.0 的
逐个 diff，若多数补丁其实是误用，工作量可降到 1~2 天。

## 4. 数据模型（新增表）

| 表 | 关键列 | 用途 |
|---|---|---|
| `agent_run` | id, project_id, user_id, mode, status, started_at, ended_at, error_code, budget_json | 一次执行的状态机载体 |
| `agent_message` | id, run_id, seq, role, content_json(blocks), compressed, created_at | 结构化消息，替代纯文本 `chat_history` |
| `tool_invocation` | id, run_id, message_seq, tool_name, args_json(脱敏), risk_level, status, started_at, ended_at, result_ref, error | 工具轨迹，可按 runId 回放 |
| `compaction_record` | id, run_id, from_seq, to_seq, summary, tokens_before, tokens_after | 压缩审计，可回溯 |
| `source_revision` / `artifact` / `deployment` | revision_hash, artifact_id, deployment_id, url | 发布与 ZIP 一致性（沿用旧路线图阶段 7） |

`chat_history` 保留为**用户可见对话的投影**，不再是 Agent 的真相源。

## 5. 上下文装配顺序（prompt cache 友好）

```
[稳定区，同一次 Run 内不变]
  1. tools schema（按 mode 过滤后的有序列表）
  2. system core（身份、行为准则、工具使用纪律、安全红线）
  3. 环境段（技术栈、workspace 约定、当前时间仅在 Run 开始写入）
  4. 记忆段（项目 MEMORY.md + 用户记忆）
  5. skills catalog（只有 name/description）
[半稳定区]
  6. 压缩摘要 SummaryBlock（只在压缩发生时替换）
[变化区]
  7. 最近 N 轮完整消息（含 tool_use / tool_result 配对）
  8. 本轮用户输入
```

硬规则：**任何进入稳定区的内容必须幂等**——不许出现秒级时间戳、随机 ID、Map 无序遍历。稳定区一变，缓存全废。

## 6. 压缩策略

**触发**：`usage.inputTokens / contextWindow > 0.8`，或最近一轮工具结果总和 > 预算的 25%。

**两级**：

1. **microCompact（廉价，先做）**：把最早的 K 个 `tool_result` 块内容替换为 `{"type":"result_ref","ref":"tool_invocation#<id>","digest":"<一行摘要>"}`，保留 `tool_use` 结构以保证配对完整。目标：把大输出从上下文里换成引用。
2. **autoCompact（昂贵，后做）**：对 `[fromSeq, toSeq]` 区间调用**专用压缩提示词**（不是普通对话提示词），强制输出结构化摘要：

```
## 用户目标
## 硬性约束（技术栈/禁止修改范围/业务规则）
## 已完成的工作（文件 + 变更要点）
## 当前项目结构与关键文件
## 未完成的待办
## 已知错误与未解决的决策
```

替换为单个 `SummaryBlock`，保留最近 6~10 轮原文。记录 `compaction_record`。

**不可压缩区**：system prompt、记忆段、当前轮用户输入、最近一轮工具结果。

**回写**：压缩摘要里"硬性约束/技术栈"两条可提议写入项目 MEMORY.md，需用户确认（防止错误结论固化）。

## 7. 工作模式

| 模式 | 可见工具 | 退出条件 |
|---|---|---|
| REACT | 全部（按权限） | 模型不再发起工具调用 / ExitTool / 预算耗尽 |
| PLAN | 只读 + TodoWrite + ExitPlanMode | 调用 ExitPlanMode → 状态 `WAITING_APPROVAL` → 用户批准后转 REACT 并注入计划 |

Plan 模式下 `ToolRegistry` 直接不返回写类工具（不靠提示词约束），并保留一次越权尝试的拒绝记录。

## 8. Skills 渐进披露

```
skills/
  vue3-scaffold/
    SKILL.md          # frontmatter: name, description, whenToUse, version, allowedTools
    references/
      router-conventions.md
    scripts/
```

1. 启动扫描 → 只把 `name + description + whenToUse`（各 ≤ 2 行）注入 system prompt 的 skills 段。
2. 模型调用 `Skill(name)` 工具 → 加载 SKILL.md 正文作为 `tool_result` 注入。
3. 正文里 `references/` 路径变成显式指引，模型再按需 `ReadFile`。
4. 权限：内置 / 平台 / 项目级三层，项目级只对所属 project 可见。

## 9. Subagent 隔离

- 独立 `runId` + 独立 transcript + 独立上下文窗口，**不继承父对话**。
- 输入：任务提示词 + 显式附件（文件路径或摘要），其余一律不给。
- `allowedTools` 白名单 + `allowedPaths` 目录白名单，越界即拒绝并上报。
- 输出：只回最终文本（+ 可选结构化 JSON 报告）；文件改动以 patch 形式交回主 Agent 合并。
- 预算：`maxTurns` / `tokenBudget` / `timeout` 三者取先到者。
- 失败/超时：主 Agent 收到 `SubagentResult{status: FAILED|TIMEOUT, reason}`，可重派或降级为本地执行。

## 10. 旧代码 → 新模块映射

| 旧 | 新 | 处理 |
|---|---|---|
| `AiCodeGeneratorServiceFactory`（含 20 轮隐式循环） | `runtime.AgentLoop` | 重写 |
| `ai/AiCodeGeneratorService`（@SystemMessage） | `context.ContextBuilder` + `prompt` | 拆开，提示词外置带版本 |
| `ai/tools/*` 6 个 @Tool | `tools.impl.*` + `workspace.SandboxedFileSystem` | 搬逻辑，换契约，补沙箱 |
| `core/Facade` + `StreamHandlerExecutor` | `runtime.RunEventBus` | 重写 |
| `MessageWindowChatMemory` + `RedisChatMemoryStore` | `context.MessageStore` + `TranscriptStore` | 替换，Redis 只做热缓存 |
| `chat_history` 三字段 | `agent_message` + `tool_invocation` | 迁移脚本 |
| `langgraph4j/*` 全部 3 套工作流 | 删除，素材工具挪进 `tools.impl` | 删除（仅保留图片检索类工具） |
| `dev.langchain4j/*`（主模块 8 个 + microservice 副本 8 个 = 16 个文件） | `llm.ModelClient` | 先与上游 1.1.0 逐类 diff 出「框架缺陷 vs 误用」判定表，再删；`ChatModel` 保留 |
| `core/builder` + 部署 + ZIP | `delivery.*` | 保留，加隔离与版本 |
| `monitor`/`ratelimit`/`aop`/`config` | `observe.*` + 原包 | 保留 |
| `yu-ai-code-mother-microservice` | — | 从工作区移除（不参与 2.0） |
