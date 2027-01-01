package com.digiyac.core.geo;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.geo.dto.PlaceSuggestionDto;
import com.digiyac.core.geo.dto.ReverseGeocodeResponse;
import com.digiyac.core.geo.service.GeoPlacesService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class GeoPlacesServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Clock fixedClock = Clock.fixed(Instant.parse("2027-01-01T08:00:00Z"), ZoneOffset.UTC);

    @Test
    void searchesPhotonFiltersToGhanaDeduplicatesAndServesSecondCallFromRedisCache() {
        RestClient.Builder photonBuilder = RestClient.builder();
        MockRestServiceServer photonServer = MockRestServiceServer.bindTo(photonBuilder).build();

        String photonJson = """
                {
                  "features": [
                    {
                      "geometry": { "coordinates": [-0.1731, 5.6221] },
                      "properties": { "osm_id": 101, "name": "Accra Mall", "street": "Spintex Road", "city": "Accra", "state": "Greater Accra", "countrycode": "GH" }
                    },
                    {
                      "geometry": { "coordinates": [-0.1732, 5.6222] },
                      "properties": { "osm_id": 102, "name": "Accra Mall", "street": "Spintex Road", "city": "Accra", "state": "Greater Accra", "countrycode": "GH" }
                    },
                    {
                      "geometry": { "coordinates": [1.222, 6.131] },
                      "properties": { "osm_id": 103, "name": "Accra Hotel Lome", "city": "Lome", "countrycode": "TG" }
                    }
                  ]
                }
                """;
        photonServer.expect(requestTo(org.hamcrest.Matchers.startsWith("https://photon.komoot.io/api?q=Accra%20Mall")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header(HttpHeaders.USER_AGENT, "DIGIYAC-Test/1.0"))
                .andRespond(withSuccess(photonJson, MediaType.APPLICATION_JSON));

        Map<String, String> redisStore = new HashMap<>();
        StringRedisTemplate redis = inMemoryRedis(redisStore);

        GeoPlacesService service = createService(
                RestClient.builder().build(),
                RestClient.builder().build(),
                RestClient.builder().build(),
                photonBuilder.build(),
                RestClient.builder().build(),
                redis, "", ""
        );

        List<PlaceSuggestionDto> first = service.searchPlaces("Accra Mall", 5.6037, -0.1870, 6);
        assertThat(first).hasSize(1);
        assertThat(first.getFirst().name()).isEqualTo("Accra Mall");
        assertThat(first.getFirst().subtitle()).isEqualTo("Spintex Road, Accra, Greater Accra, Ghana");
        assertThat(first.getFirst().provider()).isEqualTo("photon");

        // Second identical query within same snapped 0.05° grid hits Redis cache -> zero extra HTTP calls
        List<PlaceSuggestionDto> second = service.searchPlaces("  accra   mall ", 5.61, -0.19, 6);
        assertThat(second).hasSize(1);
        assertThat(second.getFirst().name()).isEqualTo("Accra Mall");
        // Cache key uses SHA-256 hash instead of raw query string
        assertThat(redisStore.keySet().iterator().next()).startsWith("geo:places:search:v2:").doesNotContain("accra mall");
        photonServer.verify();
    }

    @Test
    void encodesBracesPlusAndSpecialQueryCharsSafelyWithoutCrashing() {
        RestClient.Builder mapboxBuilder = RestClient.builder();
        MockRestServiceServer mapboxServer = MockRestServiceServer.bindTo(mapboxBuilder).build();
        String mapboxJson = """
                {
                  "features": [
                    {
                      "id": "mb-1",
                      "properties": {
                        "name": "A+B & C",
                        "place_formatted": "Osu, Accra, Ghana",
                        "coordinates": { "longitude": -0.1819, "latitude": 5.5560 }
                      }
                    }
                  ]
                }
                """;
        // Must percent-encode +, &, #, %, {, }, = without throwing URISyntaxException or leaking raw params
        mapboxServer.expect(requestTo(org.hamcrest.Matchers.allOf(
                        org.hamcrest.Matchers.startsWith("https://api.mapbox.com/search/geocode/v6/forward?q=A%2BB%20%26%20%7Bx%7D%231%252%3D3"),
                        org.hamcrest.Matchers.containsString("&country=GH&"))))
                .andRespond(withSuccess(mapboxJson, MediaType.APPLICATION_JSON));

        GeoPlacesService service = createService(
                mapboxBuilder.build(),
                RestClient.builder().build(),
                RestClient.builder().build(),
                RestClient.builder().build(),
                RestClient.builder().build(),
                null, "mb-secret-token", ""
        );

        List<PlaceSuggestionDto> places = service.searchPlaces("A+B & {x}#1%2=3", 5.56, -0.18, 5);
        assertThat(places).hasSize(1);
        assertThat(places.getFirst().provider()).isEqualTo("mapbox");
        mapboxServer.verify();
    }

    @Test
    void fallsBackToNominatimAndNeverNegativeCachesWhenAllProvidersFail() {
        RestClient.Builder photonBuilder = RestClient.builder();
        MockRestServiceServer photonServer = MockRestServiceServer.bindTo(photonBuilder).build();
        photonServer.expect(requestTo(org.hamcrest.Matchers.startsWith("https://photon.komoot.io/api")))
                .andRespond(withServerError());

        RestClient.Builder nomBuilder = RestClient.builder();
        MockRestServiceServer nomServer = MockRestServiceServer.bindTo(nomBuilder).build();
        nomServer.expect(requestTo(org.hamcrest.Matchers.startsWith("https://nominatim.openstreetmap.org/search")))
                .andRespond(withServerError());

        Map<String, String> redisStore = new HashMap<>();
        GeoPlacesService service = createService(
                RestClient.builder().build(),
                RestClient.builder().build(),
                RestClient.builder().build(),
                photonBuilder.build(),
                nomBuilder.build(),
                inMemoryRedis(redisStore), "", ""
        );

        List<PlaceSuggestionDto> failed = service.searchPlaces("KNUST", null, null, 5);
        assertThat(failed).isEmpty();
        // Transient total provider outage MUST NOT poison Redis with []
        assertThat(redisStore).isEmpty();
        photonServer.verify();
        nomServer.verify();
    }

    @Test
    void googlePlacesFiltersOutNonGhanaResultsAndHandlesRequestDeniedOnReverse() {
        RestClient.Builder gpBuilder = RestClient.builder();
        MockRestServiceServer gpServer = MockRestServiceServer.bindTo(gpBuilder).build();
        String googlePlacesJson = """
                {
                  "places": [
                    {
                      "id": "gp-gh",
                      "displayName": { "text": "Osu Oxford Street" },
                      "formattedAddress": "Oxford St, Osu, Accra, Ghana",
                      "location": { "latitude": 5.5560, "longitude": -0.1819 }
                    },
                    {
                      "id": "gp-uk",
                      "displayName": { "text": "Oxford Street London" },
                      "formattedAddress": "London, UK",
                      "location": { "latitude": 51.5154, "longitude": -0.1419 }
                    }
                  ]
                }
                """;
        gpServer.expect(requestTo("https://places.googleapis.com/v1/places:searchText"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Goog-Api-Key", "google-key"))
                .andRespond(withSuccess(googlePlacesJson, MediaType.APPLICATION_JSON));

        RestClient.Builder ggBuilder = RestClient.builder();
        MockRestServiceServer ggServer = MockRestServiceServer.bindTo(ggBuilder).build();
        ggServer.expect(requestTo(org.hamcrest.Matchers.startsWith("https://maps.googleapis.com/maps/api/geocode/json")))
                .andRespond(withSuccess("{\"status\":\"REQUEST_DENIED\",\"results\":[]}", MediaType.APPLICATION_JSON));

        RestClient.Builder photonBuilder = RestClient.builder();
        MockRestServiceServer photonServer = MockRestServiceServer.bindTo(photonBuilder).build();
        String photonReverseJson = """
                {
                  "features": [
                    {
                      "properties": { "name": "Takoradi Market Circle", "city": "Takoradi", "state": "Western Region" }
                    }
                  ]
                }
                """;
        photonServer.expect(requestTo(org.hamcrest.Matchers.startsWith("https://photon.komoot.io/reverse")))
                .andRespond(withSuccess(photonReverseJson, MediaType.APPLICATION_JSON));

        GeoPlacesService service = createService(
                RestClient.builder().build(),
                gpBuilder.build(),
                ggBuilder.build(),
                photonBuilder.build(),
                RestClient.builder().build(),
                null, "", "google-key"
        );

        List<PlaceSuggestionDto> places = service.searchPlaces("Oxford Street", 5.56, -0.18, 5);
        assertThat(places).hasSize(1);
        assertThat(places.getFirst().name()).isEqualTo("Osu Oxford Street");

        ReverseGeocodeResponse rev = service.reverseGeocode(4.8974, -1.7586);
        assertThat(rev.provider()).isEqualTo("photon");
        assertThat(rev.name()).isEqualTo("Takoradi Market Circle");

        gpServer.verify();
        ggServer.verify();
        photonServer.verify();
    }

    @Test
    void rejectsOversizedResponseBodyInvalidBaseUrlAndMalformedInputs() {
        RestClient.Builder photonBuilder = RestClient.builder();
        MockRestServiceServer photonServer = MockRestServiceServer.bindTo(photonBuilder).build();
        String hugeBody = "x".repeat(600 * 1024);
        photonServer.expect(requestTo(org.hamcrest.Matchers.startsWith("https://photon.komoot.io/api")))
                .andRespond(withSuccess(hugeBody, MediaType.APPLICATION_JSON));

        RestClient.Builder nomBuilder = RestClient.builder();
        MockRestServiceServer nomServer = MockRestServiceServer.bindTo(nomBuilder).build();
        nomServer.expect(requestTo(org.hamcrest.Matchers.startsWith("https://nominatim.openstreetmap.org/search")))
                .andRespond(withSuccess("{\"error\":\"rate limited\"}", MediaType.APPLICATION_JSON));

        GeoPlacesService service = createService(
                RestClient.builder().build(),
                RestClient.builder().build(),
                RestClient.builder().build(),
                photonBuilder.build(),
                nomBuilder.build(),
                null, "", ""
        );

        // Oversized Photon body and non-array Nominatim object both degrade cleanly to []
        assertThat(service.searchPlaces("Accra", null, null, 5)).isEmpty();
        photonServer.verify();
        nomServer.verify();

        // Out-of-range coords rejected even on short query
        assertThatThrownBy(() -> service.searchPlaces("a", 99.0, 0.0, 5))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.searchPlaces("a".repeat(121), null, null, 5))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.searchPlaces("bad\u0085query", null, null, 5))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.reverseGeocode(Double.NaN, -0.18))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));

        // Base URL validation blocks non-http(s) schemes and embedded credentials
        assertThatThrownBy(() -> new GeoPlacesService(
                RestClient.builder().build(),
                RestClient.builder().build(),
                RestClient.builder().build(),
                RestClient.builder().build(),
                RestClient.builder().build(),
                null, objectMapper,
                "", "file:///etc/passwd",
                "", "https://places.googleapis.com", "https://maps.googleapis.com",
                "https://photon.komoot.io", "https://nominatim.openstreetmap.org",
                "\r\n", Duration.ofMinutes(30), Duration.ofMinutes(60), fixedClock
        )).isInstanceOf(IllegalArgumentException.class);
    }

    private GeoPlacesService createService(
            RestClient mapboxClient,
            RestClient googlePlacesClient,
            RestClient googleGeocodeClient,
            RestClient photonClient,
            RestClient nominatimClient,
            StringRedisTemplate redis,
            String mapboxToken,
            String googleKey
    ) {
        return new GeoPlacesService(
                mapboxClient,
                googlePlacesClient,
                googleGeocodeClient,
                photonClient,
                nominatimClient,
                redis,
                objectMapper,
                mapboxToken, "https://api.mapbox.com",
                googleKey, "https://places.googleapis.com", "https://maps.googleapis.com",
                "https://photon.komoot.io",
                "https://nominatim.openstreetmap.org",
                "DIGIYAC-Test/1.0",
                Duration.ofMinutes(30),
                Duration.ofMinutes(60),
                fixedClock
        );
    }

    @SuppressWarnings("unchecked")
    private static StringRedisTemplate inMemoryRedis(Map<String, String> store) {
        StringRedisTemplate template = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(template.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(inv -> store.get(inv.getArgument(0)));
        doAnswer(inv -> {
            store.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(ops).set(anyString(), anyString(), any(Duration.class));
        return template;
    }
}
