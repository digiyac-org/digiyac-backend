package com.digiyac.core.geo;

import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.dto.LiveCourierLocationView;
import com.digiyac.core.dispatch.dto.OrderTrackingUpdateResponse;
import com.digiyac.core.geo.service.RedisCourierTelemetryAdapter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisCourierTelemetryAdapterTest {

    private ObjectMapper objectMapper;
    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> valueOps;
    private Map<String, String> store;
    private Map<String, Duration> ttls;
    private RedisCourierTelemetryAdapter adapter;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .registerModule(new ParameterNamesModule());
        redisTemplate = mock(StringRedisTemplate.class);
        valueOps = mock(ValueOperations.class);
        store = new HashMap<>();
        ttls = new HashMap<>();

        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        doAnswer(inv -> {
            String key = inv.getArgument(0);
            String val = inv.getArgument(1);
            Duration ttl = inv.getArgument(2);
            store.put(key, val);
            ttls.put(key, ttl);
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));

        when(valueOps.get(anyString())).thenAnswer(inv -> store.get(inv.getArgument(0)));
        when(redisTemplate.delete(anyString())).thenAnswer(inv -> store.remove(inv.getArgument(0)) != null);

        adapter = new RedisCourierTelemetryAdapter(redisTemplate, objectMapper, 90L);
    }

    @Test
    void roundTripsInstantTelemetryWithConfiguredTtlAndClearsKey() {
        UUID runnerId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-31T15:30:00Z");
        CourierTelemetry input = new CourierTelemetry(4.9091, -1.7564, 142.5, 8.2, "BIKE", now);

        adapter.recordTelemetry(runnerId, input);

        String expectedKey = "digiyac:geo:telemetry:" + runnerId;
        assertThat(ttls.get(expectedKey)).isEqualTo(Duration.ofSeconds(90));

        Optional<CourierTelemetry> readBack = adapter.findLatestTelemetry(runnerId);
        assertThat(readBack).contains(input);

        adapter.clearTelemetry(runnerId);
        assertThat(adapter.findLatestTelemetry(runnerId)).isEmpty();
    }

    @Test
    void rejectsCorruptJsonMissingTimestampOrOutOfRangeCoordinates() {
        UUID runnerId = UUID.randomUUID();
        String key = "digiyac:geo:telemetry:" + runnerId;

        store.put(key, "{not-valid-json");
        assertThat(adapter.findLatestTelemetry(runnerId)).isEmpty();

        store.put(key, "{\"lat\":95.0,\"lng\":-1.75,\"updatedAt\":\"2026-12-31T15:30:00Z\"}");
        assertThat(adapter.findLatestTelemetry(runnerId)).isEmpty();

        store.put(key, "{\"lat\":4.9,\"lng\":-185.0,\"updatedAt\":\"2026-12-31T15:30:00Z\"}");
        assertThat(adapter.findLatestTelemetry(runnerId)).isEmpty();

        store.put(key, "{\"lat\":4.9,\"lng\":-1.75,\"updatedAt\":null}");
        assertThat(adapter.findLatestTelemetry(runnerId)).isEmpty();
    }

    @Test
    void degradesGracefullyWhenRedisThrows() {
        UUID runnerId = UUID.randomUUID();
        Instant now = Instant.parse("2026-12-31T15:30:00Z");
        doThrow(new RuntimeException("Redis unreachable"))
                .when(valueOps).set(anyString(), anyString(), any(Duration.class));
        when(valueOps.get(anyString())).thenThrow(new RuntimeException("Redis unreachable"));
        when(redisTemplate.delete(anyString())).thenThrow(new RuntimeException("Redis unreachable"));

        adapter.recordTelemetry(runnerId, new CourierTelemetry(4.9, -1.75, 90.0, 5.0, "BIKE", now));
        assertThat(adapter.findLatestTelemetry(runnerId)).isEmpty();
        adapter.clearTelemetry(runnerId);
        verify(redisTemplate).delete("digiyac:geo:telemetry:" + runnerId);
    }

    @Test
    void serializedTrackingPayloadsNeverContainPiiOrRunnerId() throws Exception {
        Instant now = Instant.parse("2026-12-31T15:30:00Z");
        LiveCourierLocationView publicView = new LiveCourierLocationView(
                4.9091, -1.7564, 120.0, 6.5, 450L, 3, now.plusSeconds(180), "TO_DROPOFF", now);
        OrderTrackingUpdateResponse stompUpdate = new OrderTrackingUpdateResponse(
                UUID.randomUUID(), "DGY-SAFE01", OrderStatus.IN_TRANSIT,
                4.9091, -1.7564, 120.0, 6.5, 450L, 3, now.plusSeconds(180), "TO_DROPOFF", now);

        String publicJson = objectMapper.writeValueAsString(publicView);
        String stompJson = objectMapper.writeValueAsString(stompUpdate);

        for (String payload : new String[]{publicJson, stompJson}) {
            assertThat(payload)
                    .doesNotContain("runnerId")
                    .doesNotContain("phone")
                    .doesNotContain("email")
                    .doesNotContain("nationalId")
                    .doesNotContain("fullName");
        }
    }
}
