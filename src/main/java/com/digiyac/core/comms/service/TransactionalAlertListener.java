package com.digiyac.core.comms.service;

import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.event.OrderAssignedEvent;
import com.digiyac.core.delivery.event.OrderDeliveredEvent;
import com.digiyac.core.delivery.event.OrderDisputedEvent;
import com.digiyac.core.delivery.port.DeliveryChatOrderView;
import com.digiyac.core.delivery.port.DeliveryChatPort;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.UserSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Dispatches transactional SMS/Email delivery alerts strictly {@code AFTER_COMMIT}.
 * Uses a fresh read-only {@code PROPAGATION_REQUIRES_NEW} transaction for contact lookups
 * and offloads outbound HTTP delivery to the bounded notification executor so slow providers
 * never block core delivery API threads.
 */
@Component
public class TransactionalAlertListener {

    private static final Logger log = LoggerFactory.getLogger(TransactionalAlertListener.class);

    private final CommsNotificationBridge notificationBridge;
    private final ObjectProvider<DeliveryChatPort> deliveryChatPortProvider;
    private final ObjectProvider<IdentityFacade> identityFacadeProvider;
    private final TransactionTemplate readOnlyNewTx;
    private final Executor notificationExecutor;
    private final boolean enabled;

    @Autowired
    public TransactionalAlertListener(
            CommsNotificationBridge notificationBridge,
            ObjectProvider<DeliveryChatPort> deliveryChatPortProvider,
            ObjectProvider<IdentityFacade> identityFacadeProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider,
            @Autowired(required = false) @Qualifier("notificationTaskExecutor") Executor notificationExecutor,
            @Value("${digiyac.notifications.transactional-alerts-enabled:true}") boolean enabled
    ) {
        this.notificationBridge = notificationBridge;
        this.deliveryChatPortProvider = deliveryChatPortProvider;
        this.identityFacadeProvider = identityFacadeProvider;
        PlatformTransactionManager txManager = txManagerProvider != null ? txManagerProvider.getIfUnique() : null;
        if (txManager != null) {
            TransactionTemplate tpl = new TransactionTemplate(txManager);
            tpl.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            tpl.setReadOnly(true);
            this.readOnlyNewTx = tpl;
        } else {
            this.readOnlyNewTx = null;
        }
        this.notificationExecutor = notificationExecutor;
        this.enabled = enabled;
    }

    public TransactionalAlertListener(
            CommsNotificationBridge notificationBridge,
            ObjectProvider<DeliveryChatPort> deliveryChatPortProvider,
            ObjectProvider<IdentityFacade> identityFacadeProvider,
            ObjectProvider<PlatformTransactionManager> txManagerProvider,
            boolean enabled
    ) {
        this(notificationBridge, deliveryChatPortProvider, identityFacadeProvider, txManagerProvider, null, enabled);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderAssigned(OrderAssignedEvent event) {
        if (!enabled || event == null || event.orderId() == null) {
            return;
        }
        String code = event.trackingCode() == null ? "" : event.trackingCode();
        OrderAlertContext ctx;
        try {
            ctx = loadAlertContext(event.orderId());
        } catch (RuntimeException ex) {
            log.warn("Transactional delivery alert skipped for order {}: {}", event.orderId(), ex.getClass().getSimpleName());
            return;
        }
        if (ctx == null || ctx.requester() == null) {
            return;
        }
        if (ctx.status() == OrderStatus.AWAITING_PAYMENT) {
            String checkoutUrl = notificationBridge.getAppBaseUrl() + "/checkout/" + event.orderId();
            dispatchAlert(
                    event.orderId(),
                    ctx.requester(),
                    "Courier matched for " + code,
                    "DIGIYAC: A verified courier accepted parcel " + code
                            + ". Confirm escrow payment to start pickup: " + checkoutUrl
            );
            return;
        }
        if (ctx.status() != OrderStatus.ASSIGNED
                && ctx.status() != OrderStatus.ARRIVED_PICKUP
                && ctx.status() != OrderStatus.IN_TRANSIT) {
            return;
        }
        String trackingUrl = notificationBridge.getAppBaseUrl() + "/d/"
                + URLEncoder.encode(code, StandardCharsets.UTF_8);
        dispatchAlert(
                event.orderId(),
                ctx.requester(),
                "Courier assigned for " + code,
                "DIGIYAC: A verified courier is on the way for parcel " + code
                        + ". Track live: " + trackingUrl
        );
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderDelivered(OrderDeliveredEvent event) {
        if (!enabled || event == null || event.orderId() == null) {
            return;
        }
        String code = event.trackingCode() == null ? "" : event.trackingCode();
        notifyRequesterForOrder(
                event.orderId(),
                "Parcel " + code + " delivered",
                "DIGIYAC: Your parcel " + code
                        + " has been delivered and confirmed with the 4-digit OTP."
        );
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOrderDisputed(OrderDisputedEvent event) {
        if (!enabled || event == null || event.orderId() == null) {
            return;
        }
        String code = event.trackingCode() == null ? "" : event.trackingCode();
        notifyRequesterForOrder(
                event.orderId(),
                "Delivery dispute opened for " + code,
                "DIGIYAC: A dispute has been logged on parcel " + code
                        + ". Our support team will review and reach out shortly."
        );
    }

    private record OrderAlertContext(UserSummary requester, OrderStatus status) {}

    private void notifyRequesterForOrder(UUID orderId, String subject, String body) {
        OrderAlertContext ctx;
        try {
            ctx = loadAlertContext(orderId);
        } catch (RuntimeException ex) {
            log.warn("Transactional delivery alert skipped for order {}: {}", orderId, ex.getClass().getSimpleName());
            return;
        }
        if (ctx == null || ctx.requester() == null) {
            return;
        }
        dispatchAlert(orderId, ctx.requester(), subject, body);
    }

    private void dispatchAlert(UUID orderId, UserSummary requester, String subject, String body) {
        Runnable task = () -> {
            try {
                notificationBridge.sendTransactionalAlert(requester.email(), requester.phone(), subject, body);
            } catch (RuntimeException ex) {
                log.warn("Transactional delivery alert dispatch failed for order {}: {}", orderId, ex.getClass().getSimpleName());
            }
        };
        if (notificationExecutor != null) {
            try {
                notificationExecutor.execute(task);
            } catch (RejectedExecutionException ex) {
                log.warn("Notification executor saturated; dropped transactional alert for order {}", orderId);
            }
        } else {
            task.run();
        }
    }

    private OrderAlertContext loadAlertContext(UUID orderId) {
        DeliveryChatPort chatPort = deliveryChatPortProvider != null ? deliveryChatPortProvider.getIfAvailable() : null;
        IdentityFacade identityFacade = identityFacadeProvider != null ? identityFacadeProvider.getIfAvailable() : null;
        if (chatPort == null || identityFacade == null) {
            return null;
        }
        if (readOnlyNewTx != null) {
            return readOnlyNewTx.execute(status -> resolveAlertContext(chatPort, identityFacade, orderId));
        }
        return resolveAlertContext(chatPort, identityFacade, orderId);
    }

    private static OrderAlertContext resolveAlertContext(
            DeliveryChatPort chatPort,
            IdentityFacade identityFacade,
            UUID orderId
    ) {
        Optional<DeliveryChatOrderView> orderOpt = chatPort.findOrderForChat(orderId);
        if (orderOpt.isEmpty() || orderOpt.get().requesterId() == null) {
            return null;
        }
        UserSummary requester = identityFacade.requireActiveUser(orderOpt.get().requesterId());
        return requester != null ? new OrderAlertContext(requester, orderOpt.get().status()) : null;
    }
}
