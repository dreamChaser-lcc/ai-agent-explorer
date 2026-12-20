package com.aiexplorer.researchagent.infrastructure.observability.l1Tag;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 标签域自定义健康探针（L7：接入 Spring Boot Actuator {@code /actuator/health}）。
 *
 * <p><b>命名规则</b>：Bean 名为 {@code tagDomain}（去掉 {@code HealthIndicator} 后缀），
 * 访问 {@code GET /actuator/health} 时会在 {@code components.tagDomain} 下展示状态与明细。</p>
 *
 * <p><b>探针职责</b>：执行一条轻量 SQL（{@code SELECT COUNT(*) FROM l1_tag}）验证标签表可访问；
 * 正常返回 {@code UP} + 当前标签总数，数据库异常时返回 {@code DOWN} + 异常信息（供 K8s readinessProbe 摘流）。</p>
 */
@Component("tagDomain")
public class TagDomainHealthIndicator implements HealthIndicator {

    private final JdbcTemplate jdbcTemplate;

    public TagDomainHealthIndicator(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public Health health() {
        try {
            // 第 1 步：轻量探测标签表可用性并获取当前标签总量
            Long tagCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM l1_tag", Long.class);
            // 第 2 步：上报健康状态 UP 及关键上下文明细
            return Health.up()
                    .withDetail("table", "l1_tag")
                    .withDetail("tagCount", tagCount == null ? 0L : tagCount)
                    .build();
        } catch (Exception ex) {
            // 第 3 步：探测失败上报 DOWN，触发容器/负载均衡健康告警
            return Health.down(ex)
                    .withDetail("table", "l1_tag")
                    .build();
        }
    }
}
