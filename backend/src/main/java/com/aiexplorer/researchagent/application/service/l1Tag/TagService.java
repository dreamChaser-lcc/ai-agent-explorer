package com.aiexplorer.researchagent.application.service.l1Tag;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aiexplorer.researchagent.api.request.l1Tag.CreateTagRequestDto;
import com.aiexplorer.researchagent.api.request.l1Tag.ListTagRequestDto;
import com.aiexplorer.researchagent.api.request.l1Tag.UpdateTagRequestDto;
import com.aiexplorer.researchagent.api.response.PageResponse;
import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.aiexplorer.researchagent.infrastructure.cache.l1Tag.TagCacheConfiguration;
import com.aiexplorer.researchagent.infrastructure.messaging.l1Tag.TagChangedEvent;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;
import com.aiexplorer.researchagent.shared.exception.ConcurrentUpdateException;
import com.aiexplorer.researchagent.shared.exception.TagNameDuplicateException;
import com.aiexplorer.researchagent.shared.exception.TagNotFoundException;

/**
 * 标签应用服务（L2：分层重构 + 事务边界；L3：分页/排序/筛选）。
 *
 * <p><b>层级职责</b>：Controller 只做参数绑定；本层负责"业务规则 + 事务 + 转换"；
 * 持久化交给 {@link TagRepository}（接口，不直接依赖 MyBatis）。</p>
 *
 * <p><b>事务边界</b>：写方法 {@code @Transactional}（传播 REQUIRED、RuntimeException 回滚）；
 * 读方法 {@code @Transactional(readOnly = true)}。</p>
 *
 * <p><b>三个事务失效坑（L2 实验验证）</b>：self-invocation / private 方法 / 异常被吞。</p>
 */
@Service
public class TagService {

    /** 持久化接口（依赖倒置）。 */
    private final TagRepository tagRepository;

    /** PO → VO 转换器。 */
    private final TagConverter tagConverter;

    /** L6：Spring 领域事件发布器（由 TagEventOutboxBridge 在事务 AFTER_COMMIT 后转投 Kafka/本地总线）。 */
    private final ApplicationEventPublisher eventPublisher;

    public TagService(TagRepository tagRepository,
                      TagConverter tagConverter,
                      ApplicationEventPublisher eventPublisher) {
        this.tagRepository = tagRepository;
        this.tagConverter = tagConverter;
        this.eventPublisher = eventPublisher;
    }

    /**
     * 创建标签（写事务；L4：先查后插 + 唯一约束兜底；L5：清除可能残留的 byName 空值缓存）。
     *
     * <p>为什么创建标签也要 {@code @CacheEvict(l1TagByName)}：
     * {@link #getTagByName(String)} 为了防缓存穿透缓存了 {@code null}；
     * 若之前有人查过这个不存在的标签名，创建成功后必须清掉那条空值占位，否则后续按名查还会读到 {@code null}。</p>
     *
     * @throws TagNameDuplicateException 名称已存在（→409）
     */
    @Transactional
    @CacheEvict(cacheNames = TagCacheConfiguration.CACHE_TAG_BY_NAME, key = "#dto.name")
    public TagVo createTag(CreateTagRequestDto dto) {
        // 1. 正常路径提前拦截（友好报错，避免白白触发数据库唯一索引冲突）
        TagEntity existingTag = tagRepository.findByName(dto.getName());
        if (existingTag != null) {
            throw new TagNameDuplicateException(dto.getName());
        }
        OffsetDateTime now = OffsetDateTime.now();
        TagEntity entity = new TagEntity();
        entity.setId(UUID.randomUUID());
        entity.setName(dto.getName());
        entity.setDescription(dto.getDescription());
        entity.setStatus(TagStatus.ACTIVE.name());
        // 乐观锁初始版本号从 0 开始
        entity.setVersion(0);
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        try {
            tagRepository.insert(entity);
        } catch (DuplicateKeyException e) {
            // 2. 并发窗口兜底：两个请求同时通过了上面的 findByName 检查，
            // 数据库唯一索引 idx_l1_tag_name 会拦截第二个 insert 并抛 DuplicateKeyException，
            // 此处转成业务 409 异常，绝不让全局兜底返回 500。
            throw new TagNameDuplicateException(dto.getName());
        }
        // L6：发布 CREATED 领域事件（挂在当前事务上，只有事务 COMMIT 后才真正发往 MQ）
        eventPublisher.publishEvent(TagChangedEvent.of(
                TagChangedEvent.TYPE_CREATED, entity.getId(), entity.getName(), entity.getVersion()));
        return tagConverter.toVo(entity);
    }

