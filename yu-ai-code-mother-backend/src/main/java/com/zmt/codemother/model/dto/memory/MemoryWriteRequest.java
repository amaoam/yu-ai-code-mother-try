package com.zmt.codemother.model.dto.memory;

import lombok.Data;

import java.io.Serializable;

/**
 * 写入记忆请求（项目记忆需 appId；用户偏好忽略 appId）
 */
@Data
public class MemoryWriteRequest implements Serializable {

    private Long appId;

    private String section;

    private String topic;

    private String content;

    private Integer importance;

    private static final long serialVersionUID = 1L;
}
