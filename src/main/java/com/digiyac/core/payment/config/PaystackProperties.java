package com.digiyac.core.payment.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "digiyac.paystack")
public record PaystackProperties(
        String secretKey,
        String webhookSecret,
        String baseUrl,
        String currency,
        String callbackUrl,
        int connectTimeoutMs,
        int readTimeoutMs,
        long minWithdrawalMinor,
        long maxWithdrawalMinor
) {
    public String effectiveWebhookSecret() {
        if (webhookSecret != null && !webhookSecret.isBlank()) {
            return webhookSecret.trim();
        }
        return secretKey != null ? secretKey.trim() : "";
    }

    public boolean isConfigured() {
        return secretKey != null && !secretKey.isBlank();
    }

    public String normalizedBaseUrl() {
        String url = (baseUrl == null || baseUrl.isBlank()) ? "https://api.paystack.co" : baseUrl.trim();
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    public String normalizedCurrency() {
        return (currency == null || currency.isBlank()) ? "GHS" : currency.trim().toUpperCase();
    }
}
