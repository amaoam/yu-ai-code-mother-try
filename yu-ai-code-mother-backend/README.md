# ZMT AI 零代码应用生成平台 · 后端

基于 Spring Boot 3 + Java 21 + LangChain4j 的 AI 代码生成平台后端：用户用自然语言描述需求，后端驱动大模型以流式方式生成 HTML 页面、多文件代码或 Vue 工程，并提供应用管理、部署、下载与后台管理能力。

## 功能概览

- **流式代码生成**：支持 HTML、多文件、Vue 工程三种生成类型，基于 SSE 推送增量内容。
- **Agent 运行**：支持 REACT（直接执行）与 PLAN（先规划、经用户批准后执行）两种工作模式；模型可调用文件读写、技能加载、记忆写入等工具。
- **运行台账与续流**：每次运行产出带 `runId`、`seq` 的事件流，支持断线后按 `lastEventId` 回放、主动取消以及计划批准/拒绝。
- **上下文工程**：对话以 transcript JSONL 存储；按 token 预算做微观压缩（工具结果折叠）与自动压缩（生成摘要并裁剪旧上下文），压缩记录落库。
- **记忆系统**：项目级记忆（技术栈、目录职责、已知坑、进度、显式要求）与用户级偏好；支持工具写入、REST 管理、更正/删除，以及压缩摘要候选的确认/拒绝。
- **Skills 渐进披露**：系统提示词只注入技能目录，模型按需调用 `skill` 工具加载完整技能说明。
- **提示词版本化**：系统提示词按段组装（core / environment / memory / skills-catalog / mode / task），每段带版本与 hash，运行时记录组装结果。
- **应用与后台**：应用创建/编辑/删除/分页查询、一键部署、源码下载、静态资源预览，以及用户管理、应用管理等管理员接口。

## 技术栈

- Java 21、Spring Boot 3.5
- LangChain4j 1.1.0（OpenAI 兼容协议，接入 DeepSeek）
- MyBatis-Plus + MySQL
- Redis（Spring Session 会话共享、缓存）
- Springdoc OpenAPI / Knife4j 接口文档
- Selenium（网页截图）、腾讯云 COS（对象存储）等

## 快速开始

1. 准备 MySQL，创建库 `yu_ai_code_mother` 并执行 `sql/create_table.sql`。
2. 启动 Redis（默认 `localhost:6379`）。
3. 复制 `src/main/resources/application-prod-sample.yml` 为 `application-local.yml`（已被 `.gitignore` 忽略），填写数据库密码、`DEEPSEEK_API_KEY` 以及需要的 COS / Pexels / DashScope 等密钥。
4. 启动后端：

```bash
mvn spring-boot:run
```

默认端口 `8123`，上下文路径 `/api`；健康检查 `/api/actuator/health`，接口文档 `/api/doc.html`。

常用环境变量：`MYSQL_PASSWORD`、`DEEPSEEK_API_KEY`、`DEEPSEEK_REASONING_EFFORT`（默认 `medium`）、`AGENT_CONTEXT_AUTO_COMPACT_RATIO`、`AGENT_MEMORY_MAX_TOKENS` 等，详见 `src/main/resources/application.yml`。

## 目录结构

```text
src/main/java/com/zmt/codemother/
├── agent/            # Agent 运行时：run、context、memory、prompt、skills、tool 等
├── ai/tools/         # 供模型调用的工具（文件读写、技能、记忆等）
├── controller/       # REST / SSE 接口
├── service/          # 业务服务
├── mapper/           # MyBatis-Plus Mapper
├── model/            # 实体、DTO、VO
└── ...
sql/                  # 数据库初始化脚本
doc/2.0/              # 2.0 改造的决策记录、路线图与验收文档
```

## 主要接口

- `GET /app/chat/gen/code`：发起/续流代码生成（SSE；参数 `appId`、`message`、`runId`、`lastEventId`、`mode`）。
- `POST /app/run/cancel?runId=...`：取消运行。
- `GET /app/plan/approve?runId=...`：批准计划并以 REACT 模式继续执行（SSE）。
- `POST /app/plan/reject?runId=...`：拒绝计划。
- `/app/memory/**`：项目记忆与用户偏好的查询、写入、更正、删除、确认/拒绝候选、历史记录。

## 测试

```bash
mvn test
```

## 文档

- `doc/2.0/00-基线决策与现状审计.md`：基线决策记录（D1–D66）。
- `doc/2.0/02-板块路线图与验收标准.md`：B1–B9 板块路线、验收标准与交付记录。
- `doc/2.0/05-B5技术教学-记忆系统.md`：记忆系统技术教学。
