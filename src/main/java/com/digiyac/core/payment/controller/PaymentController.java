package com.digiyac.core.payment.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.common.DomainException;
import com.digiyac.core.config.ApiRateLimitFilter;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.payment.PaymentPurpose;
import com.digiyac.core.payment.dto.InitializePaymentRequest;
import com.digiyac.core.payment.dto.PaymentTransactionResponse;
import com.digiyac.core.payment.service.PaystackPaymentService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/payments")
public class PaymentController {

    private final PaystackPaymentService paymentService;

    public PaymentController(PaystackPaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping("/initialize")
    public ResponseEntity<ApiResponse<PaymentTransactionResponse>> initialize(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody InitializePaymentRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Payment initialized", paymentService.initializePayment(currentUser, request)));
    }

    @PostMapping("/wallet-topup")
    public ResponseEntity<ApiResponse<PaymentTransactionResponse>> walletTopUp(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody InitializePaymentRequest request
    ) {
        InitializePaymentRequest topUp = new InitializePaymentRequest(
                PaymentPurpose.WALLET_TOPUP,
                request.channel(),
                request.amountMinor(),
                null,
                request.email(),
                request.phoneNumber()
        );
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Wallet top-up initialized", paymentService.initializePayment(currentUser, topUp)));
    }

    @PostMapping("/escrow/{orderId}")
    public ResponseEntity<ApiResponse<PaymentTransactionResponse>> fundOrderEscrow(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody InitializePaymentRequest request
    ) {
        InitializePaymentRequest escrow = new InitializePaymentRequest(
                PaymentPurpose.ORDER_ESCROW,
                request.channel(),
                request.amountMinor(),
                orderId,
                request.email(),
                request.phoneNumber()
        );
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Order escrow payment initialized", paymentService.initializePayment(currentUser, escrow)));
    }

    @GetMapping("/verify/{reference}")
    public ApiResponse<PaymentTransactionResponse> verify(
            @PathVariable String reference,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok("Payment verification completed", paymentService.verifyAndSettle(reference, currentUser));
    }

    @GetMapping("/my")
    public ApiResponse<List<PaymentTransactionResponse>> myPayments(
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(paymentService.myPayments(currentUser.userId()));
    }

    @GetMapping("/escrow/{orderId}")
    public ApiResponse<PaymentTransactionResponse> latestEscrowPayment(
            @PathVariable UUID orderId,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(paymentService.latestEscrowPaymentForOrder(orderId, currentUser));
    }

    @GetMapping("/{reference}")
    public ApiResponse<PaymentTransactionResponse> getByReference(
            @PathVariable String reference,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(paymentService.getByReference(reference, currentUser));
    }

    @PostMapping("/webhooks/paystack")
    public ApiResponse<String> paystackWebhook(
            @RequestBody byte[] rawBody,
            @RequestHeader(value = "X-Paystack-Signature", required = false) String signature
    ) {
        if (rawBody != null && rawBody.length > ApiRateLimitFilter.MAX_WEBHOOK_BYTES) {
            throw new DomainException(HttpStatus.PAYLOAD_TOO_LARGE, "Webhook payload exceeds maximum allowed size");
        }
        String status = paymentService.handleWebhook(rawBody, signature);
        return ApiResponse.ok("Webhook processed", status);
    }
}
