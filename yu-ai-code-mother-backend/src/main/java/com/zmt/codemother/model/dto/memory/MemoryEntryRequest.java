package com.zmt.codemother.model.dto.memory;

import lombok.Data;

import java.io.Serializable;

/**
 * 针对单条记忆的操作请求（删除 / 确认 / 拒绝）
 */
@Data
public class MemoryEntryRequest implements Serializable {

    private Long appId;

    private String id;

    private static final long serialVersionUID = 1L;
}
