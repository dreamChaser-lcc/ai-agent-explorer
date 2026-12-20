package com.aiexplorer.researchagent.infrastructure.starter.l1Tag;

import org.springframework.boot.context.properties.ConfigurationProperties;

import lombok.Data;

/**
 * 标签域模块配置属性类（L8：强类型配置绑定，替代散落的 {@code @Value}）。
 *
 * <p><b>配置示例（application.yml）</b>：</p>
 * <pre>
 * app:
 *   tag:
 *     enabled: true
 *     observability:
 *       slow-threshold-ms: 200
 *     api-doc:
 *       group-name: l1-tag
 *       title: L1-L8 标签域 API
 * </pre>
 *
 * <p><b>为什么抽成 {@code @ConfigurationProperties}</b>：
 * 集中收口全部开关与默认值、支持松散绑定（kebab-case / 环境变量 {@code APP_TAG_OBSERVABILITY_SLOW_THRESHOLD_MS}）、
 * 并且是从应用内模块演进为独立 Spring Boot Starter 的第一步。</p>
 */
@Data
@ConfigurationProperties(prefix = "app.tag")
public class TagModuleProperties {

    /** 标签域自动装配模块总开关（默认 true）。 */
    private boolean enabled = true;

    /** L7 可观测相关配置。 */
    private Observability observability = new Observability();

    /** L8 OpenAPI 文档分组配置。 */
    private ApiDoc apiDoc = new ApiDoc();

    @Data
    public static class Observability {
        /** 慢接口判定阈值（毫秒），默认 200ms；超过则打 WARN 日志并递增 tag.api.slow.total。 */
        private long slowThresholdMs = 200L;
    }

    @Data
    public static class ApiDoc {
        /** SpringDoc 分组名（对应 /v3/api-docs/<groupName>）。 */
        private String groupName = "l1-tag";

        /** Swagger UI 顶部展示的分组说明。 */
        private String title = "L1-L8 标签域 API（CRUD / 幂等 / 并发 / 缓存 / MQ / 可观测）";
    }
}
