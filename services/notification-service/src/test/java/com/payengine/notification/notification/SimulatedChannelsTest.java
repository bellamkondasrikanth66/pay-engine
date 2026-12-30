package com.payengine.notification.notification;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class SimulatedChannelsTest {

    @Test
    void storesOneNotificationForEachConfiguredChannel() {
        EntityManager database = mock();
        NotificationService service = new NotificationService(mock(), database,
                new NotificationProperties(EnumSet.allOf(Channel.class)), Clock.systemUTC());

        int stored = service.create(new NewNotification(UUID.randomUUID(), UUID.randomUUID(),
                NotificationType.PAYMENT_RECEIVED, UUID.randomUUID(), null, "PAY-TEST00000001",
                new BigDecimal("5.00"), "EUR", Instant.now(), "test"));

        ArgumentCaptor<Notification> notifications = ArgumentCaptor.captor();
        verify(database, times(3)).persist(notifications.capture());
        assertThat(stored).isEqualTo(3);
        assertThat(notifications.getAllValues()).extracting(Notification::getChannel)
                .containsExactlyInAnyOrder(Channel.values());
        assertThat(notifications.getAllValues()).extracting(Notification::getMessage).containsOnly(
                "You received a payment of 5.00 EUR. Reference: PAY-TEST00000001.");
    }
}
