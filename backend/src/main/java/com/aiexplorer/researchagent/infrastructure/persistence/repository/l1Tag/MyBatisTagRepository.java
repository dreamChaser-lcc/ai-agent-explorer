package com.aiexplorer.researchagent.infrastructure.persistence.repository.l1Tag;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Repository;

import com.aiexplorer.researchagent.application.service.l1Tag.TagRepository;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.l1Tag.TagMapper;

/**
 * 标签仓储的 MyBatis 实现（L2 分层重构）。
 *
 * <p><b>职责</b>：把 {@link TagRepository} 的"领域语义"翻译成 {@link TagMapper} 的 SQL 操作。
 * 这是<b>唯一</b>知道"底层是 MyBatis"的类——Service 完全不知道。</p>
 *
 * <p><b>为什么用 {@code @Repository} 而不是 {@code @Component}：</b></p>
 * <ul>
 *   <li>语义化：Spring 推荐在持久层组件上用 {@code @Repository}；</li>
 *   <li>异常翻译：会把数据库异常翻译成 Spring 的 {@code DataAccessException}，
 *       配合项目全局异常处理返回统一的 DATA_ACCESS_ERROR。</li>
 * </ul>
 *
 * <p><b>注意方法名映射</b>：Repository 叫 {@code findXxx}，Mapper 叫 {@code selectXxx}——
 * 这是刻意的"语义分层"，不要为了省事把 Mapper 的方法名直接搬过来。</p>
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
    public void update(TagEntity entity) {
        tagMapper.update(entity);
    }

    @Override
    public void deleteById(UUID id) {
        tagMapper.deleteById(id);
    }
}
