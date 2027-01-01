package dev.aneesh.shadowgate.gateway.config;

import org.jspecify.annotations.Nullable;

public record RoutingConfig(
        String primaryVersion,
        @Nullable String shadowVersion,
        boolean shadowEnabled,
        double sampleRate,
        long configVersion,
        @Nullable String previousPrimaryVersion
) {
}
