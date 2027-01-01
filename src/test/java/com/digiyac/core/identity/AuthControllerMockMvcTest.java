package com.digiyac.core.identity;

import com.digiyac.core.common.GlobalExceptionHandler;
import com.digiyac.core.identity.controller.AuthController;
import com.digiyac.core.identity.dto.AuthTokenResponse;
import com.digiyac.core.identity.dto.OtpChallengeResponse;
import com.digiyac.core.identity.dto.OtpVerifyResponse;
import com.digiyac.core.identity.service.AuthSessionService;
import com.digiyac.core.identity.service.IdentityService;
import com.digiyac.core.identity.service.OtpVerificationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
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
    private OtpVerificationService otpVerificationService;
    private MockMvc mockMvc;
    private UUID userId;
    private AuthTokenResponse sampleResponse;

    @BeforeEach
    void setUp() {
        identityService = mock(IdentityService.class);
        authSessionService = mock(AuthSessionService.class);
        otpVerificationService = mock(OtpVerificationService.class);
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .registerModule(new ParameterNamesModule());
        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();
        AuthController controller = new AuthController(identityService, authSessionService, mapper, otpVerificationService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .setValidator(validator)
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

    @Test
    void otpEndpointsAndRegisterAcceptLegacyAndVerifiedTokenJsonPayloads() throws Exception {
        UUID challengeId = UUID.randomUUID();
        Instant now = Instant.parse("2027-01-01T02:00:00Z");
        when(otpVerificationService.requestOtp(any())).thenReturn(new OtpChallengeResponse(
                challengeId, OtpChannel.SMS, OtpPurpose.SIGNUP, "+233****567", now.plusSeconds(600), now.plusSeconds(60)));
        when(otpVerificationService.verifyOtp(any())).thenReturn(new OtpVerifyResponse(
                true, OtpChannel.SMS, "+233****567", "signed-otp-token", now.plusSeconds(900)));
        when(identityService.registerCustomer(any())).thenReturn(sampleResponse);

        mockMvc.perform(post("/api/v1/auth/otp/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channel\":\"SMS\",\"purpose\":\"SIGNUP\",\"destination\":\"0241234567\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.challengeId").value(challengeId.toString()))
                .andExpect(jsonPath("$.data.maskedDestination").value("+233****567"));

        // Non-4-digit OTP rejected by Bean Validation
        mockMvc.perform(post("/api/v1/auth/otp/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challengeId\":\"" + challengeId + "\",\"code\":\"12ab\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/auth/otp/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challengeId\":\"" + challengeId + "\",\"code\":\"4821\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.verified").value(true))
                .andExpect(jsonPath("$.data.verificationToken").value("signed-otp-token"));

        // Legacy 5-field register JSON (no otpVerificationToken) deserializes cleanly without creator conflict
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fullName":"Ama","phone":"+233240000001","email":"ama@digiyac.gh","password":"Password123!","universityId":"11111111-1111-1111-1111-111111111111"}
                                """))
                .andExpect(status().isCreated());

        // 6-field register JSON with otpVerificationToken
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fullName":"Ama","phone":"+233240000001","email":"ama@digiyac.gh","password":"Password123!","universityId":"11111111-1111-1111-1111-111111111111","otpVerificationToken":"signed-otp-token"}
                                """))
                .andExpect(status().isCreated());
    }
}
