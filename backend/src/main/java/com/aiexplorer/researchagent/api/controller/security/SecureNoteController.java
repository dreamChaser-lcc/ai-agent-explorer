package com.aiexplorer.researchagent.api.controller.security;

import com.aiexplorer.researchagent.application.service.security.SecureNoteService;
import com.aiexplorer.researchagent.infrastructure.config.OpenApiConfiguration;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.security.SecNoteEntity;
import com.aiexplorer.researchagent.infrastructure.security.AuthUserPrincipal;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A1 受保护机密笔记控制器：综合演练 **RBAC 方法级鉴权** + **垂直越权拦截** + **水平越权（IDOR）拦截**。
 */
@Tag(name = "A1 安全鉴权实战（RBAC & 防越权）", description = "演示 @PreAuthorize 权限点/角色校验 + 行级归属校验防水平越权")
@SecurityRequirement(name = OpenApiConfiguration.BEARER_AUTH_SCHEME)
@RestController
@RequestMapping("/api/v1/security/notes")
public class SecureNoteController {

    private final SecureNoteService secureNoteService;

    public SecureNoteController(SecureNoteService secureNoteService) {
        this.secureNoteService = secureNoteService;
    }

    /**
     * 创建机密笔记（需 note:write 权限）：归属人强制取自后端 Principal，防止前端伪造 ownerId。
     */
    @Operation(
            summary = "创建个人机密笔记",
            description = "需要 note:write 权限；ownerId 与 tenantId 强制取自后端 Principal，绝不采信前端参数")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "创建成功"),
            @ApiResponse(responseCode = "401", description = "未登录或令牌无效"),
            @ApiResponse(responseCode = "403", description = "缺少 note:write 权限")
    })
    @PostMapping
    @PreAuthorize("hasAuthority('note:write')")
    public ResponseEntity<SecureNoteVo> createNote(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody CreateNoteRequest request) {
        SecNoteEntity created = secureNoteService.createNote(principal, request.title(), request.content());
        return ResponseEntity.status(HttpStatus.CREATED).body(SecureNoteVo.from(created));
    }

    /**
     * 查询当前登录人自己的机密笔记列表（需 note:read 权限）。
     */
    @Operation(
            summary = "查询我的笔记列表",
            description = "需要 note:read 权限；SQL 强制拼接 owner_id 与 tenant_id 过滤，仅返回本人数据")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "查询成功"),
            @ApiResponse(responseCode = "401", description = "未登录或令牌无效")
    })
    @GetMapping
    @PreAuthorize("hasAuthority('note:read')")
    public List<SecureNoteVo> listMyNotes(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUserPrincipal principal) {
        return secureNoteService.listMyNotes(principal).stream()
                .map(SecureNoteVo::from)
                .toList();
    }

    /**
     * 按 ID 查看单条机密笔记（需 note:read 权限，Service 层强制校验归属权以拦截水平越权 IDOR）。
     */
    @Operation(
            summary = "按 ID 查看机密笔记（防水平越权 IDOR）",
            description = "需要 note:read 权限，且后端执行行级归属与租户校验：Bob 查 Alice 的笔记返回 403")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "查询成功"),
            @ApiResponse(responseCode = "401", description = "未登录或令牌无效"),
            @ApiResponse(responseCode = "403", description = "水平越权或跨租户越权拦截（FORBIDDEN）"),
            @ApiResponse(responseCode = "404", description = "笔记不存在（NOTE_NOT_FOUND）")
    })
    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('note:read')")
    public SecureNoteVo getNote(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUserPrincipal principal,
            @Parameter(description = "机密笔记 UUID") @PathVariable UUID id) {
        return SecureNoteVo.from(secureNoteService.getNoteById(principal, id));
    }

    /**
     * 按 ID 删除单条机密笔记（需 note:write 权限，仅本人或本租户管理员可删除）。
     */
    @Operation(
            summary = "删除机密笔记",
            description = "需要 note:write 权限，且仅本人或本租户管理员可删除")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "删除成功"),
            @ApiResponse(responseCode = "401", description = "未登录或令牌无效"),
            @ApiResponse(responseCode = "403", description = "无权删除他人笔记（FORBIDDEN）"),
            @ApiResponse(responseCode = "404", description = "笔记不存在（NOTE_NOT_FOUND）")
    })
    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('note:write')")
    public ResponseEntity<Void> deleteNote(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUserPrincipal principal,
            @Parameter(description = "机密笔记 UUID") @PathVariable UUID id) {
        secureNoteService.deleteNote(principal, id);
        return ResponseEntity.noContent().build();
    }

    /**
     * 管理员审计接口（需同时具备 ROLE_ADMIN 角色与 admin:audit 权限，演练垂直越权拦截）。
     */
    @Operation(
            summary = "管理员审计接口（防垂直越权）",
            description = "需要同时具备 ROLE_ADMIN 角色与 admin:audit 权限；普通用户调用返回 403，管理员返回本租户全量笔记")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "查询成功"),
            @ApiResponse(responseCode = "401", description = "未登录或令牌无效"),
            @ApiResponse(responseCode = "403", description = "垂直越权拦截（非管理员角色）")
    })
    @GetMapping("/admin/audit")
    @PreAuthorize("hasRole('ADMIN') and hasAuthority('admin:audit')")
    public List<SecureNoteVo> adminAudit(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUserPrincipal principal) {
        return secureNoteService.listTenantNotesForAdmin(principal).stream()
                .map(SecureNoteVo::from)
                .toList();
    }

    @Schema(description = "创建机密笔记请求")
    public record CreateNoteRequest(
            @Schema(description = "笔记标题（1~200 字）", example = "Alice 的架构机密")
            @NotBlank(message = "title 不能为空") @Size(max = 200) String title,
            @Schema(description = "笔记正文（1~4000 字）", example = "仅本人与同租户管理员可见")
            @NotBlank(message = "content 不能为空") @Size(max = 4000) String content) {
    }

    @Schema(description = "机密笔记响应视图")
    public record SecureNoteVo(
            @Schema(description = "笔记唯一 ID")
            UUID id,
            @Schema(description = "归属用户 ID")
            UUID ownerId,
            @Schema(description = "归属用户名", example = "alice")
            String ownerName,
            @Schema(description = "所属租户 ID", example = "t1")
            String tenantId,
            @Schema(description = "笔记标题", example = "Alice 的架构机密")
            String title,
            @Schema(description = "笔记正文")
            String content,
            @Schema(description = "创建时间（ISO 8601）")
            OffsetDateTime createTime) {

        /** 将持久化 PO 实体转换为对外响应 VO（隔离数据库结构）。 */
        static SecureNoteVo from(SecNoteEntity entity) {
            return new SecureNoteVo(
                    entity.getId(),
                    entity.getOwnerId(),
                    entity.getOwnerName(),
                    entity.getTenantId(),
                    entity.getTitle(),
                    entity.getContent(),
                    entity.getCreateTime());
        }
    }
}
