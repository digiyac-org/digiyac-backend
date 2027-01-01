package com.digiyac.core.comms;

import com.digiyac.core.comms.controller.OrderChatController;
import com.digiyac.core.comms.repository.OrderChatMessageRepository;
import com.digiyac.core.comms.service.OrderChatBroadcastListener;
import com.digiyac.core.comms.service.OrderChatService;
import com.digiyac.core.delivery.FulfillmentMode;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.event.OrderTrackingStateChangedEvent;
import com.digiyac.core.delivery.port.DeliveryPricingPort;
import com.digiyac.core.delivery.port.DeliverySettlementPort;
import com.digiyac.core.delivery.repository.DeliveryOrderRepository;
import com.digiyac.core.delivery.service.DeliveryService;
import com.digiyac.core.dispatch.config.WebSocketConfig;
import com.digiyac.core.dispatch.dto.OrderTrackingUpdateResponse;
import com.digiyac.core.dispatch.service.DispatchService;
import com.digiyac.core.dispatch.service.StompDispatchOfferPublisher;
import com.digiyac.core.dispatch.service.StompTrackingTelemetryPublisher;
import com.digiyac.core.dispatch.service.TrackingTelemetryPublisher;
import com.digiyac.core.geo.RunnerPresencePort;
import com.digiyac.core.geo.service.RedisCourierTelemetryAdapter;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.security.JwtTokenService;
import com.digiyac.core.wallet.WalletFacade;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Verifies that REAL DeliveryService, RedisCourierTelemetryAdapter, DispatchService,
 * OrderChatService, StompTrackingTelemetryPublisher, and WebSocketConfig wire cleanly
 * with circular references disabled (Spring Boot 3.4 default) AND that AFTER_COMMIT
 * tracking listeners fire strictly on commit, never on rollback, with zero post-commit DB reads.
 */
class OrderChatWebSocketWiringTest {

    private final WebApplicationContextRunner fullGraphRunner = new WebApplicationContextRunner()
            .withAllowCircularReferences(false)
            .withUserConfiguration(
                    StubDependenciesConfig.class,
                    WebSocketConfig.class,
                    RedisCourierTelemetryAdapter.class,
                    DeliveryService.class,
                    OrderChatService.class,
                    OrderChatBroadcastListener.class,
                    OrderChatController.class,
                    StompDispatchOfferPublisher.class,
                    StompTrackingTelemetryPublisher.class,
                    DispatchService.class
            );

    private final WebApplicationContextRunner afterCommitRunner = new WebApplicationContextRunner()
            .withAllowCircularReferences(false)
            .withUserConfiguration(
                    StubDependenciesConfig.class,
                    RecordingPublisherConfig.class,
                    WebSocketConfig.class,
                    RedisCourierTelemetryAdapter.class,
                    DeliveryService.class,
                    OrderChatService.class,
                    OrderChatBroadcastListener.class,
                    OrderChatController.class,
                    StompDispatchOfferPublisher.class,
                    DispatchService.class
            );

