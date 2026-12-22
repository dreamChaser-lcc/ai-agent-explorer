package com.aiexplorer.researchagent.infrastructure.security;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.security.SecUserEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.security.SecUserMapper;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * A1 演示账号幂等初始化器（应用启动后自动确保 3 个测试账号存在）。
 *
 * <p>预置账号矩阵（密码均为 BCrypt 现算写入，绝不写死明文进数据库）：</p>
 * <ul>
 *   <li>{@code alice} / {@code Alice@123} —— 角色 {@code ROLE_USER}，权限 {@code note:read,note:write}，租户 {@code t1}</li>
 *   <li>{@code bob} / {@code Bob@123} —— 角色 {@code ROLE_USER}，权限 {@code note:read,note:write}，租户 {@code t1}（用于演练水平越权拦截）</li>
 *   <li>{@code admin} / {@code Admin@123} —— 角色 {@code ROLE_ADMIN}，权限 {@code note:read,note:write,admin:audit}，租户 {@code t1}（用于演练垂直越权拦截）</li>
 * </ul>
 */
@Component
public class SecurityDemoDataInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SecurityDemoDataInitializer.class);

    private final SecUserMapper secUserMapper;
    private final PasswordEncoder passwordEncoder;

    public SecurityDemoDataInitializer(SecUserMapper secUserMapper, PasswordEncoder passwordEncoder) {
        this.secUserMapper = secUserMapper;
        this.passwordEncoder = passwordEncoder;
    }

    /**
     * Spring Boot 应用启动完成后自动执行：幂等确保 alice / bob / admin 三个演示账号已入库。
     */
    @Override
    public void run(ApplicationArguments args) {
        ensureUser("alice", "Alice@123", "ROLE_USER", "note:read,note:write", "t1");
        ensureUser("bob", "Bob@123", "ROLE_USER", "note:read,note:write", "t1");
        ensureUser("admin", "Admin@123", "ROLE_ADMIN", "note:read,note:write,admin:audit", "t1");
    }

    /**
     * 若指定用户名尚未存在，则用 BCrypt 加密密码后插入 {@code sec_user} 表（已存在则直接跳过，不覆盖历史数据）。
     */
    private void ensureUser(String username, String rawPassword, String roles, String permissions, String tenantId) {
        if (secUserMapper.countByUsername(username) > 0) {
            return;
        }
        SecUserEntity user = new SecUserEntity(
                UUID.randomUUID(),
                username,
                passwordEncoder.encode(rawPassword),
                roles,
                permissions,
                tenantId,
                1,
                true,
                OffsetDateTime.now());
        secUserMapper.insert(user);
        log.info("[A1-Security] 已初始化演示账号 username={}, roles={}, tenantId={}", username, roles, tenantId);
    }
}
