package com.zmt.codemother.agent.prompt;

import com.zmt.codemother.agent.RunMode;
import com.zmt.codemother.model.enums.CodeGenTypeEnum;

import java.util.List;

/**
 * 一次装配结果。
 * <ul>
 *   <li>stablePromptHash：系统提示词（稳定区）的 sha256，同一运行内每轮必须一致；</li>
 *   <li>versionHash：全部段 id/版本/内容 hash 的组合版本，写入运行记录；</li>
 *   <li>易变区即对话消息本身，由 ContextBuilder 每轮单独装配，不进入本 hash。</li>
 * </ul>
 */
public record PromptAssembly(String systemPrompt, String stablePromptHash, String versionHash,
                             RunMode mode, CodeGenTypeEnum codeGenType, List<String> segmentRefs) {
}
