package com.digiyac.core.delivery;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.GlobalExceptionHandler;
import com.digiyac.core.config.SecurityConfig;
import com.digiyac.core.delivery.controller.DeliveryController;
import com.digiyac.core.delivery.dto.DeliveryOrderResponse;
import com.digiyac.core.delivery.service.DeliveryService;
import com.digiyac.core.identity.AccountTier;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import com.digiyac.core.identity.security.JwtAuthenticationFilter;
import com.digiyac.core.identity.security.JwtTokenService;
import com.digiyac.core.identity.security.TokenRevocationPort;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full Spring Security filter-chain MockMvc verification for
 * {@code POST /api/v1/deliveries/{orderId}/release}.
 */
class DeliveryControllerReleaseMockMvcTest {

    private static final String TEST_SECRET = "super-secret-test-signing-key-32-bytes-minimum";

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withPropertyValues(
                    "digiyac.security.jwt.secret=" + TEST_SECRET,
                    "digiyac.security.jwt.access-ttl-seconds=900",
                    "digiyac.security.rate-limit.enabled=false"
            )
            .withUserConfiguration(
                    TestWebConfig.class,
                    SecurityConfig.class,
                    JwtTokenService.class,
                    JwtAuthenticationFilter.class,
                    DeliveryController.class,
                    GlobalExceptionHandler.class
            );

    @Test
    void enforcesAuthenticationAndAuthorizationOnReleaseEndpoint() throws Exception {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();

            DeliveryService deliveryService = context.getBean(DeliveryService.class);
            IdentityFacade identityFacade = context.getBean(IdentityFacade.class);
            JwtTokenService jwtTokenService = context.getBean(JwtTokenService.class);
            Filter securityFilter = context.getBean("springSecurityFilterChain", FilterChainProxy.class);

            MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(context)
                    .addFilters(securityFilter)
                    .build();

            UUID orderId = UUID.randomUUID();
            UUID campusId = UUID.fromString("11111111-1111-1111-1111-111111111111");
            UUID assignedRunnerId = UUID.randomUUID();
            UUID otherRunnerId = UUID.randomUUID();

            UserSummary assignedUser = new UserSummary(
                    assignedRunnerId, campusId, "Kofi", "+233240000010", "kofi@digiyac.gh",
                    UserRole.RUNNER, AccountTier.STANDARD, false);
            UserSummary otherUser = new UserSummary(
                    otherRunnerId, campusId, "Yaw", "+233240000011", "yaw@digiyac.gh",
                    UserRole.RUNNER, AccountTier.STANDARD, false);
            when(identityFacade.requireActiveUser(assignedRunnerId)).thenReturn(assignedUser);
            when(identityFacade.requireActiveUser(otherRunnerId)).thenReturn(otherUser);
            when(identityFacade.requireActiveUserForSession(assignedRunnerId, 0L)).thenReturn(assignedUser);
            when(identityFacade.requireActiveUserForSession(otherRunnerId, 0L)).thenReturn(otherUser);

            // 1. Unauthenticated caller -> 401 Unauthorized (blocked by SecurityConfig)
            mockMvc.perform(post("/api/v1/deliveries/{orderId}/release", orderId))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.success").value(false));
            verifyNoInteractions(deliveryService);

            // 2. Non-assigned courier -> 403 Forbidden
            String otherJwt = jwtTokenService.issueToken(
                    new AuthenticatedUser(otherRunnerId, UserRole.RUNNER, campusId, "+233240000011"), 0L);
            when(deliveryService.releaseOrder(orderId, otherRunnerId))
                    .thenThrow(DomainException.forbidden("Only the assigned courier can perform this action"));

            mockMvc.perform(post("/api/v1/deliveries/{orderId}/release", orderId)
                            .header("Authorization", "Bearer " + otherJwt))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.success").value(false));

            // 3. Assigned courier on ASSIGNED order -> 200 OK
            String assignedJwt = jwtTokenService.issueToken(
                    new AuthenticatedUser(assignedRunnerId, UserRole.RUNNER, campusId, "+233240000010"), 0L);
            DeliveryOrderResponse releasedResponse = new DeliveryOrderResponse(
                    orderId, "DGY-REL999", campusId, UUID.randomUUID(), null,
                    "Library Gate", "Main Gate",
                    4.9091, -1.7564, 4.9001, -1.7660,
                    "Ama", "Parcel", PaymentMode.ESCROW, "GHS", 700L,
                    OrderStatus.SEARCHING_RUNNER, null, null, null,
                    Instant.parse("2026-12-31T10:00:00Z"), true, Instant.parse("2026-12-31T10:00:00Z")
            );
            when(deliveryService.releaseOrder(orderId, assignedRunnerId)).thenReturn(releasedResponse);

            mockMvc.perform(post("/api/v1/deliveries/{orderId}/release", orderId)
                            .header("Authorization", "Bearer " + assignedJwt))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.message").value("Order released back to dispatch"))
                    .andExpect(jsonPath("$.data.status").value("SEARCHING_RUNNER"))
                    .andExpect(jsonPath("$.data.runnerId").isEmpty());
            verify(deliveryService).releaseOrder(orderId, assignedRunnerId);

            // 4. Assigned courier after arrival -> 409 Conflict
            when(deliveryService.releaseOrder(orderId, assignedRunnerId))
                    .thenThrow(DomainException.conflict("Order can only be released before arriving at pickup"));

            mockMvc.perform(post("/api/v1/deliveries/{orderId}/release", orderId)
                            .header("Authorization", "Bearer " + assignedJwt))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.success").value(false));
        });
    }

    @Configuration
    @EnableWebMvc
    static class TestWebConfig {
        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper()
                    .registerModule(new JavaTimeModule())
                    .registerModule(new ParameterNamesModule());
        }

        @Bean
        DeliveryService deliveryService() {
            return mock(DeliveryService.class);
        }

        @Bean
        IdentityFacade identityFacade() {
            return mock(IdentityFacade.class);
        }

        @Bean
        TokenRevocationPort tokenRevocationPort() {
            return new TokenRevocationPort() {
                @Override
                public void revokeAccessToken(String jti, Instant expiresAt) {
                }

                @Override
                public boolean isJtiRevoked(String jti) {
                    return false;
                }
            };
        }
    }
}
