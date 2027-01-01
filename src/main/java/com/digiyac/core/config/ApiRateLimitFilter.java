package com.digiyac.core.config;

import com.digiyac.core.common.ApiResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Bounded in-memory sliding-window rate limiter and webhook body-size guard.
 */
public class ApiRateLimitFilter extends OncePerRequestFilter {

    public static final long MAX_WEBHOOK_BYTES = 262_144L;
    private static final long WINDOW_MILLIS = 60_000L;
    private static final int MAX_TRACKED_KEYS = 10_000;

    private static final int AUTH_LIMIT = 20;
    private static final int AUTH_REFRESH_IP_LIMIT = 120;
    private static final int AUTH_LOGOUT_IP_LIMIT = 60;
    private static final int PASSWORD_RESET_REQUEST_IP_LIMIT = 20;
    private static final int PASSWORD_RESET_CONFIRM_IP_LIMIT = 20;
    private static final int OTP_REQUEST_IP_LIMIT = 10;
    private static final int OTP_VERIFY_IP_LIMIT = 20;
    // Supports 5s live tracking polls across shared campus Wi-Fi NATs while curbing scraping.
    private static final int TRACK_LIMIT = 60;
    private static final int GEO_PLACES_IP_LIMIT = 60;
    // NAT-safe IP burst ceiling for courier GPS telemetry and presence updates (per-runner 30/min in DispatchService).
    private static final int DISPATCH_TELEMETRY_IP_LIMIT = 240;
    private static final int WEBHOOK_LIMIT = 120;
    private static final int PAYMENTS_LIMIT = 15;
    // NAT-safe IP burst ceiling; per-user 20 msg/min limit is enforced in OrderChatService.
    private static final int ORDER_CHAT_IP_BURST_LIMIT = 120;
    private static final Pattern ORDER_CHAT_PATH = Pattern.compile("^/api/v1/orders/[^/]+/chat$");

    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final Clock clock;
    private final ConcurrentHashMap<String, Deque<Long>> buckets = new ConcurrentHashMap<>();

    public ApiRateLimitFilter(ObjectMapper objectMapper, boolean enabled) {
        this(objectMapper, enabled, Clock.systemUTC());
    }

    public ApiRateLimitFilter(ObjectMapper objectMapper, boolean enabled, Clock clock) {
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (!enabled) {
            filterChain.doFilter(request, response);
            return;
        }

        String method = request.getMethod();
        String path = resolvePath(request);

        if (HttpMethod.POST.matches(method) && "/api/v1/payments/webhooks/paystack".equals(path)) {
            if (request.getContentLengthLong() > MAX_WEBHOOK_BYTES) {
                writeJsonError(
                        response,
                        HttpStatus.PAYLOAD_TOO_LARGE.value(),
                        "Webhook payload exceeds maximum allowed size"
                );
                return;
            }
        }

        RateRule rule = resolveRule(method, path);
        if (rule != null && !tryAcquire(rule.bucketName() + ":" + resolveClientKey(request), rule.maxRequests())) {
            response.setHeader("Retry-After", "60");
            writeJsonError(
                    response,
                    HttpStatus.TOO_MANY_REQUESTS.value(),
                    "Too many requests; please try again shortly"
            );
            return;
        }

        filterChain.doFilter(request, response);
    }

    private boolean tryAcquire(String key, int maxRequests) {
        long now = clock.millis();
        long cutoff = now - WINDOW_MILLIS;

        if (buckets.size() >= MAX_TRACKED_KEYS && !buckets.containsKey(key)) {
            evictStaleBuckets(cutoff);
            if (buckets.size() >= MAX_TRACKED_KEYS) {
                return false;
            }
        }

        Deque<Long> timestamps = buckets.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= maxRequests) {
                return false;
            }
            timestamps.addLast(now);
            return true;
        }
    }

    private void evictStaleBuckets(long cutoff) {
        Iterator<Map.Entry<String, Deque<Long>>> iterator = buckets.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, Deque<Long>> entry = iterator.next();
            Deque<Long> deque = entry.getValue();
            synchronized (deque) {
                while (!deque.isEmpty() && deque.peekFirst() <= cutoff) {
                    deque.pollFirst();
                }
                if (deque.isEmpty()) {
                    iterator.remove();
                }
            }
        }
    }

    private static RateRule resolveRule(String method, String path) {
        if (HttpMethod.POST.matches(method) && "/api/v1/auth/refresh".equals(path)) {
            return new RateRule("auth-refresh-ip", AUTH_REFRESH_IP_LIMIT);
        }
        if (HttpMethod.POST.matches(method)
                && ("/api/v1/auth/logout".equals(path) || "/api/v1/auth/logout-all".equals(path))) {
            return new RateRule("auth-logout-ip", AUTH_LOGOUT_IP_LIMIT);
        }
        if (HttpMethod.POST.matches(method) && "/api/v1/auth/password-reset/request".equals(path)) {
            return new RateRule("auth-password-reset-request", PASSWORD_RESET_REQUEST_IP_LIMIT);
        }
        if (HttpMethod.POST.matches(method) && "/api/v1/auth/password-reset/confirm".equals(path)) {
            return new RateRule("auth-password-reset-confirm", PASSWORD_RESET_CONFIRM_IP_LIMIT);
        }
        if (HttpMethod.POST.matches(method) && "/api/v1/auth/otp/request".equals(path)) {
            return new RateRule("auth-otp-request", OTP_REQUEST_IP_LIMIT);
        }
        if (HttpMethod.POST.matches(method) && "/api/v1/auth/otp/verify".equals(path)) {
            return new RateRule("auth-otp-verify", OTP_VERIFY_IP_LIMIT);
        }
        if (HttpMethod.POST.matches(method) && path.startsWith("/api/v1/auth/")) {
            return new RateRule("auth", AUTH_LIMIT);
        }
        if (HttpMethod.GET.matches(method) && path.startsWith("/api/v1/deliveries/track/")) {
            return new RateRule("track", TRACK_LIMIT);
        }
        if (HttpMethod.GET.matches(method)
                && ("/api/v1/geo/places/search".equals(path)
                        || "/api/v1/geo/places/details".equals(path)
                        || "/api/v1/geo/places/reverse".equals(path))) {
            return new RateRule("geo-places-ip", GEO_PLACES_IP_LIMIT);
        }
        if (HttpMethod.POST.matches(method) && "/api/v1/payments/webhooks/paystack".equals(path)) {
            return new RateRule("paystack-webhook", WEBHOOK_LIMIT);
        }
        if (HttpMethod.POST.matches(method) && path.startsWith("/api/v1/payments/")) {
            return new RateRule("payments", PAYMENTS_LIMIT);
        }
        if (HttpMethod.POST.matches(method) && ORDER_CHAT_PATH.matcher(path).matches()) {
            return new RateRule("order-chat-ip", ORDER_CHAT_IP_BURST_LIMIT);
        }
        if (HttpMethod.POST.matches(method)
                && ("/api/v1/dispatch/telemetry".equals(path)
                        || (path.startsWith("/api/v1/dispatch/presence/")
                                && !"/api/v1/dispatch/presence/offline".equals(path)))) {
            return new RateRule("dispatch-telemetry-ip", DISPATCH_TELEMETRY_IP_LIMIT);
        }
        return null;
    }

    private static String resolvePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }

    private static String resolveClientKey(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        return (remoteAddr == null || remoteAddr.isBlank()) ? "unknown" : remoteAddr;
    }

    private void writeJsonError(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getWriter(), ApiResponse.error(message));
    }

    private record RateRule(String bucketName, int maxRequests) {
    }
}
