package ru.volunteerproject.authservice.component;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import ru.volunteerproject.authservice.model.Outbox;
import ru.volunteerproject.authservice.model.OutboxRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OutboxPublisherTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant LEASE_UNTIL = NOW.plusSeconds(60);
    private static final int BATCH_SIZE = 100;
    private static final String TOPIC = "profile-create-requests";

    @Mock
    private OutboxRepository outboxRepository;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private OutboxPublisher outboxPublisher;

    @BeforeEach
    void setUp() {
        outboxPublisher = new OutboxPublisher(outboxRepository, clock, kafkaTemplate);
    }

    @Test
    void doesNothingWhenNoMessagesClaimed() {
        when(outboxRepository.claimReadyToPublish(NOW, LEASE_UNTIL, BATCH_SIZE))
                .thenReturn(List.of());

        outboxPublisher.publishMessages();

        verifyNoInteractions(kafkaTemplate);
        verify(outboxRepository, never()).markPublished(any(), any());
        verify(outboxRepository, never()).recordFailure(any(), any(), any());
    }

    @Test
    void publishesClaimedMessageAndMarksPublished() {
        Outbox msg = outbox("{\"a\":1}");

        when(outboxRepository.claimReadyToPublish(NOW, LEASE_UNTIL, BATCH_SIZE))
                .thenReturn(List.of(msg));
        when(kafkaTemplate.send(TOPIC, msg.getUserId().toString(), msg.getPayload()))
                .thenReturn(CompletableFuture.completedFuture(null));

        outboxPublisher.publishMessages();

        verify(kafkaTemplate).send(TOPIC, msg.getUserId().toString(), "{\"a\":1}");
        verify(outboxRepository).markPublished(msg.getId(), NOW);
        verify(outboxRepository, never()).recordFailure(any(), any(), any());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("kafkaSendFailures")
    void recordsFailureAndContinuesBatchWhenKafkaSendFails(String caseName, FailureStubber stubFailure) throws Exception {
        Outbox failing = outbox("{\"n\":1}");
        Outbox succeeding = outbox("{\"n\":2}");

        when(outboxRepository.claimReadyToPublish(NOW, LEASE_UNTIL, BATCH_SIZE))
                .thenReturn(List.of(failing, succeeding));

        String expectedErrorSubstring = stubFailure.stub(kafkaTemplate, failing);
        when(kafkaTemplate.send(TOPIC, succeeding.getUserId().toString(), succeeding.getPayload()))
                .thenReturn(CompletableFuture.completedFuture(null));

        outboxPublisher.publishMessages();

        verify(outboxRepository).recordFailure(
                eq(failing.getId()),
                argThat(error -> error != null && error.contains(expectedErrorSubstring)),
                eq(NOW.plusSeconds(10))
        );
        verify(outboxRepository, never()).markPublished(eq(failing.getId()), any());
        verify(outboxRepository).markPublished(succeeding.getId(), NOW);
    }

    @Test
    void restoresInterruptStatusAndStopsBatchOnInterruptedException() throws Exception {
        Outbox first = outbox("{\"n\":1}");
        Outbox second = outbox("{\"n\":2}");
        @SuppressWarnings("unchecked")
        CompletableFuture<SendResult<String, String>> interruptedFuture = mock(CompletableFuture.class);
        when(interruptedFuture.get(30, TimeUnit.SECONDS)).thenThrow(new InterruptedException("shutdown"));

        when(outboxRepository.claimReadyToPublish(NOW, LEASE_UNTIL, BATCH_SIZE))
                .thenReturn(List.of(first, second));
        when(kafkaTemplate.send(TOPIC, first.getUserId().toString(), first.getPayload()))
                .thenReturn(interruptedFuture);

        try {
            outboxPublisher.publishMessages();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            // Clear interrupt flag so it does not leak to subsequent tests on this thread
            Thread.interrupted();
        }

        verify(kafkaTemplate, never()).send(TOPIC, second.getUserId().toString(), second.getPayload());
        verify(outboxRepository, never()).recordFailure(any(), any(), any());
        verify(outboxRepository, never()).markPublished(any(), any());
    }

    private static Outbox outbox(String payload) {
        return new Outbox(UUID.randomUUID(), UUID.randomUUID(), "CreateProfile", TOPIC, payload, NOW);
    }

    private static Stream<Arguments> kafkaSendFailures() {
        return Stream.of(
                Arguments.of("ExecutionException", (FailureStubber) (template, msg) -> {
                    when(template.send(TOPIC, msg.getUserId().toString(), msg.getPayload()))
                            .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));
                    return "broker down";
                }),
                Arguments.of("TimeoutException", (FailureStubber) (template, msg) -> {
                    @SuppressWarnings("unchecked")
                    CompletableFuture<SendResult<String, String>> timedOutFuture = mock(CompletableFuture.class);
                    when(timedOutFuture.get(30, TimeUnit.SECONDS)).thenThrow(new TimeoutException("kafka timeout"));
                    when(template.send(TOPIC, msg.getUserId().toString(), msg.getPayload()))
                            .thenReturn(timedOutFuture);
                    return "kafka timeout";
                }),
                Arguments.of("RuntimeException", (FailureStubber) (template, msg) -> {
                    when(template.send(TOPIC, msg.getUserId().toString(), msg.getPayload()))
                            .thenThrow(new RuntimeException("send failed"));
                    return "send failed";
                })
        );
    }

    @FunctionalInterface
    private interface FailureStubber {
        String stub(KafkaTemplate<String, String> template, Outbox msg) throws Exception;
    }
}
