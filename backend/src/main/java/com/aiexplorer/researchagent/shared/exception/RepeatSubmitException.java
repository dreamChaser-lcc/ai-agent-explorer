package com.aiexplorer.researchagent.shared.exception;

/**
 * 短时间重复提交异常（L4：AOP 无感防重拦截）。
 *
 * <p>当同一调用方在防重时间窗口内连续提交相同参数的请求时抛出，
 * 由 {@code TagExceptionHandler} 捕获 → 返回 429 + {@code ErrorCode.REPEAT_SUBMIT}。</p>
 */
public class RepeatSubmitException extends RuntimeException {

    private final int windowSeconds;

    public RepeatSubmitException(int windowSeconds) {
        super("请勿在 " + windowSeconds + " 秒内重复提交相同请求");
        this.windowSeconds = windowSeconds;
    }

    public int getWindowSeconds() {
        return windowSeconds;
    }
}
