package com.zmt.codemother.ai.http;

import dev.langchain4j.exception.HttpException;
import dev.langchain4j.http.client.HttpClient;
import dev.langchain4j.http.client.HttpRequest;
import dev.langchain4j.http.client.SuccessfulHttpResponse;
import dev.langchain4j.http.client.sse.ServerSentEventListener;
import dev.langchain4j.http.client.sse.ServerSentEventParser;

import lombok.extern.slf4j.Slf4j;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * langchain4j HttpClient 的 JDK 实现
 * <p>
 * 区别只在流式路径：响应体以 InputStream 交付，交给 ServerSentEventParser 边读边回调，
 * 不在内存里聚合整段响应。
 */
@Slf4j
public class JdkStreamingHttpClient implements HttpClient {

    /**
     * JDK HttpClient 不允许设置的受限请求头
     */
    private static final Set<String> RESTRICTED_HEADERS = Set.of("connection", "content-length", "expect", "host", "upgrade");

    private final java.net.http.HttpClient httpClient;

    private final Duration readTimeout;

    private final boolean logRequests;

    private final boolean logResponses;

    /**
     * 流式读取线程：每个请求一条虚拟线程，读流阻塞不影响调用线程
     */
    private static final java.util.concurrent.ExecutorService STREAM_EXECUTOR =
            java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();

    JdkStreamingHttpClient(Duration connectTimeout, Duration readTimeout, boolean logRequests, boolean logResponses) {
        this.logRequests = logRequests;
        this.logResponses = logResponses;
        java.net.http.HttpClient.Builder builder = java.net.http.HttpClient.newBuilder()
                .version(java.net.http.HttpClient.Version.HTTP_1_1);
        if (connectTimeout != null) {
            builder.connectTimeout(connectTimeout);
        }
        this.httpClient = builder.build();
        this.readTimeout = readTimeout;
    }

    @Override
    public SuccessfulHttpResponse execute(HttpRequest request) throws HttpException {
        try {
            HttpResponse<String> response = httpClient.send(toJdkRequest(request, readTimeout), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                throw new HttpException(response.statusCode(), response.body());
            }
            return SuccessfulHttpResponse.builder()
                    .statusCode(response.statusCode())
                    .headers(response.headers().map())
                    .body(response.body())
                    .build();
        } catch (HttpException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalArgumentException("请求被中断: " + request.url(), e);
        } catch (Exception e) {
            throw new IllegalArgumentException("请求失败: " + request.url(), e);
        }
    }

    @Override
    public void execute(HttpRequest request, ServerSentEventParser parser, ServerSentEventListener listener) {
        // 必须异步返回：调用方（OpenAiStreamingChatModel.chat）默认流式请求不阻塞当前线程。
        // 同步读流会让 Agent 循环卡在 chat() 里，取消与轮次超时都只能在整段响应结束后才生效。
        STREAM_EXECUTOR.submit(() -> doExecuteStreaming(request, parser, listener));
    }

    private void doExecuteStreaming(HttpRequest request, ServerSentEventParser parser, ServerSentEventListener listener) {
        try {
            HttpResponse<InputStream> response = httpClient.send(toJdkRequest(request, null), HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                if (response.statusCode() >= 400) {
                    listener.onError(new HttpException(response.statusCode(), new String(body.readAllBytes())));
                    return;
                }
                if (logResponses) {
                    log.debug("大模型流式响应状态 {}", response.statusCode());
                }
                listener.onOpen(SuccessfulHttpResponse.builder()
                        .statusCode(response.statusCode())
                        .headers(response.headers().map())
                        .build());
                parser.parse(body, listener);
            }
            listener.onClose();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            listener.onError(e);
        } catch (Exception e) {
            listener.onError(e);
        }
    }

    private java.net.http.HttpRequest toJdkRequest(HttpRequest request, Duration timeout) {
        if (logRequests) {
            log.debug("大模型请求 {} {}\n{}", request.method(), request.url(), request.body());
        }
        java.net.http.HttpRequest.Builder builder = java.net.http.HttpRequest.newBuilder(URI.create(request.url()));
        // 流式请求不能加整体超时，否则长文本生成会被中途掐断
        if (timeout != null) {
            builder.timeout(timeout);
        }
        for (Map.Entry<String, List<String>> header : request.headers().entrySet()) {
            if (RESTRICTED_HEADERS.contains(header.getKey().toLowerCase())) {
                continue;
            }
            for (String value : header.getValue()) {
                builder.header(header.getKey(), value);
            }
        }
        java.net.http.HttpRequest.BodyPublisher publisher = request.body() == null
                ? java.net.http.HttpRequest.BodyPublishers.noBody()
                : java.net.http.HttpRequest.BodyPublishers.ofString(request.body());
        return builder.method(request.method().name(), publisher).build();
    }
}
