package com.zmt.codemother.core.build;

import java.util.concurrent.TimeUnit;

/**
 * 已启动的构建工作进程句柄。
 */
public interface LaunchedProcess {

    long pid();

    boolean waitFor(long timeout, TimeUnit unit);

    void killTree();

    int exitCode();
}