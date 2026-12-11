package com.aiexplorer.researchagent.infrastructure.persistence.repository.l1Tag;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import com.aiexplorer.researchagent.application.service.l1Tag.TagQuery;
import com.aiexplorer.researchagent.application.service.l1Tag.TagRepository;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.l1Tag.TagMapper;

/**
 * 标签仓储的 MyBatis 实现（L2 分层重构；L3 加分页）。
 *
 * <p><b>职责</b>：把 {@link TagRepository} 的"领域语义"翻译成 {@link TagMapper} 的 SQL 操作。
 * 这是<b>唯一</b>知道"底层是 MyBatis"的类——Service 完全不知道。</p>
 *
 * <p><b>为什么用 {@code @Repository} 而不是 {@code @Component}：</b>语义化 + 异常翻译
 * （数据库异常 → Spring DataAccessException）。</p>
 *
 * <p><b>方法名映射</b>：Repository 叫 {@code findByPage/countBy}，Mapper 叫 {@code selectPage/countBy}
 * ——刻意的"语义分层"。</p>
 */
@Repository
public class MyBatisTagRepository implements TagRepository {

    private final TagMapper tagMapper;

    public MyBatisTagRepository(TagMapper tagMapper) {
        this.tagMapper = tagMapper;
    }

    @Override
    public void insert(TagEntity entity) {
        tagMapper.insert(entity);
    }

    @Override
    public TagEntity findById(UUID id) {
        return tagMapper.selectById(id);
    }

    @Override
    public TagEntity findByName(String name) {
        return tagMapper.selectByName(name);
    }

    @Override
    public List<TagEntity> findAll() {
        return tagMapper.selectAll();
    }

    @Override
    public List<TagEntity> findByPage(TagQuery query) {
        return tagMapper.selectPage(query);
    }

    @Override
    public long countBy(String status, String keyword) {
        return tagMapper.countBy(status, keyword);
    }

    @Override
    public int update(TagEntity entity) {
        return tagMapper.update(entity);
    }

    @Override
    public void deleteById(UUID id) {
        tagMapper.deleteById(id);
    }
}
