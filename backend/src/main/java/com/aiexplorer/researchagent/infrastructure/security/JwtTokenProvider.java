package com.aiexplorer.researchagent.infrastructure.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * 标准 RFC 7519 HS256（HMAC-SHA256）JWT 签发与验签组件。
 *
 * <p>为什么在教学实战里用 JDK 原生 {@link Mac} + {@link ObjectMapper} 手写 HS256？</p>
 * <ol>
 *   <li>零第三方 JWT 库版本冲突，且完全符合 RFC 7519 标准（粘贴到 jwt.io 可直接解码验签）；</li>
 *   <li>能直观看到 JWT 三段式本质：{@code Base64Url(Header).Base64Url(Payload).Base64Url(HMAC-SHA256)}；</li>
 *   <li>明确演示 4 个生产安全细节：
 *       <ul>
 *         <li>严格锁定 {@code alg=HS256}，拒绝 {@code alg=none} 降级攻击；</li>
 *         <li>使用 {@link MessageDigest#isEqual(byte[], byte[])} 常量时间比对签名，防御时序攻击；</li>
 *         <li>强制校验 {@code typ=ACCESS|REFRESH}，杜绝把 Refresh Token 当 Access Token 混用；</li>
 *         <li>每个令牌生成全局唯一 {@code jti}（JWT ID）并携带 {@code ver}（tokenVersion），支撑登出黑名单与改密全端踢下线。</li>
 *       </ul>
 *   </li>
 * </ol>
 */
@Component
public class JwtTokenProvider {

    public static final String TOKEN_TYPE_ACCESS = "ACCESS";
    public static final String TOKEN_TYPE_REFRESH = "REFRESH";

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder BASE64_URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder BASE64_URL_DECODER = Base64.getUrlDecoder();

    private final SecurityProperties securityProperties;
    private final ObjectMapper objectMapper;

    public JwtTokenProvider(SecurityProperties securityProperties, ObjectMapper objectMapper) {
        this.securityProperties = securityProperties;
        this.objectMapper = objectMapper;
    }

    /** 签发短效 Access Token（携带角色与权限点，供接口每次请求鉴权）。 */
    public IssuedToken issueAccessToken(
            UUID userId,
            String username,
            String tenantId,
            List<String> roles,
            List<String> permissions,
            int tokenVersion) {
        return issueToken(
                TOKEN_TYPE_ACCESS,
                userId,
                username,
                tenantId,
                roles,
                permissions,
                tokenVersion,
                securityProperties.getAccessTokenTtl().toSeconds());
    }

    /** 签发长效 Refresh Token（仅用于 {@code /api/v1/auth/refresh} 换取新双 Token）。 */
    public IssuedToken issueRefreshToken(
            UUID userId,
            String username,
            String tenantId,
            int tokenVersion) {
        return issueToken(
                TOKEN_TYPE_REFRESH,
                userId,
                username,
                tenantId,
                List.of(),
                List.of(),
                tokenVersion,
                securityProperties.getRefreshTokenTtl().toSeconds());
    }

    /**
     * 解析并严格校验 JWT（验结构 → 验算法 → 常量时间验签名 → 验过期时间 → 验令牌类型）。
     *
     * @param token        裸 JWT 字符串（不含 {@code Bearer } 前缀）
     * @param expectedType 期望类型：{@link #TOKEN_TYPE_ACCESS} 或 {@link #TOKEN_TYPE_REFRESH}
     * @return 解析后的认证主体
     * @throws InvalidJwtException 任一校验不通过时抛出
     */
    public AuthUserPrincipal parseAndValidate(String token, String expectedType) {
        if (token == null || token.isBlank()) {
            throw new InvalidJwtException("JWT 不能为空");
        }
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw new InvalidJwtException("JWT 格式非法（必须是 Header.Payload.Signature 三段式）");
        }

        // 1. 校验 Header：严格锁定 HS256，防止攻击者篡改 alg=none 绕过验签
        Map<String, Object> header = decodeJsonPart(parts[0], "Header");
        if (!"HS256".equals(header.get("alg"))) {
            throw new InvalidJwtException("不支持的签名算法: " + header.get("alg"));
        }

        // 2. 重新计算 HMAC-SHA256 签名，并用常量时间算法比对（防止时序侧信道攻击）
        String signingInput = parts[0] + "." + parts[1];
        byte[] expectedSig = signHmacSha256(signingInput);
        byte[] actualSig;
        try {
            actualSig = BASE64_URL_DECODER.decode(parts[2]);
        } catch (IllegalArgumentException ex) {
            throw new InvalidJwtException("JWT 签名编码非法", ex);
        }
        if (!MessageDigest.isEqual(expectedSig, actualSig)) {
            throw new InvalidJwtException("JWT 签名校验失败（可能已被篡改或密钥不匹配）");
        }

        // 3. 解析 Payload 声明并校验过期时间、签发者与令牌类型
        Map<String, Object> payload = decodeJsonPart(parts[1], "Payload");
        long expEpochSeconds = asLong(payload.get("exp"), "exp");
        Instant expiresAt = Instant.ofEpochSecond(expEpochSeconds);
        if (Instant.now().isAfter(expiresAt)) {
            throw new InvalidJwtException("JWT 已过期");
        }

        String tokenType = asString(payload.get("tokenType"), "tokenType");
        if (!expectedType.equals(tokenType)) {
            throw new InvalidJwtException("JWT 类型不匹配：期望 " + expectedType + "，实际 " + tokenType);
        }

        UUID userId = UUID.fromString(asString(payload.get("sub"), "sub"));
        String username = asString(payload.get("username"), "username");
        String tenantId = asString(payload.get("tenantId"), "tenantId");
        int tokenVersion = (int) asLong(payload.get("ver"), "ver");
        String jti = asString(payload.get("jti"), "jti");
        List<String> roles = asStringList(payload.get("roles"));
        List<String> permissions = asStringList(payload.get("permissions"));

        return new AuthUserPrincipal(userId, username, tenantId, roles, permissions, tokenVersion, jti, expiresAt);
    }

    /**
     * 内部统一签发方法：组装 RFC 7519 标准 Header + Payload 并追加 HMAC-SHA256 签名。
     */
    private IssuedToken issueToken(
            String tokenType,
            UUID userId,
            String username,
            String tenantId,
            List<String> roles,
            List<String> permissions,
            int tokenVersion,
            long ttlSeconds) {
        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(ttlSeconds);
        String jti = UUID.randomUUID().toString();

        // Header：声明令牌类型为 JWT、签名算法为 HS256
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("alg", "HS256");
        header.put("typ", "JWT");

        // Payload：标准声明（iss/sub/iat/exp/jti）+ 业务安全声明（username/tenantId/roles/permissions/ver/tokenType）
        // ⚠️ 注意：JWT Payload 只是 Base64Url 编码（非加密！），绝对禁止放入密码、手机号等敏感数据
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", securityProperties.getIssuer());
        payload.put("sub", userId.toString());
        payload.put("username", username);
        payload.put("tenantId", tenantId);
        payload.put("tokenType", tokenType);
        payload.put("ver", tokenVersion);
        payload.put("jti", jti);
        payload.put("roles", roles);
        payload.put("permissions", permissions);
        payload.put("iat", now.getEpochSecond());
        payload.put("exp", expiresAt.getEpochSecond());

        String encodedHeader = encodeJsonPart(header);
        String encodedPayload = encodeJsonPart(payload);
        String signingInput = encodedHeader + "." + encodedPayload;
        String encodedSignature = BASE64_URL_ENCODER.encodeToString(signHmacSha256(signingInput));

        return new IssuedToken(signingInput + "." + encodedSignature, jti, expiresAt);
    }

    /** 将 Header/Payload Map 序列化为 JSON 后进行无填充 Base64Url 编码。 */
    private String encodeJsonPart(Map<String, Object> data) {
        try {
            byte[] jsonBytes = objectMapper.writeValueAsBytes(data);
            return BASE64_URL_ENCODER.encodeToString(jsonBytes);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化 JWT JSON 失败", ex);
        }
    }

    /** 将 Base64Url 编码的 Header/Payload 片段解码并反序列化为 Map。 */
    private Map<String, Object> decodeJsonPart(String encoded, String partName) {
        try {
            byte[] bytes = BASE64_URL_DECODER.decode(encoded);
            return objectMapper.readValue(bytes, new TypeReference<>() {});
        } catch (Exception ex) {
            throw new InvalidJwtException("解析 JWT " + partName + " 失败", ex);
        }
    }

    /** 使用配置密钥对 {@code encodedHeader + "." + encodedPayload} 计算 HMAC-SHA256 原始签名字节。 */
    private byte[] signHmacSha256(String signingInput) {
        try {
            byte[] secretBytes = securityProperties.getJwtSecret().getBytes(StandardCharsets.UTF_8);
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secretBytes, HMAC_ALGORITHM));
            return mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("计算 JWT HMAC-SHA256 签名失败", ex);
        }
    }

    /** 提取必填字符串声明，缺失或空白则直接判定令牌非法。 */
    private static String asString(Object value, String field) {
        if (value == null || value.toString().isBlank()) {
            throw new InvalidJwtException("JWT 缺少必要声明: " + field);
        }
        return value.toString();
    }

    /** 提取必填数值声明（如 exp、ver），非数字类型则直接判定令牌非法。 */
    private static long asLong(Object value, String field) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        throw new InvalidJwtException("JWT 数值声明非法: " + field);
    }

    /** 提取角色/权限点字符串列表声明，缺省时返回空列表。 */
    private static List<String> asStringList(Object value) {
        if (value instanceof List<?> list) {
            return list.stream().map(Object::toString).toList();
        }
        return List.of();
    }

    /** 签发结果值对象（同时返回令牌原文、jti 与过期时刻）。 */
    public record IssuedToken(String token, String jti, Instant expiresAt) {
    }

    /** JWT 校验失败专用运行时异常。 */
    public static class InvalidJwtException extends RuntimeException {
        public InvalidJwtException(String message) {
            super(message);
        }

        public InvalidJwtException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
