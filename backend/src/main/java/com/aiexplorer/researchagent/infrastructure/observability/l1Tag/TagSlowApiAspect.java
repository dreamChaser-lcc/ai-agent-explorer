package com.aiexplorer.researchagent.infrastructure.observability.l1Tag;

import java.util.concurrent.TimeUnit;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.stereotype.Component;

import com.aiexplorer.researchagent.infrastructure.starter.l1Tag.TagModuleProperties;

import lombok.extern.slf4j.Slf4j;

/**
 * 标签域慢接口监控与指标采集切面（L7：AOP 环绕拦截 {@code api.controller.l1Tag} 包下所有接口）。
 *
 * <p><b>工作流程</b>：</p>
 * <ol>
 *   <li>放行前用 {@code System.nanoTime()} 记录高精度起始时间（不受系统时钟回拨影响）；</li>
 *   <li>放行执行原 Controller 方法，并区分成功/异常分别打点 {@code tag.operations.total}；</li>
 *   <li>在 {@code finally} 中计算耗时并写入 {@code tag.api.duration} Timer；</li>
 *   <li>若耗时超过 {@code app.tag.observability.slow-threshold-ms}（默认 200ms），
 *       打印 {@code WARN [L7-SlowApi]} 慢接口告警日志并递增 {@code tag.api.slow.total}。</li>
 * </ol>
 */
@Slf4j
@Aspect
@Component
public class TagSlowApiAspect {

    private final TagMetrics tagMetrics;
    private final TagModuleProperties properties;

    public TagSlowApiAspect(TagMetrics tagMetrics, TagModuleProperties properties) {
        this.tagMetrics = tagMetrics;
        this.properties = properties;
    }

    /**
     * 拦截标签域全部 Controller 方法（TagController / TaskTagController）。
     * <p>切点语法 {@code within(包名..*)} 表示匹配该包及子包下所有类的全部方法。</p>
     */
    @Around("within(com.aiexplorer.researchagent.api.controller.l1Tag..*)")
    public Object monitorTagApi(ProceedingJoinPoint joinPoint) throws Throwable {
        // 第 1 步：构造可读的方法标识（例如 TagController.create）并记录起始纳秒时间
        String className = joinPoint.getTarget().getClass().getSimpleName();
        String methodName = joinPoint.getSignature().getName();
        String apiKey = className + "." + methodName;
        long startNanos = System.nanoTime();
        boolean success = false;

        try {
            // 第 2 步：放行执行真实 Controller 方法
            Object result = joinPoint.proceed();
            success = true;
            return result;
        } finally {
            // 第 3 步：无论成功或异常，统一计算耗时并上报业务指标
            long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            tagMetrics.recordOperation(methodName, success);
            tagMetrics.recordApiDuration(apiKey, durationMs);

            // 第 4 步：超过慢接口阈值时打印 WARN 告警并累加慢接口计数器
            long thresholdMs = properties.getObservability().getSlowThresholdMs();
            if (durationMs >= thresholdMs) {
                tagMetrics.recordSlowApi(apiKey);
                log.warn("[L7-SlowApi] 检测到慢接口 api={} duration={}ms threshold={}ms success={}",
                        apiKey, durationMs, thresholdMs, success);
            }
        }
    }
}
