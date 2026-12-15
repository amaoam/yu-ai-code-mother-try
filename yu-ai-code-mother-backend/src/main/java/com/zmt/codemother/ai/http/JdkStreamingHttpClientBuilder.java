package com.zmt.codemother.ai.http;

import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpClientBuilder;

import java.time.Duration;

/**
 * 基于 JDK HttpClient 的 langchain4j HTTP 客户端构建器
 * <p>
 * langchain4j 默认的 SpringRestClient 会把整段 SSE 响应体读完再回调，导致流式输出变成一次性吐出；
 * 这里用 JDK HttpClient 的 InputStream 直接逐行解析，恢复真正的逐字流式。
 */
public class JdkStreamingHttpClientBuilder implements HttpClientBuilder {

    private Duration connectTimeout;

    private Duration readTimeout;

    private boolean logRequests;

    private boolean logResponses;

    /**
     * 是否打印请求体。langchain4j 的 logRequests 只对它自带的 HTTP 客户端生效，这里补一份等价能力
     */
    public JdkStreamingHttpClientBuilder logRequests(boolean logRequests) {
        this.logRequests = logRequests;
        return this;
    }

    /**
     * 是否打印响应状态
     */
    public JdkStreamingHttpClientBuilder logResponses(boolean logResponses) {
        this.logResponses = logResponses;
        return this;
    }

    @Override
    public Duration connectTimeout() {
        return connectTimeout;
    }

    @Override
    public JdkStreamingHttpClientBuilder connectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
        return this;
    }

    @Override
    public Duration readTimeout() {
        return readTimeout;
    }

    @Override
    public JdkStreamingHttpClientBuilder readTimeout(Duration readTimeout) {
        this.readTimeout = readTimeout;
        return this;
    }

    @Override
    public HttpClient build() {
        return new JdkStreamingHttpClient(connectTimeout, readTimeout, logRequests, logResponses);
    }
}
