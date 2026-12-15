package com.zmt.codemother.agent.context;

import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.utils.SpringContextUtil;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * 调用流式模型完成一次非流式压缩请求，只取完整响应文本。
 */
@Component
public class ModelCompactionSummarizer implements CompactionSummarizer {

    private static final int TIMEOUT_SECONDS = 300;

    @Override
    public String summarize(String systemPrompt, String transcriptText) {
        StreamingChatModel model = SpringContextUtil.getBean("streamingChatModelPrototype", StreamingChatModel.class);
        List<ChatMessage> messages = List.of(
                SystemMessage.from(systemPrompt),
                UserMessage.from(transcriptText == null ? "" : transcriptText));
        CompletableFuture<ChatResponse> future = new CompletableFuture<>();
        try {
            model.chat(ChatRequest.builder().messages(messages).build(), new StreamingChatResponseHandler() {
                @Override
                public void onPartialResponse(String partialResponse) {
                    // 压缩请求不需要把增量转发给用户
                }

                @Override
                public void onCompleteResponse(ChatResponse completeResponse) {
                    future.complete(completeResponse);
                }

                @Override
                public void onError(Throwable error) {
                    future.completeExceptionally(error);
                }
            });
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "上下文压缩失败: " + e.getMessage());
        }
        try {
            ChatResponse response = future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            String text = response.aiMessage() == null ? null : response.aiMessage().text();
            if (text == null || text.isBlank()) {
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "上下文压缩失败: 模型返回空摘要");
            }
            return text;
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "上下文压缩失败: " + e.getMessage());
        }
    }
}