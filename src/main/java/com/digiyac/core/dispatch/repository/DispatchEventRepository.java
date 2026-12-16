package com.digiyac.core.dispatch.repository;

import com.digiyac.core.dispatch.entity.DispatchEventEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface DispatchEventRepository extends JpaRepository<DispatchEventEntity, UUID> {
}
