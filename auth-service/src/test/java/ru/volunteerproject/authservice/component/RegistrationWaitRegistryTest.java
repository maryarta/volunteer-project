package ru.volunteerproject.authservice.component;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.volunteerproject.authservice.data.IssuedTokens;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RegistrationWaitRegistryTest {

    private RegistrationWaitRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new RegistrationWaitRegistry();
    }

    @Test
    void registerWaitStoresAndFindWaitRetrievesPendingFuture() {
        UUID userId = UUID.randomUUID();

        CompletableFuture<IssuedTokens> future = registry.registerWait(userId);

        assertThat(registry.findWait(userId)).isSameAs(future);
        assertThat(registry.findWait(UUID.randomUUID())).isNull();
    }

    @Test
    void allowsReRegisteringAfterPreviousFutureEnds() {
        UUID userId = UUID.randomUUID();
        CompletableFuture<IssuedTokens> first = registry.registerWait(userId);
        first.cancel(false);

        CompletableFuture<IssuedTokens> second = registry.registerWait(userId);

        assertThat(second).isNotSameAs(first);
        assertThat(registry.findWait(userId)).isSameAs(second);
    }

    @Test
    void registerWaitThrowsWhenAlreadyRegisteredForUser() {
        UUID userId = UUID.randomUUID();
        CompletableFuture<IssuedTokens> existing = registry.registerWait(userId);

        assertThatThrownBy(() -> registry.registerWait(userId))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(userId.toString());

        assertThat(registry.findWait(userId)).isSameAs(existing);
    }

    @Test
    void removesEntryAutomaticallyWhenFutureCompletes() {
        UUID userId = UUID.randomUUID();
        CompletableFuture<IssuedTokens> future = registry.registerWait(userId);
        Instant now = Instant.parse("2026-05-01T10:00:00Z");
        IssuedTokens tokens = new IssuedTokens(
                "access-token",
                now.plusSeconds(900),
                "refresh-token",
                now.plusSeconds(3600),
                now
        );

        future.complete(tokens);

        assertThat(registry.findWait(userId)).isNull();
    }

    @Test
    void removesEntryAutomaticallyWhenFutureCompletesExceptionally() {
        UUID userId = UUID.randomUUID();
        CompletableFuture<IssuedTokens> future = registry.registerWait(userId);

        future.completeExceptionally(new RuntimeException("exception"));

        assertThat(registry.findWait(userId)).isNull();
    }

    @Test
    void removesEntryAutomaticallyWhenFutureIsCancelled() {
        UUID userId = UUID.randomUUID();
        CompletableFuture<IssuedTokens> future = registry.registerWait(userId);

        future.cancel(false);

        assertThat(registry.findWait(userId)).isNull();
    }

    @Test
    void removeDeletesOnlyMatchingFuture() {
        UUID userId = UUID.randomUUID();
        CompletableFuture<IssuedTokens> registered = registry.registerWait(userId);
        CompletableFuture<IssuedTokens> different = new CompletableFuture<>();

        registry.remove(userId, different);
        assertThat(registry.findWait(userId)).isSameAs(registered);

        registry.remove(userId, registered);
        assertThat(registry.findWait(userId)).isNull();
    }
}
