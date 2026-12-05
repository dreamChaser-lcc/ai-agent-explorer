package com.aiexplorer.researchagent.infrastructure.persistence.repository.l1Tag;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import com.aiexplorer.researchagent.application.service.l1Tag.TaskTagRepository;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TaskBriefEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.l1Tag.TaskTagMapper;

/**
 * 任务-标签关联仓储的 MyBatis 实现（L3）。
 *
 * <p>把 {@link TaskTagRepository} 的领域语义翻译成 {@link TaskTagMapper} 的 SQL。</p>
 */
@Repository
public class MyBatisTaskTagRepository implements TaskTagRepository {

    private final TaskTagMapper taskTagMapper;

    public MyBatisTaskTagRepository(TaskTagMapper taskTagMapper) {
        this.taskTagMapper = taskTagMapper;
    }

    @Override
    public void add(UUID taskId, UUID tagId, OffsetDateTime createTime) {
        taskTagMapper.insert(taskId, tagId, createTime);
    }

    @Override
    public void remove(UUID taskId, UUID tagId) {
        taskTagMapper.delete(taskId, tagId);
    }

    @Override
    public boolean exists(UUID taskId, UUID tagId) {
        return taskTagMapper.countByTaskAndTag(taskId, tagId) > 0;
    }

    @Override
    public List<TagEntity> findTagsByTaskId(UUID taskId) {
        return taskTagMapper.selectTagsByTaskId(taskId);
    }

    @Override
    public List<TaskBriefEntity> findTasksByTagId(UUID tagId, int offset, int size) {
        return taskTagMapper.selectTasksByTagId(tagId, offset, size);
    }

    @Override
    public long countTasksByTagId(UUID tagId) {
        return taskTagMapper.countTasksByTagId(tagId);
    }
}
