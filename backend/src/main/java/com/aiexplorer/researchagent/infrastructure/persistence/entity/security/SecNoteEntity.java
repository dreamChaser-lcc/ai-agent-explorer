package com.aiexplorer.researchagent.infrastructure.persistence.entity.security;

import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A1 机密笔记实体（纯 MyBatis POJO，对应表 {@code sec_note}）。
 *
 * <p>专门用于演练两类最容易被忽视的线上权限漏洞：</p>
 * <ul>
 *   <li><b>水平越权（IDOR）</b>：同为普通用户的 Bob，拿着 Alice 的笔记 ID 请求 {@code GET /api/v1/security/notes/{id}}；
 *       后端必须校验 {@code note.ownerId.equals(principal.userId())}（除非是同租户管理员）；</li>
 *   <li><b>跨租户越权</b>：即使同为管理员，也必须校验 {@code note.tenantId.equals(principal.tenantId())}。</li>
 * </ul>
 */
@Getter
@Setter
@NoArgsConstructor
public class SecNoteEntity {

    private UUID id;

    private UUID ownerId;

    private String ownerName;

    private String tenantId;

    private String title;

    private String content;

    private OffsetDateTime createTime;

    private OffsetDateTime updateTime;

    public SecNoteEntity(
            UUID id,
            UUID ownerId,
            String ownerName,
            String tenantId,
            String title,
            String content,
            OffsetDateTime createTime) {
        this.id = id;
        this.ownerId = ownerId;
        this.ownerName = ownerName;
        this.tenantId = tenantId;
        this.title = title;
        this.content = content;
        this.createTime = createTime;
    }
}
