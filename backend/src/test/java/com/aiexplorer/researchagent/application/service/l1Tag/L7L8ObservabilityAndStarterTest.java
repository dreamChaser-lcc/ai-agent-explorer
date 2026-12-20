package com.aiexplorer.researchagent.application.service.l1Tag;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import com.aiexplorer.researchagent.infrastructure.observability.l1Tag.TagMetrics;
import com.aiexplorer.researchagent.infrastructure.starter.l1Tag.TagModuleProperties;

import io.micrometer.core.instrument.MeterRegistry;

/**
 * L7 可观测 + L8 架构化集成测试。
 *
 * <p>覆盖验证：</p>
 * <ul>
 *   <li>L7-A1：自定义健康探针 {@code /actuator/health} 包含 {@code tagDomain} 状态与 {@code tagCount}；</li>
 *   <li>L7-A2/A3/A4：调用标签接口后产生 {@code tag.operations.total}、{@code tag.api.duration} 与慢接口计数；</li>
 *   <li>L8-A1/A2：Starter 自动装配绑定 {@code app.tag.*} 并在 {@code /actuator/info} 暴露 {@code tagModule}；</li>
 *   <li>L8-A3：SpringDoc 分组端点 {@code /v3/api-docs/l1-tag} 正常返回且仅含标签域路径。</li>
 * </ul>
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:l7l8test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
                // 将慢接口阈值设为 0ms，确保本次测试必定触发慢接口计数器，验证告警埋点链路
                "app.tag.observability.slow-threshold-ms=0"
        })
@ActiveProfiles("lite")
class L7L8ObservabilityAndStarterTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private TagModuleProperties tagModuleProperties;

    /** L7-A1：验证自定义健康探针 /actuator/health 暴露 tagDomain 组件明细。 */
    @Test
    void l7HealthIndicatorShouldExposeTagDomainStatus() {
        ResponseEntity<String> resp = restTemplate.getForEntity("/actuator/health", String.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getBody()).contains("tagDomain");
        assertThat(resp.getBody()).contains("tagCount");
        assertThat(resp.getBody()).contains("l1_tag");
    }

    /** L7-A2/A3/A4：验证业务操作计数、耗时 Timer 与慢接口告警计数。 */
    @Test
    void l7MetricsAndSlowApiAspectShouldRecordCountsAndDuration() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, String>> req = new HttpEntity<>(
                Map.of("name", "可观测-" + UUID.randomUUID().toString().substring(0, 6), "description", "L7"),
                headers);

        ResponseEntity<String> createResp = restTemplate.postForEntity("/api/tags", req, String.class);
        assertThat(createResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // 1. 验证操作计数指标已注册并大于 0
        double opCount = meterRegistry.get(TagMetrics.METRIC_OPERATIONS_TOTAL)
                .tag("operation", "create")
                .tag("outcome", "success")
                .counter()
                .count();
        assertThat(opCount).isGreaterThanOrEqualTo(1.0);

        // 2. 验证耗时 Timer 已记录
        long timerCount = meterRegistry.get(TagMetrics.METRIC_API_DURATION)
                .tag("method", "TagController.create")
                .timer()
                .count();
        assertThat(timerCount).isGreaterThanOrEqualTo(1L);

        // 3. 验证慢接口计数器已触发（测试将阈值配置为 0ms）
        double slowCount = meterRegistry.get(TagMetrics.METRIC_API_SLOW_TOTAL)
                .tag("method", "TagController.create")
                .counter()
                .count();
        assertThat(slowCount).isGreaterThanOrEqualTo(1.0);
    }

    /** L8-A1/A2：验证 Starter 自动装配属性绑定与 /actuator/info 模块元信息。 */
    @Test
    void l8StarterAutoConfigurationShouldBindPropertiesAndExposeInfo() {
        assertThat(tagModuleProperties.isEnabled()).isTrue();
        assertThat(tagModuleProperties.getObservability().getSlowThresholdMs()).isEqualTo(0L);
        assertThat(tagModuleProperties.getApiDoc().getGroupName()).isEqualTo("l1-tag");

        ResponseEntity<String> infoResp = restTemplate.getForEntity("/actuator/info", String.class);
        assertThat(infoResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(infoResp.getBody()).contains("tagModule");
        assertThat(infoResp.getBody()).contains("L8-Starter-OpenAPI");
    }

    /** L8-A3：验证 OpenAPI 独立分组端点 /v3/api-docs/l1-tag 正常返回标签域路径。 */
    @Test
    void l8GroupedOpenApiShouldExposeTagDomainSpec() {
        ResponseEntity<String> apiDocs = restTemplate.getForEntity("/v3/api-docs/l1-tag", String.class);
        assertThat(apiDocs.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(apiDocs.getBody()).contains("/api/tags");
        assertThat(apiDocs.getBody()).doesNotContain("/api/demo/redis");
    }
}
