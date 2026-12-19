package com.zmt.codemother.core.build;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * 强杀进程及其全部子孙进程。Windows 额外调用 taskkill /T /F，避免 cmd/npm/node 孤儿进程残留。
 */
public final class ProcessTreeKiller {

    private ProcessTreeKiller() {
    }

    public static void kill(Process process) {
        if (process == null) {
            return;
        }
        try {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
        } catch (Exception ignored) {
        }
        if (isWindows()) {
            try {
                Process taskkill = new ProcessBuilder("taskkill", "/PID", String.valueOf(process.pid()), "/T", "/F")
                        .redirectErrorStream(true)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .start();
                taskkill.waitFor(5, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
        }
        process.destroyForcibly();
        try {
            process.waitFor(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        try {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
        } catch (Exception ignored) {
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}