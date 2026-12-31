package com.digiyac.core.comms;

import com.digiyac.core.comms.controller.OrderChatController;
import com.digiyac.core.comms.repository.OrderChatMessageRepository;
import com.digiyac.core.comms.service.OrderChatBroadcastListener;
import com.digiyac.core.comms.service.OrderChatService;
import com.digiyac.core.delivery.port.DeliveryChatPort;
import com.digiyac.core.dispatch.config.WebSocketConfig;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.security.JwtTokenService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Verifies that WebSocketConfig, OrderChatService, OrderChatBroadcastListener, and
 * SimpMessagingTemplate wire cleanly with circular references disabled (Spring Boot 3.4 default).
 */
class OrderChatWebSocketWiringTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withAllowCircularReferences(false)
            .withUserConfiguration(
                    StubDependenciesConfig.class,
                    WebSocketConfig.class,
                    OrderChatService.class,
                    OrderChatBroadcastListener.class,
                    OrderChatController.class
            );

    @Test
    void wiresWebSocketConfigAndOrderChatServiceWithoutCircularDependency() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(WebSocketConfig.class);
            assertThat(context).hasSingleBean(OrderChatService.class);
            assertThat(context).hasSingleBean(OrderChatBroadcastListener.class);
            assertThat(context).hasSingleBean(OrderChatController.class);
            assertThat(context).hasSingleBean(SimpMessagingTemplate.class);
        });
    }

    @Configuration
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
        DeliveryChatPort deliveryChatPort() {
            return mock(DeliveryChatPort.class);
        }
    }
}
