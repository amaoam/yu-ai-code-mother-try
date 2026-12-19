package com.zmt.codemother.core.build;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 启动独立构建工作进程的抽象（单测可替换为假实现）。
 */
public interface BuildProcessLauncher {

    LaunchedProcess launch(List<String> command, Path workDir, Map<String, String> env, Path logFile) throws IOException;
}