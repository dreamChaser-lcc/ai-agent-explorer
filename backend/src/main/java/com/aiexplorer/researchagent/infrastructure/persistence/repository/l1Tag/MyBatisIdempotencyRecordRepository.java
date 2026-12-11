package com.aiexplorer.researchagent.infrastructure.persistence.repository.l1Tag;

import java.time.OffsetDateTime;

import org.springframework.stereotype.Repository;

import com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag.IdempotencyRecordRepository;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.IdempotencyRecordEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.l1Tag.IdempotencyRecordMapper;

/**
 * 幂等记录仓储 MyBatis 实现（L4）。
 */
@Repository
public class MyBatisIdempotencyRecordRepository implements IdempotencyRecordRepository {

    private final IdempotencyRecordMapper mapper;

    public MyBatisIdempotencyRecordRepository(IdempotencyRecordMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public void insert(IdempotencyRecordEntity entity) {
        mapper.insert(entity);
    }

    @Override
    public IdempotencyRecordEntity findByKey(String idemKey) {
        return mapper.selectByKey(idemKey);
    }

    @Override
    public void markCompleted(String idemKey, int responseStatus, String responseBody) {
        mapper.markCompleted(idemKey, responseStatus, responseBody);
    }

    @Override
    public void deleteByKey(String idemKey) {
        mapper.deleteByKey(idemKey);
    }

    @Override
    public int deleteExpired(OffsetDateTime now) {
        return mapper.deleteExpired(now);
    }
}
