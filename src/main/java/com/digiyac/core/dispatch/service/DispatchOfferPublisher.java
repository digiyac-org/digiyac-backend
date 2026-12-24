package com.digiyac.core.dispatch.service;

import com.digiyac.core.dispatch.dto.DispatchOfferResponse;

import java.util.UUID;

public interface DispatchOfferPublisher {

    void pushOffer(UUID runnerId, DispatchOfferResponse offer);
}
