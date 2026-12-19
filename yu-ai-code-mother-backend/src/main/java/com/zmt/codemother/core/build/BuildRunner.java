package com.zmt.codemother.core.build;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zmt.codemother.exception.BusinessException;
import com.zmt.codemother.exception.ErrorCode;
import com.zmt.codemother.workspace.SourceRevision;
import com.zmt.codemother.workspace.WorkspaceFiles;
import com.zmt.codemother.workspace.WorkspaceRoot;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.Reader;
import java.io.Writer;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * 构建执行器：把源码复制到独立构建目录，启动独立 JVM 工作进程执行 npm 命令，
 * 由工作进程超时强杀自己的子进程树，最后把结果落盘为 record.json。
 * <p>
 * Web 进程只负责编排与读结果，不直接执行 npm。
 */
@Component
@Slf4j
public class BuildRunner {

    private static final DateTimeFormatter BUILD_ID_TIME = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private static final String WORKER_RESULT_FILE = "worker-result.properties";
    private static final String BUILD_SPEC_FILE = "build-spec.properties";
    private static final String RECORD_FILE = "record.json";
    private static final String LAST_BUILD_FILE = "last-build.json";
    private static final String BUILD_ID_PATTERN = "build_[A-Za-z0-9_\\-]+";
    private static final List<String> ENV_WHITELIST = List.of(
            "PATH", "SystemRoot", "SystemDrive", "ComSpec", "PATHEXT", "TEMP", "TMP",
            "USERPROFILE", "APPDATA", "LOCALAPPDATA", "HOMEDRIVE", "HOMEPATH",
            "NUMBER_OF_PROCESSORS", "OS", "PROCESSOR_ARCHITECTURE",
            "ProgramFiles", "ProgramFiles(x86)", "ProgramData", "windir");

    private final WorkspaceRoot workspaceRoot;
    private final BuildProcessLauncher launcher;
    private final int installTimeoutSeconds;
    private final int buildTimeoutSeconds;
    private final int workerHeapMb;
    private final int nodeHeapMb;
    private final int maxConcurrent;
    private final Semaphore concurrency;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public BuildRunner(WorkspaceRoot workspaceRoot,
                       BuildProcessLauncher launcher,
                       @Value("${build.install-timeout-seconds:300}") int installTimeoutSeconds,
                       @Value("${build.build-timeout-seconds:180}") int buildTimeoutSeconds,
                       @Value("${build.worker-heap-mb:512}") int workerHeapMb,
                       @Value("${build.node-heap-mb:1024}") int nodeHeapMb,
                       @Value("${build.max-concurrent:2}") int maxConcurrent) {
        this.workspaceRoot = workspaceRoot;
        this.launcher = launcher;
        this.installTimeoutSeconds = Math.max(1, installTimeoutSeconds);
        this.buildTimeoutSeconds = Math.max(1, buildTimeoutSeconds);
        this.workerHeapMb = Math.max(64, workerHeapMb);
        this.nodeHeapMb = Math.max(128, nodeHeapMb);
        this.maxConcurrent = Math.max(1, maxConcurrent);
        this.concurrency = new Semaphore(this.maxConcurrent);
    }

    public int getBuildTimeoutSeconds() {
        return buildTimeoutSeconds;
    }

