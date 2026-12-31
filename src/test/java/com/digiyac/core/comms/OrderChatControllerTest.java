package com.digiyac.core.comms;

import com.digiyac.core.common.ApiResponse;
import com.digiyac.core.common.DomainException;
import com.digiyac.core.comms.controller.OrderChatController;
import com.digiyac.core.comms.dto.SendOrderChatMessageRequest;
import com.digiyac.core.comms.service.OrderChatService;
import com.digiyac.core.identity.IdentityFacade;
import jakarta.validation.Valid;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.simp.annotation.SendToUser;

import java.lang.reflect.Method;
import java.security.Principal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class OrderChatControllerTest {

    @Test
    void stompEndpointValidatesPayloadRejectsNullAndFormatsErrors() throws NoSuchMethodException {
        OrderChatService chatService = mock(OrderChatService.class);
        IdentityFacade identityFacade = mock(IdentityFacade.class);
        OrderChatController controller = new OrderChatController(chatService, identityFacade);

        Method stompMethod = OrderChatController.class.getMethod(
                "sendStompMessage", UUID.class, SendOrderChatMessageRequest.class, Principal.class);
        assertThat(stompMethod.getParameters()[1].isAnnotationPresent(Valid.class)).isTrue();

        Principal principal = () -> UUID.randomUUID().toString();
        assertThatThrownBy(() -> controller.sendStompMessage(UUID.randomUUID(), null, principal))
                .isInstanceOf(DomainException.class)
                .satisfies(ex -> assertThat(((DomainException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));

        ApiResponse<Void> domainErr = controller.handleDomainException(DomainException.forbidden("No access"));
        assertThat(domainErr.success()).isFalse();
        assertThat(domainErr.message()).isEqualTo("No access");

        ApiResponse<Void> conversionErr = controller.handlePayloadException(new MessageConversionException("bad json"));
        assertThat(conversionErr.success()).isFalse();
        assertThat(conversionErr.message()).isEqualTo("Invalid chat message payload");

        SendToUser sendToUser = OrderChatController.class
                .getMethod("handleDomainException", DomainException.class)
                .getAnnotation(SendToUser.class);
        assertThat(sendToUser).isNotNull();
        assertThat(sendToUser.broadcast()).isFalse();
    }
}
