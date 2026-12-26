package com.digiyac.core.payment.client;

import com.digiyac.core.common.DomainException;
import com.digiyac.core.payment.PaymentChannel;
import com.digiyac.core.payment.PayoutChannel;
import com.digiyac.core.payment.config.PaystackProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
@EnableConfigurationProperties(PaystackProperties.class)
public class PaystackRestClient implements PaystackClient {

    private static final Logger log = LoggerFactory.getLogger(PaystackRestClient.class);

    private final PaystackProperties properties;
    private final RestClient restClient;

    @Autowired
    public PaystackRestClient(PaystackProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.connectTimeoutMs() > 0 ? properties.connectTimeoutMs() : 5000));
        factory.setReadTimeout(Duration.ofMillis(properties.readTimeoutMs() > 0 ? properties.readTimeoutMs() : 15000));

        this.restClient = RestClient.builder()
                .baseUrl(properties.normalizedBaseUrl())
                .requestFactory(factory)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    public PaystackRestClient(PaystackProperties properties, RestClient restClient) {
        this.properties = properties;
        this.restClient = restClient;
    }

    @Override
    public InitializeResult initializeTransaction(
            String email,
            long amountMinor,
            String currency,
            String reference,
            String callbackUrl,
            String[] channels
    ) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("amount", amountMinor);
        body.put("currency", currency);
        body.put("reference", reference);
        if (callbackUrl != null && !callbackUrl.isBlank()) {
            body.put("callback_url", callbackUrl);
        }
        if (channels != null && channels.length > 0) {
            body.put("channels", channels);
        }

        JsonNode data = post("/transaction/initialize", body);
        return new InitializeResult(
                text(data, "authorization_url"),
                text(data, "access_code"),
                text(data, "reference")
        );
    }

    @Override
    public MobileMoneyChargeResult chargeMobileMoney(
            String email,
            long amountMinor,
            String currency,
            String reference,
            String phoneNumber,
            PaymentChannel provider
    ) {
        Map<String, Object> mobileMoney = new LinkedHashMap<>();
        mobileMoney.put("phone", phoneNumber);
        mobileMoney.put("provider", provider.getPaystackCode());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("email", email);
        body.put("amount", amountMinor);
        body.put("currency", currency);
        body.put("reference", reference);
        body.put("mobile_money", mobileMoney);

        JsonNode data = post("/charge", body);
        return new MobileMoneyChargeResult(
                text(data, "reference"),
                text(data, "status"),
                text(data, "display_text"),
                text(data, "gateway_response")
        );
    }

    @Override
    public VerifyTransactionResult verifyTransaction(String reference) {
        JsonNode data = get("/transaction/verify/" + reference);
        JsonNode customer = data.path("customer");
        return new VerifyTransactionResult(
                text(data, "reference"),
                text(data, "status"),
                data.path("amount").asLong(0L),
                text(data, "currency"),
                text(customer, "email"),
                text(data, "channel"),
                text(data, "gateway_response"),
                data.path("id").asText(null)
        );
    }

    @Override
    public TransferRecipientResult createMobileMoneyRecipient(
            String name,
            String accountNumber,
            PayoutChannel channel,
            String currency
    ) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "mobile_money");
        body.put("name", name);
        body.put("account_number", accountNumber);
        body.put("bank_code", channel.getPaystackBankCode());
        body.put("currency", currency);

        JsonNode data = post("/transferrecipient", body);
        return new TransferRecipientResult(
                text(data, "recipient_code"),
                text(data, "name"),
                accountNumber,
                channel.getPaystackBankCode()
        );
    }

    @Override
    public TransferResult initiateTransfer(
            long amountMinor,
            String recipientCode,
            String reference,
            String reason
    ) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("source", "balance");
        body.put("amount", amountMinor);
        body.put("recipient", recipientCode);
        body.put("reference", reference);
        body.put("reason", reason);

        JsonNode data = post("/transfer", body);
        return new TransferResult(
                text(data, "transfer_code"),
                text(data, "reference"),
                text(data, "status"),
                text(data, "message")
        );
    }

    @Override
    public TransferVerifyResult verifyTransfer(String reference) {
        JsonNode data = get("/transfer/verify/" + reference);
        return new TransferVerifyResult(
                text(data, "reference"),
                text(data, "transfer_code"),
                text(data, "status"),
                data.path("amount").asLong(0L),
                text(data, "currency"),
                text(data, "failure_reason")
        );
    }

    private JsonNode post(String path, Map<String, Object> body) {
        requireConfigured();
        try {
            JsonNode root = restClient.post()
                    .uri(path)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.secretKey().trim())
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            return unwrapData(root, path);
        } catch (RestClientResponseException ex) {
            log.warn("Paystack POST {} failed with status {}", path, ex.getStatusCode().value());
            if (ex.getStatusCode().is5xxServerError() || ex.getStatusCode().value() == 408) {
                throw new PaystackAmbiguousException("Payment provider returned server error or timeout (HTTP " + ex.getStatusCode().value() + "); verify status before retrying");
            }
            throw DomainException.conflict("Payment provider rejected request: " + extractErrorMessage(ex));
        } catch (RestClientException ex) {
            log.warn("Paystack POST {} transport error: {}", path, ex.getMessage());
            throw new PaystackAmbiguousException("Payment provider request timed out or failed in transit; verify status before retrying");
        }
    }

    private JsonNode get(String path) {
        requireConfigured();
        try {
            JsonNode root = restClient.get()
                    .uri(path)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + properties.secretKey().trim())
                    .retrieve()
                    .body(JsonNode.class);
            return unwrapData(root, path);
        } catch (RestClientResponseException ex) {
            log.warn("Paystack GET {} failed with status {}", path, ex.getStatusCode().value());
            if (ex.getStatusCode().is5xxServerError() || ex.getStatusCode().value() == 408) {
                throw new PaystackAmbiguousException("Payment verification temporarily unavailable or timed out (HTTP " + ex.getStatusCode().value() + ")");
            }
            throw DomainException.conflict("Payment verification failed: " + extractErrorMessage(ex));
        } catch (RestClientException ex) {
            log.warn("Paystack GET {} transport error: {}", path, ex.getMessage());
            throw new PaystackAmbiguousException("Payment provider verification timed out; please retry");
        }
    }

    private JsonNode unwrapData(JsonNode root, String path) {
        if (root == null || !root.path("status").asBoolean(false)) {
            String msg = root != null ? root.path("message").asText("Unknown Paystack error") : "Empty Paystack response";
            log.warn("Paystack {} returned status=false: {}", path, msg);
            throw DomainException.conflict("Payment provider error: " + msg);
        }
        return root.path("data");
    }

    private void requireConfigured() {
        if (!properties.isConfigured()) {
            throw DomainException.conflict("Paystack secret key is not configured on the server");
        }
    }

    private static String extractErrorMessage(RestClientResponseException ex) {
        try {
            JsonNode body = ex.getResponseBodyAs(JsonNode.class);
            if (body != null && body.hasNonNull("message")) {
                return body.path("message").asText();
            }
        } catch (Exception ignored) {
            // fall back to HTTP status text
        }
        return "HTTP " + ex.getStatusCode().value();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() ? null : value.asText();
    }
}
