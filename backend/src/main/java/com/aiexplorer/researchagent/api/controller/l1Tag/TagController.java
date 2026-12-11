package com.aiexplorer.researchagent.api.controller.l1Tag;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.aiexplorer.researchagent.api.request.l1Tag.CreateTagRequestDto;
import com.aiexplorer.researchagent.api.request.l1Tag.ListTagRequestDto;
import com.aiexplorer.researchagent.api.request.l1Tag.UpdateTagRequestDto;
import com.aiexplorer.researchagent.api.response.PageResponse;
import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.aiexplorer.researchagent.application.service.l1Tag.TagService;
import com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag.IdempotencyService;
import com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag.PreventRepeatSubmit;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * 标签 RESTful 接口（L1）。
 *
 * <p><b>五个接口</b>：创建(201) / 按 id 查(200) / 列表(200) / 更新(200) / 删除(204)。</p>
 *
 * <p><b>关键约定</b>：</p>
 * <ul>
 *   <li>对外只返回 {@link TagVo}（VO），不暴露 {@code TagEntity}（PO）——
 *       避免把数据库结构泄漏成 API 契约；</li>
 *   <li>路径参数用 {@code @PathVariable}，请求体用 {@code @RequestBody}
 *       （★ 必须来自 {@code org.springframework.web.bind.annotation}）；</li>
 *   <li>404/409 由 {@link TagExceptionHandler}（Tag 专用 Advice）统一处理，
 *       Controller 里不写 try-catch。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/tags")
@Tag(name = "标签管理", description = "L1 标签域：创建 / 查询 / 更新 / 删除（含参数校验与统一错误码）")
public class TagController {

    private final TagService tagService;
    private final IdempotencyService idempotencyService;

    public TagController(TagService tagService, IdempotencyService idempotencyService) {
        this.tagService = tagService;
        this.idempotencyService = idempotencyService;
    }

    /** 创建标签：成功 201；重名 409（TAG_NAME_DUPLICATE）；参数非法 400（VALIDATION_ERROR）；支持可选 Idempotency-Key。 */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "创建标签",
            description = "成功 201；重名 409（TAG_NAME_DUPLICATE）；参数非法 400（VALIDATION_ERROR + 字段明细）；支持 Idempotency-Key 幂等重放")
    public TagVo create(
            @Parameter(description = "幂等键（可选，L4 防重复提交）")
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody @Valid CreateTagRequestDto dto) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return tagService.createTag(dto);
        }
        return idempotencyService.execute(
                idempotencyKey,
                "POST",
                "/api/tags",
                dto,
                HttpStatus.CREATED,
                TagVo.class,
                () -> tagService.createTag(dto));
    }

    /**
     * 无感防重创建标签演示端点（L4：前端无需传 Idempotency-Key，后端 AOP 自动按参数指纹拦截 3 秒内重复提交）。
     */
    @PostMapping("/submit")
    @ResponseStatus(HttpStatus.CREATED)
    @PreventRepeatSubmit(seconds = 3)
    @Operation(summary = "无感防重创建标签（L4 演示）",
            description = "前端无需传 Idempotency-Key；3 秒内同一调用方提交相同参数会被 AOP 拦截返回 429（REPEAT_SUBMIT）")
    public TagVo submitWithoutKey(@RequestBody @Valid CreateTagRequestDto dto) {
        return tagService.createTag(dto);
    }

    /** 按 id 查询标签：成功 200；不存在 404（TAG_NOT_FOUND）。 */
    @GetMapping("/{id}")
    @Operation(summary = "按 id 查询标签", description = "成功 200；不存在 404（TAG_NOT_FOUND）")
    public TagVo getById(
            @Parameter(description = "标签 id（UUID）", required = true) @PathVariable UUID id) {
        return tagService.getTagById(id);
    }

    /**
     * 分页查询标签列表（L3：分页 + 排序 + 筛选）。
     *
     * <p>★ 用 {@code @ModelAttribute}（不是 @RequestBody）：GET 请求的参数在 URL 上，
     * Spring 会按字段名把 query 参数绑定到 DTO。</p>
     */
    @GetMapping
    @Operation(summary = "分页查询标签列表",
            description = "支持 pageNum/pageSize/sort/status/keyword；排序默认 createTime,desc（白名单）")
    public PageResponse<TagVo> list(@Valid @ModelAttribute ListTagRequestDto query) {
        return tagService.listTags(query);
    }

    /** 更新标签（部分更新，字段可空）：成功 200；不存在 404；改名冲突 409。 */
    @PutMapping("/{id}")
    @Operation(summary = "更新标签",
            description = "部分更新（字段为 null 表示不修改）；存在性 404；改名冲突 409")
    public TagVo update(
            @Parameter(description = "标签 id（UUID）", required = true) @PathVariable UUID id,
            @RequestBody @Valid UpdateTagRequestDto dto) {
        return tagService.updateTag(id, dto);
    }

    /** 删除标签：成功 204；不存在 404。 */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "删除标签", description = "成功 204；不存在 404（TAG_NOT_FOUND）")
    public void delete(
            @Parameter(description = "标签 id（UUID）", required = true) @PathVariable UUID id) {
        tagService.deleteTag(id);
    }
}
