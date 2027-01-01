package com.digiyac.core.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ApiRateLimitFilterTest {

    @Test
    void enforcesAuthLimitAndRejectsOversizedWebhookPayload() throws Exception {
        AtomicReference<Instant> nowRef = new AtomicReference<>(Instant.parse("2026-12-26T10:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override
            public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override
            public Instant instant() { return nowRef.get(); }
        };

        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        ApiRateLimitFilter filter = new ApiRateLimitFilter(mapper, true, mutableClock);

        for (int i = 0; i < 20; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/auth/login");
            req.setRemoteAddr("10.0.0.1");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(200);
        }

        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        blockedReq.setRemoteAddr("10.0.0.1");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, new MockFilterChain());
        assertThat(blockedRes.getStatus()).isEqualTo(429);
        assertThat(blockedRes.getContentAsString()).contains("Too many requests");

        // After 61s window resets
        nowRef.set(nowRef.get().plusSeconds(61));
        MockHttpServletRequest resetReq = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        resetReq.setRemoteAddr("10.0.0.1");
        MockHttpServletResponse resetRes = new MockHttpServletResponse();
        filter.doFilter(resetReq, resetRes, new MockFilterChain());
        assertThat(resetRes.getStatus()).isEqualTo(200);

        // Webhook Content-Length > 262144 returns 413
        MockHttpServletRequest bigWebhook = new MockHttpServletRequest("POST", "/api/v1/payments/webhooks/paystack");
        bigWebhook.setRemoteAddr("10.0.0.2");
        bigWebhook.setContent(new byte[(int) ApiRateLimitFilter.MAX_WEBHOOK_BYTES + 1]);
        MockHttpServletResponse bigRes = new MockHttpServletResponse();
        filter.doFilter(bigWebhook, bigRes, new MockFilterChain());
        assertThat(bigRes.getStatus()).isEqualTo(413);

        // Order chat POST enforces NAT-safe 120 req/min IP burst ceiling (per-user 20/min is in OrderChatService)
        String chatPath = "/api/v1/orders/11111111-1111-1111-1111-111111111111/chat";
        for (int i = 0; i < 120; i++) {
            MockHttpServletRequest chatReq = new MockHttpServletRequest("POST", chatPath);
            chatReq.setRemoteAddr("10.0.0.3");
            MockHttpServletResponse chatRes = new MockHttpServletResponse();
            filter.doFilter(chatReq, chatRes, new MockFilterChain());
            assertThat(chatRes.getStatus()).isEqualTo(200);
        }
        MockHttpServletRequest blockedChat = new MockHttpServletRequest("POST", chatPath);
        blockedChat.setRemoteAddr("10.0.0.3");
        MockHttpServletResponse blockedChatRes = new MockHttpServletResponse();
        filter.doFilter(blockedChat, blockedChatRes, new MockFilterChain());
        assertThat(blockedChatRes.getStatus()).isEqualTo(429);

        // Password reset request (20/min) and confirm (20/min) use separate NAT-safe buckets
        String resetReqPath = "/api/v1/auth/password-reset/request";
        for (int i = 0; i < 20; i++) {
            MockHttpServletRequest pwResetReq = new MockHttpServletRequest("POST", resetReqPath);
            pwResetReq.setRemoteAddr("10.0.0.4");
            MockHttpServletResponse pwResetRes = new MockHttpServletResponse();
            filter.doFilter(pwResetReq, pwResetRes, new MockFilterChain());
            assertThat(pwResetRes.getStatus()).isEqualTo(200);
        }
        MockHttpServletRequest blockedReset = new MockHttpServletRequest("POST", resetReqPath);
        blockedReset.setRemoteAddr("10.0.0.4");
        MockHttpServletResponse blockedResetRes = new MockHttpServletResponse();
        filter.doFilter(blockedReset, blockedResetRes, new MockFilterChain());
        assertThat(blockedResetRes.getStatus()).isEqualTo(429);
        assertThat(blockedResetRes.getHeader("Retry-After")).isEqualTo("60");

        // Confirm endpoint is NOT starved by request bucket
        MockHttpServletRequest confirmReq = new MockHttpServletRequest("POST", "/api/v1/auth/password-reset/confirm");
        confirmReq.setRemoteAddr("10.0.0.4");
        MockHttpServletResponse confirmRes = new MockHttpServletResponse();
        filter.doFilter(confirmReq, confirmRes, new MockFilterChain());
        assertThat(confirmRes.getStatus()).isEqualTo(200);

        // /api/v1/auth/refresh has dedicated 120 req/min NAT-safe bucket (independent of login 20/min)
        for (int i = 0; i < 30; i++) {
            MockHttpServletRequest refreshReq = new MockHttpServletRequest("POST", "/api/v1/auth/refresh");
            refreshReq.setRemoteAddr("10.0.0.5");
            MockHttpServletResponse refreshRes = new MockHttpServletResponse();
            filter.doFilter(refreshReq, refreshRes, new MockFilterChain());
            assertThat(refreshRes.getStatus()).isEqualTo(200);
        }

        // Public live tracking endpoint supports 60 req/min per IP (campus NAT safe while curbing scraping)
        for (int i = 0; i < 60; i++) {
            MockHttpServletRequest trackReq = new MockHttpServletRequest("GET", "/api/v1/deliveries/track/DGY-LIVE99");
            trackReq.setRemoteAddr("10.0.0.6");
            MockHttpServletResponse trackRes = new MockHttpServletResponse();
            filter.doFilter(trackReq, trackRes, new MockFilterChain());
            assertThat(trackRes.getStatus()).isEqualTo(200);
        }
        MockHttpServletRequest blockedTrack = new MockHttpServletRequest("GET", "/api/v1/deliveries/track/DGY-LIVE99");
        blockedTrack.setRemoteAddr("10.0.0.6");
        MockHttpServletResponse blockedTrackRes = new MockHttpServletResponse();
        filter.doFilter(blockedTrack, blockedTrackRes, new MockFilterChain());
        assertThat(blockedTrackRes.getStatus()).isEqualTo(429);

        // Courier telemetry & presence endpoints enforce NAT-safe 240 req/min IP burst ceiling
        for (int i = 0; i < 240; i++) {
            MockHttpServletRequest telReq = new MockHttpServletRequest("POST", "/api/v1/dispatch/telemetry");
            telReq.setRemoteAddr("10.0.0.7");
            MockHttpServletResponse telRes = new MockHttpServletResponse();
            filter.doFilter(telReq, telRes, new MockFilterChain());
            assertThat(telRes.getStatus()).isEqualTo(200);
        }
        MockHttpServletRequest blockedTel = new MockHttpServletRequest("POST", "/api/v1/dispatch/telemetry");
        blockedTel.setRemoteAddr("10.0.0.7");
        MockHttpServletResponse blockedTelRes = new MockHttpServletResponse();
        filter.doFilter(blockedTel, blockedTelRes, new MockFilterChain());
        assertThat(blockedTelRes.getStatus()).isEqualTo(429);

        // OTP request (10/min) and verify (20/min) enforce independent IP buckets
        for (int i = 0; i < 10; i++) {
            MockHttpServletRequest otpReq = new MockHttpServletRequest("POST", "/api/v1/auth/otp/request");
            otpReq.setRemoteAddr("10.0.0.8");
            MockHttpServletResponse otpRes = new MockHttpServletResponse();
            filter.doFilter(otpReq, otpRes, new MockFilterChain());
            assertThat(otpRes.getStatus()).isEqualTo(200);
        }
        MockHttpServletRequest blockedOtpReq = new MockHttpServletRequest("POST", "/api/v1/auth/otp/request");
        blockedOtpReq.setRemoteAddr("10.0.0.8");
        MockHttpServletResponse blockedOtpRes = new MockHttpServletResponse();
        filter.doFilter(blockedOtpReq, blockedOtpRes, new MockFilterChain());
        assertThat(blockedOtpRes.getStatus()).isEqualTo(429);

        for (int i = 0; i < 20; i++) {
            MockHttpServletRequest verifyReq = new MockHttpServletRequest("POST", "/api/v1/auth/otp/verify");
            verifyReq.setRemoteAddr("10.0.0.8");
            MockHttpServletResponse verifyRes = new MockHttpServletResponse();
            filter.doFilter(verifyReq, verifyRes, new MockFilterChain());
            assertThat(verifyRes.getStatus()).isEqualTo(200);
        }
        MockHttpServletRequest blockedVerifyReq = new MockHttpServletRequest("POST", "/api/v1/auth/otp/verify");
        blockedVerifyReq.setRemoteAddr("10.0.0.8");
        MockHttpServletResponse blockedVerifyRes = new MockHttpServletResponse();
        filter.doFilter(blockedVerifyReq, blockedVerifyRes, new MockFilterChain());
        assertThat(blockedVerifyRes.getStatus()).isEqualTo(429);

        // Geo places search, details, and reverse share a 60/min IP bucket
        for (int i = 0; i < 60; i++) {
            MockHttpServletRequest geoReq = new MockHttpServletRequest("GET", "/api/v1/geo/places/search");
            geoReq.setRemoteAddr("10.0.0.9");
            MockHttpServletResponse geoRes = new MockHttpServletResponse();
            filter.doFilter(geoReq, geoRes, new MockFilterChain());
            assertThat(geoRes.getStatus()).isEqualTo(200);
        }
        MockHttpServletRequest blockedGeoReq = new MockHttpServletRequest("GET", "/api/v1/geo/places/reverse");
        blockedGeoReq.setRemoteAddr("10.0.0.9");
        MockHttpServletResponse blockedGeoRes = new MockHttpServletResponse();
        filter.doFilter(blockedGeoReq, blockedGeoRes, new MockFilterChain());
        assertThat(blockedGeoRes.getStatus()).isEqualTo(429);

        MockHttpServletRequest blockedDetailsReq = new MockHttpServletRequest("GET", "/api/v1/geo/places/details");
        blockedDetailsReq.setRemoteAddr("10.0.0.9");
        MockHttpServletResponse blockedDetailsRes = new MockHttpServletResponse();
        filter.doFilter(blockedDetailsReq, blockedDetailsRes, new MockFilterChain());
        assertThat(blockedDetailsRes.getStatus()).isEqualTo(429);
    }
}
