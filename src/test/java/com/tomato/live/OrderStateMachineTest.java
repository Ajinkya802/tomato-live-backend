package com.tomato.live;

import com.tomato.live.auth.Role;
import com.tomato.live.common.ApiException;
import com.tomato.live.order.OrderStateMachine;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.order.PaymentStatus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OrderStateMachineTest {

    @Test
    void legalHappyPathTransitionsSucceed() {
        assertDoesNotThrow(() ->
                OrderStateMachine.assertTransitionAllowed(OrderStatus.PLACED, OrderStatus.ACCEPTED, PaymentStatus.SUCCEEDED));
        assertDoesNotThrow(() ->
                OrderStateMachine.assertTransitionAllowed(OrderStatus.ACCEPTED, OrderStatus.READY, PaymentStatus.SUCCEEDED));
        assertDoesNotThrow(() ->
                OrderStateMachine.assertTransitionAllowed(OrderStatus.READY, OrderStatus.PICKED_UP, PaymentStatus.SUCCEEDED));
        assertDoesNotThrow(() ->
                OrderStateMachine.assertTransitionAllowed(OrderStatus.PICKED_UP, OrderStatus.DELIVERED, PaymentStatus.SUCCEEDED));
    }

    @Test
    void acceptWithoutPaymentIsRejected() {
        ApiException ex = assertThrows(ApiException.class, () ->
                OrderStateMachine.assertTransitionAllowed(OrderStatus.PLACED, OrderStatus.ACCEPTED, PaymentStatus.PENDING));
        assertEquals("PAYMENT_REQUIRED", ex.getCode());
    }

    @Test
    void illegalTransitionsAreRejected() {
        assertThrows(ApiException.class, () ->
                OrderStateMachine.assertTransitionAllowed(OrderStatus.PLACED, OrderStatus.READY, PaymentStatus.SUCCEEDED));
        assertThrows(ApiException.class, () ->
                OrderStateMachine.assertTransitionAllowed(OrderStatus.PLACED, OrderStatus.DELIVERED, PaymentStatus.SUCCEEDED));
        assertThrows(ApiException.class, () ->
                OrderStateMachine.assertTransitionAllowed(OrderStatus.DELIVERED, OrderStatus.CANCELLED, PaymentStatus.SUCCEEDED));
        assertThrows(ApiException.class, () ->
                OrderStateMachine.assertTransitionAllowed(OrderStatus.CANCELLED, OrderStatus.ACCEPTED, PaymentStatus.SUCCEEDED));
        assertThrows(ApiException.class, () ->
                OrderStateMachine.assertTransitionAllowed(OrderStatus.PICKED_UP, OrderStatus.CANCELLED, PaymentStatus.SUCCEEDED));
    }

    @Test
    void roleGuardsAreEnforced() {
        assertThrows(ApiException.class, () ->
                OrderStateMachine.assertRoleAllowed(OrderStatus.ACCEPTED, OrderStatus.READY, Role.CUSTOMER));
        assertThrows(ApiException.class, () ->
                OrderStateMachine.assertRoleAllowed(OrderStatus.READY, OrderStatus.PICKED_UP, Role.RESTAURANT));
        assertThrows(ApiException.class, () ->
                OrderStateMachine.assertRoleAllowed(OrderStatus.READY, OrderStatus.CANCELLED, Role.CUSTOMER));
        assertDoesNotThrow(() ->
                OrderStateMachine.assertRoleAllowed(OrderStatus.PLACED, OrderStatus.CANCELLED, Role.CUSTOMER));
        assertDoesNotThrow(() ->
                OrderStateMachine.assertRoleAllowed(OrderStatus.READY, OrderStatus.PICKED_UP, Role.RIDER));
    }
}
