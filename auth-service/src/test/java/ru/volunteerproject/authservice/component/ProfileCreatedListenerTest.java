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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class ProfileCreatedListenerTest {

    @Mock
    AuthService authService;

    RegistrationWaitRegistry registrationWaitRegistry;
    ProfileCreatedListener profileCreatedListener;

    @BeforeEach
    void setUp(){
        registrationWaitRegistry = new RegistrationWaitRegistry();
        profileCreatedListener = new ProfileCreatedListener(authService, registrationWaitRegistry);
    }

    @Test
    void completesFutureAndCreatesSessionWhenWaiterIsActive(){
        UUID userId = UUID.randomUUID();
        CompletableFuture<IssuedTokens> wait = registrationWaitRegistry.registerWait(userId);
        IssuedTokens expected = new IssuedTokens(
                "access-jwt",
                Instant.parse("2026-01-01T00:15:00Z"),
                "refresh-token",
                Instant.parse("2026-01-08T00:00:00Z"),
                Instant.parse("2026-01-01T00:00:00Z")
        );
        when(authService.createSessionForActiveUser(userId)).thenReturn(expected);

        profileCreatedListener.onProfileCreated(new ProfileCreated(UUID.randomUUID(), userId));

        assertThat(wait).isCompletedWithValue(expected);
        verify(authService).createSessionForActiveUser(userId);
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
