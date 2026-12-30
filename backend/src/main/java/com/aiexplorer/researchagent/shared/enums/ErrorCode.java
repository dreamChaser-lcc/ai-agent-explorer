package com.aiexplorer.researchagent.shared.enums;

import org.springframework.http.HttpStatus;

/**
 * 统一错误码表（T4 规范落地：错误码枚举化）。
 *
 * <p>设计三要素：</p>
 * <ul>
 *   <li>{@code code}：对外契约字符串——<b>保持不变</b>（前端已按这些值判断，改名 = 破坏契约）</li>
 *   <li>{@code message}：默认人类可读消息（可被具体 handler 覆盖为更精确的上下文）</li>
 *   <li>{@code httpStatus}：与之匹配的 HTTP 状态码（集中在此映射，handler 不再各自散写）</li>
 * </ul>
 *
 * <p>为什么要有这张表（对照散落字符串的痛点）：</p>
 * <pre>
 * 之前：ApiError.of("TASK_NOT_FOUND", ...) —— 字符串散落 11 处
 *   · 拼写错误编译期查不出（"TASK_NOT_FOND" 只有运行时才炸）
 *   · 没有一处能看全"项目到底有哪些错误码"
 *   · HTTP 状态码在 handler 里各自与 code 配对，容易配错
 *
 * 现在：ErrorCode.TASK_NOT_FOUND -> code/message/httpStatus 三合一
 *   · 编译期有类型保障（写错枚举常量直接编译失败）
 *   · 一张表看全（本类就是错误码清单）
 *   · 状态码与语义绑定（TASK_NOT_FOUND 天生 404）
 * </pre>
 *
 * <p>渐进式迁移约定（与 T1 Lombok 的决策一致）：现有 String 版 {@code ApiError.of}
 * 保留兼容；新写/迭代的 handler 优先用 {@code ApiError.of(ErrorCode)}。</p>
 */
public enum ErrorCode {

    /* ---------- 参数与请求（4xx 客户端错误） ---------- */

    /** 参数校验失败（Bean Validation，含字段级明细）。 */
    VALIDATION_ERROR("VALIDATION_ERROR", "请求参数校验失败", HttpStatus.BAD_REQUEST),

    /** 参数非法（非校验注解能覆盖的业务规则，如枚举值越界）。 */
    INVALID_PARAMETER("INVALID_PARAMETER", "请求参数非法", HttpStatus.BAD_REQUEST),

    /** 报文格式错误（JSON 解析失败、类型不匹配）。 */
    MALFORMED_REQUEST("MALFORMED_REQUEST", "请求报文格式错误", HttpStatus.BAD_REQUEST),

    /** 请求方法不支持（如对只读接口发 POST）。 */
    METHOD_NOT_ALLOWED("METHOD_NOT_ALLOWED", "请求方法不支持", HttpStatus.METHOD_NOT_ALLOWED),

    /** 媒体类型不支持（Content-Type 不是 JSON）。 */
    UNSUPPORTED_MEDIA_TYPE("UNSUPPORTED_MEDIA_TYPE", "不支持的媒体类型", HttpStatus.UNSUPPORTED_MEDIA_TYPE),

    /* ---------- 资源与状态 ---------- */

    /** 通用 404（路径不存在、资源不存在）。 */
    NOT_FOUND("NOT_FOUND", "资源不存在", HttpStatus.NOT_FOUND),

    /** 任务不存在（业务级 404，前端可提示"任务已删除"）。 */
    TASK_NOT_FOUND("TASK_NOT_FOUND", "任务不存在", HttpStatus.NOT_FOUND),

    /** 业务状态非法（如对已完成的报告请求确认）。 */
    INVALID_STATE("INVALID_STATE", "当前状态不允许此操作", HttpStatus.CONFLICT),

    /** 并发冲突（乐观锁/分布式锁，前端提示"请刷新重试"）。 */
    CONCURRENT_CONFLICT("CONCURRENT_CONFLICT", "数据已被其他人修改，请刷新重试", HttpStatus.CONFLICT),

    /** 幂等请求正在处理中（L4：同 Idempotency-Key 并发重放）。 */
    IDEMPOTENCY_IN_PROGRESS("IDEMPOTENCY_IN_PROGRESS", "相同幂等键的请求正在处理中，请稍后重试", HttpStatus.CONFLICT),

