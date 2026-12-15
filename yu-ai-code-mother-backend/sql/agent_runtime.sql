-- Agent 运行时表：B1-b 引入
-- 1. agent_run        一次对话生成 = 一次运行，记录状态机与事件序号水位
-- 2. tool_invocation  每次工具调用一行，记录参数、结果、状态与耗时

create table if not exists agent_run
(
    id           bigint      not null auto_increment comment 'id' primary key,
    runId        varchar(64) not null comment '运行 ID（对客户端暴露）',
    appId        bigint      not null comment '应用 id',
    userId       bigint      not null comment '发起用户 id',
    codeGenType  varchar(32) not null comment '代码生成类型',
    status       varchar(16) not null comment '运行状态 RUNNING/COMPLETED/FAILED/CANCELLED',
    lastSeq      int         not null default 0 comment '已发出的最后一个事件序号',
    errorMessage text        null comment '失败或取消原因',
    startTime    datetime    not null comment '开始时间',
    endTime      datetime    null comment '结束时间',
    createTime   datetime    not null comment '创建时间',
    updateTime   datetime    not null comment '更新时间',
    unique key uk_runId (runId),
    key idx_appId (appId),
    key idx_userId (userId)
) engine = InnoDB default charset = utf8mb4 comment = 'Agent 运行记录';

create table if not exists tool_invocation
(
    id         bigint      not null auto_increment comment 'id' primary key,
    runId      varchar(64) not null comment '所属运行 ID',
    appId      bigint      not null comment '应用 id',
    seq        int         not null comment '本次运行内的第几次工具调用',
    toolCallId varchar(64) null comment '模型给出的工具调用 id',
    toolName   varchar(64) not null comment '工具名',
    arguments  text        null comment '工具入参（截断存储）',
    result     text        null comment '工具结果（截断存储）',
    status     varchar(16) not null comment '执行结果 SUCCESS/FAILED',
    durationMs bigint      not null default 0 comment '耗时（毫秒）',
    startTime  datetime    not null comment '开始时间',
    endTime    datetime    not null comment '结束时间',
    createTime datetime    not null comment '创建时间',
    key idx_runId (runId),
    key idx_appId (appId)
) engine = InnoDB default charset = utf8mb4 comment = '工具调用记录';

-- ============ B2 上下文工程 ============
-- 1. tool_invocation.result 改为 mediumtext：完整保存工具结果，供 result_ref 回查
-- 2. compaction_record：每次自动压缩一行

alter table tool_invocation modify column result mediumtext null comment '工具结果（完整存储，供 result_ref 回查）';

create table if not exists compaction_record
(
    id           bigint      not null auto_increment comment 'id' primary key,
    runId        varchar(64) not null comment '触发压缩的运行 ID',
    appId        bigint      not null comment '应用 id',
    fromSeq      bigint      not null comment '被压缩区间起始 seq',
    toSeq        bigint      not null comment '被压缩区间结束 seq',
    summarySeq   bigint      not null comment '摘要消息的 seq',
    summary      text        not null comment '七段结构化摘要',
    tokensBefore bigint      not null comment '压缩前估算 token',
    tokensAfter  bigint      not null comment '压缩后估算 token',
    triggerRatio double      null comment '触发时的上下文使用率',
    model        varchar(64) null comment '摘要生成方式',
    createTime   datetime    not null comment '创建时间',
    key idx_appId (appId),
    key idx_runId (runId)
) engine = InnoDB default charset = utf8mb4 comment = '上下文压缩记录';
-- ============ B3 提示词版本与工作模式 ============
-- 1. agent_run.mode：本次运行的工作模式 REACT / PLAN
-- 2. agent_run.promptVersion：本次运行实际使用的系统提示词组合 hash

alter table agent_run add column mode varchar(16) null comment '工作模式 REACT/PLAN' after codeGenType;
alter table agent_run add column promptVersion varchar(64) null comment '系统提示词版本（组合 hash）' after mode;
