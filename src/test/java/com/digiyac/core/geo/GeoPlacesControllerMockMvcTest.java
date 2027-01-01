package com.digiyac.core.geo;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.GlobalExceptionHandler;
import com.digiyac.core.config.SecurityConfig;
import com.digiyac.core.geo.controller.AdminGeoPlaceController;
import com.digiyac.core.geo.controller.GeoPlacesController;
import com.digiyac.core.geo.dto.PlaceSuggestionDto;
import com.digiyac.core.geo.dto.ReverseGeocodeResponse;
import com.digiyac.core.geo.repository.GeoPlaceCatalogRepository;
import com.digiyac.core.geo.service.GeoPlacesService;
import com.digiyac.core.identity.AccountTier;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.identity.security.JwtAuthenticationFilter;
import com.digiyac.core.identity.security.JwtTokenService;
import com.digiyac.core.identity.security.TokenRevocationPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GeoPlacesControllerMockMvcTest {

    private GeoPlacesService geoPlacesService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        geoPlacesService = mock(GeoPlacesService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new GeoPlacesController(geoPlacesService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void searchPlacesAndDetailsReturnSuggestionsEnvelope() throws Exception {
        when(geoPlacesService.searchPlaces("Accra Mall", 5.6037, -0.1870, 6, "sess-12345678")).thenReturn(List.of(
                new PlaceSuggestionDto("osm-101", "Accra Mall", "Spintex Road, Accra, Ghana",
                        5.6221, -0.1731, "Accra", "Greater Accra", "photon")
        ));
        when(geoPlacesService.getPlaceDetails("ChIJN1t_tDeuEmsRUsoyG83frY4", "sess-12345678")).thenReturn(
                new PlaceSuggestionDto("ChIJN1t_tDeuEmsRUsoyG83frY4", "Papaye Osu", "Osu, Accra, Ghana",
                        5.5572, -0.1816, "Accra", "Greater Accra", "google")
        );

        mockMvc.perform(get("/api/v1/geo/places/search")
                        .param("q", "Accra Mall")
                        .param("lat", "5.6037")
                        .param("lng", "-0.1870")
                        .param("sessionToken", "sess-12345678"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].name").value("Accra Mall"))
                .andExpect(jsonPath("$.data[0].provider").value("photon"));

        mockMvc.perform(get("/api/v1/geo/places/details")
                        .param("placeId", "ChIJN1t_tDeuEmsRUsoyG83frY4")
                        .param("sessionToken", "sess-12345678"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lat").value(5.5572));
    }

    @Test
    void reverseGeocodeReturnsResolvedLabelAndPropagatesBadCoordinates() throws Exception {
        when(geoPlacesService.reverseGeocode(5.6221, -0.1731)).thenReturn(
                new ReverseGeocodeResponse("Accra Mall", "Spintex Road, Accra, Ghana",
                        5.6221, -0.1731, "Accra", "Greater Accra", "photon")
        );
        when(geoPlacesService.reverseGeocode(999.0, 0.0))
                .thenThrow(new DomainException(HttpStatus.BAD_REQUEST, "Coordinates must be valid"));

        mockMvc.perform(get("/api/v1/geo/places/reverse")
                        .param("lat", "5.6221")
                        .param("lng", "-0.1731"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Accra Mall"));

        mockMvc.perform(get("/api/v1/geo/places/reverse")
                        .param("lat", "999.0")
                        .param("lng", "0.0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void securityConfigPermitsOnlyExactGetGeoPlacesEndpointsAnonymously() {
        new WebApplicationContextRunner()
                .withPropertyValues(
                        "digiyac.security.jwt.secret=super-secret-test-signing-key-32-bytes-minimum",
                        "digiyac.security.jwt.access-ttl-seconds=900",
                        "digiyac.security.rate-limit.enabled=false"
                )
                .withUserConfiguration(
                        SecurityTestStubs.class,
                        SecurityConfig.class,
                        JwtTokenService.class,
                        JwtAuthenticationFilter.class,
                        GlobalExceptionHandler.class,
                        GeoPlacesController.class,
                        AdminGeoPlaceController.class
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    FilterChainProxy springSecurityFilterChain = context.getBean("springSecurityFilterChain", FilterChainProxy.class);
                    MockMvc securedMvc = MockMvcBuilders.webAppContextSetup(context)
                            .addFilters(springSecurityFilterChain)
                            .build();

                    securedMvc.perform(get("/api/v1/geo/places/search").param("q", "Accra"))
                            .andExpect(status().isOk());
                    securedMvc.perform(get("/api/v1/geo/places/details").param("placeId", "ChIJN1t_tDeuEmsRUsoyG83frY4"))
                            .andExpect(status().isOk());
                    securedMvc.perform(get("/api/v1/geo/places/reverse").param("lat", "5.62").param("lng", "-0.17"))
                            .andExpect(status().isOk());
                    securedMvc.perform(post("/api/v1/geo/places/search"))
                            .andExpect(status().isUnauthorized());
                    securedMvc.perform(post("/api/v1/geo/places/details"))
                            .andExpect(status().isUnauthorized());
                    securedMvc.perform(get("/api/v1/geo/places/other"))
                            .andExpect(status().isUnauthorized());
                    securedMvc.perform(get("/api/v1/admin/geo/places"))
                            .andExpect(status().isUnauthorized());
                    securedMvc.perform(post("/api/v1/admin/geo/places"))
                            .andExpect(status().isUnauthorized());

                    // Authenticated non-admin (CUSTOMER) must receive 403 Forbidden on admin geo catalog
                    JwtTokenService jwt = context.getBean(JwtTokenService.class);
                    IdentityFacade identityFacade = context.getBean(IdentityFacade.class);
                    java.util.UUID customerId = java.util.UUID.randomUUID();
                    when(identityFacade.requireActiveUserForSession(customerId, 0L)).thenReturn(
                            new UserSummary(customerId, null, "Test Sender", "+233200000099", "sender@example.com",
                                    UserRole.CUSTOMER, AccountTier.STANDARD, false)
                    );
                    String customerToken = jwt.issueToken(
                            new AuthenticatedUser(customerId, UserRole.CUSTOMER, null, "+233200000099"), 0L
                    );
                    securedMvc.perform(get("/api/v1/admin/geo/places")
                                    .header("Authorization", "Bearer " + customerToken))
                            .andExpect(status().isForbidden());
                    securedMvc.perform(post("/api/v1/admin/geo/places")
                                    .header("Authorization", "Bearer " + customerToken)
                                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                                    .content("{\"name\":\"Test Hub\",\"city\":\"Accra\",\"region\":\"Greater Accra\",\"lat\":5.60,\"lng\":-0.18}"))
                            .andExpect(status().isForbidden());
                });
    }

    @Configuration
    @EnableWebMvc
    static class SecurityTestStubs {
        @Bean
        ObjectMapper objectMapper() { return new ObjectMapper().findAndRegisterModules(); }
        @Bean
        IdentityFacade identityFacade() { return mock(IdentityFacade.class); }
        @Bean
        TokenRevocationPort tokenRevocationPort() { return mock(TokenRevocationPort.class); }
        @Bean
        GeoPlaceCatalogRepository geoPlaceCatalogRepository() { return mock(GeoPlaceCatalogRepository.class); }
        @Bean
        GeoPlacesService geoPlacesService() {
            GeoPlacesService svc = mock(GeoPlacesService.class);
            when(svc.searchPlaces(anyString(), any(), any(), anyInt(), any()))
                    .thenReturn(List.of());
            when(svc.getPlaceDetails(anyString(), any()))
                    .thenReturn(new PlaceSuggestionDto("ChIJN1t_tDeuEmsRUsoyG83frY4", "Osu", "Accra, Ghana", 5.56, -0.18, "Accra", "Greater Accra", "google"));
            when(svc.reverseGeocode(anyDouble(), anyDouble()))
                    .thenReturn(new ReverseGeocodeResponse("Accra", "Ghana", 5.62, -0.17, "Accra", "Greater Accra", "photon"));
            return svc;
        }
    }
}