    /** 幂等键与请求指纹不匹配（L4：同 Idempotency-Key 不同请求体）。 */
    IDEMPOTENCY_KEY_MISMATCH("IDEMPOTENCY_KEY_MISMATCH", "幂等键已被其他请求参数占用", HttpStatus.UNPROCESSABLE_ENTITY),

    /** 短时间重复提交（L4：AOP 无感防重拦截，无需前端传幂等键）。 */
    REPEAT_SUBMIT("REPEAT_SUBMIT", "请勿重复提交，请稍后再试", HttpStatus.TOO_MANY_REQUESTS),

    /* ---------- 数据与系统 ---------- */

    /** 数据访问失败（@Repository 翻译后的 Spring DAO 异常，见 J4 课）。 */
    DATA_ACCESS_ERROR("DATA_ACCESS_ERROR", "数据访问失败", HttpStatus.BAD_REQUEST),

    /** 标签不存在（L1 标签域）。 */
    TAG_NOT_FOUND("TAG_NOT_FOUND", "标签不存在", HttpStatus.NOT_FOUND),

    /** 标签名重复（L1 标签域）。 */
    TAG_NAME_DUPLICATE("TAG_NAME_DUPLICATE", "标签名已存在", HttpStatus.CONFLICT),

    /** 标签已绑定到该任务（L3 多对多重复打标签）。 */
    TAG_ALREADY_BOUND("TAG_ALREADY_BOUND", "标签已绑定到该任务", HttpStatus.CONFLICT),

    /* ---------- 安全认证与鉴权（A1 高级后端进阶） ---------- */

    /** 未登录或 Access Token 缺失/失效（HTTP 401）。 */
    UNAUTHORIZED("UNAUTHORIZED", "未登录或令牌已失效，请重新登录", HttpStatus.UNAUTHORIZED),

    /** 用户名或密码错误（HTTP 401，故意不区分"用户不存在"和"密码错误"以防账号枚举攻击）。 */
    INVALID_CREDENTIALS("INVALID_CREDENTIALS", "用户名或密码错误", HttpStatus.UNAUTHORIZED),

    /** 令牌非法、签名被篡改、已过期或已被主动吊销（HTTP 401）。 */
    TOKEN_INVALID("TOKEN_INVALID", "令牌无效或已过期", HttpStatus.UNAUTHORIZED),

    /** 已登录但权限不足，或试图水平越权访问他人资源（HTTP 403）。 */
    FORBIDDEN("FORBIDDEN", "无权访问该资源", HttpStatus.FORBIDDEN),

    /** 机密笔记不存在（A1 安全演示域，HTTP 404）。 */
    NOTE_NOT_FOUND("NOTE_NOT_FOUND", "笔记不存在", HttpStatus.NOT_FOUND),

    /* ---------- AI Agent 生产治理与安全防线（A9 高级后端进阶） ---------- */

    /** 检测到 Prompt 注入/越狱攻击意图（HTTP 400）。 */
    PROMPT_INJECTION_DETECTED("PROMPT_INJECTION_DETECTED", "检测到疑似 Prompt 注入攻击，请求已拦截", HttpStatus.BAD_REQUEST),

    /** 试图调用未在沙箱白名单授权的危险 Tool（HTTP 403）。 */
    TOOL_NOT_ALLOWED("TOOL_NOT_ALLOWED", "请求调用的工具不在允许白名单内，已拒绝执行", HttpStatus.FORBIDDEN),

    /** 用户/租户 AI Token 周期配额已超限（HTTP 429）。 */
    TOKEN_QUOTA_EXCEEDED("TOKEN_QUOTA_EXCEEDED", "AI Token 配额已用尽，请稍后再试", HttpStatus.TOO_MANY_REQUESTS),

    /** 未预期异常（兜底 500）。 */
    INTERNAL_ERROR("INTERNAL_ERROR", "服务器内部错误", HttpStatus.INTERNAL_SERVER_ERROR);

    private final String code;
    private final String message;
    private final HttpStatus httpStatus;

    ErrorCode(String code, String message, HttpStatus httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }

    public String code() {
        return code;
    }

    public String message() {
        return message;
    }

    public HttpStatus httpStatus() {
        return httpStatus;
    }

    /**
     * 按对外 code 反查枚举（供测试/前端对齐用）。
     *
     * @throws IllegalArgumentException 未知 code（说明调用方传了表外的值）
     */
    public static ErrorCode fromCode(String code) {
        for (ErrorCode value : values()) {
            if (value.code.equals(code)) {
                return value;
            }
        }
        throw new IllegalArgumentException("未知错误码: " + code);
    }
}

