package com.aiexplorer.researchagent.application.service.l1Tag;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aiexplorer.researchagent.api.request.l1Tag.CreateTagRequestDto;
import com.aiexplorer.researchagent.api.request.l1Tag.UpdateTagRequestDto;
import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;
import com.aiexplorer.researchagent.shared.exception.TagNameDuplicateException;
import com.aiexplorer.researchagent.shared.exception.TagNotFoundException;

/**
 * 标签应用服务（L2：分层重构 + 事务边界）。
 *
 * <p><b>层级职责</b>：Controller 只做参数绑定；本层负责"业务规则 + 事务 + 转换"；
 * 持久化交给 {@link TagRepository}（接口，不直接依赖 MyBatis 的 TagMapper）。</p>
 *
 * <p><b>业务规则</b>：</p>
 * <ul>
 *   <li>创建：重名检测（先查后插；L4 会用数据库唯一索引兜底并发窗口）；状态默认 ACTIVE；</li>
 *   <li>查询/更新/删除：不存在 → {@link TagNotFoundException}（→404）；</li>
 *   <li>更新：部分更新（null 字段不动），改名时校验重名（→409）。</li>
 * </ul>
 *
 * <p><b>事务边界（L2 核心）</b>：</p>
 * <ul>
 *   <li>写方法（create/update/delete）：{@code @Transactional}——默认传播 REQUIRED
 *       （有事务就加入，没有就新建）；默认只对 RuntimeException 回滚（本域业务异常都是 RuntimeException）；</li>
 *   <li>读方法（get/list）：{@code @Transactional(readOnly = true)}——语义声明 + 只读连接优化。</li>
 * </ul>
 *
 * <p><b>三个事务失效坑（L2 实验验证过，代码里不要踩）</b>：</p>
 * <ol>
 *   <li><b>self-invocation</b>：本类内部 {@code this.xxx()} 调用带 @Transactional 的方法 → 不经过代理 → 事务不生效；</li>
 *   <li><b>private 方法</b>：@Transactional 加在 private 方法上完全无效（代理拦不到 private）；</li>
 *   <li><b>异常被吞</b>：try-catch 捕获异常后不抛出 → Spring 看不到异常 → 不回滚。</li>
 * </ol>
 */
@Service
public class TagService {

    /** 持久化接口（依赖倒置：不依赖 MyBatis 的 TagMapper）。 */
    private final TagRepository tagRepository;

    /** PO → VO 转换器（L2 从本类抽离）。 */
    private final TagConverter tagConverter;

    public TagService(TagRepository tagRepository, TagConverter tagConverter) {
        this.tagRepository = tagRepository;
        this.tagConverter = tagConverter;
    }

    /**
     * 创建标签（写事务）。
     *
     * <p>为什么需要事务：查重（SELECT）+ 插入（INSERT）是两步，必须在同一事务里；
     * 否则并发下"两个请求都没查到"会同时插入（L4 会用唯一索引兜底）。</p>
     *
     * @throws TagNameDuplicateException 名称已存在（→409）
     */
    @Transactional
    public TagVo createTag(CreateTagRequestDto dto) {
        if (tagRepository.findByName(dto.getName()) != null) {
            throw new TagNameDuplicateException(dto.getName());
        }
        OffsetDateTime now = OffsetDateTime.now();
        TagEntity entity = new TagEntity();
        entity.setId(UUID.randomUUID());
        entity.setName(dto.getName());
        entity.setDescription(dto.getDescription());
        entity.setStatus(TagStatus.ACTIVE.name());
        entity.setCreateTime(now);
        entity.setUpdateTime(now);
        tagRepository.insert(entity);
        return tagConverter.toVo(entity);
    }

    /**
     * 按 id 查询（只读事务）。
     *
     * @throws TagNotFoundException 不存在（→404）
     */
    @Transactional(readOnly = true)
    public TagVo getTagById(UUID id) {
        return tagConverter.toVo(requireExisting(id));
    }

    /** 按名称查询（内部使用；不存在返回 null，不抛异常）。 */
    @Transactional(readOnly = true)
    public TagVo getTagByName(String name) {
        TagEntity entity = tagRepository.findByName(name);
        return entity == null ? null : tagConverter.toVo(entity);
    }

    /** 全量列表（只读事务；排序由 SQL 决定：创建时间倒序）。 */
    @Transactional(readOnly = true)
    public List<TagVo> listTags() {
        return tagRepository.findAll().stream().map(tagConverter::toVo).toList();
    }

    /**
     * 更新标签（写事务，部分更新）。
     *
     * <p>null 字段表示"不修改"；改名时校验重名。</p>
     *
     * @throws TagNotFoundException      不存在（→404）
     * @throws TagNameDuplicateException 新名称已存在（→409）
     */
    @Transactional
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
        entity.setUpdateTime(OffsetDateTime.now());
        tagRepository.update(entity);
        return tagConverter.toVo(entity);
    }

    /**
     * 删除标签（写事务）。
     *
     * @throws TagNotFoundException 不存在（→404）
     */
    @Transactional
    public void deleteTag(UUID id) {
        requireExisting(id);
        tagRepository.deleteById(id);
    }

    /**
     * 统一"取不到就 404"，避免每个方法重复 if。
     *
     * <p>注意：本方法是 private，即使加 @Transactional 也不会生效（事务失效坑 #2）；
     * 它被 public 方法调用时，已经处在那些方法的代理事务里（这正是我们想要的）。</p>
     */
    private TagEntity requireExisting(UUID id) {
        TagEntity entity = tagRepository.findById(id);
        if (entity == null) {
            throw new TagNotFoundException(id);
        }
        return entity;
    }
}
