# B0 · dev.langchain4j fork 类判定表

> 用途：为 B1「是否原地删除 16 个（主模块 8 个）dev.langchain4j fork 类」提供逐类判定依据。
> 范围：仅 `yu-ai-code-mother-backend/src/main/java/dev/langchain4j/` 下 8 个文件（合计 1458 行）。
> 方法：`javap -p` 成员清单对照 + `javap -c` 字节码定点探测（无 sources jar，外网不可达，只能比对字节码）+ 逐文件通读。
> 判定取值只有五种：`框架缺陷` / `误用规避` / `调试残留` / `结构镜像` / `未知`。

## 0. 判定总表

| 文件 | 行数 | 结构对照(javap) | 关键改动(file:line) | 解决的问题 | 判定 | B1 处置 |
|---|---|---|---|---|---|---|
| internal/ToolExecutionRequestBuilder.java | 99 | 上游 1.1.0 **无此类**（javap 报「找不到符号」，两 jar `jar tf` 均无） | 整类新增；`ToolExecutionRequestBuilder.java:22` StringBuffer 累积 arguments；`ToolExecutionRequestBuilder.java:81` 每次 build 塞进 allToolExecutionRequests | 提供「按 index 增量累积 id/name/arguments」的工具调用构造器 | 框架缺陷 | 随工具调用链路一起处置，不能单独删 |
| model/chat/StreamingChatModel.java | 117 | 成员一致；但上游匿名类 `StreamingChatModel$1` 只实现 onPartialResponse/onCompleteResponse/onError | `StreamingChatModel.java:54-56`、`StreamingChatModel.java:59-61` 转发两个工具回调 | 上游 `chat()` 包装器把工具调用回调吞掉（不转发） | 框架缺陷 | 删除前必须补等价转发 |
| model/chat/response/StreamingChatResponseHandler.java | 61 | 完全一致（3 个 abstract + 2 个 default 空实现） | 无方法体差异；`StreamingChatResponseHandler.java:32`、`:42` 空 default | 无（jar 内已有同名接口，能力等价） | 结构镜像 | 可直接删 |
| model/openai/OpenAiStreamingChatModel.java | 433 | `handle` 由 2 参变 3 参；其余成员一致（builder 内部类一致） | `OpenAiStreamingChatModel.java:123` new fork 版 builder；`OpenAiStreamingChatModel.java:133`、`:189` 发 complete 工具回调；`OpenAiStreamingChatModel.java:203-209` 构造 partial ToolExecutionRequest 并回调 | 上游 OpenAI 流式层从不把 tool_calls delta 暴露出去，前端无法边收边渲染工具参数 | 框架缺陷 | 删除会丢功能，需先有替代实现 |
| model/openai/OpenAiStreamingResponseBuilder.java | 237 | 字段/方法/内部类与 jar 完全一致（含 2 个 append、build、私有 ToolExecutionRequestBuilder） | `OpenAiStreamingResponseBuilder.java:113` `System.out.println("OLOLO " + delta.toolCalls()); // TODO` | 无功能改动，仅上游 1.1.0 没有的 stdout 调试输出 | 调试残留 | 可删（改由 jar 同名类顶替，行为不变，只少一行 stdout） |
| service/AiServiceStreamingResponseHandler.java | 232 | 构造器 13 参 → 15 参；新增 `onPartialToolExecutionRequest`；缺 `onCompleteToolExecutionRequest` | `AiServiceStreamingResponseHandler.java:46-47` 两个 BiConsumer 字段；`AiServiceStreamingResponseHandler.java:109-112` 无 null 检查直调 accept；`AiServiceStreamingResponseHandler.java:83-84` 允许 null | 把模型层工具增量接到 TokenStream 消费者 | 框架缺陷 | 删除会丢功能，需先有替代实现 |
| service/AiServiceTokenStream.java | 193 | 成员超集（上游 10 个 + 2 个回调方法 + 2 个字段）；其余逐项一致 | `AiServiceTokenStream.java:30`、`:32` 新增二进制/源码级方法；`AiServiceTokenStream.java:140-155` 传 15 参 | 让 TokenStream 具备工具调用订阅点并把回调传下去 | 框架缺陷 | 删除会丢功能，需先有替代实现 |
| service/TokenStream.java | 84 | 上游接口 7 个方法，**无** onPartial/onCompleteToolExecutionRequest → fork 新增 2 个抽象方法 | `TokenStream.java:30`、`TokenStream.java:32` | 公开 API 缺少「工具调用增量/完成」订阅入口 | 框架缺陷 | 删除即破坏 `AiCodeGeneratorFacade.java:118` 编译与前端契约 |

