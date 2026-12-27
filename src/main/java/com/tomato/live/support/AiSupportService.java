package com.tomato.live.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.auth.AuthenticatedUser;
import com.tomato.live.config.AppProperties;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderService;
import com.tomato.live.order.OrderStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

@Service
public class AiSupportService {

    private static final Logger log = LoggerFactory.getLogger(AiSupportService.class);

    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final OrderSupportTools tools;
    private final AppProperties properties;
    private final RestClient.Builder restClientBuilder;
    private final ObjectMapper objectMapper;

    public AiSupportService(OrderService orderService,
                            OrderRepository orderRepository,
                            OrderSupportTools tools,
                            AppProperties properties,
                            RestClient.Builder restClientBuilder,
                            ObjectMapper objectMapper) {
        this.orderService = orderService;
        this.orderRepository = orderRepository;
        this.tools = tools;
        this.properties = properties;
        this.restClientBuilder = restClientBuilder;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public SupportDtos.AskSupportResponse ask(SupportDtos.AskSupportRequest req, AuthenticatedUser caller) {
        Order order = orderService.getAuthorizedOrder(req.orderId(), caller);

        // Execute live grounded tools directly from DB/location store
        List<SupportDtos.ToolCallRecord> toolCalls = new ArrayList<>();
        Map<String, Object> arg = Map.of("order_id", order.getId());

        Map<String, Object> statusData = tools.getOrderStatus(order);
        toolCalls.add(new SupportDtos.ToolCallRecord("get_order_status", arg, statusData));

        Map<String, Object> locationData = tools.getRiderLocationAndEta(order);
        toolCalls.add(new SupportDtos.ToolCallRecord("get_rider_location_and_eta", arg, locationData));

        Map<String, Object> dispatchData = tools.getDispatchAttempts(order);
        toolCalls.add(new SupportDtos.ToolCallRecord("get_dispatch_attempts", arg, dispatchData));

        Map<String, Object> timelineData = tools.getOrderTimeline(order);
        toolCalls.add(new SupportDtos.ToolCallRecord("get_order_timeline", arg, timelineData));

        Map<String, Object> delayData = tools.classifyDelayReason(order);
        toolCalls.add(new SupportDtos.ToolCallRecord("classify_delay_reason", arg, delayData));

        DelayReason delayReason = DelayReason.valueOf(String.valueOf(delayData.get("delay_reason")));
        String delayExplanation = String.valueOf(delayData.get("explanation"));
        Integer etaSeconds = locationData.get("eta_seconds") instanceof Number n ? n.intValue() : null;

        String mode = "deterministic_tools";
        String answer = buildGroundedAnswer(req.question(), order, statusData, locationData, dispatchData, delayReason, delayExplanation);

        if (properties.getLlm().isConfigured()) {
            Optional<String> llmAnswer = tryLlmSynthesis(req.question(), toolCalls, order.getStatus().name());
            if (llmAnswer.isPresent()) {
                answer = llmAnswer.get();
                mode = "llm_with_tools";
            }
        }

        return new SupportDtos.AskSupportResponse(
                order.getId(),
                req.question(),
                answer,
                order.getStatus().name(),
                order.getPaymentStatus().name(),
                etaSeconds,
                delayReason,
                delayExplanation,
                true,
                mode,
                toolCalls
        );
    }

    @Transactional(readOnly = true)
    public SupportDtos.OpsDelaysResponse getOpsDelaySummary() {
        List<Order> active = orderRepository.findByStatusIn(List.of(
                OrderStatus.PLACED, OrderStatus.ACCEPTED, OrderStatus.READY, OrderStatus.PICKED_UP));

        Map<String, Long> counts = new LinkedHashMap<>();
        List<SupportDtos.DelaySummaryItem> items = new ArrayList<>();
        int delayedCount = 0;
        Instant now = Instant.now();

        for (Order order : active) {
            Map<String, Object> result = tools.classifyDelayReason(order);
            DelayReason reason = DelayReason.valueOf(String.valueOf(result.get("delay_reason")));
            counts.merge(reason.name(), 1L, Long::sum);
            if (reason != DelayReason.NO_DELAY) {
                delayedCount++;
            }
            items.add(new SupportDtos.DelaySummaryItem(
                    order.getId(),
                    order.getStatus().name(),
                    reason,
                    String.valueOf(result.get("explanation")),
                    Duration.between(order.getCreatedAt(), now).getSeconds(),
                    order.getDispatchAttempts(),
                    order.getRiderId()
            ));
        }

        return new SupportDtos.OpsDelaysResponse(active.size(), delayedCount, counts, items);
    }

    private String buildGroundedAnswer(String question,
                                       Order order,
                                       Map<String, Object> statusData,
                                       Map<String, Object> locationData,
                                       Map<String, Object> dispatchData,
                                       DelayReason delayReason,
                                       String delayExplanation) {
        String q = question.toLowerCase(Locale.ROOT);
        int etaMinutes = ((Number) locationData.getOrDefault("eta_minutes", 0)).intValue();
        int etaSeconds = ((Number) locationData.getOrDefault("eta_seconds", 0)).intValue();
        boolean riderOnline = Boolean.TRUE.equals(locationData.get("rider_online"));

        StringBuilder sb = new StringBuilder();
        sb.append("Order ").append(order.getId())
                .append(" is currently ").append(order.getStatus().name())
                .append(" (payment: ").append(order.getPaymentStatus().name())
                .append(", total: ").append(order.getTotal()).append(").");

        if (order.getStatus() == OrderStatus.DELIVERED) {
            sb.append(" It has already been delivered.");
            return sb.toString();
        }
        if (order.getStatus() == OrderStatus.CANCELLED) {
            sb.append(" ").append(delayExplanation);
            return sb.toString();
        }

        if (order.getRiderId() != null) {
            sb.append(" Rider ").append(order.getRiderId())
                    .append(riderOnline ? " is online" : " appears offline (no recent GPS ping)");
            if (locationData.containsKey("lat")) {
                sb.append(String.format(Locale.ROOT, " at (%.4f, %.4f)",
                        ((Number) locationData.get("lat")).doubleValue(),
                        ((Number) locationData.get("lng")).doubleValue()));
            }
            sb.append(".");
        } else if (order.getStatus() == OrderStatus.READY) {
            sb.append(" No rider is assigned yet (dispatch attempts: ")
                    .append(dispatchData.get("dispatch_attempts"))
                    .append(", expired offers: ")
                    .append(dispatchData.get("expired_offers"))
                    .append(").");
        }

        if (etaSeconds > 0) {
            sb.append(" Current ETA is approximately ").append(etaMinutes)
                    .append(" min (").append(etaSeconds).append("s).");
        }

        if (q.contains("late") || q.contains("delay") || q.contains("why") || delayReason != DelayReason.NO_DELAY) {
            sb.append(" Delay classification: ").append(delayReason.name()).append(" — ").append(delayExplanation);
        }

        return sb.toString();
    }

    private Optional<String> tryLlmSynthesis(String question,
                                             List<SupportDtos.ToolCallRecord> toolCalls,
                                             String authoritativeStatus) {
        try {
            String toolContext = objectMapper.writeValueAsString(toolCalls);
            String systemPrompt = "You are Tomato Live support assistant. Answer strictly from the provided tool outputs. "
                    + "NEVER invent or alter the order status, rider ID, total, or ETA. "
                    + "Authoritative order status is: " + authoritativeStatus + ". Keep answers concise (2-3 sentences).";

            Map<String, Object> body = Map.of(
                    "model", properties.getLlm().getModel(),
                    "temperature", 0.0,
                    "messages", List.of(
                            Map.of("role", "system", "content", systemPrompt),
                            Map.of("role", "user", "content",
                                    "Customer question: " + question + "\n\nTool outputs JSON:\n" + toolContext)
                    )
            );

            String baseUrl = properties.getLlm().getBaseUrl().replaceAll("/+$", "");
            String response = restClientBuilder.build()
                    .post()
                    .uri(baseUrl + "/chat/completions")
                    .header("Authorization", "Bearer " + properties.getLlm().getApiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);

            JsonNode root = objectMapper.readTree(response);
            String content = root.path("choices").path(0).path("message").path("content").asText("");
            if (!content.isBlank() && content.toUpperCase(Locale.ROOT).contains(authoritativeStatus)) {
                return Optional.of(content.trim());
            }
            return Optional.empty();
        } catch (Exception ex) {
            log.warn("LLM synthesis unavailable, falling back to deterministic grounded answer: {}", ex.getMessage());
            return Optional.empty();
        }
    }
}
