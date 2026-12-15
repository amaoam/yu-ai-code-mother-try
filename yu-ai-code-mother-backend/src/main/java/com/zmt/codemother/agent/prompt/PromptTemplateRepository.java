package com.zmt.codemother.agent.prompt;

import cn.hutool.core.util.StrUtil;
import cn.hutool.crypto.digest.DigestUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 提示词模板仓库：启动时按 prompt/prompt-manifest.json 加载全部模板并校验必需段，
 * 缺段或空内容直接让应用启动失败。
 */
@Slf4j
@Component
public class PromptTemplateRepository {

    public static final String MANIFEST_PATH = "prompt/prompt-manifest.json";

    /**
     * 缺一不可的模板 id：五个系统提示词段 + PLAN 模式的只读/规划段 + 三个任务段
     */
    public static final List<String> REQUIRED_IDS = List.of(
            "core", "environment", "memory", "skills-catalog", "mode-react", "mode-plan",
            "task-html", "task-multi-file", "task-vue-project");

    private final Map<String, PromptTemplate> templates = new ConcurrentHashMap<>();

    @PostConstruct
    public void init() {
        Map<String, PromptTemplate> loaded = loadTemplates();
        validateRequired(loaded, REQUIRED_IDS);
        templates.clear();
        templates.putAll(loaded);
        log.info("提示词模板加载完成，共 {} 个: {}", templates.size(), templates.keySet());
    }

    /**
     * 读取 manifest 并加载每个模板文件
     */
    Map<String, PromptTemplate> loadTemplates() {
        String manifestText = readClasspath(MANIFEST_PATH);
        JSONObject manifest = JSONUtil.parseObj(manifestText);
        Map<String, PromptTemplate> loaded = new LinkedHashMap<>();
        for (String id : manifest.keySet()) {
            JSONObject entry = manifest.getJSONObject(id);
            String path = entry.getStr("path");
            String version = entry.getStr("version");
            if (StrUtil.isBlank(path) || StrUtil.isBlank(version)) {
                throw new IllegalStateException("提示词模板声明不完整: " + id);
            }
            String content = readClasspath(path);
            loaded.put(id, new PromptTemplate(id, version.trim(), path, content, sha256(content)));
        }
        return loaded;
    }

    /**
     * 校验必需段是否齐全且非空
     */
    static void validateRequired(Map<String, PromptTemplate> loaded, List<String> requiredIds) {
        List<String> missing = new ArrayList<>();
        for (String id : requiredIds) {
            PromptTemplate template = loaded.get(id);
            if (template == null || StrUtil.isBlank(template.version()) || StrUtil.isBlank(template.content())) {
                missing.add(id);
            }
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("提示词模板缺失或为空: " + missing);
        }
    }

    public PromptTemplate require(String id) {
        PromptTemplate template = templates.get(id);
        if (template == null) {
            throw new IllegalStateException("提示词模板不存在: " + id);
        }
        return template;
    }

    public String content(String id) {
        return require(id).content();
    }

    /**
     * 渲染模板：只替换调用方给出的 ${key} 占位符
     */
    public String render(String id, Map<String, String> variables) {
        String text = require(id).content();
        if (variables != null) {
            for (Map.Entry<String, String> entry : variables.entrySet()) {
                text = text.replace("${" + entry.getKey() + "}", entry.getValue() == null ? "" : entry.getValue());
            }
        }
        return text;
    }

    public Map<String, PromptTemplate> all() {
        return Collections.unmodifiableMap(templates);
    }

    private String readClasspath(String path) {
        ClassPathResource resource = new ClassPathResource(path);
        if (!resource.exists()) {
            throw new IllegalStateException("提示词资源不存在: " + path);
        }
        try (var in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("提示词资源读取失败: " + path, e);
        }
    }

    static String sha256(String text) {
        return DigestUtil.sha256Hex(text);
    }
}
