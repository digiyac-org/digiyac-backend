package com.digiyac.core.geo.service;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.geo.dto.PlaceSuggestionDto;
import com.digiyac.core.geo.dto.ReverseGeocodeResponse;
import com.digiyac.core.geo.repository.GeoPlaceCatalogRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ghana-wide dynamic place autocomplete, place-details resolution, and reverse geocoding.
 *
 * Provider chain:
 * 1. DIGIYAC proprietary Ghana catalog (PostgreSQL PostGIS + pg_trgm, sub-5ms, GH₵0)
 * 2. Google Places API (New) — Autocomplete with Session Tokens + Place Details (or Text Search)
 * 3. Mapbox Geocoding v6
 * 4. OpenStreetMap Photon + Nominatim zero-key fallback
 *
 * Protected by Redis caching, single-flight coalescing, bounded non-redirecting HTTP reads,
 * provider cooldown circuit breakers, Ghana bounding-box enforcement, and Nominatim pacing.
 */
@Service
public class GeoPlacesService {

    private static final Logger log = LoggerFactory.getLogger(GeoPlacesService.class);

    // Ghana geographic bounding box (west, south, east, north)
    private static final double GH_MIN_LNG = -3.30;
    private static final double GH_MIN_LAT = 4.70;
    private static final double GH_MAX_LNG = 1.25;
    private static final double GH_MAX_LAT = 11.20;
    private static final String GH_BBOX = "-3.30,4.70,1.25,11.20";

    private static final int MIN_QUERY_LENGTH = 2;
    private static final int MAX_QUERY_LENGTH = 120;
    private static final int MAX_RAW_QUERY_LENGTH = 256;
    private static final int MAX_LIMIT = 8;
    private static final int MAX_RESPONSE_BYTES = 512 * 1024;
    private static final int MAX_TIMEOUT_MS = 15_000;
    private static final double LOCAL_REVERSE_RADIUS_METERS = 120.0;
    private static final long PROVIDER_FAILURE_COOLDOWN_MS = 30_000L;
    private static final long PROVIDER_AUTH_COOLDOWN_MS = 300_000L;
    private static final long NOMINATIM_MIN_INTERVAL_MS = 1_100L;
    private static final Duration EMPTY_SEARCH_CACHE_TTL = Duration.ofMinutes(2);
    private static final Duration PLACE_DETAILS_CACHE_TTL = Duration.ofHours(24);
    private static final Pattern SAFE_PLACE_ID = Pattern.compile("^[A-Za-z0-9_-]{8,256}$");
    private static final Pattern SAFE_SESSION_TOKEN = Pattern.compile("^[A-Za-z0-9_-]{8,128}$");
    private static final Pattern GHANA_POST_GPS = Pattern.compile("^[A-Za-z]{2}-\\d{3,4}-\\d{4}$");
    private static final Pattern COORDINATE_PAIR = Pattern.compile("^(-?\\d{1,2}(?:\\.\\d+)?)\\s*,\\s*(-?\\d{1,3}(?:\\.\\d+)?)$");
    private static final TypeReference<List<PlaceSuggestionDto>> PLACE_LIST_TYPE = new TypeReference<>() {};

    private final RestClient mapboxClient;
    private final RestClient googlePlacesClient;
    private final RestClient googleGeocodeClient;
    private final RestClient photonClient;
    private final RestClient nominatimClient;
    private final GeoPlaceCatalogRepository catalogRepository;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final String mapboxAccessToken;
    private final String googleApiKey;
    private final String mapboxBaseUrl;
    private final String googlePlacesBaseUrl;
    private final String googleGeocodeBaseUrl;
    private final String photonBaseUrl;
    private final String nominatimBaseUrl;
    private final String userAgent;
    private final Duration searchCacheTtl;
    private final Duration reverseCacheTtl;
    private final Clock clock;

    private final ConcurrentHashMap<String, Long> providerCooldownUntil = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<List<PlaceSuggestionDto>>> inflightSearches = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<PlaceSuggestionDto>> inflightDetails = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CompletableFuture<ReverseGeocodeResponse>> inflightReverses = new ConcurrentHashMap<>();
    private final Object nominatimPaceLock = new Object();
    private long lastNominatimCallMs = 0L;

    @Autowired
    public GeoPlacesService(
            @Autowired(required = false) GeoPlaceCatalogRepository catalogRepository,
            @Autowired(required = false) StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            @Value("${digiyac.geo.mapbox.access-token:}") String mapboxAccessToken,
            @Value("${digiyac.geo.mapbox.base-url:https://api.mapbox.com}") String mapboxBaseUrl,
            @Value("${digiyac.geo.google.api-key:}") String googleApiKey,
            @Value("${digiyac.geo.google.places-base-url:https://places.googleapis.com}") String googlePlacesBaseUrl,
            @Value("${digiyac.geo.google.geocode-base-url:https://maps.googleapis.com}") String googleGeocodeBaseUrl,
            @Value("${digiyac.geo.photon.base-url:https://photon.komoot.io}") String photonBaseUrl,
            @Value("${digiyac.geo.nominatim.base-url:https://nominatim.openstreetmap.org}") String nominatimBaseUrl,
            @Value("${digiyac.geo.user-agent:DIGIYAC/1.0 (https://digiyac.com; support@digiyac.com)}") String userAgent,
            @Value("${digiyac.geo.connect-timeout-ms:3000}") int connectTimeoutMs,
            @Value("${digiyac.geo.read-timeout-ms:4000}") int readTimeoutMs,
            @Value("${digiyac.geo.cache-ttl-minutes:30}") long cacheTtlMinutes
    ) {
        this(
                buildClient(connectTimeoutMs, readTimeoutMs),
                buildClient(connectTimeoutMs, readTimeoutMs),
                buildClient(connectTimeoutMs, readTimeoutMs),
                buildClient(connectTimeoutMs, readTimeoutMs),
                buildClient(connectTimeoutMs, readTimeoutMs),
                catalogRepository,
                redisTemplate,
                objectMapper,
                mapboxAccessToken,
                mapboxBaseUrl,
                googleApiKey,
                googlePlacesBaseUrl,
                googleGeocodeBaseUrl,
                photonBaseUrl,
                nominatimBaseUrl,
                userAgent,
                Duration.ofMinutes(Math.max(1L, cacheTtlMinutes)),
                Duration.ofMinutes(Math.max(5L, cacheTtlMinutes * 2L)),
                Clock.systemUTC()
        );
    }

    public GeoPlacesService(
            RestClient mapboxClient,
            RestClient googlePlacesClient,
            RestClient googleGeocodeClient,
            RestClient photonClient,
            RestClient nominatimClient,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            String mapboxAccessToken,
            String mapboxBaseUrl,
            String googleApiKey,
            String googlePlacesBaseUrl,
            String googleGeocodeBaseUrl,
            String photonBaseUrl,
            String nominatimBaseUrl,
            String userAgent,
            Duration searchCacheTtl,
            Duration reverseCacheTtl
    ) {
        this(
                mapboxClient,
                googlePlacesClient,
                googleGeocodeClient,
                photonClient,
                nominatimClient,
                null,
                redisTemplate,
                objectMapper,
                mapboxAccessToken,
                mapboxBaseUrl,
                googleApiKey,
                googlePlacesBaseUrl,
                googleGeocodeBaseUrl,
                photonBaseUrl,
                nominatimBaseUrl,
                userAgent,
                searchCacheTtl,
                reverseCacheTtl,
                Clock.systemUTC()
        );
    }

