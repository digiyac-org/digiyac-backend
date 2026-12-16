package com.digiyac.core.geo.service;

import com.digiyac.core.geo.NearbyRunner;
import com.digiyac.core.geo.RunnerPresencePort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.geo.Circle;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.geo.Metrics;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Redis Geo + TTL heartbeat implementation of {@link RunnerPresencePort}.
 */
@Component
public class RedisRunnerPresenceAdapter implements RunnerPresencePort {

    private static final String GEO_KEY_PREFIX = "digiyac:geo:runners:";
    private static final String HEARTBEAT_KEY_PREFIX = "digiyac:runner:heartbeat:";

    private final StringRedisTemplate redisTemplate;
    private final Duration heartbeatTtl;

    public RedisRunnerPresenceAdapter(
            StringRedisTemplate redisTemplate,
            @Value("${digiyac.dispatch.heartbeat-ttl-seconds:90}") long heartbeatTtlSeconds
    ) {
        this.redisTemplate = redisTemplate;
        this.heartbeatTtl = Duration.ofSeconds(Math.max(15L, heartbeatTtlSeconds));
    }

    @Override
    public void markOnline(UUID universityId, UUID runnerId, double lat, double lng) {
        String geoKey = geoKey(universityId);
        redisTemplate.opsForGeo().add(geoKey, new Point(lng, lat), runnerId.toString());
        redisTemplate.opsForValue().set(heartbeatKey(runnerId), universityId.toString(), heartbeatTtl);
    }

    @Override
    public void markOffline(UUID universityId, UUID runnerId) {
        redisTemplate.opsForGeo().remove(geoKey(universityId), runnerId.toString());
        redisTemplate.delete(heartbeatKey(runnerId));
    }

    @Override
    public boolean isOnline(UUID runnerId) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(heartbeatKey(runnerId)));
    }

    @Override
    public List<NearbyRunner> findNearbyOnlineRunners(
            UUID universityId,
            double lat,
            double lng,
            double radiusMeters,
            int limit
    ) {
        String geoKey = geoKey(universityId);
        Circle searchArea = new Circle(new Point(lng, lat), new Distance(radiusMeters / 1000.0, Metrics.KILOMETERS));
        RedisGeoCommands.GeoRadiusCommandArgs args = RedisGeoCommands.GeoRadiusCommandArgs.newGeoRadiusArgs()
                .includeDistance()
                .includeCoordinates()
                .sortAscending()
                .limit(Math.max(limit * 3L, 15L));

        GeoResults<RedisGeoCommands.GeoLocation<String>> results = redisTemplate.opsForGeo().radius(geoKey, searchArea, args);
        if (results == null) {
            return List.of();
        }

        List<NearbyRunner> online = new ArrayList<>();
        for (GeoResult<RedisGeoCommands.GeoLocation<String>> result : results) {
            String member = result.getContent().getName();
            UUID runnerId;
            try {
                runnerId = UUID.fromString(member);
            } catch (IllegalArgumentException ex) {
                redisTemplate.opsForGeo().remove(geoKey, member);
                continue;
            }

            if (!isOnline(runnerId)) {
                redisTemplate.opsForGeo().remove(geoKey, member);
                continue;
            }

            double distanceMeters = result.getDistance() != null
                    ? result.getDistance().getValue() * 1000.0
                    : 0.0;
            Point point = result.getContent().getPoint();
            double runnerLat = point != null ? point.getY() : lat;
            double runnerLng = point != null ? point.getX() : lng;

            online.add(new NearbyRunner(runnerId, distanceMeters, runnerLat, runnerLng));
            if (online.size() >= limit) {
                break;
            }
        }
        return online;
    }

    private static String geoKey(UUID universityId) {
        return GEO_KEY_PREFIX + universityId;
    }

    private static String heartbeatKey(UUID runnerId) {
        return HEARTBEAT_KEY_PREFIX + runnerId;
    }
}
