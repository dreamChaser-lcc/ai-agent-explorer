package com.aiexplorer.researchagent.api.request.l1Tag;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

/**
 * 查询标签请求参数（L3：分页 + 排序 + 筛选）。
 *
 * <p><b>绑定方式</b>：Controller 用 {@code @Valid @ModelAttribute}（GET 查询参数 → 对象字段）。
 * ★ 不是 {@code @RequestBody}——GET 请求没有 body。</p>
 *
 * <p><b>字段说明</b>：</p>
 * <ul>
 *   <li>pageNum：页码，从 <b>1</b> 开始（前端习惯）；</li>
 *   <li>pageSize：每页条数，1~100，默认 10；</li>
 *   <li>sort：白名单（createTime / name / updateTime + asc/desc），默认 createTime,desc；</li>
 *   <li>status：ACTIVE / DISABLED（可空 = 不过滤）；</li>
 *   <li>keyword：名称模糊匹配（可空）。</li>
 * </ul>
 *
 * <p>★ 注意：int 字段不能加 {@code @NotBlank}/{@code @Pattern}（它们只作用于 CharSequence）——
 * 数值范围用 {@code @Min}/{@code @Max}，字符串格式才用 {@code @Pattern}。</p>
 */
@Data
@Schema(description = "查询标签请求参数（分页 + 排序 + 筛选）")
public class ListTagRequestDto {

    /** 页码：从 1 开始。 */
    @Min(value = 1, message = "页码最小为 1")
    @Schema(description = "页码（从 1 开始）", example = "1")
    private int pageNum = 1;

    /** 每页条数：1~100，默认 10。 */
    @Min(value = 1, message = "页大小最小为 1")
    @Max(value = 100, message = "页大小最大为 100")
    @Schema(description = "每页条数（1~100）", example = "10")
    private int pageSize = 10;

    /** 排序（白名单，格式：字段,方向）。 */
    @Schema(description = "排序：字段,方向（createTime|name|updateTime , asc|desc）", example = "createTime,desc")
    private String sort = "createTime,desc";

    /** 状态筛选（可空）。 */
    @Pattern(regexp = "^(ACTIVE|DISABLED)?$", message = "status 只能是 ACTIVE 或 DISABLED")
    @Schema(description = "状态筛选（ACTIVE / DISABLED，可空）", example = "ACTIVE")
    private String status;

    /** 名称关键字（模糊匹配，可空）。 */
    @Schema(description = "名称关键字（模糊匹配，可空）", example = "数据")
    private String keyword;
}
