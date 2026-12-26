package com.aiexplorer.researchagent.api.controller.outbox;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.aiexplorer.researchagent.api.vo.outbox.OutboxEventVo;
import com.aiexplorer.researchagent.api.vo.outbox.OutboxRelayResultVo;
import com.aiexplorer.researchagent.infrastructure.messaging.outbox.OutboxEventService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * A4 本地消息表（Outbox）运维可观测与手工补偿接口。
 */
@Tag(name = "A4 本地消息表（Outbox）运维", description = "查看 outbox_event 投递状态、手动触发补偿扫描与死信重放")
@RestController
@RequestMapping("/api/v1/outbox")
public class OutboxAdminController {

    private final OutboxEventService outboxEventService;

    public OutboxAdminController(OutboxEventService outboxEventService) {
        this.outboxEventService = outboxEventService;
    }

    @Operation(summary = "查询最近 Outbox 事件记录", description = "支持按状态（PENDING / SENT / DEAD）筛选，用于观测本地事务双写与补偿状态。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "查询成功")
    })
    @GetMapping("/events")
    public List<OutboxEventVo> listEvents(
            @Parameter(description = "可选状态过滤：PENDING / SENT / DEAD")
            @RequestParam(required = false) String status,
            @Parameter(description = "最大返回条数（1~200，默认 20）")
            @RequestParam(defaultValue = "20") int limit) {
        return outboxEventService.listRecentEvents(status, limit)
                .stream()
                .map(OutboxEventVo::from)
                .toList();
    }

    @Operation(summary = "手动触发一轮 Outbox 补偿扫描", description = "立即扫描到期 PENDING 事件并投递至 MQ，返回本轮投递统计与全局状态计数。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "补偿扫描执行完成")
    })
    @PostMapping("/relay")
    public OutboxRelayResultVo triggerRelay() {
        return OutboxRelayResultVo.from(outboxEventService.relayPendingBatch());
    }

    @Operation(summary = "人工重放指定 Outbox 事件", description = "将 DEAD 死信或待重试记录重置为 PENDING 并立刻尝试投递一次。")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "重放执行完成"),
            @ApiResponse(responseCode = "400", description = "事件 ID 不存在")
    })
    @PostMapping("/events/{eventId}/retry")
    public OutboxEventVo retryEvent(
            @Parameter(description = "全局唯一业务事件 ID", required = true)
            @PathVariable String eventId) {
        return OutboxEventVo.from(outboxEventService.retryEventManually(eventId));
    }
}
