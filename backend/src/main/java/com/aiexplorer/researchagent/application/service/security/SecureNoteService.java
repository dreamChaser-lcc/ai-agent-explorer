package com.aiexplorer.researchagent.application.service.security;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.security.SecNoteEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.security.SecNoteMapper;
import com.aiexplorer.researchagent.infrastructure.security.AuthUserPrincipal;
import com.aiexplorer.researchagent.shared.exception.SecureNoteNotFoundException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A1 机密笔记应用服务：集中演示 **行级数据权限（防水平越权 IDOR）** 与 **多租户隔离**。
 *
 * <p>核心安全铁律（所有高级后端必须刻进肌肉记忆）：</p>
 * <ol>
 *   <li>创建资源时，{@code ownerId / tenantId} <b>永远从后端 {@link AuthUserPrincipal} 取</b>，绝不采信前端请求体；</li>
 *   <li>按 ID 读/改/删资源时，除了接口级 RBAC（{@code @PreAuthorize}），<b>必须再做行级归属校验</b>；</li>
 *   <li>列表查询时，SQL {@code WHERE} 条件必须强制拼接 {@code owner_id = :currentUserId AND tenant_id = :tenantId}。</li>
 * </ol>
 */
@Service
public class SecureNoteService {

    private final SecNoteMapper secNoteMapper;

    public SecureNoteService(SecNoteMapper secNoteMapper) {
        this.secNoteMapper = secNoteMapper;
    }

    /**
     * 创建个人机密笔记：归属用户（ownerId/ownerName）与租户（tenantId）强制取自认证主体，不信任请求参数。
     */
    @Transactional
    public SecNoteEntity createNote(AuthUserPrincipal principal, String title, String content) {
        SecNoteEntity entity = new SecNoteEntity(
                UUID.randomUUID(),
                principal.userId(),
                principal.username(),
                principal.tenantId(),
                title.trim(),
                content.trim(),
                OffsetDateTime.now());
        secNoteMapper.insert(entity);
        return entity;
    }

    /** 只返回当前登录人自己在当前租户下的笔记列表。 */
    @Transactional(readOnly = true)
    public List<SecNoteEntity> listMyNotes(AuthUserPrincipal principal) {
        return secNoteMapper.selectByOwnerAndTenant(principal.userId(), principal.tenantId());
    }

    /**
     * 按 ID 读取机密笔记：防水平越权（IDOR）与防跨租户越权的核心检查点。
     */
    @Transactional(readOnly = true)
    public SecNoteEntity getNoteById(AuthUserPrincipal principal, UUID noteId) {
        SecNoteEntity note = secNoteMapper.selectById(noteId);
        if (note == null) {
            throw new SecureNoteNotFoundException(noteId);
        }
        assertCanAccess(principal, note);
        return note;
    }

    /**
     * 按 ID 删除机密笔记：同样强制执行行级归属与租户校验。
     */
    @Transactional
    public void deleteNote(AuthUserPrincipal principal, UUID noteId) {
        SecNoteEntity note = secNoteMapper.selectById(noteId);
        if (note == null) {
            throw new SecureNoteNotFoundException(noteId);
        }
        assertCanAccess(principal, note);
        secNoteMapper.deleteById(note.getId());
    }

    /** 管理员审计视图：返回当前租户下的全部笔记（由 Controller 层 {@code @PreAuthorize("hasRole('ADMIN')")} 守门）。 */
    @Transactional(readOnly = true)
    public List<SecNoteEntity> listTenantNotesForAdmin(AuthUserPrincipal principal) {
        return secNoteMapper.selectByTenant(principal.tenantId());
    }

    /**
     * 行级数据权限统一守卫：先校验同租户硬隔离，再校验非管理员只能操作归属于自己的数据（防水平越权 IDOR）。
     */
    private static void assertCanAccess(AuthUserPrincipal principal, SecNoteEntity note) {
        // 防线 1：多租户硬隔离（即使是管理员也不能跨租户访问）
        if (!note.getTenantId().equals(principal.tenantId())) {
            throw new AccessDeniedException("跨租户越权访问已被拦截");
        }
        // 防线 2：行级归属校验（防水平越权 IDOR：普通用户只能操作 ownerId 等于自己的记录）
        if (!principal.isAdmin() && !note.getOwnerId().equals(principal.userId())) {
            throw new AccessDeniedException("水平越权拦截：无权访问他人的机密笔记");
        }
    }
}
