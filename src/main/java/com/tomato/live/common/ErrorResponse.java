package com.tomato.live.common;

import java.time.Instant;
import java.util.List;

public record ErrorResponse(ErrorBody error) {

    public record ErrorBody(
            String code,
            String message,
            List<String> details,
            Instant timestamp,
            String path
    ) {}

    public static ErrorResponse of(String code, String message, String path) {
        return new ErrorResponse(new ErrorBody(code, message, List.of(), Instant.now(), path));
    }

    public static ErrorResponse of(String code, String message, List<String> details, String path) {
        return new ErrorResponse(new ErrorBody(code, message, details, Instant.now(), path));
    }
}
