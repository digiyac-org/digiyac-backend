package com.digiyac.core.geo;

import com.digiyac.core.dispatch.CourierAvailability;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.repository.DeliveryOrderRepository;
import com.digiyac.core.identity.RunnerKycStatus;
import com.digiyac.core.identity.entity.RunnerProfileEntity;
import com.digiyac.core.identity.repository.RunnerProfileRepository;
import com.digiyac.core.wallet.WalletFacade;
import com.digiyac.core.delivery.PaymentMode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Service
public class NearbyCourierService {

    private final StringRedisTemplate redisTemplate;
    private final CourierLocationService courierLocationService;
    private final RunnerProfileRepository runnerProfileRepository;
    private final DeliveryOrderRepository deliveryOrderRepository;
    private final WalletFacade walletFacade;
    private final String geoKey;
    private final String availabilityPrefix;

    public NearbyCourierService(
            StringRedisTemplate redisTemplate,
            CourierLocationService courierLocationService,
            RunnerProfileRepository runnerProfileRepository,
            DeliveryOrderRepository deliveryOrderRepository,
            WalletFacade walletFacade,
            @Value("${digiyac.dispatch.geo-key:digiyac:couriers:geo}") String geoKey,
            @Value("${digiyac.dispatch.availability-key-prefix:digiyac:couriers:availability}") String availabilityPrefix
    ) {
        this.redisTemplate = redisTemplate;
        this.courierLocationService = courierLocationService;
        this.runnerProfileRepository = runnerProfileRepository;
        this.deliveryOrderRepository = deliveryOrderRepository;
        this.walletFacade = walletFacade;
        this.geoKey = geoKey;
        this.availabilityPrefix = availabilityPrefix;
    }

    public List<UUID> findEligible(
            UUID universityId,
            double latitude,
            double longitude,
            double radiusMeters,
            PaymentMode paymentMode,
            String currency
    ) {
        GeoResults<org.springframework.data.redis.connection.RedisGeoCommands.GeoLocation<String>> results =
                redisTemplate.opsForGeo().radius(
                        geoKey,
                        new Circle(
                                new Point(longitude, latitude),
                                new Distance(radiusMeters / 1000.0, Metrics.KILOMETERS)
                        ),
                        RedisGeoCommands.GeoRadiusCommandArgs.newGeoRadiusArgs()
                                .includeDistance()
                                .sortAscending()
                );

        if (results == null) return List.of();

        List<Candidate> candidates = new ArrayList<>();
        for (GeoResult<org.springframework.data.redis.connection.RedisGeoCommands.GeoLocation<String>> result : results) {
            UUID courierId;
            try {
                courierId = UUID.fromString(result.getContent().getName());
            } catch (IllegalArgumentException ex) {
                continue;
            }

            if (!courierLocationService.isHeartbeatActive(courierId)) continue;
            if (courierLocationService.getAvailabilityStatus(courierId) != CourierAvailability.AVAILABLE) continue;

            RunnerProfileEntity profile = runnerProfileRepository.findById(courierId).orElse(null);
            if (profile == null
                    || profile.getKycStatus() != RunnerKycStatus.APPROVED
                    || !profile.getUniversityId().equals(universityId)) {
                continue;
            }

            if (paymentMode == PaymentMode.PAY_ON_DELIVERY
                    && walletFacade.isCourierBlockedFromCashOrders(courierId, currency)) {
                continue;
            }

            boolean activeAssignment = deliveryOrderRepository
                    .findByRunnerIdAndStatusInOrderByCreatedAtDesc(
                            courierId,
                            List.of(
                                    OrderStatus.ASSIGNED,
                                    OrderStatus.ARRIVED_PICKUP,
                                    OrderStatus.IN_TRANSIT
                            )
                    ).stream().findAny().isPresent();
            if (activeAssignment) continue;

            candidates.add(new Candidate(courierId, result.getDistance().getValue()));
        }

        return candidates.stream()
                .sorted(Comparator.comparingDouble(Candidate::distanceMeters))
                .map(Candidate::courierId)
                .toList();
    }

    private record Candidate(UUID courierId, double distanceMeters) {
    }
}
