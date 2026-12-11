package com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.aiexplorer.researchagent.shared.exception.RepeatSubmitException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 无感防重切面（L4：拦截标注了 {@link PreventRepeatSubmit} 的接口）。
 *
 * <p><b>执行步骤</b>：</p>
 * <ol>
 *   <li>获取当前 HTTP 请求信息（调用方标识、HTTP 方法、请求路径）；</li>
 *   <li>过滤 Servlet 内置对象，把业务入参序列化为 JSON 并计算 SHA-256 指纹；</li>
 *   <li>尝试抢占 N 秒防重窗口（启用 Redis 时走 {@code SET NX EX}；lite/dev 无 Redis 时降级为内存 Map）；</li>
 *   <li>抢占失败 → 抛 {@link RepeatSubmitException}（429）；抢占成功 → 放行执行原方法，
 *       成功后<b>不提前删除</b>（靠窗口到期自动放行），异常时立即释放以便修正后重试。</li>
 * </ol>
 */
@Aspect     // 声明这是一个 Spring AOP 切面类（负责在目标方法前后织入通用拦截逻辑）
@Component  // 交给 Spring 容器管理，切面才会自动生效
public class PreventRepeatSubmitAspect {

    /** Redis 键前缀：与幂等表/分布式锁的键空间隔离，便于 redis-cli 按 repeat:tag:* 排查。 */
    private static final String KEY_PREFIX = "repeat:tag:";

    /** Jackson JSON 处理器：用于把方法入参转成 JSON 字符串来算请求指纹。 */
    private final ObjectMapper objectMapper;

    /**
     * 可选注入 StringRedisTemplate。
     * <p>为什么用 {@link ObjectProvider} 而不是直接注入 {@code StringRedisTemplate}：
     * 某些精简环境（如单测或排除 Redis 自动配置时）容器里可能没有 Redis Bean；
     * 用 ObjectProvider 可以避免启动报 NoSuchBeanDefinitionException，需要时再通过 getIfAvailable() 安全获取。</p>
     */
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;

    /** 是否启用 Redis 存防重窗口（true 走 Redis SET NX EX；false 走本机内存 Map 降级）。 */
    private final boolean useRedis;

    /** 无 Redis 环境下的单机防重表：key = 请求指纹，value = 窗口过期时间点（Instant 为精确时间戳）。 */
    private final Map<String, Instant> localWindow = new ConcurrentHashMap<>();

    public PreventRepeatSubmitAspect(
            ObjectMapper objectMapper,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider,
            // @Value("${key:默认值}") 从 application.yml 读取配置，未配置时使用冒号后的默认值
            @Value("${app.idempotency.mode:db}") String idempotencyMode,
            @Value("${app.cache.enabled:false}") boolean cacheEnabled) {
        this.objectMapper = objectMapper;
        this.redisTemplateProvider = redisTemplateProvider;
        // 仅在显式开启 Redis 模式或缓存开关时才访问 Redis，避免 lite 零依赖环境连 6379 报错
        this.useRedis = "redis".equalsIgnoreCase(idempotencyMode) || cacheEnabled;
    }

    /**
     * 环绕通知（@Around）：拦截所有标注了 {@link PreventRepeatSubmit} 的方法。
     *
     * <p>语法说明：{@code @annotation(preventRepeatSubmit)} 中的名字必须与方法形参名一致，
     * Spring AOP 会自动把方法上标注的注解实例注入到形参 {@code preventRepeatSubmit} 中，
     * 方便直接读取 {@code preventRepeatSubmit.seconds()}。</p>
     *
     * @param joinPoint           连接点对象，代表被拦截的原 Controller 方法（可获取入参、签名并放行执行）
     * @param preventRepeatSubmit 目标方法上标注的注解实例
     * @return 原 Controller 方法的返回值
     */
    @Around("@annotation(preventRepeatSubmit)")
    public Object around(ProceedingJoinPoint joinPoint, PreventRepeatSubmit preventRepeatSubmit) throws Throwable {
        // 防止误配成 0 或负数，最少防重 1 秒
        int windowSeconds = Math.max(preventRepeatSubmit.seconds(), 1);

        // 第 1 步：提取当前请求上下文（调用者 + HTTP 方法 + 路径）
        HttpServletRequest request = currentRequest();
        String caller = resolveCaller(request);
        String method = request != null ? request.getMethod() : "UNKNOWN";
        String path = request != null ? request.getRequestURI() : joinPoint.getSignature().toShortString();

        // 第 2 步：把 Controller 方法的业务入参序列化成 JSON，拼出唯一指纹（不同用户或不同参数互不干扰）
        String argsJson = serializeBusinessArgs(joinPoint.getArgs());
        String fingerprint = sha256(caller + "|" + method + "|" + path + "|" + argsJson);

        // 第 3 步：尝试抢占防重窗口（窗口期内只放行第一个请求，其余立刻拦截）
        if (!tryAcquireWindow(fingerprint, Duration.ofSeconds(windowSeconds))) {
            throw new RepeatSubmitException(windowSeconds);
        }

        // 第 4 步：放行执行真实 Controller 方法
        try {
            // joinPoint.proceed() = 继续执行被拦截的原方法（类似前端中间件里的 next()）
            return joinPoint.proceed();
            // ★ 关键：业务成功后【不删除】防重标记，让它在 windowSeconds 秒内持续拦截连点重试
        } catch (Throwable ex) {
            // 业务抛异常（如参数业务校验失败、重名冲突等）时立即释放防重标记，允许用户修正后立刻重试
            releaseWindow(fingerprint);
            throw ex;
        }
    }

