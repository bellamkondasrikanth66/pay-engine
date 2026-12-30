package com.payengine.notification.notification;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.payengine.notification.exception.ErrorCode;
import com.payengine.notification.exception.NotificationException;
import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationService {

    private final NotificationRepository notifications;

    private final EntityManager entityManager;

    private final NotificationProperties properties;

    private final Clock clock;

    NotificationService(NotificationRepository notifications, EntityManager entityManager,
            NotificationProperties properties, Clock clock) {
        this.notifications = notifications;
        this.entityManager = entityManager;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Stores the notification for every configured channel. It must become visible together
     * with the record that its event was processed, so it needs the caller's transaction.
     *
     * @return the number of stored notifications
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int create(NewNotification notification) {
        Instant now = now();
        properties.channels()
                .forEach(channel -> entityManager.persist(new Notification(notification, channel, now)));
        return properties.channels().size();
    }

    @Transactional(readOnly = true)
    public NotificationPageResponse search(UUID accountId, NotificationSearchRequest request) {
        return NotificationPageResponse.from(
                notifications.findAll(request.toSpecification(accountId), request.toPageable()));
    }

    @Transactional(readOnly = true)
    public NotificationResponse get(UUID id) {
        return find(id);
    }

    @Transactional
    public NotificationResponse markAsRead(UUID id) {
        notifications.markAsRead(id, now());
        return find(id);
    }

    private NotificationResponse find(UUID id) {
        return notifications.findById(id)
                .map(NotificationResponse::from)
                .orElseThrow(() -> new NotificationException(ErrorCode.NOTIFICATION_NOT_FOUND,
                        "Notification " + id + " was not found."));
    }

    /** With the precision of the database, so that responses never differ from stored values. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
