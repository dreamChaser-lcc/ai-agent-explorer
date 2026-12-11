package com.aiexplorer.researchagent.application.service.l1Tag;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aiexplorer.researchagent.api.response.PageResponse;
import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.aiexplorer.researchagent.api.vo.l1Tag.TaskBriefVo;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TaskBriefEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.repository.ResearchTaskRepository;
import com.aiexplorer.researchagent.shared.exception.TagAlreadyBoundException;
import com.aiexplorer.researchagent.shared.exception.TagNotFoundException;
import com.aiexplorer.researchagent.shared.exception.TaskNotFoundException;

/**
 * 任务-标签关联应用服务（L3：多对多）。
 *
 * <p><b>业务规则</b>：</p>
 * <ul>
 *   <li>打标签：标签必须存在（404）、任务必须存在（404）、重复 → 409（L3 先查后插；L4 唯一主键兜底）；</li>
 *   <li>取消：标签/任务必须存在（404）；关系不存在也算成功（幂等 204）；</li>
 *   <li>查任务的标签：JOIN l1_tag；</li>
 *   <li>查标签下的任务：JOIN research_task（分页）。</li>
 * </ul>
 */
@Service
public class TaskTagService {

    private final TaskTagRepository taskTagRepository;
    private final TagRepository tagRepository;
    private final ResearchTaskRepository researchTaskRepository;
    private final TagConverter tagConverter;

    public TaskTagService(TaskTagRepository taskTagRepository,
                          TagRepository tagRepository,
                          ResearchTaskRepository researchTaskRepository,
                          TagConverter tagConverter) {
        this.taskTagRepository = taskTagRepository;
        this.tagRepository = tagRepository;
        this.researchTaskRepository = researchTaskRepository;
        this.tagConverter = tagConverter;
    }

    /**
     * 打标签（写事务）。
     *
     * @throws TagNotFoundException      标签不存在（→404）
     * @throws TaskNotFoundException     任务不存在（→404）
     * @throws TagAlreadyBoundException  已绑定（→409）
     */
    @Transactional
    public void bind(UUID tagId, UUID taskId) {
        requireTag(tagId);
        requireTask(taskId);
        // 先查后插：正常路径快速返回 409
        if (taskTagRepository.exists(taskId, tagId)) {
            throw new TagAlreadyBoundException(tagId, taskId);
        }
        try {
            taskTagRepository.add(taskId, tagId, OffsetDateTime.now());
        } catch (DuplicateKeyException e) {
            // 并发兜底：task_tag 的复合主键 PRIMARY KEY(task_id, tag_id) 拦截重复绑定，转为 409
            throw new TagAlreadyBoundException(tagId, taskId);
        }
    }

    /**
     * 取消标签（写事务；关系不存在也成功 = 幂等）。
     *
     * @throws TagNotFoundException  标签不存在（→404）
     * @throws TaskNotFoundException 任务不存在（→404）
     */
    @Transactional
    public void unbind(UUID tagId, UUID taskId) {
        requireTag(tagId);
        requireTask(taskId);
        taskTagRepository.remove(taskId, tagId);
    }

    /**
     * 查任务的标签（只读事务）。
     *
     * @throws TaskNotFoundException 任务不存在（→404）
     */
    @Transactional(readOnly = true)
    public List<TagVo> listTagsByTask(UUID taskId) {
        requireTask(taskId);
        return taskTagRepository.findTagsByTaskId(taskId).stream()
                .map(tagConverter::toVo)
                .toList();
    }

    /**
     * 查标签下的任务（只读事务，分页）。
     *
     * @throws TagNotFoundException 标签不存在（→404）
     */
    @Transactional(readOnly = true)
    public PageResponse<TaskBriefVo> listTasksByTag(UUID tagId, int pageNum, int pageSize) {
        requireTag(tagId);
        int page = Math.max(pageNum, 1);
        int size = Math.min(Math.max(pageSize, 1), 100);
        int offset = (page - 1) * size;

        long total = taskTagRepository.countTasksByTagId(tagId);
        List<TaskBriefEntity> rows = taskTagRepository.findTasksByTagId(tagId, offset, size);
        List<TaskBriefVo> content = rows.stream().map(this::toTaskBriefVo).toList();
        int totalPages = (int) Math.ceil(total / (double) size);
        return new PageResponse<>(content, page - 1, size, total, totalPages);
    }

    /** 标签存在性校验。 */
    private void requireTag(UUID tagId) {
        TagEntity tag = tagRepository.findById(tagId);
        if (tag == null) {
            throw new TagNotFoundException(tagId);
        }
    }

    /** 任务存在性校验（复用 JPA 仓储的 existsById）。 */
    private void requireTask(UUID taskId) {
        if (!researchTaskRepository.existsById(taskId)) {
            throw new TaskNotFoundException(taskId);
        }
    }

    /** JOIN 行 → VO。 */
    private TaskBriefVo toTaskBriefVo(TaskBriefEntity row) {
        return new TaskBriefVo(
                row.getId() == null ? null : row.getId().toString(),
                row.getTaskNo(),
                row.getTitle(),
                row.getStatus(),
                row.getCreatedAt() == null ? null : row.getCreatedAt().toString());
    }
}
