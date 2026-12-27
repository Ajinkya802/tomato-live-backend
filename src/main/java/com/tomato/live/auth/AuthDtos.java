package com.tomato.live.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class AuthDtos {

    private AuthDtos() {}

    public record RegisterRequest(
            @NotBlank @Email String email,
            @NotBlank @Size(min = 2, max = 100) String name,
            @NotBlank @Size(min = 6, max = 100) String password,
            @NotNull Role role,
            Double lat,
            Double lng,
            Integer capacity
    ) {}

    public record LoginRequest(
            @NotBlank @Email String email,
            @NotBlank String password
    ) {}

    public record AuthResponse(
            String token,
            String tokenType,
            long expiresIn,
            UserDto user
    ) {}

    public record UserDto(
            String id,
            String email,
            String name,
            Role role,
            Double lat,
            Double lng
    ) {}
}
