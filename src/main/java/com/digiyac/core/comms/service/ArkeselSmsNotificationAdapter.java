package com.digiyac.core.comms.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Ghana SMS adapter backed by Arkesel SMS API v2 ({@code POST /api/v2/sms/send}).
 * Inactive unless {@code digiyac.notifications.arkesel.api-key} is explicitly configured.
 */
@Component
public class ArkeselSmsNotificationAdapter {

    private static final Logger log = LoggerFactory.getLogger(ArkeselSmsNotificationAdapter.class);

    private final RestClient restClient;
    private final String apiKey;
    private final String senderId;

    @Autowired
    public ArkeselSmsNotificationAdapter(
            @Value("${digiyac.notifications.arkesel.api-key:}") String apiKey,
            @Value("${digiyac.notifications.arkesel.base-url:https://sms.arkesel.com}") String baseUrl,
            @Value("${digiyac.notifications.arkesel.sender-id:DIGIYAC}") String senderId,
            @Value("${digiyac.notifications.connect-timeout-ms:5000}") int connectTimeoutMs,
            @Value("${digiyac.notifications.read-timeout-ms:10000}") int readTimeoutMs
    ) {
        this(buildClient(baseUrl, connectTimeoutMs, readTimeoutMs), apiKey, senderId);
    }

    public ArkeselSmsNotificationAdapter(RestClient restClient, String apiKey, String senderId) {
        this.restClient = restClient;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.senderId = sanitizeSenderId(senderId);
    }

    public boolean isConfigured() {
        return !apiKey.isEmpty();
    }

    public boolean sendSms(String e164Phone, String messageBody) {
        if (!isConfigured() || e164Phone == null || e164Phone.isBlank() || messageBody == null || messageBody.isBlank()) {
            return false;
        }
        String msisdn = formatArkeselMsisdn(e164Phone);
        if (msisdn.isEmpty()) {
            return false;
        }
        Map<String, Object> payload = Map.of(
                "sender", senderId,
                "message", messageBody,
                "recipients", List.of(msisdn)
        );
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> responseBody = restClient.post()
                    .uri("/api/v2/sms/send")
                    .header("api-key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(Map.class);
            Object status = responseBody != null ? responseBody.get("status") : null;
            if (status != null && "success".equalsIgnoreCase(String.valueOf(status).trim())) {
                return true;
            }
            Object code = responseBody != null ? responseBody.get("code") : null;
            log.warn("Arkesel SMS provider rejected delivery (status={}, code={})", status, code);
            return false;
        } catch (RestClientResponseException ex) {
            log.error("Arkesel SMS delivery failed with HTTP {}", ex.getStatusCode().value());
            return false;
        } catch (RuntimeException ex) {
            log.error("Arkesel SMS delivery failed: {}", ex.getClass().getSimpleName());
            return false;
        }
    }

    static String formatArkeselMsisdn(String phone) {
        String digits = phone.replaceAll("[^0-9]", "");
        if (digits.startsWith("0") && digits.length() == 10) {
            return "233" + digits.substring(1);
        }
        return digits;
    }

    private static String sanitizeSenderId(String raw) {
        if (raw == null || raw.isBlank()) {
            return "DIGIYAC";
        }
        String cleaned = raw.replaceAll("[^A-Za-z0-9]", "");
        if (cleaned.isEmpty()) {
            return "DIGIYAC";
        }
        return cleaned.length() > 11 ? cleaned.substring(0, 11) : cleaned;
    }

    private static RestClient buildClient(String baseUrl, int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(Math.max(1_000, connectTimeoutMs)));
        factory.setReadTimeout(Duration.ofMillis(Math.max(1_000, readTimeoutMs)));
        return RestClient.builder()
                .baseUrl(baseUrl == null || baseUrl.isBlank() ? "https://sms.arkesel.com" : baseUrl.trim())
                .requestFactory(factory)
                .build();
    }
}
