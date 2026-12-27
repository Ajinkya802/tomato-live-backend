package com.tomato.live.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.common.ApiException;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;

@Service
public class PaymentWebhookService {

    private static final Logger log = LoggerFactory.getLogger(PaymentWebhookService.class);

    private final HmacSignatureVerifier verifier;
    private final ProcessedWebhookEventRepository eventRepository;
    private final OrderService orderService;
    private final ObjectMapper objectMapper;

    public PaymentWebhookService(HmacSignatureVerifier verifier,
                                 ProcessedWebhookEventRepository eventRepository,
                                 OrderService orderService,
                                 ObjectMapper objectMapper) {
        this.verifier = verifier;
        this.eventRepository = eventRepository;
        this.orderService = orderService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public Map<String, Object> handleWebhook(String signatureHeader, byte[] rawBody) {
        // 1. Verify HMAC-SHA256 signature & timestamp tolerance on EXACT raw request bytes
        verifier.verify(signatureHeader, rawBody);

        // 2. Parse payload
        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (Exception ex) {
            throw ApiException.badRequest("INVALID_JSON", "Malformed webhook JSON body");
        }

        String eventId = text(root, "id");
        String eventType = text(root, "type");
        JsonNode data = root.get("data");
        String orderId = data != null ? text(data, "order_id") : null;

        if (eventId == null || eventId.isBlank()) {
            throw ApiException.badRequest("MISSING_EVENT_ID", "Webhook event 'id' is required");
        }
        if (eventType == null || eventType.isBlank()) {
            throw ApiException.badRequest("MISSING_EVENT_TYPE", "Webhook event 'type' is required");
        }
        if (orderId == null || orderId.isBlank()) {
            throw ApiException.badRequest("MISSING_ORDER_ID", "Webhook 'data.order_id' is required");
        }

        // Validate amount if provided
        if (data.has("amount") && !data.get("amount").isNull()) {
            double amount = data.get("amount").asDouble(-1);
            if (amount < 0) {
                throw ApiException.badRequest("INVALID_AMOUNT", "Payment amount must be non-negative");
            }
        }

        // 3. Idempotent deduplication by event id
        Optional<ProcessedWebhookEvent> existing = eventRepository.findById(eventId);
        if (existing.isPresent()) {
            log.info("Ignoring replayed/duplicate webhook event {} for order {}", eventId, orderId);
            return Map.of(
                    "received", true,
                    "duplicate", true,
                    "event_id", eventId,
                    "order_id", orderId
            );
        }

        String payloadHash = sha256Hex(rawBody);
        try {
            eventRepository.saveAndFlush(new ProcessedWebhookEvent(eventId, eventType, orderId, payloadHash));
        } catch (DataIntegrityViolationException dup) {
            return Map.of(
                    "received", true,
                    "duplicate", true,
                    "event_id", eventId,
                    "order_id", orderId
            );
        }

        // 4. Process supported payment events
        if ("payment.succeeded".equals(eventType)) {
            Order order = orderService.markPaymentSucceededAndAccept(orderId, eventId);
            log.info("Webhook {} processed: order {} -> payment={}, status={}",
                    eventId, orderId, order.getPaymentStatus(), order.getStatus());
            return Map.of(
                    "received", true,
                    "duplicate", false,
                    "event_id", eventId,
                    "order_id", order.getId(),
                    "status", order.getStatus().name(),
                    "payment_status", order.getPaymentStatus().name()
            );
        } else if ("payment.failed".equals(eventType)) {
            Order order = orderService.markPaymentFailed(orderId, eventId);
            return Map.of(
                    "received", true,
                    "duplicate", false,
                    "event_id", eventId,
                    "order_id", order.getId(),
                    "status", order.getStatus().name(),
                    "payment_status", order.getPaymentStatus().name()
            );
        }

        log.info("Acknowledged unsupported webhook event type '{}' (id={})", eventType, eventId);
        return Map.of(
                "received", true,
                "duplicate", false,
                "ignored", true,
                "event_id", eventId,
                "type", eventType
        );
    }

    private static String text(JsonNode node, String field) {
        JsonNode child = node.get(field);
        return (child != null && child.isTextual()) ? child.asText() : null;
    }

    private static String sha256Hex(byte[] body) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(body));
        } catch (Exception ex) {
            return HexFormat.of().formatHex(String.valueOf(body.length).getBytes(StandardCharsets.UTF_8));
        }
    }
}
