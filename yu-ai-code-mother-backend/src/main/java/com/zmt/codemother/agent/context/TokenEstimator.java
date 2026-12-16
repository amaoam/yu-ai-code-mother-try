package com.zmt.codemother.agent.context;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 启发式 Token 估算器：中文按 0.65/字、其余按 0.28/字符、每条消息 4 token 开销，
 * 并用真实 tokenUsage 校准系数（误差目标 ≤10%）。
 */
@Component
public class TokenEstimator {

    private static final double CJK_COST = 0.65;
    private static final double OTHER_COST = 0.28;
    private static final int MESSAGE_OVERHEAD = 4;
    private static final double MIN_FACTOR = 0.5;
    private static final double MAX_FACTOR = 2.0;
    private static final double SMOOTHING = 0.7;

    private final AtomicReference<Double> factor = new AtomicReference<>(1.0);

    public long estimate(String text) {
        return Math.round(rawEstimate(text) * factor.get());
    }

    /**
     * 不受校准系数影响的确定性估算：用于必须保持稳定（如提示词目录预算）的场景
     */
    public long estimateBaseline(String text) {
        return Math.round(rawEstimate(text));
    }

    private static double rawEstimate(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        long cjk = 0;
        long other = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isCjk(c)) {
                cjk++;
            } else {
                other++;
            }
        }
        return cjk * CJK_COST + other * OTHER_COST;
    }

    public long estimateMessages(List<AgentMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return 0;
        }
        long total = 0;
        for (AgentMessage message : messages) {
            total += MESSAGE_OVERHEAD;
            for (ContentBlock block : message.blocks()) {
                total += estimateBlock(block);
            }
        }
        return total;
    }

    private long estimateBlock(ContentBlock block) {
        if (block instanceof TextBlock t) {
            return estimate(t.text());
        }
        if (block instanceof ToolUseBlock u) {
            return estimate(u.name()) + estimate(u.arguments()) + 4;
        }
        if (block instanceof ToolResultBlock r) {
            if (r.folded()) {
                return estimate(r.digest()) + 8;
            }
            return estimate(r.content()) + 4;
        }
        if (block instanceof SummaryBlock s) {
            return estimate(s.summary());
        }
        if (block instanceof ImageBlock) {
            return 1000;
        }
        return 0;
    }

    public double factor() {
        return factor.get();
    }

    /**
     * 用真实 tokenUsage 校准估算系数：factor = 实测 / 估算，裁剪到 0.5~2.0 并做平滑。
     */
    public void observe(long estimated, long actual) {
        if (estimated <= 0 || actual <= 0) {
            return;
        }
        double sample = Math.min(MAX_FACTOR, Math.max(MIN_FACTOR, (double) actual / estimated));
        factor.updateAndGet(old -> {
            double next = old * SMOOTHING + sample * (1 - SMOOTHING);
            return Math.min(MAX_FACTOR, Math.max(MIN_FACTOR, next));
        });
    }

    private static boolean isCjk(char c) {
        return (c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3000 && c <= 0x303F) || (c >= 0xFF00 && c <= 0xFFEF);
    }
}