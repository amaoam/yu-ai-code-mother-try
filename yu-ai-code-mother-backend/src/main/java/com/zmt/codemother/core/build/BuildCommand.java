package com.zmt.codemother.core.build;

import java.util.List;

/**
 * 构建工作进程要执行的一条命令。
 */
public record BuildCommand(String name, List<String> command, int timeoutSeconds) {
}