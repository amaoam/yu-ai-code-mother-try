package com.zmt.codemother.model.dto.memory;

import lombok.Data;

import java.io.Serializable;

/**
 * 更正记忆请求
 */
@Data
public class MemoryUpdateRequest implements Serializable {

    private Long appId;

    private String id;

    private String content;

    private Integer importance;

    private static final long serialVersionUID = 1L;
}
