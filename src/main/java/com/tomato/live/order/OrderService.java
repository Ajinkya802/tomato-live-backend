package com.tomato.live.order;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.auth.AuthenticatedUser;
import com.tomato.live.auth.Role;
import com.tomato.live.auth.User;
import com.tomato.live.auth.UserRepository;
import com.tomato.live.common.ApiException;
import com.tomato.live.common.GeoUtils;
import com.tomato.live.dispatch.DispatchService;
import com.tomato.live.dispatch.SurgePricingService;
import com.tomato.live.tracking.EtaService;
import com.tomato.live.tracking.TrackingHub;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

@Service
public class OrderService {

    private static final double DEFAULT_LAT = 12.9716;
    private static final double DEFAULT_LNG = 77.5946;

    private final OrderRepository orderRepository;
    private final OrderEventRepository orderEventRepository;
    private final UserRepository userRepository;
    private final DispatchService dispatchService;
    private final SurgePricingService surgePricingService;
    private final EtaService etaService;
    private final TrackingHub trackingHub;
    private final ObjectMapper objectMapper;

    public OrderService(OrderRepository orderRepository,
                        OrderEventRepository orderEventRepository,
                        UserRepository userRepository,
                        DispatchService dispatchService,
                        SurgePricingService surgePricingService,
                        EtaService etaService,
                        TrackingHub trackingHub,
                        ObjectMapper objectMapper) {
        this.orderRepository = orderRepository;
        this.orderEventRepository = orderEventRepository;
        this.userRepository = userRepository;
        this.dispatchService = dispatchService;
        this.surgePricingService = surgePricingService;
        this.etaService = etaService;
        this.trackingHub = trackingHub;
        this.objectMapper = objectMapper;
    }

    public record CreateOrderResult(OrderDtos.OrderResponse order, boolean replayed) {}

    @Transactional
    public CreateOrderResult createOrder(OrderDtos.CreateOrderRequest req,
                                         String idempotencyKey,
                                         AuthenticatedUser caller) {
        if (!caller.isCustomer() && !caller.isAdmin()) {
            throw ApiException.forbidden("FORBIDDEN", "Only customers or admins can place orders");
        }
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw ApiException.badRequest("MISSING_IDEMPOTENCY_KEY",
                    "Header 'Idempotency-Key' is required for creating orders");
        }
        String cleanKey = idempotencyKey.trim();
        if (cleanKey.length() > 128) {
            throw ApiException.badRequest("INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must be at most 128 characters");
        }

        String requestHash = hashRequest(req);
        Optional<Order> existing = orderRepository.findByCustomerIdAndIdempotencyKey(caller.id(), cleanKey);
        if (existing.isPresent()) {
            return verifyIdempotentMatch(existing.get(), requestHash);
        }

        // Resolve pickup & dropoff coordinates with sensible fallbacks
        User restaurant = userRepository.findById(req.restaurantId()).orElse(null);
        User customer = userRepository.findById(caller.id()).orElse(null);

        double pickupLat = firstNonNull(
                req.pickup() != null ? req.pickup().lat() : null,
                req.pickupLat(),
                restaurant != null ? restaurant.getDefaultLat() : null,
                DEFAULT_LAT
        );
        double pickupLng = firstNonNull(
                req.pickup() != null ? req.pickup().lng() : null,
                req.pickupLng(),
                restaurant != null ? restaurant.getDefaultLng() : null,
                DEFAULT_LNG
        );
        double dropoffLat = firstNonNull(
                req.dropoff() != null ? req.dropoff().lat() : null,
                req.dropoffLat(),
                customer != null ? customer.getDefaultLat() : null,
                pickupLat + 0.015
        );
        double dropoffLng = firstNonNull(
                req.dropoff() != null ? req.dropoff().lng() : null,
                req.dropoffLng(),
                customer != null ? customer.getDefaultLng() : null,
                pickupLng + 0.015
        );

        if (!GeoUtils.isValidCoordinates(pickupLat, pickupLng)
                || !GeoUtils.isValidCoordinates(dropoffLat, dropoffLng)) {
            throw ApiException.badRequest("INVALID_COORDINATES", "Pickup or dropoff coordinates are invalid");
        }

        List<OrderDtos.OrderItemDto> items = req.items() != null ? req.items() : List.of();
        BigDecimal total = computeTotal(items, req.total());
        String itemsJson = writeItemsJson(items);

        Order order = Order.create(
                caller.id(),
                req.restaurantId(),
                total,
                itemsJson,
                cleanKey,
                requestHash,
                pickupLat,
                pickupLng,
                dropoffLat,
                dropoffLng,
                req.deliveryAddress(),
                req.notes()
        );
        order.setSurgeMultiplier(surgePricingService.currentMultiplier());
        order.setEtaSeconds(etaService.estimateEtaSeconds(order, null));

        try {
            orderRepository.saveAndFlush(order);
        } catch (DataIntegrityViolationException dup) {
            // Concurrent duplicate request with identical Idempotency-Key
            Order winner = orderRepository.findByCustomerIdAndIdempotencyKey(caller.id(), cleanKey)
                    .orElseThrow(() -> dup);
            return verifyIdempotentMatch(winner, requestHash);
        }