    /**
     * 按 id 查询（只读事务；L5：接入 @Cacheable 读缓存 + sync = true 单机防击穿）。
     *
     * <p>参数说明：</p>
     * <ul>
     *   <li>{@code cacheNames = l1TagById}：缓存空间名；</li>
     *   <li>{@code key = "#id"}：SpEL 表达式，取形参 id 作为缓存 key（★ 千万别漏 # 号）；</li>
     *   <li>{@code sync = true}：缓存未命中时同一 key 只放行一个线程回源查库，其余线程等待并复用缓存，防止缓存击穿。</li>
     * </ul>
     *
     * @throws TagNotFoundException 不存在（→404，异常不会被 @Cacheable 缓存）
     */
    @Transactional(readOnly = true)
    @Cacheable(cacheNames = TagCacheConfiguration.CACHE_TAG_BY_ID, key = "#id", sync = true)
    public TagVo getTagById(UUID id) {
        return tagConverter.toVo(requireExisting(id));
    }

    /**
     * 按名称查询（内部使用；不存在返回 null，不抛异常；L5：空值缓存防穿透）。
     *
     * <p>★ 刻意不写 {@code unless = "#result == null"}：当查询不存在的标签名时，
     * Spring Cache 会把 {@code null} 也写入缓存占位，后续相同查询直接命中空值缓存不再打库。</p>
     *
     * <p>★ 刻意不加 {@code sync = true}：Spring Data Redis 3.5 的 {@code sync=true} 路径在查库前就调用
     * {@code TtlFunction(key, null)}，无法区分空值（60s 短 TTL）与正常值（10~12m 抖动 TTL）；
     * 不加 {@code sync=true} 会走 {@code put(key, value)}，框架会把真实返回值传给 {@code TtlFunction}。</p>
     */
    @Transactional(readOnly = true)
    @Cacheable(cacheNames = TagCacheConfiguration.CACHE_TAG_BY_NAME, key = "#name")
    public TagVo getTagByName(String name) {
        TagEntity entity = tagRepository.findByName(name);
        return entity == null ? null : tagConverter.toVo(entity);
    }

    /**
     * 分页列表（L3：分页 + 排序白名单 + 多条件筛选，只读事务）。
     *
     * <p><b>关键点</b>：</p>
     * <ul>
     *   <li>pageNum 从 1 开始（前端习惯），转成 offset = (pageNum-1)*pageSize；</li>
     *   <li>PageResponse.page 用 0 起（项目通用壳的约定）→ 返回时 pageNum-1；</li>
     *   <li>排序字段用<b>白名单</b>映射成物理列名（防 SQL 注入）；</li>
     *   <li>count 与 list 必须同条件（否则 total 与数据不一致）。</li>
     * </ul>
     *
     * @throws IllegalArgumentException 排序字段/方向非法（→400 INVALID_PARAMETER）
     */
    @Transactional(readOnly = true)
    public PageResponse<TagVo> listTags(ListTagRequestDto query) {
        int pageNum = Math.max(query.getPageNum(), 1);
        int pageSize = Math.min(Math.max(query.getPageSize(), 1), 100);
        int offset = (pageNum - 1) * pageSize;

        String sortColumn = resolveSortColumn(query.getSort());
        String sortDir = resolveSortDir(query.getSort());

        long total = tagRepository.countBy(query.getStatus(), query.getKeyword());
        TagQuery pageQuery = new TagQuery(offset, pageSize, sortColumn, sortDir,
                query.getStatus(), query.getKeyword());
        List<TagEntity> rows = tagRepository.findByPage(pageQuery);

        List<TagVo> content = rows.stream().map(tagConverter::toVo).toList();
        int totalPages = (int) Math.ceil(total / (double) pageSize);
        return new PageResponse<TagVo>(content, pageNum - 1, pageSize, total, totalPages);
    }

    /**
     * 排序字段白名单：createTime → create_time、name → name、updateTime → update_time。
     *
     * <p>为什么不能直接把用户输入拼进 ORDER BY：SQL 注入。</p>
     */
    private String resolveSortColumn(String sort) {
        String field = sort == null ? "createTime" : sort.split(",")[0].trim();
        return switch (field) {
            case "createTime" -> "create_time";
            case "name" -> "name";
            case "updateTime" -> "update_time";
            default -> throw new IllegalArgumentException("sort 只支持 createTime / name / updateTime");
        };
    }

