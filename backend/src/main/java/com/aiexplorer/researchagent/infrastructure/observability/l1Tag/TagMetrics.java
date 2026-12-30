package com.aiexplorer.researchagent.infrastructure.observability.l1Tag;

import java.util.concurrent.TimeUnit;

import org.springframework.stereotype.Component;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

/**
 * 标签域业务指标埋点组件（L7：基于 Micrometer）。
 *
 * <p><b>为什么用 Micrometer 而不是直接写死 Prometheus API</b>：</p>
 * <p>Micrometer 是 Spring Boot 的“监控门面”（类似 SLF4J 之于日志）：代码只面向 {@link MeterRegistry} 埋点，
 * 底层可零改动对接 Actuator {@code /actuator/metrics}、Prometheus、Datadog 等任意监控系统。</p>
 *
 * <p><b>核心指标清单（可在 {@code /actuator/metrics/<指标名>} 查询）</b>：</p>
 * <ul>
 *   <li>{@code tag.operations.total}（Counter）：按 {@code operation}（create/update/delete/query）与
 *       {@code outcome}（success/failure）统计业务调用次数；</li>
 *   <li>{@code tag.api.duration}（Timer）：按 {@code method} 记录标签接口耗时分布（count / total / max）；</li>
 *   <li>{@code tag.api.slow.total}（Counter）：按 {@code method} 统计超过慢接口阈值的调用次数。</li>
 * </ul>
 */
@Component
public class TagMetrics {

    public static final String METRIC_OPERATIONS_TOTAL = "tag.operations.total";
    public static final String METRIC_API_DURATION = "tag.api.duration";
    public static final String METRIC_API_SLOW_TOTAL = "tag.api.slow.total";

    private final MeterRegistry meterRegistry;

    public TagMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    /** 记录一次业务操作结果（Counter 只增不减，用于算 QPS 与错误率）。 */
    public void recordOperation(String operation, boolean success) {
        Counter.builder(METRIC_OPERATIONS_TOTAL)
                .description("标签域核心业务操作计数")
                .tag("operation", operation)
                .tag("outcome", success ? "success" : "failure")
                .register(meterRegistry)
                .increment();
    }

    /** 记录接口耗时（Timer 同时统计调用次数、总耗时、最大耗时与 Prometheus 直方图分位桶）。 */
    public void recordApiDuration(String methodName, long durationMs) {
        Timer.builder(METRIC_API_DURATION)
                .description("标签域 HTTP 接口响应耗时")
                .tag("method", methodName)
                .publishPercentileHistogram()
                .register(meterRegistry)
                .record(durationMs, TimeUnit.MILLISECONDS);
    }

    /** 记录慢接口告警次数（耗时超过阈值时递增）。 */
    public void recordSlowApi(String methodName) {
        Counter.builder(METRIC_API_SLOW_TOTAL)
                .description("标签域慢接口告警次数")
                .tag("method", methodName)
                .register(meterRegistry)
                .increment();
    }
}
