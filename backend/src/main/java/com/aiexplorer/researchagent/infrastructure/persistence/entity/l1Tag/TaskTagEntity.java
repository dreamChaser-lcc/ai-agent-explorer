package com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag;

import java.time.OffsetDateTime;
import java.util.UUID;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 任务-标签关联实体（PO，对应表 {@code task_tag}）。
 *
 * <p><b>说明</b>：多对多的"中间表"——一条记录 = 一个任务挂了一个标签。</p>
 * <ul>
 *   <li>主键是复合主键 (task_id, tag_id)：复合主键本身就是唯一约束
 *       → 同一任务同一标签只能存在一条（L4 幂等会用到）；</li>
 *   <li>create_time 由 Service 生成（打标签的时间，用于"标签下任务"的排序）。</li>
 * </ul>
 */
@Getter
@Setter
@NoArgsConstructor
public class TaskTagEntity {

    /** 任务 id（关联 research_task.id）。 */
    private UUID taskId;

    /** 标签 id（关联 l1_tag.id）。 */
    private UUID tagId;

    /** 打标签时间。 */
    private OffsetDateTime createTime;
}
