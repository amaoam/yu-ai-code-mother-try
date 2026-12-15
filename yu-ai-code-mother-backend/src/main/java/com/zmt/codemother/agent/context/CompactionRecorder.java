package com.zmt.codemother.agent.context;

import com.zmt.codemother.mapper.CompactionRecordMapper;
import com.zmt.codemother.model.entity.CompactionRecord;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 压缩记录落库；写库失败不影响主流程。
 */
@Slf4j
@Component
public class CompactionRecorder {

    @Resource
    private CompactionRecordMapper compactionRecordMapper;

    public void record(CompactionRecord record) {
        try {
            compactionRecordMapper.insert(record);
        } catch (Exception e) {
            log.error("写入压缩记录失败, appId={}, runId={}", record.getAppId(), record.getRunId(), e);
        }
    }
}