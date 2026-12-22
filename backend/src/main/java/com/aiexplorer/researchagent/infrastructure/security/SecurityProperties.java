package com.aiexplorer.researchagent.infrastructure.security;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * A1 安全认证与 JWT 配置属性（前缀 {@code app.security}）。
 *
 * <p>生产环境务必通过环境变量 {@code APP_SECURITY_JWT_SECRET} 注入至少 32 字节（256 bit）的随机强密钥，
 * 切勿将正式密钥硬编码提交到 Git。</p>
 */
@ConfigurationProperties(prefix = "app.security")
public class SecurityProperties {

    /**
     * HS256 对称签名密钥（学习环境提供 32+ 字节默认值；生产环境必须由 Secret / 环境变量覆盖）。
     */
    private String jwtSecret = "ai-agent-explorer-a1-dev-jwt-secret-key-2026-please-override-in-prod";

    /** 签发者标识（JWT 的 {@code iss} 声明）。 */
    private String issuer = "research-agent-backend";

    /** Access Token 有效期（短效，推荐 15 分钟，减小令牌泄露后的风险窗口）。 */
    private Duration accessTokenTtl = Duration.ofMinutes(15);

    /** Refresh Token 有效期（长效，推荐 7 天，仅用于换取新的 Access Token）。 */
    private Duration refreshTokenTtl = Duration.ofDays(7);

    /**
     * 是否强制保护历史遗留接口（如 {@code /api/tasks/**}、{@code /api/v1/tags/**}）。
     *
     * <p>默认 {@code false}：保持对现有前端页面和 L1–L8 历史测试的 100% 向后兼容；
     * 只严格保护 {@code /api/v1/security/**} 与 {@code /api/v1/auth/me|logout|change-password}。
     * 生产上线时改为 {@code true} 即可一键收紧全站 API。</p>
     */
    private boolean protectLegacyEndpoints = false;

    public String getJwtSecret() {
        return jwtSecret;
    }

    public void setJwtSecret(String jwtSecret) {
        this.jwtSecret = jwtSecret;
    }

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String issuer) {
        this.issuer = issuer;
    }

    public Duration getAccessTokenTtl() {
        return accessTokenTtl;
    }

    public void setAccessTokenTtl(Duration accessTokenTtl) {
        this.accessTokenTtl = accessTokenTtl;
    }

    public Duration getRefreshTokenTtl() {
        return refreshTokenTtl;
    }

    public void setRefreshTokenTtl(Duration refreshTokenTtl) {
        this.refreshTokenTtl = refreshTokenTtl;
    }

    public boolean isProtectLegacyEndpoints() {
        return protectLegacyEndpoints;
    }

    public void setProtectLegacyEndpoints(boolean protectLegacyEndpoints) {
        this.protectLegacyEndpoints = protectLegacyEndpoints;
    }
}
