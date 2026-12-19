package com.zmt.codemother.workspace;

import com.zmt.codemother.agent.subagent.SubagentScope;
import com.zmt.codemother.constant.AppConstant;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * workspace 物理边界（决策 D10）。
 * <p>
 * 两套根目录，刻意不嵌套：
 * <ul>
 *   <li>项目根：只放纯源码，会被 {@code StaticResourceController} 以 /static/{deployKey}/** 直接对外提供；</li>
 *   <li>内部根：放 MEMORY.md、transcript、运行日志，既不进项目根（否则 ZIP 下载会泄漏），
 *       也不在项目根的子树里（否则 HTTP 静态路由能直接读到）。</li>
 * </ul>
 * 因此内部根必须是项目根的**兄弟目录**，不能是它的子目录。
 * <p>
 * 目录命名的过渡约定（决策 D18）：
 * <ul>
 *   <li>{@link #projectDir(long)} 是目标形态 {@code <base>/<appId>}，B8 与前端静态 URL 一起切换；</li>
 *   <li>{@link #vueProjectDir(long)} 是当前形态 {@code <base>/vue_project_<appId>}，
 *       B1 起所有工具写文件都必须走它，保证预览 URL 不变。</li>
 * </ul>
 */
@Component
public class WorkspaceRoot {

    /**
     * 内部文件子目录名（相对内部根）
     */
    private static final String META_DIR = ".meta";

    /**
     * 工具可写目录的旧命名前缀，与前端预览 URL 约定一致
     */
    private static final String VUE_PROJECT_PREFIX = "vue_project_";

    /**
     * 项目根
     */
    private final Path projectBase;

    /**
     * 内部根（内部文件的父目录，metaBase 是它下面的 .meta）
     */
    private final Path internalBase;

    /**
     * 内部根
     */
    private final Path metaBase;

    /**
     * 平台级技能目录名（相对内部根）
     */
    private static final String PLATFORM_SKILLS_DIR = ".skills";

    /**
     * 项目级技能目录名（相对 metaDir）
     */
    private static final String PROJECT_SKILLS_DIR = "skills";

    /**
     * 用户级记忆目录名（相对 metaBase）
     */
    private static final String USERS_DIR = "users";

    private static final String VUE_PROJECT_TYPE = "vue_project";
    private static final String BUILDS_DIR = "builds";
    private static final String ARTIFACTS_DIR = "artifacts";
    private static final String DEPLOYMENTS_DIR = "deployments";
    private static final String BY_KEY_DIR = "by-key";
    private static final String ARCHIVES_DIR = "archives";
    private static final String CURRENT_FILE = "current";

    public WorkspaceRoot() {
        this(Paths.get(AppConstant.CODE_OUTPUT_ROOT_DIR), Paths.get(AppConstant.CODE_OUTPUT_ROOT_DIR).getParent());
    }

    public WorkspaceRoot(Path projectBase, Path internalBase) {
        this.projectBase = projectBase.toAbsolutePath().normalize();
        this.internalBase = internalBase.toAbsolutePath().normalize();
        this.metaBase = this.internalBase.resolve(META_DIR);
    }

    /**
     * 项目根目录（纯源码，目标形态）
     */
    public Path projectDir(long appId) {
        return projectBase.resolve(String.valueOf(appId));
    }

    /**
     * 按代码生成类型定位应用源码目录：{@code <projectBase>/<codeGenType>_<appId>}。
     * 目录命名与 CodeFileSaverTemplate 保持一致，HTML / MULTI_FILE / VUE_PROJECT 都由此统一管理。
     */
    public Path appProjectDir(long appId, String codeGenType) {
        if (codeGenType == null || !codeGenType.matches("[a-z0-9_]+")) {
            throw new IllegalArgumentException("非法的代码生成类型: " + codeGenType);
        }
        return projectBase.resolve(codeGenType + "_" + appId);
    }

    /**
     * Vue 项目目录（工具唯一可写目录）
     */
    public Path vueProjectDir(long appId) {
        return appProjectDir(appId, VUE_PROJECT_TYPE);
    }

    /**
     * 应用构建记录目录：<internalBase>/builds/<appId>
     */
    public Path buildsAppDir(long appId) {
        return internalBase.resolve(BUILDS_DIR).resolve(String.valueOf(appId));
    }

    /**
     * 单次构建目录：<internalBase>/builds/<appId>/<buildId>
     */
    public Path buildDir(long appId, String buildId) {
        return buildsAppDir(appId).resolve(buildId);
    }

    /**
     * 应用产物目录集合：<internalBase>/artifacts/<appId>
     */
    public Path artifactsAppDir(long appId) {
        return internalBase.resolve(ARTIFACTS_DIR).resolve(String.valueOf(appId));
    }

    /**
     * 不可变产物目录：<internalBase>/artifacts/<appId>/<artifactId>
     */
    public Path artifactDir(long appId, String artifactId) {
        if (artifactId == null || !artifactId.matches("art_[0-9a-f]{24}")) {
            throw new IllegalArgumentException("非法的产物 ID: " + artifactId);
        }
        return artifactsAppDir(appId).resolve(artifactId);
    }