    @Test
    void wiresFullDeliveryDispatchTelemetryAndWebSocketGraphWithoutCircularDependency() {
        fullGraphRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(WebSocketConfig.class);
            assertThat(context).hasSingleBean(DeliveryService.class);
            assertThat(context).hasSingleBean(RedisCourierTelemetryAdapter.class);
            assertThat(context).hasSingleBean(OrderChatService.class);
            assertThat(context).hasSingleBean(OrderChatBroadcastListener.class);
            assertThat(context).hasSingleBean(OrderChatController.class);
            assertThat(context).hasSingleBean(StompDispatchOfferPublisher.class);
            assertThat(context).hasSingleBean(StompTrackingTelemetryPublisher.class);
            assertThat(context).hasSingleBean(DispatchService.class);
            assertThat(context).hasSingleBean(SimpMessagingTemplate.class);
        });
    }

    @Test
    void afterCommitTrackingListenerFiresOnlyOnCommitNeverOnRollbackAndDoesNoPostCommitDbRead() {
        afterCommitRunner.run(context -> {
            assertThat(context).hasNotFailed();
            PlatformTransactionManager txManager = context.getBean(PlatformTransactionManager.class);
            ApplicationEventPublisher publisher = context;
            DeliveryOrderRepository orderRepository = context.getBean(DeliveryOrderRepository.class);
            RecordingTrackingPublisher recorder = context.getBean(RecordingTrackingPublisher.class);
            TransactionTemplate txTemplate = new TransactionTemplate(txManager);

            // Rolled-back transaction MUST emit zero STOMP updates
            UUID rolledBackOrderId = UUID.randomUUID();
            txTemplate.executeWithoutResult(status -> {
                publisher.publishEvent(new OrderTrackingStateChangedEvent(
                        rolledBackOrderId, "DGY-RB0001", UUID.randomUUID(), UUID.randomUUID(),
                        FulfillmentMode.ON_DEMAND, OrderStatus.DELIVERED,
                        4.9091, -1.7564, 4.9001, -1.7660, null, 2L
                ));
                status.setRollbackOnly();
            });
            assertThat(recorder.updates).isEmpty();

            // Committed transaction emits exactly one terminal pin-clearing update with ZERO DB reads
            UUID committedOrderId = UUID.randomUUID();
            txTemplate.executeWithoutResult(status -> publisher.publishEvent(new OrderTrackingStateChangedEvent(
                    committedOrderId, "DGY-OK0001", UUID.randomUUID(), UUID.randomUUID(),
                    FulfillmentMode.ON_DEMAND, OrderStatus.DELIVERED,
                    4.9091, -1.7564, 4.9001, -1.7660, null, 2L
            )));
            assertThat(recorder.updates).hasSize(1);
            assertThat(recorder.updates.getFirst().orderId()).isEqualTo(committedOrderId);
            assertThat(recorder.updates.getFirst().status()).isEqualTo(OrderStatus.DELIVERED);
            assertThat(recorder.updates.getFirst().lat()).isNull();
            assertThat(recorder.updates.getFirst().lng()).isNull();
            verifyNoInteractions(orderRepository);
        });
    }

    static class RecordingTrackingPublisher implements TrackingTelemetryPublisher {
        final List<OrderTrackingUpdateResponse> updates = new ArrayList<>();

        @Override
        public void publishTrackingUpdate(UUID orderId, UUID requesterId, OrderTrackingUpdateResponse update) {
            updates.add(update);
        }
    }

    @Configuration
    static class RecordingPublisherConfig {
        @Bean
        RecordingTrackingPublisher recordingTrackingPublisher() {
            return new RecordingTrackingPublisher();
        }
    }

    @Configuration
    @EnableTransactionManagement(proxyTargetClass = true)
    static class StubDependenciesConfig {
        @Bean
        JwtTokenService jwtTokenService() {
            return mock(JwtTokenService.class);
        }

        @Bean
        IdentityFacade identityFacade() {
            return mock(IdentityFacade.class);
        }

        @Bean
        OrderChatMessageRepository orderChatMessageRepository() {
            return mock(OrderChatMessageRepository.class);
        }

        @Bean
        DeliveryOrderRepository deliveryOrderRepository() {
            return mock(DeliveryOrderRepository.class);
        }

        @Bean
        DeliveryPricingPort deliveryPricingPort() {
            return mock(DeliveryPricingPort.class);
        }

        @Bean
        DeliverySettlementPort deliverySettlementPort() {
            return mock(DeliverySettlementPort.class);
        }

        @Bean
        PasswordEncoder passwordEncoder() {
            return new BCryptPasswordEncoder();
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper().registerModule(new JavaTimeModule());
        }

        @Bean
        StringRedisTemplate stringRedisTemplate() {
            return mock(StringRedisTemplate.class);
        }

        @Bean
        WalletFacade walletFacade() {
            return mock(WalletFacade.class);
        }

        @Bean
        RunnerPresencePort runnerPresencePort() {
            return mock(RunnerPresencePort.class);
        }

        @Bean
        PlatformTransactionManager platformTransactionManager() {
            return new AbstractPlatformTransactionManager() {
                @Override
                protected Object doGetTransaction() {
                    return new Object();
                }

                @Override
                protected void doBegin(Object transaction, TransactionDefinition definition) {
                }

                @Override
                protected void doCommit(DefaultTransactionStatus status) {
                }

                @Override
                protected void doRollback(DefaultTransactionStatus status) {
                }
            };
        }
    }
}
