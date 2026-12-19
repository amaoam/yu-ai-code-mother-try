package com.zmt.codemother.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zmt.codemother.core.build.BuildProcessLauncher;
import com.zmt.codemother.core.build.BuildResult;
import com.zmt.codemother.core.build.BuildRunner;
import com.zmt.codemother.core.build.LaunchedProcess;
import com.zmt.codemother.core.delivery.ArtifactManifest;
import com.zmt.codemother.core.delivery.ArtifactStore;
import com.zmt.codemother.core.delivery.DeploymentService;
import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 静态资源网关单测：版本化线上访问、生成期预览、路径越界与扩展名白名单返回 403。
 */
class StaticResourceControllerTest {

    @TempDir
    Path tempDir;

    private WorkspaceRoot workspaceRoot;
    private ArtifactStore artifactStore;
    private DeploymentService deploymentService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        workspaceRoot = new WorkspaceRoot(tempDir.resolve("projects"), tempDir.resolve("internal"));
        artifactStore = new ArtifactStore(workspaceRoot);
        deploymentService = new DeploymentService(workspaceRoot, artifactStore);
        BuildProcessLauncher neverCalled = new BuildProcessLauncher() {
            @Override
            public LaunchedProcess launch(List<String> command, Path workDir, Map<String, String> env, Path logFile) {
                throw new UnsupportedOperationException("本测试不启动构建");
            }
        };
        BuildRunner buildRunner = new BuildRunner(workspaceRoot, neverCalled, 300, 180, 512, 1024, 2);
        StaticResourceController controller = new StaticResourceController(deploymentService, workspaceRoot, buildRunner);
        mockMvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    private void deploySample(long appId, String deployKey) throws IOException {
        Path src = tempDir.resolve("deploy-src-" + appId);
        Files.createDirectories(src.resolve("assets"));
        Files.writeString(src.resolve("index.html"), "<h1>deployed</h1>", StandardCharsets.UTF_8);
        Files.writeString(src.resolve("assets/app.js"), "console.log(1)", StandardCharsets.UTF_8);
        Files.writeString(src.resolve("secret.env"), "TOKEN=1", StandardCharsets.UTF_8);
        ArtifactManifest manifest = artifactStore.storeDirectory(appId, src, null);
        deploymentService.deploy(appId, manifest.getArtifactId(), deployKey);
    }

    @Test
    void servesDeployedFilesByDeployKey() throws Exception {
        deploySample(21L, "abc123");
        mockMvc.perform(get("/static/abc123/"))
                .andExpect(status().isOk())
                .andExpect(content().string("<h1>deployed</h1>"));
        mockMvc.perform(get("/static/abc123/assets/app.js"))
                .andExpect(status().isOk())
                .andExpect(content().string("console.log(1)"));
    }

    @Test
    void rejectsTraversalAndNonWhitelistedExtensionsWith403() throws Exception {
        deploySample(22L, "sec123");
        // .. 路径段（解码后）
        mockMvc.perform(get(URI.create("/static/sec123/%2e%2e/%2e%2e/secret.txt")))
                .andExpect(status().isForbidden());
        // 编码斜杠 + ..
        mockMvc.perform(get(URI.create("/static/sec123/%2e%2e%2fsecret.txt")))
                .andExpect(status().isForbidden());
        // 反斜杠
        mockMvc.perform(get(URI.create("/static/sec123/%2e%2e%5csecret.txt")))
                .andExpect(status().isForbidden());
        // 扩展名不在白名单（部署目录里真实存在 secret.env）
        mockMvc.perform(get("/static/sec123/secret.env"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/static/sec123/payload.exe"))
                .andExpect(status().isForbidden());
    }

    @Test
    void unknownDeployKeyReturns404() throws Exception {
        mockMvc.perform(get("/static/nokey1/index.html"))
                .andExpect(status().isNotFound());
    }

    @Test
    void previewHtmlAndVueBuildDist() throws Exception {
        // HTML 预览直接读源码目录
        Path htmlDir = workspaceRoot.appProjectDir(31L, "html");
        Files.createDirectories(htmlDir);
        Files.writeString(htmlDir.resolve("index.html"), "<h1>html preview</h1>", StandardCharsets.UTF_8);
        Files.writeString(htmlDir.resolve("run.exe"), "binary", StandardCharsets.UTF_8);
        // 让 html_31 也能命中 preview 正则（CodeGenTypeEnum 校验通过）
        mockMvc.perform(get("/static/preview/html_31/"))
                .andExpect(status().isOk())
                .andExpect(content().string("<h1>html preview</h1>"));
        mockMvc.perform(get("/static/preview/html_31/run.exe"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(URI.create("/static/preview/html_31/%2e%2e/%2e%2e/secret.txt")))
                .andExpect(status().isForbidden());
        // Vue 预览读取最近一次成功构建的 dist/index.html
        Path dist = tempDir.resolve("vue-dist");
        Files.createDirectories(dist.resolve("assets"));
        Files.writeString(dist.resolve("index.html"), "<h1>vue dist</h1>", StandardCharsets.UTF_8);
        Files.writeString(dist.resolve("assets/index.js"), "export const a=1", StandardCharsets.UTF_8);
        Path buildsDir = workspaceRoot.buildsAppDir(32L);
        Files.createDirectories(buildsDir);
        BuildResult last = BuildResult.builder().appId(32L).buildId("build_20260101_000000_test")
                .status(BuildResult.STATUS_SUCCESS).distDir(dist.toString()).build();
        new ObjectMapper().writeValue(buildsDir.resolve("last-build.json").toFile(), last);
        mockMvc.perform(get("/static/preview/vue_project_32/"))
                .andExpect(status().isOk())
                .andExpect(content().string("<h1>vue dist</h1>"));
        mockMvc.perform(get("/static/preview/vue_project_32/assets/index.js"))
                .andExpect(status().isOk());
    }
}
