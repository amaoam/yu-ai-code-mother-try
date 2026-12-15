package com.zmt.codemother.agent.run;

import reactor.core.publisher.Flux;

/**
 * 一次生成请求的返回体：运行上下文 + 未被包装的原始内容流。
 */
public record RunHandle(RunContext context, Flux<String> content) {
}
