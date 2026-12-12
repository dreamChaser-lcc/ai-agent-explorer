package com.aiexplorer.researchagent.application.service.l1Tag;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;

/**
 * L5 选做对照实验测试：手写 {@link TagConverter} vs MapStruct {@link TagMapStructMapper}。
 *
 * <p>纯单元测试（无需启动 Spring 容器），验证编译期生成的 {@code TagMapStructMapperImpl}
 * 在正常字段、空字段与批量列表场景下与手写版产出完全一致。</p>
 */
class TagMapStructMapperTest {

    private final TagConverter handWrittenConverter = new TagConverter();
    private final TagMapStructMapper mapStructMapper = Mappers.getMapper(TagMapStructMapper.class);

    @Test
    void mapStructOutputShouldMatchHandWrittenConverter() {
        TagEntity entity = new TagEntity();
        entity.setId(UUID.randomUUID());
        entity.setName("缓存实验");
        entity.setDescription("MapStruct 对照");
        entity.setStatus(TagStatus.ACTIVE.name());
        entity.setVersion(2);
        OffsetDateTime now = OffsetDateTime.now();
        entity.setCreateTime(now.minusHours(1));
        entity.setUpdateTime(now);

        TagVo handWritten = handWrittenConverter.toVo(entity);
        TagVo generated = mapStructMapper.toVo(entity);

        // 断言每个字段完全一致（TagVo 是 record，equals 自动比较全部组件）
        assertThat(generated).isEqualTo(handWritten);
    }

    @Test
    void mapStructShouldHandleNullFieldsSafelyAndSupportBatchList() {
        TagEntity empty = new TagEntity();
        empty.setName("最小字段");

        TagVo handWritten = handWrittenConverter.toVo(empty);
        TagVo generated = mapStructMapper.toVo(empty);
        assertThat(generated).isEqualTo(handWritten);
        assertThat(generated.id()).isNull();
        assertThat(generated.createTime()).isNull();

        List<TagVo> batch = mapStructMapper.toVoList(List.of(empty));
        assertThat(batch).containsExactly(handWritten);
    }
}
