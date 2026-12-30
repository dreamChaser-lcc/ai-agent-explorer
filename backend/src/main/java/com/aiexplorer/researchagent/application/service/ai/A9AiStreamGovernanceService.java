package com.aiexplorer.researchagent.application.service.ai;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import com.aiexplorer.researchagent.api.vo.ai.StreamSessionStatusVo;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * A9 SSE 流式高并发治理服务：有界背压线程池 + 断线感知取消省 Token + {@code Last-Event-ID} 断点续传 + TTFT 监控。
 *
 * <p><b>相比基础版 {@code TaskProgressStreamService} 的 4 项生产级强化</b>：</p>
 * <ol>
 *   <li><b>客户端断线秒级取消下游推理</b>：监听 {@code onCompletion / onTimeout / onError} 与发送 {@code IOException}，
 *       立即触发 {@code AtomicBoolean cancelled} 掐断剩余 Token 生成循环，实打实省下剩余大模型费用；</li>
 *   <li><b>{@code Last-Event-ID} 断点续传</b>：每个 SSE 分块附带自增事件 ID（{@code id: 1, 2, 3...}）并缓存在有界 Caffeine 中
 *       （TTL 10 分钟、上限 64 会话）；客户端闪断重连时直接从断点下一块续发，不重算、不丢字；</li>
 *   <li><b>有界背压线程池</b>：拒绝无界队列与 {@code Executors} 快捷工厂，采用 {@code core=2, max=16, queue=64} + 明确拒绝保护；</li>
 *   <li><b>TTFT（Time To First Token）直方图埋点</b>：精准采集用户发出提问到吐出第 1 个字的首字延迟并暴露给 Prometheus / Grafana。</li>
 * </ol>
 */
@Slf4j
@Service
public class A9AiStreamGovernanceService {

    private static final int TOKENS_PER_CHUNK = 8;

    private final A9AiGovernanceService governanceService;
    private final MeterRegistry meterRegistry;

    /** 有界流式会话缓存（模拟生产 Redis Stream 短期缓冲，防内存泄漏）。 */
    private final Cache<String, StreamSessionState> sessionCache = Caffeine.newBuilder()
            .expireAfterAccess(10, TimeUnit.MINUTES)
            .maximumSize(64)
            .build();

    /** 正在运行中的取消句柄表，便于测试或客户端主动取消。 */
    private final Map<String, AtomicBoolean> activeCancelFlags = new ConcurrentHashMap<>();

    /** 有界背压流式专用线程池（防大量慢客户端把 Tomcat 主线程池耗尽）。 */
    private final ExecutorService streamExecutor = new ThreadPoolExecutor(
            2, 16, 60L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64),
            r -> {
                Thread t = new Thread(r, "a9-ai-sse-worker");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.AbortPolicy());

    public A9AiStreamGovernanceService(A9AiGovernanceService governanceService, MeterRegistry meterRegistry) {
        this.governanceService = governanceService;
        this.meterRegistry = meterRegistry;
    }

    /**
     * 建立带生产治理能力的 AI SSE 流式响应，支持 {@code Last-Event-ID} 断点续传与断线秒停推理。
     */
    public SseEmitter streamChat(
            String streamId,
            String prompt,
            String userId,
            Integer lastEventId,
            int totalChunks,
            long chunkDelayMs) {
        int safeTotal = Math.max(2, Math.min(totalChunks, 30));
        long safeDelay = Math.max(10L, Math.min(chunkDelayMs, 500L));
        int resumeFrom = lastEventId == null ? 0 : Math.max(0, lastEventId);

        StreamSessionState session = sessionCache.get(streamId,
                k -> new StreamSessionState(streamId, safeTotal, buildDemoChunks(prompt, safeTotal)));

        SseEmitter emitter = new SseEmitter(60_000L);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        activeCancelFlags.put(streamId, cancelled);

        Runnable cancelCallback = () -> {
            if (cancelled.compareAndSet(false, true)) {
                log.info("[A9-SSE] 检测到客户端连接关闭/超时，触发推理取消信号 streamId={}", streamId);
            }
        };
        emitter.onCompletion(cancelCallback);
        emitter.onTimeout(cancelCallback);
        emitter.onError(ex -> cancelCallback.run());

        long requestStartNs = System.nanoTime();
        streamExecutor.submit(() -> runStreamLoop(
                emitter, session, prompt, userId, resumeFrom, safeDelay, cancelled, requestStartNs));
        return emitter;
    }

