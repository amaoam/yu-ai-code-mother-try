package com.zmt.codemother.agent.subagent;

/**
 * 子代理越权/拒绝调用记录，随结果回传给主 Agent。
 *
 * @param tool   被拒绝的工具名
 * @param path   涉及的路径（工具级拒绝时为 null）
 * @param reason 给模型看的拒绝原因
 * @param kind   拒绝类型：TOOL（工具不在白名单）/ PATH（路径越界）/ MODE（模式不允许）
 */
public record SubagentDenial(String tool, String path, String reason, String kind) {
}
