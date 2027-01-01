package com.digiyac.core.dispatch.service;

import com.digiyac.core.dispatch.dto.OrderTrackingUpdateResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class StompTrackingTelemetryPublisher implements TrackingTelemetryPublisher {

    private static final Logger log = LoggerFactory.getLogger(StompTrackingTelemetryPublisher.class);

    private final SimpMessagingTemplate messagingTemplate;

    public StompTrackingTelemetryPublisher(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    @Override
    public void publishTrackingUpdate(UUID orderId, UUID requesterId, OrderTrackingUpdateResponse update) {
        if (orderId == null || update == null) {
            return;
        }
        try {
            messagingTemplate.convertAndSend("/topic/orders/" + orderId + "/tracking", update);
            if (requesterId != null) {
                messagingTemplate.convertAndSendToUser(requesterId.toString(), "/queue/tracking", update);
            }
        } catch (RuntimeException ex) {
            log.warn("Failed to publish tracking telemetry update for order {}: {}", orderId, ex.getMessage());
        }
    }
}
