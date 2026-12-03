package com.digiyac.core.wallet.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.identity.AuthenticatedUser;
import com.digiyac.core.wallet.dto.PlatformFinanceSnapshot;
import com.digiyac.core.wallet.dto.WalletSummaryResponse;
import com.digiyac.core.wallet.dto.WalletTransactionResponse;
import com.digiyac.core.wallet.service.LedgerService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/wallets")
public class WalletController {

    private final LedgerService ledgerService;

    public WalletController(LedgerService ledgerService) {
        this.ledgerService = ledgerService;
    }

    @GetMapping("/me")
    public ApiResponse<WalletSummaryResponse> myWallet(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestParam(defaultValue = "GHS") String currency
    ) {
        return ApiResponse.ok(ledgerService.getOrCreateUserWallet(currentUser.userId(), currency));
    }

    @GetMapping("/me/transactions")
    public ApiResponse<List<WalletTransactionResponse>> myTransactions(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestParam(defaultValue = "GHS") String currency
    ) {
        return ApiResponse.ok(ledgerService.getRecentTransactions(currentUser.userId(), currency));
    }

    @GetMapping("/system/summary")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ApiResponse<PlatformFinanceSnapshot> systemSummary(
            @RequestParam(defaultValue = "GHS") String currency
    ) {
        return ApiResponse.ok(ledgerService.getPlatformFinanceSnapshot(currency));
    }
}