    /** 主动取消指定流会话（除 TCP 断开自动感知外，也支持前端“停止生成”按钮显式掐断）。 */
    public boolean cancelStream(String streamId) {
        AtomicBoolean flag = activeCancelFlags.get(streamId);
        if (flag != null) {
            flag.set(true);
            return true;
        }
        return false;
    }

    /** 查询指定流会话的推送进度、是否被断线取消及省下的 Token 数。 */
    public StreamSessionStatusVo getStreamStatus(String streamId) {
        StreamSessionState s = sessionCache.getIfPresent(streamId);
        if (s == null) {
            return new StreamSessionStatusVo(streamId, 0, 0, false, false, 0, 0L);
        }
        return new StreamSessionStatusVo(
                s.streamId,
                s.plannedChunks,
                s.emittedChunks.get(),
                s.cancelledByClient.get(),
                s.completed.get(),
                s.savedTokens.get(),
                s.ttftMs.get());
    }

    private void runStreamLoop(
            SseEmitter emitter,
            StreamSessionState session,
            String prompt,
            String userId,
            int resumeFrom,
            long chunkDelayMs,
            AtomicBoolean cancelled,
            long requestStartNs) {
        int emittedInThisConn = 0;
        boolean firstTokenRecorded = false;

        try {
            // 第 1 步：若客户端携带 Last-Event-ID 重连，先秒级回放缓冲中已生成但客户端漏收的分块
            List<String> buffered = session.generatedChunks;
            for (int i = resumeFrom; i < buffered.size(); i++) {
                if (cancelled.get()) {
                    handleClientCancellation(session, prompt, userId, emittedInThisConn);
                    return;
                }
                int eventId = i + 1;
                emitter.send(SseEmitter.event()
                        .id(String.valueOf(eventId))
                        .name("token")
                        .data(Map.of("id", eventId, "replayed", true, "delta", buffered.get(i))));
                emittedInThisConn++;
                if (!firstTokenRecorded) {
                    firstTokenRecorded = true;
                    recordTtft(session, requestStartNs);
                }
            }

            // 第 2 步：继续流式生成剩余分块（每吐一块前检测取消标志，实现断线秒级止损省 Token！）
            for (int idx = buffered.size(); idx < session.plannedChunks; idx++) {
                if (cancelled.get()) {
                    handleClientCancellation(session, prompt, userId, emittedInThisConn);
                    return;
                }
                Thread.sleep(chunkDelayMs);
                if (cancelled.get()) {
                    handleClientCancellation(session, prompt, userId, emittedInThisConn);
                    return;
                }

                String piece = session.scriptedPieces.get(idx);
                session.generatedChunks.add(piece);
                int eventId = idx + 1;

                emitter.send(SseEmitter.event()
                        .id(String.valueOf(eventId))
                        .name("token")
                        .data(Map.of("id", eventId, "replayed", false, "delta", piece)));

                session.emittedChunks.set(eventId);
                emittedInThisConn++;
                if (!firstTokenRecorded) {
                    firstTokenRecorded = true;
                    recordTtft(session, requestStartNs);
                }
            }

            // 第 3 步：全部生成完毕，发送 done 结束事件并记录 Token 审计
            emitter.send(SseEmitter.event()
                    .id(String.valueOf(session.plannedChunks + 1))
                    .name("done")
                    .data(Map.of(
                            "streamId", session.streamId,
                            "totalChunks", session.plannedChunks,
                            "resumedFrom", resumeFrom)));
            session.completed.set(true);
            emitter.complete();

            int promptTokens = A9RagHybridSearchService.estimateTokens(prompt);
            governanceService.recordStreamAudit(
                    userId, "deepseek-v4-stream", promptTokens, emittedInThisConn * TOKENS_PER_CHUNK, false);
        } catch (IOException ioEx) {
            // 客户端中途断开 TCP（Broken Pipe / Connection Reset）-> 立即停止后续推理省下全部剩余 Token！
            cancelled.set(true);
            handleClientCancellation(session, prompt, userId, emittedInThisConn);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            cancelled.set(true);
            handleClientCancellation(session, prompt, userId, emittedInThisConn);
        } finally {
            activeCancelFlags.remove(session.streamId, cancelled);
        }
    }

