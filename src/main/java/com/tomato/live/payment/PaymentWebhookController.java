package com.tomato.live.payment;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/payments")
@Tag(name = "Payments", description = "HMAC-SHA256 verified payment webhook processing")
public class PaymentWebhookController {

    private final PaymentWebhookService webhookService;

    public PaymentWebhookController(PaymentWebhookService webhookService) {
        this.webhookService = webhookService;
    }

    @PostMapping("/webhook")
    @Operation(summary = "Process signed payment provider webhook events idempotently")
    public Map<String, Object> receiveWebhook(
            @RequestHeader(value = "X-Signature", required = false) String signature,
            HttpServletRequest request) throws IOException {
        byte[] rawBody = request.getInputStream().readAllBytes();
        return webhookService.handleWebhook(signature, rawBody);
    }
}
