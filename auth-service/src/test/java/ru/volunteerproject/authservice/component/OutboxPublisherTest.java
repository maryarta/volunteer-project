package ru.volunteerproject.authservice.component;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import ru.volunteerproject.authservice.model.Outbox;
import ru.volunteerproject.authservice.model.OutboxRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxPublisherTest {

    @Mock
    private OutboxRepository outboxRepository;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private OutboxPublisher outboxPublisher;

    @BeforeEach
    void setUp() {
        outboxPublisher = new OutboxPublisher(outboxRepository, clock, kafkaTemplate);
    }

    @Test
    void publishesMessageAndMarksPublished() {
        UUID id = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Outbox msg = new Outbox(id, userId, "CreateProfile", "profile-create-requests", "{\"a\":1}", clock.instant());

        when(outboxRepository.findReadyToPublish("pending", clock.instant(), PageRequest.of(0, 100)))
                .thenReturn(List.of(msg));
        when(outboxRepository.incrementAttemptCount(id)).thenReturn(1);
        when(kafkaTemplate.send(msg.getTopic(), userId.toString(), msg.getPayload()))
                .thenReturn(CompletableFuture.completedFuture(null));

        outboxPublisher.publishMessages();

        // Check that KafkaTemplate received the exact topic, key, and payload:
        verify(kafkaTemplate).send("profile-create-requests", userId.toString(), "{\"a\":1}");
        verify(outboxRepository).markPublished(id, clock.instant());
        verify(outboxRepository, never()).recordFailure(any(), any(), any());
    }
}
