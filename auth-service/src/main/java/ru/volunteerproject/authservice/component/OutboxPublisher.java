package ru.volunteerproject.authservice.component;


import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.volunteerproject.authservice.model.Outbox;
import ru.volunteerproject.authservice.model.OutboxRepository;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

@Component
public class OutboxPublisher {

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
        List<Outbox> messages= outboxRepository.findReadyToPublish(
                "pending",
                clock.instant(),
                PageRequest.of(0, 100));

        // Отправляем вне транзакции БД.
        // После подтверждения Kafka отмечаем запись published отдельной транзакцией.
        for (Outbox message: messages){
            int updated = outboxRepository.incrementAttemptCount(message.getId());
            if (updated == 0){
                continue;
            }
            try {
                kafkaTemplate.send(
                        message.getTopic(),
                        message.getUserId().toString(),
                        message.getPayload()
                ).get(30, TimeUnit.SECONDS);

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException | TimeoutException e) {
                outboxRepository.recordFailure(
                        message.getId(), e.toString(),
                        clock.instant().plusSeconds(10));
                continue;
            } catch (RuntimeException e) {
                // send() может выбросить ошибку ещё до возврата future.
                outboxRepository.recordFailure(
                        message.getId(),
                        e.toString(),
                        clock.instant().plusSeconds(10)
                );
                continue;
            }
            outboxRepository.markPublished(message.getId(), clock.instant());
        }

    }
}
