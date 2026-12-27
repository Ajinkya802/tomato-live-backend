package com.tomato.live.order;

import com.tomato.live.auth.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Orders", description = "Idempotent order creation, state machine transitions, and queries")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    @PostMapping
    @Operation(summary = "Create an order idempotently (requires Idempotency-Key header)")
    public ResponseEntity<OrderDtos.OrderResponse> createOrder(
            @Parameter(description = "Unique key preventing duplicate order creation", required = true)
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody OrderDtos.CreateOrderRequest request,
            @AuthenticationPrincipal AuthenticatedUser caller) {
        OrderService.CreateOrderResult result = orderService.createOrder(request, idempotencyKey, caller);
        ResponseEntity.BodyBuilder builder = ResponseEntity
                .status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED);
        if (result.replayed()) {
            builder.header("X-Idempotent-Replay", "true");
        }
        return builder.body(result.order());
    }

    @GetMapping
    @Operation(summary = "List orders visible to the authenticated user")
    public List<OrderDtos.OrderResponse> listOrders(@AuthenticationPrincipal AuthenticatedUser caller) {
        return orderService.listMyOrders(caller);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get order details including id, status, total, and live ETA")
    public OrderDtos.OrderResponse getOrder(@PathVariable("id") String orderId,
                                            @AuthenticationPrincipal AuthenticatedUser caller) {
        return orderService.getOrder(orderId, caller);
    }

    @PostMapping("/{id}/status")
    @Operation(summary = "Transition order status according to the state machine and role guards")
    public OrderDtos.OrderResponse updateStatus(@PathVariable("id") String orderId,
                                                @Valid @RequestBody OrderDtos.UpdateOrderStatusRequest request,
                                                @AuthenticationPrincipal AuthenticatedUser caller) {
        return orderService.updateStatus(orderId, request.status(), request.reason(), caller);
    }
}
