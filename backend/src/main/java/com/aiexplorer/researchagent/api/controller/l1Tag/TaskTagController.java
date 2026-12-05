package com.aiexplorer.researchagent.api.controller.l1Tag;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.aiexplorer.researchagent.api.response.PageResponse;
import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.aiexplorer.researchagent.api.vo.l1Tag.TaskBriefVo;
import com.aiexplorer.researchagent.application.service.l1Tag.TaskTagService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * 任务-标签关联接口（L3：多对多）。
 *
 * <p><b>四个接口</b>：</p>
 * <ul>
 *   <li>POST   /api/tags/{tagId}/tasks/{taskId}  打标签（201）</li>
 *   <li>DELETE /api/tags/{tagId}/tasks/{taskId}  取消（204，幂等）</li>
 *   <li>GET    /api/tags/{tagId}/tasks           标签下的任务（分页，JOIN）</li>
 *   <li>GET    /api/tasks/{taskId}/tags          任务的标签（JOIN）</li>
 * </ul>
 *
 * <p>★ 异常由 TagExceptionHandler（advice 已扩展到本 Controller）统一处理。</p>
 */
@RestController
@RequestMapping("/api")
@Validated
@Tag(name = "任务标签关联", description = "L3 多对多：打标签 / 取消 / 双向查询（JOIN）")
public class TaskTagController {

    private final TaskTagService taskTagService;

    public TaskTagController(TaskTagService taskTagService) {
        this.taskTagService = taskTagService;
    }

    /** 给任务打标签：成功 201；标签/任务不存在 404；重复 409。 */
    @PostMapping("/tags/{tagId}/tasks/{taskId}")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "给任务打标签",
            description = "成功 201；标签不存在 404（TAG_NOT_FOUND）；任务不存在 404（TASK_NOT_FOUND）；重复 409（TAG_ALREADY_BOUND）")
    public void bind(
            @Parameter(description = "标签 id", required = true) @PathVariable UUID tagId,
            @Parameter(description = "任务 id", required = true) @PathVariable UUID taskId) {
        taskTagService.bind(tagId, taskId);
    }

    /** 取消标签：成功 204（关系不存在也 204 = 幂等）；标签/任务不存在 404。 */
    @DeleteMapping("/tags/{tagId}/tasks/{taskId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "取消任务标签",
            description = "成功 204（幂等：关系不存在也成功）；标签/任务不存在 404")
    public void unbind(
            @Parameter(description = "标签 id", required = true) @PathVariable UUID tagId,
            @Parameter(description = "任务 id", required = true) @PathVariable UUID taskId) {
        taskTagService.unbind(tagId, taskId);
    }

    /** 查标签下的任务（JOIN research_task，分页）。 */
    @GetMapping("/tags/{tagId}/tasks")
    @Operation(summary = "查标签下的任务", description = "JOIN research_task；分页；标签不存在 404")
    public PageResponse<TaskBriefVo> listTasksByTag(
            @Parameter(description = "标签 id", required = true) @PathVariable UUID tagId,
            @RequestParam(defaultValue = "1") @Min(value = 1, message = "页码最小为 1") int pageNum,
            @RequestParam(defaultValue = "10") @Min(1) @Max(value = 100, message = "页大小最大为 100") int pageSize) {
        return taskTagService.listTasksByTag(tagId, pageNum, pageSize);
    }

    /** 查任务的标签（JOIN l1_tag）。 */
    @GetMapping("/tasks/{taskId}/tags")
    @Operation(summary = "查任务的标签", description = "JOIN l1_tag；任务不存在 404")
    public List<TagVo> listTagsByTask(
            @Parameter(description = "任务 id", required = true) @PathVariable UUID taskId) {
        return taskTagService.listTagsByTask(taskId);
    }
}
