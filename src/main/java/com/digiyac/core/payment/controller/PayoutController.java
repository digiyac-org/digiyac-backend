package com.digiyac.core.payment.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.payment.dto.PayoutRecipientResponse;
import com.digiyac.core.payment.dto.PayoutWithdrawalResponse;
import com.digiyac.core.payment.dto.RegisterPayoutRecipientRequest;
import com.digiyac.core.payment.dto.RequestWithdrawalRequest;
import com.digiyac.core.payment.service.PayoutService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/payouts")
public class PayoutController {

    private final PayoutService payoutService;

    public PayoutController(PayoutService payoutService) {
        this.payoutService = payoutService;
    }

    @PostMapping("/recipients")
    public ResponseEntity<ApiResponse<PayoutRecipientResponse>> registerRecipient(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody RegisterPayoutRecipientRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Payout recipient registered", payoutService.registerRecipient(currentUser, request)));
    }

    @GetMapping("/recipients")
    public ApiResponse<List<PayoutRecipientResponse>> myRecipients(
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(payoutService.myRecipients(currentUser.userId()));
    }

    @PostMapping("/withdrawals")
    public ResponseEntity<ApiResponse<PayoutWithdrawalResponse>> requestWithdrawal(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @Valid @RequestBody RequestWithdrawalRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Withdrawal initiated", payoutService.requestWithdrawal(currentUser, request)));
    }

    @GetMapping("/withdrawals/my")
    public ApiResponse<List<PayoutWithdrawalResponse>> myWithdrawals(
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(payoutService.myWithdrawals(currentUser.userId()));
    }

    @GetMapping("/withdrawals/{reference}")
    public ApiResponse<PayoutWithdrawalResponse> getWithdrawal(
            @PathVariable String reference,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(payoutService.getByReference(reference, currentUser));
    }

    @GetMapping("/withdrawals/{reference}/verify")
    public ApiResponse<PayoutWithdrawalResponse> verifyWithdrawal(
            @PathVariable String reference,
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok("Withdrawal status verified", payoutService.verifyWithdrawal(reference, currentUser));
    }
}
