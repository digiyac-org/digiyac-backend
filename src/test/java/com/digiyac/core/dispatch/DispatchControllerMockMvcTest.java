package com.digiyac.core.dispatch;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.common.GlobalExceptionHandler;
import com.digiyac.core.dispatch.controller.DispatchController;
import com.digiyac.core.dispatch.dto.RunnerPresenceRequest;
import com.digiyac.core.dispatch.dto.RunnerPresenceResponse;
import com.digiyac.core.dispatch.service.DispatchService;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.identity.UserRole;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies real Jackson 2.18 + ParameterNamesModule deserialization and Bean Validation
 * on {@link DispatchController} telemetry and presence endpoints.
 */
class DispatchControllerMockMvcTest {

    private DispatchService dispatchService;
    private MockMvc mockMvc;
    private UUID runnerId;
    private UUID campusId;

    @BeforeEach
    void setUp() {
        dispatchService = mock(DispatchService.class);
        ObjectMapper mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .registerModule(new ParameterNamesModule());

        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        DispatchController controller = new DispatchController(dispatchService);
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .setValidator(validator)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        runnerId = UUID.randomUUID();
        campusId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        AuthenticatedUser principal = new AuthenticatedUser(runnerId, UserRole.RUNNER, campusId, "+233240000099");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void acceptsThreeFieldLegacyAndFiveFieldTelemetryJsonWithoutCreatorConflict() throws Exception {
        RunnerPresenceResponse response = new RunnerPresenceResponse(
                runnerId, campusId, true, false, Instant.parse("2026-12-31T15:01:30Z"));
        when(dispatchService.heartbeat(eq(runnerId), any())).thenReturn(response);
        when(dispatchService.recordTelemetry(eq(runnerId), any())).thenReturn(response);

        // Legacy 3-field JSON payload
        mockMvc.perform(post("/api/v1/dispatch/presence/heartbeat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"universityId":"11111111-1111-1111-1111-111111111111","lat":4.9091,"lng":-1.7564}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.online").value(true));

        ArgumentCaptor<RunnerPresenceRequest> legacyCaptor = ArgumentCaptor.forClass(RunnerPresenceRequest.class);
        verify(dispatchService).heartbeat(eq(runnerId), legacyCaptor.capture());
        assertThat(legacyCaptor.getValue().lat()).isEqualTo(4.9091);
        assertThat(legacyCaptor.getValue().lng()).isEqualTo(-1.7564);
        assertThat(legacyCaptor.getValue().headingDegrees()).isNull();
        assertThat(legacyCaptor.getValue().speedMps()).isNull();

        // Full 5-field telemetry JSON payload
        mockMvc.perform(post("/api/v1/dispatch/telemetry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"universityId":"11111111-1111-1111-1111-111111111111","lat":4.9050,"lng":-1.7600,"headingDegrees":185.5,"speedMps":8.4}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Telemetry recorded"));

        ArgumentCaptor<RunnerPresenceRequest> telemetryCaptor = ArgumentCaptor.forClass(RunnerPresenceRequest.class);
        verify(dispatchService).recordTelemetry(eq(runnerId), telemetryCaptor.capture());
        assertThat(telemetryCaptor.getValue().headingDegrees()).isEqualTo(185.5);
        assertThat(telemetryCaptor.getValue().speedMps()).isEqualTo(8.4);
    }

    @Test
    void rejectsMissingCoordinatesOutOfRangeValuesAndNonFiniteNumbersWith400() throws Exception {
        // Omitted lat/lng MUST fail validation instead of silently defaulting to (0.0, 0.0) Null Island
        mockMvc.perform(post("/api/v1/dispatch/telemetry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"universityId":"11111111-1111-1111-1111-111111111111"}
                                """))
                .andExpect(status().isBadRequest());

        // Partial coordinate omission
        mockMvc.perform(post("/api/v1/dispatch/telemetry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"universityId":"11111111-1111-1111-1111-111111111111","lat":4.9091}
                                """))
                .andExpect(status().isBadRequest());

        // Out-of-range latitude
        mockMvc.perform(post("/api/v1/dispatch/telemetry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"universityId":"11111111-1111-1111-1111-111111111111","lat":95.0,"lng":-1.75}
                                """))
                .andExpect(status().isBadRequest());

        // Invalid heading & negative speed
        mockMvc.perform(post("/api/v1/dispatch/telemetry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"universityId":"11111111-1111-1111-1111-111111111111","lat":4.90,"lng":-1.75,"headingDegrees":400,"speedMps":-2}
                                """))
                .andExpect(status().isBadRequest());

        // Non-finite JSON literal
        mockMvc.perform(post("/api/v1/dispatch/telemetry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"universityId":"11111111-1111-1111-1111-111111111111","lat":"NaN","lng":-1.75}
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(dispatchService);
    }

    @Test
    void surfaces403ForIneligibleRunnerAnd429ForThrottledRunner() throws Exception {
        when(dispatchService.recordTelemetry(eq(runnerId), any()))
                .thenThrow(DomainException.forbidden("Runner KYC is not approved"))
                .thenThrow(new DomainException(HttpStatus.TOO_MANY_REQUESTS, "Too many location updates"));

        String validBody = """
                {"universityId":"11111111-1111-1111-1111-111111111111","lat":4.9091,"lng":-1.7564}
                """;

        mockMvc.perform(post("/api/v1/dispatch/telemetry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/dispatch/telemetry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isTooManyRequests());
    }
}
