package com.zmt.codemother.model.vo;

import com.zmt.codemother.core.delivery.DeploymentVersion;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/**
 * 部署版本列表视图（含当前生效版本）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class DeployVersionsVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 当前生效版本号，未部署时为 null
     */
    private String currentVersion;

    /**
     * 历史版本列表（按版本号升序）
     */
    private List<DeploymentVersion> versions;
}
