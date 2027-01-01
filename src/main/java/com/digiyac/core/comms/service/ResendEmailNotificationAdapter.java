package com.digiyac.core.comms.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Transactional email adapter backed by Resend ({@code POST /emails}).
 * Inactive unless {@code digiyac.notifications.resend.api-key} is explicitly configured.
 */
@Component
public class ResendEmailNotificationAdapter {

    private static final Logger log = LoggerFactory.getLogger(ResendEmailNotificationAdapter.class);

    private final RestClient restClient;
    private final String apiKey;
    private final String fromAddress;

    @Autowired
    public ResendEmailNotificationAdapter(
            @Value("${digiyac.notifications.resend.api-key:}") String apiKey,
            @Value("${digiyac.notifications.resend.base-url:https://api.resend.com}") String baseUrl,
            @Value("${digiyac.notifications.resend.from-address:DIGIYAC <no-reply@digiyac.com>}") String fromAddress,
            @Value("${digiyac.notifications.connect-timeout-ms:5000}") int connectTimeoutMs,
            @Value("${digiyac.notifications.read-timeout-ms:10000}") int readTimeoutMs
    ) {
        this(buildClient(baseUrl, connectTimeoutMs, readTimeoutMs), apiKey, fromAddress);
    }

    public ResendEmailNotificationAdapter(RestClient restClient, String apiKey, String fromAddress) {
        this.restClient = restClient;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.fromAddress = sanitizeHeaderValue(
                fromAddress == null || fromAddress.isBlank() ? "DIGIYAC <no-reply@digiyac.com>" : fromAddress);
    }

    public boolean isConfigured() {
        return !apiKey.isEmpty();
    }

    public boolean sendEmail(String recipientEmail, String subject, String textBody) {
        if (!isConfigured() || recipientEmail == null || recipientEmail.isBlank() || textBody == null || textBody.isBlank()) {
            return false;
        }
        String cleanRecipient = sanitizeHeaderValue(recipientEmail);
        String cleanSubject = sanitizeHeaderValue(subject == null ? "DIGIYAC Notification" : subject);
        if (cleanRecipient.isEmpty() || !cleanRecipient.contains("@")) {
            return false;
        }

        Map<String, Object> payload = Map.of(
                "from", fromAddress,
                "to", List.of(cleanRecipient),
                "subject", cleanSubject,
                "text", textBody
        );
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> responseBody = restClient.post()
                    .uri("/emails")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(Map.class);
            Object id = responseBody != null ? responseBody.get("id") : null;
            if (id != null && !String.valueOf(id).isBlank()) {
                return true;
            }
            log.warn("Resend email provider returned unexpected response without message id");
            return false;
        } catch (RestClientResponseException ex) {
            log.error("Resend email delivery failed with HTTP {}", ex.getStatusCode().value());
            return false;
        } catch (RuntimeException ex) {
            log.error("Resend email delivery failed: {}", ex.getClass().getSimpleName());
            return false;
        }
    }

    private static String sanitizeHeaderValue(String value) {
        return value.replaceAll("[\\p{Cntrl}\\u2028\\u2029]+", " ").trim();
    }

    private static RestClient buildClient(String baseUrl, int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(Math.max(1_000, connectTimeoutMs)));
        factory.setReadTimeout(Duration.ofMillis(Math.max(1_000, readTimeoutMs)));
        return RestClient.builder()
                .baseUrl(baseUrl == null || baseUrl.isBlank() ? "https://api.resend.com" : baseUrl.trim())
                .requestFactory(factory)
                .build();
    }
}
