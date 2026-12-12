package com.aiexplorer.researchagent.application.service.l1Tag;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.mapstruct.Mapper;

import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;

/**
 * 标签 PO → VO 的 MapStruct 编译期映射器（L5 选做对照实验，与手写版 {@link TagConverter} 并存对照）。
 *
 * <p><b>核心原理</b>：</p>
 * <ul>
 *   <li>MapStruct 不是运行时反射（unlike {@code BeanUtils.copyProperties}），而是在 <b>javac 编译期</b>
 *       通过注解处理器自动生成实现类 {@code TagMapStructMapperImpl}
 *       （位置：{@code target/generated-sources/annotations/.../TagMapStructMapperImpl.java}）；</li>
 *   <li>生成的代码就是普通的 {@code new TagVo(entity.getId()...)}，性能与手写 {@link TagConverter} 完全相同；</li>
 *   <li>{@code componentModel = "spring"} 会让生成的实现类自动标注 {@code @Component}，可直接依赖注入；</li>
 *   <li>★ 注意区分：本类导入的是 {@code org.mapstruct.Mapper}，不要与 MyBatis 的
 *       {@code org.apache.ibatis.annotations.Mapper} 搞混。</li>
 * </ul>
 */
@Mapper(componentModel = "spring")
public interface TagMapStructMapper {

    /**
     * 单个实体 → 视图对象（字段名一致的属性由 MapStruct 自动按名映射；
     * UUID / OffsetDateTime → String 自动匹配下方的 default 转换方法）。
     */
    TagVo toVo(TagEntity entity);

    /**
     * 批量转换（手写需要 stream().map(...).toList()，MapStruct 声明一行即自动生成循环代码）。
     */
    List<TagVo> toVoList(List<TagEntity> entities);

    /** 自定义类型转换规则：UUID → String（null 安全）。 */
    default String uuidToString(UUID value) {
        return value == null ? null : value.toString();
    }

    /** 自定义类型转换规则：OffsetDateTime → ISO-8601 String（null 安全）。 */
    default String offsetDateTimeToString(OffsetDateTime value) {
        return value == null ? null : value.toString();
    }
}
