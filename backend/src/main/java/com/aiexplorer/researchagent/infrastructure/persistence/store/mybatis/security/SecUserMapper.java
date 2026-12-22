package com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.security;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.security.SecUserEntity;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * A1 安全用户表（{@code sec_user}）的 MyBatis Mapper。
 *
 * <p>对应 XML：{@code resources/mapper/security/SecUserMapper.xml}。</p>
 */
@Mapper
public interface SecUserMapper {

    /** 新增用户（返回影响行数 1）。 */
    int insert(@Param("po") SecUserEntity po);

    /** 按主键查询用户（过滤器每次校验 enabled 与 tokenVersion 用）；不存在返回 {@code null}。 */
    SecUserEntity selectById(@Param("id") UUID id);

    /** 按用户名精确查询（登录校验用）；不存在返回 {@code null}。 */
    SecUserEntity selectByUsername(@Param("username") String username);

    /** 判断用户名是否已存在（幂等初始化用）。 */
    int countByUsername(@Param("username") String username);

    /**
     * 修改密码并原子递增 {@code token_version = token_version + 1}。
     *
     * <p>相比 JPA 查出来再在内存 +1 后 save，手写 SQL 原子递增更直观，也天然避免并发改密丢版本。</p>
     */
    int updatePasswordAndBumpTokenVersion(
            @Param("id") UUID id,
            @Param("passwordHash") String passwordHash,
            @Param("updateTime") OffsetDateTime updateTime);
}
