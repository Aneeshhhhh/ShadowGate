package dev.aneesh.shadowgate.gateway.predict;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class RequestIdResolver {

    public UUID resolve(@Nullable String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            return UUID.randomUUID();
        }
        try {
            return UUID.fromString(headerValue.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("invalid_request_id");
        }
    }
}
