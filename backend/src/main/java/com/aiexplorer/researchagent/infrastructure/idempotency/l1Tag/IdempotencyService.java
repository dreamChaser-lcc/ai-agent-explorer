package com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.function.Supplier;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.IdempotencyRecordEntity;
import com.aiexplorer.researchagent.shared.exception.IdempotencyInProgressException;
import com.aiexplorer.researchagent.shared.exception.IdempotencyKeyMismatchException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 幂等键（Idempotency-Key）服务（L4）。
 *
 * <p><b>执行流程</b>：</p>
 * <ol>
 *   <li>未传 {@code Idempotency-Key} → 直接透传执行业务，兼容老客户端；</li>
 *   <li>计算请求指纹：{@code SHA-256(method + "|" + path + "|" + bodyJson)}；</li>
 *   <li>尝试插入 {@code IN_PROGRESS} 占位记录（主键唯一索引仲裁并发）；</li>
 *   <li>若主键冲突，查已有记录：
 *     <ul>
 *       <li>已过期 → 删除后重试占位；</li>
 *       <li>指纹不同 → 422（{@link IdempotencyKeyMismatchException}）；</li>
 *       <li>{@code COMPLETED} → 直接返回响应快照；</li>
 *       <li>{@code IN_PROGRESS} → 409（{@link IdempotencyInProgressException}）。</li>
 *     </ul>
 *   </li>
 *   <li>占位成功后执行业务：成功则更新为 {@code COMPLETED} + 响应快照；失败则删除占位以便重试。</li>
 * </ol>
 */
@Service
public class IdempotencyService {

    /** 幂等记录状态：请求正在处理中（占位态，尚未产生最终结果）。 */
    public static final String STATUS_IN_PROGRESS = "IN_PROGRESS";

    /** 幂等记录状态：请求已处理完成（已保存响应快照，后续重放直接复用）。 */
    public static final String STATUS_COMPLETED = "COMPLETED";

    /** 幂等键默认有效期（24 小时）：过期后同一 key 可被清理并重新使用。 */
    private static final Duration DEFAULT_TTL = Duration.ofHours(24);

    /** IN_PROGRESS 占位超时阈值（5 分钟）：超过该时间仍未完成视为前序进程崩溃，允许清理并重试。 */
    static final Duration IN_PROGRESS_TIMEOUT = Duration.ofMinutes(5);

    /** 幂等存储策略（默认数据库表，可通过 app.idempotency.mode 切换为 redis / redisson）。 */
    private final IdempotencyStore store;

    /**
     * Jackson 的 JSON 核心处理器（Spring Boot 自动装配并注册为单例 Bean）。
     *
     * <p><b>在本类中的两大作用</b>：</p>
     * <ol>
     *   <li><b>序列化（Java 对象 → JSON 字符串）</b>：把请求体 DTO 转成 JSON 用于计算 SHA-256 指纹；
     *       把业务返回结果转成 JSON 存进数据库的 {@code response_body} 字段；</li>
     *   <li><b>反序列化（JSON 字符串 → Java 对象）</b>：幂等重放时，把库里存的 JSON 快照还原回
     *       {@code TagVo} 或 {@code PageResponse<TagVo>} 等具体 Java 类型。</li>
     * </ol>
     */
    private final ObjectMapper objectMapper;

    public IdempotencyService(IdempotencyStore store, ObjectMapper objectMapper) {
        this.store = store;
        this.objectMapper = objectMapper;
    }

    /**
     * 在幂等保护下执行操作（普通非泛型返回类型便捷重载）。
     */
    public <T> T execute(String idempotencyKey,
                         String method,
                         String path,
                         Object requestBody,
                         HttpStatus successStatus,
                         Class<T> responseType,
                         Supplier<T> action) {
        return execute(
                idempotencyKey,
                method,
                path,
                requestBody,
                successStatus,
                // getTypeFactory().constructType(Class) 把普通 Class<?> 包装成 Jackson 统一的 JavaType
                objectMapper.getTypeFactory().constructType(responseType),
                action);
    }

    /**
     * 在幂等保护下执行操作（支持 {@link TypeReference}，保留泛型信息，如 {@code PageResponse<TagVo>}）。
     *
     * <p><b>为什么需要 {@code TypeReference<T>}（语法：{@code new TypeReference<PageResponse<TagVo>>() {}}）</b>：</p>
     * <p>Java 存在“泛型擦除”，运行时 {@code PageResponse.class} 里看不到里面的 {@code <TagVo>}；
     * 通过创建 {@code TypeReference} 的匿名子类（带末尾的 {@code {}}），Java 会在字节码里保留父类泛型参数，
     * Jackson 才能准确还原出嵌套泛型对象，而不会把内部元素反序列化成 {@code LinkedHashMap}。</p>
     */
    public <T> T execute(String idempotencyKey,
                         String method,
                         String path,
                         Object requestBody,
                         HttpStatus successStatus,
                         TypeReference<T> responseTypeRef,
                         Supplier<T> action) {
        return execute(
                idempotencyKey,
                method,
                path,
                requestBody,
                successStatus,
                // 把 TypeReference<?> 解析成包含完整泛型层次的 JavaType（例如 PageResponse<TagVo>）
                objectMapper.getTypeFactory().constructType(responseTypeRef),
                action);
    }

