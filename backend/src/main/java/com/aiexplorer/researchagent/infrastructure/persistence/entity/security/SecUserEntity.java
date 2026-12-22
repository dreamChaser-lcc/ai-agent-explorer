package com.aiexplorer.researchagent.infrastructure.persistence.entity.security;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A1 安全用户实体（纯 MyBatis POJO，对应表 {@code sec_user}）。
 *
 * <p>核心安全设计要点：</p>
 * <ul>
 *   <li>纯 MyBatis POJO——不加 JPA 注解，依赖全局 {@code map-underscore-to-camel-case=true} 与 {@code UuidTypeHandler}；</li>
 *   <li>{@code passwordHash}：只存 BCrypt 慢哈希（自带随机盐），绝不存明文或 MD5；</li>
 *   <li>{@code roles / permissions}：逗号分隔的角色（如 {@code ROLE_ADMIN}）与细粒度权限点（如 {@code note:write}）；</li>
 *   <li>{@code tokenVersion}：令牌版本号——改密码或全局踢人时在 SQL 中原子自增 +1，所有旧 JWT 瞬间作废；</li>
 *   <li>{@code tenantId}：多租户隔离标识，用于数据权限与跨租户越权校验。</li>
 * </ul>
 */
@Getter
@Setter
@NoArgsConstructor
public class SecUserEntity {

    private UUID id;

    private String username;

    private String passwordHash;

    private String roles;

    private String permissions;

    private String tenantId;

    private int tokenVersion;

    private boolean enabled;

    private OffsetDateTime createTime;

    private OffsetDateTime updateTime;

    public SecUserEntity(
            UUID id,
            String username,
            String passwordHash,
            String roles,
            String permissions,
            String tenantId,
            int tokenVersion,
            boolean enabled,
            OffsetDateTime createTime) {
        this.id = id;
        this.username = username;
        this.passwordHash = passwordHash;
        this.roles = roles;
        this.permissions = permissions;
        this.tenantId = tenantId;
        this.tokenVersion = tokenVersion;
        this.enabled = enabled;
        this.createTime = createTime;
    }

    /** 将逗号分隔的角色串转为不可变列表（过滤空项）。 */
    public List<String> roleList() {
        return splitCsv(roles);
    }

    /** 将逗号分隔的权限点串转为不可变列表（过滤空项）。 */
    public List<String> permissionList() {
        return splitCsv(permissions);
    }

    /** 按逗号拆分字符串并清理前后空白与空项（供角色串/权限串复用）。 */
    private static List<String> splitCsv(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(item -> !item.isEmpty())
                .toList();
    }
}
