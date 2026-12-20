package com.aiexplorer.researchagent.application.service.l1Tag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;

import com.aiexplorer.researchagent.api.request.l1Tag.CreateTagRequestDto;
import com.aiexplorer.researchagent.api.request.l1Tag.UpdateTagRequestDto;
import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;
import com.aiexplorer.researchagent.shared.exception.ConcurrentUpdateException;
import com.aiexplorer.researchagent.shared.exception.TagNameDuplicateException;
import com.aiexplorer.researchagent.shared.exception.TagNotFoundException;

/**
 * TagService 单元测试（L2）。
 *
 * <p><b>为什么不用 @SpringBootTest：</b>本测试只验证"业务规则"，不碰 Web/SQL/事务代理。
 * 用 {@link MockitoExtension} 起一个纯对象环境即可——秒级完成，不依赖数据库。</p>
 *
 * <p><b>覆盖的三个关键规则</b>：</p>
 * <ol>
 *   <li>创建时重名 → 抛 {@link TagNameDuplicateException}（对应 409）；</li>
 *   <li>查询不存在 → 抛 {@link TagNotFoundException}（对应 404）；</li>
 *   <li>部分更新：只传 description 时，name/status 保持不变（验证"null 不覆盖"）。</li>
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
class TagServiceTest {

    @Mock
    private TagRepository tagRepository;

    @Mock
    private TagConverter tagConverter;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private TagService tagService;

    /** 用例 1：重名 → 抛 409 异常，且不应执行 insert。 */
    @Test
    void createTagShouldThrowWhenNameDuplicate() {
        CreateTagRequestDto dto = new CreateTagRequestDto();
        dto.setName("数据库");
        dto.setDescription("x");

        TagEntity existing = new TagEntity();
        existing.setId(UUID.randomUUID());
        existing.setName("数据库");
        when(tagRepository.findByName("数据库")).thenReturn(existing);

        assertThrows(TagNameDuplicateException.class, () -> tagService.createTag(dto));
    }

    /** 用例 2：查不到 → 抛 404 异常。 */
    @Test
    void getTagByIdShouldThrowWhenNotFound() {
        UUID id = UUID.randomUUID();
        when(tagRepository.findById(id)).thenReturn(null);

        assertThrows(TagNotFoundException.class, () -> tagService.getTagById(id));
    }

    /** 用例 3：部分更新——只传 description，name/status 必须保持原值。 */
    @Test
    void updateTagShouldOnlyChangeProvidedFields() {
        UUID id = UUID.randomUUID();
        TagEntity existing = new TagEntity();
        existing.setId(id);
        existing.setName("数据库");
        existing.setDescription("旧描述");
        existing.setStatus(TagStatus.ACTIVE.name());
        existing.setVersion(0);
        existing.setCreateTime(OffsetDateTime.now().minusDays(1));
        existing.setUpdateTime(OffsetDateTime.now().minusDays(1));
        when(tagRepository.findById(id)).thenReturn(existing);
        when(tagRepository.update(any(TagEntity.class))).thenReturn(1);
        when(tagConverter.toVo(any(TagEntity.class))).thenReturn(new TagVo(
                id.toString(), "数据库", "新描述", "ACTIVE", null, null, 1));

        UpdateTagRequestDto dto = new UpdateTagRequestDto();
        dto.setDescription("新描述");   // 只传描述

        tagService.updateTag(id, dto);

        // 捕获传给 Repository 的实体，验证"只有 description 变了"
        ArgumentCaptor<TagEntity> captor = ArgumentCaptor.forClass(TagEntity.class);
        verify(tagRepository).update(captor.capture());
        TagEntity saved = captor.getValue();
        assertThat(saved.getName()).isEqualTo("数据库");
        assertThat(saved.getStatus()).isEqualTo(TagStatus.ACTIVE.name());
        assertThat(saved.getDescription()).isEqualTo("新描述");
        assertThat(saved.getUpdateTime()).isAfter(existing.getCreateTime());
    }

    /** 用例 4（L4）：并发窗口下 insert 抛 DuplicateKeyException → 必须转成 TagNameDuplicateException（409）。 */
    @Test
    void createTagShouldTranslateDuplicateKeyExceptionTo409() {
        CreateTagRequestDto dto = new CreateTagRequestDto();
        dto.setName("并发标签");
        dto.setDescription("x");

        when(tagRepository.findByName("并发标签")).thenReturn(null);
        doThrow(new DuplicateKeyException("uk_idx_l1_tag_name"))
                .when(tagRepository).insert(any(TagEntity.class));

        assertThrows(TagNameDuplicateException.class, () -> tagService.createTag(dto));
    }

    /** 用例 5（L4）：乐观锁更新影响行数为 0 → 必须抛 ConcurrentUpdateException（409）。 */
    @Test
    void updateTagShouldThrowConcurrentUpdateExceptionWhenZeroRowsUpdated() {
        UUID id = UUID.randomUUID();
        TagEntity existing = new TagEntity();
        existing.setId(id);
        existing.setName("数据库");
        existing.setStatus(TagStatus.ACTIVE.name());
        existing.setVersion(1);
        when(tagRepository.findById(id)).thenReturn(existing);
        when(tagRepository.update(any(TagEntity.class))).thenReturn(0);

        UpdateTagRequestDto dto = new UpdateTagRequestDto();
        dto.setDescription("并发修改");
        dto.setVersion(1);

        assertThrows(ConcurrentUpdateException.class, () -> tagService.updateTag(id, dto));
    }
}
