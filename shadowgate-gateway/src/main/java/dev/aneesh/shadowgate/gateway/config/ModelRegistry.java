package dev.aneesh.shadowgate.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.Map;

@Configuration
@EnableConfigurationProperties(ModelRegistry.ModelsProperties.class)
public class ModelRegistry {

    private final Map<String, ModelEndpoint> models;

    public ModelRegistry(ModelsProperties properties) {
        this.models = properties.models() != null ? Map.copyOf(properties.models()) : Map.of();
    }

    public ModelEndpoint get(String version) {
        ModelEndpoint endpoint = models.get(version);
        if (endpoint == null) {
            throw new IllegalArgumentException("Unknown model version: " + version);
        }
        return endpoint;
    }

    public boolean exists(String version) {
        return models.containsKey(version);
    }

    public Map<String, ModelEndpoint> all() {
        return models;
    }

    public record ModelEndpoint(String url, String protocol) {
        public ModelEndpoint {
            if (protocol == null || protocol.isBlank()) {
                protocol = "CANONICAL";
            }
        }
    }

    @ConfigurationProperties(prefix = "shadowgate")
    public record ModelsProperties(Map<String, ModelEndpoint> models) {
    }
}
