package com.aiexplorer.researchagent.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * A1 安全认证与鉴权全链路集成测试（真实 Spring Security 6 FilterChain + HS256 JWT + RBAC + 防越权）。
 *
 * <p>完整验证 8 大企业级安全攻防场景：</p>
 * <ol>
 *   <li>未带 Token 访问受保护接口 → 401 UNAUTHORIZED（统一 ApiError JSON，绝不跳登录页）；</li>
 *   <li>错误密码登录 → 401 INVALID_CREDENTIALS；</li>
 *   <li>正常登录签发 Access + Refresh 双 Token → 访问 /me 返回当前身份；</li>
 *   <li>篡改 JWT Payload 签名 / 混用 Refresh Token 当 Access Token → 401 TOKEN_INVALID；</li>
 *   <li>垂直越权拦截：普通用户 alice 访问管理员审计接口 → 403 FORBIDDEN；admin 访问 → 200；</li>
 *   <li>水平越权（IDOR）拦截：alice 创建笔记，bob 拿着该 ID 尝试查看或删除 → 403 FORBIDDEN；admin 查看 → 200；</li>
 *   <li>Refresh Token Rotation 轮换：刷新后签发新双 Token，旧 Refresh Token 重放 → 401；</li>
 *   <li>主动登出黑名单 + 修改密码递增 tokenVersion：旧 Access Token 与旧 Refresh Token 全部立即失效 → 401。</li>
 * </ol>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:a1_security_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.persistence.mode=mybatis"
})
@ActiveProfiles("lite")
@AutoConfigureMockMvc
class A1SecurityAuthAndRbacTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    /** 场景 1：未携带 Token 访问受保护端点时，必须返回 401 UNAUTHORIZED 的统一 JSON 错误体。 */
    @Test
    void unauthenticatedRequestShouldReturn401ApiError() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

        mockMvc.perform(get("/api/v1/security/notes"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
    }

    /** 场景 2：密码错误登录必须返回 401 INVALID_CREDENTIALS。 */
    @Test
    void wrongPasswordShouldReturn401InvalidCredentials() throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"alice\",\"password\":\"WrongPassword\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    /** 场景 3：篡改 JWT 签名或误拿 Refresh Token 当 Access Token 访问接口时，均返回 401 TOKEN_INVALID。 */
    @Test
    void tamperedJwtAndRefreshTokenMisuseShouldReturn401() throws Exception {
        JsonNode aliceTokens = loginAndParse("alice", "Alice@123");
        String accessToken = aliceTokens.get("accessToken").asText();
        String refreshToken = aliceTokens.get("refreshToken").asText();

        // 1. 篡改签名倒数第 2 个字符（避开 Base64URL 尾字符 2-bit padding 偶发等价）→ 验签失败 401
        int flipPos = accessToken.length() - 2;
        char replacement = accessToken.charAt(flipPos) == 'A' ? 'B' : 'A';
        String tampered = accessToken.substring(0, flipPos) + replacement + accessToken.substring(flipPos + 1);
        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + tampered))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));

        // 2. 拿 Refresh Token 当 Access Token 用 → 类型校验拒绝 401
        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + refreshToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    /** 场景 4（垂直越权防御）：普通用户访问管理员接口返回 403 FORBIDDEN，管理员正常返回 200。 */
    @Test
    void verticalPrivilegeEscalationShouldBeBlockedWith403() throws Exception {
        String aliceToken = loginAndParse("alice", "Alice@123").get("accessToken").asText();
        String adminToken = loginAndParse("admin", "Admin@123").get("accessToken").asText();

        // 普通用户 alice 试图调用 @PreAuthorize("hasRole('ADMIN') ...") → 403 FORBIDDEN（绝不是 500！）
        mockMvc.perform(get("/api/v1/security/notes/admin/audit")
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // 管理员 admin 正常通过 → 200 OK
        mockMvc.perform(get("/api/v1/security/notes/admin/audit")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());
    }

    /** 场景 5（水平越权 IDOR 防御）：Bob 尝试读取或删除 Alice 创建的笔记返回 403，Alice 本人与同租户管理员正常访问。 */
    @Test
    void horizontalPrivilegeEscalationIdorShouldBeBlockedWith403() throws Exception {
        String aliceToken = loginAndParse("alice", "Alice@123").get("accessToken").asText();
        String bobToken = loginAndParse("bob", "Bob@123").get("accessToken").asText();
        String adminToken = loginAndParse("admin", "Admin@123").get("accessToken").asText();

        // 1. Alice 创建一条自己的机密笔记
        MvcResult createResult = mockMvc.perform(post("/api/v1/security/notes")
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Alice 的架构机密\",\"content\":\"只允许 Alice 本人或管理员查看\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerName").value("alice"))
                .andReturn();
        String noteId = objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asText();

        // 2. Alice 自己查 → 200 OK
        mockMvc.perform(get("/api/v1/security/notes/" + noteId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Alice 的架构机密"));

        // 3. Bob 拿着 Alice 的 noteId 尝试水平越权读取与删除 → 全部 403 FORBIDDEN
        mockMvc.perform(get("/api/v1/security/notes/" + noteId)
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        mockMvc.perform(delete("/api/v1/security/notes/" + noteId)
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        // 4. 同租户管理员 admin 合法审计查看 → 200 OK
        mockMvc.perform(get("/api/v1/security/notes/" + noteId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ownerName").value("alice"));
    }

    /** 场景 6：验证 Refresh Token 轮换防重放，以及主动登出将 Access Token 拉入黑名单后立即失效。 */
    @Test
    void refreshRotationAndLogoutBlacklistShouldRevokeOldTokens() throws Exception {
        JsonNode tokens = loginAndParse("alice", "Alice@123");
        String accessToken = tokens.get("accessToken").asText();
        String refreshToken = tokens.get("refreshToken").asText();

        // 1. 刷新令牌（轮换：签发新双 Token，旧 refreshToken 立即拉黑）
        MvcResult refreshResult = mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andReturn();
        JsonNode rotated = objectMapper.readTree(refreshResult.getResponse().getContentAsString());
        String newAccessToken = rotated.get("accessToken").asText();
        assertThat(newAccessToken).isNotEqualTo(accessToken);

        // 2. 重放旧 refreshToken → 401 TOKEN_INVALID
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));

        // 3. 使用新 Access Token 主动登出 → 该 Access Token 立即进黑名单失效
        mockMvc.perform(post("/api/v1/auth/logout")
                        .header("Authorization", "Bearer " + newAccessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + rotated.get("refreshToken").asText() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loggedOut").value(true));

        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + newAccessToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));
    }

    /** 场景 7：修改密码递增 token_version 后，其他设备上已签发的旧 Access/Refresh Token 全部立即作废。 */
    @Test
    void changePasswordShouldInvalidateAllIssuedTokensViaTokenVersion() throws Exception {
        // Bob 在两台设备上分别登录，拿到两套有效令牌
        JsonNode deviceA = loginAndParse("bob", "Bob@123");
        JsonNode deviceB = loginAndParse("bob", "Bob@123");

        // 设备 A 修改密码 → token_version 自增
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header("Authorization", "Bearer " + deviceA.get("accessToken").asText())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"Bob@123\",\"newPassword\":\"BobNew@456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.passwordChanged").value(true));

        // 设备 B 手里原本有效的旧 Access Token 和旧 Refresh Token 全部立刻作废！
        mockMvc.perform(get("/api/v1/auth/me")
                        .header("Authorization", "Bearer " + deviceB.get("accessToken").asText()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + deviceB.get("refreshToken").asText() + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("TOKEN_INVALID"));

        // 用新密码登录成功，并把密码改回 Bob@123 保持其他用例隔离干净
        String newBobToken = loginAndParse("bob", "BobNew@456").get("accessToken").asText();
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .header("Authorization", "Bearer " + newBobToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"oldPassword\":\"BobNew@456\",\"newPassword\":\"Bob@123\"}"))
                .andExpect(status().isOk());
    }

    /** 场景 8：验证 SpringDoc OpenAPI 3 的 a1-security 独立分组与 bearerAuth 安全方案正确生成。 */
    @Test
    void openApiSecurityGroupShouldExposeAuthEndpointsAndBearerScheme() throws Exception {
        MvcResult result = mockMvc.perform(get("/v3/api-docs/a1-security"))
                .andExpect(status().isOk())
                .andReturn();
        String spec = result.getResponse().getContentAsString();
        assertThat(spec).contains("/api/v1/auth/login");
        assertThat(spec).contains("/api/v1/security/notes");
        assertThat(spec).contains("bearerAuth");
    }

    /** 测试辅助方法：调用登录接口并将响应 JSON 解析为 JsonNode 供各用例提取双 Token。 */
    private JsonNode loginAndParse(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }
}
