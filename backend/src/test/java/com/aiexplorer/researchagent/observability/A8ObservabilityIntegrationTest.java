package com.aiexplorer.researchagent.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * A8 可观测全栈集成验证测试。
 *
 * <p>验证 3 件核心事项：</p>
 * <ol>
 *   <li>Spring Boot Actuator 已成功暴露 {@code /actuator/prometheus} 并输出 JVM / HTTP / A8 业务指标；</li>
 *   <li>{@code naive}（优化前 N+1）与 {@code optimized}（优化后批量聚合 + 缓存）返回完全等价的标签统计结果；</li>
 *   <li>{@code naive} 触发 {@code 1 + 2N} 次 SQL 往返，而 {@code optimized} 首次穿透仅 1 次 SQL、二次命中缓存 0 次 SQL。</li>
 * </ol>
 */
@SpringBootTest
@AutoConfigureMockMvc
@AutoConfigureObservability
@ActiveProfiles("lite")
class A8ObservabilityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void naiveVsOptimizedShouldReturnEquivalentDataAndExposePrometheusMetrics() throws Exception {
        // 第 1 步：准备 3 个独立标签，确保库中至少有 3 条可对比数据
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        for (int i = 1; i <= 3; i++) {
            String payload = "{\"name\":\"a8_obs_" + suffix + "_" + i + "\",\"description\":\"A8 观测压测数据\"}";
            mockMvc.perform(post("/api/tags")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isCreated());
        }

        // 先清缓存，确保从冷启动验证优化路径的首次穿透（1 次 SQL）与二次命中（0 次 SQL）
        mockMvc.perform(delete("/api/v1/observability/bench/cache").param("limit", "3"))
                .andExpect(status().isNoContent());

        // 第 2 步：调用优化前 N+1 端点
        MvcResult naiveResult = mockMvc.perform(get("/api/v1/observability/bench/naive").param("limit", "3"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode naiveJson = objectMapper.readTree(naiveResult.getResponse().getContentAsString());

        int itemCount = naiveJson.get("itemCount").asInt();
        assertThat(itemCount).isEqualTo(3);
        assertThat(naiveJson.get("mode").asText()).isEqualTo("naive");
        assertThat(naiveJson.get("cacheHit").asBoolean()).isFalse();
        // 1 次列表查 + 3 次详情回表 + 3 次任务数统计 = 7 次 SQL
        assertThat(naiveJson.get("dbQueryCount").asInt()).isEqualTo(1 + 2 * itemCount);

        // 第 3 步：首次调用优化端点（冷穿透 -> 仅 1 条批量聚合 SQL）
        MvcResult optColdResult = mockMvc.perform(get("/api/v1/observability/bench/optimized").param("limit", "3"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode optColdJson = objectMapper.readTree(optColdResult.getResponse().getContentAsString());

        assertThat(optColdJson.get("mode").asText()).isEqualTo("optimized");
        assertThat(optColdJson.get("cacheHit").asBoolean()).isFalse();
        assertThat(optColdJson.get("dbQueryCount").asInt()).isEqualTo(1);
        assertThat(optColdJson.get("itemCount").asInt()).isEqualTo(itemCount);
        assertThat(optColdJson.get("items")).isEqualTo(naiveJson.get("items"));

        // 第 4 步：二次调用优化端点（缓存命中 -> 0 次 DB 查询）
        MvcResult optHotResult = mockMvc.perform(get("/api/v1/observability/bench/optimized").param("limit", "3"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode optHotJson = objectMapper.readTree(optHotResult.getResponse().getContentAsString());

        assertThat(optHotJson.get("cacheHit").asBoolean()).isTrue();
        assertThat(optHotJson.get("dbQueryCount").asInt()).isEqualTo(0);
        assertThat(optHotJson.get("items")).isEqualTo(naiveJson.get("items"));

        // 第 5 步：验证 /actuator/prometheus 指标端点已导出 JVM、HTTP 与 A8 自定义直方图/计数器
        MvcResult promResult = mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isOk())
                .andReturn();
        String promText = promResult.getResponse().getContentAsString();

        assertThat(promText)
                .contains("jvm_memory_used_bytes")
                .contains("a8_bench_duration_seconds_bucket")
                .contains("a8_bench_db_queries_total")
                .contains("a8_bench_cache_requests_total")
                .contains("application=\"research-agent-backend\"");
    }
}
