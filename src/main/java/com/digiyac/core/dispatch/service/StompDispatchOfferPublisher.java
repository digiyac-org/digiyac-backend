package com.digiyac.core.dispatch.service;

import com.digiyac.core.dispatch.dto.DispatchOfferResponse;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class StompDispatchOfferPublisher implements DispatchOfferPublisher {

    private final SimpMessagingTemplate messagingTemplate;

    public StompDispatchOfferPublisher(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    @Override
    public void pushOffer(UUID runnerId, DispatchOfferResponse offer) {
        messagingTemplate.convertAndSendToUser(runnerId.toString(), "/queue/offers", offer);
    }
}
