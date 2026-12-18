package ru.volunteerproject.authservice.component;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.volunteerproject.authservice.data.IssuedTokens;
import ru.volunteerproject.authservice.data.ProfileCreated;
import ru.volunteerproject.authservice.service.AuthService;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProfileCreatedListenerTest {

    @Mock
    AuthService authService;

    RegistrationWaitRegistry registrationWaitRegistry;
    ProfileCreatedListener profileCreatedListener;

    private static final IssuedTokens ISSUED_TOKENS = new IssuedTokens(
            "access-jwt",
            Instant.parse("2026-01-01T00:15:00Z"),
            "refresh-token",
            Instant.parse("2026-01-08T00:00:00Z"),
            Instant.parse("2026-01-01T00:00:00Z")
    );

    @BeforeEach
    void setUp(){
        registrationWaitRegistry = new RegistrationWaitRegistry();
        profileCreatedListener = new ProfileCreatedListener(authService, registrationWaitRegistry);
    }

    @Test
    void completesFutureAndCreatesSessionWhenWaiterIsActive(){
        UUID userId = UUID.randomUUID();
        CompletableFuture<IssuedTokens> wait = registrationWaitRegistry.registerWait(userId);

        when(authService.createSessionForActiveUser(userId)).thenReturn(Optional.of(ISSUED_TOKENS));

        profileCreatedListener.onProfileCreated(new ProfileCreated(UUID.randomUUID(), userId));

        assertThat(wait).isCompletedWithValue(ISSUED_TOKENS);
        verify(authService).createSessionForActiveUser(userId);
        verify(authService, never()).activateUser(any());
        verify(authService, never()).logout(any());
    }

    @Test
    void duplicateEventActivatesUserWithoutCreatingSecondSession() {
        UUID userId = UUID.randomUUID();
        CompletableFuture<IssuedTokens> wait = registrationWaitRegistry.registerWait(userId);
        when(authService.createSessionForActiveUser(userId)).thenReturn(Optional.of(ISSUED_TOKENS));

        profileCreatedListener.onProfileCreated(new ProfileCreated(UUID.randomUUID(), userId));
        profileCreatedListener.onProfileCreated(new ProfileCreated(UUID.randomUUID(), userId));

        assertThat(wait).isCompletedWithValue(ISSUED_TOKENS);
        verify(authService, times(1)).createSessionForActiveUser(userId);
        verify(authService, times(1)).activateUser(userId);
    }

    @Test
    void failsWaiterWithoutLoggingOutWhenUserIsNotFound() {
        UUID userId = UUID.randomUUID();
        CompletableFuture<IssuedTokens> wait = registrationWaitRegistry.registerWait(userId);
        when(authService.createSessionForActiveUser(userId)).thenReturn(Optional.empty());

        profileCreatedListener.onProfileCreated(new ProfileCreated(UUID.randomUUID(), userId));

        assertThat(wait).isCompletedExceptionally();
        assertThat(registrationWaitRegistry.findWait(userId)).isNull();
        verify(authService, never()).logout(any());
        verify(authService, never()).activateUser(any());
    }

    @Test
    void revokesOrphanedSessionWhenWaiterCancelsDuringSessionCreation() {
        UUID userId = UUID.randomUUID();
        CompletableFuture<IssuedTokens> wait = registrationWaitRegistry.registerWait(userId);
        when(authService.createSessionForActiveUser(userId)).thenAnswer(inv -> {
            // Simulate HTTP timeout cancelling the waiter while the session is being created
            wait.cancel(false);
            return Optional.of(ISSUED_TOKENS);
        });

        profileCreatedListener.onProfileCreated(new ProfileCreated(UUID.randomUUID(), userId));

        verify(authService).logout(ISSUED_TOKENS.refreshToken());
    }

    @Test
    void propagatesExceptionAndKeepsWaiterPendingWhenSessionCreationFails() {
        UUID userId = UUID.randomUUID();
        CompletableFuture<IssuedTokens> wait = registrationWaitRegistry.registerWait(userId);
        when(authService.createSessionForActiveUser(userId)).thenThrow(new RuntimeException("db down"));

        assertThatThrownBy(() ->
                profileCreatedListener.onProfileCreated(new ProfileCreated(UUID.randomUUID(), userId)))
                .isInstanceOf(RuntimeException.class)
                .hasMessage("db down");

        assertThat(wait).isNotDone();
        assertThat(registrationWaitRegistry.findWait(userId)).isSameAs(wait);
        verify(authService, never()).activateUser(any());
    }

    @Test
    void activatesUserOnlyWhenNoWaiterExists() {
        UUID userId = UUID.randomUUID();

        profileCreatedListener.onProfileCreated(new ProfileCreated(UUID.randomUUID(), userId));

        verify(authService).activateUser(userId);
        verify(authService, never()).createSessionForActiveUser(any());
    }

    @Test
    void activatesUserOnlyWhenWaiterFutureIsAlreadyCancelled() {
        UUID userId = UUID.randomUUID();
        RegistrationWaitRegistry mockRegistry = mock(RegistrationWaitRegistry.class);
        CompletableFuture<IssuedTokens> cancelled = new CompletableFuture<>();
        cancelled.cancel(false);
        when(mockRegistry.findWait(userId)).thenReturn(cancelled);

        var listenerWithMock = new ProfileCreatedListener(authService, mockRegistry);
        listenerWithMock.onProfileCreated(new ProfileCreated(UUID.randomUUID(), userId));

        verify(authService).activateUser(userId);
        verify(authService, never()).createSessionForActiveUser(any());
    }

}
