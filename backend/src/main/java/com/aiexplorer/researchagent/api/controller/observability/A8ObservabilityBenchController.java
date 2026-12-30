package com.aiexplorer.researchagent.api.controller.observability;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.aiexplorer.researchagent.api.vo.observability.A8BenchSummaryVo;
import com.aiexplorer.researchagent.application.service.observability.A8ObservabilityBenchService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * A8 可观测全栈与性能压测对比接口控制器。
 *
 * <p>提供同一业务语义（标签及关联任务统计）的“优化前 N+1 查库”与“优化后单条聚合 SQL + 缓存”两组对照端点，
 * 用于配合 Prometheus、Grafana 大盘、Zipkin 链路瀑布图与高并发压测工具完成真实调优闭环。</p>
 */
@RestController
@RequestMapping("/api/v1/observability/bench")
@Tag(name = "A8 可观测与压测对比", description = "用于 Prometheus / Grafana / Zipkin 实测与 N+1 性能优化前后量化对照")
public class A8ObservabilityBenchController {

    private final A8ObservabilityBenchService benchService;

    public A8ObservabilityBenchController(A8ObservabilityBenchService benchService) {
        this.benchService = benchService;
    }

    /**
     * 优化前反面教材接口：无缓存 + 1+2N 次串行查库。
     */
    @GetMapping("/naive")
    @Operation(
            summary = "查询标签任务统计（优化前：N+1 查库无缓存）",
            description = "反面教材对照端点：先查全量标签列表，再在循环里逐条回表查详情和关联任务数，产生 1+2N 次数据库 SQL 往返；在 Zipkin 中可直观看到长阶梯状 N+1 子 Span。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "查询成功，返回明细及本次实际执行的 SQL 次数")
    })
    public A8BenchSummaryVo queryNaive(
            @Parameter(description = "返回的标签最大条数（范围 1~50，默认 20）", example = "20")
            @RequestParam(defaultValue = "20") int limit) {
        return benchService.queryTagSummaryNaive(limit);
    }

    /**
     * 优化后生产级接口：缓存优先 + 防击穿单飞 + 单条 LEFT JOIN GROUP BY 批量聚合 SQL。
     */
    @GetMapping("/optimized")
    @Operation(
            summary = "查询标签任务统计（优化后：批量聚合 SQL + 缓存）",
            description = "生产级优化端点：优先读取 Redis 缓存（TTL 30 秒，无 Redis 时降级 Caffeine），未命中时单飞执行 1 条 LEFT JOIN + GROUP BY 聚合 SQL 并回填缓存。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "查询成功，首次穿透 1 次 SQL，后续命中缓存 0 次 SQL")
    })
    public A8BenchSummaryVo queryOptimized(
            @Parameter(description = "返回的标签最大条数（范围 1~50，默认 20）", example = "20")
            @RequestParam(defaultValue = "20") int limit) {
        return benchService.queryTagSummaryOptimized(limit);
    }

    /**
     * 手动清理优化端点缓存（便于压测冷启动演练）。
     */
    @DeleteMapping("/cache")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
            summary = "清理优化路径缓存",
            description = "清除指定 limit 对应的 Redis / 本地缓存，便于重新观察冷穿透 1 次聚合 SQL 与缓存回填链路。")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "清理完成")
    })
    public void evictCache(
            @Parameter(description = "要清理的 limit 分片键（默认 20）", example = "20")
            @RequestParam(defaultValue = "20") int limit) {
        benchService.evictOptimizedCache(limit);
    }
}
