package com.aiexplorer.researchagent.application.service.l1Tag;

import org.springframework.stereotype.Component;

import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.TagEntity;

/**
 * 标签 PO → VO 转换器（L2 从 Service 里抽出来）。
 *
 * <p><b>为什么抽成独立类：</b></p>
 * <ul>
 *   <li>纯函数、无状态 → 可以独立单测（不需要启动 Spring 上下文）；</li>
 *   <li>多个 Service/端点复用时只写一份；</li>
 *   <li>Service 只保留"业务规则"，转换细节移交这里（职责单一）。</li>
 * </ul>
 *
 * <p><b>为什么用 {@code @Component} 而不是 static 工具类：</b></p>
 * <ul>
 *   <li>可注入、可 mock（Service 单测里能验证"转换被调用"）；</li>
 *   <li>将来需要注入依赖（如统一日期格式化的 Clock）时不用改调用点。</li>
 * </ul>
 */
@Component
public class TagConverter {

    /**
     * 实体 → 视图对象。
     *
     * <p>转换规则：</p>
     * <ul>
     *   <li>UUID → String（API 层用字符串更通用）；</li>
     *   <li>时间 → ISO-8601 字符串（避免前端/其它语言处理时区对象）；</li>
     *   <li>null 安全（字段为空时输出 null，不抛异常）。</li>
     * </ul>
     */
    public TagVo toVo(TagEntity entity) {
        return new TagVo(
                entity.getId() == null ? null : entity.getId().toString(),
                entity.getName(),
                entity.getDescription(),
                entity.getStatus(),
                entity.getCreateTime() == null ? null : entity.getCreateTime().toString(),
                entity.getUpdateTime() == null ? null : entity.getUpdateTime().toString(),
                entity.getVersion());
    }
}
