package com.aiexplorer.researchagent.api.controller.security;

import com.aiexplorer.researchagent.application.service.security.AuthService;
import com.aiexplorer.researchagent.infrastructure.config.OpenApiConfiguration;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A1 认证接口控制器：登录签发双 Token、刷新轮换、登出黑名单、查看当前身份、改密全端踢下线。
 */
@Tag(name = "A1 安全认证（Auth）", description = "JWT 双 Token 登录、刷新轮换、Redis 黑名单登出、改密全端踢下线")
@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    /**
     * 账号密码登录接口（公开）：校验 BCrypt 哈希后返回短效 Access Token + 长效 Refresh Token。
     */
    @Operation(
            summary = "账号密码登录",
            description = "校验 BCrypt 密码哈希，签发短效 Access Token（15m）+ 长效 Refresh Token（7d）。预置账号：alice/Alice@123、bob/Bob@123、admin/Admin@123")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "登录成功，返回双 Token"),
            @ApiResponse(responseCode = "401", description = "用户名或密码错误（INVALID_CREDENTIALS）")
    })
    @PostMapping("/login")
    public AuthService.TokenPairResult login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request.username(), request.password());
    }

    /**
     * 刷新令牌接口（公开）：执行 Refresh Token Rotation，旧 Refresh Token 立刻拉黑并签发全新双 Token。
     */
    @Operation(
            summary = "刷新令牌（Refresh Token Rotation）",
            description = "校验 Refresh Token 有效且未吊销后，立即拉黑旧 Refresh Token 并签发全新双 Token")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "刷新成功，返回新双 Token"),
            @ApiResponse(responseCode = "401", description = "Refresh Token 无效、已过期或已被重放吊销（TOKEN_INVALID）")
    })
    @PostMapping("/refresh")
    public AuthService.TokenPairResult refresh(@Valid @RequestBody RefreshRequest request) {
        return authService.refresh(request.refreshToken());
    }

    /**
     * 退出登录接口（需认证）：将当前 Access Token 与可选 Refresh Token 写入黑名单，使其立即失效。
     */
    @Operation(
            summary = "退出登录（黑名单吊销）",
            description = "将当前 Access Token 的 jti（按剩余 TTL）与可选 Refresh Token 一并写入 Redis/内存黑名单，立即失效")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "退出成功，令牌已吊销"),
            @ApiResponse(responseCode = "401", description = "未登录或令牌已失效")
    })
    @SecurityRequirement(name = OpenApiConfiguration.BEARER_AUTH_SCHEME)
    @PostMapping("/logout")
    public ResponseEntity<Map<String, Object>> logout(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUserPrincipal principal,
            @RequestBody(required = false) LogoutRequest request) {
        String refreshToken = request != null ? request.refreshToken() : null;
        authService.logout(principal, refreshToken);
        return ResponseEntity.ok(Map.of(
                "loggedOut", true,
                "username", principal.username(),
                "revokedJti", principal.jti()));
    }

    /**
     * 查询当前登录身份接口（需认证）：直接从 SecurityContextHolder 注入的 Principal 返回角色、权限点与版本号。
     */
    @Operation(
            summary = "查询当前登录用户信息",
            description = "直接返回 SecurityContextHolder 解析后的当前认证主体（含角色、权限点、租户与令牌版本号）")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "查询成功"),
            @ApiResponse(responseCode = "401", description = "未登录或令牌已失效")
    })
    @SecurityRequirement(name = OpenApiConfiguration.BEARER_AUTH_SCHEME)
    @GetMapping("/me")
    public CurrentUserResponse currentUser(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUserPrincipal principal) {
        return new CurrentUserResponse(
                principal.userId(),
                principal.username(),
                principal.tenantId(),
                principal.roles(),
                principal.permissions(),
                principal.tokenVersion());
    }

    /**
     * 修改密码接口（需认证）：更新 BCrypt 哈希并原子递增 token_version，强制踢掉所有设备上的旧令牌。
     */
    @Operation(
            summary = "修改密码（全端强制踢下线）",
            description = "更新 BCrypt 密码并在 MyBatis SQL 中原子递增 token_version + 1，所有设备已签发的旧 Token 立即作废")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "修改成功，旧令牌全部作废"),
            @ApiResponse(responseCode = "401", description = "未登录或原密码不正确")
    })
    @SecurityRequirement(name = OpenApiConfiguration.BEARER_AUTH_SCHEME)
    @PostMapping("/change-password")
    public ResponseEntity<Map<String, Object>> changePassword(
            @Parameter(hidden = true) @AuthenticationPrincipal AuthUserPrincipal principal,
            @Valid @RequestBody ChangePasswordRequest request) {
        authService.changePassword(principal, request.oldPassword(), request.newPassword());
        return ResponseEntity.ok(Map.of(
                "passwordChanged", true,
                "message", "密码已修改，所有已签发令牌均已作废，请使用新密码重新登录"));
    }

    @Schema(description = "账号密码登录请求")
    public record LoginRequest(
            @Schema(description = "用户名", example = "alice")
            @NotBlank(message = "username 不能为空") String username,
            @Schema(description = "明文密码", example = "Alice@123")
            @NotBlank(message = "password 不能为空") String password) {
    }

    @Schema(description = "刷新令牌请求")
    public record RefreshRequest(
            @Schema(description = "登录时返回的 Refresh Token")
            @NotBlank(message = "refreshToken 不能为空") String refreshToken) {
    }

    @Schema(description = "退出登录请求（可选携带 Refresh Token 一并吊销）")
    public record LogoutRequest(
            @Schema(description = "可选：需要一并拉黑的 Refresh Token")
            String refreshToken) {
    }

    @Schema(description = "修改密码请求")
    public record ChangePasswordRequest(
            @Schema(description = "当前旧密码", example = "Bob@123")
            @NotBlank(message = "oldPassword 不能为空") String oldPassword,
            @Schema(description = "新密码（6~64 位）", example = "BobNew@456")
            @NotBlank(message = "newPassword 不能为空")
            @Size(min = 6, max = 64, message = "新密码长度需在 6~64 位之间")
            String newPassword) {
    }

    @Schema(description = "当前登录用户身份信息")
    public record CurrentUserResponse(
            @Schema(description = "用户唯一 ID")
            UUID userId,
            @Schema(description = "用户名", example = "alice")
            String username,
            @Schema(description = "所属租户 ID", example = "t1")
            String tenantId,
            @Schema(description = "角色列表", example = "[\"ROLE_USER\"]")
            List<String> roles,
            @Schema(description = "权限点列表", example = "[\"note:read\", \"note:write\"]")
            List<String> permissions,
            @Schema(description = "当前生效令牌版本号", example = "1")
            int tokenVersion) {
    }
}
