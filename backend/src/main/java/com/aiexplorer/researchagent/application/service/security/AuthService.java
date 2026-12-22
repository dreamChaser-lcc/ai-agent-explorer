package com.aiexplorer.researchagent.application.service.security;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.security.SecUserEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.security.SecUserMapper;
import com.aiexplorer.researchagent.infrastructure.security.AuthUserPrincipal;
import com.aiexplorer.researchagent.infrastructure.security.JwtTokenProvider;
import com.aiexplorer.researchagent.infrastructure.security.SecurityProperties;
import com.aiexplorer.researchagent.infrastructure.security.TokenRevocationStore;
import com.aiexplorer.researchagent.shared.enums.ErrorCode;
import com.aiexplorer.researchagent.shared.exception.SecurityAuthException;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A1 认证核心应用服务：负责登录签发双 Token、Refresh Token 轮换、登出吊销黑名单、修改密码全端踢下线。
 */
@Service
public class AuthService {

    private final SecUserMapper secUserMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final TokenRevocationStore tokenRevocationStore;
    private final SecurityProperties securityProperties;

    public AuthService(
            SecUserMapper secUserMapper,
            PasswordEncoder passwordEncoder,
            JwtTokenProvider jwtTokenProvider,
            TokenRevocationStore tokenRevocationStore,
            SecurityProperties securityProperties) {
        this.secUserMapper = secUserMapper;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
        this.tokenRevocationStore = tokenRevocationStore;
        this.securityProperties = securityProperties;
    }

    /**
     * 账号密码登录：校验 BCrypt 哈希后签发「短效 Access Token + 长效 Refresh Token」。
     *
     * <p>安全细节：用户不存在与密码错误统一返回 {@code 用户名或密码错误}，避免攻击者通过不同报错文案枚举系统注册账号。</p>
     */
    @Transactional(readOnly = true)
    public TokenPairResult login(String username, String rawPassword) {
        SecUserEntity user = secUserMapper.selectByUsername(username);
        if (user == null) {
            throw new SecurityAuthException(ErrorCode.INVALID_CREDENTIALS, "用户名或密码错误");
        }

        if (!user.isEnabled()) {
            throw new SecurityAuthException(ErrorCode.UNAUTHORIZED, "账号已被禁用");
        }
        if (!passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
            throw new SecurityAuthException(ErrorCode.INVALID_CREDENTIALS, "用户名或密码错误");
        }
        return issueTokenPair(user);
    }

    /**
     * 刷新令牌（Refresh Token Rotation 轮换模式）：
     * <ol>
     *   <li>严格校验入参必须是 {@code REFRESH} 类型令牌（防止拿 Access Token 刷新）；</li>
     *   <li>校验该 Refresh Token 未被吊销（防止已被用过的旧 Refresh Token 重放）；</li>
     *   <li>校验数据库用户仍启用且 {@code tokenVersion} 一致；</li>
     *   <li>立刻吊销旧 Refresh Token，并签发全新一对 Access + Refresh Token。</li>
     * </ol>
     */
    @Transactional(readOnly = true)
    public TokenPairResult refresh(String refreshToken) {
        AuthUserPrincipal parsed;
        try {
            parsed = jwtTokenProvider.parseAndValidate(refreshToken, JwtTokenProvider.TOKEN_TYPE_REFRESH);
        } catch (JwtTokenProvider.InvalidJwtException ex) {
            throw new SecurityAuthException(ErrorCode.TOKEN_INVALID, ex.getMessage());
        }

        if (tokenRevocationStore.isRevoked(parsed.jti())) {
            throw new SecurityAuthException(ErrorCode.TOKEN_INVALID, "Refresh Token 已使用或已吊销，请重新登录");
        }

        SecUserEntity user = secUserMapper.selectById(parsed.userId());
        if (user == null) {
            throw new SecurityAuthException(ErrorCode.TOKEN_INVALID, "账号不存在");
        }
        if (!user.isEnabled() || user.getTokenVersion() != parsed.tokenVersion()) {
            throw new SecurityAuthException(ErrorCode.TOKEN_INVALID, "凭证已失效，请重新登录");
        }

        // 令牌轮换（Rotation）：立即拉黑旧 Refresh Token（TTL = 剩余有效期），防止重放攻击
        revokeIfNotExpired(parsed.jti(), parsed.expiresAt());
        return issueTokenPair(user);
    }

