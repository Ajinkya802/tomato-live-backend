package com.tomato.live.support;

import jakarta.validation.constraints.NotBlank;

import java.util.List;
import java.util.Map;

public final class SupportDtos {

    private SupportDtos() {}

    public record AskSupportRequest(
            @NotBlank String orderId,
            @NotBlank String question
    ) {}

    public record ToolCallRecord(
            String tool,
            Map<String, Object> arguments,
            Map<String, Object> result
    ) {}

    public record AskSupportResponse(
            String orderId,
            String question,
            String answer,
            String status,
            String paymentStatus,
            Integer etaSeconds,
            DelayReason delayReason,
            String delayExplanation,
            boolean grounded,
            String mode,
            List<ToolCallRecord> toolCalls
    ) {}

    public record DelaySummaryItem(
            String orderId,
            String status,
            DelayReason delayReason,
            String explanation,
            long ageSeconds,
            int dispatchAttempts,
            String riderId
    ) {}

    public record OpsDelaysResponse(
            int totalActiveOrders,
            int delayedOrders,
            Map<String, Long> countsByReason,
            List<DelaySummaryItem> orders
    ) {}
}
