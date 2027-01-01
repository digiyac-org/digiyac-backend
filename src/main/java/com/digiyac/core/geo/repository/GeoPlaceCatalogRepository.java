package com.digiyac.core.geo.repository;

import com.digiyac.core.geo.dto.AdminGeoPlaceView;
import com.digiyac.core.geo.dto.CreateGeoPlaceRequest;
import com.digiyac.core.geo.dto.PlaceSuggestionDto;
import com.digiyac.core.geo.dto.ReverseGeocodeResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Proprietary DIGIYAC Ghana place catalog backed by PostgreSQL PostGIS + pg_trgm.
 * Provides sub-5ms fuzzy search, GhanaPostGPS digital address lookups, proximity ranking,
 * and local reverse-geocode resolution with zero external API cost.
 */
@Repository
public class GeoPlaceCatalogRepository {

    private static final Logger log = LoggerFactory.getLogger(GeoPlaceCatalogRepository.class);

    private final NamedParameterJdbcTemplate jdbc;

    public GeoPlaceCatalogRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<PlaceSuggestionDto> searchCatalog(String query, Double biasLat, Double biasLng, int limit) {
        String normalized = query == null ? "" : query.trim();
        if (normalized.length() < 2) {
            return List.of();
        }
        String escapedLike = escapeLike(normalized.toLowerCase(Locale.ROOT));
        boolean hasBias = biasLat != null && biasLng != null;

        String distanceExpr = hasBias
                ? "ST_Distance(location, ST_SetSRID(ST_MakePoint(:biasLng, :biasLat), 4326)::geography)"
                : "NULL::double precision";

        String sql = """
                SELECT id, name, aliases, category, area, city, region, digital_address,
                       ST_Y(location::geometry) AS lat,
                       ST_X(location::geometry) AS lng,
                       popularity_score,
                       %s AS distance_m,
                       word_similarity(
                           :qLower,
                           LOWER(name || ' ' || aliases || ' ' || COALESCE(area, '') || ' ' || city)
                       ) AS trgm_score
                FROM geo_places
                WHERE is_active = TRUE
                  AND (
                        (digital_address IS NOT NULL AND UPPER(digital_address) = UPPER(:qExact))
                     OR LOWER(name) LIKE :qPrefix ESCAPE '\\'
                     OR LOWER(name) LIKE :qContains ESCAPE '\\'
                     OR LOWER(aliases) LIKE :qContains ESCAPE '\\'
                     OR LOWER(COALESCE(area, '')) LIKE :qContains ESCAPE '\\'
                     OR LOWER(city) LIKE :qContains ESCAPE '\\'
                     OR word_similarity(
                            :qLower,
                            LOWER(name || ' ' || aliases || ' ' || COALESCE(area, '') || ' ' || city)
                        ) >= 0.45
                  )
                ORDER BY
                    CASE
                        WHEN digital_address IS NOT NULL AND UPPER(digital_address) = UPPER(:qExact) THEN 0
                        WHEN LOWER(name) = :qLower THEN 1
                        WHEN LOWER(name) LIKE :qPrefix ESCAPE '\\' THEN 2
                        WHEN LOWER(name) LIKE :qContains ESCAPE '\\' THEN 3
                        WHEN LOWER(aliases) LIKE :qContains ESCAPE '\\' THEN 4
                        ELSE 5
                    END ASC,
                    (
                        popularity_score
                        + (word_similarity(
                              :qLower,
                              LOWER(name || ' ' || aliases || ' ' || COALESCE(area, '') || ' ' || city)
                          ) * 140.0)
                        + CASE
                            WHEN %s IS NOT NULL AND %s <= 5000 THEN 45.0
                            WHEN %s IS NOT NULL AND %s <= 25000 THEN 20.0
                            ELSE 0.0
                          END
                    ) DESC,
                    name ASC
                LIMIT :limit
                """.formatted(distanceExpr, distanceExpr, distanceExpr, distanceExpr, distanceExpr);

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("qExact", normalized)
                .addValue("qLower", normalized.toLowerCase(Locale.ROOT))
                .addValue("qPrefix", escapedLike + "%")
                .addValue("qContains", "%" + escapedLike + "%")
                .addValue("limit", Math.max(1, Math.min(8, limit)));
        if (hasBias) {
            params.addValue("biasLat", biasLat);
            params.addValue("biasLng", biasLng);
        }

        try {
            return jdbc.query(sql, params, (rs, rowNum) -> toSuggestion(rs));
        } catch (Exception ex) {
            log.warn("Local geo_places catalog search failed; falling back to external providers: {}", ex.getClass().getSimpleName());
            return List.of();
        }
    }

