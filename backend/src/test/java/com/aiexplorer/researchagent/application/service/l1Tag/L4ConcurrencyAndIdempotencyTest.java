package com.aiexplorer.researchagent.application.service.l1Tag;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.aiexplorer.researchagent.api.response.PageResponse;
import com.aiexplorer.researchagent.api.vo.l1Tag.TagVo;
import com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag.IdempotencyRecordRepository;
import com.aiexplorer.researchagent.infrastructure.idempotency.l1Tag.IdempotencyService;
import com.aiexplorer.researchagent.infrastructure.lock.l1Tag.TagDistributedLock;
import com.aiexplorer.researchagent.infrastructure.persistence.entity.l1Tag.IdempotencyRecordEntity;
import com.fasterxml.jackson.core.type.TypeReference;

/**
 * L4 幂等与并发真实压测集成测试（覆盖验收标准 A1–A5）。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:l4test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1"
        })
@ActiveProfiles("lite")
class L4ConcurrencyAndIdempotencyTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private TagDistributedLock tagDistributedLock;

    /**
     * A1：10 线程并发创建同名标签 → 1×201 + 9×409 + 0×500。
     */
    @Test
    void a1ConcurrentCreateSameTagNameShouldReturnOne201AndNine409() throws Exception {
        String tagName = "并发标签-" + UUID.randomUUID().toString().substring(0, 6);
        int threads = 10;
        List<Integer> statuses = runConcurrently(threads, () -> {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, String>> req = new HttpEntity<>(
                    Map.of("name", tagName, "description", "并发压测"),
                    headers);
            ResponseEntity<String> resp = restTemplate.postForEntity("/api/tags", req, String.class);
            return resp.getStatusCode().value();
        });

        long count201 = statuses.stream().filter(s -> s == 201).count();
        long count409 = statuses.stream().filter(s -> s == 409).count();
        long count500 = statuses.stream().filter(s -> s >= 500).count();

        assertThat(count201).isEqualTo(1);
        assertThat(count409).isEqualTo(9);
        assertThat(count500).isEqualTo(0);
    }

    /**
     * A2：10 线程并发对同一任务打同一标签 → 1×201 + 9×409 + 0×500。
     */
    @Test
    void a2ConcurrentBindSameTagAndTaskShouldReturnOne201AndNine409() throws Exception {
        TagVo tag = createTagViaHttp("绑定标签-" + UUID.randomUUID().toString().substring(0, 6));
        UUID taskId = UUID.randomUUID();
        OffsetDateTime now = OffsetDateTime.now();
        jdbcTemplate.update(
                "INSERT INTO research_task (id, task_no, title, goal, execution_mode, status, current_stage, requires_confirmation, priority, version, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                taskId, "TASK-" + taskId.toString().substring(0, 8), "并发打标任务", "测试目标",
                "AUTO", "CREATED", "PLANNING", false, 0, 0L, now, now);

        int threads = 10;
        List<Integer> statuses = runConcurrently(threads, () -> {
            ResponseEntity<String> resp = restTemplate.postForEntity(
                    "/api/tags/" + tag.id() + "/tasks/" + taskId, null, String.class);
            return resp.getStatusCode().value();
        });

        long count201 = statuses.stream().filter(s -> s == 201).count();
        long count409 = statuses.stream().filter(s -> s == 409).count();
        long count500 = statuses.stream().filter(s -> s >= 500).count();

        assertThat(count201).isEqualTo(1);
        assertThat(count409).isEqualTo(9);
        assertThat(count500).isEqualTo(0);
    }

    /**
     * A3：2 线程并发更新同一版本标签 → 1×200 + 1×409（CONCURRENT_CONFLICT）。
     */
    @Test
    void a3ConcurrentUpdateSameVersionShouldReturnOne200AndOne409() throws Exception {
        TagVo created = createTagViaHttp("乐观锁-" + UUID.randomUUID().toString().substring(0, 6));
        assertThat(created.version()).isEqualTo(0);

        List<ResponseEntity<String>> responses = runConcurrently(2, () -> {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<Map<String, Object>> req = new HttpEntity<>(
                    Map.of("description", "更新-" + Thread.currentThread().getId(), "version", 0),
                    headers);
            return restTemplate.exchange("/api/tags/" + created.id(), HttpMethod.PUT, req, String.class);
        });

        long count200 = responses.stream().filter(r -> r.getStatusCode() == HttpStatus.OK).count();
        long count409 = responses.stream().filter(r -> r.getStatusCode() == HttpStatus.CONFLICT).count();

        assertThat(count200).isEqualTo(1);
        assertThat(count409).isEqualTo(1);
        String conflictBody = responses.stream()
                .filter(r -> r.getStatusCode() == HttpStatus.CONFLICT)
                .findFirst()
                .orElseThrow()
                .getBody();
        assertThat(conflictBody).contains("CONCURRENT_CONFLICT");
    }

    /**
     * A4：幂等键重放（同 key 同指纹返回同一快照；不同指纹返回 422；IN_PROGRESS 返回 409）。
     */
    @Test
    void a4IdempotencyKeyReplayMismatchAndInProgress() {
        String idemKey = "idem-" + UUID.randomUUID();
        String tagName = "幂等标签-" + UUID.randomUUID().toString().substring(0, 6);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", idemKey);
        HttpEntity<Map<String, String>> req = new HttpEntity<>(
                Map.of("name", tagName, "description", "首次请求"),
                headers);

        // 1. 首次创建 → 201
        ResponseEntity<TagVo> first = restTemplate.postForEntity("/api/tags", req, TagVo.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(first.getBody()).isNotNull();

        // 2. 同 key 同请求体重放 → 201 且返回完全相同的 id
        ResponseEntity<TagVo> replay = restTemplate.postForEntity("/api/tags", req, TagVo.class);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replay.getBody()).isNotNull();
        assertThat(replay.getBody().id()).isEqualTo(first.getBody().id());

        // 数据库中只存在 1 条记录
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM l1_tag WHERE name = ?", Integer.class, tagName);
        assertThat(count).isEqualTo(1);

        // 3. 同 key 不同请求体 → 422 IDEMPOTENCY_KEY_MISMATCH
        HttpEntity<Map<String, String>> mismatchReq = new HttpEntity<>(
                Map.of("name", tagName + "-修改", "description", "篡改内容"),
                headers);
        ResponseEntity<String> mismatchResp = restTemplate.postForEntity("/api/tags", mismatchReq, String.class);
        assertThat(mismatchResp.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(mismatchResp.getBody()).contains("IDEMPOTENCY_KEY_MISMATCH");

        // 4. IN_PROGRESS 状态下重放 → 409 IDEMPOTENCY_IN_PROGRESS
        String inProgressKey = "idem-in-progress-" + UUID.randomUUID();
        com.aiexplorer.researchagent.api.request.l1Tag.CreateTagRequestDto inProgressDto =
                new com.aiexplorer.researchagent.api.request.l1Tag.CreateTagRequestDto();
        inProgressDto.setName("正在处理中标签");
        inProgressDto.setDescription("x");
        IdempotencyRecordEntity inProgress = new IdempotencyRecordEntity();
        inProgress.setIdemKey(inProgressKey);
        inProgress.setRequestFingerprint(
                idempotencyService.computeFingerprint("POST", "/api/tags", inProgressDto));
        inProgress.setStatus(IdempotencyService.STATUS_IN_PROGRESS);
        OffsetDateTime now = OffsetDateTime.now();
        inProgress.setCreateTime(now);
        inProgress.setExpireTime(now.plusHours(1));
        idempotencyRecordRepository.insert(inProgress);

        HttpHeaders inProgressHeaders = new HttpHeaders();
        inProgressHeaders.setContentType(MediaType.APPLICATION_JSON);
        inProgressHeaders.set("Idempotency-Key", inProgressKey);
        HttpEntity<Map<String, String>> inProgressReq = new HttpEntity<>(
                Map.of("name", "正在处理中标签", "description", "x"),
                inProgressHeaders);
        ResponseEntity<String> inProgressResp = restTemplate.postForEntity("/api/tags", inProgressReq, String.class);
        assertThat(inProgressResp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(inProgressResp.getBody()).contains("IDEMPOTENCY_IN_PROGRESS");

        // 5. 超时僵尸 IN_PROGRESS（createTime 超过 5 分钟前）→ 自动清理并重新执行成功（201）
        String staleKey = "idem-stale-" + UUID.randomUUID();
        String staleTagName = "自愈标签-" + UUID.randomUUID().toString().substring(0, 6);
        com.aiexplorer.researchagent.api.request.l1Tag.CreateTagRequestDto staleDto =
                new com.aiexplorer.researchagent.api.request.l1Tag.CreateTagRequestDto();
        staleDto.setName(staleTagName);
        staleDto.setDescription("x");
        IdempotencyRecordEntity stale = new IdempotencyRecordEntity();
        stale.setIdemKey(staleKey);
        stale.setRequestFingerprint(idempotencyService.computeFingerprint("POST", "/api/tags", staleDto));
        stale.setStatus(IdempotencyService.STATUS_IN_PROGRESS);
        stale.setCreateTime(now.minusMinutes(6));
        stale.setExpireTime(now.plusHours(1));
        idempotencyRecordRepository.insert(stale);

        HttpHeaders staleHeaders = new HttpHeaders();
        staleHeaders.setContentType(MediaType.APPLICATION_JSON);
        staleHeaders.set("Idempotency-Key", staleKey);
        HttpEntity<Map<String, String>> staleReq = new HttpEntity<>(
                Map.of("name", staleTagName, "description", "x"),
                staleHeaders);
        ResponseEntity<TagVo> staleResp = restTemplate.postForEntity("/api/tags", staleReq, TagVo.class);
        assertThat(staleResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(staleResp.getBody()).isNotNull();
        assertThat(staleResp.getBody().name()).isEqualTo(staleTagName);

        // 6. 泛型响应重放（TypeReference<PageResponse<TagVo>>）→ 保留内部元素类型 TagVo 而非 LinkedHashMap
        String genericKey = "idem-generic-" + UUID.randomUUID();
        TypeReference<PageResponse<TagVo>> pageType = new TypeReference<>() {};
        PageResponse<TagVo> firstPage = idempotencyService.execute(
                genericKey, "POST", "/api/tags/batch", Map.of("k", "v"), HttpStatus.OK, pageType,
                () -> new PageResponse<>(List.of(staleResp.getBody()), 0, 10, 1L, 1));
        PageResponse<TagVo> replayPage = idempotencyService.execute(
                genericKey, "POST", "/api/tags/batch", Map.of("k", "v"), HttpStatus.OK, pageType,
                () -> {
                    throw new AssertionError("重放时不应再次执行业务 lambda");
                });
        assertThat(replayPage.content()).hasSize(1);
        assertThat(replayPage.content().get(0)).isInstanceOf(TagVo.class);
        assertThat(replayPage.content().get(0).id()).isEqualTo(firstPage.content().get(0).id());
        assertThat(idempotencyRecordRepository.findByKey(genericKey).getResponseStatus()).isEqualTo(200);
    }

    /**
     * A5：分布式锁（lite 下为 ReentrantLock 降级）两线程抢同一把锁 → 只有一个能拿到锁执行。
     */
    @Test
    void a5DistributedLockOnlyOneThreadCanAcquire() throws Exception {
        String lockKey = "rename-" + UUID.randomUUID();
        AtomicInteger acquiredCount = new AtomicInteger(0);
        CountDownLatch holdLatch = new CountDownLatch(1);
        CountDownLatch bothTriedLatch = new CountDownLatch(2);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Boolean> task = () -> {
                String token = tagDistributedLock.tryLock(lockKey, Duration.ofSeconds(5));
                bothTriedLatch.countDown();
                if (token != null) {
                    acquiredCount.incrementAndGet();
                    holdLatch.await();
                    tagDistributedLock.unlock(lockKey, token);
                    return true;
                }
                return false;
            };
            Future<Boolean> f1 = pool.submit(task);
            Future<Boolean> f2 = pool.submit(task);
            bothTriedLatch.await();
            holdLatch.countDown();

            boolean r1 = f1.get();
            boolean r2 = f2.get();
            assertThat(acquiredCount.get()).isEqualTo(1);
            assertThat(r1 ^ r2).isTrue();
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * A6（扩展）：无感防重（@PreventRepeatSubmit）—— 前端不传任何幂等键，
     * 3 秒内提交相同参数自动拦截返回 429 REPEAT_SUBMIT；不同参数正常放行返回 201。
     */
    @Test
    void a6PreventRepeatSubmitWithoutFrontendKey() {
        String tagName = "无感防重-" + UUID.randomUUID().toString().substring(0, 6);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-User-Id", "user-42");

        HttpEntity<Map<String, String>> req = new HttpEntity<>(
                Map.of("name", tagName, "description", "无感防重测试"),
                headers);

        // 1. 首次提交 → 201
        ResponseEntity<TagVo> first = restTemplate.postForEntity("/api/tags/submit", req, TagVo.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // 2. 3 秒内同用户同参数再次提交（不带任何幂等键）→ AOP 无感拦截返回 429 REPEAT_SUBMIT
        ResponseEntity<String> repeat = restTemplate.postForEntity("/api/tags/submit", req, String.class);
        assertThat(repeat.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(repeat.getBody()).contains("REPEAT_SUBMIT");

        // 3. 同用户提交不同参数 → 正常放行返回 201（不误杀）
        HttpEntity<Map<String, String>> differentReq = new HttpEntity<>(
                Map.of("name", tagName + "-新", "description", "不同内容"),
                headers);
        ResponseEntity<TagVo> different = restTemplate.postForEntity("/api/tags/submit", differentReq, TagVo.class);
        assertThat(different.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    private TagVo createTagViaHttp(String name) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, String>> req = new HttpEntity<>(
                Map.of("name", name, "description", "测试"),
                headers);
        ResponseEntity<TagVo> resp = restTemplate.postForEntity("/api/tags", req, TagVo.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return resp.getBody();
    }

    private <T> List<T> runConcurrently(int threads, Callable<T> action) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return action.call();
                }));
            }
            ready.await();
            start.countDown();
            List<T> results = new ArrayList<>(threads);
            for (Future<T> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
