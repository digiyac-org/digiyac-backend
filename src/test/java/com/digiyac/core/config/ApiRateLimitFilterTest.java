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
    }
}
