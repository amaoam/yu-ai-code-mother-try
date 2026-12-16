package com.zmt.codemother.agent.skill;

import cn.hutool.core.util.StrUtil;
import com.zmt.codemother.agent.ToolRegistry;
import com.zmt.codemother.agent.context.TokenEstimator;
import com.zmt.codemother.workspace.WorkspaceRoot;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 技能注册表（B4 渐进式披露）：
 * <ul>
 *   <li>来源三层：项目级 &lt;root&gt;/.meta/&lt;appId&gt;/skills/ &gt; 平台级 &lt;tmp&gt;/.skills/ &gt; 内置 classpath:skills/；</li>
 *   <li>system prompt 只注入元数据（每技能 ≤2 行、总量 ≤400 token），正文与 references 只在模型调用
 *       {@code skill} 工具时按需加载；</li>
 *   <li>项目级技能只对所属 appId 可见；frontmatter 的 allowedTools 必须全部是在册工具名，
 *       声明未知工具会被判为无效技能并拒绝加载。</li>
 * </ul>
 * <p>
 * 注意：allowedTools 的校验故意推迟到 catalog/load 时进行——ToolRegistry 依赖 ToolManager，
 * 而 ToolManager 会注入 SkillTool，若在 {@link #init()} 里取 ToolRegistry 会形成循环依赖。
 */
@Slf4j
@Component
public class SkillRegistry {

    public static final String SKILL_FILE = "SKILL.md";
    public static final String REFERENCES_DIR = "references";
    public static final String BUILTIN_LOCATION = "classpath*:skills/*/SKILL.md";
    public static final int MAX_CATALOG_TOKENS = 400;
    public static final int MAX_REFERENCE_BYTES = 64 * 1024;
    public static final String EMPTY_CATALOG = "（当前没有额外技能，直接使用内置工具完成任务。）";

    private static final Pattern NAME_PATTERN = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final Pattern BUILTIN_SKILL_URL = Pattern.compile("/skills/([^/]+)/SKILL\\.md$");

    private final WorkspaceRoot workspaceRoot;
    private final TokenEstimator tokenEstimator;
    private final Supplier<Set<String>> knownToolNamesSupplier;
    private final PathMatchingResourcePatternResolver resourceResolver = new PathMatchingResourcePatternResolver();
    private final Map<String, SkillDefinition> builtinSkills = new LinkedHashMap<>();

    @Autowired
    private ObjectProvider<ToolRegistry> toolRegistryProvider;

    @Autowired
    public SkillRegistry(WorkspaceRoot workspaceRoot, TokenEstimator tokenEstimator) {
        this(workspaceRoot, tokenEstimator, null);
    }

    /**
     * 可注入已知工具名集合的构造器，供无 Spring 的单测使用
     */
    public SkillRegistry(WorkspaceRoot workspaceRoot, TokenEstimator tokenEstimator,
                         Supplier<Set<String>> knownToolNamesSupplier) {
        this.workspaceRoot = workspaceRoot;
        this.tokenEstimator = tokenEstimator;
        this.knownToolNamesSupplier = knownToolNamesSupplier;
    }

    /**
     * 启动时只扫描内置技能（classpath:skills/*{@literal /}SKILL.md），格式错误直接让应用启动失败
     */
    @PostConstruct
    public void init() {
        builtinSkills.clear();
        Resource[] resources;
        try {
            resources = resourceResolver.getResources(BUILTIN_LOCATION);
        } catch (IOException e) {
            throw new IllegalStateException("扫描内置技能失败", e);
        }
        for (Resource resource : resources) {
            String url = urlOf(resource);
            Matcher matcher = BUILTIN_SKILL_URL.matcher(url);
            if (!matcher.find()) {
                continue;
            }
            String dirName = URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8);
            try {
                String text = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                SkillDefinition definition = parseSkill(null, dirName, text, SkillSource.BUILTIN);
                builtinSkills.put(definition.metadata().name(), definition);
            } catch (Exception e) {
                throw new IllegalStateException("内置技能无效: " + dirName + ", " + e.getMessage(), e);
            }
        }
        log.info("内置技能加载完成，共 {} 个: {}", builtinSkills.size(), builtinSkills.keySet());
    }

    /**
     * 当前 appId 可见的技能元数据（项目 > 平台 > 内置，按名称排序保证稳定）
     */
    public List<SkillMetadata> catalog(long appId) {
        return visibleSkills(appId).values().stream()
                .map(SkillDefinition::metadata)
                .sorted(Comparator.comparing(SkillMetadata::name))
                .toList();
    }

    /**
     * 渲染注入 system prompt 的 skills-catalog 段内容：只有元数据，正文零 token
     */
    public String renderCatalog(long appId) {
        List<SkillMetadata> catalog = catalog(appId);
        if (catalog.isEmpty()) {
            return EMPTY_CATALOG;
        }
        StringBuilder sb = new StringBuilder();
        long usedTokens = 0;
        for (SkillMetadata metadata : catalog) {
            String entry = formatEntry(metadata);
            long cost = tokenEstimator.estimateBaseline(entry + "\n");
            if (usedTokens + cost > MAX_CATALOG_TOKENS) {
                log.warn("技能目录超出 token 预算，后续技能不再注入: appId={} used={} next={} name={}",
                        appId, usedTokens, cost, metadata.name());
                break;
            }
            sb.append(entry).append("\n");
            usedTokens += cost;
        }
        return sb.length() == 0 ? EMPTY_CATALOG : sb.toString().trim();
    }

    /**
     * 加载技能正文与 references 清单
     */
    public SkillDocument load(long appId, String name) {
        SkillDefinition definition = resolve(appId, name);
        log.info("技能加载 appId={} name={} source={} version={} references={}", appId,
                definition.metadata().name(), definition.metadata().source(),
                definition.metadata().version(), definition.references().size());
        return new SkillDocument(definition.metadata(), definition.body(), definition.references());
    }

    /**
     * 读取技能 references/ 下的单个引用文件（只允许该技能 references 目录内的相对路径）
     */
    public String loadReference(long appId, String name, String reference) {
        SkillDefinition definition = resolve(appId, name);
        String normalized = normalizeReference(reference);
        if (!definition.references().contains(normalized)) {
            throw new SkillException("引用文件不存在: " + reference);
        }
        String content = definition.dir() == null
                ? readBuiltinReference(definition.metadata().name(), normalized)
                : readFileReference(definition.dir(), normalized);
        log.info("技能引用加载 appId={} name={} reference={} bytes={}", appId, name, normalized,
                content.length());
        return content;
    }

    private SkillDefinition resolve(long appId, String name) {
        if (name == null || !NAME_PATTERN.matcher(name.trim()).matches()) {
            throw new SkillException("技能名称不合法: " + name);
        }
        SkillDefinition definition = visibleSkills(appId).get(name.trim());
        if (definition == null) {
            throw new SkillException("技能不存在或当前项目不可见: " + name);
        }
        return definition;
    }

    private Map<String, SkillDefinition> visibleSkills(long appId) {
        Set<String> knownTools = knownToolNames();
        Map<String, SkillDefinition> merged = new LinkedHashMap<>();
        for (SkillDefinition definition : builtinSkills.values()) {
            putIfValid(merged, definition, knownTools);
        }
        scanDirectory(workspaceRoot.platformSkillsDir(), SkillSource.PLATFORM, knownTools, merged);
        scanDirectory(workspaceRoot.projectSkillsDir(appId), SkillSource.PROJECT, knownTools, merged);
        return merged;
    }

    private void putIfValid(Map<String, SkillDefinition> target, SkillDefinition definition,
                            Set<String> knownTools) {
        for (String tool : definition.metadata().allowedTools()) {
            if (!knownTools.contains(tool)) {
                log.warn("拒绝无效技能 {}（来源 {}）：allowedTools 声明了未在册工具 {}",
                        definition.metadata().name(), definition.metadata().source(), tool);
                return;
            }
        }
        target.put(definition.metadata().name(), definition);
    }

    private void scanDirectory(Path root, SkillSource source, Set<String> knownTools,
                               Map<String, SkillDefinition> target) {
        if (root == null || !Files.isDirectory(root)) {
            return;
        }
        try (Stream<Path> children = Files.list(root)) {
            children.filter(Files::isDirectory)
                    .sorted()
                    .forEach(dir -> scanOneSkill(dir, source, knownTools, target));
        } catch (IOException e) {
            log.warn("扫描技能目录失败 {}: {}", root, e.getMessage());
        }
    }

    private void scanOneSkill(Path dir, SkillSource source, Set<String> knownTools,
                              Map<String, SkillDefinition> target) {
        String dirName = dir.getFileName().toString();
        Path skillFile = dir.resolve(SKILL_FILE);
        if (!Files.isRegularFile(skillFile)) {
            log.warn("忽略技能目录 {}（缺少 {}）", dir, SKILL_FILE);
            return;
        }
        try {
            String text = Files.readString(skillFile);
            SkillDefinition definition = parseSkill(dir, dirName, text, source);
            putIfValid(target, definition, knownTools);
        } catch (Exception e) {
            log.warn("忽略无效技能 {}/{}: {}", source, dirName, e.getMessage());
        }
    }

    private SkillDefinition parseSkill(Path dir, String dirName, String text, SkillSource source) {
        if (dirName == null || !NAME_PATTERN.matcher(dirName).matches()) {
            throw new SkillException("技能目录名不合法: " + dirName);
        }
        String normalized = text.replace("\r\n", "\n");
        if (normalized.startsWith("\uFEFF")) {
            normalized = normalized.substring(1);
        }
        String[] lines = normalized.split("\n", -1);
        if (lines.length == 0 || !"---".equals(lines[0].trim())) {
            throw new SkillException("缺少 frontmatter");
        }
        int closing = -1;
        for (int i = 1; i < lines.length; i++) {
            if ("---".equals(lines[i].trim())) {
                closing = i;
                break;
            }
        }
        if (closing < 0) {
            throw new SkillException("frontmatter 未闭合");
        }
        Map<String, String> fields = new LinkedHashMap<>();
        for (int i = 1; i < closing; i++) {
            String line = lines[i];
            if (StrUtil.isBlank(line)) {
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String key = line.substring(0, colon).trim();
            String value = stripQuotes(line.substring(colon + 1).trim());
            fields.put(key, value);
        }
        String name = fields.get("name");
        if (StrUtil.isBlank(name) || !NAME_PATTERN.matcher(name).matches()) {
            throw new SkillException("技能 name 缺失或不合法");
        }
        if (!name.equals(dirName)) {
            throw new SkillException("技能 name 与目录名不一致: " + name + " != " + dirName);
        }
        String description = fields.get("description");
        if (StrUtil.isBlank(description)) {
            throw new SkillException("技能 description 不能为空");
        }
        String whenToUse = fields.getOrDefault("whenToUse", "");
        String version = StrUtil.blankToDefault(fields.get("version"), "1.0.0");
        List<String> allowedTools = parseAllowedTools(fields.get("allowedTools"));
        String body = String.join("\n", Arrays.copyOfRange(lines, closing + 1, lines.length)).trim();
        if (StrUtil.isBlank(body)) {
            throw new SkillException("技能正文不能为空");
        }
        List<String> references = dir == null ? scanClasspathReferences(name) : scanFileReferences(dir);
        SkillMetadata metadata = new SkillMetadata(name, description.trim(), whenToUse.trim(), version,
                allowedTools, source);
        return new SkillDefinition(metadata, dir, body, references);
    }

    private static List<String> parseAllowedTools(String raw) {
        if (StrUtil.isBlank(raw)) {
            return List.of();
        }
        String value = raw.trim();
        if (value.startsWith("[") && value.endsWith("]")) {
            value = value.substring(1, value.length() - 1);
        }
        List<String> result = new ArrayList<>();
        for (String part : value.split(",")) {
            String tool = stripQuotes(part.trim());
            if (!tool.isEmpty() && !result.contains(tool)) {
                result.add(tool);
            }
        }
        return List.copyOf(result);
    }

    private static String stripQuotes(String value) {
        if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("'") && value.endsWith("'")))) {
            return value.substring(1, value.length() - 1);
        }
        return value;
    }

    private static List<String> scanFileReferences(Path dir) {
        Path refDir = dir.resolve(REFERENCES_DIR);
        if (!Files.isDirectory(refDir)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(refDir)) {
            return walk.filter(Files::isRegularFile)
                    .map(path -> dir.relativize(path).toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new SkillException("扫描 references 失败: " + e.getMessage());
        }
    }

    private List<String> scanClasspathReferences(String name) {
        String location = "classpath*:skills/" + name + "/references/**";
        try {
            Resource[] resources = resourceResolver.getResources(location);
            Pattern pattern = Pattern.compile("/skills/" + Pattern.quote(name) + "/(references/.+)$");
            TreeSet<String> refs = new TreeSet<>();
            for (Resource resource : resources) {
                String url = urlOf(resource);
                Matcher matcher = pattern.matcher(url);
                if (matcher.find() && !url.endsWith("/")) {
                    refs.add(URLDecoder.decode(matcher.group(1), StandardCharsets.UTF_8));
                }
            }
            return List.copyOf(refs);
        } catch (IOException e) {
            throw new SkillException("扫描内置技能 references 失败: " + e.getMessage());
        }
    }

    private static String readFileReference(Path dir, String normalized) {
        try {
            Path refRoot = dir.resolve(REFERENCES_DIR).toAbsolutePath().normalize();
            Path path = dir.resolve(normalized).toAbsolutePath().normalize();
            if (!path.startsWith(refRoot) || !Files.isRegularFile(path)) {
                throw new SkillException("引用文件不存在: " + normalized);
            }
            long size = Files.size(path);
            if (size > MAX_REFERENCE_BYTES) {
                throw new SkillException("引用文件过大（上限 " + MAX_REFERENCE_BYTES + " 字节）: " + normalized);
            }
            return Files.readString(path);
        } catch (IOException e) {
            throw new SkillException("读取引用文件失败: " + normalized + ", " + e.getMessage());
        }
    }

    private static String readBuiltinReference(String name, String normalized) {
        ClassPathResource resource = new ClassPathResource("skills/" + name + "/" + normalized);
        if (!resource.exists()) {
            throw new SkillException("引用文件不存在: " + normalized);
        }
        try (InputStream in = resource.getInputStream()) {
            byte[] bytes = in.readNBytes(MAX_REFERENCE_BYTES + 1);
            if (bytes.length > MAX_REFERENCE_BYTES) {
                throw new SkillException("引用文件过大（上限 " + MAX_REFERENCE_BYTES + " 字节）: " + normalized);
            }
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new SkillException("读取引用文件失败: " + normalized + ", " + e.getMessage());
        }
    }

    private static String normalizeReference(String reference) {
        if (reference == null || reference.isBlank()) {
            throw new SkillException("引用文件路径不能为空");
        }
        String value = reference.trim().replace('\\', '/');
        if (value.startsWith("/")) {
            throw new SkillException("引用文件路径不能是绝对路径: " + reference);
        }
        for (String segment : value.split("/")) {
            if ("..".equals(segment)) {
                throw new SkillException("引用文件路径越界: " + reference);
            }
        }
        while (value.startsWith("./")) {
            value = value.substring(2);
        }
        if (!value.startsWith(REFERENCES_DIR + "/")) {
            value = REFERENCES_DIR + "/" + value;
        }
        value = value.replaceAll("/{2,}", "/");
        if (value.contains("references/../") || value.endsWith("/")) {
            throw new SkillException("引用文件路径不合法: " + reference);
        }
        return value;
    }

    private String formatEntry(SkillMetadata metadata) {
        StringBuilder sb = new StringBuilder();
        sb.append("- ").append(metadata.name()).append(" (v").append(metadata.version()).append("): ")
                .append(oneLine(metadata.description()));
        if (StrUtil.isNotBlank(metadata.whenToUse())) {
            sb.append("\n  适用：").append(oneLine(metadata.whenToUse()));
        }
        return sb.toString();
    }

    private static String oneLine(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("\\s+", " ").trim();
    }

    private Set<String> knownToolNames() {
        if (knownToolNamesSupplier != null) {
            return knownToolNamesSupplier.get();
        }
        if (toolRegistryProvider != null) {
            ToolRegistry registry = toolRegistryProvider.getIfAvailable();
            if (registry != null) {
                return registry.registeredToolNames();
            }
        }
        return Set.of();
    }

    private static String urlOf(Resource resource) {
        try {
            return resource.getURL().toString();
        } catch (IOException e) {
            throw new SkillException("读取技能资源地址失败: " + e.getMessage());
        }
    }
}
