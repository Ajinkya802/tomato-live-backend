package com.tomato.live.eval;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/eval")
@Tag(name = "Eval Harness", description = "Automated test actor provisioning (enabled via EVAL_ENABLED=true)")
public class EvalController {

    private final EvalService evalService;

    public EvalController(EvalService evalService) {
        this.evalService = evalService;
    }

    @PostMapping("/actors")
    @Operation(summary = "Create riders, restaurants, and customers near a coordinate with JWT tokens")
    public EvalDtos.CreateActorsResponse createActors(@Valid @RequestBody EvalDtos.CreateActorsRequest request) {
        return evalService.createActors(request);
    }
}