        orderEventRepository.save(new OrderEvent(
                order.getId(),
                "ORDER_PLACED",
                null,
                OrderStatus.PLACED.name(),
                caller.id(),
                caller.role().name(),
                "Order created with idempotency key"
        ));

        return new CreateOrderResult(toResponse(order), false);
    }

    @Transactional(readOnly = true)
    public OrderDtos.OrderResponse getOrder(String orderId, AuthenticatedUser caller) {
        Order order = getAuthorizedOrder(orderId, caller);
        return toResponse(order);
    }

    @Transactional(readOnly = true)
    public Order getAuthorizedOrder(String orderId, AuthenticatedUser caller) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "Order not found: " + orderId));
        if (caller.isAdmin()) return order;
        boolean allowed = switch (caller.role()) {
            case CUSTOMER -> order.getCustomerId().equals(caller.id());
            case RESTAURANT -> order.getRestaurantId().equals(caller.id());
            case RIDER -> caller.id().equals(order.getRiderId());
            case ADMIN -> true;
        };
        if (!allowed) {
            throw ApiException.forbidden("FORBIDDEN", "You do not have access to order " + orderId);
        }
        return order;
    }

    @Transactional
    public OrderDtos.OrderResponse updateStatus(String orderId,
                                                OrderStatus targetStatus,
                                                String reason,
                                                AuthenticatedUser caller) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "Order not found: " + orderId));

        OrderStatus current = order.getStatus();
        OrderStateMachine.assertRoleAllowed(current, targetStatus, caller.role());
        verifyActorOwnership(order, targetStatus, caller);
        OrderStateMachine.assertTransitionAllowed(current, targetStatus, order.getPaymentStatus());

        applyTransition(order, targetStatus, caller.id(), caller.role().name(), reason);
        return toResponse(order);
    }

    /**
     * Called by PaymentWebhookService after HMAC signature verification & idempotency check.
     */
    @Transactional
    public Order markPaymentSucceededAndAccept(String orderId, String eventId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "Order not found: " + orderId));

        order.setPaymentStatus(PaymentStatus.SUCCEEDED);
        order.touch();

        orderEventRepository.save(new OrderEvent(
                order.getId(),
                "PAYMENT_SUCCEEDED",
                order.getStatus().name(),
                order.getStatus().name(),
                "payment_provider",
                "SYSTEM",
                "Payment webhook processed: " + eventId
        ));

        if (order.getStatus() == OrderStatus.PLACED) {
            applyTransition(order, OrderStatus.ACCEPTED, "payment_provider", "SYSTEM",
                    "Auto-accepted after verified payment " + eventId);
        } else {
            orderRepository.save(order);
        }
        return order;
    }

    @Transactional
    public Order markPaymentFailed(String orderId, String eventId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> ApiException.notFound("ORDER_NOT_FOUND", "Order not found: " + orderId));
        order.setPaymentStatus(PaymentStatus.FAILED);
        order.touch();
        orderRepository.save(order);

        orderEventRepository.save(new OrderEvent(
                order.getId(),
                "PAYMENT_FAILED",
                order.getStatus().name(),
                order.getStatus().name(),
                "payment_provider",
                "SYSTEM",
                "Payment failed webhook: " + eventId
        ));
        afterCommitPublishStatus(order);
        return order;
    }

    @Transactional(readOnly = true)
    public List<OrderDtos.OrderResponse> listMyOrders(AuthenticatedUser caller) {
        List<Order> orders = switch (caller.role()) {
            case CUSTOMER -> orderRepository.findByCustomerIdOrderByCreatedAtDesc(caller.id());
            case RESTAURANT -> orderRepository.findByRestaurantIdOrderByCreatedAtDesc(caller.id());
            case RIDER -> orderRepository.findByRiderIdAndStatusIn(caller.id(),
                    List.of(OrderStatus.READY, OrderStatus.PICKED_UP, OrderStatus.DELIVERED));
            case ADMIN -> orderRepository.findAll();
        };
        return orders.stream().map(this::toResponse).toList();
    }

    private void applyTransition(Order order, OrderStatus target, String actorId, String actorRole, String note) {
        OrderStatus from = order.getStatus();
        Instant now = Instant.now();
        order.setStatus(target);
        order.touch();

        switch (target) {
            case ACCEPTED -> order.setAcceptedAt(now);
            case READY -> order.setReadyAt(now);
            case PICKED_UP -> order.setPickedUpAt(now);
            case DELIVERED -> {
                order.setDeliveredAt(now);
                order.setEtaSeconds(0);
                dispatchService.releaseRiderCapacity(order.getRiderId());
            }
            case CANCELLED -> {
                order.setCancelledAt(now);
                order.setCancelReason(note);
                order.setEtaSeconds(0);
                dispatchService.cancelPendingOffersForOrder(order.getId());
                if (order.getRiderId() != null) {
                    dispatchService.releaseRiderCapacity(order.getRiderId());
                }
            }
            default -> {}
        }

        if (target != OrderStatus.DELIVERED && target != OrderStatus.CANCELLED) {
            order.setEtaSeconds(etaService.estimateEtaSeconds(order, null));
        }

        orderRepository.save(order);
        orderEventRepository.save(new OrderEvent(
                order.getId(),
                "STATUS_" + target.name(),
                from.name(),
                target.name(),
                actorId,
                actorRole,
                note != null ? note : "Transitioned " + from + " -> " + target
        ));

        afterCommitPublishStatus(order);

        // Trigger async dispatch worker strictly AFTER transaction commit — never inside HTTP thread!
        if (target == OrderStatus.READY) {
            dispatchService.enqueueAfterCommit(order.getId(), "order_ready");
        }
    }

    private void verifyActorOwnership(Order order, OrderStatus target, AuthenticatedUser caller) {
        if (caller.role() == Role.ADMIN) return;
        switch (caller.role()) {
            case CUSTOMER -> {
                if (!order.getCustomerId().equals(caller.id())) {
                    throw ApiException.forbidden("FORBIDDEN", "Not the owner of this order");
                }
            }
            case RESTAURANT -> {
                if (!order.getRestaurantId().equals(caller.id())) {
                    throw ApiException.forbidden("FORBIDDEN", "Order belongs to a different restaurant");
                }
            }
            case RIDER -> {
                if (!caller.id().equals(order.getRiderId())) {
                    throw ApiException.forbidden("FORBIDDEN", "Only the assigned rider can update this order");
                }
            }
            default -> {}
        }
    }

    private CreateOrderResult verifyIdempotentMatch(Order existing, String requestHash) {
        if (!existing.getRequestHash().equals(requestHash)) {
            throw ApiException.conflict("IDEMPOTENCY_CONFLICT",
                    "Idempotency-Key was already used with a different request payload");
        }
        return new CreateOrderResult(toResponse(existing), true);
    }

    private BigDecimal computeTotal(List<OrderDtos.OrderItemDto> items, BigDecimal explicitTotal) {
        if (items != null && !items.isEmpty()) {
            BigDecimal sum = BigDecimal.ZERO;
            boolean hasPrice = false;
            for (OrderDtos.OrderItemDto item : items) {
                if (item.price() != null) {
                    hasPrice = true;
                    sum = sum.add(item.price().multiply(BigDecimal.valueOf(item.effectiveQty())));
                }
            }
            if (hasPrice) {
                return sum.setScale(2, RoundingMode.HALF_UP);
            }
        }
        if (explicitTotal != null && explicitTotal.compareTo(BigDecimal.ZERO) >= 0) {
            return explicitTotal.setScale(2, RoundingMode.HALF_UP);
        }
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private String hashRequest(OrderDtos.CreateOrderRequest req) {
        try {
            String canonical = objectMapper.writeValueAsString(req);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to hash create order request", ex);
        }
    }

    private String writeItemsJson(List<OrderDtos.OrderItemDto> items) {
        try {
            return objectMapper.writeValueAsString(items);
        } catch (Exception ex) {
            return "[]";
        }
    }

    private List<OrderDtos.OrderItemDto> readItemsJson(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return objectMapper.readValue(json, new TypeReference<>() {});
        } catch (Exception ex) {
            return List.of();
        }
    }

    private void afterCommitPublishStatus(Order order) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", order.getId());
        payload.put("status", order.getStatus().name());
        payload.put("payment_status", order.getPaymentStatus().name());
        if (order.getRiderId() != null) payload.put("rider_id", order.getRiderId());
        if (order.getEtaSeconds() != null) payload.put("eta_seconds", order.getEtaSeconds());

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    trackingHub.publish(order.getId(), "status", payload);
                }
            });
        } else {
            trackingHub.publish(order.getId(), "status", payload);
        }
    }

    private static double firstNonNull(Double... values) {
        for (Double v : values) {
            if (v != null) return v;
        }
        return 0.0;
    }

    public OrderDtos.OrderResponse toResponse(Order o) {
        return new OrderDtos.OrderResponse(
                o.getId(),
                o.getCustomerId(),
                o.getRestaurantId(),
                o.getRiderId(),
                o.getStatus(),
                o.getPaymentStatus(),
                o.getTotal(),
                readItemsJson(o.getItemsJson()),
                o.getPickupLat(),
                o.getPickupLng(),
                o.getDropoffLat(),
                o.getDropoffLng(),
                o.getDeliveryAddress(),
                o.getNotes(),
                o.getEtaSeconds(),
                o.getSurgeMultiplier(),
                o.isBatched(),
                o.getDispatchAttempts(),
                o.getCancelReason(),
                o.getCreatedAt(),
                o.getUpdatedAt(),
                o.getAcceptedAt(),
                o.getReadyAt(),
                o.getAssignedAt(),
                o.getPickedUpAt(),
                o.getDeliveredAt(),
                o.getCancelledAt()
        );
    }
}
