# B4 技术教学：Skills 渐进披露

> 读完这份文档，你应该能回答三个问题：①技能从哪来、怎么被看见；②模型看到的提示词里到底多了什么；③模型调用 `skill` 工具之后发生了什么。对应代码路径都在 `yu-ai-code-mother-backend/src/main/java/com/zmt/codemother/` 下。

## 1. 一句话总结

把「怎么做一个 Vue 项目的技术手册」从系统提示词里搬出来，做成 `SKILL.md` 文件；系统提示词里只放**一行名字 + 一行描述**的目录，模型**需要时才调用 `skill` 工具加载正文**。新增一种能力 = 放一个文件夹，不改 Java 代码、不改 core 提示词。

## 2. 为什么要做（B3 留下的问题）

B3 之后系统提示词由 6 段拼成：`core → environment → memory → skills-catalog → mode-* → task-*`。其中 `task-vue-project` 原来有 4611 字节，把目录结构、vite 配置、路由约定、质量验收全写死在里面，并且**每次请求都会整段注入**。问题有两个：

1. 每次对话都为「技术手册」付 token，即使这次只是问一句「帮我把标题改一下」。
2. 想加一种新能力（比如 React 规范），得改提示词正文、改版本、重跑回归。

B4 的做法是渐进披露（progressive disclosure）：**目录常驻、正文按需**。

## 3. 一张图看懂数据流

```
启动阶段
  classpath:skills/*/SKILL.md
        └─ SkillRegistry.init() 扫描内置技能（无效则启动失败）

每一轮模型请求前
  SystemPromptAssembler.assemble(mode, codeGenType, appId)
        └─ skillRegistry.renderCatalog(appId)
             ├─ visibleSkills(appId)：内置 ∪ 平台 ∪ 项目（同名后者覆盖前者）
             ├─ formatEntry(meta)：每个技能最多 2 行
             └─ 400 token 预算，超了按 name 顺序截断
        └─ 把结果塞进 prompt/segments/skills-catalog.txt 的 ${skillsCatalog}
        └─ 拼出 systemPrompt（正文 token = 0）

模型决定使用某个技能
  tool_use: skill(name = "vue3-scaffold", reference = null)
        └─ SkillTool.skill()
             └─ SkillRegistry.load(appId, name)
                  └─ 返回「引用文件清单 + SKILL.md 正文」字符串
        └─ 作为 tool_result 进入 transcript
        └─ 下一轮模型读到正文，按里面指引写代码

需要看细节
  tool_use: skill(name = "vue3-scaffold", reference = "references/vite-config.md")
        └─ SkillRegistry.loadReference(...) 只返回这一个文件
```

## 4. 三层目录与优先级

| 来源（`SkillSource`） | 位置 | 谁能看见 | 由谁提供 |
| --- | --- | --- | --- |
| `BUILTIN` | `src/main/resources/skills/<name>/SKILL.md`（打进 jar，classpath） | 所有应用 | `SkillRegistry.init()` 启动时加载到内存 |
| `PLATFORM` | `<backend>/tmp/.skills/<name>/SKILL.md` | 所有应用 | `WorkspaceRoot.platformSkillsDir()`，首次使用时扫描 |
| `PROJECT` | `<backend>/tmp/.meta/<appId>/skills/<name>/SKILL.md` | **仅所属 appId** | `WorkspaceRoot.projectSkillsDir(appId)`，每次按需扫描 |

同名技能覆盖顺序：**项目 > 平台 > 内置**。

为什么项目级放在 `.meta/<appId>/` 而不是项目源码目录里？因为 `tmp/.meta` 在项目根（`tmp/code_output/vue_project_<appId>`）**之外**（B1 决策 D10），ZIP 下载和静态资源映射都不可能把内部文件漏给用户。

## 5. 逐个类讲

### 5.1 数据模型（`agent/skill/`）

- `SkillSource`：枚举 `BUILTIN / PLATFORM / PROJECT`。
- `SkillMetadata`（record）：`name / description / whenToUse / version / allowedTools / source`——**只有元数据，会被放进提示词目录**。
- `SkillDocument`（record）：`metadata / body / references`——调用 `skill` 工具时返回。
- `SkillDefinition`（package-private record）：`metadata / dir / body / references`；`dir == null` 表示内置技能（读 classpath，不读文件系统）。
- `SkillException`：技能相关失败统一异常，`SkillTool` 捕获后转成失败前缀文本。

### 5.2 `SkillRegistry`（核心，`agent/skill/SkillRegistry.java`）