    private void handleClientCancellation(
            StreamSessionState session, String prompt, String userId, int emittedInThisConn) {
        int remainingChunks = Math.max(0, session.plannedChunks - session.emittedChunks.get());
        int saved = remainingChunks * TOKENS_PER_CHUNK;
        session.cancelledByClient.set(true);
        session.savedTokens.set(saved);

        Counter.builder("ai.stream.cancelled.total")
                .description("客户端断线或主动取消而中止的 SSE 流次数")
                .register(meterRegistry)
                .increment();
        Counter.builder("ai.stream.saved.tokens.total")
                .description("因断线及时取消推理而节省的估算 Token 总数")
                .register(meterRegistry)
                .increment(saved);

        int promptTokens = A9RagHybridSearchService.estimateTokens(prompt);
        governanceService.recordStreamAudit(
                userId, "deepseek-v4-stream", promptTokens, emittedInThisConn * TOKENS_PER_CHUNK, true);
        log.info("[A9-SSE] 客户端断线已中止推理 streamId={} emitted={}/{} savedTokens={}",
                session.streamId, session.emittedChunks.get(), session.plannedChunks, saved);
    }

    private void recordTtft(StreamSessionState session, long requestStartNs) {
        long ttftMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - requestStartNs);
        session.ttftMs.compareAndSet(0L, ttftMs);
        Timer.builder("ai.llm.ttft")
                .description("AI 流式首字响应延迟 TTFT（Time To First Token）")
                .publishPercentileHistogram()
                .register(meterRegistry)
                .record(ttftMs, TimeUnit.MILLISECONDS);
    }

    private static List<String> buildDemoChunks(String prompt, int totalChunks) {
        List<String> chunks = new ArrayList<>(totalChunks);
        String topic = (prompt == null || prompt.isBlank()) ? "AI Agent 生产化治理" : prompt.trim();
        for (int i = 1; i <= totalChunks; i++) {
            chunks.add(String.format("【片段 %d/%d】关于「%s」的流式推理要点。", i, totalChunks, topic));
        }
        return chunks;
    }

    @PreDestroy
    void shutdownExecutor() {
        streamExecutor.shutdownNow();
    }

    private static final class StreamSessionState {
        final String streamId;
        final int plannedChunks;
        final List<String> scriptedPieces;
        final List<String> generatedChunks = new CopyOnWriteArrayList<>();
        final AtomicInteger emittedChunks = new AtomicInteger(0);
        final AtomicBoolean cancelledByClient = new AtomicBoolean(false);
        final AtomicBoolean completed = new AtomicBoolean(false);
        final AtomicInteger savedTokens = new AtomicInteger(0);
        final AtomicLong ttftMs = new AtomicLong(0L);

        StreamSessionState(String streamId, int plannedChunks, List<String> scriptedPieces) {
            this.streamId = streamId;
            this.plannedChunks = plannedChunks;
            this.scriptedPieces = scriptedPieces;
        }
    }
}
