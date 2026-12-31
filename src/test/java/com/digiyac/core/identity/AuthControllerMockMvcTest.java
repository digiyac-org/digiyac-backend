package com.digiyac.core.identity;

import com.digiyac.core.common.GlobalExceptionHandler;
import com.digiyac.core.identity.controller.AuthController;
import com.digiyac.core.identity.dto.AuthTokenResponse;
import com.digiyac.core.identity.service.AuthSessionService;
import com.digiyac.core.identity.service.IdentityService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression tests for optional-body /api/v1/auth/refresh and /api/v1/auth/logout endpoints
 * so legacy clients omitting Content-Type or JSON body never receive HTTP 415.
 */
class AuthControllerMockMvcTest {

    private IdentityService identityService;
    private AuthSessionService authSessionService;
    private MockMvc mockMvc;
    private UUID userId;
    private AuthTokenResponse sampleResponse;

    @BeforeEach
    void setUp() {
        identityService = mock(IdentityService.class);
        authSessionService = mock(AuthSessionService.class);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        AuthController controller = new AuthController(identityService, authSessionService, mapper);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        userId = UUID.randomUUID();
        UserSummary summary = new UserSummary(
                userId, UUID.randomUUID(), "Ama", "+233240000001", "ama@digiyac.gh",
                UserRole.CUSTOMER, AccountTier.STANDARD, false);
        sampleResponse = new AuthTokenResponse("access-jwt", 900L, "refresh-tok", 2_592_000L, summary);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void legacyBearerOnlyRefreshAndLogoutAcceptEmptyBodyWithoutContentType() throws Exception {
        AuthenticatedUser principal = new AuthenticatedUser(userId, UserRole.CUSTOMER, null, "+233240000001");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
        when(identityService.refreshSession(userId)).thenReturn(sampleResponse);

        // No Content-Type and no body -> 200 OK (never 415)
        mockMvc.perform(post("/api/v1/auth/refresh"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("access-jwt"));

        // Non-JSON Content-Type with empty body -> 200 OK (never 415)
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(status().isOk());

        // Logout with no Content-Type and no body -> 200 OK
        mockMvc.perform(post("/api/v1/auth/logout")
                        .header("Authorization", "Bearer access-jwt"))
                .andExpect(status().isOk());
        verify(authSessionService).logout(userId, "access-jwt", null);
    }

    @Test
    void rotatingRefreshAcceptsJsonTokenAndRejectsOversizedOrMalformedPayload() throws Exception {
        when(authSessionService.refreshWithToken("valid-refresh-token")).thenReturn(sampleResponse);

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"valid-refresh-token\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.refreshToken").value("refresh-tok"));

        String hugeToken = "x".repeat(300);
        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + hugeToken + "\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken-json"))
                .andExpect(status().isBadRequest());
    }
}
