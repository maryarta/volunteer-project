package ru.volunteerproject.authservice.component;


import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.volunteerproject.authservice.model.Outbox;
import ru.volunteerproject.authservice.model.OutboxRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class OutboxPublisher {

    private static final int BATCH_SIZE = 100;
    private static final Duration CLAIM_LEASE = Duration.ofSeconds(60);
    private static final Duration RETRY_DELAY = Duration.ofSeconds(10);
    private static final long SEND_TIMEOUT_SECONDS = 30;

    private final OutboxRepository outboxRepository;
    private final Clock clock;
    private final KafkaTemplate<String, String> kafkaTemplate;

    public OutboxPublisher (OutboxRepository outboxRepository, Clock clock, KafkaTemplate<String, String> kafkaTemplate){
        this.outboxRepository = outboxRepository;
        this.clock = clock;
        this.kafkaTemplate = kafkaTemplate;
    }

    @Scheduled(fixedDelay = 1000)
    public void publishMessages(){
        Instant now = clock.instant();
        List<Outbox> messages = outboxRepository.claimReadyToPublish(
                now,
                now.plus(CLAIM_LEASE),
                BATCH_SIZE
        );

        for (Outbox message : messages){
            try {
                kafkaTemplate.send(
                        message.getTopic(),
                        message.getUserId().toString(),
                        message.getPayload()
                ).get(SEND_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException | TimeoutException | RuntimeException e) {
                outboxRepository.recordFailure(
                        message.getId(), e.toString(),
                        clock.instant().plus(RETRY_DELAY));
                continue;
            }
            outboxRepository.markPublished(message.getId(), clock.instant());
        }

    }
}
