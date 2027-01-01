package com.digiyac.core.identity.service;

import com.digiyac.core.identity.event.OtpChallengeIssuedEvent;
import com.digiyac.core.identity.port.OtpDeliveryPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Dispatches OTP codes strictly {@code AFTER_COMMIT} on a bounded async executor so
 * rolled-back transactions never send invalid codes and slow SMS/email providers never stall HTTP threads.
 */
@Component
public class OtpNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(OtpNotificationListener.class);

    private final ObjectProvider<OtpDeliveryPort> otpDeliveryPortProvider;
    private final Executor notificationExecutor;

    @Autowired
    public OtpNotificationListener(
            ObjectProvider<OtpDeliveryPort> otpDeliveryPortProvider,
            @Autowired(required = false) @Qualifier("notificationTaskExecutor") Executor notificationExecutor
    ) {
        this.otpDeliveryPortProvider = otpDeliveryPortProvider;
        this.notificationExecutor = notificationExecutor;
    }

    public OtpNotificationListener(ObjectProvider<OtpDeliveryPort> otpDeliveryPortProvider) {
        this(otpDeliveryPortProvider, null);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOtpChallengeIssued(OtpChallengeIssuedEvent event) {
        if (event == null) {
            return;
        }
        OtpDeliveryPort deliveryPort = otpDeliveryPortProvider != null
                ? otpDeliveryPortProvider.getIfAvailable()
                : null;
        if (deliveryPort == null) {
            log.warn("No OtpDeliveryPort configured for OTP challenge {}", event.challengeId());
            return;
        }
        Runnable task = () -> {
            try {
                deliveryPort.sendOtp(
                        event.channel(),
                        event.purpose(),
                        event.destination(),
                        event.rawCode(),
                        event.expiresAt()
                );
            } catch (RuntimeException ex) {
                log.error("Failed to dispatch OTP challenge {}: {}", event.challengeId(), ex.getClass().getSimpleName());
            }
        };
        if (notificationExecutor != null) {
            try {
                notificationExecutor.execute(task);
            } catch (RejectedExecutionException ex) {
                log.error("Notification executor saturated; dropped OTP dispatch for challenge {}", event.challengeId());
            }
        } else {
            task.run();
        }
    }
}
