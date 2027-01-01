package com.digiyac.core.geo.service;

import com.digiyac.core.geo.CourierTelemetry;
import com.digiyac.core.geo.CourierTelemetryPort;
import com.digiyac.core.geo.EtaCalculator;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Redis TTL-backed ephemeral GPS telemetry cache for active couriers.
 */
@Component
public class RedisCourierTelemetryAdapter implements CourierTelemetryPort {

    private static final Logger log = LoggerFactory.getLogger(RedisCourierTelemetryAdapter.class);
    private static final String TELEMETRY_KEY_PREFIX = "digiyac:geo:telemetry:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Duration telemetryTtl;

    @Autowired
    public RedisCourierTelemetryAdapter(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            @Value("${digiyac.dispatch.telemetry-ttl-seconds:90}") long telemetryTtlSeconds
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.telemetryTtl = Duration.ofSeconds(Math.max(15L, telemetryTtlSeconds));
    }

    @Override
    public void recordTelemetry(UUID runnerId, CourierTelemetry telemetry) {
        if (runnerId == null || telemetry == null || telemetry.updatedAt() == null) {
            return;
        }
        EtaCalculator.validateFiniteCoordinates(telemetry.lat(), telemetry.lng());
        try {
            String json = objectMapper.writeValueAsString(telemetry);
            redisTemplate.opsForValue().set(key(runnerId), json, telemetryTtl);
        } catch (JsonProcessingException ex) {
            log.error("Telemetry JSON serialization bug for runner {}: {}", runnerId, ex.getMessage());
        } catch (RuntimeException ex) {
            log.warn("Failed to cache telemetry in Redis for runner {}: {}", runnerId, ex.getMessage());
        }
    }

    @Override
    public Optional<CourierTelemetry> findLatestTelemetry(UUID runnerId) {
        if (runnerId == null) {
            return Optional.empty();
        }
        try {
            String json = redisTemplate.opsForValue().get(key(runnerId));
            if (json == null || json.isBlank()) {
                return Optional.empty();
            }
            CourierTelemetry parsed = objectMapper.readValue(json, CourierTelemetry.class);
            if (!isValidTelemetry(parsed)) {
                return Optional.empty();
            }
            return Optional.of(new CourierTelemetry(
                    parsed.lat(),
                    parsed.lng(),
                    EtaCalculator.normalizeHeading(parsed.headingDegrees()),
                    EtaCalculator.normalizeSpeed(parsed.speedMps()),
                    parsed.transportMode(),
                    parsed.updatedAt()
            ));
        } catch (JsonProcessingException ex) {
            log.error("Failed to deserialize cached telemetry for runner {}: {}", runnerId, ex.getMessage());
            return Optional.empty();
        } catch (RuntimeException ex) {
            log.warn("Failed to read telemetry from Redis for runner {}: {}", runnerId, ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public void clearTelemetry(UUID runnerId) {
        if (runnerId == null) {
            return;
        }
        try {
            redisTemplate.delete(key(runnerId));
        } catch (RuntimeException ex) {
            log.warn("Failed to clear telemetry for runner {}: {}", runnerId, ex.getMessage());
        }
    }

    private static boolean isValidTelemetry(CourierTelemetry telemetry) {
        if (telemetry == null || telemetry.updatedAt() == null) {
            return false;
        }
        double lat = telemetry.lat();
        double lng = telemetry.lng();
        return Double.isFinite(lat) && lat >= -90.0 && lat <= 90.0
                && Double.isFinite(lng) && lng >= -180.0 && lng <= 180.0;
    }

    private static String key(UUID runnerId) {
        return TELEMETRY_KEY_PREFIX + runnerId;
    }
}