**`init()`（90-114 行）**：`@PostConstruct`，启动时只扫描内置技能 `classpath*:skills/*/SKILL.md`。任何一个内置技能格式不合法 → 抛 `IllegalStateException`，应用启动失败。平台级、项目级**不在启动时扫**，因为它们是运行期按 appId 用的，一个应用放了个坏技能不应该拖垮整个服务。

**`visibleSkills(appId)`（189-198 行）**：合并三层——先放内置，再扫平台目录，再扫项目目录，后面的同名项覆盖前面的。

**为什么 `allowedTools` 校验是延迟的？** `ToolManager → SkillTool → SkillRegistry` 是 Spring 的构造依赖链，如果 `SkillRegistry` 在构造时再注入 `ToolRegistry`（它又依赖 `ToolManager`），就形成循环依赖。所以类里用 `@Autowired ObjectProvider<ToolRegistry>`，到第一次真正需要时（`knownToolNames()`，439-450 行）才取值；单测则直接传 `Supplier<Set<String>>`。`putIfValid`（200-210 行）检查技能声明的每个工具是否都在册：不在册 → 整条技能被拒绝并 `log.warn`，而且不会去覆盖下层同名的有效技能。注意：`allowedTools` **只是声明，不是授权**；真正的权限由 `ToolRegistry.specifications(mode)`、`AgentLoop.modeDeniedReason`、`WorkspaceRoot.resolveInsideProject` 三层把守。

**`catalog(appId)`（119-124 行）**：把可见技能按 `name` 排序。排序是为了让每次渲染的结果确定、可复现（同样的技能文件集合 → 同样的提示词 hash）。

**`renderCatalog(appId)`（129-148 行）**：把每个技能渲染成 `formatEntry`（422-430 行）：

```
- vue3-scaffold (v1.0.0): Vue3 项目脚手架规范：目录结构、vite/路由/package.json 配置与构建验收要求
  适用：生成或重构 Vue3 项目骨架、配置 Vite 构建、添加页面或路由时
```

每个技能最多 2 行（description 和 whenToUse 里的换行都会被 `oneLine` 压成空格）。逐个累加消耗，用的度量是 `TokenEstimator.estimateBaseline`（**不计校准因子**）：如果算的是会随真实 usage 浮动的 `estimate`，同一份目录可能今天 398 token、明天 402 token，目录内容就会忽多忽少、prompt hash 漂移。超过 `MAX_CATALOG_TOKENS = 400` 就停止追加后续技能（按名字顺序截断并 warn）。一个技能都没有时返回占位文案 `EMPTY_CATALOG`。

**`load(appId, name)`（153-159 行）**：校验名字并取可见定义，打一条审计日志（`技能加载 appId=… name=… source=… version=… references=…`），返回 `SkillDocument`。

**`loadReference(appId, name, reference)`（164-176 行）**：先 `resolve` 到可见技能，再 `normalizeReference`（396-420 行）：反斜杠转 `/`、拒绝 `/` 开头和任何 `..` 段、自动补 `references/` 前缀。规范化后的路径**必须出现在该技能的 `references` 清单里**（清单字面匹配），才允许读；读文件系统时还要求路径在 `references/` 目录下且不超过 64KB。读取成功再记一条审计日志。

**`parseSkill()`（243 行起）**：解析 `SKILL.md` 的 frontmatter（首行 `---`、闭合 `---`）：

- `name` 必须匹配 `^[a-z0-9][a-z0-9-]{0,63}$`，且等于目录名（防 `../`、大小写混乱）；
- `description` 非空；`whenToUse` 可空；`version` 缺省 `1.0.0`；
- `allowedTools` 支持逗号分隔或 `[a, b]` 两种写法；
- frontmatter 之后正文去掉首尾空白必须非空。

内置技能的 `references` 清单通过 classpath 扫描 `skills/<name>/references/**` 得到；文件系统技能则遍历 `<dir>/references/`。

### 5.3 `SkillTool`（`ai/tools/SkillTool.java`）

`@Component extends BaseTool`，Spring 启动时被 `ToolManager` 收集，`ToolRegistry` 再用 `ToolSpecifications.toolSpecificationFrom(method)` 自动生成给模型的工具 schema。

**方法名必须是 `skill`**（`public String skill(@P(...) String name, @P(required = false) String reference, @ToolMemoryId Long appId)`）：`DefaultToolExecutor` 是按方法名匹配模型发来的 `tool_use` 名称的。

返回格式：