    public Optional<ReverseGeocodeResponse> findNearestWithinMeters(double lat, double lng, double radiusMeters) {
        String sql = """
                SELECT name, area, city, region, digital_address,
                       ST_Y(location::geometry) AS lat,
                       ST_X(location::geometry) AS lng
                FROM geo_places
                WHERE is_active = TRUE
                  AND ST_DWithin(
                        location,
                        ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography,
                        :radiusMeters
                  )
                ORDER BY ST_Distance(location, ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography) ASC
                LIMIT 1
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("lat", lat)
                .addValue("lng", lng)
                .addValue("radiusMeters", radiusMeters);
        try {
            List<ReverseGeocodeResponse> rows = jdbc.query(sql, params, (rs, rowNum) -> {
                String name = rs.getString("name");
                String area = rs.getString("area");
                String city = rs.getString("city");
                String region = rs.getString("region");
                String digitalAddress = rs.getString("digital_address");
                String subtitle = buildSubtitle(name, area, city, region, digitalAddress);
                return new ReverseGeocodeResponse(name, subtitle, lat, lng, city, region, "digiyac");
            });
            return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
        } catch (Exception ex) {
            log.warn("Local geo_places reverse lookup failed; falling back to external providers: {}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    public AdminGeoPlaceView upsertPlace(CreateGeoPlaceRequest req) {
        String name = req.name().trim();
        String aliases = req.aliases() == null ? "" : req.aliases().trim();
        String category = (req.category() == null || req.category().isBlank())
                ? "LANDMARK"
                : req.category().trim().toUpperCase(Locale.ROOT);
        String area = (req.area() == null || req.area().isBlank()) ? null : req.area().trim();
        String city = req.city().trim();
        String region = req.region().trim();
        String digitalAddress = (req.digitalAddress() == null || req.digitalAddress().isBlank())
                ? null
                : req.digitalAddress().trim().toUpperCase(Locale.ROOT);
        int popularity = req.popularityScore() == null ? 130 : req.popularityScore();

        String sql = """
                INSERT INTO geo_places (
                    name, aliases, category, area, city, region, digital_address,
                    location, popularity_score, source, is_active, updated_at
                )
                VALUES (
                    :name, :aliases, :category, :area, :city, :region, :digitalAddress,
                    ST_SetSRID(ST_MakePoint(:lng, :lat), 4326)::geography,
                    :popularity, 'ADMIN_CURATED', TRUE, NOW()
                )
                ON CONFLICT (LOWER(name), LOWER(city))
                DO UPDATE SET
                    aliases = EXCLUDED.aliases,
                    category = EXCLUDED.category,
                    area = EXCLUDED.area,
                    region = EXCLUDED.region,
                    digital_address = EXCLUDED.digital_address,
                    location = EXCLUDED.location,
                    popularity_score = EXCLUDED.popularity_score,
                    source = 'ADMIN_CURATED',
                    is_active = TRUE,
                    updated_at = NOW()
                RETURNING id, name, aliases, category, area, city, region, digital_address,
                          ST_Y(location::geometry) AS lat,
                          ST_X(location::geometry) AS lng,
                          popularity_score, source, is_active, updated_at
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("name", name)
                .addValue("aliases", aliases)
                .addValue("category", category)
                .addValue("area", area)
                .addValue("city", city)
                .addValue("region", region)
                .addValue("digitalAddress", digitalAddress)
                .addValue("lat", req.lat())
                .addValue("lng", req.lng())
                .addValue("popularity", popularity);

        return jdbc.queryForObject(sql, params, (rs, rowNum) -> toAdminView(rs));
    }

