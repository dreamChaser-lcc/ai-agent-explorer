package com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.security;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.security.SecNoteEntity;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * A1 机密笔记表（{@code sec_note}）的 MyBatis Mapper。
 *
 * <p>对应 XML：{@code resources/mapper/security/SecNoteMapper.xml}。</p>
 */
@Mapper
public interface SecNoteMapper {

    /** 新增机密笔记（owner_id 与 tenant_id 强制来自后端 Principal）。 */
    int insert(@Param("po") SecNoteEntity po);

    /** 按主键查询单条笔记（Service 层再执行租户与归属校验，防水平越权）。 */
    SecNoteEntity selectById(@Param("id") UUID id);

    /** 只查询指定用户且在指定租户下的笔记（列表页防水平越权的核心 SQL 边界）。 */
    List<SecNoteEntity> selectByOwnerAndTenant(
            @Param("ownerId") UUID ownerId,
            @Param("tenantId") String tenantId);

    /** 管理员审计视图：只查询当前租户下的所有笔记（防止跨租户泄露）。 */
    List<SecNoteEntity> selectByTenant(@Param("tenantId") String tenantId);

    /** 按主键删除笔记；返回影响行数。 */
    int deleteById(@Param("id") UUID id);
}
