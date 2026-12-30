package com.aiexplorer.researchagent.api.vo.observability;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * A8 可观测与性能压测前后对比汇总 VO。
 */
@Schema(description = "A8 压测调优前后对比响应汇总")
public record A8BenchSummaryVo(
        @Schema(description = "执行模式：naive（优化前 N+1 查库无缓存）或 optimized（优化后单条聚合 SQL + 缓存）", example = "optimized")
        String mode,

        @Schema(description = "本次请求是否命中缓存", example = "true")
        boolean cacheHit,

        @Schema(description = "本次请求实际执行的数据库 SQL 往返次数", example = "0")
        int dbQueryCount,

        @Schema(description = "服务端统计的业务耗时（毫秒）", example = "1")
        long elapsedMs,

        @Schema(description = "本次返回的标签统计条数", example = "20")
        int itemCount,

        @Schema(description = "标签关联任务统计明细")
        List<TagSummaryStatVo> items
) {
}
