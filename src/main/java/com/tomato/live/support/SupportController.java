package com.tomato.live.support;

import com.tomato.live.auth.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/support")
@Tag(name = "AI Support", description = "Grounded order support agent powered by live tool calls")
public class SupportController {

    private final AiSupportService aiSupportService;

    public SupportController(AiSupportService aiSupportService) {
        this.aiSupportService = aiSupportService;
    }

    @PostMapping("/ask")
    @Operation(summary = "Ask 'where is my order?' or 'why is it late?' grounded strictly in real order tool data")
    public SupportDtos.AskSupportResponse ask(@Valid @RequestBody SupportDtos.AskSupportRequest request,
                                              @AuthenticationPrincipal AuthenticatedUser caller) {
        return aiSupportService.ask(request, caller);
    }
}
