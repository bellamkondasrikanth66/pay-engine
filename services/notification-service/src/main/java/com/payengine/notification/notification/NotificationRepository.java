package com.payengine.notification.notification;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

interface NotificationRepository extends JpaRepository<Notification, UUID>, JpaSpecificationExecutor<Notification> {

    /** Changes nothing if the notification is already read, so the first time is kept. */
    @Modifying
    @Query(value = "UPDATE notifications SET status = 'READ', read_at = :at WHERE id = :id AND status = 'DELIVERED'",
            nativeQuery = true)
    int markAsRead(UUID id, Instant at);
}
