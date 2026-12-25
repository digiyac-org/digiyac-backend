package com.digiyac.core.payment.client;

import com.digiyac.core.payment.PaymentChannel;
import com.digiyac.core.payment.PayoutChannel;

public interface PaystackClient {

    InitializeResult initializeTransaction(
            String email,
            long amountMinor,
            String currency,
            String reference,
            String callbackUrl,
            String[] channels
    );

    MobileMoneyChargeResult chargeMobileMoney(
            String email,
            long amountMinor,
            String currency,
            String reference,
            String phoneNumber,
            PaymentChannel provider
    );

    VerifyTransactionResult verifyTransaction(String reference);

    TransferRecipientResult createMobileMoneyRecipient(
            String name,
            String accountNumber,
            PayoutChannel channel,
            String currency
    );

    TransferResult initiateTransfer(
            long amountMinor,
            String recipientCode,
            String reference,
            String reason
    );

    TransferVerifyResult verifyTransfer(String reference);

    record InitializeResult(String authorizationUrl, String accessCode, String reference) {}

    record MobileMoneyChargeResult(
            String reference,
            String status,
            String displayText,
            String gatewayResponse
    ) {}

    record VerifyTransactionResult(
            String reference,
            String status,
            long amountMinor,
            String currency,
            String customerEmail,
            String channel,
            String gatewayResponse,
            String providerReference
    ) {}

    record TransferRecipientResult(String recipientCode, String name, String accountNumber, String bankCode) {}

    record TransferResult(String transferCode, String reference, String status, String message) {}

    record TransferVerifyResult(String reference, String transferCode, String status, long amountMinor, String currency, String failureReason) {}
}
