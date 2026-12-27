package com.tomato.live.eval;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public final class EvalDtos {

    private EvalDtos() {}

    public record NearPoint(
            @NotNull Double lat,
            @NotNull Double lng
    ) {}

    public record CreateActorsRequest(
            @Min(0) @Max(500) int riders,
            @Min(0) @Max(200) int restaurants,
            @Min(0) @Max(500) int customers,
            NearPoint near,
            Integer riderCapacity
    ) {}

    public record RiderActor(String id, String token, int capacity) {}
    public record BasicActor(String id, String token) {}

    public record CreateActorsResponse(
            List<RiderActor> riders,
            List<BasicActor> restaurants,
            List<BasicActor> customers
    ) {}
}
