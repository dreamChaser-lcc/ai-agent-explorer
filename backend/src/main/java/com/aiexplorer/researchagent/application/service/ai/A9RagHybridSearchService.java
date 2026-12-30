package com.aiexplorer.researchagent.application.service.ai;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.aiexplorer.researchagent.api.request.ai.RagIngestRequestDto;
import com.aiexplorer.researchagent.api.request.ai.RagSearchRequestDto;
import com.aiexplorer.researchagent.api.vo.ai.RagIngestVo;
import com.aiexplorer.researchagent.api.vo.ai.RagSearchResponseVo;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.ai.RagChunkPo;
import com.aiexplorer.researchagent.infrastructure.persistence.store.mybatis.ai.A9RagChunkMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import lombok.extern.slf4j.Slf4j;

/**
 * A9 生产级混合检索 RAG 引擎（滑动重叠分块 + BM25 关键词 + 64 维归一化语义向量 + RRF 倒数排名融合重排）。
 *
 * <p><b>为什么生产级 RAG 必须做“混合检索 + RRF 重排”而不是纯向量？</b></p>
 * <ul>
 *   <li><b>纯向量召回的短板</b>：擅长理解同义语义（如“内存溢出”↔“OOM”），但对精确专有名词、错误码
 *       （如 {@code CVE-2021-44228}、{@code ERR_CONNECTION_REFUSED}、{@code a8_bench_duration}）容易召回偏弱；</li>
 *   <li><b>纯 BM25 关键词的短板</b>：擅长精准字面匹配，但搜“服务挂了内存不够”时找不到只写“OOM 堆溢出”的文档；</li>
 *   <li><b>RRF（Reciprocal Rank Fusion）融合</b>：公式 {@code score = 1/(60 + rank_bm25) + 1/(60 + rank_vector)}，
 *       天然规避 BM25 分值（无上限）与余弦相似度（0~1）量纲不同的问题，双路取长补短！</li>
 * </ul>
 *
 * <p><b>本地兼容说明</b>：为保护现有 {@code postgres:16-alpine} 数据卷并兼容 H2 单测，此处使用 {@code TEXT} 存向量 JSON，
 * 应用层精确计算余弦相似度；生产切入 {@code pgvector} 时仅需把表列改为 {@code vector(1536)} 并用 {@code <=> } 操作符配合 HNSW 索引。</p>
 */
@Slf4j
@Service
public class A9RagHybridSearchService {

    /** 离线轻量归一化语义向量维度（生产对接 OpenAI / BGE-M3 时为 1024 或 1536 维）。 */
    public static final int EMBEDDING_DIM = 64;

    /** RRF 标准平滑常数 k=60（来自 Cormack 经典论文，平衡头部与中腰部排名权重）。 */
    private static final double RRF_K = 60.0;

    /** Okapi BM25 标准超参数：k1 控制词频饱和度，b 控制文档长度惩罚权重。 */
    private static final double BM25_K1 = 1.5;
    private static final double BM25_B = 0.75;

    private static final Pattern EN_TOKEN_PATTERN = Pattern.compile("[a-z0-9][a-z0-9_\\-.:/]*");

    /**
     * 轻量领域概念同义词词典：把同义表达映射到统一概念锚点，
     * 使 64 维离线向量真正具备跨同义词语义召回能力（无须消耗外网 Embedding API 费用即可演示向量 vs BM25 差异）。
     */
    private static final Map<String, String> CONCEPT_SYNONYMS = buildConceptSynonyms();

    private final A9RagChunkMapper ragChunkMapper;
    private final ObjectMapper objectMapper;
    private final MeterRegistry meterRegistry;
    private final ObservationRegistry observationRegistry;

    public A9RagHybridSearchService(
            A9RagChunkMapper ragChunkMapper,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry,
            ObservationRegistry observationRegistry) {
        this.ragChunkMapper = ragChunkMapper;
        this.objectMapper = objectMapper;
        this.meterRegistry = meterRegistry;
        this.observationRegistry = observationRegistry;
    }