    /**
     * 把给定源码目录复制到构建目录并异步隔离地执行构建。
     *
     * @param appId     应用 ID
     * @param sourceDir 应用源码目录（vue_project_<appId>）
     * @return 构建结果（无论成功失败都返回结构化结果，不抛业务异常污染流）
     */
    public BuildResult build(long appId, Path sourceDir) {
        if (sourceDir == null || !Files.isDirectory(sourceDir)) {
            return failed(appId, null, "应用源码目录不存在: " + sourceDir, null, null, null);
        }
        if (!Files.isRegularFile(sourceDir.resolve("package.json"))) {
            return failed(appId, null, "应用缺少 package.json，无法构建", null, null, null);
        }
        if (!concurrency.tryAcquire()) {
            return failed(appId, null, "构建并发数已达上限（" + maxConcurrent + "），请稍后重试", null, null, null);
        }
        String buildId = "build_" + LocalDateTime.now().format(BUILD_ID_TIME) + "_"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        try {
            Path buildDir = workspaceRoot.buildDir(appId, buildId);
            Files.createDirectories(buildDir);
            String revisionHash = SourceRevision.compute(sourceDir);
            Path srcDir = buildDir.resolve("src");
            WorkspaceFiles.copyTree(sourceDir, srcDir, true);
            Path resultFile = buildDir.resolve(WORKER_RESULT_FILE);
            Path specFile = buildDir.resolve(BUILD_SPEC_FILE);
            Path logFile = buildDir.resolve("build.log");
            Map<String, String> env = buildEnv();
            List<BuildCommand> commands = buildCommands();
            writeSpec(specFile, srcDir, resultFile, commands, env);
            Path javaExecutable = javaExecutable();
            List<String> workerCommand = List.of(
                    javaExecutable.toString(),
                    "-Xmx" + workerHeapMb + "m",
                    "-cp", workerClasspath(),
                    BuildWorker.class.getName(),
                    specFile.toAbsolutePath().toString());
            long startedAt = System.currentTimeMillis();
            LaunchedProcess process = launcher.launch(workerCommand, buildDir, env, logFile);
            long maxWaitSeconds = (long) installTimeoutSeconds + buildTimeoutSeconds + 60L;
            boolean finished = process.waitFor(maxWaitSeconds, TimeUnit.SECONDS);
            BuildResult result;
            if (!finished) {
                process.killTree();
                String reason = "构建超时（等待 " + maxWaitSeconds + " 秒未完成），已强制终止进程树";
                result = BuildResult.builder()
                        .buildId(buildId).appId(appId).status(BuildResult.STATUS_FAILED)
                        .reason(reason).workerPid(process.pid()).exitCode(null)
                        .durationMs(System.currentTimeMillis() - startedAt)
                        .revisionHash(revisionHash)
                        .buildDir(buildDir.toString()).logPath(logFile.toString())
                        .builtAt(now()).build();
            } else {
                Properties props = readWorkerResult(resultFile);
                String workerStatus = props == null ? null : props.getProperty("status");
                String reason = props == null
                        ? "构建进程异常结束（退出码 " + process.exitCode() + "）"
                        : props.getProperty("reason", "");
                Integer exitCode = props == null
                        ? safeExitCode(process.exitCode())
                        : parseIntOrNull(props.getProperty("exitCode"));
                Path distDir = srcDir.resolve("dist");
                String status;
                if ("SUCCESS".equals(workerStatus)) {
                    if (Files.isRegularFile(distDir.resolve("index.html"))) {
                        status = BuildResult.STATUS_SUCCESS;
                    } else {
                        status = BuildResult.STATUS_FAILED;
                        reason = "构建命令执行成功但未生成 dist/index.html";
                    }
                } else {
                    status = BuildResult.STATUS_FAILED;
                    if (reason == null || reason.isBlank()) {
                        reason = "构建失败（worker status=" + workerStatus + "）";
                    }
                }
                result = BuildResult.builder()
                        .buildId(buildId).appId(appId).status(status).reason(reason)
                        .workerPid(process.pid()).exitCode(exitCode)
                        .durationMs(System.currentTimeMillis() - startedAt)
                        .revisionHash(revisionHash)
                        .buildDir(buildDir.toString())
                        .distDir(BuildResult.STATUS_SUCCESS.equals(status) ? distDir.toString() : null)
                        .logPath(logFile.toString())
                        .builtAt(now()).build();
            }
            writeBuildRecord(buildDir, result);
            writeLastBuild(appId, result);
            log.info("构建结束 appId={} buildId={} status={} webPid={} workerPid={} durationMs={} revisionHash={} reason={}",
                    appId, buildId, result.getStatus(), ProcessHandle.current().pid(),
                    result.getWorkerPid(), result.getDurationMs(), revisionHash, result.getReason());
            return result;
        } catch (Exception e) {
            log.error("构建执行异常 appId={} buildId={}", appId, buildId, e);
            BuildResult result = failed(appId, buildId, "构建执行异常: " + e.getMessage(), null, null, null);
            try {
                writeBuildRecord(workspaceRoot.buildDir(appId, buildId), result);
                writeLastBuild(appId, result);
            } catch (Exception ignored) {
            }
            return result;
        } finally {
            concurrency.release();
        }
    }

