package com.tomato.live.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class OrderDtos {

    private OrderDtos() {}

    public record GeoPoint(
            @NotNull Double lat,
            @NotNull Double lng
    ) {}

    public record OrderItemDto(
            @NotBlank String name,
            Integer qty,
            Integer quantity,
            @DecimalMin("0.0") BigDecimal price
    ) {
        public int effectiveQty() {
            if (qty != null && qty > 0) return qty;
            if (quantity != null && quantity > 0) return quantity;
            return 1;
        }
    }

    public record CreateOrderRequest(
            @NotBlank String restaurantId,
            @Valid List<OrderItemDto> items,
            @DecimalMin("0.0") BigDecimal total,
            Double pickupLat,
            Double pickupLng,
            Double dropoffLat,
            Double dropoffLng,
            @Valid GeoPoint pickup,
            @Valid GeoPoint dropoff,
            String deliveryAddress,
            String notes
    ) {}

    public record UpdateOrderStatusRequest(
            @NotNull OrderStatus status,
            String reason
    ) {}

    public record OrderResponse(
            String id,
            String customerId,
            String restaurantId,
            String riderId,
            OrderStatus status,
            PaymentStatus paymentStatus,
            BigDecimal total,
            List<OrderItemDto> items,
            double pickupLat,
            double pickupLng,
            double dropoffLat,
            double dropoffLng,
            String deliveryAddress,
            String notes,
            Integer etaSeconds,
            double surgeMultiplier,
            boolean batched,
            int dispatchAttempts,
            String cancelReason,
            Instant createdAt,
            Instant updatedAt,
            Instant acceptedAt,
            Instant readyAt,
            Instant assignedAt,
            Instant pickedUpAt,
            Instant deliveredAt,
            Instant cancelledAt
    ) {}
}
