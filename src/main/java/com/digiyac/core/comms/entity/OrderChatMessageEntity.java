package com.digiyac.core.comms.entity;

import com.digiyac.core.comms.ChatParticipantRole;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "order_chat_messages")
public class OrderChatMessageEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "sender_id", nullable = false, updatable = false)
    private UUID senderId;

    @Column(name = "sender_name", nullable = false, updatable = false, length = 140)
    private String senderName;

    @Enumerated(EnumType.STRING)
    @Column(name = "sender_role", nullable = false, updatable = false, length = 24)
    private ChatParticipantRole senderRole;

    @Column(name = "body", nullable = false, updatable = false, columnDefinition = "TEXT")
    private String body;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected OrderChatMessageEntity() {
    }

    public OrderChatMessageEntity(
            UUID orderId,
            UUID senderId,
            String senderName,
            ChatParticipantRole senderRole,
            String body,
            Instant createdAt
    ) {
        this.orderId = orderId;
        this.senderId = senderId;
        this.senderName = senderName;
        this.senderRole = senderRole;
        this.body = body;
        this.createdAt = createdAt;
    }

    public UUID getId() { return id; }
    public void setIdForTest(UUID id) { this.id = id; }
    public UUID getOrderId() { return orderId; }
    public UUID getSenderId() { return senderId; }
    public String getSenderName() { return senderName; }
    public ChatParticipantRole getSenderRole() { return senderRole; }
    public String getBody() { return body; }
    public Instant getCreatedAt() { return createdAt; }
}