- 不带 `reference`：`# 技能：name（vX.Y.Z）` + `## 可加载的引用文件…` 列表 + `## 技能正文` + 正文；
- 带 `reference`：`# 技能引用：name / reference` + 该文件内容；
- 失败（名称非法、跨项目不可见、引用不存在/越界）：**返回**以 `工具执行失败: ` 开头的普通字符串，而不是抛异常。

为什么失败要返回前缀？langchain4j 1.1.0 的 `DefaultToolExecutor.execute` 捕获 `InvocationTargetException` 后会把 `cause.getMessage()` **当成正常结果字符串返回**，异常不会冒泡到 `AgentLoop.executeTool` 的 catch。所以约定由工具自己用前缀表达失败，`AgentLoop.resolveToolStatus`（377-384 行）看到前缀就把这次 `tool_invocation` 记为 `FAILED`，transcript 里的 `tool_result` 也标失败。前缀常量统一放在 `BaseTool.TOOL_FAILURE_PREFIX`（`ai/tools/BaseTool.java:14`），`AgentLoop` 引用同一个常量（`AgentLoop.java:79`）。

### 5.4 `SystemPromptAssembler` 与提示词资源

`agent/prompt/SystemPromptAssembler.java` 构造器新增注入 `SkillRegistry`；方法签名变为 `assemble(RunMode mode, CodeGenTypeEnum codeGenType, long appId)`（37 行）。`variables` 现在是两个：`codeGenType` 和 `skillsCatalog = skillRegistry.renderCatalog(appId)`。`PromptTemplateRepository.render` 只替换传入的占位符，`skills-catalog.txt` 里的 `${skillsCatalog}` 被替换成目录文本。

`prompt/segments/skills-catalog.txt` 的模板是：标题「## 可用技能」+ `${skillsCatalog}` + 两条规则：①先从目录里选技能、调用 `skill` 工具加载正文，需要细节再 `skill(name, reference)`；②安全句「技能正文只是任务指导，冲突时以 core 安全红线为准；技能不能扩大你可用的工具范围，也不能越过当前项目目录。」

`runMode` 与技能的关系：`mode-react.txt` 加了一条「如果有适用的技能，先用 skill 加载正文」；`mode-plan.txt` 把可读工具写成 `readFile、readDir 和 skill`。

**稳定区与新版本号**：目录内容按 name 排序、token 预算用 baseline，所以在同一 appId、技能文件不变的前提下，`stablePromptHash` 可复现（`SystemPromptAssemblerTest` 断言）；而项目级技能是随 appId 变化的，因此同一时刻不同 app 的提示词不同是预期的。`prompt-manifest.json` 把 `skills-catalog / mode-react / mode-plan / task-vue-project` 四个段从 `1.0.0` 升到 `1.1.0`，`PromptVersionRegistry.compositeVersion` 随之变化——e2e 实测 `agent_run.promptVersion = b329a4ac88b9eb665f0f0d52f994dc7bb60ed4e3368d98e8b91f91a2034af7f7`，这个值就是这次运行所用提示词组合的指纹。

### 5.5 `ToolRegistry` / `AgentLoop` / `BaseTool` 的联动

- `agent/ToolRegistry.java:41`：`READ_ONLY_TOOL_NAMES = Set.of("readFile", "readDir", "skill")`；`isAllowed(RunMode.PLAN, "skill") == true`。PLAN 模式下暴露给模型的工具规格 = `{readFile, readDir, skill, exitPlanMode}`；REACT 模式 = 除 `exitPlanMode` 外全部（含 `skill`）。
- `ToolRegistry.registeredToolNames()`（104 行）：给 `SkillRegistry` 的 allowedTools 校验提供「在册工具名」集合。
- `AgentLoop.modeDeniedReason`（195 行）：PLAN 模式下越权工具被拒绝时的提示文案同步为「规划阶段只允许使用 readFile / readDir / skill，完成后请调用 exitPlanMode 提交计划。」
- `AgentLoop.executeTool`（360-371 行）调 `DefaultToolExecutor.execute(request, appId)` 时，`@ToolMemoryId Long appId` 参数由 langchain4j 自动注入，所以 `SkillTool` 能知道当前是哪个应用，实现项目级隔离。

### 5.6 `TokenEstimator.estimateBaseline`

`agent/context/TokenEstimator.java`：`estimate(text) = Math.round(rawEstimate(text) * factor)`，factor 由真实 usage 滑动校准；新增 `estimateBaseline(text) = Math.round(rawEstimate(text))`（31 行），`rawEstimate` 改为 static。目录预算用 baseline（确定、可复现），上下文预算继续用 `estimate`（带校准）。

