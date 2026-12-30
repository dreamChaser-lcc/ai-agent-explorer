package com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.ai;

import java.time.OffsetDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.ai.LlmTokenAuditPo;

/**
 * A9 LLM Token 审计表（{@code a9_llm_token_audit}）MyBatis Mapper。
 */
@Mapper
public interface A9LlmTokenAuditMapper {

    /** 写入一条 Token 消耗审计记录。 */
    int insert(@Param("po") LlmTokenAuditPo po);

    /** 统计指定用户在某起始时间之后累计消耗的 Token 总数（用于配额限流判定）。 */
    long sumTokensByUserSince(@Param("userId") String userId,
                              @Param("since") OffsetDateTime since);

    /** 查询指定用户最近的审计明细（按时间倒序）。 */
    List<LlmTokenAuditPo> selectRecentByUser(@Param("userId") String userId,
                                             @Param("limit") int limit);

    /** 清理指定用户的测试审计记录（供演练恢复环境使用）。 */
    int deleteByUserId(@Param("userId") String userId);
}
