package com.aiexplorer.researchagent.application.service.l1Tag;

import java.util.List;
import java.util.UUID;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;

/**
 * 标签仓储接口（L2 分层重构：<b>依赖倒置</b>）。
 *
 * <p><b>为什么在 Service 与 Mapper 之间加这一层：</b></p>
 * <ol>
 *   <li>依赖倒置：应用层依赖"接口"，不依赖 MyBatis 的 Mapper——换 ORM 只换实现；</li>
 *   <li>语义收敛：用领域语言（{@code findByName}）而不是 SQL 语言（{@code selectByName}）；</li>
 *   <li>可测性：Service 单测 mock 这个接口即可，不需要 Spring/数据库。</li>
 * </ol>
 *
 * <p><b>约定</b>：查不到返回 {@code null}（是否 404 由 Service 决定）；
 * 写操作不返回影响行数（失败由数据库异常暴露，L4 用唯一索引兜底重名）。</p>
 *
 * <p><b>实现类</b>：{@code infrastructure.persistence.repository.l1Tag.MyBatisTagRepository}。</p>
 *
 * <p>★ 注意：这里【不用】MyBatis 的 {@code @Param}，也不用 Spring Data 的 {@code @Param}——
 * 参数名由方法签名和实现类决定，接口层保持"纯领域语义"。</p>
 */
public interface TagRepository {

    /** 新增标签（主键已由 Service 生成）。 */
    void insert(TagEntity entity);

    /** 按主键查询；不存在返回 {@code null}。 */
    TagEntity findById(UUID id);

    /** 按名称精确查询（重名校验用）；不存在返回 {@code null}。 */
    TagEntity findByName(String name);

    /** 查询全部标签（按创建时间倒序）。 */
    List<TagEntity> findAll();

    /** 按主键更新（name / description / status / updateTime）。 */
    void update(TagEntity entity);

    /** 按主键删除。 */
    void deleteById(UUID id);
}
