package com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 无感防重提交注解（L4：前端无需传 Idempotency-Key，后端通过 AOP 自动识别重复提交）。
 *
 * <p><b>适用场景</b>：普通表单/后台写接口防手抖连点。
 * 后端自动取「调用方标识 + HTTP 方法 + 路径 + 入参 JSON」计算 SHA-256 指纹，
 * 在 {@link #seconds()} 秒内拒绝同一调用方的相同请求（返回 429 {@code REPEAT_SUBMIT}）。</p>
 *
 * <p><b>与 Idempotency-Key 的区别</b>：本注解对前端完全透明，拦截时直接报 429，不返回历史响应快照；
 * 如需“弱网重试原样返回上次成功结果”（如支付/转账），请使用 {@code Idempotency-Key}。</p>
 */
@Target(ElementType.METHOD)           // 只能标注在方法上（通常加在 Controller 的写接口方法上）
@Retention(RetentionPolicy.RUNTIME)   // 保留到运行时：Spring AOP 需要在运行期通过反射读取这个注解及其 seconds 参数
@Documented                           // 生成 Javadoc 时保留该注解说明
public @interface PreventRepeatSubmit {

    /**
     * 防重时间窗口（单位：秒），默认 3 秒内禁止同一用户提交相同参数。
     * <p>使用示例：{@code @PreventRepeatSubmit(seconds = 5)}</p>
     */
    int seconds() default 3;
}
