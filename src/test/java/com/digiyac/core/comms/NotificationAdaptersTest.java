package com.digiyac.core.comms;

import com.digiyac.core.comms.service.ArkeselSmsNotificationAdapter;
import com.digiyac.core.comms.service.CommsNotificationBridge;
import com.digiyac.core.comms.service.LoggingNotificationDeliveryAdapter;
import com.digiyac.core.comms.service.ResendEmailNotificationAdapter;
import com.digiyac.core.comms.service.TransactionalAlertListener;
import com.digiyac.core.delivery.OrderStatus;
import com.digiyac.core.delivery.event.OrderAssignedEvent;
import com.digiyac.core.delivery.port.DeliveryChatOrderView;
import com.digiyac.core.delivery.port.DeliveryChatPort;
import com.digiyac.core.identity.AccountTier;
import com.digiyac.core.identity.IdentityFacade;
import com.digiyac.core.identity.OtpChannel;
import com.digiyac.core.identity.OtpPurpose;
import com.digiyac.core.identity.UserRole;
import com.digiyac.core.identity.UserSummary;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class NotificationAdaptersTest {

    @Test
    void arkeselAdapterPostsExpectedV2SmsRequestAndStripsPlusPrefix() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://sms.arkesel.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        server.expect(requestTo("https://sms.arkesel.com/api/v2/sms/send"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("api-key", "test-arkesel-key"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"sender\":\"DIGIYACGH\"")))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"233241234567\"")))
                .andRespond(withSuccess("{\"status\":\"success\"}", MediaType.APPLICATION_JSON));

        ArkeselSmsNotificationAdapter adapter = new ArkeselSmsNotificationAdapter(
                builder.build(), "test-arkesel-key", "DIGIYAC-GH!!!");
        assertThat(adapter.isConfigured()).isTrue();
        assertThat(adapter.sendSms("+233241234567", "Your DIGIYAC code is 4821")).isTrue();
        server.verify();
    }

    @Test
    void resendAdapterPostsExpectedEmailRequestAndStripsHeaderInjection() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.resend.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer re_test_key"))
                .andExpect(content().string(org.hamcrest.Matchers.containsString("\"ama@digiyac.gh\"")))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("\\r\\n"))))
                .andRespond(withSuccess("{\"id\":\"email_123\"}", MediaType.APPLICATION_JSON));

        ResendEmailNotificationAdapter adapter = new ResendEmailNotificationAdapter(
                builder.build(), "re_test_key", "DIGIYAC <no-reply@digiyac.com>");
        assertThat(adapter.isConfigured()).isTrue();
        assertThat(adapter.sendEmail("ama@digiyac.gh", "Verify\r\nBcc: evil@x.com", "Code: 4821")).isTrue();
        server.verify();
    }

    @Test
    void bridgeFallsBackToSafeLoggerWhenUnconfiguredOrProviderFailsAndNeverLogsSecretsInProd() {
        MockEnvironment prodEnv = new MockEnvironment().withProperty("dummy", "1");
        prodEnv.setActiveProfiles("local", "prod");
        LoggingNotificationDeliveryAdapter prodLogger = new LoggingNotificationDeliveryAdapter(prodEnv);
        assertThat(prodLogger.isLogRawSecretsAllowed()).isFalse();

        MockEnvironment localEnv = new MockEnvironment();
        localEnv.setActiveProfiles("local");
        LoggingNotificationDeliveryAdapter localLogger = new LoggingNotificationDeliveryAdapter(localEnv);
        assertThat(localLogger.isLogRawSecretsAllowed()).isTrue();

        RestClient.Builder failBuilder = RestClient.builder().baseUrl("https://sms.arkesel.com");
        MockRestServiceServer failServer = MockRestServiceServer.bindTo(failBuilder).build();
        failServer.expect(requestTo("https://sms.arkesel.com/api/v2/sms/send"))
                .andRespond(withServerError());

        ArkeselSmsNotificationAdapter failingSms = new ArkeselSmsNotificationAdapter(
                failBuilder.build(), "key-live", "DIGIYAC");
        LoggingNotificationDeliveryAdapter spyLogger = mock(LoggingNotificationDeliveryAdapter.class);
        CommsNotificationBridge bridge = new CommsNotificationBridge(
                failingSms,
                new ResendEmailNotificationAdapter(RestClient.builder().build(), "", ""),
                spyLogger,
                "https://digiyac.com"
        );

        Instant exp = Instant.parse("2027-01-01T03:00:00Z");
        bridge.sendOtp(OtpChannel.SMS, OtpPurpose.SIGNUP, "+233241234567", "4821", exp);
        failServer.verify();
        verify(spyLogger).logOtp(OtpChannel.SMS, OtpPurpose.SIGNUP, "+233241234567", "4821", exp);
    }

    @Test
    @SuppressWarnings("unchecked")
    void transactionalAlertListenerDispatchesOrderAssignedAlert() {
        UUID orderId = UUID.randomUUID();
        UUID requesterId = UUID.randomUUID();
        UUID runnerId = UUID.randomUUID();

        CommsNotificationBridge bridge = mock(CommsNotificationBridge.class);
        when(bridge.getAppBaseUrl()).thenReturn("https://digiyac.com");

        DeliveryChatPort chatPort = mock(DeliveryChatPort.class);
        when(chatPort.findOrderForChat(orderId)).thenReturn(Optional.of(
                new DeliveryChatOrderView(orderId, "DGY-ALRT01", requesterId, runnerId, OrderStatus.ASSIGNED)));

        IdentityFacade identityFacade = mock(IdentityFacade.class);
        when(identityFacade.requireActiveUser(requesterId)).thenReturn(new UserSummary(
                requesterId, UUID.randomUUID(), "Ama", "+233241234567", "ama@digiyac.gh",
                UserRole.CUSTOMER, AccountTier.STANDARD, false));

        ObjectProvider<DeliveryChatPort> chatProvider = mock(ObjectProvider.class);
        when(chatProvider.getIfAvailable()).thenReturn(chatPort);
        ObjectProvider<IdentityFacade> idProvider = mock(ObjectProvider.class);
        when(idProvider.getIfAvailable()).thenReturn(identityFacade);

        TransactionalAlertListener listener = new TransactionalAlertListener(
                bridge, chatProvider, idProvider, null, true);
        listener.onOrderAssigned(new OrderAssignedEvent(orderId, "DGY-ALRT01", runnerId));

        verify(bridge).sendTransactionalAlert(
                "ama@digiyac.gh",
                "+233241234567",
                "Courier assigned for DGY-ALRT01",
                "DIGIYAC: A verified courier is on the way for parcel DGY-ALRT01. Track live: https://digiyac.com/d/DGY-ALRT01"
        );

        // When an ESCROW order matches a courier (AWAITING_PAYMENT), alert prompts sender to confirm escrow
        UUID awaitingOrderId = UUID.randomUUID();
        when(chatPort.findOrderForChat(awaitingOrderId)).thenReturn(Optional.of(
                new DeliveryChatOrderView(awaitingOrderId, "DGY-MATCH1", requesterId, runnerId, OrderStatus.AWAITING_PAYMENT)));
        listener.onOrderAssigned(new OrderAssignedEvent(awaitingOrderId, "DGY-MATCH1", runnerId));
        verify(bridge).sendTransactionalAlert(
                "ama@digiyac.gh",
                "+233241234567",
                "Courier matched for DGY-MATCH1",
                "DIGIYAC: A verified courier accepted parcel DGY-MATCH1. Confirm escrow payment to start pickup: https://digiyac.com/checkout/" + awaitingOrderId
        );

        // Released or cancelled orders must never dispatch a false "courier is on the way" alert
        for (OrderStatus staleStatus : List.of(OrderStatus.SEARCHING_RUNNER, OrderStatus.CANCELLED, OrderStatus.REFUNDED)) {
            UUID staleOrderId = UUID.randomUUID();
            when(chatPort.findOrderForChat(staleOrderId)).thenReturn(Optional.of(
                    new DeliveryChatOrderView(staleOrderId, "DGY-STALE1", requesterId, null, staleStatus)));
            listener.onOrderAssigned(new OrderAssignedEvent(staleOrderId, "DGY-STALE1", runnerId));
        }
        org.mockito.Mockito.verify(bridge, org.mockito.Mockito.times(2))
                .sendTransactionalAlert(any(), any(), any(), any());
    }

    @Test
    void arkeselHttp200ErrorPayloadReturnsFalseAndTriggersFallback() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://sms.arkesel.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        server.expect(requestTo("https://sms.arkesel.com/api/v2/sms/send"))
                .andRespond(withSuccess("{\"status\":\"error\",\"code\":\"103\",\"message\":\"Insufficient balance\"}", MediaType.APPLICATION_JSON));

        ArkeselSmsNotificationAdapter adapter = new ArkeselSmsNotificationAdapter(
                builder.build(), "test-arkesel-key", "DIGIYAC");
        LoggingNotificationDeliveryAdapter spyLogger = mock(LoggingNotificationDeliveryAdapter.class);
        CommsNotificationBridge bridge = new CommsNotificationBridge(
                adapter,
                new ResendEmailNotificationAdapter(RestClient.builder().build(), "", ""),
                spyLogger,
                "https://digiyac.com"
        );

        Instant exp = Instant.parse("2027-01-01T03:00:00Z");
        bridge.sendOtp(OtpChannel.SMS, OtpPurpose.SIGNUP, "+233241234567", "4821", exp);
        server.verify();
        verify(spyLogger).logOtp(OtpChannel.SMS, OtpPurpose.SIGNUP, "+233241234567", "4821", exp);
    }

    @Test
    void passwordResetFallsBackFromResendFailureToArkeselSms() {
        RestClient.Builder resendBuilder = RestClient.builder().baseUrl("https://api.resend.com");
        MockRestServiceServer resendServer = MockRestServiceServer.bindTo(resendBuilder).build();
        resendServer.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withServerError());

        RestClient.Builder arkeselBuilder = RestClient.builder().baseUrl("https://sms.arkesel.com");
        MockRestServiceServer arkeselServer = MockRestServiceServer.bindTo(arkeselBuilder).build();
        arkeselServer.expect(requestTo("https://sms.arkesel.com/api/v2/sms/send"))
                .andRespond(withSuccess("{\"status\":\"success\"}", MediaType.APPLICATION_JSON));

        CommsNotificationBridge bridge = new CommsNotificationBridge(
                new ArkeselSmsNotificationAdapter(arkeselBuilder.build(), "ark-key", "DIGIYAC"),
                new ResendEmailNotificationAdapter(resendBuilder.build(), "re-key", "DIGIYAC <no-reply@digiyac.com>"),
                mock(LoggingNotificationDeliveryAdapter.class),
                "https://digiyac.com"
        );

        bridge.sendPasswordResetToken(
                UUID.randomUUID(), "ama@digiyac.gh", "+233241234567", "tok-abc", Instant.now().plusSeconds(900));
        resendServer.verify();
        arkeselServer.verify();
    }

    @Test
    @SuppressWarnings("unchecked")
    void transactionalAlertListenerUsesRequiresNewReadOnlyTxAndDispatchesOnAsyncExecutor() {
        UUID orderId = UUID.randomUUID();
        UUID requesterId = UUID.randomUUID();
        UUID runnerId = UUID.randomUUID();

        CommsNotificationBridge bridge = mock(CommsNotificationBridge.class);
        when(bridge.getAppBaseUrl()).thenReturn("https://digiyac.com");

        DeliveryChatPort chatPort = mock(DeliveryChatPort.class);
        when(chatPort.findOrderForChat(orderId)).thenReturn(Optional.of(
                new DeliveryChatOrderView(orderId, "DGY-ASYNC1", requesterId, runnerId, OrderStatus.ASSIGNED)));

        IdentityFacade identityFacade = mock(IdentityFacade.class);
        when(identityFacade.requireActiveUser(requesterId)).thenReturn(new UserSummary(
                requesterId, UUID.randomUUID(), "Ama", "+233241234567", "ama@digiyac.gh",
                UserRole.CUSTOMER, AccountTier.STANDARD, false));

        List<TransactionDefinition> capturedTxDefs = new ArrayList<>();
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenAnswer(invocation -> {
            capturedTxDefs.add(invocation.getArgument(0));
            return new SimpleTransactionStatus();
        });

        ObjectProvider<DeliveryChatPort> chatProvider = mock(ObjectProvider.class);
        when(chatProvider.getIfAvailable()).thenReturn(chatPort);
        ObjectProvider<IdentityFacade> idProvider = mock(ObjectProvider.class);
        when(idProvider.getIfAvailable()).thenReturn(identityFacade);
        ObjectProvider<PlatformTransactionManager> txProvider = mock(ObjectProvider.class);
        when(txProvider.getIfUnique()).thenReturn(txManager);

        List<Runnable> queuedTasks = new ArrayList<>();
        TransactionalAlertListener listener = new TransactionalAlertListener(
                bridge, chatProvider, idProvider, txProvider, queuedTasks::add, true);

        listener.onOrderAssigned(new OrderAssignedEvent(orderId, "DGY-ASYNC1", runnerId));

        // DB lookup must have completed in a REQUIRES_NEW read-only tx BEFORE HTTP task runs
        assertThat(capturedTxDefs).hasSize(1);
        assertThat(capturedTxDefs.getFirst().getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThat(capturedTxDefs.getFirst().isReadOnly()).isTrue();
        verify(txManager).commit(any(TransactionStatus.class));

        // Outbound HTTP must be queued asynchronously rather than blocking caller
        assertThat(queuedTasks).hasSize(1);
        queuedTasks.getFirst().run();
        verify(bridge).sendTransactionalAlert(
                "ama@digiyac.gh",
                "+233241234567",
                "Courier assigned for DGY-ASYNC1",
                "DIGIYAC: A verified courier is on the way for parcel DGY-ASYNC1. Track live: https://digiyac.com/d/DGY-ASYNC1"
        );
    }
}
