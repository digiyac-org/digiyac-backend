package com.digiyac.core.dispatch.controller;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.dispatch.dto.DispatchOfferResponse;
import com.digiyac.core.dispatch.service.DispatchService;
import com.digiyac.core.identity.AuthenticatedUser;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/courier/dispatch/offers")
public class DispatchController {

    private final DispatchService dispatchService;

    public DispatchController(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @GetMapping
    public ApiResponse<List<DispatchOfferResponse>> list(
            @AuthenticationPrincipal AuthenticatedUser currentUser
    ) {
        return ApiResponse.ok(dispatchService.listOffers(currentUser.userId()));
    }

    @GetMapping("/{offerId}")
    public ApiResponse<DispatchOfferResponse> get(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID offerId
    ) {
        return ApiResponse.ok(dispatchService.getOffer(currentUser.userId(), offerId));
    }

    @PostMapping("/{offerId}/accept")
    public ApiResponse<DispatchOfferResponse> accept(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID offerId
    ) {
        return ApiResponse.ok("Dispatch offer accepted",
                dispatchService.acceptOffer(currentUser.userId(), offerId));
    }

    @PostMapping("/{offerId}/reject")
    public ApiResponse<DispatchOfferResponse> reject(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID offerId
    ) {
        return ApiResponse.ok("Dispatch offer rejected",
                dispatchService.rejectOffer(currentUser.userId(), offerId));
    }
}
