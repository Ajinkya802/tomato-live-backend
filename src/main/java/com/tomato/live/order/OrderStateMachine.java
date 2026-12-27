package com.tomato.live.order;

import com.tomato.live.auth.Role;
import com.tomato.live.common.ApiException;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Explicit finite state machine enforcing legal order lifecycle transitions and role guards.
 */
public final class OrderStateMachine {

    private static final Map<OrderStatus, Set<OrderStatus>> ALLOWED_TRANSITIONS = new EnumMap<>(OrderStatus.class);

    static {
        ALLOWED_TRANSITIONS.put(OrderStatus.PLACED, EnumSet.of(OrderStatus.ACCEPTED, OrderStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(OrderStatus.ACCEPTED, EnumSet.of(OrderStatus.READY, OrderStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(OrderStatus.READY, EnumSet.of(OrderStatus.PICKED_UP, OrderStatus.CANCELLED));
        ALLOWED_TRANSITIONS.put(OrderStatus.PICKED_UP, EnumSet.of(OrderStatus.DELIVERED));
        ALLOWED_TRANSITIONS.put(OrderStatus.DELIVERED, EnumSet.noneOf(OrderStatus.class));
        ALLOWED_TRANSITIONS.put(OrderStatus.CANCELLED, EnumSet.noneOf(OrderStatus.class));
    }

    private OrderStateMachine() {}

    public static boolean canTransition(OrderStatus from, OrderStatus to) {
        Set<OrderStatus> allowed = ALLOWED_TRANSITIONS.get(from);
        return allowed != null && allowed.contains(to);
    }

    public static void assertTransitionAllowed(OrderStatus from, OrderStatus to, PaymentStatus paymentStatus) {
        if (from == to) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION",
                    "Order is already in status " + from);
        }
        if (!canTransition(from, to)) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION",
                    "Cannot transition order from " + from + " to " + to);
        }
        if (to == OrderStatus.ACCEPTED && paymentStatus != PaymentStatus.SUCCEEDED) {
            throw ApiException.conflict("PAYMENT_REQUIRED",
                    "Order cannot be accepted until payment succeeds (current payment status: " + paymentStatus + ")");
        }
    }

    public static void assertRoleAllowed(OrderStatus from, OrderStatus to, Role role) {
        if (role == Role.ADMIN) {
            return;
        }
        boolean allowed = switch (to) {
            case ACCEPTED, READY -> role == Role.RESTAURANT;
            case PICKED_UP, DELIVERED -> role == Role.RIDER;
            case CANCELLED -> switch (from) {
                case PLACED, ACCEPTED -> role == Role.CUSTOMER || role == Role.RESTAURANT;
                case READY -> role == Role.RESTAURANT;
                default -> false;
            };
            default -> false;
        };
        if (!allowed) {
            throw ApiException.forbidden("ROLE_NOT_ALLOWED",
                    "Role " + role + " is not permitted to transition an order from " + from + " to " + to);
        }
    }
}
