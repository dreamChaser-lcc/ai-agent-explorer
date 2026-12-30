package com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag;

import java.util.UUID;

import lombok.Data;

/**
 * 标签及关联任务数聚合查询 PO（A8 批量聚合 SQL 专用纯 POJO）。
 */
@Data
public class TagSummaryPo {

    /** 标签主键 UUID。 */
    private UUID tagId;

    /** 标签名称。 */
    private String tagName;

    /** 标签状态（ENABLED / DISABLED）。 */
    private String status;

    /** 关联任务总数（LEFT JOIN + COUNT 聚合结果）。 */
    private long taskCount;
}
