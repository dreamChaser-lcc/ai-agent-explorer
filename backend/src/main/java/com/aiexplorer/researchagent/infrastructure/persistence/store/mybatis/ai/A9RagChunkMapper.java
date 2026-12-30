package com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.ai;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.aiexplorer.researchagent.infrastructure.persistence.entity.ai.RagChunkPo;

/**
 * A9 RAG 知识分块表（{@code a9_rag_chunk}）MyBatis Mapper。
 */
@Mapper
public interface A9RagChunkMapper {

    /** 插入单个知识分块。 */
    int insert(@Param("po") RagChunkPo po);

    /** 删除指定文档下的全部历史分块（用于文档重切幂等重建）。 */
    int deleteByDocId(@Param("docId") String docId);

    /** 查询全部知识分块（供混合检索引擎执行 BM25 + 向量余弦双路召回）。 */
    List<RagChunkPo> selectAll();

    /** 统计当前知识库总分块数。 */
    long countAll();
}