    /**
     * 文档滑动重叠分块 + 向量化 + 事务幂等入库（同 {@code docId} 自动覆盖重建）。
     */
    @Transactional(rollbackFor = Exception.class)
    public RagIngestVo ingestDocument(RagIngestRequestDto request) {
        int chunkSize = request.getChunkSize();
        int overlap = Math.min(request.getOverlap(), chunkSize / 2);

        // 第 1 步：带重叠窗口的自然边界滑动分块（避免把完整句子硬生生切两半）
        List<String> chunkTexts = splitWithOverlap(request.getContent().trim(), chunkSize, overlap);

        // 第 2 步：幂等删除该 docId 历史旧分块，防止重复入库污染检索结果
        ragChunkMapper.deleteByDocId(request.getDocId());

        OffsetDateTime now = OffsetDateTime.now();
        List<RagIngestVo.ChunkPreviewVo> previews = new ArrayList<>(chunkTexts.size());
        int totalTokens = 0;

        // 第 3 步：逐块计算 64 维 L2 归一化语义向量并持久化落库
        for (int i = 0; i < chunkTexts.size(); i++) {
            String text = chunkTexts.get(i);
            double[] embedding = computeNormalizedEmbedding(request.getDocTitle() + " " + text);
            int tokens = estimateTokens(text);
            totalTokens += tokens;

            RagChunkPo po = new RagChunkPo();
            po.setId(UUID.randomUUID());
            po.setDocId(request.getDocId());
            po.setDocTitle(request.getDocTitle());
            po.setChunkIndex(i);
            po.setContent(text);
            po.setEmbeddingJson(serializeEmbedding(embedding));
            po.setTokenCount(tokens);
            po.setCreatedAt(now);
            ragChunkMapper.insert(po);

            String preview = text.length() <= 80 ? text : text.substring(0, 80) + "...";
            previews.add(new RagIngestVo.ChunkPreviewVo(i, text.length(), tokens, preview));
        }

        Counter.builder("ai.rag.chunks.ingested.total")
                .description("RAG 知识库累计入库分块总数")
                .register(meterRegistry)
                .increment(chunkTexts.size());

        log.info("[A9-RAG] 文档分块入库完成 docId={} title={} chunks={} totalTokens={}",
                request.getDocId(), request.getDocTitle(), chunkTexts.size(), totalTokens);
        return new RagIngestVo(
                request.getDocId(),
                request.getDocTitle(),
                chunkTexts.size(),
                totalTokens,
                EMBEDDING_DIM,
                previews);
    }