    /**
     * 在幂等保护下执行写操作的核心实现（使用 {@link JavaType} 保留完整类型/泛型信息）。
     *
     * <p><b>为什么不在这个方法上加 @Transactional：</b></p>
     * <p>如果外层包了一个大事务，{@code IN_PROGRESS} 占位记录在事务提交前对其他并发线程是不可见的
     * （或会引发长锁等待）。让每一步状态写入独立立即提交，并发请求才能第一时间感知到占位状态。</p>
     *
     * @param idempotencyKey 客户端传入的 {@code Idempotency-Key} 请求头（为空则跳过幂等）
     * @param method         HTTP 方法（如 {@code POST}），参与请求指纹计算
     * @param path           请求路径（如 {@code /api/tags}），参与请求指纹计算
     * @param requestBody    请求体 DTO，序列化后参与指纹计算
     * @param successStatus  业务成功时记录的 HTTP 状态码（如 {@code 201 CREATED} / {@code 200 OK}）
     * @param responseType   响应体反序列化类型（支持泛型）
     * @param action         实际业务动作（如 {@code () -> tagService.createTag(dto)}）
     * @return 首次执行结果或历史响应快照
     */
    private <T> T execute(String idempotencyKey,
                          String method,
                          String path,
                          Object requestBody,
                          HttpStatus successStatus,
                          JavaType responseType,
                          Supplier<T> action) {
        // 兼容未传幂等键的老客户端：直接透传执行业务，不写入幂等表
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return action.get();
        }

        String normalizedKey = idempotencyKey.trim();
        // 计算请求指纹，防止同一个 Idempotency-Key 被误用于不同的请求参数
        String fingerprint = computeFingerprint(method, path, requestBody);
        OffsetDateTime now = OffsetDateTime.now();

        // 尝试插入 IN_PROGRESS 占位记录；主键冲突说明已有同 key 记录（可能是并发或历史重放）
        if (!tryAcquire(normalizedKey, fingerprint, now)) {
            return handleExistingRecord(normalizedKey, fingerprint, now, successStatus, responseType, action);
        }

