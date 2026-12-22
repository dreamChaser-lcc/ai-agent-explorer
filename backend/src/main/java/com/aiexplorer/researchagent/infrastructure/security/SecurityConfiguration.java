package com.aiexplorer.researchagent.infrastructure.security;

import com.aiexplorer.researchagent.api.response.ApiError;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.security.SecUserMapper;
import com.aiexplorer.researchagent.shared.enums.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

/**
 * A1 Spring Security 6 核心配置类。
 *
 * <p>关键设计亮点（Spring Security 6 现代化 Lambda DSL 写法）：</p>
 * <ol>
 *   <li>{@code @EnableMethodSecurity}：开启方法级 {@code @PreAuthorize} / {@code @PostAuthorize} 注解鉴权；</li>
 *   <li>{@code STATELESS} 无状态会话：彻底禁用 HttpSession / JSESSIONID，完全依赖 JWT；</li>
 *   <li>关闭 CSRF 与默认表单登录：前后端分离纯 REST JWT 架构不需要浏览器 Cookie 表单防护（不存 Cookie 就不怕 CSRF）；</li>
 *   <li>自定义 401（未登录）与 403（已登录但无权限）JSON 处理器，返回项目统一的 {@link ApiError} 结构，绝不跳转默认 HTML 登录页；</li>
 *   <li>渐进式保护策略：默认严格保护 {@code /api/v1/security/**} 与 {@code /api/v1/auth/me|logout|change-password}，
 *       放行历史遗留接口保证前端与 L1–L8 回归绿灯；通过 {@code app.security.protect-legacy-endpoints=true} 可一键收紧全站。</li>
 * </ol>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties(SecurityProperties.class)
public class SecurityConfiguration {

    /**
     * 密码哈希编码器：使用 BCrypt（慢哈希 + 内置随机盐，强度默认 10 轮）。
     *
     * <p>为什么绝不用 MD5 / SHA-256 存密码？因为 GPU 一秒能算几十亿次 SHA-256 彩虹表撞库；
     * BCrypt 故意把单次计算拖慢到几十毫秒，且每次加密相同密码产生的密文都不同（随机盐防彩虹表）。</p>
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * 分布式 Redis JWT 黑名单实现：仅在启用 Redis 缓存/中间件且容器存在 {@link StringRedisTemplate} 时装配。
     */
    @Bean
    @ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true", matchIfMissing = true)
    @ConditionalOnBean(StringRedisTemplate.class)
    public TokenRevocationStore redisTokenRevocationStore(StringRedisTemplate stringRedisTemplate) {
        return new RedisTokenRevocationStore(stringRedisTemplate);
    }

    /**
     * 本地内存 JWT 黑名单兜底实现（{@code lite} 单元测试或未启用 Redis 时自动生效）。
     */
    @Bean
    @ConditionalOnMissingBean(TokenRevocationStore.class)
    public TokenRevocationStore inMemoryTokenRevocationStore() {
        return new InMemoryTokenRevocationStore();
    }

    /**
     * 注册自定义 JWT 无状态认证过滤器（交由 {@link #securityFilterChain} 编排到过滤器链中）。
     */
    @Bean
    public JwtAuthenticationFilter jwtAuthenticationFilter(
            JwtTokenProvider jwtTokenProvider,
            TokenRevocationStore tokenRevocationStore,
            SecUserMapper secUserMapper,
            ObjectMapper objectMapper) {
        return new JwtAuthenticationFilter(jwtTokenProvider, tokenRevocationStore, secUserMapper, objectMapper);
    }

    /**
     * 配置 Spring Security 6 核心过滤器链：无状态会话、URL 粗粒度放行/拦截、401/403 JSON 响应与 JWT 过滤器挂点。
     */
    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            SecurityProperties securityProperties,
            JwtAuthenticationFilter jwtAuthenticationFilter,
            ObjectMapper objectMapper) throws Exception {

        http
                // 1. 纯 REST + Authorization Bearer JWT，不依赖 Cookie，关闭 CSRF
                .csrf(AbstractHttpConfigurer::disable)
                // 2. 禁用默认表单登录页与 HTTP Basic 弹窗
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                // 3. 允许 H2 控制台使用 iframe（仅开发调试友好）
                .headers(headers -> headers.frameOptions(HeadersConfigurer.FrameOptionsConfig::sameOrigin))
                // 4. 彻底无状态：服务端不创建、不使用 HttpSession
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 5. URL 级别粗粒度放行与拦截规则（细粒度角色/权限由 Controller 上的 @PreAuthorize 控制）
                .authorizeHttpRequests(auth -> {
                    // 公开认证入口：登录与刷新令牌无需先有 Access Token
                    auth.requestMatchers("/api/v1/auth/login", "/api/v1/auth/refresh").permitAll();
                    // A1 强保护域：必须通过 JWT 认证
                    auth.requestMatchers("/api/v1/auth/**", "/api/v1/security/**").authenticated();
                    // 文档、健康探针、H2 控制台
                    auth.requestMatchers(
                            "/swagger-ui.html",
                            "/swagger-ui/**",
                            "/v3/api-docs/**",
                            "/actuator/**",
                            "/h2-console/**").permitAll();
                    // 历史遗留接口开关：默认放行兼容旧前端与 L1-L8 测试；生产置 true 即可收紧全站
                    if (securityProperties.isProtectLegacyEndpoints()) {
                        auth.anyRequest().authenticated();
                    } else {
                        auth.anyRequest().permitAll();
                    }
                })
                // 6. 统一 401（未认证）与 403（已认证但权限不足）JSON 响应
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) ->
                                writeErrorJson(response, objectMapper, ErrorCode.UNAUTHORIZED,
                                        ErrorCode.UNAUTHORIZED.message(), request.getRequestURI()))
                        .accessDeniedHandler((request, response, accessDeniedException) ->
                                writeErrorJson(response, objectMapper, ErrorCode.FORBIDDEN,
                                        accessDeniedException.getMessage() != null
                                                ? accessDeniedException.getMessage()
                                                : ErrorCode.FORBIDDEN.message(),
                                        request.getRequestURI())))
                // 7. 把我们的 JWT 过滤器插在 Spring Security 默认账号密码过滤器之前
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    /**
     * Filter 层统一错误写出工具：构造 {@link ApiError} 并按 UTF-8 JSON 格式返回给前端。
     */
    private static void writeErrorJson(
            HttpServletResponse response,
            ObjectMapper objectMapper,
            ErrorCode errorCode,
            String message,
            String path) throws IOException {
        response.setStatus(errorCode.httpStatus().value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ApiError.of(errorCode, message, path));
    }
}
