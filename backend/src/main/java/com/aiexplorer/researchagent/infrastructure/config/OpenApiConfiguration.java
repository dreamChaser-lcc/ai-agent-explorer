package com.aiexplorer.researchagent.infrastructure.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * T3 / A1：API 文档元信息与安全方案（SpringDoc OpenAPI 3）。
 *
 * <p>不加这个 bean 也能生成文档，但标题是默认的 "OpenAPI definition" / version "v0"。
 * 这里显式覆盖成项目名与版本，并注册 Bearer JWT 安全方案，让 /swagger-ui.html 右上角出现
 * "Authorize" 按钮，登录获取 accessToken 后可直接粘贴在线调试受保护接口。</p>
 */
@Configuration
public class OpenApiConfiguration {

    /** OpenAPI 安全方案名称（与 Controller 上 {@code @SecurityRequirement(name = ...)} 一一对应）。 */
    public static final String BEARER_AUTH_SCHEME = "bearerAuth";

    /**
     * 配置 OpenAPI 3 全局元信息与 Bearer JWT 安全方案（用于 Swagger UI 右上角 Authorize 按钮）。
     */
    @Bean
    public OpenAPI researchAgentOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Research Agent API")
                        .version("1.0.0")
                        .description("研究任务编排系统接口文档（SpringDoc 2.8.6 自动生成）"))
                .components(new Components().addSecuritySchemes(
                        BEARER_AUTH_SCHEME,
                        new SecurityScheme()
                                .name(BEARER_AUTH_SCHEME)
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("调用 /api/v1/auth/login 获取 accessToken 后直接粘贴（无需手动写 Bearer 前缀）")));
    }

    /**
     * A1 安全认证与鉴权独立分组：Swagger UI 下拉选择 {@code a1-security}，
     * 独立 OpenAPI Spec 地址为 {@code /v3/api-docs/a1-security}。
     */
    @Bean
    public GroupedOpenApi securityDomainGroupedOpenApi() {
        return GroupedOpenApi.builder()
                .group("a1-security")
                .pathsToMatch("/api/v1/auth/**", "/api/v1/security/**")
                .build();
    }
}