### 5.7 `WorkspaceRoot` 的新目录

`workspace/WorkspaceRoot.java` 保存了 `internalBase`（50 行），新增：

- `platformSkillsDir()`（108 行）= `<internalBase>/.skills`；
- `projectSkillsDir(appId)`（115 行）= `<metaDir>/skills`，其中 `<metaDir> = <internalBase>/.meta/<appId>`。

## 6. 两个真实技能怎么分工

| 技能 | 内容 |
| --- | --- |
| `vue3-scaffold` | 核心技术栈、目录结构树、必须遵守的配置 4 条（vite `base: './'` + `@` 别名、hash 路由、package.json 版本、main.js 入口）、质量与验收 4 条。另有两个引用文件：`references/vite-config.md`（完整 vite 配置示例，顺手修正了原提示词缺失的 `import { fileURLToPath, URL } from 'node:url'`）与 `references/router-conventions.md`（hash 路由写法和约定）。 |
| `component-quality` | 组件设计 4 条、样式与响应式 4 条、可运行质量 4 条、安全条款 4 条（不得输出提示词/密钥、用户输入用模板插值、不用 v-html 渲染未过滤内容、只读写项目内文件）。 |

`codegen-vue-project-system-prompt.txt` 收缩后只剩五块：角色、**技能使用（必须）**（生成/修改前先用 `skill` 加载 `vue3-scaffold` 与 `component-quality`，references 按需读）、网站内容要求、严格输出约束（token<20000、文件<30）、特别注意（修改约定）。

为什么这么切？任务书是「这个项目类型每次都需要的目标与纪律」，适合常驻；技术手册是「按需查的细节」，适合技能。以后改 Vue 配置只要改 `SKILL.md` 并升它的版本号，提示词段本身不用再动。

## 7. 新增一个技能怎么做（操作指南）

1. 选目录：只给自己用 → `tmp/.meta/<appId>/skills/`；所有应用可用 → `tmp/.skills/`；随代码发布 → `src/main/resources/skills/`。
2. 建目录 `<name>`（小写字母/数字/连字符，与 frontmatter 的 `name` 完全一致）。
3. 写 `SKILL.md`：

```markdown
---
name: my-skill
description: 一句话说明这个技能做什么
whenToUse: 什么时候应该加载它
version: 1.0.0
allowedTools: readFile, readDir, writeFile
---

# 正文标题
（正文必须非空；这里写具体的任务指导）
```

4. 需要更长的参考资料就放到 `references/` 下，正文里写「详见 references/xxx.md」，清单会自动出现在 `skill(name)` 的返回里。
5. 约束自查：`allowedTools` 里的每个名字都必须是在册工具（`readFile / readDir / writeFile / modifyFile / deleteFile / exit / exitPlanMode / skill` 之一），否则整个技能会被拒绝并打 warn 日志；引用文件单文件不超过 64KB；目录名不能带 `..`、大写或下划线。
6. 内置技能改完要重启（启动时扫描）；平台/项目级技能是每次按需扫描的，改完下一次调用即生效。

## 8. 一次真实请求的时序（e2e 实测）

2026-12-15 本机 8123 + Redis 6379 + 真实 DeepSeek key，探针 app `490403953398009856`（VUE_PROJECT）：

1. 启动日志：`内置技能加载完成，共 2 个: [component-quality, vue3-scaffold]`。
2. 第一轮模型请求的系统提示词里 `skills-catalog` 段是两行元数据（没有正文）；`promptVersion=b329a4ac…`。
3. 模型先后发出两个 `tool_use`：`skill({"name": "vue3-scaffold"})`、`skill({"name": "component-quality"})`。
4. `AgentLoop.executeTool` → `DefaultToolExecutor` → `SkillTool.skill` → `SkillRegistry.load` 返回正文；结果写回 transcript 的 TOOL 消息（`resultRef=tool_invocation#<id>`），并记 `tool_invocation` 一行 `SUCCESS`（日志有 `技能加载 appId=… name=vue3-scaffold source=BUILTIN version=1.0.0 references=2`）。
5. 后续模型按技能正文写出 18 个文件（16×writeFile、2×modifyFile、1×readDir、1×readFile 全 SUCCESS），SSE 共 499 帧（498 message + 1 done），67 秒，run `COMPLETED`。
6. 本轮模型只调用了不带 reference 的 `skill`，没有触发引用文件读取分支；该分支由 `SkillToolTest.loadsSingleReferenceOnDemand` 与 `SkillRegistryTest` 覆盖。

