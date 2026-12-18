package com.zmt.codemother.agent;

/**
 * 当前 Agent 循环线程的 emitter 持有者（InheritableThreadLocal），
 * 供 task 工具等在当前循环内部取到父 emitter 以推送子代理事件。
 */
public final class AgentLoopContext {

    private static final InheritableThreadLocal<AgentEmitter> EMITTER = new InheritableThreadLocal<>();

    private AgentLoopContext() {
    }

    public static void set(AgentEmitter emitter) {
        EMITTER.set(emitter);
    }

    public static AgentEmitter get() {
        return EMITTER.get();
    }

    public static void clear() {
        EMITTER.remove();
    }
}
