package com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag;

import java.time.OffsetDateTime;
import java.util.UUID;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * "标签下的任务"JOIN 结果的精简视图（L3）。
 *
 * <p>为什么不用完整 {@code ResearchTaskEntity}：JOIN 只需要列表展示的几个字段，
 * 用精简对象避免把整行实体（含大字段 goal/errorMessage）查出来。</p>
 */
@Getter
@Setter
@NoArgsConstructor
public class TaskBriefEntity {

    /** 任务 id。 */
    private UUID id;

    /** 任务编号（业务编号）。 */
    private String taskNo;

    /** 任务标题。 */
    private String title;

    /** 任务状态（research_task.status 的字符串值）。 */
    private String status;

    /** 创建时间。 */
    private OffsetDateTime createdAt;
}
