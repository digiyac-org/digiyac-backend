package com.digiyac.core.comms.repository;

import com.digiyac.core.comms.entity.OrderChatMessageEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OrderChatMessageRepository extends JpaRepository<OrderChatMessageEntity, UUID> {

    List<OrderChatMessageEntity> findTop200ByOrderIdOrderByCreatedAtDescIdDesc(UUID orderId);
}