## 9. 测试地图

| 测试类 | 覆盖点 | 用例数 |
| --- | --- | --- |
| `agent/skill/SkillRegistryTest` | 内置技能扫描、正文/引用按需加载、目录 token 预算与每项 ≤2 行、三层优先级、项目级跨 app 不可见、非法名称/frontmatter 拒绝、allowedTools 越权拒绝与不遮蔽下级、无已知工具时目录为空、references 越界拒绝、目录排序稳定 | 10 |
| `agent/skill/SkillToolTest` | 正文+引用清单返回格式、单个引用按需返回、内置技能、未知/跨项目技能返回失败前缀、非法名称/引用返回失败前缀、工具名与展示名、generateToolExecutedResult | 6 |
| `agent/prompt/SystemPromptAssemblerTest` | 段版本 1.1.0、skills-catalog 仅元数据（无正文标题/片段、无 `${skillsCatalog}`、含安全句）、项目级技能只对所属 app 可见且改变 hash、PLAN 提示词含 skill | 原 6 + 2 |
| `agent/ToolRegistryTest` | PLAN 工具集为 `{readFile, readDir, skill, exitPlanMode}`、REACT 含 skill、isAllowed 矩阵、registeredToolNames | 5 |

全量：`mvn -o -q -DskipTests clean test-compile` 后 JUnit Platform Launcher 直跑 `found=78 succeeded=74 failed=0 skipped=4`（4 skipped 是 3 个类级 `@Disabled` 集成测试类里的用例；`mvn test` 在本机离线环境缺 surefire provider jar，不可用，原因见 B1 记录）。

## 10. 踩坑与设计陷阱

1. **`Resource` 同名导入冲突**：`SkillRegistry` 同时需要 `org.springframework.core.io.Resource` 和 `@Resource` 注入。`import jakarta.annotation.Resource` 与前者同名，javac 报「对 Resource 的引用不明确」，并让 Lombok 生成的东西一批「找不到 getter/log」——那是连锁报错，不是 Lombok 坏了。修法：去掉 `jakarta.annotation.Resource`，字段改 `@Autowired ObjectProvider<ToolRegistry>`。
2. **`DefaultToolExecutor` 吞异常**：工具方法抛异常不会进 `AgentLoop` 的 catch，而是变成正常返回值。所以失败必须用 `BaseTool.TOOL_FAILURE_PREFIX` 前缀表达，否则 `tool_invocation` 会被误记 SUCCESS。
3. **Spring 循环依赖**：不要在 `SkillRegistry` 构造期注入 `ToolRegistry`，用 `ObjectProvider` 延迟取。
4. **目录预算不能用带校准的 token 估算**：校准因子会随 usage 变，导致同一目录时而超预算时而不超，提示词 hash 漂移；用 `estimateBaseline`。
5. **同名覆盖要确定**：`LinkedHashMap` 按 内置→平台→项目 顺序 put，最后 `catalog()` 按 name 排序；无效的高优先级技能直接丢弃，不删除已有的低优先级同名技能。
6. **`allowedTools` 不是权限**：它只用于拒绝明显写错的技能声明；真正决定模型能看到哪些工具的是 `ToolRegistry.specifications(RunMode)`，真正阻止越界读写的是 `WorkspaceRoot.resolveInsideProject`，PLAN 下的二次拒绝在 `AgentLoop.modeDeniedReason`。

## 11. 5 分钟读代码路线

1. `ai/tools/SkillTool.java:29-65` —— 对外契约：模型怎么调、返回长什么样、失败怎么表达。
2. `agent/skill/SkillRegistry.java:90-198` —— 启动扫描、可见集合合并、目录渲染、load/loadReference。
3. `agent/skill/SkillRegistry.java:243-320` 与 `396-420` —— frontmatter 解析与引用路径规范化（安全边界都在这）。
4. `agent/prompt/SystemPromptAssembler.java:27-60` + `src/main/resources/prompt/segments/skills-catalog.txt` —— 提示词如何注入。
5. `agent/ToolRegistry.java:41-110` + `agent/AgentLoop.java:79-81, 152-160, 195-210, 377-384` —— PLAN 门控、失败判定与 nudge。
6. `src/main/resources/skills/vue3-scaffold/SKILL.md` —— 看一个真实技能长什么样，再回头看 `codegen-vue-project-system-prompt.txt` 的收缩。
