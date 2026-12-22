package com.aiexplorer.researchagent.infrastructure.security;

import com.aiexplorer.researchagent.api.response.ApiError;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.security.SecUserEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.security.SecUserMapper;
import com.aiexplorer.researchagent.shared.enums.ErrorCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * JWT 无状态认证过滤器（继承 {@link OncePerRequestFilter}，保证每次请求只执行一次）。
 *
 * <p>在 Spring Security FilterChain 中的位置：挂在 {@code UsernamePasswordAuthenticationFilter} 之前。</p>
 *
 * <p>核心执行链路（5 步）：</p>
 * <ol>
 *   <li>读取请求头 {@code Authorization: Bearer <jwt>}；没带则直接放行（由后续授权规则决定是否 401）；</li>
 *   <li>调用 {@link JwtTokenProvider#parseAndValidate} 验结构、验算法、常量时间验签名、验过期、验 {@code ACCESS} 类型；</li>
 *   <li>查 {@link TokenRevocationStore} 黑名单（拦截已登出的旧 Access Token）；</li>
 *   <li>查数据库用户状态 {@code enabled} 与 {@code tokenVersion}（拦截被禁用账号或修改密码后作废的旧 Token）；</li>
 *   <li>构造 {@link UsernamePasswordAuthenticationToken} 塞入 {@link SecurityContextHolder}，供后续 {@code @PreAuthorize} 与 Controller 使用。</li>
 * </ol>
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtTokenProvider jwtTokenProvider;
    private final TokenRevocationStore tokenRevocationStore;
    private final SecUserMapper secUserMapper;
    private final ObjectMapper objectMapper;

    public JwtAuthenticationFilter(
            JwtTokenProvider jwtTokenProvider,
            TokenRevocationStore tokenRevocationStore,
            SecUserMapper secUserMapper,
            ObjectMapper objectMapper) {
        this.jwtTokenProvider = jwtTokenProvider;
        this.tokenRevocationStore = tokenRevocationStore;
        this.secUserMapper = secUserMapper;
        this.objectMapper = objectMapper;
    }

    /**
     * 每次 HTTP 请求进入 Servlet 过滤链时执行一次：提取 Bearer JWT → 验签 → 查黑名单与版本号 → 写入 SecurityContext。
     */
    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String authHeader = request.getHeader("Authorization");

        // 没带 Bearer 头：直接放行。如果目标接口需要认证，Spring Security 后续会触发 401 EntryPoint
        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            filterChain.doFilter(request, response);
            return;
        }

        String rawToken = authHeader.substring(BEARER_PREFIX.length()).trim();
        try {
            // 步骤 1：验签、验过期、验 ACCESS 类型
            AuthUserPrincipal principal = jwtTokenProvider.parseAndValidate(rawToken, JwtTokenProvider.TOKEN_TYPE_ACCESS);

            // 步骤 2：检查是否已被主动登出吊销（Redis / 内存黑名单）
            if (tokenRevocationStore.isRevoked(principal.jti())) {
                writeUnauthorized(response, request.getRequestURI(), "令牌已登出失效，请重新登录");
                return;
            }

            // 步骤 3：校验用户是否启用 & tokenVersion 是否匹配（修改密码或全局踢人后旧令牌立即作废）
            SecUserEntity user = secUserMapper.selectById(principal.userId());
            if (user == null || !user.isEnabled()) {
                writeUnauthorized(response, request.getRequestURI(), "账号不存在或已被禁用");
                return;
            }
            if (user.getTokenVersion() != principal.tokenVersion()) {
                writeUnauthorized(response, request.getRequestURI(), "凭证版本已失效（密码已修改或已被强制下线），请重新登录");
                return;
            }

            // 步骤 4：写入当前线程的 SecurityContext —— ★ Controller 参数 @AuthenticationPrincipal AuthUserPrincipal principal 的真正数据来源！
            //   ① new UsernamePasswordAuthenticationToken(第 1 个参数 principal, 凭证 credentials, 权限集合 authorities)：
            //      第 1 个参数放进去的正是 AuthUserPrincipal，后续 authentication.getPrincipal() 取出的就是它；
            //      第 3 个参数 principal.authorities() 则供后续 @PreAuthorize("hasRole(...) / hasAuthority(...)") 鉴权使用。
            UsernamePasswordAuthenticationToken authentication =
                    new UsernamePasswordAuthenticationToken(principal, null, principal.authorities());
            authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
            //   ② 存入 SecurityContextHolder（底层为 ThreadLocal，与当前请求线程绑定）：
            //      进入 Controller 时，Spring MVC 内置的 AuthenticationPrincipalArgumentResolver 看到 @AuthenticationPrincipal，
            //      就会自动执行 SecurityContextHolder.getContext().getAuthentication().getPrincipal() 并注入到方法参数中！
            //      （请求结束时，最外层 SecurityContextHolderFilter 会自动 clearContext()，避免线程池复用串用户。）
            SecurityContextHolder.getContext().setAuthentication(authentication);

            filterChain.doFilter(request, response);
        } catch (JwtTokenProvider.InvalidJwtException ex) {
            SecurityContextHolder.clearContext();
            writeUnauthorized(response, request.getRequestURI(), ex.getMessage());
        }
    }

    /**
     * 过滤器阶段校验失败（令牌篡改/过期/已登出/版本号失效）时，直接向响应写出统一 401 {@link ApiError} JSON。
     */
    private void writeUnauthorized(HttpServletResponse response, String path, String detailMessage) throws IOException {
        response.setStatus(ErrorCode.TOKEN_INVALID.httpStatus().value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        ApiError error = ApiError.of(ErrorCode.TOKEN_INVALID, detailMessage, path);
        objectMapper.writeValue(response.getWriter(), error);
    }
}