    /**
     * 应用发布目录集合：<internalBase>/deployments/<appId>
     */
    public Path deploymentsAppDir(long appId) {
        return internalBase.resolve(DEPLOYMENTS_DIR).resolve(String.valueOf(appId));
    }

    /**
     * 单个发布版本目录：<internalBase>/deployments/<appId>/<version>
     */
    public Path deploymentDir(long appId, String version) {
        if (version == null || !version.matches("v[0-9A-Za-z._-]+")) {
            throw new IllegalArgumentException("非法的发布版本号: " + version);
        }
        return deploymentsAppDir(appId).resolve(version);
    }

    /**
     * current 指针文件：指向当前生效的版本号
     */
    public Path currentPointer(long appId) {
        return deploymentsAppDir(appId).resolve(CURRENT_FILE);
    }

    /**
     * deployKey -> appId 索引文件：<internalBase>/deployments/by-key/<deployKey>
     */
    public Path deployKeyIndexFile(String deployKey) {
        if (deployKey == null || !deployKey.matches("[A-Za-z0-9]+")) {
            throw new IllegalArgumentException("非法的部署标识: " + deployKey);
        }
        return internalBase.resolve(DEPLOYMENTS_DIR).resolve(BY_KEY_DIR).resolve(deployKey);
    }

    /**
     * 临时压缩包目录：<internalBase>/archives/<appId>
     */
    public Path archivesAppDir(long appId) {
        return internalBase.resolve(ARCHIVES_DIR).resolve(String.valueOf(appId));
    }

    /**
     * 内部目录（记忆、transcript、日志）
     */
    public Path metaDir(long appId) {
        return metaBase.resolve(String.valueOf(appId));
    }

    /**
     * 项目记忆文件
     */
    public Path memoryFile(long appId) {
        return metaDir(appId).resolve("MEMORY.md");
    }

    /**
     * 用户偏好目录：<metaBase>/users/<userId>（跨项目，按用户隔离）
     */
    public Path userMetaDir(long userId) {
        return metaBase.resolve(USERS_DIR).resolve(String.valueOf(userId));
    }

    /**
     * 用户偏好记忆文件
     */
    public Path userMemoryFile(long userId) {
        return userMetaDir(userId).resolve("MEMORY.md");
    }

    /**
     * 平台级技能目录：<internalBase>/.skills（所有应用可见，低于项目级、高于内置）
     */
    public Path platformSkillsDir() {
        return internalBase.resolve(PLATFORM_SKILLS_DIR);
    }

    /**
     * 项目级技能目录：<metaBase>/<appId>/skills（只对所属 appId 可见，且不在静态资源根内）
     */
    public Path projectSkillsDir(long appId) {
        return metaDir(appId).resolve(PROJECT_SKILLS_DIR);
    }

    /**
     * 子代理隔离工作副本目录：<metaBase>/<appId>/subagents/<subRunId>/work
     */
    public Path subagentWorkDir(long appId, String subRunId) {
        return metaDir(appId).resolve("subagents").resolve(subRunId).resolve("work");
    }

    /**
     * 子代理独立 transcript 文件：<metaBase>/<appId>/subagents/<subRunId>/transcript.jsonl
     */
    public Path subagentTranscriptFile(long appId, String subRunId) {
        return metaDir(appId).resolve("subagents").resolve(subRunId).resolve("transcript.jsonl");
    }

    /**
     * 把 AI 给出的相对路径解析到项目目录内，任何越界尝试直接拒绝。
     * <p>
     * 拒绝规则：绝对路径、{@code ..} 上跳、解析后不在 {@code projectDir} 子树内。
     *
     * @param projectDir   项目目录（必须已经过正规化）
     * @param relativePath AI 给出的路径
     * @return 项目目录内的绝对路径
     */
    public Path resolveInsideProject(Path projectDir, String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            throw new IllegalArgumentException("路径不能为空");
        }
        Path raw = Paths.get(relativePath.trim());
        if (raw.isAbsolute()) {
            throw new IllegalArgumentException("不允许使用绝对路径: " + relativePath);
        }
        Path root = projectDir.toAbsolutePath().normalize();
        Path resolved = root.resolve(raw).normalize();
        if (!resolved.startsWith(root)) {
            throw new IllegalArgumentException("路径越界，不允许访问项目目录之外: " + relativePath);
        }
        // 子代理 allowedPaths 限制：解析后统一校验并记录越权拒绝
        if (!resolved.equals(root)) {
            SubagentScope.checkPathAccess(root.relativize(resolved).toString());
        }
        return resolved;
    }

    public Path ensureProjectDir(long appId) throws IOException {
        return Files.createDirectories(projectDir(appId));
    }

    public Path ensureMetaDir(long appId) throws IOException {
        return Files.createDirectories(metaDir(appId));
    }

    public Path ensureUserMetaDir(long userId) throws IOException {
        return Files.createDirectories(userMetaDir(userId));
    }
}
