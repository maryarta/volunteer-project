package ru.volunteerproject.authservice.component;

import org.springframework.stereotype.Component;
import ru.volunteerproject.authservice.data.IssuedTokens;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
public class RegistrationWaitRegistry {

    private final ConcurrentMap<UUID, CompletableFuture<IssuedTokens>> pending =
            new ConcurrentHashMap<>();

    public CompletableFuture<IssuedTokens> registerWait(UUID userId) {
        CompletableFuture<IssuedTokens> future = new CompletableFuture<>();
        if (pending.putIfAbsent(userId, future) != null) {
            throw new IllegalStateException(
                    "Ожидание уже зарегистрировано для пользователя " + userId
            );
        }

        // Автоматическая очистка при complete(), completeExceptionally() или cancel()
        future.whenComplete((tokens, error) -> pending.remove(userId, future));
        return future;
    }

    public CompletableFuture<IssuedTokens> findWait(UUID userId) {
        return pending.get(userId);
    }

    public void remove(UUID userId, CompletableFuture<IssuedTokens> future) {
        pending.remove(userId, future);
    }
}