    /**
     * 抢占防重时间窗口：优先走 Redis {@code SET NX EX}，无 Redis 时走内存 {@link ConcurrentHashMap}。
     *
     * @return {@code true} 抢占成功（首次提交，放行）；{@code false} 窗口期内已存在（重复提交，拦截）
     */
    private boolean tryAcquireWindow(String fingerprint, Duration window) {
        StringRedisTemplate redisTemplate = useRedis ? redisTemplateProvider.getIfAvailable() : null;
        if (redisTemplate != null) {
            // 对应 Redis 命令：SET repeat:tag:<fingerprint> "1" NX EX <windowSeconds>
            // NX = 键不存在才写入成功；EX = 到期自动删除
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(KEY_PREFIX + fingerprint, "1", window);
            return Boolean.TRUE.equals(acquired);
        }

        Instant now = Instant.now();
        // Lambda 表达式里不能修改外部普通 boolean 变量，因此用 AtomicBoolean 作为线程安全的结果容器
        AtomicBoolean acquired = new AtomicBoolean(false);
        // ConcurrentHashMap.compute 会对当前 key 加分段锁，保证“判断是否过期 + 写入新过期时间”两步原子完成
        localWindow.compute(fingerprint, (k, expireAt) -> {
            // 记录不存在，或上一次防重窗口已过期 → 允许本次提交，并写入新的过期时间点
            if (expireAt == null || expireAt.isBefore(now)) {
                acquired.set(true);
                return now.plus(window);
            }
            // 仍在防重窗口期内 → 保持原过期时间不变，acquired 维持 false（拦截）
            return expireAt;
        });
        return acquired.get();
    }

    /** 业务异常时主动删除防重标记（正常成功时不会调用此方法）。 */
    private void releaseWindow(String fingerprint) {
        StringRedisTemplate redisTemplate = useRedis ? redisTemplateProvider.getIfAvailable() : null;
        if (redisTemplate != null) {
            redisTemplate.delete(KEY_PREFIX + fingerprint);
        } else {
            localWindow.remove(fingerprint);
        }
    }

    /**
     * 从 Spring 的线程上下文（ThreadLocal）中取出当前正在处理的 HttpServletRequest。
     * <p>AOP 切面方法不像 Controller 那样直接接收 HttpServletRequest 参数，
     * 因此通过 {@link RequestContextHolder} 跨层获取当前线程绑定的请求对象。</p>
     *
     * <p><b>语法说明：{@code instanceof 类型 变量}（Java 16+ 模式匹配）</b></p>
     * <pre>
     * if (x instanceof ServletRequestAttributes attrs)
     *      └──────── 类型判断 ────────┘ └─┬─┘
     *                                    模式变量 = 判断成功时强转后的对象（作用域在 if 内）
     * </pre>
     * <p>等价的老写法：{@code if (x instanceof T) { T attrs = (T) x; ... }}（判断 + 强转两步）。</p>
     *
     * <p><b>attrs 的来源</b>：{@link RequestContextHolder} 的 <b>ThreadLocal</b>——
     * Spring MVC 在请求进入时写入、请求结束时清理；不是 Bean、不是方法参数、不是字段。</p>
     *
     * <p><b>注意</b>：只有处理 HTTP 请求的线程取得到；异步线程/线程池里
     * {@code getRequestAttributes()} 返回 null，本方法兜底返回 null。</p>
     */
    private HttpServletRequest currentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return attrs.getRequest();
        }
        return null;
    }

    /**
     * 识别调用方身份，避免 A 用户和 B 用户提交相同内容时互相拦截：
     * 优先读请求头 {@code X-User-Id}（实际项目可换成 JWT/Session 中的登录用户 ID），未传时退化为客户端 IP。
     */
    private String resolveCaller(HttpServletRequest request) {
        if (request == null) {
            return "anonymous";
        }
        String userId = request.getHeader("X-User-Id");
        if (userId != null && !userId.isBlank()) {
            return "user:" + userId.trim();
        }
        return "ip:" + request.getRemoteAddr();
    }

    /**
     * 把 Controller 方法入参转成 JSON 字符串（用于计算指纹）。
     * <p>必须过滤掉 HttpServletRequest / HttpServletResponse 等 Servlet 内置对象，
     * 否则 Jackson 序列化它们会因为循环引用或流不可读直接报错。</p>
     */
    private String serializeBusinessArgs(Object[] args) {
        if (args == null || args.length == 0) {
            return "[]";
        }
        List<Object> businessArgs = Arrays.stream(args)
                .filter(arg -> !(arg instanceof HttpServletRequest) && !(arg instanceof HttpServletResponse))
                .toList();
        try {
            return objectMapper.writeValueAsString(businessArgs);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("无感防重参数序列化失败", e);
        }
    }

    /** 计算 SHA-256 摘要并转成 64 位小写十六进制字符串，作为定长防重 Key（避免请求体过长导致 Redis Key 过大）。 */
    private String sha256(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }
}
