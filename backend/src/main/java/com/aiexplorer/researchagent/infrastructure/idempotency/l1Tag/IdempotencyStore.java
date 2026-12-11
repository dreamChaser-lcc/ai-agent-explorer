package com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag;

import java.time.Duration;
import java.time.OffsetDateTime;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.IdempotencyRecordEntity;

/**
 * 幂等记录存储抽象（L4 策略接口）。
 *
 * <p><b>为什么抽这一层：</b></p>
 * <ul>
 *   <li><b>方案二（默认兜底）</b>：{@code DatabaseIdempotencyStore}（独立幂等表，强一致持久化、零外部依赖）；</li>
 *   <li><b>方案三（Redis）</b>：{@code RedisIdempotencyStore}（{@code SET NX EX}，高吞吐、TTL 自动过期）；</li>
 *   <li><b>方案三（Redisson）</b>：{@code RedissonIdempotencyStore}（{@code RBucket.setIfAbsent}，适合已接入 Redisson 的项目）。</li>
 * </ul>
 *
 * <p>通过 {@code app.idempotency.mode=db | redis | redisson} 配合配置类条件装配，
 * {@link IdempotencyService} 无需修改任何业务代码即可切换底层存储。</p>
 */
public interface IdempotencyStore {

    /**
     * 原子抢占 {@code IN_PROGRESS} 占位。
     *
     * @param record 占位记录（包含 key、指纹、状态、过期时间）
     * @param ttl    占位有效期（Redis/Redisson 用于设置 TTL）
     * @return {@code true} 抢占成功；{@code false} 该幂等键已存在
     */
    boolean tryAcquire(IdempotencyRecordEntity record, Duration ttl);

    /**
     * 按幂等键查询记录；不存在或已过期返回 {@code null}。
     */
    IdempotencyRecordEntity findByKey(String idemKey);

    /**
     * 标记为 {@code COMPLETED} 并写入 HTTP 状态码与响应快照 JSON。
     */
    void markCompleted(String idemKey, int responseStatus, String responseBody, Duration ttl);

    /**
     * 删除指定幂等键（用于业务异常释放占位、或清理过期/僵尸记录）。
     */
    void deleteByKey(String idemKey);

    /**
     * 清理早于 {@code now} 的过期记录（数据库实现执行 DELETE；Redis/Redisson 靠 TTL 自动淘汰返回 0）。
     */
    int deleteExpired(OffsetDateTime now);
}
