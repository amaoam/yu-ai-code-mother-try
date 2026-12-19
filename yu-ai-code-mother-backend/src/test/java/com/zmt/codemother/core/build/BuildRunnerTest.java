package com.zmt.codemother.core.build;

import com.zmt.codemother.workspace.SourceRevision;
import com.zmt.codemother.workspace.WorkspaceRoot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 构建隔离单测：独立工作进程、源码副本、revision 绑定、超时强杀与失败结果落盘。
 */
class BuildRunnerTest {

    @TempDir
    Path tempDir;

    private WorkspaceRoot workspaceRoot() {
        return new WorkspaceRoot(tempDir.resolve("projects"), tempDir.resolve("internal"));
    }

    private Path createProject(WorkspaceRoot root, long appId) throws IOException {
        Path source = root.vueProjectDir(appId);
        Files.createDirectories(source.resolve("src"));
        Files.createDirectories(source.resolve("node_modules/pkg"));
        Files.writeString(source.resolve("package.json"), "{\"name\":\"demo\",\"scripts\":{\"build\":\"vite build\"}}");
        Files.writeString(source.resolve("index.html"), "<div id=\"app\"></div>");
        Files.writeString(source.resolve("src/main.js"), "console.log(1)");
        Files.writeString(source.resolve("node_modules/pkg/index.js"), "ignored");
        return source;
    }

    @Test
    void buildRunsInWorkerProcessAndRecordsRevision() throws Exception {
        WorkspaceRoot root = workspaceRoot();
        Path source = createProject(root, 7L);
        FakeLauncher launcher = new FakeLauncher();
        BuildRunner runner = new BuildRunner(root, launcher, 300, 180, 512, 1024, 2);
        BuildResult result = runner.build(7L, source);
        assertTrue(result.success(), "构建应成功: " + result.getReason());
        assertTrue(result.getBuildId().startsWith("build_"));
        assertEquals(4321L, result.getWorkerPid());
        assertEquals(SourceRevision.compute(source), result.getRevisionHash());
        assertNotNull(result.getDistDir());
        assertTrue(Files.isRegularFile(Paths.get(result.getDistDir()).resolve("index.html")));
        // 源码复制到独立构建目录，忽略 node_modules
        Path buildDir = Paths.get(result.getBuildDir());
        assertFalse(Files.exists(buildDir.resolve("src/node_modules")));
        assertTrue(Files.isRegularFile(buildDir.resolve("record.json")));
        // 启动的是独立 JVM 工作进程而不是在 Web 进程内跑 npm
        assertTrue(launcher.launchedCommand.get(0).toLowerCase().contains("java"));
        assertTrue(launcher.launchedCommand.contains("-Xmx512m"));
        assertTrue(launcher.launchedCommand.contains(BuildWorker.class.getName()));
        assertTrue(launcher.env.get("NODE_OPTIONS").contains("--max-old-space-size=1024"));
        assertEquals("true", launcher.env.get("CI"));
        // 最近一次构建记录可读
        BuildResult last = runner.lastBuild(7L);
        assertNotNull(last);
        assertEquals(result.getBuildId(), last.getBuildId());
        assertEquals(result.getBuildId(), runner.findBuild(7L, result.getBuildId()).getBuildId());
    }

    @Test
    void timeoutKillsProcessTreeAndReturnsFailed() throws Exception {
        WorkspaceRoot root = workspaceRoot();
        Path source = createProject(root, 8L);
        FakeLauncher launcher = new FakeLauncher();
        launcher.timeout = true;
        BuildRunner runner = new BuildRunner(root, launcher, 300, 180, 512, 1024, 2);
        BuildResult result = runner.build(8L, source);
        assertEquals(BuildResult.STATUS_FAILED, result.getStatus());
        assertTrue(result.getReason().contains("已强制终止进程树"), result.getReason());
        assertTrue(launcher.killed, "超时必须调用 killTree 强杀进程树");
        assertNull(result.getDistDir());
        BuildResult last = runner.lastBuild(8L);
        assertNotNull(last);
        assertEquals(BuildResult.STATUS_FAILED, last.getStatus());
    }

    @Test
    void workerFailureKeepsReasonAndDoesNotProduceDist() throws Exception {
        WorkspaceRoot root = workspaceRoot();
        Path source = createProject(root, 9L);
        FakeLauncher launcher = new FakeLauncher();
        launcher.success = false;
        BuildRunner runner = new BuildRunner(root, launcher, 300, 180, 512, 1024, 2);
        BuildResult result = runner.build(9L, source);
        assertEquals(BuildResult.STATUS_FAILED, result.getStatus());
        assertTrue(result.getReason().contains("npm run build 退出码 1"), result.getReason());
        assertNull(result.getDistDir());
    }

    /** 假启动器：不真正起 JVM，直接按测试开关模拟成功/失败/超时，并校验启动参数。 */
    private static class FakeLauncher implements BuildProcessLauncher {
        List<String> launchedCommand;
        Map<String, String> env = new LinkedHashMap<>();
        boolean timeout;
        boolean success = true;
        volatile boolean killed;

        @Override
        public LaunchedProcess launch(List<String> command, Path workDir, Map<String, String> env, Path logFile) throws IOException {
            this.launchedCommand = command;
            this.env = new LinkedHashMap<>(env);
            if (!timeout) {
                Path specFile = Paths.get(command.get(command.size() - 1));
                Properties spec = new Properties();
                try (Reader reader = Files.newBufferedReader(specFile, StandardCharsets.UTF_8)) {
                    spec.load(reader);
                }
                Path workingDir = Paths.get(spec.getProperty("workingDir"));
                Path resultFile = Paths.get(spec.getProperty("resultFile"));
                if (success) {
                    Files.createDirectories(workingDir.resolve("dist"));
                    Files.writeString(workingDir.resolve("dist/index.html"), "<html>built</html>");
                    Files.writeString(resultFile, "status=SUCCESS\nexitCode=0\nreason=\n", StandardCharsets.UTF_8);
                } else {
                    Files.writeString(resultFile, "status=FAILED\nexitCode=1\nreason=命令 npm run build 退出码 1\n", StandardCharsets.UTF_8);
                }
            }
            return new LaunchedProcess() {
                @Override
                public long pid() {
                    return 4321L;
                }

                @Override
                public boolean waitFor(long timeout, TimeUnit unit) {
                    return !FakeLauncher.this.timeout;
                }

                @Override
                public void killTree() {
                    killed = true;
                }

                @Override
                public int exitCode() {
                    return 0;
                }
            };
        }
    }
}
