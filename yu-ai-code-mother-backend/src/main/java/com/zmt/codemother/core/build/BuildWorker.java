package com.zmt.codemother.core.build;

import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/**
 * 独立构建工作进程入口（无 Spring、无第三方依赖）。
 * <p>
 * 由 {@link BuildRunner} 用独立 JVM 启动，只读取规格文件中的工作目录/环境变量/命令列表，
 * 逐条执行并在超时后强杀进程树，最后原子写出结果文件。
 */
public final class BuildWorker {

    private BuildWorker() {
    }

    public static void main(String[] args) {
        long started = System.currentTimeMillis();
        Path resultFile = null;
        String status = "FAILED";
        String reason = "";
        int exitCode = -1;
        try {
            System.out.println("BuildWorker pid=" + ProcessHandle.current().pid()
                    + " parentPid=" + ProcessHandle.current().parent().map(ProcessHandle::pid).orElse(-1L));
            System.out.flush();
            if (args.length < 1) {
                throw new IllegalArgumentException("缺少构建规格文件参数");
            }
            Properties spec = new Properties();
            try (Reader reader = Files.newBufferedReader(Paths.get(args[0]), StandardCharsets.UTF_8)) {
                spec.load(reader);
            }
            Path workingDir = Paths.get(spec.getProperty("workingDir"));
            resultFile = Paths.get(spec.getProperty("resultFile"));
            int commandCount = Integer.parseInt(spec.getProperty("commands", "0"));
            Map<String, String> env = new HashMap<>();
            for (String key : spec.stringPropertyNames()) {
                if (key.startsWith("env.")) {
                    env.put(key.substring(4), spec.getProperty(key));
                }
            }
            if (commandCount <= 0) {
                throw new IllegalArgumentException("构建规格没有可执行命令");
            }
            status = "SUCCESS";
            for (int i = 0; i < commandCount; i++) {
                String name = spec.getProperty("cmd." + i + ".name", "command-" + i);
                int timeoutSeconds = Integer.parseInt(spec.getProperty("cmd." + i + ".timeoutSeconds", "0"));
                int argc = Integer.parseInt(spec.getProperty("cmd." + i + ".argc", "0"));
                List<String> command = new ArrayList<>();
                for (int j = 0; j < argc; j++) {
                    command.add(spec.getProperty("cmd." + i + ".arg." + j));
                }
                System.out.println("[BuildWorker] 执行命令 " + name + ": " + String.join(" ", command));
                System.out.flush();
                ProcessBuilder builder = new ProcessBuilder(command);
                builder.directory(workingDir.toFile());
                builder.environment().clear();
                builder.environment().putAll(env);
                builder.inheritIO();
                Process process = builder.start();
                System.out.println("[BuildWorker] 子进程已启动 " + name + " childPid=" + process.pid()
                        + " parentPid=" + ProcessHandle.current().pid());
                System.out.flush();
                boolean finished;
                if (timeoutSeconds > 0) {
                    finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
                } else {
                    process.waitFor();
                    finished = true;
                }
                if (!finished) {
                    ProcessTreeKiller.kill(process);
                    status = "TIMEOUT";
                    reason = "命令 " + name + " 超时（" + timeoutSeconds + " 秒），已强制终止进程树";
                    exitCode = -1;
                    break;
                }
                exitCode = process.exitValue();
                if (exitCode != 0) {
                    status = "FAILED";
                    reason = "命令 " + name + " 退出码 " + exitCode;
                    break;
                }
            }
        } catch (Throwable e) {
            status = "FAILED";
            reason = "构建工作进程异常: " + e.getMessage();
            exitCode = -1;
            e.printStackTrace(System.out);
        }
        long durationMs = System.currentTimeMillis() - started;
        if (resultFile != null) {
            writeResult(resultFile, status, reason, exitCode, durationMs);
        } else {
            System.out.println("[BuildWorker] 无法确定结果文件，status=" + status + ", reason=" + reason);
        }
        System.exit("SUCCESS".equals(status) ? 0 : 1);
    }

    private static void writeResult(Path resultFile, String status, String reason, int exitCode, long durationMs) {
        try {
            Properties out = new Properties();
            out.setProperty("status", status);
            out.setProperty("reason", reason == null ? "" : reason);
            out.setProperty("exitCode", String.valueOf(exitCode));
            out.setProperty("durationMs", String.valueOf(durationMs));
            if (resultFile.getParent() != null) {
                Files.createDirectories(resultFile.getParent());
            }
            Path tmp = resultFile.resolveSibling(resultFile.getFileName() + ".tmp");
            try (Writer writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                out.store(writer, "build worker result");
            }
            try {
                Files.move(tmp, resultFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, resultFile, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            System.out.println("[BuildWorker] 写出结果文件失败: " + e.getMessage());
        }
    }
}