    public BuildResult lastBuild(long appId) {
        Path file = workspaceRoot.buildsAppDir(appId).resolve(LAST_BUILD_FILE);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return objectMapper.readValue(file.toFile(), BuildResult.class);
        } catch (Exception e) {
            log.warn("读取最近构建记录失败 appId={}：{}", appId, e.getMessage());
            return null;
        }
    }

    public BuildResult findBuild(long appId, String buildId) {
        if (buildId == null || !buildId.matches(BUILD_ID_PATTERN)) {
            return null;
        }
        Path file = workspaceRoot.buildDir(appId, buildId).resolve(RECORD_FILE);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return objectMapper.readValue(file.toFile(), BuildResult.class);
        } catch (Exception e) {
            log.warn("读取构建记录失败 appId={} buildId={}：{}", appId, buildId, e.getMessage());
            return null;
        }
    }

    /**
     * 把某次成功构建的 dist 内容复制到目标目录（发布/预览用）。
     */
    public void copyDist(BuildResult build, Path targetDir) {
        if (build == null || !build.success() || build.getDistDir() == null) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "构建不存在或未成功，无法获取产物");
        }
        Path distDir = Paths.get(build.getDistDir());
        if (!Files.isDirectory(distDir)) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "构建产物 dist 不存在: " + distDir);
        }
        if (Files.exists(targetDir)) {
            WorkspaceFiles.deleteTree(targetDir);
        }
        WorkspaceFiles.copyTree(distDir, targetDir, false);
    }

    private BuildResult failed(long appId, String buildId, String reason, Long workerPid,
                               Integer exitCode, String revisionHash) {
        return BuildResult.builder()
                .buildId(buildId).appId(appId).status(BuildResult.STATUS_FAILED)
                .reason(reason).workerPid(workerPid).exitCode(exitCode)
                .revisionHash(revisionHash).builtAt(now()).build();
    }

    private Map<String, String> buildEnv() {
        Map<String, String> env = new LinkedHashMap<>();
        for (String key : ENV_WHITELIST) {
            String value = System.getenv(key);
            if (value != null) {
                env.put(key, value);
            }
        }
        String nodeOptions = System.getenv("NODE_OPTIONS");
        String heapOption = "--max-old-space-size=" + nodeHeapMb;
        env.put("NODE_OPTIONS", nodeOptions == null || nodeOptions.isBlank()
                ? heapOption : nodeOptions + " " + heapOption);
        env.put("CI", "true");
        env.put("NO_COLOR", "1");
        env.put("npm_config_update_notifier", "false");
        env.put("npm_config_fund", "false");
        env.put("npm_config_audit", "false");
        return env;
    }

    private List<BuildCommand> buildCommands() {
        List<BuildCommand> commands = new ArrayList<>();
        if (isWindows()) {
            commands.add(new BuildCommand("npm install",
                    List.of("cmd.exe", "/d", "/s", "/c", "npm install --no-audit --no-fund"),
                    installTimeoutSeconds));
            commands.add(new BuildCommand("npm run build",
                    List.of("cmd.exe", "/d", "/s", "/c", "npm run build"),
                    buildTimeoutSeconds));
        } else {
            commands.add(new BuildCommand("npm install",
                    List.of("/bin/sh", "-c", "npm install --no-audit --no-fund"),
                    installTimeoutSeconds));
            commands.add(new BuildCommand("npm run build",
                    List.of("/bin/sh", "-c", "npm run build"),
                    buildTimeoutSeconds));
        }
        return commands;
    }

    private void writeSpec(Path specFile, Path workingDir, Path resultFile,
                           List<BuildCommand> commands, Map<String, String> env) throws Exception {
        Properties spec = new Properties();
        spec.setProperty("workingDir", workingDir.toAbsolutePath().toString());
        spec.setProperty("resultFile", resultFile.toAbsolutePath().toString());
        spec.setProperty("commands", String.valueOf(commands.size()));
        for (int i = 0; i < commands.size(); i++) {
            BuildCommand command = commands.get(i);
            spec.setProperty("cmd." + i + ".name", command.name());
            spec.setProperty("cmd." + i + ".timeoutSeconds", String.valueOf(command.timeoutSeconds()));
            spec.setProperty("cmd." + i + ".argc", String.valueOf(command.command().size()));
            for (int j = 0; j < command.command().size(); j++) {
                spec.setProperty("cmd." + i + ".arg." + j, command.command().get(j));
            }
        }
        for (Map.Entry<String, String> entry : env.entrySet()) {
            spec.setProperty("env." + entry.getKey(), entry.getValue());
        }
        try (Writer writer = Files.newBufferedWriter(specFile, StandardCharsets.UTF_8)) {
            spec.store(writer, "build spec");
        }
    }

    private Properties readWorkerResult(Path resultFile) {
        if (!Files.isRegularFile(resultFile)) {
            return null;
        }
        try {
            Properties props = new Properties();
            try (Reader reader = Files.newBufferedReader(resultFile, StandardCharsets.UTF_8)) {
                props.load(reader);
            }
            return props;
        } catch (Exception e) {
            log.warn("读取构建结果文件失败 {}：{}", resultFile, e.getMessage());
            return null;
        }
    }

    private void writeBuildRecord(Path buildDir, BuildResult result) throws Exception {
        Files.createDirectories(buildDir);
        writeJsonAtomically(buildDir.resolve(RECORD_FILE), result);
    }

    private void writeLastBuild(long appId, BuildResult result) throws Exception {
        Path dir = workspaceRoot.buildsAppDir(appId);
        Files.createDirectories(dir);
        writeJsonAtomically(dir.resolve(LAST_BUILD_FILE), result);
    }

    private void writeJsonAtomically(Path target, Object value) throws Exception {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        byte[] bytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(value);
        Files.write(tmp, bytes);
        try {
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private Path javaExecutable() {
        String executable = isWindows() ? "java.exe" : "java";
        return Paths.get(System.getProperty("java.home"), "bin", executable);
    }

    /**
     * BuildWorker 只依赖 JDK，因此优先把其所在 classes 目录（或 jar）作为 -cp，
     * 避免把整个应用 classpath 暴露给构建工作进程。
     */
    private String workerClasspath() {
        try {
            URL location = BuildWorker.class.getProtectionDomain().getCodeSource() == null
                    ? null : BuildWorker.class.getProtectionDomain().getCodeSource().getLocation();
            if (location != null && "file".equals(location.getProtocol())) {
                Path path = Paths.get(location.toURI());
                if (Files.isDirectory(path) || path.getFileName().toString().endsWith(".jar")) {
                    return path.toAbsolutePath().toString();
                }
            }
        } catch (Exception e) {
            log.warn("解析 BuildWorker classpath 失败，回退到当前 classpath：{}", e.getMessage());
        }
        return System.getProperty("java.class.path");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static Integer safeExitCode(int code) {
        return code < 0 ? null : code;
    }

    private static Integer parseIntOrNull(String value) {
        try {
            return value == null ? null : Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String now() {
        return LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
    }
}