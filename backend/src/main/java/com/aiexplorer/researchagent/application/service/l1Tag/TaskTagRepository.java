package com.aiexplorer.researchagent.application.service.l1Tag;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TaskBriefEntity;

/**
 * 任务-标签关联仓储接口（L3：依赖倒置同样适用）。
 *
 * <p><b>语义</b>：</p>
 * <ul>
 *   <li>{@code add/remove}：维护"打标签/取消"；</li>
 *   <li>{@code exists}：先查后插（L4 会用复合主键冲突兜底）；</li>
 *   <li>{@code findTagsByTaskId}：JOIN 查任务的标签；</li>
 *   <li>{@code findTasksByTagId}：JOIN 查标签下的任务（分页）。</li>
 * </ul>
 */
public interface TaskTagRepository {

    /** 打标签（复合主键冲突由数据库兜底）。 */
    void add(UUID taskId, UUID tagId, OffsetDateTime createTime);

    /** 取消标签（不存在也算成功——幂等）。 */
    void remove(UUID taskId, UUID tagId);

    /** 关系是否存在。 */
    boolean exists(UUID taskId, UUID tagId);

    /** 查任务的标签（JOIN l1_tag）。 */
    List<TagEntity> findTagsByTaskId(UUID taskId);

    /** 查标签下的任务（JOIN research_task，分页）。 */
    List<TaskBriefEntity> findTasksByTagId(UUID tagId, int offset, int size);

    /** 统计标签下的任务数。 */
    long countTasksByTagId(UUID tagId);
}