    public List<AdminGeoPlaceView> listPlaces(String query, int limit) {
        int safeLimit = Math.max(1, Math.min(200, limit));
        if (query == null || query.isBlank()) {
            String sql = """
                    SELECT id, name, aliases, category, area, city, region, digital_address,
                           ST_Y(location::geometry) AS lat,
                           ST_X(location::geometry) AS lng,
                           popularity_score, source, is_active, updated_at
                    FROM geo_places
                    WHERE is_active = TRUE
                    ORDER BY popularity_score DESC, name ASC
                    LIMIT :limit
                    """;
            return jdbc.query(sql, new MapSqlParameterSource("limit", safeLimit), (rs, rowNum) -> toAdminView(rs));
        }
        String escaped = "%" + escapeLike(query.trim().toLowerCase(Locale.ROOT)) + "%";
        String sql = """
                SELECT id, name, aliases, category, area, city, region, digital_address,
                       ST_Y(location::geometry) AS lat,
                       ST_X(location::geometry) AS lng,
                       popularity_score, source, is_active, updated_at
                FROM geo_places
                WHERE is_active = TRUE
                  AND (
                        LOWER(name) LIKE :q ESCAPE '\\'
                     OR LOWER(aliases) LIKE :q ESCAPE '\\'
                     OR LOWER(city) LIKE :q ESCAPE '\\'
                     OR LOWER(COALESCE(digital_address, '')) LIKE :q ESCAPE '\\'
                  )
                ORDER BY popularity_score DESC, name ASC
                LIMIT :limit
                """;
        return jdbc.query(
                sql,
                new MapSqlParameterSource().addValue("q", escaped).addValue("limit", safeLimit),
                (rs, rowNum) -> toAdminView(rs)
        );
    }

    public boolean deactivatePlace(UUID id) {
        String sql = """
                UPDATE geo_places
                SET is_active = FALSE, updated_at = NOW()
                WHERE id = :id AND is_active = TRUE
                """;
        return jdbc.update(sql, new MapSqlParameterSource("id", id)) > 0;
    }

    private static PlaceSuggestionDto toSuggestion(ResultSet rs) throws SQLException {
        UUID id = rs.getObject("id", UUID.class);
        String name = rs.getString("name");
        String category = rs.getString("category");
        String area = rs.getString("area");
        String city = rs.getString("city");
        String region = rs.getString("region");
        String digitalAddress = rs.getString("digital_address");
        double lat = rs.getDouble("lat");
        double lng = rs.getDouble("lng");
        String subtitle = buildSubtitle(name, area, city, region, digitalAddress);
        return new PlaceSuggestionDto(
                "dgy-" + id,
                name,
                subtitle,
                lat,
                lng,
                city,
                region,
                "digiyac",
                false,
                category,
                digitalAddress
        );
    }

    private static AdminGeoPlaceView toAdminView(ResultSet rs) throws SQLException {
        Timestamp updated = rs.getTimestamp("updated_at");
        return new AdminGeoPlaceView(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getString("aliases"),
                rs.getString("category"),
                rs.getString("area"),
                rs.getString("city"),
                rs.getString("region"),
                rs.getString("digital_address"),
                rs.getDouble("lat"),
                rs.getDouble("lng"),
                rs.getInt("popularity_score"),
                rs.getString("source"),
                rs.getBoolean("is_active"),
                updated != null ? updated.toInstant() : Instant.now()
        );
    }

    private static String buildSubtitle(String name, String area, String city, String region, String digitalAddress) {
        List<String> parts = new ArrayList<>();
        String lowerName = name == null ? "" : name.toLowerCase(Locale.ROOT);
        addIfDistinct(parts, area, lowerName);
        addIfDistinct(parts, city, lowerName);
        addIfDistinct(parts, region, lowerName);
        if (digitalAddress != null && !digitalAddress.isBlank()) {
            parts.add(digitalAddress.trim().toUpperCase(Locale.ROOT));
        }
        parts.add("Ghana");
        return String.join(", ", parts);
    }

    private static void addIfDistinct(List<String> parts, String value, String lowerName) {
        if (value == null || value.isBlank()) {
            return;
        }
        String clean = value.trim();
        if (clean.toLowerCase(Locale.ROOT).equals(lowerName)) {
            return;
        }
        for (String existing : parts) {
            if (existing.equalsIgnoreCase(clean)) {
                return;
            }
        }
        parts.add(clean);
    }

    private static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
