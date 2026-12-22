package com.aiexplorer.researchagent.infrastructure.security;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * 认证通过后存放在 {@link org.springframework.security.core.context.SecurityContextHolder} 中的当前用户主体。
 *
 * <p>设计要点（前端视角类比：类似服务端一次请求上下文里的 {@code currentUser}）：</p>
 * <ul>
 *   <li>Controller 方法可直接通过 {@code @AuthenticationPrincipal AuthUserPrincipal principal} 注入；</li>
 *   <li>业务代码取当前操作人 ID <b>只能从这里取</b>，绝不信任客户端请求体传来的 {@code ownerId / userId}；</li>
 *   <li>同时携带 {@code jti}（令牌唯一 ID）与 {@code expiresAt}，方便登出时精确计算黑名单剩余 TTL。</li>
 * </ul>
 */
public record AuthUserPrincipal(
        UUID userId,
        String username,
        String tenantId,
        List<String> roles,
        List<String> permissions,
        int tokenVersion,
        String jti,
        Instant expiresAt) {

    /**
     * 汇总为 Spring Security 识别的 {@link GrantedAuthority} 集合。
     *
     * <p>Spring Security 约定：
     * <ul>
     *   <li>{@code hasRole('ADMIN')} 内部会自动拼接 {@code ROLE_} 前缀，匹配 {@code ROLE_ADMIN}；</li>
     *   <li>{@code hasAuthority('note:write')} 直接精确匹配权限字符串 {@code note:write}。</li>
     * </ul>
     * 把角色和细粒度权限点统一转成 {@link SimpleGrantedAuthority} 后，两种表达式都能同时生效。</p>
     */
    public Collection<? extends GrantedAuthority> authorities() {
        List<GrantedAuthority> result = new ArrayList<>();
        if (roles != null) {
            for (String role : roles) {
                result.add(new SimpleGrantedAuthority(role));
            }
        }
        if (permissions != null) {
            for (String permission : permissions) {
                result.add(new SimpleGrantedAuthority(permission));
            }
        }
        return result;
    }

    /** 判断当前用户是否拥有管理员角色（用于行级数据权限放行本租户管理员）。 */
    public boolean isAdmin() {
        return roles != null && roles.contains("ROLE_ADMIN");
    }
}
