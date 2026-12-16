package com.zmt.codemother.agent.memory;

import cn.hutool.core.util.StrUtil;
import com.zmt.codemother.agent.context.TokenEstimator;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 记忆渲染：
 * <ul>
 *   <li>renderForPrompt：只渲染 ACTIVE 条目，按重要度优先裁剪到 token 上限，输出只含分类标题与「主题：内容」，
 *       不含时间戳 / 条目 ID，保证同一批条目在任何运行中渲染结果逐字节一致（稳定区可缓存）；</li>
 *   <li>renderMarkdown：写人读的 MEMORY.md，含 ACTIVE 条目与待确认候选清单。</li>
 * </ul>
 */
@Component
public class MemoryRenderer {

    public static final String EMPTY = "（暂无）";

    private static final String PENDING_EMPTY = "（无）";

    private final TokenEstimator tokenEstimator;

    public MemoryRenderer(TokenEstimator tokenEstimator) {
        this.tokenEstimator = tokenEstimator;
    }

    public String renderForPrompt(List<MemoryEntry> entries, long maxTokens) {
        if (entries == null || entries.isEmpty() || maxTokens <= 0) {
            return EMPTY;
        }
        List<MemoryEntry> active = entries.stream()
                .filter(e -> e.getStatus() == MemoryStatus.ACTIVE && StrUtil.isNotBlank(e.getContent()))
                .sorted(selectionOrder())
                .collect(Collectors.toList());
        List<MemoryEntry> selected = new ArrayList<>();
        for (MemoryEntry entry : active) {
            selected.add(entry);
            if (tokenEstimator.estimateBaseline(renderActive(selected)) > maxTokens) {
                selected.remove(selected.size() - 1);
            }
        }
        if (selected.isEmpty()) {
            return EMPTY;
        }
        return renderActive(selected);
    }

    /**
     * 覆盖选择顺序：重要度高的先纳入预算；同重要度按分类固定顺序、主题、内容，保证结果确定。
     */
    private static Comparator<MemoryEntry> selectionOrder() {
        return Comparator.comparingInt(MemoryEntry::getImportance).reversed()
                .thenComparingInt(e -> e.getSection() == null ? Integer.MAX_VALUE : e.getSection().ordinal())
                .thenComparing(e -> StrUtil.nullToEmpty(e.getTopic()))
                .thenComparing(e -> StrUtil.nullToEmpty(e.getContent()));
    }

    private static String renderActive(List<MemoryEntry> active) {
        return groupBySection(active).stream()
                .map(group -> {
                    StringBuilder sb = new StringBuilder();
                    sb.append("### ").append(group.section().getLabel()).append("\n");
                    for (MemoryEntry entry : group.entries()) {
                        sb.append(formatLine(entry)).append("\n");
                    }
                    return sb.toString();
                })
                .collect(Collectors.joining())
                .trim();
    }

    private record SectionGroup(MemorySection section, List<MemoryEntry> entries) {
    }

    private static List<SectionGroup> groupBySection(List<MemoryEntry> entries) {
        List<SectionGroup> groups = new ArrayList<>();
        List<MemorySection> sections = entries.stream()
                .map(MemoryEntry::getSection)
                .distinct()
                .sorted(Comparator.comparingInt(Enum::ordinal))
                .toList();
        for (MemorySection section : sections) {
            List<MemoryEntry> inSection = entries.stream()
                    .filter(e -> e.getSection() == section)
                    .sorted(Comparator.comparingInt(MemoryEntry::getImportance).reversed()
                            .thenComparing(e -> StrUtil.nullToEmpty(e.getTopic()))
                            .thenComparing(e -> StrUtil.nullToEmpty(e.getContent())))
                    .toList();
            groups.add(new SectionGroup(section, inSection));
        }
        return groups;
    }

    private static String formatLine(MemoryEntry entry) {
        String topic = StrUtil.trimToEmpty(entry.getTopic());
        String content = StrUtil.trimToEmpty(entry.getContent());
        if (topic.isEmpty() || content.startsWith(topic)) {
            return "- " + content;
        }
        return "- " + topic + "：" + content;
    }

    /**
     * 人读快照：ACTIVE 条目（含重要度与来源）+ 待确认候选（含条目 id，便于 REST 确认/拒绝）
     */
    public String renderMarkdown(MemoryScope scope, long ownerId, List<MemoryEntry> entries) {
        String title = scope == MemoryScope.PROJECT ? "项目记忆" : "用户偏好";
        StringBuilder sb = new StringBuilder();
        sb.append("# ").append(title).append("（").append(ownerId).append("）\n\n");
        sb.append("> 由系统维护，是后续运行注入 system prompt 的快照来源；同一主题的新结论会覆盖旧结论，旧结论保留在 memory.history.jsonl。\n\n");
        List<MemoryEntry> active = entries.stream()
                .filter(e -> e.getStatus() == MemoryStatus.ACTIVE)
                .sorted(selectionOrder().reversed())
                .toList();
        if (active.isEmpty()) {
            sb.append("（暂无生效记忆）\n");
        } else {
            for (SectionGroup group : groupBySection(active)) {
                sb.append("## ").append(group.section().getLabel()).append("\n");
                for (MemoryEntry entry : group.entries()) {
                    sb.append(formatLine(entry))
                            .append("（重要度 ").append(entry.getImportance())
                            .append("，来源 ").append(entry.getSource())
                            .append("，更新于 ").append(entry.getUpdatedAt()).append("）\n");
                }
                sb.append("\n");
            }
        }
        List<MemoryEntry> pending = entries.stream()
                .filter(e -> e.getStatus() == MemoryStatus.PENDING)
                .toList();
        if (!pending.isEmpty()) {
            sb.append("## 待确认候选（来自压缩摘要，确认后才会生效）\n");
            for (MemoryEntry entry : pending) {
                sb.append("- [").append(entry.getId()).append("] [").append(entry.getSection().getLabel())
                        .append("] ").append(formatLine(entry).substring(2)).append("（来源 ").append(entry.getSourceRef()).append("）\n");
            }
        }
        return sb.toString().trim() + "\n";
    }
}
