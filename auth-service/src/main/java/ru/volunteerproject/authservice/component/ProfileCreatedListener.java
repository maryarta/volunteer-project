package ru.volunteerproject.authservice.component;

import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import ru.volunteerproject.authservice.data.IssuedTokens;
import ru.volunteerproject.authservice.data.ProfileCreated;
import ru.volunteerproject.authservice.service.AuthService;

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
            authService.activateUser(event.getUserId());
            return;
        }

        IssuedTokens tokens = authService.createSessionForActiveUser(event.getUserId());
        future.complete(tokens);
    }
}
