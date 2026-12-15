package com.zmt.codemother.config;

import com.zmt.codemother.ai.http.JdkStreamingHttpClientBuilder;
import com.zmt.codemother.monitor.AiModelMonitorListener;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.openai.OpenAiChatRequestParameters;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import jakarta.annotation.Resource;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Scope;

import java.time.Duration;
import java.util.List;

/**
 * 流式对话模型配置
 */
@Configuration
@ConfigurationProperties(prefix = "langchain4j.open-ai.streaming-chat-model")
@Data
public class StreamingChatModelConfig {

    @Resource
    private AiModelMonitorListener aiModelMonitorListener;

    private String baseUrl;

    private String apiKey;

    private String modelName;

    private Integer maxTokens;

    private Double temperature;

    /**
     * 思考强度，DeepSeek 官方取值 low / high / max；为空则采用服务端默认（high）
     */
    private String reasoningEffort;

    private boolean logRequests;

    private boolean logResponses;

    /**
     * 流式模型
     */
    @Bean
    @Scope("prototype")
    public StreamingChatModel streamingChatModelPrototype() {
        return OpenAiStreamingChatModel.builder()
                .apiKey(apiKey)
                .baseUrl(baseUrl)
                .modelName(modelName)
                .maxTokens(maxTokens)
                .temperature(temperature)
                .logRequests(logRequests)
                .logResponses(logResponses)
                .listeners(List.of(aiModelMonitorListener))
                // reasoning_effort 只存在于 OpenAI 专属请求参数里，langchain4j 的 builder 没有直连方法，
                // 通过 defaultRequestParameters 下发；builder 显式设置的其它字段优先级更高，不会被覆盖
                .defaultRequestParameters(OpenAiChatRequestParameters.builder()
                        .reasoningEffort(reasoningEffort)
                        .build())
                // 默认的 SpringRestClient 会聚合整段 SSE 响应，换 JDK HttpClient 才能逐字流式
                .httpClientBuilder(new JdkStreamingHttpClientBuilder()
                        .connectTimeout(Duration.ofSeconds(30))
                        .logRequests(logRequests)
                        .logResponses(logResponses))
                .build();
    }
}
