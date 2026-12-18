package ru.volunteerproject.authservice.component;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import ru.volunteerproject.authservice.data.IssuedTokens;
import ru.volunteerproject.authservice.data.ProfileCreated;
import ru.volunteerproject.authservice.service.AuthService;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

@Component
public class ProfileCreatedListener {

    private final AuthService authService;
    private final RegistrationWaitRegistry registrationWaitRegistry;

    public ProfileCreatedListener(AuthService authService, RegistrationWaitRegistry registrationWaitRegistry){
        this.authService = authService;
        this.registrationWaitRegistry = registrationWaitRegistry;

    }

    @KafkaListener(
            topics = "${app.kafka.profile-created-topic}",
            groupId = "${app.kafka.auth-group}"
    )
    public void onProfileCreated(ProfileCreated event) {
        CompletableFuture<IssuedTokens> future = registrationWaitRegistry.findWait(event.getUserId());

        if (future == null || future.isDone()) {
            // No active HTTP waiter (timed out, disconnected, or duplicate event):
            // still activate the user so they can log in, without creating a session
            authService.activateUser(event.getUserId());
            return;
        }
        Optional<IssuedTokens> issuedTokens = authService.createSessionForActiveUser(event.getUserId());
        if (issuedTokens.isEmpty()) {
            // User row does not exist: fail the waiting future immediately so the HTTP request doesn't hang until timeout
            future.completeExceptionally(
                    new IllegalStateException("User not found for registration: " + event.getUserId())
            );
            return;
        }

        IssuedTokens tokens = issuedTokens.get();
        if (!future.complete(tokens)) {
            // Waiter timed out or completed while the session was being created:
            // revoke session nobody received; user stays active
            authService.logout(tokens.refreshToken());
        }
    }
}
