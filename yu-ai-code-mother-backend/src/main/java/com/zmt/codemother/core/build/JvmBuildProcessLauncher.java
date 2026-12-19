package com.zmt.codemother.core.build;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 用独立 JVM 进程运行 BuildWorker；stdout/stderr 重定向到构建日志文件。
 */
@Component
public class JvmBuildProcessLauncher implements BuildProcessLauncher {

    @Override
    public LaunchedProcess launch(List<String> command, Path workDir, Map<String, String> env, Path logFile) throws IOException {
        Files.createDirectories(workDir);
        if (logFile.getParent() != null) {
            Files.createDirectories(logFile.getParent());
        }
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(workDir.toFile());
        builder.environment().clear();
        builder.environment().putAll(env);
        builder.redirectErrorStream(true);
        builder.redirectOutput(ProcessBuilder.Redirect.to(logFile.toFile()));
        Process process = builder.start();
        return new LaunchedProcess() {
            @Override
            public long pid() {
                return process.pid();
            }

            @Override
            public boolean waitFor(long timeout, TimeUnit unit) {
                try {
                    return process.waitFor(timeout, unit);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }

            @Override
            public void killTree() {
                ProcessTreeKiller.kill(process);
            }

            @Override
            public int exitCode() {
                try {
                    return process.exitValue();
                } catch (IllegalThreadStateException e) {
                    return -1;
                }
            }
        };
    }
}