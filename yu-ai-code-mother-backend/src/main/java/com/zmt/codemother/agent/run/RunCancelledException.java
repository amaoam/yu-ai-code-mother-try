package com.zmt.codemother.agent.run;

/**
 * 运行被取消（用户主动取消或客户端断开连接）。
 */
public class RunCancelledException extends RuntimeException {

    public RunCancelledException(String message) {
        super(message);
    }
}
