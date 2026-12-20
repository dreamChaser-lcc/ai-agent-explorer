package com.aiexplorer.researchagent.infrastructure.starter.l1Tag;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * 标签域自动装配类（L8：Spring Boot 3 标准 Starter 形态）。
 *
 * <p><b>核心机制（SB1/SB2 知识线落地）</b>：</p>
 * <ol>
 *   <li>本类已在 {@code META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports} 注册，
 *       Spring Boot 3 启动时自动发现并按条件装配（不再使用 Spring Boot 2 的 {@code spring.factories}）；</li>
 *   <li>{@code @EnableConfigurationProperties(TagModuleProperties.class)} 自动绑定 {@code app.tag.*} 配置；</li>
 *   <li>{@code @ConditionalOnProperty(..., matchIfMissing = true)} 支持一键关闭整个扩展装配；</li>
 *   <li>全部 {@code @Bean} 均带 {@code @ConditionalOnMissingBean}：业务方若自定义同名 Bean 可无缝覆盖默认实现。</li>
 * </ol>
 */
@AutoConfiguration
@EnableConfigurationProperties(TagModuleProperties.class)
@ConditionalOnProperty(prefix = "app.tag", name = "enabled", havingValue = "true", matchIfMissing = true)
public class TagModuleAutoConfiguration {

    /**
     * L8 API 文档分组：在 Swagger UI 中把标签域接口单独拆成一个 {@code l1-tag} 分组，
     * 独立 spec 地址为 {@code /v3/api-docs/l1-tag}，方便前后端联调或导出给 Apifox/Postman。
     */
    @Bean
    @ConditionalOnClass(GroupedOpenApi.class)
    @ConditionalOnMissingBean(name = "tagDomainGroupedOpenApi")
    public GroupedOpenApi tagDomainGroupedOpenApi(TagModuleProperties properties) {
        return GroupedOpenApi.builder()
                .group(properties.getApiDoc().getGroupName())
                .pathsToMatch("/api/tags/**", "/api/tasks/*/tags")
                .build();
    }

    /**
     * L8 模块信息贡献者：自动把标签域模块元信息注册到 Actuator {@code /actuator/info}，
     * 上线后一眼可确认模块版本、慢接口阈值与当前已开启的工程能力。
     */
    @Bean
    @ConditionalOnClass(InfoContributor.class)
    @ConditionalOnMissingBean(name = "tagModuleInfoContributor")
    public InfoContributor tagModuleInfoContributor(TagModuleProperties properties) {
        return builder -> {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("title", properties.getApiDoc().getTitle());
            detail.put("apiDocGroup", properties.getApiDoc().getGroupName());
            detail.put("slowThresholdMs", properties.getObservability().getSlowThresholdMs());
            detail.put("capabilities", List.of(
                    "L1-CRUD", "L2-DDD-Tx", "L3-Page-JOIN",
                    "L4-Idempotency-Lock", "L5-Cache-MapStruct",
                    "L6-Kafka-DLT", "L7-Metrics-Health", "L8-Starter-OpenAPI"));
            builder.withDetail("tagModule", detail);
        };
    }
}