    public GeoPlacesService(
            RestClient mapboxClient,
            RestClient googlePlacesClient,
            RestClient googleGeocodeClient,
            RestClient photonClient,
            RestClient nominatimClient,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            String mapboxAccessToken,
            String mapboxBaseUrl,
            String googleApiKey,
            String googlePlacesBaseUrl,
            String googleGeocodeBaseUrl,
            String photonBaseUrl,
            String nominatimBaseUrl,
            String userAgent,
            Duration searchCacheTtl,
            Duration reverseCacheTtl,
            Clock clock
    ) {
        this(
                mapboxClient,
                googlePlacesClient,
                googleGeocodeClient,
                photonClient,
                nominatimClient,
                null,
                redisTemplate,
                objectMapper,
                mapboxAccessToken,
                mapboxBaseUrl,
                googleApiKey,
                googlePlacesBaseUrl,
                googleGeocodeBaseUrl,
                photonBaseUrl,
                nominatimBaseUrl,
                userAgent,
                searchCacheTtl,
                reverseCacheTtl,
                clock
        );
    }

    public GeoPlacesService(
            RestClient mapboxClient,
            RestClient googlePlacesClient,
            RestClient googleGeocodeClient,
            RestClient photonClient,
            RestClient nominatimClient,
            GeoPlaceCatalogRepository catalogRepository,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            String mapboxAccessToken,
            String mapboxBaseUrl,
            String googleApiKey,
            String googlePlacesBaseUrl,
            String googleGeocodeBaseUrl,
            String photonBaseUrl,
            String nominatimBaseUrl,
            String userAgent,
            Duration searchCacheTtl,
            Duration reverseCacheTtl,
            Clock clock
    ) {
        this.mapboxClient = mapboxClient;
        this.googlePlacesClient = googlePlacesClient;
        this.googleGeocodeClient = googleGeocodeClient;
        this.photonClient = photonClient;
        this.nominatimClient = nominatimClient;
        this.catalogRepository = catalogRepository;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.mapboxAccessToken = trimOrEmpty(mapboxAccessToken);
        this.mapboxBaseUrl = validateBaseUrl(mapboxBaseUrl, "https://api.mapbox.com");
        this.googleApiKey = trimOrEmpty(googleApiKey);
        this.googlePlacesBaseUrl = validateBaseUrl(googlePlacesBaseUrl, "https://places.googleapis.com");
        this.googleGeocodeBaseUrl = validateBaseUrl(googleGeocodeBaseUrl, "https://maps.googleapis.com");
        this.photonBaseUrl = validateBaseUrl(photonBaseUrl, "https://photon.komoot.io");
        this.nominatimBaseUrl = validateBaseUrl(nominatimBaseUrl, "https://nominatim.openstreetmap.org");
        this.userAgent = sanitizeUserAgent(userAgent);
        this.searchCacheTtl = searchCacheTtl;
        this.reverseCacheTtl = reverseCacheTtl;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public List<PlaceSuggestionDto> searchPlaces(String rawQuery, Double biasLat, Double biasLng, int requestedLimit) {
        return searchPlaces(rawQuery, biasLat, biasLng, requestedLimit, null);
    }

    public List<PlaceSuggestionDto> searchPlaces(
            String rawQuery,
            Double biasLat,
            Double biasLng,
            int requestedLimit,
            String rawSessionToken
    ) {
        boolean hasBias = validateOptionalCoordinates(biasLat, biasLng);
        String sessionToken = validateOptionalSessionToken(rawSessionToken);
        if (rawQuery == null) {
            return List.of();
        }
        if (rawQuery.length() > MAX_RAW_QUERY_LENGTH) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Search query is too long (max 120 characters)");
        }
        if (containsControlChars(rawQuery)) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Search query contains unsupported characters");
        }
        String query = rawQuery.trim().replaceAll("\\s+", " ");
        if (query.length() < MIN_QUERY_LENGTH) {
            return List.of();
        }
        if (query.length() > MAX_QUERY_LENGTH) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Search query is too long (max 120 characters)");
        }

        // Direct coordinate paste support (e.g. "5.6037, -0.1870" shared from WhatsApp/Google Maps).
        Matcher coordMatcher = COORDINATE_PAIR.matcher(query);
        if (coordMatcher.matches()) {
            Double pastedLat = parseDoubleOrNull(coordMatcher.group(1));
            Double pastedLng = parseDoubleOrNull(coordMatcher.group(2));
            if (isValidLatLng(pastedLat, pastedLng) && isWithinGhana(pastedLat, pastedLng)) {
                ReverseGeocodeResponse resolved = reverseGeocode(pastedLat, pastedLng);
                return List.of(new PlaceSuggestionDto(
                        String.format(Locale.ROOT, "coord-%.5f-%.5f", pastedLat, pastedLng),
                        resolved.name(),
                        resolved.subtitle(),
                        pastedLat,
                        pastedLng,
                        resolved.city(),
                        resolved.region(),
                        resolved.provider(),
                        false,
                        "COORDINATES",
                        null
                ));
            }
        }

        int limit = Math.max(1, Math.min(MAX_LIMIT, requestedLimit));
        // Ignore out-of-Ghana bias coordinates so arbitrary global jitter cannot bypass Redis cache.
        Double effectiveBiasLat = (hasBias && isWithinGhana(biasLat, biasLng)) ? snapGrid(biasLat, 0.05) : null;
        Double effectiveBiasLng = (hasBias && isWithinGhana(biasLat, biasLng)) ? snapGrid(biasLng, 0.05) : null;

        // 1. Always query DIGIYAC's local Ghana POI catalog first (sub-5ms, GH₵0, reflects admin updates immediately).
        List<PlaceSuggestionDto> localMatches = catalogRepository != null
                ? catalogRepository.searchCatalog(query, effectiveBiasLat, effectiveBiasLng, limit)
                : List.of();

        // Exact GhanaPostGPS digital address match in our verified catalog needs no external call.
        if (GHANA_POST_GPS.matcher(query).matches() && !localMatches.isEmpty()) {
            String normalizedCode = query.toUpperCase(Locale.ROOT);
            boolean exactDigitalHit = localMatches.stream()
                    .anyMatch(item -> normalizedCode.equalsIgnoreCase(item.digitalAddress()));
            if (exactDigitalHit) {
                return deduplicate(localMatches, limit);
            }
        }

        // 2. When Google Places is configured AND the client supplied a sessionToken, use Google's
        // session-billed Autocomplete (New) directly without cross-user Redis cache so the sessionToken
        // binds cleanly to the follow-up Place Details call (which IS cached 24h in Redis).
        boolean googleAutocompleteEmpty = false;
        if (sessionToken != null && !googleApiKey.isEmpty() && !isProviderCoolingDown("google-places")) {
            List<PlaceSuggestionDto> googlePredictions =
                    tryAutocompleteGooglePlaces(query, effectiveBiasLat, effectiveBiasLng, limit, sessionToken);
            if (googlePredictions != null) {
                if (!googlePredictions.isEmpty()) {
                    return mergeCatalogAndExternal(localMatches, googlePredictions, limit);
                }
                googleAutocompleteEmpty = true;
                // Google succeeded with 0 matches; return local matches if any without falling back to OSM noise.
                if (!localMatches.isEmpty()) {
                    return deduplicate(localMatches, limit);
                }
            }
        }

        // 3. Cached external search chain (Google searchText -> Mapbox v6 -> Photon -> Nominatim).
        final boolean skipGoogleTextSearch = googleAutocompleteEmpty;
        String cacheKey = buildSearchCacheKey(query, effectiveBiasLat, effectiveBiasLng, limit);
        List<PlaceSuggestionDto> externalResults = readCachedSearch(cacheKey);
        if (externalResults == null) {
            externalResults = coalesce(inflightSearches, cacheKey, () -> {
                List<PlaceSuggestionDto> cachedInside = readCachedSearch(cacheKey);
                if (cachedInside != null) {
                    return cachedInside;
                }
                return executeExternalSearchChain(cacheKey, query, effectiveBiasLat, effectiveBiasLng, limit, skipGoogleTextSearch);
            });
        }

        return mergeCatalogAndExternal(localMatches, externalResults, limit);
    }

    public PlaceSuggestionDto getPlaceDetails(String rawPlaceId, String rawSessionToken) {
        String placeId = rawPlaceId == null ? "" : rawPlaceId.trim();
        if (!SAFE_PLACE_ID.matcher(placeId).matches() || isSyntheticLocalPlaceId(placeId)) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Invalid placeId format");
        }
        String sessionToken = validateOptionalSessionToken(rawSessionToken);

        String cacheKey = buildDetailsCacheKey(placeId);
        PlaceSuggestionDto cached = readCachedDetails(cacheKey);
        if (cached != null) {
            return cached;
        }

        if (googleApiKey.isEmpty()) {
            throw new DomainException(HttpStatus.SERVICE_UNAVAILABLE, "Place details lookup is not configured");
        }
        if (isProviderCoolingDown("google-places")) {
            throw new DomainException(HttpStatus.SERVICE_UNAVAILABLE, "Place details service is temporarily unavailable");
        }

        return coalesce(inflightDetails, cacheKey, () -> {
            PlaceSuggestionDto cachedInside = readCachedDetails(cacheKey);
            if (cachedInside != null) {
                return cachedInside;
            }
            PlaceSuggestionDto resolved = fetchGooglePlaceDetails(placeId, sessionToken);
            writeCachedDetails(cacheKey, resolved, PLACE_DETAILS_CACHE_TTL);
            return resolved;
        });
    }

    public ReverseGeocodeResponse reverseGeocode(double lat, double lng) {
        validateRequiredCoordinates(lat, lng);

        // Local verified landmark boost (within 120m): instant, zero external API cost.
        if (catalogRepository != null && isWithinGhana(lat, lng)) {
            Optional<ReverseGeocodeResponse> localHit =
                    catalogRepository.findNearestWithinMeters(lat, lng, LOCAL_REVERSE_RADIUS_METERS);
            if (localHit.isPresent()) {
                return localHit.get();
            }
        }

        String cacheKey = buildReverseCacheKey(lat, lng);
        ReverseGeocodeResponse cached = readCachedReverse(cacheKey);
        if (cached != null) {
            return cached;
        }

        return coalesce(inflightReverses, cacheKey, () -> {
            ReverseGeocodeResponse cachedInside = readCachedReverse(cacheKey);
            if (cachedInside != null) {
                return cachedInside;
            }
            return executeReverseChain(cacheKey, lat, lng);
        });
    }

    private List<PlaceSuggestionDto> executeExternalSearchChain(
            String cacheKey,
            String query,
            Double biasLat,
            Double biasLng,
            int limit,
            boolean skipGoogleTextSearch
    ) {
        boolean anyProviderSucceeded = false;
        List<PlaceSuggestionDto> results = null;

        // Google Places has the highest POI coverage in Ghana; prioritize ahead of Mapbox when configured.
        if (!skipGoogleTextSearch && !googleApiKey.isEmpty() && !isProviderCoolingDown("google-places")) {
            List<PlaceSuggestionDto> gp = trySearchGooglePlaces(query, biasLat, biasLng, limit);
            if (gp != null) {
                anyProviderSucceeded = true;
                results = gp;
            }
        }
        if ((results == null || results.isEmpty()) && !mapboxAccessToken.isEmpty() && !isProviderCoolingDown("mapbox")) {
            List<PlaceSuggestionDto> mb = trySearchMapbox(query, biasLat, biasLng, limit);
            if (mb != null) {
                anyProviderSucceeded = true;
                results = mb;
            }
        }
        if ((results == null || results.isEmpty()) && !isProviderCoolingDown("photon")) {
            List<PlaceSuggestionDto> ph = trySearchPhoton(query, biasLat, biasLng, limit);
            if (ph != null) {
                anyProviderSucceeded = true;
                results = ph;
            }
        }
        if ((results == null || results.isEmpty()) && !isProviderCoolingDown("nominatim")) {
            List<PlaceSuggestionDto> nom = trySearchNominatim(query, limit);
            if (nom != null) {
                anyProviderSucceeded = true;
                results = nom;
            }
        }

        List<PlaceSuggestionDto> finalResults = results == null ? List.of() : deduplicate(results, limit);
        // Never negative-cache an empty result when every provider failed transiently.
        if (anyProviderSucceeded) {
            writeCachedSearch(cacheKey, finalResults, finalResults.isEmpty() ? EMPTY_SEARCH_CACHE_TTL : searchCacheTtl);
        }
        return finalResults;
    }

    private ReverseGeocodeResponse executeReverseChain(String cacheKey, double lat, double lng) {
        ReverseGeocodeResponse resolved = null;
        if (!googleApiKey.isEmpty() && !isProviderCoolingDown("google-geocode")) {
            resolved = tryReverseGoogle(lat, lng);
        }
        if (resolved == null && !mapboxAccessToken.isEmpty() && !isProviderCoolingDown("mapbox")) {
            resolved = tryReverseMapbox(lat, lng);
        }
        if (resolved == null && !isProviderCoolingDown("photon")) {
            resolved = tryReversePhoton(lat, lng);
        }
        if (resolved == null && !isProviderCoolingDown("nominatim")) {
            resolved = tryReverseNominatim(lat, lng);
        }

        if (resolved != null) {
            writeCachedReverse(cacheKey, resolved, reverseCacheTtl);
            return resolved;
        }

        return new ReverseGeocodeResponse(
                "Pinned location",
                isWithinGhana(lat, lng) ? "Ghana" : "Selected coordinates",
                lat,
                lng,
                null,
                null,
                "fallback"
        );
    }

    private List<PlaceSuggestionDto> tryAutocompleteGooglePlaces(
            String query,
            Double biasLat,
            Double biasLng,
            int limit,
            String sessionToken
    ) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("input", query);
            payload.put("sessionToken", sessionToken);
            payload.put("includedRegionCodes", List.of("GH"));
            if (biasLat != null && biasLng != null) {
                payload.put("locationBias", Map.of(
                        "circle", Map.of(
                                "center", Map.of("latitude", biasLat, "longitude", biasLng),
                                "radius", 25_000.0
                        )
                ));
            }
            URI uri = URI.create(googlePlacesBaseUrl + "/v1/places:autocomplete");
            String body = executeBoundedPostJson(
                    googlePlacesClient,
                    uri,
                    Map.of(
                            "X-Goog-Api-Key", googleApiKey,
                            "X-Goog-FieldMask",
                            "suggestions.placePrediction.placeId,suggestions.placePrediction.structuredFormat,suggestions.placePrediction.text"
                    ),
                    payload
            );
            if (body == null || body.isBlank()) {
                return null;
            }
            JsonNode root = objectMapper.readTree(body);
            JsonNode suggestions = root.path("suggestions");
            if (suggestions.isMissingNode()) {
                return List.of();
            }
            if (!suggestions.isArray()) {
                return null;
            }
            List<PlaceSuggestionDto> items = new ArrayList<>();
            for (JsonNode entry : suggestions) {
                JsonNode prediction = entry.path("placePrediction");
                String placeId = textOrNull(prediction.path("placeId"));
                if (placeId == null || !SAFE_PLACE_ID.matcher(placeId).matches()) {
                    continue;
                }
                JsonNode structured = prediction.path("structuredFormat");
                String mainText = firstNonBlank(
                        textOrNull(structured.path("mainText").path("text")),
                        textOrNull(prediction.path("text").path("text"))
                );
                if (mainText == null) {
                    continue;
                }
                String secondaryText = firstNonBlank(
                        textOrNull(structured.path("secondaryText").path("text")),
                        "Ghana"
                );
                items.add(new PlaceSuggestionDto(
                        placeId,
                        mainText,
                        secondaryText,
                        null,
                        null,
                        null,
                        null,
                        "google",
                        true,
                        null,
                        null
                ));
                if (items.size() >= limit) {
                    break;
                }
            }
            return items;
        } catch (RestClientResponseException ex) {
            recordHttpFailure("google-places", ex.getStatusCode().value());
            log.warn("Google Places autocomplete failed with HTTP {}", ex.getStatusCode().value());
            return null;
        } catch (Exception ex) {
            recordProviderFailure("google-places", PROVIDER_FAILURE_COOLDOWN_MS);
            log.warn("Google Places autocomplete failed: {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private PlaceSuggestionDto fetchGooglePlaceDetails(String placeId, String sessionToken) {
        try {
            Map<String, String> params = new LinkedHashMap<>();
            if (sessionToken != null) {
                params.put("sessionToken", sessionToken);
            }
            URI uri = params.isEmpty()
                    ? URI.create(googlePlacesBaseUrl + "/v1/places/" + percentEncodeQueryComponent(placeId))
                    : buildEncodedUri(googlePlacesBaseUrl, "/v1/places/" + percentEncodeQueryComponent(placeId), params);

            String body = executeBoundedGet(
                    googlePlacesClient,
                    uri,
                    Map.of(
                            "X-Goog-Api-Key", googleApiKey,
                            "X-Goog-FieldMask", "id,displayName,formattedAddress,location"
                    )
            );
            if (body == null || body.isBlank()) {
                throw new DomainException(HttpStatus.BAD_GATEWAY, "Empty response from place details provider");
            }
            JsonNode place = objectMapper.readTree(body);
            String name = textOrNull(place.path("displayName").path("text"));
            Double lat = numberOrNull(place.path("location").path("latitude"));
            Double lng = numberOrNull(place.path("location").path("longitude"));
            if (!isValidLatLng(lat, lng)) {
                throw new DomainException(HttpStatus.NOT_FOUND, "Place coordinates could not be resolved");
            }
            if (!isWithinGhana(lat, lng)) {
                throw new DomainException(HttpStatus.BAD_REQUEST, "Selected place is outside Ghana service area");
            }
            String resolvedId = firstNonBlank(textOrNull(place.path("id")), placeId);
            String address = firstNonBlank(textOrNull(place.path("formattedAddress")), "Ghana");
            String resolvedName = firstNonBlank(name, address.split(",", 2)[0].trim(), address);
            return new PlaceSuggestionDto(resolvedId, resolvedName, address, lat, lng, null, null, "google", false, null, null);
        } catch (DomainException ex) {
            throw ex;
        } catch (RestClientResponseException ex) {
            int code = ex.getStatusCode().value();
            if (code == 404) {
                throw new DomainException(HttpStatus.NOT_FOUND, "Place not found");
            }
            recordHttpFailure("google-places", code);
            log.warn("Google Place Details failed with HTTP {}", code);
            throw new DomainException(HttpStatus.BAD_GATEWAY, "Unable to resolve place coordinates right now");
        } catch (Exception ex) {
            recordProviderFailure("google-places", PROVIDER_FAILURE_COOLDOWN_MS);
            log.warn("Google Place Details failed: {}", ex.getClass().getSimpleName());
            throw new DomainException(HttpStatus.BAD_GATEWAY, "Unable to resolve place coordinates right now");
        }
    }

    private List<PlaceSuggestionDto> trySearchMapbox(String query, Double biasLat, Double biasLng, int limit) {
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("q", query);
            params.put("country", "GH");
            params.put("limit", String.valueOf(limit));
            if (biasLat != null && biasLng != null) {
                params.put("proximity", formatCoord(biasLng, 5) + "," + formatCoord(biasLat, 5));
            }
            params.put("access_token", mapboxAccessToken);

            URI uri = buildEncodedUri(mapboxBaseUrl, "/search/geocode/v6/forward", params);
            String body = executeBoundedGet(mapboxClient, uri, Map.of());
            if (body == null || body.isBlank()) {
                return null;
            }
            JsonNode root = objectMapper.readTree(body);
            JsonNode features = root.path("features");
            if (!features.isArray()) {
                return null;
            }
            List<PlaceSuggestionDto> items = new ArrayList<>();
            for (JsonNode feature : features) {
                JsonNode props = feature.path("properties");
                String name = textOrNull(props.path("name"));
                JsonNode coordsNode = props.path("coordinates");
                Double lng = numberOrNull(coordsNode.path("longitude"));
                Double lat = numberOrNull(coordsNode.path("latitude"));
                if (lat == null || lng == null) {
                    JsonNode geomCoords = feature.path("geometry").path("coordinates");
                    if (geomCoords.isArray() && geomCoords.size() >= 2) {
                        lng = numberOrNull(geomCoords.get(0));
                        lat = numberOrNull(geomCoords.get(1));
                    }
                }
                if (name == null || !isValidLatLng(lat, lng)) {
                    continue;
                }
                String city = textOrNull(props.path("context").path("place").path("name"));
                String region = textOrNull(props.path("context").path("region").path("name"));
                String subtitle = firstNonBlank(
                        textOrNull(props.path("place_formatted")),
                        textOrNull(props.path("full_address")),
                        joinNonBlank(city, region, "Ghana")
                );
                String id = firstNonBlank(textOrNull(feature.path("id")), "mb-" + lat + "-" + lng);
                items.add(new PlaceSuggestionDto(id, name, subtitle, lat, lng, city, region, "mapbox"));
            }
            return items;
        } catch (RestClientResponseException ex) {
            recordHttpFailure("mapbox", ex.getStatusCode().value());
            log.warn("Mapbox place search failed with HTTP {}", ex.getStatusCode().value());
            return null;
        } catch (Exception ex) {
            recordProviderFailure("mapbox", PROVIDER_FAILURE_COOLDOWN_MS);
            log.warn("Mapbox place search failed: {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private ReverseGeocodeResponse tryReverseMapbox(double lat, double lng) {
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("longitude", formatCoord(lng, 6));
            params.put("latitude", formatCoord(lat, 6));
            params.put("limit", "1");
            params.put("access_token", mapboxAccessToken);

            URI uri = buildEncodedUri(mapboxBaseUrl, "/search/geocode/v6/reverse", params);
            String body = executeBoundedGet(mapboxClient, uri, Map.of());
            if (body == null || body.isBlank()) {
                return null;
            }
            JsonNode features = objectMapper.readTree(body).path("features");
            if (!features.isArray() || features.isEmpty()) {
                return null;
            }
            JsonNode props = features.get(0).path("properties");
            String name = textOrNull(props.path("name"));
            if (name == null) {
                return null;
            }
            String city = textOrNull(props.path("context").path("place").path("name"));
            String region = textOrNull(props.path("context").path("region").path("name"));
            String subtitle = firstNonBlank(
                    textOrNull(props.path("place_formatted")),
                    joinNonBlank(city, region, "Ghana")
            );
            return new ReverseGeocodeResponse(name, subtitle, lat, lng, city, region, "mapbox");
        } catch (RestClientResponseException ex) {
            recordHttpFailure("mapbox", ex.getStatusCode().value());
            log.warn("Mapbox reverse geocode failed with HTTP {}", ex.getStatusCode().value());
            return null;
        } catch (Exception ex) {
            recordProviderFailure("mapbox", PROVIDER_FAILURE_COOLDOWN_MS);
            log.warn("Mapbox reverse geocode failed: {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private List<PlaceSuggestionDto> trySearchGooglePlaces(String query, Double biasLat, Double biasLng, int limit) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("textQuery", query);
            payload.put("regionCode", "GH");
            payload.put("maxResultCount", limit);
            if (biasLat != null && biasLng != null) {
                payload.put("locationBias", Map.of(
                        "circle", Map.of(
                                "center", Map.of("latitude", biasLat, "longitude", biasLng),
                                "radius", 25_000.0
                        )
                ));
            }
            URI uri = URI.create(googlePlacesBaseUrl + "/v1/places:searchText");
            String body = executeBoundedPostJson(
                    googlePlacesClient,
                    uri,
                    Map.of(
                            "X-Goog-Api-Key", googleApiKey,
                            "X-Goog-FieldMask", "places.id,places.displayName,places.formattedAddress,places.location"
                    ),
                    payload
            );
            if (body == null || body.isBlank()) {
                return null;
            }
            JsonNode root = objectMapper.readTree(body);
            JsonNode places = root.path("places");
            if (places.isMissingNode()) {
                return List.of();
            }
            if (!places.isArray()) {
                return null;
            }
            List<PlaceSuggestionDto> items = new ArrayList<>();
            for (JsonNode place : places) {
                String name = textOrNull(place.path("displayName").path("text"));
                Double lat = numberOrNull(place.path("location").path("latitude"));
                Double lng = numberOrNull(place.path("location").path("longitude"));
                // Google Places regionCode is bias-only; enforce Ghana bounding box strictly.
                if (name == null || !isValidLatLng(lat, lng) || !isWithinGhana(lat, lng)) {
                    continue;
                }
                String address = firstNonBlank(textOrNull(place.path("formattedAddress")), "Ghana");
                String id = firstNonBlank(textOrNull(place.path("id")), "gp-" + lat + "-" + lng);
                items.add(new PlaceSuggestionDto(id, name, address, lat, lng, null, null, "google"));
            }
            return items;
        } catch (RestClientResponseException ex) {
            recordHttpFailure("google-places", ex.getStatusCode().value());
            log.warn("Google Places search failed with HTTP {}", ex.getStatusCode().value());
            return null;
        } catch (Exception ex) {
            recordProviderFailure("google-places", PROVIDER_FAILURE_COOLDOWN_MS);
            log.warn("Google Places search failed: {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private ReverseGeocodeResponse tryReverseGoogle(double lat, double lng) {
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("latlng", formatCoord(lat, 6) + "," + formatCoord(lng, 6));
            params.put("key", googleApiKey);

            URI uri = buildEncodedUri(googleGeocodeBaseUrl, "/maps/api/geocode/json", params);
            String body = executeBoundedGet(googleGeocodeClient, uri, Map.of());
            if (body == null || body.isBlank()) {
                return null;
            }
            JsonNode root = objectMapper.readTree(body);
            String status = textOrNull(root.path("status"));
            if ("REQUEST_DENIED".equalsIgnoreCase(status) || "OVER_QUERY_LIMIT".equalsIgnoreCase(status)) {
                recordProviderFailure("google-geocode", PROVIDER_AUTH_COOLDOWN_MS);
                log.warn("Google reverse geocode rejected by provider (status={})", status);
                return null;
            }
            if (status != null && !"OK".equalsIgnoreCase(status)) {
                return null;
            }
            JsonNode results = root.path("results");
            if (!results.isArray() || results.isEmpty()) {
                return null;
            }
            JsonNode first = results.get(0);
            String formatted = textOrNull(first.path("formatted_address"));
            if (formatted == null) {
                return null;
            }
            String[] parts = formatted.split(",", 2);
            String name = parts[0].trim();
            String subtitle = parts.length > 1 && !parts[1].isBlank() ? parts[1].trim() : "Ghana";
            return new ReverseGeocodeResponse(name, subtitle, lat, lng, null, null, "google");
        } catch (RestClientResponseException ex) {
            recordHttpFailure("google-geocode", ex.getStatusCode().value());
            log.warn("Google reverse geocode failed with HTTP {}", ex.getStatusCode().value());
            return null;
        } catch (Exception ex) {
            recordProviderFailure("google-geocode", PROVIDER_FAILURE_COOLDOWN_MS);
            log.warn("Google reverse geocode failed: {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private List<PlaceSuggestionDto> trySearchPhoton(String query, Double biasLat, Double biasLng, int limit) {
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("q", query);
            params.put("bbox", GH_BBOX);
            params.put("limit", String.valueOf(Math.min(12, limit + 4)));
            if (biasLat != null && biasLng != null) {
                params.put("lat", formatCoord(biasLat, 5));
                params.put("lon", formatCoord(biasLng, 5));
            }
            URI uri = buildEncodedUri(photonBaseUrl, "/api", params);
            String body = executeBoundedGet(photonClient, uri, Map.of(HttpHeaders.USER_AGENT, userAgent));
            if (body == null || body.isBlank()) {
                return null;
            }
            JsonNode features = objectMapper.readTree(body).path("features");
            if (!features.isArray()) {
                return null;
            }
            List<PlaceSuggestionDto> items = new ArrayList<>();
            for (JsonNode feature : features) {
                JsonNode props = feature.path("properties");
                JsonNode coords = feature.path("geometry").path("coordinates");
                if (!coords.isArray() || coords.size() < 2) {
                    continue;
                }
                Double lng = numberOrNull(coords.get(0));
                Double lat = numberOrNull(coords.get(1));
                if (!isValidLatLng(lat, lng)) {
                    continue;
                }
                String countryCode = textOrNull(props.path("countrycode"));
                if (countryCode != null && !"GH".equalsIgnoreCase(countryCode)) {
                    continue;
                }
                if (countryCode == null && !isWithinGhana(lat, lng)) {
                    continue;
                }
                String street = textOrNull(props.path("street"));
                String houseNumber = textOrNull(props.path("housenumber"));
                String streetLabel = houseNumber != null && street != null ? houseNumber + " " + street : street;
                String district = textOrNull(props.path("district"));
                String locality = textOrNull(props.path("locality"));
                String city = firstNonBlank(textOrNull(props.path("city")), textOrNull(props.path("county")));
                String region = textOrNull(props.path("state"));
                String name = firstNonBlank(
                        textOrNull(props.path("name")),
                        streetLabel,
                        locality,
                        district,
                        city
                );
                if (name == null) {
                    continue;
                }
                String subtitle = buildSubtitle(name, streetLabel, locality, district, city, region);
                String osmId = textOrNull(props.path("osm_id"));
                String id = osmId != null ? "osm-" + osmId : String.format(Locale.ROOT, "ph-%.5f-%.5f", lat, lng);
                items.add(new PlaceSuggestionDto(id, name, subtitle, lat, lng, city, region, "photon"));
            }
            return items;
        } catch (RestClientResponseException ex) {
            recordHttpFailure("photon", ex.getStatusCode().value());
            log.warn("Photon place search failed with HTTP {}", ex.getStatusCode().value());
            return null;
        } catch (Exception ex) {
            recordProviderFailure("photon", PROVIDER_FAILURE_COOLDOWN_MS);
            log.warn("Photon place search failed: {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private ReverseGeocodeResponse tryReversePhoton(double lat, double lng) {
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("lat", formatCoord(lat, 6));
            params.put("lon", formatCoord(lng, 6));
            params.put("limit", "1");
            URI uri = buildEncodedUri(photonBaseUrl, "/reverse", params);
            String body = executeBoundedGet(photonClient, uri, Map.of(HttpHeaders.USER_AGENT, userAgent));
            if (body == null || body.isBlank()) {
                return null;
            }
            JsonNode features = objectMapper.readTree(body).path("features");
            if (!features.isArray() || features.isEmpty()) {
                return null;
            }
            JsonNode props = features.get(0).path("properties");
            String street = textOrNull(props.path("street"));
            String houseNumber = textOrNull(props.path("housenumber"));
            String streetLabel = houseNumber != null && street != null ? houseNumber + " " + street : street;
            String district = textOrNull(props.path("district"));
            String locality = textOrNull(props.path("locality"));
            String city = firstNonBlank(textOrNull(props.path("city")), textOrNull(props.path("county")));
            String region = textOrNull(props.path("state"));
            String name = firstNonBlank(
                    textOrNull(props.path("name")),
                    streetLabel,
                    locality,
                    district,
                    city
            );
            if (name == null) {
                return null;
            }
            String subtitle = buildSubtitle(name, streetLabel, locality, district, city, region);
            return new ReverseGeocodeResponse(name, subtitle, lat, lng, city, region, "photon");
        } catch (RestClientResponseException ex) {
            recordHttpFailure("photon", ex.getStatusCode().value());
            log.warn("Photon reverse geocode failed with HTTP {}", ex.getStatusCode().value());
            return null;
        } catch (Exception ex) {
            recordProviderFailure("photon", PROVIDER_FAILURE_COOLDOWN_MS);
            log.warn("Photon reverse geocode failed: {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private List<PlaceSuggestionDto> trySearchNominatim(String query, int limit) {
        if (!tryAcquireNominatimPermit()) {
            return null;
        }
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("q", query);
            params.put("countrycodes", "gh");
            params.put("format", "jsonv2");
            params.put("addressdetails", "1");
            params.put("limit", String.valueOf(limit));
            URI uri = buildEncodedUri(nominatimBaseUrl, "/search", params);
            String body = executeBoundedGet(
                    nominatimClient,
                    uri,
                    Map.of(HttpHeaders.USER_AGENT, userAgent, HttpHeaders.ACCEPT_LANGUAGE, "en")
            );
            if (body == null || body.isBlank()) {
                return null;
            }
            JsonNode rows = objectMapper.readTree(body);
            if (!rows.isArray()) {
                return null;
            }
            List<PlaceSuggestionDto> items = new ArrayList<>();
            for (JsonNode row : rows) {
                Double lat = parseDoubleOrNull(textOrNull(row.path("lat")));
                Double lng = parseDoubleOrNull(textOrNull(row.path("lon")));
                if (!isValidLatLng(lat, lng)) {
                    continue;
                }
                JsonNode addr = row.path("address");
                String road = textOrNull(addr.path("road"));
                String suburb = firstNonBlank(textOrNull(addr.path("suburb")), textOrNull(addr.path("neighbourhood")));
                String city = firstNonBlank(
                        textOrNull(addr.path("city")),
                        textOrNull(addr.path("town")),
                        textOrNull(addr.path("village")),
                        textOrNull(addr.path("county"))
                );
                String region = textOrNull(addr.path("state"));
                String displayName = textOrNull(row.path("display_name"));
                String name = firstNonBlank(
                        textOrNull(row.path("name")),
                        road,
                        suburb,
                        city,
                        displayName != null ? displayName.split(",", 2)[0].trim() : null
                );
                if (name == null) {
                    continue;
                }
                String subtitle = buildSubtitle(name, road, suburb, null, city, region);
                String placeId = textOrNull(row.path("place_id"));
                String id = placeId != null ? "nom-" + placeId : String.format(Locale.ROOT, "nom-%.5f-%.5f", lat, lng);
                items.add(new PlaceSuggestionDto(id, name, subtitle, lat, lng, city, region, "nominatim"));
            }
            return items;
        } catch (RestClientResponseException ex) {
            recordHttpFailure("nominatim", ex.getStatusCode().value());
            log.warn("Nominatim place search failed with HTTP {}", ex.getStatusCode().value());
            return null;
        } catch (Exception ex) {
            recordProviderFailure("nominatim", PROVIDER_FAILURE_COOLDOWN_MS);
            log.warn("Nominatim place search failed: {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private ReverseGeocodeResponse tryReverseNominatim(double lat, double lng) {
        if (!tryAcquireNominatimPermit()) {
            return null;
        }
        try {
            Map<String, String> params = new LinkedHashMap<>();
            params.put("lat", formatCoord(lat, 6));
            params.put("lon", formatCoord(lng, 6));
            params.put("format", "jsonv2");
            params.put("addressdetails", "1");
            params.put("zoom", "18");
            URI uri = buildEncodedUri(nominatimBaseUrl, "/reverse", params);
            String body = executeBoundedGet(
                    nominatimClient,
                    uri,
                    Map.of(HttpHeaders.USER_AGENT, userAgent, HttpHeaders.ACCEPT_LANGUAGE, "en")
            );
            if (body == null || body.isBlank()) {
                return null;
            }
            JsonNode row = objectMapper.readTree(body);
            if (!row.isObject() || row.has("error")) {
                return null;
            }
            JsonNode addr = row.path("address");
            String road = textOrNull(addr.path("road"));
            String suburb = firstNonBlank(textOrNull(addr.path("suburb")), textOrNull(addr.path("neighbourhood")));
            String city = firstNonBlank(
                    textOrNull(addr.path("city")),
                    textOrNull(addr.path("town")),
                    textOrNull(addr.path("village")),
                    textOrNull(addr.path("county"))
            );
            String region = textOrNull(addr.path("state"));
            String displayName = textOrNull(row.path("display_name"));
            String name = firstNonBlank(
                    textOrNull(row.path("name")),
                    road,
                    suburb,
                    city,
                    displayName != null ? displayName.split(",", 2)[0].trim() : null
            );
            if (name == null) {
                return null;
            }
            String subtitle = buildSubtitle(name, road, suburb, null, city, region);
            return new ReverseGeocodeResponse(name, subtitle, lat, lng, city, region, "nominatim");
        } catch (RestClientResponseException ex) {
            recordHttpFailure("nominatim", ex.getStatusCode().value());
            log.warn("Nominatim reverse geocode failed with HTTP {}", ex.getStatusCode().value());
            return null;
        } catch (Exception ex) {
            recordProviderFailure("nominatim", PROVIDER_FAILURE_COOLDOWN_MS);
            log.warn("Nominatim reverse geocode failed: {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private String executeBoundedGet(RestClient client, URI uri, Map<String, String> headers) {
        RestClient.RequestHeadersSpec<?> spec = client.get().uri(uri);
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            spec = spec.header(entry.getKey(), entry.getValue());
        }
        return spec.exchange((req, res) -> readBoundedResponse(res));
    }

    private String executeBoundedPostJson(RestClient client, URI uri, Map<String, String> headers, Object body) {
        RestClient.RequestBodySpec spec = client.post().uri(uri).contentType(MediaType.APPLICATION_JSON);
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            spec = spec.header(entry.getKey(), entry.getValue());
        }
        return spec.body(body).exchange((req, res) -> readBoundedResponse(res));
    }

    private static String readBoundedResponse(org.springframework.http.client.ClientHttpResponse res) throws IOException {
        int statusCode = res.getStatusCode().value();
        if (statusCode < 200 || statusCode >= 300) {
            throw new RestClientResponseException(
                    "Upstream provider returned HTTP " + statusCode,
                    res.getStatusCode(),
                    res.getStatusText(),
                    res.getHeaders(),
                    new byte[0],
                    StandardCharsets.UTF_8
            );
        }
        try (InputStream in = res.getBody()) {
            byte[] bytes = in.readNBytes(MAX_RESPONSE_BYTES + 1);
            if (bytes.length > MAX_RESPONSE_BYTES) {
                throw new IllegalStateException("Upstream geocoding response exceeded maximum byte limit");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private boolean isProviderCoolingDown(String provider) {
        Long until = providerCooldownUntil.get(provider);
        if (until == null) {
            return false;
        }
        if (clock.millis() >= until) {
            providerCooldownUntil.remove(provider, until);
            return false;
        }
        return true;
    }

    private void recordHttpFailure(String provider, int statusCode) {
        if (statusCode == 401 || statusCode == 403) {
            recordProviderFailure(provider, PROVIDER_AUTH_COOLDOWN_MS);
        } else if (statusCode == 429 || statusCode >= 500) {
            recordProviderFailure(provider, PROVIDER_FAILURE_COOLDOWN_MS);
        }
    }

    private void recordProviderFailure(String provider, long cooldownMs) {
        providerCooldownUntil.put(provider, clock.millis() + cooldownMs);
    }

    private boolean tryAcquireNominatimPermit() {
        long now = clock.millis();
        synchronized (nominatimPaceLock) {
            if (lastNominatimCallMs > 0L && (now - lastNominatimCallMs) < NOMINATIM_MIN_INTERVAL_MS) {
                return false;
            }
            lastNominatimCallMs = now;
            return true;
        }
    }

    private static <T> T coalesce(
            ConcurrentHashMap<String, CompletableFuture<T>> inflight,
            String key,
            Supplier<T> loader
    ) {
        CompletableFuture<T> created = new CompletableFuture<>();
        CompletableFuture<T> existing = inflight.putIfAbsent(key, created);
        if (existing != null) {
            return existing.join();
        }
        try {
            T value = loader.get();
            created.complete(value);
            return value;
        } catch (RuntimeException ex) {
            created.completeExceptionally(ex);
            throw ex;
        } finally {
            inflight.remove(key, created);
        }
    }

    private List<PlaceSuggestionDto> readCachedSearch(String cacheKey) {
        if (redisTemplate == null) {
            return null;
        }
        try {
            String raw = redisTemplate.opsForValue().get(cacheKey);
            if (raw == null || raw.isBlank()) {
                return null;
            }
            return objectMapper.readValue(raw, PLACE_LIST_TYPE);
        } catch (Exception ex) {
            log.debug("Redis geo search cache read skipped: {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private void writeCachedSearch(String cacheKey, List<PlaceSuggestionDto> results, Duration ttl) {
        if (redisTemplate == null || ttl == null || ttl.isZero() || ttl.isNegative()) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(results), ttl);
        } catch (Exception ex) {
            log.debug("Redis geo search cache write skipped: {}", ex.getClass().getSimpleName());
        }
    }

    private PlaceSuggestionDto readCachedDetails(String cacheKey) {
        if (redisTemplate == null) {
            return null;
        }
        try {
            String raw = redisTemplate.opsForValue().get(cacheKey);
            if (raw == null || raw.isBlank()) {
                return null;
            }
            return objectMapper.readValue(raw, PlaceSuggestionDto.class);
        } catch (Exception ex) {
            log.debug("Redis geo details cache read skipped: {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private void writeCachedDetails(String cacheKey, PlaceSuggestionDto result, Duration ttl) {
        if (redisTemplate == null || ttl == null || ttl.isZero() || ttl.isNegative()) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(result), ttl);
        } catch (Exception ex) {
            log.debug("Redis geo details cache write skipped: {}", ex.getClass().getSimpleName());
        }
    }

    private ReverseGeocodeResponse readCachedReverse(String cacheKey) {
        if (redisTemplate == null) {
            return null;
        }
        try {
            String raw = redisTemplate.opsForValue().get(cacheKey);
            if (raw == null || raw.isBlank()) {
                return null;
            }
            return objectMapper.readValue(raw, ReverseGeocodeResponse.class);
        } catch (Exception ex) {
            log.debug("Redis geo reverse cache read skipped: {}", ex.getClass().getSimpleName());
            return null;
        }
    }

    private void writeCachedReverse(String cacheKey, ReverseGeocodeResponse result, Duration ttl) {
        if (redisTemplate == null || ttl == null || ttl.isZero() || ttl.isNegative()) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(cacheKey, objectMapper.writeValueAsString(result), ttl);
        } catch (Exception ex) {
            log.debug("Redis geo reverse cache write skipped: {}", ex.getClass().getSimpleName());
        }
    }

    static URI buildEncodedUri(String baseUrl, String path, Map<String, String> queryParams) {
        StringBuilder sb = new StringBuilder(baseUrl).append(path);
        boolean first = true;
        for (Map.Entry<String, String> entry : queryParams.entrySet()) {
            sb.append(first ? '?' : '&');
            first = false;
            sb.append(percentEncodeQueryComponent(entry.getKey()))
                    .append('=')
                    .append(percentEncodeQueryComponent(entry.getValue()));
        }
        return URI.create(sb.toString());
    }

    private static String percentEncodeQueryComponent(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8)
                .replace("+", "%20");
    }

    private static String buildSearchCacheKey(String query, Double biasLat, Double biasLng, int limit) {
        String queryHash = sha256Hex(query.toLowerCase(Locale.ROOT));
        String biasPart = (biasLat != null && biasLng != null)
                ? formatCoord(biasLat, 2) + "," + formatCoord(biasLng, 2)
                : "gh";
        return "geo:places:search:v2:" + queryHash + ":" + biasPart + ":" + limit;
    }

    private static String buildDetailsCacheKey(String placeId) {
        return "geo:places:details:v1:" + sha256Hex(placeId);
    }

    private static String buildReverseCacheKey(double lat, double lng) {
        return "geo:places:reverse:v2:" + formatCoord(lat, 4) + "," + formatCoord(lng, 4);
    }

    private static double snapGrid(double value, double step) {
        double snapped = Math.round(value / step) * step;
        return snapped == 0.0 ? 0.0 : snapped;
    }

    private static String formatCoord(double value, int decimals) {
        double normalized = value == 0.0 ? 0.0 : value;
        String formatted = String.format(Locale.ROOT, "%." + decimals + "f", normalized);
        if (formatted.startsWith("-") && Double.parseDouble(formatted) == 0.0) {
            return formatted.substring(1);
        }
        return formatted;
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static List<PlaceSuggestionDto> mergeCatalogAndExternal(
            List<PlaceSuggestionDto> local,
            List<PlaceSuggestionDto> external,
            int limit
    ) {
        if (local == null || local.isEmpty()) {
            return external == null ? List.of() : deduplicate(external, limit);
        }
        if (external == null || external.isEmpty()) {
            return deduplicate(local, limit);
        }
        int primaryLocalCap = Math.min(3, limit);
        List<PlaceSuggestionDto> combined = new ArrayList<>(local.size() + external.size());
        for (int i = 0; i < Math.min(primaryLocalCap, local.size()); i++) {
            combined.add(local.get(i));
        }
        combined.addAll(external);
        for (int i = primaryLocalCap; i < local.size(); i++) {
            combined.add(local.get(i));
        }
        return deduplicate(combined, limit);
    }

    private static List<PlaceSuggestionDto> deduplicate(List<PlaceSuggestionDto> candidates, int limit) {
        List<PlaceSuggestionDto> deduped = new ArrayList<>();
        Set<String> seenKeys = new LinkedHashSet<>();
        Set<String> seenNames = new LinkedHashSet<>();
        for (PlaceSuggestionDto item : candidates) {
            String normalizedName = item.name().toLowerCase(Locale.ROOT).trim();
            if (item.lat() != null && item.lng() != null) {
                String coordKey = normalizedName
                        + "|" + formatCoord(item.lat(), 3)
                        + "|" + formatCoord(item.lng(), 3);
                if (!seenKeys.add(coordKey)) {
                    continue;
                }
                // Avoid returning an external copy of an identical local DIGIYAC place name in the same city.
                if (!"digiyac".equals(item.provider()) && seenNames.contains(normalizedName)) {
                    continue;
                }
                if ("digiyac".equals(item.provider())) {
                    seenNames.add(normalizedName);
                }
            } else {
                String idKey = "id:" + item.id();
                if (!seenKeys.add(idKey) || seenNames.contains(normalizedName)) {
                    continue;
                }
            }
            deduped.add(item);
            if (deduped.size() >= limit) {
                break;
            }
        }
        return deduped;
    }

    private static String buildSubtitle(
            String primaryName,
            String street,
            String locality,
            String district,
            String city,
            String region
    ) {
        String lowerPrimary = primaryName.toLowerCase(Locale.ROOT);
        List<String> parts = new ArrayList<>();
        addDistinctPart(parts, street, lowerPrimary);
        addDistinctPart(parts, locality, lowerPrimary);
        addDistinctPart(parts, district, lowerPrimary);
        addDistinctPart(parts, city, lowerPrimary);
        addDistinctPart(parts, region, lowerPrimary);
        if (parts.isEmpty()) {
            return "Ghana";
        }
        if (parts.stream().noneMatch(p -> p.equalsIgnoreCase("Ghana"))) {
            parts.add("Ghana");
        }
        return String.join(", ", parts);
    }

    private static void addDistinctPart(List<String> parts, String candidate, String lowerPrimary) {
        if (candidate == null || candidate.isBlank()) {
            return;
        }
        String clean = candidate.trim();
        String lower = clean.toLowerCase(Locale.ROOT);
        if (lower.equals(lowerPrimary)) {
            return;
        }
        for (String existing : parts) {
            if (existing.equalsIgnoreCase(clean)) {
                return;
            }
        }
        parts.add(clean);
    }

    private static String joinNonBlank(String... values) {
        List<String> parts = new ArrayList<>();
        for (String v : values) {
            if (v != null && !v.isBlank() && parts.stream().noneMatch(p -> p.equalsIgnoreCase(v.trim()))) {
                parts.add(v.trim());
            }
        }
        return parts.isEmpty() ? "Ghana" : String.join(", ", parts);
    }

    private static boolean isSyntheticLocalPlaceId(String placeId) {
        String lower = placeId.toLowerCase(Locale.ROOT);
        return lower.startsWith("dgy-")
                || lower.startsWith("osm-")
                || lower.startsWith("mb-")
                || lower.startsWith("nom-")
                || lower.startsWith("ph-")
                || lower.startsWith("coord-");
    }

    private static String validateOptionalSessionToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (!SAFE_SESSION_TOKEN.matcher(trimmed).matches()) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Invalid sessionToken format");
        }
        return trimmed;
    }

    private static boolean validateOptionalCoordinates(Double lat, Double lng) {
        if (lat == null && lng == null) {
            return false;
        }
        if (lat == null || lng == null) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Both lat and lng must be provided together");
        }
        validateRequiredCoordinates(lat, lng);
        return true;
    }

    private static void validateRequiredCoordinates(double lat, double lng) {
        if (!isValidLatLng(lat, lng)) {
            throw new DomainException(HttpStatus.BAD_REQUEST, "Coordinates must be valid latitude (-90..90) and longitude (-180..180)");
        }
    }

    private static boolean isValidLatLng(Double lat, Double lng) {
        return lat != null && lng != null
                && Double.isFinite(lat) && Double.isFinite(lng)
                && lat >= -90.0 && lat <= 90.0
                && lng >= -180.0 && lng <= 180.0;
    }

    private static boolean isWithinGhana(double lat, double lng) {
        return lat >= GH_MIN_LAT && lat <= GH_MAX_LAT && lng >= GH_MIN_LNG && lng <= GH_MAX_LNG;
    }

    private static boolean containsControlChars(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isISOControl(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static String sanitizeUserAgent(String raw) {
        String cleaned = raw == null ? "" : raw.replaceAll("[\\p{Cntrl}]+", " ").trim();
        return cleaned.isEmpty() ? "DIGIYAC/1.0 (https://digiyac.com; support@digiyac.com)" : cleaned;
    }

    private static String validateBaseUrl(String raw, String fallback) {
        String candidate = (raw == null || raw.isBlank() ? fallback : raw.trim()).replaceAll("/+$", "");
        URI parsed = URI.create(candidate);
        String scheme = parsed.getScheme();
        if ((!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme))
                || parsed.getHost() == null || parsed.getHost().isBlank()
                || parsed.getUserInfo() != null
                || parsed.getQuery() != null
                || parsed.getFragment() != null) {
            throw new IllegalArgumentException("Invalid geo provider base URL: must be http(s) origin without credentials or query");
        }
        return candidate;
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String text = node.asText();
        return text == null || text.isBlank() ? null : text.trim();
    }

    private static Double numberOrNull(JsonNode node) {
        if (node == null || !node.isNumber()) {
            return null;
        }
        double value = node.asDouble();
        return Double.isFinite(value) ? value : null;
    }

    private static Double parseDoubleOrNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            double parsed = Double.parseDouble(value);
            return Double.isFinite(parsed) ? parsed : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    private static String trimOrEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static RestClient buildClient(int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new NoRedirectClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(Math.max(500, Math.min(MAX_TIMEOUT_MS, connectTimeoutMs))));
        factory.setReadTimeout(Duration.ofMillis(Math.max(1_000, Math.min(MAX_TIMEOUT_MS, readTimeoutMs))));
        return RestClient.builder().requestFactory(factory).build();
    }

    private static final class NoRedirectClientHttpRequestFactory extends SimpleClientHttpRequestFactory {
        @Override
        protected void prepareConnection(HttpURLConnection connection, String httpMethod) throws IOException {
            super.prepareConnection(connection, httpMethod);
            connection.setInstanceFollowRedirects(false);
        }
    }
}