合计：**框架缺陷 6 / 结构镜像 1 / 调试残留 1 / 误用规避 0 / 未知 0**。

## 1. 证据基线

- 上游版本：`pom.xml:54-56` `dev.langchain4j:langchain4j:1.1.0`；另 `pom.xml:59-61` open-ai starter 1.1.0-beta7（仅 starter，模型类由 1.1.0 提供）。
- jar：`langchain4j-1.1.0.jar`（service/AiService*）、`langchain4j-core-1.1.0.jar`（model/chat/*、internal/*）、`langchain4j-open-ai-1.1.0.jar`（model/openai/*）。
- 复现命令（JDK21 javap）：

```powershell
$javap='C:\Users\ZMT\.jdks\ms-21.0.10\bin\javap.exe'
$cp='...\langchain4j-open-ai-1.1.0.jar;...\langchain4j-1.1.0.jar;...\langchain4j-core-1.1.0.jar'
& $javap -p -classpath $cp dev.langchain4j.service.TokenStream
& $javap -c -p -classpath $cp dev.langchain4j.service.AiServiceTokenStream
& $javap -c -p -classpath $cp 'dev.langchain4j.model.chat.StreamingChatModel$1'
```

## 2. 逐类判定

### 2.1 internal/ToolExecutionRequestBuilder.java（99 行，判定：框架缺陷）

- 结构对照：`javap -p -classpath langchain4j-1.1.0.jar;langchain4j-core-1.1.0.jar dev.langchain4j.internal.ToolExecutionRequestBuilder` → **错误: 找不到符号**；`jar tf` 两个 jar 也无该条目（同命令对 `service/AiServiceTokenStream`、`internal/Utils.class` 有命中，排除检索失效）。即：这是**上游 1.1.0 不存在的类**，属从更高版本回移的工具类。
- 关键改动：
  - `ToolExecutionRequestBuilder.java:18-24` AtomicReference index/id/name + StringBuffer arguments + allToolExecutionRequests 列表；
  - `ToolExecutionRequestBuilder.java:38-43` `updateIndex` 支持并行 tool_calls 按 index 切换；
  - `ToolExecutionRequestBuilder.java:67-71` `appendArguments` 只追加非空片段；
  - `ToolExecutionRequestBuilder.java:73-84` `build()` 空参数返 `"{}"`（`ToolExecutionRequestBuilder.java:79`）后 `reset()`。
- 解决的问题：OpenAI 流式 tool_calls 是「分片到达」的（先 id，再 name，再 arguments 片段），必须有一个可变累积器 + 按 index 分桶。1.1.0 的 `OpenAiStreamingResponseBuilder` 有私有内部类，但不可复用（`OpenAiStreamingResponseBuilder.java:230` 为 `private static class`）。
- 判定理由：能力缺失型补丁，且被 `OpenAiStreamingChatModel.java:6`/`:123` 唯一依赖 → 框架缺陷，不是镜像、不是调试残留。
- B1：不能单独删；只在工具回调链路整体下线时一并删。

### 2.2 model/chat/StreamingChatModel.java（117 行，判定：框架缺陷）

- 结构对照：成员集合一致（chat(ChatRequest,handler)/doChat/defaultRequestParameters/listeners/provider/chat(String)/chat(List)/supportedCapabilities）。
- 关键改动：`StreamingChatModel.java:46-74` 匿名 observingHandler 里 `StreamingChatModel.java:54-56` 转发 `onPartialToolExecutionRequest`、`StreamingChatModel.java:59-61` 转发 `onCompleteToolExecutionRequest`。
- 决定性证据：jar 内匿名类 `dev.langchain4j.model.chat.StreamingChatModel$1` 的字节码只有 `onPartialResponse`/`onCompleteResponse`/`onError` 三个方法，**没有**这两个转发 → 上游 1.1.0 的 `chat()` 包装器会把工具调用回调静默丢弃，任何 direct-`doChat` 之外的调用都收不到工具增量。fork 这两段是**上游没有的必需转发**。
- 判定理由：补的是上游包装层的能力缺口 → 框架缺陷。
- B1：删除后即使模型层照旧发回调，也会在 `chat()` 这层被吞掉；删除前须有等价替代（自定义装饰器或升级版本）。

### 2.3 model/chat/response/StreamingChatResponseHandler.java（61 行，判定：结构镜像）

- 结构对照：完全一致 —— 3 个 abstract（onPartialResponse/onCompleteResponse/onError）+ 2 个 default 空实现（onPartialToolExecutionRequest/onCompleteToolExecutionRequest），`StreamingChatResponseHandler.java:32` 与 `:42` 均为空方法体，无可补丁内容。
- 关键改动：无。该文件不含任何项目耦合、硬编码、打印或校验删改。
- 判定理由：纯拷贝；上游 1.1.0 已提供同 FQN 同结构的接口，fork 版没有任何行为增量。
- B1：**可直接删**，删除后编译与运行行为均不变（jar 内接口同名同签名）。

### 2.4 model/openai/OpenAiStreamingChatModel.java（433 行，判定：框架缺陷）

- 结构对照：`javap -p` 显示上游有 `private static void handle(ChatCompletionResponse, StreamingChatResponseHandler)`（2 参）+ `lambda$handle$5`…`lambda$doChat$0`；fork 把 `handle` 改成 3 参（`OpenAiStreamingChatModel.java:152-154`，多一个 toolBuilder）。其余成员（构造器、defaultRequestParameters、doChat、listeners、provider、builder、内部 builder 类全部 28 个 setter）与上游一致。
- 关键改动：
  - `OpenAiStreamingChatModel.java:6` 新增 `import dev.langchain4j.internal.ToolExecutionRequestBuilder`（1.1.0 无此类，见 2.1）；
  - `OpenAiStreamingChatModel.java:123` `ToolExecutionRequestBuilder toolBuilder = new ToolExecutionRequestBuilder();`
  - `OpenAiStreamingChatModel.java:130-137` `onComplete` 里先补发一次 `handler.onCompleteToolExecutionRequest(toolBuilder.index(), toolBuilder.build())`；
  - `OpenAiStreamingChatModel.java:187-194` 检测到 `toolCall.index()` 变化时补发上一个 index 的 complete 回调并 `updateIndex`；
  - `OpenAiStreamingChatModel.java:199-213` 每收到 arguments 片段就构造 `partialToolExecutionRequest`（`arguments` 只放**本片段**，`OpenAiStreamingChatModel.java:206`）并调 `handler.onPartialToolExecutionRequest(index, ...)`（`:209`）。
- 决定性证据：`javap -c` 上游该类字节码中**不存在** `onPartialToolExecutionRequest`/`onCompleteToolExecutionRequest` 任何引用 → 1.1.0 的 OpenAI 流式模型完全不暴露工具增量。
- 解决的问题：VUE 项目生成走工具链（`AiCodeGeneratorFacade.java:118-121` 把增量包成 `ToolRequestMessage` 推 SSE），需要「边生成边看工具参数」。
- 判定理由：上游能力缺失 → 框架缺陷。附带瑕疵：`:206` 的 partial arguments 是单片段而非累积值（前端需自行拼），属于设计取舍不属缺陷，B1 需注意语义。
- B1：删除即丢功能（前端工具参数流消失，仅剩 complete 后的 `onToolExecuted`）；必须先有替代实现。

### 2.5 model/openai/OpenAiStreamingResponseBuilder.java（237 行，判定：调试残留）

- 结构对照：**逐项一致** —— 字段（contentBuilder/toolNameBuilder/toolArgumentsBuilder/indexToToolExecutionRequestBuilder/id/created/model/serviceTier/systemFingerprint/tokenUsage/finishReason）、方法（`append(ChatCompletionResponse)`、`append(CompletionResponse)`、`build()`）、私有内部类 `ToolExecutionRequestBuilder`（`OpenAiStreamingResponseBuilder.java:230`）与 jar 全同。
- 关键改动：唯一非上游内容是 `OpenAiStreamingResponseBuilder.java:113`
  ```java
  System.out.println("OLOLO " + delta.toolCalls()); // TODO
  ```
- 决定性证据：`javap -c -p` 上游 `OpenAiStreamingResponseBuilder` 的 `append` 字节码只有 `StringBuffer.append`，**没有** `System.out`/`OLOLO` 常量 → 该打印是 fork 侧加入的临时调试输出，不是 1.1.0 的既有行为。
- 解决的问题：无。它既不产生 partial 回调（回调在 2.4 里做），也不改变 build 逻辑 → 对产品行为零贡献，只在高频流式路径上每次工具分片打一行 stdout（性能与日志噪声）。
- 判定理由：结构镜像 + 一行调试输出，按最可疑项归入调试残留。
- B1：**可删**。删除后 `OpenAiStreamingChatModel.java:122` 的 `new OpenAiStreamingResponseBuilder()` 直接绑到 jar 同名 public 类，行为不变，只是不再打印 OLOLO。

### 2.6 service/AiServiceStreamingResponseHandler.java（232 行，判定：框架缺陷）

- 结构对照：上游 `javap -p` 构造器 13 参（ChatExecutor, AiServiceContext, Object, Consumer, Consumer, Consumer, Consumer, ChatMemory, TokenUsage, List, Map, GuardrailRequestParams, Object；字节码 `:114` 的 `invokespecial` 明确 13 参），方法仅 onPartialResponse/onCompleteResponse/getMemory×2/addToMemory/messagesToSend/onError；fork 构造器 **15 参**（`AiServiceStreamingResponseHandler.java:61-76`，插入两个 BiConsumer），并新增 `onPartialToolExecutionRequest`（`:108-112`）。字段为上游超集（`:46-47`）。
- 关键改动：
  - `AiServiceStreamingResponseHandler.java:46-47`、`:83-84` 新增两个可空 BiConsumer 字段/赋值（**不 ensureNotNull**）；
  - `AiServiceStreamingResponseHandler.java:109-112` 覆写 `onPartialToolExecutionRequest`，直接 `partialToolExecutionRequestHandler.accept(index, partialToolExecutionRequest);`；
  - `AiServiceStreamingResponseHandler.java:142-157` 工具递归重入时把两个新回调传给下一层 handler（工具调用链上不断链）。
- 已定位的两个缺陷（B1 必须知道）：
  1. **NPE 风险**：`:83` 允许 partial handler 为 null，`:111` 却无条件 `accept`；任何未注册 `onPartialToolExecutionRequest` 的 TokenStream 一旦遇到工具调用就 NPE，且该 NPE 会被 `OpenAiStreamingChatModel.java:208-212` 的 catch 转成 `onError`，表现为「莫名其妙流中断」。当前工程唯一 TokenStream 入口 `AiCodeGeneratorFacade.java:118` 恰好注册了该回调，所以线上未暴露（属侥幸，不是设计）。
  2. **死链**：全类**没有**覆写 `onCompleteToolExecutionRequest`；`TokenStream.java:32` 暴露的「工具调用完成」回调因此永远不触发（`OpenAiStreamingChatModel.java:133`/`:189` 发出后在 `:84` 只是存进字段再没人调用）。即 fork 提供的 2 个新 API 里只有 1 个真正可用。
- 判定理由：为把工具增量接到 AI Service 层而必须覆写的上游内部类 → 框架缺陷（虽含上述两个实现瑕疵）。
- B1：删除会同时抹掉「工具增量上抛」能力；需先有替代实现，且替代方案不要复制这两个瑕疵。

### 2.7 service/AiServiceTokenStream.java（193 行，判定：框架缺陷）

- 结构对照：上游成员（构造器 `AiServiceTokenStream(AiServiceTokenStreamParameters)`、5 个 onX、ignoreErrors、start、validateConfiguration、initTemporaryMemory）fork 全部具备 —— 即**超集**，多出 `onPartialToolExecutionRequest`（`:80`）、`onCompleteToolExecutionRequest`（`:86`）与对应字段（`:44-45`）。
- 关键改动：`AiServiceTokenStream.java:80-89` 两个新方法（只存字段，无调用计数校验）；`AiServiceTokenStream.java:140-155` 构造 handler 时多传两个回调。
- 已被证伪的两处「疑似改动」，B1 不要当成补丁点：
  - `AiServiceTokenStream.java:184` `var chatMemory = MessageWindowChatMemory.withMaxMessages(Integer.MAX_VALUE);` —— 上游字节码为 `ldc 2147483647` + `MessageWindowChatMemory.withMaxMessages`，**与上游完全相同**；
  - `AiServiceTokenStream.java:64` `parameters.gretrievedContents()` 这个怪拼写 —— 上游 `AiServiceTokenStreamParameters` 的方法名本来就是 `gretrievedContents()`（javap 已确认），不是笔误。
- 判定理由：为新增接口方法提供实现并把回调下传，属上游 API 缺口的补齐 → 框架缺陷。
- B1：删除会丢功能；且它与 `TokenStream.java:30/32` 是一对，必须同进同退。

### 2.8 service/TokenStream.java（84 行，判定：框架缺陷）

- 结构对照：上游接口 7 个方法（onPartialResponse/onRetrieved/onToolExecuted/onCompleteResponse/onError/ignoreErrors/start）；fork 新增 2 个**抽象**方法 → 结构变化为增补，且属于二进制不兼容的 API 扩张（任何实现该接口的类都必须实现）。
- 关键改动：`TokenStream.java:30` `TokenStream onPartialToolExecutionRequest(BiConsumer<Integer, ToolExecutionRequest>)`、`TokenStream.java:32` `TokenStream onCompleteToolExecutionRequest(...)`。
- 解决的问题：AI Service 层没有任何订阅「工具调用增量」的入口，而产品要在 SSE 里逐片发工具参数。
- 判定理由：公开 API 能力缺失 → 框架缺陷。注意 `:32` 在人工链路里是死的（见 2.6 缺陷 2）。
- B1：这是**最关键的一个文件**：删掉后 `AiCodeGeneratorFacade.java:118` 立即编译失败（javac 找不到符号），前端 `ToolRequestMessage` 契约同时断掉。

## 3. B1 结论建议

### 3.1 删了会立刻改变产品行为（不能裸删）

链路整体 = `TokenStream.java:30/32`（API）→ `AiServiceTokenStream.java:80/86/140-155`（传递）→ `AiServiceStreamingResponseHandler.java:109-112`（上抛）→ `StreamingChatModel.java:54-61`（转发）→ `OpenAiStreamingChatModel.java:203-209`（产生）+ `internal/ToolExecutionRequestBuilder.java`（累积）。这 6 个文件是**一条功能链**，缺一环工具增量即断。

- 删除后的直接后果：`AiCodeGeneratorFacade.java:118-121` 编译失败；即使改掉调用点，VUE 项目流式生成期间前端**再也收不到 `ToolRequestMessage`**，工具调用只在 `onToolExecuted`（`AiCodeGeneratorFacade.java:122-125`）时一次性出现，工具参数不再是流式的 → 属产品可见的体验回退。
- 因此：这 6 个必须**同批**处置，不能逐个删。

### 3.2 可以安全删（无功能影响）

- `model/chat/response/StreamingChatResponseHandler.java`：结构镜像（2.3），删后由 jar 同 FQN 接口顶替，零行为变化。
- `model/openai/OpenAiStreamingResponseBuilder.java`：仅比上游多 `OpenAiStreamingResponseBuilder.java:113` 一行 OLOLO 打印（2.5），删后由 jar 同名 public 类顶替；唯一变化是 stdout 少一行噪声。
- 结论：这 2 个可以先删，用来缩小 B1 的改动面（16 → 14），且不触碰任何功能链路。

### 3.3 必须先有替代实现才能删

对 3.1 的 6 个文件，B1 只有三种合法路径：

1. **升级依赖**（首选，若可达）：升到上游已实装「流式工具调用增量」的 langchain4j 版本，直接删 fork 并在应用层改用官方 API；风险 = 需重新确认 `AiCodeGeneratorFacade.java:118` 的方法名与 `ToolRequestMessage` 结构。
2. **应用层替代**（当前断网环境更现实）：在 `com.yupi.yuaicodemother` 侧自建 `StreamingChatModel` 装饰器 + 自己的工具增量累积器，把增量通过项目自有回调（不再是 `dev.langchain4j.service.TokenStream`）推给 `JsonMessageStreamHandler`；随后 6 个 fork 类可整体删除。工作量集中在 `AiCodeGeneratorFacade.java:112-138` 与模型装配处（`AiCodeGeneratorServiceFactory.java:106`/`:125`）。
3. **保留最小 fork**：只留 `TokenStream` + `AiServiceTokenStream` + `AiServiceStreamingResponseHandler` + `StreamingChatModel` + `OpenAiStreamingChatModel` + `internal/ToolExecutionRequestBuilder`（即 3.1 那 6 个），先修掉 2.6 的 NPE 与死链；这是「不动产品、只收敛」的兜底。

### 3.4 顺带必须修的既有缺陷（不修则 fork 白留）

- `AiServiceStreamingResponseHandler.java:83` 改为 `ensureNotNull` 或在 `:111` 前判空 —— 否则任何未注册回调的工具调用都会以 NPE 中断流。
- `TokenStream.java:32` 这条 API 当前永远不触发（`AiServiceStreamingResponseHandler` 未覆写 `onCompleteToolExecutionRequest`）：要么补实现，要么连同 `AiServiceTokenStream.java:86` 一起删掉，避免留一个骗人的公开方法。
- `OpenAiStreamingResponseBuilder.java:113` 的 OLOLO 打印：无论删不删该文件，都应消失（`:113` 删则回到上游行为）。