    /**
     * 执行混合检索（BM25 关键词 + 向量余弦相似度 + RRF 融合重排），支持按 {@code mode} 单独对比各路效果。
     */
    public RagSearchResponseVo search(RagSearchRequestDto request) {
        String mode = normalizeMode(request.getMode());
        long startNs = System.nanoTime();

        return Observation.createNotStarted("a9.rag.search", observationRegistry)
                .lowCardinalityKeyValue("mode", mode)
                .observe(() -> {
                    List<RagChunkPo> candidates = ragChunkMapper.selectAll();
                    if (candidates.isEmpty()) {
                        return new RagSearchResponseVo(request.getQuery(), mode, 0, 0L, List.of());
                    }

                    // 1. 解析检索词的词项与 64 维语义向量
                    List<String> queryTerms = tokenizeForBm25(request.getQuery());
                    double[] queryVector = computeNormalizedEmbedding(request.getQuery());

                    // 2. 预计算全部候选分块的 BM25 词频与平均长度
                    List<List<String>> docTermLists = new ArrayList<>(candidates.size());
                    Map<String, Integer> docFreq = new HashMap<>();
                    long totalDocLen = 0L;
                    for (RagChunkPo chunk : candidates) {
                        List<String> terms = tokenizeForBm25(chunk.getDocTitle() + " " + chunk.getContent());
                        docTermLists.add(terms);
                        totalDocLen += terms.size();
                        for (String unique : new HashSet<>(terms)) {
                            docFreq.merge(unique, 1, Integer::sum);
                        }
                    }
                    double avgDocLen = Math.max(totalDocLen / (double) candidates.size(), 1.0);

                    // 3. 逐条计算 BM25 分数与向量余弦相似度
                    List<ScoredCandidate> scored = new ArrayList<>(candidates.size());
                    for (int i = 0; i < candidates.size(); i++) {
                        RagChunkPo chunk = candidates.get(i);
                        double bm25 = computeBm25(queryTerms, docTermLists.get(i), docFreq, candidates.size(), avgDocLen);
                        double[] chunkVec = deserializeEmbedding(chunk.getEmbeddingJson());
                        double cosine = cosineSimilarity(queryVector, chunkVec);
                        scored.add(new ScoredCandidate(chunk, bm25, cosine));
                    }

                    // 4. 分别生成 BM25 榜单排名与 Vector 榜单排名
                    List<ScoredCandidate> byBm25 = new ArrayList<>(scored);
                    byBm25.sort(Comparator.comparingDouble((ScoredCandidate s) -> s.bm25Score).reversed());
                    for (int idx = 0; idx < byBm25.size(); idx++) {
                        if (byBm25.get(idx).bm25Score > 0.0) {
                            byBm25.get(idx).bm25Rank = idx + 1;
                        }
                    }

                    List<ScoredCandidate> byVector = new ArrayList<>(scored);
                    byVector.sort(Comparator.comparingDouble((ScoredCandidate s) -> s.vectorScore).reversed());
                    for (int idx = 0; idx < byVector.size(); idx++) {
                        byVector.get(idx).vectorRank = idx + 1;
                    }

                    // 5. 计算 RRF 倒数排名融合分（只对真实命中的路加权，避免 BM25 0 分混入虚假排名）
                    for (ScoredCandidate s : scored) {
                        double rrf = 0.0;
                        if (s.bm25Rank > 0) {
                            rrf += 1.0 / (RRF_K + s.bm25Rank);
                        }
                        if (s.vectorScore > 0.0 && s.vectorRank > 0) {
                            rrf += 1.0 / (RRF_K + s.vectorRank);
                        }
                        s.rrfScore = rrf;
                    }

                    // 6. 按请求的 mode 决定最终排序依据并截取 Top-K
                    Comparator<ScoredCandidate> comparator = switch (mode) {
                        case "bm25" -> Comparator.comparingDouble((ScoredCandidate s) -> s.bm25Score).reversed();
                        case "vector" -> Comparator.comparingDouble((ScoredCandidate s) -> s.vectorScore).reversed();
                        default -> Comparator.comparingDouble((ScoredCandidate s) -> s.rrfScore)
                                .thenComparingDouble(s -> s.bm25Score + s.vectorScore)
                                .reversed();
                    };
                    scored.sort(comparator);

                    List<RagSearchResponseVo.RagSearchHitVo> hits = scored.stream()
                            .filter(s -> switch (mode) {
                                case "bm25" -> s.bm25Score > 0.0;
                                case "vector" -> s.vectorScore > 0.0;
                                default -> s.rrfScore > 0.0;
                            })
                            .limit(request.getTopK())
                            .map(s -> new RagSearchResponseVo.RagSearchHitVo(
                                    s.chunk.getId(),
                                    s.chunk.getDocId(),
                                    s.chunk.getDocTitle(),
                                    s.chunk.getChunkIndex(),
                                    round4(s.bm25Score),
                                    round4(s.vectorScore),
                                    round4(s.rrfScore),
                                    s.bm25Rank,
                                    s.vectorRank,
                                    s.chunk.getContent()))
                            .toList();

                    long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs);
                    Timer.builder("ai.rag.search.duration")
                            .description("A9 RAG 检索耗时分布")
                            .tag("mode", mode)
                            .publishPercentileHistogram()
                            .register(meterRegistry)
                            .record(elapsedMs, TimeUnit.MILLISECONDS);

                    return new RagSearchResponseVo(request.getQuery(), mode, candidates.size(), elapsedMs, hits);
                });
    }

    /** 删除指定文档的全部知识分块（演练清理用）。 */
    @Transactional(rollbackFor = Exception.class)
    public int deleteDocument(String docId) {
        return ragChunkMapper.deleteByDocId(docId);
    }

    /**
     * 滑动重叠窗口分块算法：优先在句号/换行边界断开，且相邻块保留 {@code overlap} 字符重叠。
     */
    static List<String> splitWithOverlap(String text, int chunkSize, int overlap) {
        List<String> chunks = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return chunks;
        }
        int len = text.length();
        int start = 0;
        while (start < len) {
            int maxEnd = Math.min(start + chunkSize, len);
            int end = maxEnd;
            // 若还没到末尾，尽量回退到最近的句末标点或换行符，保持语义完整
            if (maxEnd < len) {
                int minBreak = start + (chunkSize * 2) / 3;
                for (int pos = maxEnd; pos >= minBreak; pos--) {
                    char ch = text.charAt(pos - 1);
                    if (ch == '。' || ch == '！' || ch == '？' || ch == '\n' || ch == '.' || ch == ';') {
                        end = pos;
                        break;
                    }
                }
            }
            String piece = text.substring(start, end).trim();
            if (!piece.isEmpty()) {
                chunks.add(piece);
            }
            if (end >= len) {
                break;
            }
            int nextStart = end - overlap;
            start = nextStart > start ? nextStart : end;
        }
        return chunks;
    }

    /**
     * 中英混合 Token 数估算（中文 1 汉字 ≈ 1 Token，英文/数字每 4 字符 ≈ 1 Token）。
     */
    public static int estimateTokens(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        int cjkCount = 0;
        int otherCount = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isCjk(c)) {
                cjkCount++;
            } else if (!Character.isWhitespace(c)) {
                otherCount++;
            }
        }
        return Math.max(1, cjkCount + (int) Math.ceil(otherCount / 4.0));
    }

    /** 计算 64 维 L2 归一化语义向量（融合同义概念锚点 + 字符 N-Gram 哈希投影）。 */
    double[] computeNormalizedEmbedding(String text) {
        double[] vec = new double[EMBEDDING_DIM];
        if (text == null || text.isBlank()) {
            return vec;
        }
        String lower = text.toLowerCase(Locale.ROOT);

        // 1. 概念同义词锚点高权重投影（赋予离线向量跨同义词语义理解能力）
        for (Map.Entry<String, String> entry : CONCEPT_SYNONYMS.entrySet()) {
            if (lower.contains(entry.getKey())) {
                projectFeature(vec, "concept:" + entry.getValue(), 3.0);
            }
        }

        // 2. 词元与中文双字组（Bigram）投影
        for (String term : tokenizeForBm25(text)) {
            projectFeature(vec, "term:" + term, 1.0);
        }

        // 3. L2 单位化，使两向量点积严格等价于余弦相似度（范围 [-1, 1]）
        double normSq = 0.0;
        for (double v : vec) {
            normSq += v * v;
        }
        double norm = Math.sqrt(normSq);
        if (norm > 1e-9) {
            for (int i = 0; i < vec.length; i++) {
                vec[i] = vec[i] / norm;
            }
        }
        return vec;
    }

    private static void projectFeature(double[] vec, String feature, double weight) {
        int h1 = feature.hashCode();
        int h2 = (feature + "#salt").hashCode();
        int idx1 = Math.floorMod(h1, EMBEDDING_DIM);
        int idx2 = Math.floorMod(h2, EMBEDDING_DIM);
        vec[idx1] += ((h1 & 1) == 0 ? 1.0 : -1.0) * weight;
        vec[idx2] += ((h2 & 1) == 0 ? 1.0 : -1.0) * (weight * 0.5);
    }

    private static double cosineSimilarity(double[] a, double[] b) {
        if (a == null || b == null || a.length != b.length) {
            return 0.0;
        }
        double dot = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
        }
        return Math.max(0.0, dot);
    }

    private static double computeBm25(
            List<String> queryTerms,
            List<String> docTerms,
            Map<String, Integer> docFreq,
            int totalDocs,
            double avgDocLen) {
        if (queryTerms.isEmpty() || docTerms.isEmpty()) {
            return 0.0;
        }
        Map<String, Integer> tfMap = new HashMap<>();
        for (String t : docTerms) {
            tfMap.merge(t, 1, Integer::sum);
        }
        double score = 0.0;
        int docLen = docTerms.size();
        for (String q : new HashSet<>(queryTerms)) {
            int tf = tfMap.getOrDefault(q, 0);
            if (tf == 0) {
                continue;
            }
            int df = docFreq.getOrDefault(q, 0);
            double idf = Math.log(1.0 + (totalDocs - df + 0.5) / (df + 0.5));
            double numerator = tf * (BM25_K1 + 1.0);
            double denominator = tf + BM25_K1 * (1.0 - BM25_B + BM25_B * (docLen / avgDocLen));
            score += idf * (numerator / denominator);
        }
        return score;
    }

    /** 中英混合分词：保留完整英文标识符/编号（如 CVE-2021-44228），中文提取单字与双字词。 */
    static List<String> tokenizeForBm25(String text) {
        List<String> tokens = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return tokens;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        Matcher m = EN_TOKEN_PATTERN.matcher(lower);
        while (m.find()) {
            tokens.add(m.group());
        }
        StringBuilder cjkRun = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (isCjk(c)) {
                cjkRun.append(c);
            } else if (!cjkRun.isEmpty()) {
                appendCjkNgrams(cjkRun.toString(), tokens);
                cjkRun.setLength(0);
            }
        }
        if (!cjkRun.isEmpty()) {
            appendCjkNgrams(cjkRun.toString(), tokens);
        }
        return tokens;
    }

    private static void appendCjkNgrams(String run, List<String> tokens) {
        for (int i = 0; i < run.length(); i++) {
            tokens.add(String.valueOf(run.charAt(i)));
            if (i + 1 < run.length()) {
                tokens.add(run.substring(i, i + 2));
            }
        }
    }

    private static boolean isCjk(char c) {
        return c >= '\u4E00' && c <= '\u9FFF';
    }

    private String serializeEmbedding(double[] vec) {
        try {
            double[] rounded = new double[vec.length];
            for (int i = 0; i < vec.length; i++) {
                rounded[i] = round4(vec[i]);
            }
            return objectMapper.writeValueAsString(rounded);
        } catch (Exception ex) {
            throw new IllegalStateException("序列化向量失败", ex);
        }
    }

    private double[] deserializeEmbedding(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<double[]>() {
            });
        } catch (Exception ex) {
            return new double[EMBEDDING_DIM];
        }
    }

    private static String normalizeMode(String rawMode) {
        if (rawMode == null) {
            return "hybrid";
        }
        String m = rawMode.trim().toLowerCase(Locale.ROOT);
        return ("bm25".equals(m) || "vector".equals(m)) ? m : "hybrid";
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    private static Map<String, String> buildConceptSynonyms() {
        Map<String, String> map = new LinkedHashMap<>();
        // 概念簇 1：JVM 内存溢出与泄漏排查
        for (String w : List.of("oom", "内存溢出", "内存不够", "堆爆了", "内存泄漏", "heapdump", "mat", "gc roots")) {
            map.put(w, "jvm_oom");
        }
        // 概念簇 2：性能压测与 N+1 慢查询优化
        for (String w : List.of("n+1", "慢查询", "性能瓶颈", "p99", "延迟飙升", "压测", "批量聚合", "group by", "prometheus", "zipkin")) {
            map.put(w, "perf_n_plus_one");
        }
        // 概念簇 3：RAG 混合检索与向量数据库
        for (String w : List.of("rag", "检索增强", "向量检索", "语义搜索", "pgvector", "hnsw", "bm25", "rrf", "分块", "chunking", "幻觉")) {
            map.put(w, "rag_hybrid");
        }
        // 概念簇 4：流式背压、断线续传与成本安全治理
        for (String w : List.of("sse", "流式", "断线取消", "last-event-id", "背压", "ttft", "token", "配额", "限流", "降级", "熔断", "注入")) {
            map.put(w, "ai_governance");
        }
        // 概念簇 5：分布式事务与消息可靠性
        for (String w : List.of("outbox", "本地消息表", "分布式事务", "最终一致", "kafka", "丢消息", "幂等", "死信")) {
            map.put(w, "distributed_tx");
        }
        return map;
    }

    private static final class ScoredCandidate {
        final RagChunkPo chunk;
        final double bm25Score;
        final double vectorScore;
        int bm25Rank = 0;
        int vectorRank = 0;
        double rrfScore = 0.0;

        ScoredCandidate(RagChunkPo chunk, double bm25Score, double vectorScore) {
            this.chunk = chunk;
            this.bm25Score = bm25Score;
            this.vectorScore = vectorScore;
        }
    }
}