    /** 排序方向白名单：asc/desc（默认 desc）。 */
    private String resolveSortDir(String sort) {
        if (sort == null) {
            return "DESC";
        }
        String[] parts = sort.split(",");
        if (parts.length < 2) {
            return "DESC";
        }
        String dir = parts[1].trim().toUpperCase();
        if (!"ASC".equals(dir) && !"DESC".equals(dir)) {
            throw new IllegalArgumentException("sort 方向只支持 asc / desc");
        }
        return dir;
    }

    /**
     * 更新标签（写事务，部分更新 + L4 乐观锁 + L5 Cache-Aside 删缓存）：
     * 不存在 404；改名冲突 409；版本冲突 409。
     *
     * <p>L5 失效策略：方法成功返回后（先改 DB 再删缓存）同时清除 {@code l1TagById} 的当前 id
     * 与 {@code l1TagByName} 的全部缓存（防止改名后旧名缓存残留）。</p>
     *
     * @throws TagNotFoundException      不存在（→404）
     * @throws TagNameDuplicateException 新名称已存在（→409）
     * @throws ConcurrentUpdateException 乐观锁版本冲突（→409 CONCURRENT_CONFLICT）
     */
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = TagCacheConfiguration.CACHE_TAG_BY_ID, key = "#id"),
            @CacheEvict(cacheNames = TagCacheConfiguration.CACHE_TAG_BY_NAME, allEntries = true)
    })
    public TagVo updateTag(UUID id, UpdateTagRequestDto dto) {
        TagEntity entity = requireExisting(id);

        if (dto.getName() != null && !dto.getName().equals(entity.getName())) {
            if (tagRepository.findByName(dto.getName()) != null) {
                throw new TagNameDuplicateException(dto.getName());
            }
            entity.setName(dto.getName());
        }
        if (dto.getDescription() != null) {
            entity.setDescription(dto.getDescription());
        }
        if (dto.getStatus() != null) {
            entity.setStatus(dto.getStatus());
        }
        // 优先使用客户端传入的 version（严格乐观锁）；若未传则用本次查出的版本号兼容老客户端
        Integer expectedVersion = dto.getVersion() != null
                ? dto.getVersion()
                : (entity.getVersion() != null ? entity.getVersion() : 0);
        entity.setVersion(expectedVersion);
        entity.setUpdateTime(OffsetDateTime.now());

        int updatedRows;
        try {
            // SQL 带条件：WHERE id = #{id} AND version = #{version}，并将 version + 1
            updatedRows = tagRepository.update(entity);
        } catch (DuplicateKeyException e) {
            // 改名时若并发撞上另一条同名标签，同样将唯一索引冲突转为 409
            throw new TagNameDuplicateException(dto.getName());
        }
        if (updatedRows == 0) {
            // 影响行数为 0 说明在“查→改”窗口内已被其他请求先改过（version 已递增）
            throw new ConcurrentUpdateException(id, expectedVersion);
        }
        // 更新内存实体版本号，确保返回的 VO 与数据库最新 version 一致
        entity.setVersion(expectedVersion + 1);
        // L6：发布 UPDATED 领域事件（事务 COMMIT 后投递）
        eventPublisher.publishEvent(TagChangedEvent.of(
                TagChangedEvent.TYPE_UPDATED, entity.getId(), entity.getName(), entity.getVersion()));
        return tagConverter.toVo(entity);
    }

    /**
     * 删除标签（写事务 + L5 Cache-Aside 删缓存）：不存在抛 404。
     *
     * @throws TagNotFoundException 不存在（→404）
     */
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = TagCacheConfiguration.CACHE_TAG_BY_ID, key = "#id"),
            @CacheEvict(cacheNames = TagCacheConfiguration.CACHE_TAG_BY_NAME, allEntries = true)
    })
    public void deleteTag(UUID id) {
        TagEntity existing = requireExisting(id);
        tagRepository.deleteById(id);
        // L6：发布 DELETED 领域事件（事务 COMMIT 后投递）
        eventPublisher.publishEvent(TagChangedEvent.of(
                TagChangedEvent.TYPE_DELETED, existing.getId(), existing.getName(), existing.getVersion()));
    }

    /** 统一"取不到就 404"。 */
    private TagEntity requireExisting(UUID id) {
        TagEntity entity = tagRepository.findById(id);
        if (entity == null) {
            throw new TagNotFoundException(id);
        }
        return entity;
    }
}
