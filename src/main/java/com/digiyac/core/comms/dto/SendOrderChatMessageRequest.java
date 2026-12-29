package com.digiyac.core.comms.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SendOrderChatMessageRequest(
        @NotBlank(message = "Message body cannot be blank")
        @Size(max = 1000, message = "Message body must be 1000 characters or fewer")
        String body
) {
}