        // 抢占占位成功，执行真实业务并落盘最终状态
        return runAndFinalize(normalizedKey, successStatus, action);
    }

    /** 清理已过期的幂等记录（可由定时任务或运维接口触发）。 */
    public int purgeExpired() {
        return store.deleteExpired(OffsetDateTime.now());
    }

    /**
     * 处理已存在同幂等键的场景（并发冲突或历史重放）。
     */
    private <T> T handleExistingRecord(String key,
                                       String fingerprint,
                                       OffsetDateTime now,
                                       HttpStatus successStatus,
                                       JavaType responseType,
                                       Supplier<T> action) {
        IdempotencyRecordEntity existing = store.findByKey(key);
        if (existing == null) {
            // 极端并发窗口：前一个线程刚好失败删除了占位，当前线程尝试重新占位
            if (tryAcquire(key, fingerprint, now)) {
                return runAndFinalize(key, successStatus, action);
            }
            existing = store.findByKey(key);
        }
        /*
         * 极端竞态兜底（走到的概率极低，但必须处理）：
         *   ① repository.findByKey 第一次查不到（记录被删——比如上一个失败请求刚删除占位）
         *   ② tryAcquire 抢占位失败（说明此刻有别人插入了）
         *   ③ 再查还是查不到（别人插入后又删除，或读写竞态/主从延迟）
         * → 当前线程【既没占到位置、也找不到记录】，处于"不知道自己能不能执行"的状态。
         *
         * 为什么这里要抛异常、而不是执行业务：
         *   幂等的底线是"绝不重复执行业务"——没占到位置就执行，可能和另一个线程同时执行。
         *   抛异常 = 让客户端带同一个 key 稍后重试（下次大概率能占到位置）。
         *
         * 为什么复用 IdempotencyInProgressException：
         *   语义上最接近"当前不可执行，请稍后重试"；严格说是"竞态"而非"处理中"，
         *   如需更精确可换成专门的 IdempotencyRaceException（500 + retryable），此处保持兼容。
         */
        if (existing == null) {
            throw new IdempotencyInProgressException(key);
        }

        // 若旧记录已过期，清理后允许重新抢占并执行
        if (existing.getExpireTime() != null && existing.getExpireTime().isBefore(now)) {
            store.deleteByKey(key);
            if (tryAcquire(key, fingerprint, now)) {
                return runAndFinalize(key, successStatus, action);
            }
            // 清理过期记录后仍抢占失败 → 说明有并发请求同时清理/占位（竞态），同样走"稍后重试"兜底
            throw new IdempotencyInProgressException(key);
        }

        // 关键安全校验：同一个 Idempotency-Key 但请求参数不同 → 422 拒绝，防止参数被篡改或复用旧结果
        if (!fingerprint.equals(existing.getRequestFingerprint())) {
            throw new IdempotencyKeyMismatchException(key);
        }

        // 已完成 → 直接返回缓存的响应快照，不再重复执行业务
        if (STATUS_COMPLETED.equals(existing.getStatus())) {
            return deserialize(existing.getResponseBody(), responseType);
        }

        // 处于 IN_PROGRESS 但已超过超时阈值 → 视为前序进程崩溃（僵尸占位），清理后允许重新执行
        // 原理：正常请求应在 IN_PROGRESS_TIMEOUT（默认 5 分钟）内完成；
        //       超过说明进程崩溃/卡死，占位若不清理会让同 key 永远 409（用户被永久卡住）。
        //       这正是"幂等服务自身也要能自愈"的体现——超时即释放，宁可让客户端重试也不长时间占用。
        if (existing.getCreateTime() != null
                && existing.getCreateTime().plus(IN_PROGRESS_TIMEOUT).isBefore(now)) {
            store.deleteByKey(key);
            if (tryAcquire(key, fingerprint, now)) {
                return runAndFinalize(key, successStatus, action);
            }
        }

        // 仍处于有效期内的 IN_PROGRESS → 说明前一个请求正在执行中，返回 409 提示稍后重试
        throw new IdempotencyInProgressException(key);
    }

    /**
     * 执行业务逻辑并收敛幂等记录状态：
     * 成功则保存响应快照并标记 COMPLETED；失败则删除 IN_PROGRESS 占位，避免死锁/无法重试。
     */
    private <T> T runAndFinalize(String key, HttpStatus successStatus, Supplier<T> action) {
        try {
            T result = action.get();
            String json = serialize(result);
            store.markCompleted(key, successStatus.value(), json, DEFAULT_TTL);
            return result;
        } catch (RuntimeException | Error ex) {
            // 业务抛异常（如参数业务校验失败、重名 409 等）时释放占位，允许调用方修正后用同 key 重试
            store.deleteByKey(key);
            throw ex;
        }
    }

    /**
     * 尝试插入 IN_PROGRESS 占位记录（委托给底层 IdempotencyStore 原子抢占）。
     *
     * @return {@code true} 抢占成功；{@code false} 占位已存在
     */
    private boolean tryAcquire(String key, String fingerprint, OffsetDateTime now) {
        IdempotencyRecordEntity record = new IdempotencyRecordEntity();
        record.setIdemKey(key);
        record.setRequestFingerprint(fingerprint);
        record.setStatus(STATUS_IN_PROGRESS);
        record.setCreateTime(now);
        record.setExpireTime(now.plus(DEFAULT_TTL));
        return store.tryAcquire(record, DEFAULT_TTL);
    }

    /**
     * 计算请求指纹：{@code SHA-256(method + "|" + path + "|" + bodyJson)}。
     * 使用固定摘要算法，确保同一请求体每次计算结果完全一致。
     */
    public String computeFingerprint(String method, String path, Object requestBody) {
        String bodyJson = serialize(requestBody);
        String raw = method + "|" + path + "|" + bodyJson;
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 算法不可用", e);
        }
    }

    /**
     * 序列化：Java 对象 → JSON 字符串。
     *
     * <p>{@code objectMapper.writeValueAsString(obj)} 是 Jackson 最常用的序列化方法，
     * 会按字段/getter（或 record 组件）把对象转成标准 JSON 文本。</p>
     */
    private String serialize(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("幂等请求/响应序列化失败", e);
        }
    }

    /**
     * 反序列化：JSON 字符串 → 指定类型的 Java 对象。
     *
     * <p>{@code objectMapper.readValue(json, javaType)} 会把 JSON 文本解析并填充到目标类型实例中；
     * 这里传入 {@link JavaType}（而不是裸 {@code Class<T>}），所以无论是普通对象 {@code TagVo}
     * 还是带泛型的 {@code PageResponse<TagVo>} 都能准确还原。</p>
     */
    private <T> T deserialize(String json, JavaType responseType) {
        try {
            return objectMapper.readValue(json, responseType);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("幂等响应快照反序列化失败", e);
        }
    }
}
