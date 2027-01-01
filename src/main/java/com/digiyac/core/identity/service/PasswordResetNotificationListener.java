package com.digiyac.core.identity.service;

import com.digiyac.core.identity.event.PasswordResetRequestedEvent;
import com.digiyac.core.identity.port.PasswordResetDeliveryPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Dispatches password reset tokens strictly after DB commit on the bounded async executor
 * so failed transactions never send invalid tokens and slow email/SMS providers never stall HTTP threads.
 */
@Component
public class PasswordResetNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetNotificationListener.class);

    private final PasswordResetDeliveryPort deliveryPort;
    private final Executor notificationExecutor;

    @Autowired
    public PasswordResetNotificationListener(
            PasswordResetDeliveryPort deliveryPort,
            @Autowired(required = false) @Qualifier("notificationTaskExecutor") Executor notificationExecutor
    ) {
        this.deliveryPort = deliveryPort;
        this.notificationExecutor = notificationExecutor;
    }

    public PasswordResetNotificationListener(PasswordResetDeliveryPort deliveryPort) {
        this(deliveryPort, null);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPasswordResetRequested(PasswordResetRequestedEvent event) {
        if (deliveryPort == null || event == null) {
            return;
        }
        Runnable task = () -> {
            try {
                deliveryPort.sendPasswordResetToken(
                        event.userId(),
                        event.email(),
                        event.phone(),
                        event.rawToken(),
                        event.expiresAt()
                );
            } catch (RuntimeException ex) {
                log.error("Failed to dispatch password reset token for user {}: {}", event.userId(), ex.getClass().getSimpleName());
            }
        };
        if (notificationExecutor != null) {
            try {
                notificationExecutor.execute(task);
            } catch (RejectedExecutionException ex) {
                log.error("Notification executor saturated; dropped password reset dispatch for user {}", event.userId());
            }
        } else {
            task.run();
        }
    }
}