    /**
     * 主动退出登录：将当前 Access Token 的 {@code jti} 与可选的 Refresh Token 一并写入黑名单。
     */
    public void logout(AuthUserPrincipal principal, String optionalRefreshToken) {
        revokeIfNotExpired(principal.jti(), principal.expiresAt());

        if (optionalRefreshToken != null && !optionalRefreshToken.isBlank()) {
            try {
                AuthUserPrincipal refreshPrincipal =
                        jwtTokenProvider.parseAndValidate(optionalRefreshToken, JwtTokenProvider.TOKEN_TYPE_REFRESH);
                // 只允许吊销属于当前登录用户自己的 Refresh Token
                if (refreshPrincipal.userId().equals(principal.userId())) {
                    revokeIfNotExpired(refreshPrincipal.jti(), refreshPrincipal.expiresAt());
                }
            } catch (JwtTokenProvider.InvalidJwtException ignored) {
                // 已过期或格式非法的 refreshToken 无需再拉黑
            }
        }
    }

    /**
     * 修改密码并全端强制踢下线：
     * 更新 BCrypt 密码哈希 + 数据库 {@code token_version + 1}，并吊销当前 Access Token。
     * 所有设备上已签发的旧 Access Token / Refresh Token 在下一次请求或刷新时全部立即返回 401。
     */
    @Transactional
    public void changePassword(AuthUserPrincipal principal, String oldPassword, String newPassword) {
        SecUserEntity user = secUserMapper.selectById(principal.userId());
        if (user == null) {
            throw new SecurityAuthException(ErrorCode.UNAUTHORIZED, "账号不存在");
        }

        if (!passwordEncoder.matches(oldPassword, user.getPasswordHash())) {
            throw new SecurityAuthException(ErrorCode.INVALID_CREDENTIALS, "原密码不正确");
        }

        // MyBatis SQL 原子递增 token_version = token_version + 1
        secUserMapper.updatePasswordAndBumpTokenVersion(
                user.getId(),
                passwordEncoder.encode(newPassword),
                OffsetDateTime.now());
        revokeIfNotExpired(principal.jti(), principal.expiresAt());
    }

    /**
     * 统一签发一对 Access Token（短效）与 Refresh Token（长效），并封装角色、权限与过期秒数。
     */
    private TokenPairResult issueTokenPair(SecUserEntity user) {
        List<String> roles = user.roleList();
        List<String> permissions = user.permissionList();
        JwtTokenProvider.IssuedToken access = jwtTokenProvider.issueAccessToken(
                user.getId(), user.getUsername(), user.getTenantId(), roles, permissions, user.getTokenVersion());
        JwtTokenProvider.IssuedToken refresh = jwtTokenProvider.issueRefreshToken(
                user.getId(), user.getUsername(), user.getTenantId(), user.getTokenVersion());

        return new TokenPairResult(
                "Bearer",
                access.token(),
                securityProperties.getAccessTokenTtl().toSeconds(),
                refresh.token(),
                securityProperties.getRefreshTokenTtl().toSeconds(),
                user.getUsername(),
                user.getTenantId(),
                roles,
                permissions);
    }

    /**
     * 计算令牌剩余有效时长：仅当尚未自然过期时写入黑名单，避免无效写入与内存浪费。
     */
    private void revokeIfNotExpired(String jti, Instant expiresAt) {
        Duration remaining = Duration.between(Instant.now(), expiresAt);
        if (!remaining.isNegative() && !remaining.isZero()) {
            tokenRevocationStore.revoke(jti, remaining);
        }
    }

    /** 登录 / 刷新令牌返回结果。 */
    @Schema(description = "登录或刷新令牌成功后的双 Token 响应")
    public record TokenPairResult(
            @Schema(description = "令牌类型（固定 Bearer）", example = "Bearer")
            String tokenType,
            @Schema(description = "短效访问令牌（用于 Authorization: Bearer <accessToken>）")
            String accessToken,
            @Schema(description = "Access Token 有效期（秒）", example = "900")
            long accessExpiresInSeconds,
            @Schema(description = "长效刷新令牌（仅用于 /api/v1/auth/refresh）")
            String refreshToken,
            @Schema(description = "Refresh Token 有效期（秒）", example = "604800")
            long refreshExpiresInSeconds,
            @Schema(description = "当前登录用户名", example = "alice")
            String username,
            @Schema(description = "当前所属租户 ID", example = "t1")
            String tenantId,
            @Schema(description = "角色列表", example = "[\"ROLE_USER\"]")
            List<String> roles,
            @Schema(description = "细粒度权限点列表", example = "[\"note:read\", \"note:write\"]")
            List<String> permissions) {
    }
}
