package com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.l1Tag;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagSummaryPo;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TaskBriefEntity;

/**
 * 任务-标签关联表（{@code task_tag}）的 MyBatis Mapper（L3）。
 *
 * <p><b>约定</b>：与 {@code resources/mapper/l1Tag/TaskTagMapper.xml} 一一对应；
 * 多参数用 {@link Param} 起名。</p>
 *
 * <p><b>JOIN 查询</b>：</p>
 * <ul>
 *   <li>{@code selectTagsByTaskId}：task_tag JOIN l1_tag → 任务的标签列表；</li>
 *   <li>{@code selectTasksByTagId}：task_tag JOIN research_task → 标签下的任务（分页）。</li>
 * </ul>
 */
@Mapper
public interface TaskTagMapper {

    /** 打标签（insert）；复合主键冲突会抛 DuplicateKeyException（L4 幂等兜底）。 */
    int insert(@Param("taskId") UUID taskId,
               @Param("tagId") UUID tagId,
               @Param("createTime") OffsetDateTime createTime);

    /** 取消标签（delete）；返回影响行数（0 = 本来就不存在）。 */
    int delete(@Param("taskId") UUID taskId,
               @Param("tagId") UUID tagId);

    /** 判断关系是否存在（先查后插用）。 */
    int countByTaskAndTag(@Param("taskId") UUID taskId,
                          @Param("tagId") UUID tagId);

    /** 查任务的标签（JOIN l1_tag，按打标签时间倒序）。 */
    List<TagEntity> selectTagsByTaskId(@Param("taskId") UUID taskId);

    /** 查标签下的任务（JOIN research_task，分页，按打标签时间倒序）。 */
    List<TaskBriefEntity> selectTasksByTagId(@Param("tagId") UUID tagId,
                                             @Param("offset") int offset,
                                             @Param("size") int size);

    /** 统计标签下的任务数（与 selectTasksByTagId 同条件）。 */
    long countTasksByTagId(@Param("tagId") UUID tagId);

    /** A8 批量聚合查询：单条 LEFT JOIN + GROUP BY 一次性查出标签列表及各自关联的任务数（消除 N+1 查库）。 */
    List<TagSummaryPo> selectTagSummaryBatch(@Param("limit") int limit);
}
