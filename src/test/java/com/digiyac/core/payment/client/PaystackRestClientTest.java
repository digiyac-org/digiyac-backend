package com.digiyac.core.payment.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class PaystackRestClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void extractsDetailedDataMessageFromChargeAttemptedResponse() throws Exception {
        String json = """
                {
                  "status": false,
                  "message": "Charge attempted",
                  "data": {
                    "reference": "DGY-TOP-TEST1234",
                    "status": "failed",
                    "message": "Test mobile money number must be 0551234987"
                  }
                }
                """;
        JsonNode body = objectMapper.readTree(json);
        String msg = PaystackRestClient.extractErrorMessage(body, 400);
        assertEquals("Charge attempted — Test mobile money number must be 0551234987", msg);
    }

    @Test
    void fallsBackToGatewayResponseAndDisplayText() throws Exception {
        String json = """
                {
                  "status": false,
                  "message": "Charge attempted",
                  "data": {
                    "status": "failed",
                    "gateway_response": "Insufficient funds"
                  }
                }
                """;
        JsonNode body = objectMapper.readTree(json);
        assertEquals("Charge attempted — Insufficient funds", PaystackRestClient.extractErrorMessage(body, 400));
    }

    @Test
    void treatsPendingAndPayOfflineChargeResponsesAsRecoverable() throws Exception {
        String json = """
                {
                  "status": false,
                  "message": "Charge attempted",
                  "data": {
                    "reference": "DGY-TOP-MOMO99",
                    "status": "pay_offline",
                    "display_text": "Approve the prompt on your phone"
                  }
                }
                """;
        JsonNode body = objectMapper.readTree(json);
        JsonNode recovered = PaystackRestClient.tryExtractRecoverableCharge(body);
        assertNotNull(recovered);
        assertEquals("pay_offline", recovered.path("status").asText());
    }

    @Test
    void doesNotTreatFailedChargeAsRecoverable() throws Exception {
        String json = """
                {
                  "status": false,
                  "message": "Charge attempted",
                  "data": {
                    "reference": "DGY-TOP-FAIL01",
                    "status": "failed",
                    "message": "Declined"
                  }
                }
                """;
        JsonNode body = objectMapper.readTree(json);
        assertNull(PaystackRestClient.tryExtractRecoverableCharge(body));
    }
}
