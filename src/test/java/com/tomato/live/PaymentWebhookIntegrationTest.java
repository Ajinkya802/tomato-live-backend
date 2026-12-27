package com.tomato.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.payment.HmacSignatureVerifier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PaymentWebhookIntegrationTest {

    private static final String TEST_SECRET = "whsec_unit_test_only_not_prod";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void idempotentOrderCreationAndSignedPaymentWebhook() throws Exception {
        JsonNode actors = createActors(1, 1, 1);
        String restId = actors.at("/restaurants/0/id").asText();
        String custToken = actors.at("/customers/0/token").asText();

        String idemKey = "idem-" + UUID.randomUUID();
        String orderBody = """
                {
                  "restaurant_id": "%s",
                  "items": [{"name": "Masala Dosa", "qty": 2, "price": 120.50}],
                  "pickup": {"lat": 12.9716, "lng": 77.5946},
                  "dropoff": {"lat": 12.9800, "lng": 77.6050}
                }
                """.formatted(restId);

        // Create order first time -> 201
        MvcResult first = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.status").value("PLACED"))
                .andExpect(jsonPath("$.total").value(241.00))
                .andReturn();
        String orderId = objectMapper.readTree(first.getResponse().getContentAsString()).get("id").asText();

        // Replay same Idempotency-Key -> 200 with exact same order id
        MvcResult replay = mockMvc.perform(post("/api/orders")
                        .header("Authorization", "Bearer " + custToken)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Idempotent-Replay", "true"))
                .andReturn();
        assertEquals(orderId, objectMapper.readTree(replay.getResponse().getContentAsString()).get("id").asText());

        // Forged webhook signature -> 401
        String eventId = "evt_" + UUID.randomUUID();
        String webhookBody = """
                {"id":"%s","type":"payment.succeeded","data":{"order_id":"%s","amount":241.0}}
                """.formatted(eventId, orderId).trim();
        String nowTs = String.valueOf(Instant.now().getEpochSecond());

        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + nowTs + ",v1=deadbeef0000")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("INVALID_SIGNATURE"));

        // Stale timestamp replay -> 401
        String oldTs = String.valueOf(Instant.now().getEpochSecond() - 900);
        String oldSig = HmacSignatureVerifier.computeSignature(
                TEST_SECRET, oldTs, webhookBody.getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + oldTs + ",v1=" + oldSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("SIGNATURE_EXPIRED"));

        // Valid signed webhook -> 200 and transitions PLACED -> ACCEPTED
        String validSig = HmacSignatureVerifier.computeSignature(
                TEST_SECRET, nowTs, webhookBody.getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + nowTs + ",v1=" + validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(false))
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.payment_status").value("SUCCEEDED"));

        // Duplicate event id -> 200 duplicate=true, no double transition
        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", "t=" + nowTs + ",v1=" + validSig)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true));

        // Verify order status via GET /api/orders/:id
        mockMvc.perform(get("/api/orders/" + orderId)
                        .header("Authorization", "Bearer " + custToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.payment_status").value("SUCCEEDED"));
    }

    private JsonNode createActors(int riders, int restaurants, int customers) throws Exception {
        String body = """
                {"riders":%d,"restaurants":%d,"customers":%d,"near":{"lat":12.9716,"lng":77.5946},"rider_capacity":2}
                """.formatted(riders, restaurants, customers);
        MvcResult res = mockMvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }
}
