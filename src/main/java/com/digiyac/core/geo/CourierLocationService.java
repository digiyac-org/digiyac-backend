package com.digiyac.core.geo;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.dispatch.CourierAvailability;
import com.digiyac.core.dispatch.dto.AvailabilityRequest;
import com.digiyac.core.dispatch.dto.CourierAvailabilityResponse;
import com.digiyac.core.dispatch.dto.CourierLocationRequest;
import com.digiyac.core.identity.RunnerKycStatus;
import com.digiyac.core.identity.entity.UserEntity;
import com.digiyac.core.identity.repository.RunnerProfileRepository;
import com.digiyac.core.identity.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class CourierLocationService {

    private final StringRedisTemplate redisTemplate;
    private final RunnerProfileRepository runnerProfileRepository;
    private final UserRepository userRepository;
    private final String geoKey;
    private final String availabilityPrefix;
    private final String heartbeatPrefix;
    private final long heartbeatSeconds;

    public CourierLocationService(
            StringRedisTemplate redisTemplate,
            RunnerProfileRepository runnerProfileRepository,
            UserRepository userRepository,
            @Value("${digiyac.dispatch.geo-key:digiyac:couriers:geo}") String geoKey,
            @Value("${digiyac.dispatch.availability-key-prefix:digiyac:couriers:availability}") String availabilityPrefix,
            @Value("${digiyac.dispatch.heartbeat-prefix:digiyac:couriers:heartbeat}") String heartbeatPrefix,
            @Value("${digiyac.dispatch.heartbeat-seconds:90}") long heartbeatSeconds
    ) {
        this.redisTemplate = redisTemplate;
        this.runnerProfileRepository = runnerProfileRepository;
        this.userRepository = userRepository;
        this.geoKey = geoKey;
        this.availabilityPrefix = availabilityPrefix;
        this.heartbeatPrefix = heartbeatPrefix;
        this.heartbeatSeconds = heartbeatSeconds;
    }

    public void updateLocation(UUID courierId, CourierLocationRequest request) {
        verifyApprovedCourier(courierId);
        if (request.accuracy() != null && (request.accuracy() < 0.0 || request.accuracy() > 100_000.0)) {
            throw new IllegalArgumentException("GPS accuracy is invalid");
        }
        if (request.heading() != null && (request.heading() < 0.0 || request.heading() >= 360.0)) {
            throw new IllegalArgumentException("Heading must be between 0 and 359.999");
        }
        if (request.speed() != null && request.speed() < 0.0) {
            throw new IllegalArgumentException("Speed must not be negative");
        }

        redisTemplate.opsForGeo().add(
                geoKey,
                new Point(request.longitude(), request.latitude()),
                courierId.toString()
        );
        String heartbeatKey = heartbeatPrefix + ":" + courierId;
        redisTemplate.opsForValue().set(
                heartbeatKey,
                Instant.now().toString(),
                heartbeatSeconds,
                TimeUnit.SECONDS
        );
    }

    public CourierAvailabilityResponse getAvailability(UUID courierId) {
        verifyApprovedCourier(courierId);
        String statusValue = redisTemplate.opsForValue().get(availabilityPrefix + ":" + courierId);
        CourierAvailability status = statusValue == null
                ? CourierAvailability.OFFLINE
                : CourierAvailability.valueOf(statusValue);
        Boolean heartbeatActive = redisTemplate.hasKey(heartbeatPrefix + ":" + courierId);
        Long ttl = redisTemplate.getExpire(heartbeatPrefix + ":" + courierId, TimeUnit.SECONDS);
        Instant expiresAt = heartbeatActive != null && heartbeatActive && ttl != null && ttl >= 0
                ? Instant.now().plusSeconds(ttl)
                : null;
        return new CourierAvailabilityResponse(status, expiresAt, Boolean.TRUE.equals(heartbeatActive));
    }

    public CourierAvailabilityResponse setAvailability(UUID courierId, AvailabilityRequest request) {
        verifyApprovedCourier(courierId);
        if (request.status() == CourierAvailability.AVAILABLE) {
            Boolean heartbeatActive = redisTemplate.hasKey(heartbeatPrefix + ":" + courierId);
            if (!Boolean.TRUE.equals(heartbeatActive)) {
                throw DomainException.conflict("Send a location heartbeat before going available");
            }
        }
        redisTemplate.opsForValue().set(
                availabilityPrefix + ":" + courierId,
                request.status().name()
        );
        runnerProfileRepository.findById(courierId).ifPresent(profile ->
                profile.setOnline(request.status() == CourierAvailability.AVAILABLE));
        runnerProfileRepository.flush();
        return getAvailability(courierId);
    }

    public boolean isHeartbeatActive(UUID courierId) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(heartbeatPrefix + ":" + courierId));
    }

    public CourierAvailability getAvailabilityStatus(UUID courierId) {
        String status = redisTemplate.opsForValue().get(availabilityPrefix + ":" + courierId);
        if (status == null) return CourierAvailability.OFFLINE;
        try {
            return CourierAvailability.valueOf(status);
        } catch (IllegalArgumentException ex) {
            return CourierAvailability.OFFLINE;
        }
    }

    public void setBusy(UUID courierId) {
        redisTemplate.opsForValue().set(
                availabilityPrefix + ":" + courierId,
                CourierAvailability.BUSY.name()
        );
        runnerProfileRepository.findById(courierId).ifPresent(profile -> profile.setOnline(false));
        runnerProfileRepository.flush();
    }

    private void verifyApprovedCourier(UUID courierId) {
        UserEntity user = userRepository.findById(courierId)
                .orElseThrow(() -> DomainException.notFound("Courier not found"));
        if (user.isSuspended()) {
            throw DomainException.forbidden("Courier account is suspended");
        }
        var profile = runnerProfileRepository.findById(courierId)
                .orElseThrow(() -> DomainException.forbidden("Courier KYC profile is required"));
        if (profile.getKycStatus() != RunnerKycStatus.APPROVED) {
            throw DomainException.forbidden("Courier KYC is not approved");
        }
    }
}
