package com.digiyac.core.identity.service;

import com.digiyac.core.identity.event.PasswordResetRequestedEvent;
import com.digiyac.core.identity.port.PasswordResetDeliveryPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Dispatches password reset tokens strictly after DB commit so failed transactions never send invalid tokens.
 */
@Component
public class PasswordResetNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetNotificationListener.class);

    private final PasswordResetDeliveryPort deliveryPort;

    public PasswordResetNotificationListener(PasswordResetDeliveryPort deliveryPort) {
        this.deliveryPort = deliveryPort;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPasswordResetRequested(PasswordResetRequestedEvent event) {
        if (deliveryPort == null || event == null) {
            return;
        }
        try {
            deliveryPort.sendPasswordResetToken(
                    event.userId(),
                    event.email(),
                    event.phone(),
                    event.rawToken(),
                    event.expiresAt()
            );
        } catch (RuntimeException ex) {
            log.error("Failed to dispatch password reset token for user {}: {}", event.userId(), ex.getMessage());
        }
    }
}
