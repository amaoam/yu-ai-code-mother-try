package com.zmt.codemother.agent;

import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 提示词加载器：从 classpath 读 prompt/*.txt，进程内缓存。
 * <p>
 * 取代原来靠 LangChain4j {@code @SystemMessage(fromResource = ...)} 注入的方式，
 * 提示词版本化与模板化在 B3 板块继续演进，这里只保留最小可用的加载能力。
 */
@Component
public class PromptLoader {

    private final Map<String, String> cache = new ConcurrentHashMap<>();

    /**
     * 读取提示词
     *
     * @param resourcePath classpath 路径，例如 prompt/codegen-html-system-prompt.txt
     */
    public String load(String resourcePath) {
        return cache.computeIfAbsent(resourcePath, path -> {
            try {
                ClassPathResource resource = new ClassPathResource(path);
                return resource.getContentAsString(StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new BusinessException(ErrorCode.SYSTEM_ERROR, "提示词加载失败: " + path);
            }
        });
    }
}
