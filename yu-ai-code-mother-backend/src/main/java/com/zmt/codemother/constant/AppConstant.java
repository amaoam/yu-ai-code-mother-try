package com.zmt.codemother.constant;

/**
 * 应用常量
 */
public interface AppConstant {

    /**
     * 精选应用的优先级
     */
    Integer GOOD_APP_PRIORITY = 99;

    /**
     * 默认应用优先级
     */
    Integer DEFAULT_APP_PRIORITY = 0;

    /**
     * 运行时数据根目录（项目源码、内部记录、构建/产物/发布均位于其下，由 WorkspaceRoot 统一管理）
     */
    String CODE_DATA_ROOT_DIR = System.getProperty("user.dir") + "/tmp";

    /**
     * 应用源码输出目录：<CODE_DATA_ROOT_DIR>/code_output
     */
    String CODE_OUTPUT_ROOT_DIR = CODE_DATA_ROOT_DIR + "/code_output";
}
