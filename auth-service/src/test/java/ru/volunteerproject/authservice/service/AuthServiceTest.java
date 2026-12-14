package ru.volunteerproject.authservice.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.util.ReflectionTestUtils;
import ru.volunteerproject.authservice.component.RegistrationWaitRegistry;
import ru.volunteerproject.authservice.config.KafkaProperties;
import ru.volunteerproject.authservice.config.SessionProperties;
import ru.volunteerproject.authservice.data.CreateProfile;
import ru.volunteerproject.authservice.data.IssuedTokens;
import ru.volunteerproject.authservice.error.AccountNotActiveException;
import ru.volunteerproject.authservice.error.EmailAlreadyExistsException;
import ru.volunteerproject.authservice.error.InvalidCredentialsException;
import ru.volunteerproject.authservice.error.InvalidRefreshTokenException;
import ru.volunteerproject.authservice.model.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class AuthServiceTest {
    @Mock
    UserRepository userRepository;
    @Mock
    SessionRepository sessionRepository;
    @Mock
    OutboxRepository outboxRepository;
    @Mock
    RegistrationWaitRegistry registrationWaitRegistry;
    @Mock
    RefreshTokenService refreshTokenService;
    @Mock
    JwtService jwtService;
    @Mock
    PasswordEncoder passwordEncoder;

    private AuthService authService;

    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final SessionProperties sessionProperties = new SessionProperties(Duration.ofDays(7));
    private final KafkaProperties kafkaProperties = new KafkaProperties("profile-create-requests", "profile-created-replies", "auth-service", 0);

    @BeforeEach
    void setUp() {
        authService = new AuthService(
                userRepository, sessionRepository, outboxRepository,
                registrationWaitRegistry, refreshTokenService, jwtService,
                clock, sessionProperties, objectMapper, passwordEncoder, kafkaProperties
        );
    }

    private User createUser(UUID id, String email, String passwordHash, String status) {
        User user = new User(email, passwordHash);
        user.setStatus(status);
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    @Test
    public void createUserSavesUserWithProperFields() throws JsonProcessingException {
        when(passwordEncoder.encode("password")).thenReturn("hashed-password");
        UUID expectedUserId = UUID.randomUUID();
        when(userRepository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            ReflectionTestUtils.setField(u, "id", expectedUserId);
            return u;
        });

        authService.createUser(" Example@example.Com ", "password");

        ArgumentCaptor<Outbox> outboxCaptor = ArgumentCaptor.forClass(Outbox.class);
        verify(outboxRepository).save(outboxCaptor.capture());

        verify(userRepository).save(assertArg(user -> {
            assertThat(user.getEmail()).isEqualTo("example@example.com");
            assertThat(user.getPasswordHash()).isEqualTo("hashed-password");
            assertThat(user.getStatus()).isEqualTo("pending_profile");
        }));

        Outbox savedOutbox = outboxCaptor.getValue();
        assertThat(savedOutbox.getTopic()).isEqualTo("profile-create-requests");
        assertThat(savedOutbox.getMessageType()).isEqualTo("CreateProfile");

        CreateProfile payload = objectMapper.readValue(savedOutbox.getPayload(), CreateProfile.class);
        assertThat(payload.userId()).isEqualTo(expectedUserId);
        assertThat(payload.messageId()).isEqualTo(savedOutbox.getId());
        assertThat(payload.replyPartition()).isEqualTo(0);
    }

    @Test
    public void createUserThrowsWhenEmailAlreadyExists(){
        when(userRepository.existByEmail("example@example.com")).thenReturn(true);
        assertThatThrownBy(() -> authService.createUser("example@example.com", "password"))
                .isInstanceOf(EmailAlreadyExistsException.class);

        verify(userRepository, never()).save(any());
        verifyNoInteractions(outboxRepository);
    }

    @Test
    void startRegistrationCreatesUserAndRegistersPendingWait() {
        UUID userId = UUID.randomUUID();
        CompletableFuture<IssuedTokens> expectedFuture = new CompletableFuture<>();

        when(passwordEncoder.encode("password")).thenReturn("hashed-password");
        when(userRepository.existByEmail("example@example.com")).thenReturn(false);
        when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
            User u = invocation.getArgument(0);
            ReflectionTestUtils.setField(u, "id", userId);
            return u;
        });
        when(registrationWaitRegistry.registerWait(userId)).thenReturn(expectedFuture);

        CompletableFuture<IssuedTokens> result =
                authService.startRegistration("  Example@Example.com ", "password");

        assertThat(result).isSameAs(expectedFuture);
        assertThat(result).isNotDone();
        verify(userRepository).save(any(User.class));
        verify(outboxRepository).save(any(Outbox.class));
        verify(registrationWaitRegistry).registerWait(userId);
    }

    @Test
    void startRegistrationWhenEmailExistsDoesNotRegisterWait() {
        when(passwordEncoder.encode("password")).thenReturn("hashed-password");
        when(userRepository.existByEmail("example@example.com")).thenReturn(true);

        assertThatThrownBy(() -> authService.startRegistration("example@example.com", "password"))
                .isInstanceOf(EmailAlreadyExistsException.class);

        verifyNoInteractions(outboxRepository, registrationWaitRegistry);
    }

    private void stubSessionIssuance(UUID sessionId, Instant accessExpiresAt) {
        when(sessionRepository.save(any(Session.class))).thenAnswer(inv -> {
            Session s = inv.getArgument(0);
            ReflectionTestUtils.setField(s, "id", sessionId);
            return s;
        });
        Jwt jwt = Jwt.withTokenValue("access-jwt")
                .header("alg", "HS256")
                .claim("sub", "user")
                .issuedAt(clock.instant())
                .expiresAt(accessExpiresAt)
                .build();
        when(jwtService.issueAccessToken(any(), eq(sessionId), any(), eq(clock.instant())))
                .thenReturn(jwt);
    }

    @Test
    void loginCreatesSessionForActiveUser() {
        UUID userId = UUID.randomUUID();
        User user = createUser(userId, "example@example.com", "hashed-password", "active");
        when(userRepository.findByEmail("example@example.com")).thenReturn(user);
        when(passwordEncoder.matches("password", "hashed-password")).thenReturn(true);
        when(refreshTokenService.generate()).thenReturn("refresh-token");
        stubSessionIssuance(UUID.randomUUID(), clock.instant().plus(Duration.ofMinutes(15)));

        IssuedTokens tokens = authService.login("  Example@Example.com ", "password");

        assertThat(tokens.accessToken()).isEqualTo("access-jwt");
        assertThat(tokens.refreshToken()).isNotBlank();
        assertThat(tokens.sessionExpiresAt()).isEqualTo(clock.instant().plus(sessionProperties.ttl()));
        verify(sessionRepository).save(any(Session.class));
    }

    @Test
    public void loginThrowsInvalidCredentialWhenUserNotFound() {
        assertThatThrownBy(() -> authService.login("example@example.com", "password"))
                .isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    public void loginThrowsInvalidCredentialWhenPasswordDoesNotMatch(){
        UUID userId = UUID.randomUUID();
        User user = createUser(userId, "example@example.com", "hashed-password", "active");
        when(userRepository.findByEmail("example@example.com")).thenReturn(user);
        when(passwordEncoder.matches("wrong-password", "hashed-password")).thenReturn(false);

        assertThatThrownBy(() -> authService.login("example@example.com", "wrong-password"))
                .isInstanceOf(InvalidCredentialsException.class);
    }

    @Test
    public void loginThrowsAccountNotActiveWhenAccountIsNotActive(){
        UUID userId = UUID.randomUUID();
        User user = createUser(userId, "example@example.com", "hashed-password", "pending_profile");
        when(userRepository.findByEmail("example@example.com")).thenReturn(user);
        when(passwordEncoder.matches("password", "hashed-password")).thenReturn(true);

        assertThatThrownBy(() -> authService.login("example@example.com", "password"))
                .isInstanceOf(AccountNotActiveException.class);
    }

    @Test
    public void refreshJwtRotatesTokenAndIssuesNewAccessToken() {
        Instant now = clock.instant();
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        Instant accessExpiresAt = now.plus(Duration.ofMinutes(15));

        byte[] oldHash = new byte[]{1, 2, 3};
        byte[] newHash = new byte[]{4, 5, 6};
        String oldHashString = Arrays.toString(oldHash);
        String newHashString = Arrays.toString(newHash);

        Session session = new Session(
                userId,
                oldHashString,
                now.minus(Duration.ofDays(1)),
                now.plus(Duration.ofDays(6))
        );

        when(refreshTokenService.hash("old-refresh-token")).thenReturn(oldHash);
        when(sessionRepository.findByRefreshTokenHash(oldHashString)).thenReturn(Optional.of(session));
        when(refreshTokenService.generate()).thenReturn("new-refresh-token");
        when(refreshTokenService.hash("new-refresh-token")).thenReturn(newHash);

        stubSessionIssuance(sessionId, accessExpiresAt);

        IssuedTokens tokens = authService.refreshJwt("old-refresh-token");

        Instant expectedSessionExpiresAt = now.plus(sessionProperties.ttl());
        assertThat(tokens.accessToken()).isEqualTo("access-jwt");
        assertThat(tokens.accessExpiresAt()).isEqualTo(accessExpiresAt);
        assertThat(tokens.refreshToken()).isEqualTo("new-refresh-token");
        assertThat(tokens.sessionExpiresAt()).isEqualTo(expectedSessionExpiresAt);
        assertThat(tokens.issuedAt()).isEqualTo(now);

        assertThat(session.getRefreshTokenHash()).isEqualTo(newHashString);
        assertThat(session.getRefreshedAt()).isEqualTo(now);
        assertThat(session.getExpiresAt()).isEqualTo(expectedSessionExpiresAt);

        verify(sessionRepository).save(session);
        verify(jwtService).issueAccessToken(userId, sessionId, expectedSessionExpiresAt, now);
    }

    @Test
    void refreshJwtThrowsWhenTokenIsNullOrBlank() {
        assertThatThrownBy(() -> authService.refreshJwt(null))
                .isInstanceOf(InvalidRefreshTokenException.class);
        assertThatThrownBy(() -> authService.refreshJwt("   "))
                .isInstanceOf(InvalidRefreshTokenException.class);

        verifyNoInteractions(refreshTokenService, sessionRepository, jwtService);
    }

    @Test
    void refreshJwtThrowsWhenSessionNotFound() {
        byte[] hash = new byte[]{1, 2, 3};
        when(refreshTokenService.hash("unknown-token")).thenReturn(hash);
        when(sessionRepository.findByRefreshTokenHash(Arrays.toString(hash))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.refreshJwt("unknown-token"))
                .isInstanceOf(InvalidRefreshTokenException.class);

        verify(sessionRepository, never()).save(any());
        verifyNoInteractions(jwtService);
    }

    @Test
    void refreshJwtThrowsWhenSessionIsExpired() {
        Instant now = clock.instant();
        byte[] hash = new byte[]{1, 2, 3};
        String hashString = Arrays.toString(hash);
        Session expiredSession = new Session(
                UUID.randomUUID(),
                hashString,
                now.minus(Duration.ofDays(7)),
                now
        );

        when(refreshTokenService.hash("expired-token")).thenReturn(hash);
        when(sessionRepository.findByRefreshTokenHash(hashString)).thenReturn(Optional.of(expiredSession));

        assertThatThrownBy(() -> authService.refreshJwt("expired-token"))
                .isInstanceOf(InvalidRefreshTokenException.class);

        verify(sessionRepository, never()).save(any());
        verifyNoInteractions(jwtService);
    }

    @Test
    void refreshJwtThrowsWhenSessionIsRevoked() {
        Instant now = clock.instant();
        byte[] hash = new byte[]{1, 2, 3};
        String hashString = Arrays.toString(hash);
        Session revokedSession = new Session(
                UUID.randomUUID(),
                hashString,
                now.minus(Duration.ofDays(1)),
                now.plus(Duration.ofDays(6))
        );
        revokedSession.revoke(now.minus(Duration.ofHours(1)));

        when(refreshTokenService.hash("revoked-token")).thenReturn(hash);
        when(sessionRepository.findByRefreshTokenHash(hashString)).thenReturn(Optional.of(revokedSession));

        assertThatThrownBy(() -> authService.refreshJwt("revoked-token"))
                .isInstanceOf(InvalidRefreshTokenException.class);

        verify(sessionRepository, never()).save(any());
        verifyNoInteractions(jwtService);
    }

    @Test
    void logoutThrowsWhenTokenIsNullOrBlank() {
        assertThatThrownBy(() -> authService.logout(null))
                .isInstanceOf(InvalidRefreshTokenException.class);
        assertThatThrownBy(() -> authService.logout("   "))
                .isInstanceOf(InvalidRefreshTokenException.class);

        verifyNoInteractions(refreshTokenService, sessionRepository);
    }

    @Test
    void logoutThrowsWhenSessionNotFound() {
        byte[] hash = new byte[]{1, 2, 3};
        when(refreshTokenService.hash("unknown-token")).thenReturn(hash);
        when(sessionRepository.findByRefreshTokenHash(Arrays.toString(hash))).thenReturn(Optional.empty());

        assertThatThrownBy(() -> authService.logout("unknown-token"))
                .isInstanceOf(InvalidRefreshTokenException.class);

        verify(sessionRepository, never()).save(any());
    }

    @Test
    void logoutThrowsWhenSessionIsExpired() {
        Instant now = clock.instant();
        byte[] hash = new byte[]{1, 2, 3};
        String hashString = Arrays.toString(hash);
        Session expiredSession = new Session(
                UUID.randomUUID(),
                hashString,
                now.minus(Duration.ofDays(7)),
                now.minusSeconds(1)
        );

        when(refreshTokenService.hash("expired-token")).thenReturn(hash);
        when(sessionRepository.findByRefreshTokenHash(hashString)).thenReturn(Optional.of(expiredSession));

        assertThatThrownBy(() -> authService.logout("expired-token"))
                .isInstanceOf(InvalidRefreshTokenException.class);

        verify(sessionRepository, never()).save(any());
    }

    @Test
    void logoutThrowsWhenSessionIsAlreadyRevoked() {
        Instant now = clock.instant();
        byte[] hash = new byte[]{1, 2, 3};
        String hashString = Arrays.toString(hash);
        Session revokedSession = new Session(
                UUID.randomUUID(),
                hashString,
                now.minus(Duration.ofDays(1)),
                now.plus(Duration.ofDays(6))
        );
        revokedSession.revoke(now.minus(Duration.ofMinutes(10)));

        when(refreshTokenService.hash("revoked-token")).thenReturn(hash);
        when(sessionRepository.findByRefreshTokenHash(hashString)).thenReturn(Optional.of(revokedSession));

        assertThatThrownBy(() -> authService.logout("revoked-token"))
                .isInstanceOf(InvalidRefreshTokenException.class);

        verify(sessionRepository, never()).save(any());
    }

    @Test
    void logoutRevokesActiveSessionAndPersistsIt() {
        Instant now = clock.instant();
        byte[] hash = new byte[]{1, 2, 3};
        String hashString = Arrays.toString(hash);
        Session session = new Session(
                UUID.randomUUID(),
                hashString,
                now.minus(Duration.ofDays(1)),
                now.plus(Duration.ofDays(6))
        );

        when(refreshTokenService.hash("active-token")).thenReturn(hash);
        when(sessionRepository.findByRefreshTokenHash(hashString)).thenReturn(Optional.of(session));

        authService.logout("active-token");

        assertThat(session.getRevokedAt()).isEqualTo(now);
        assertThat(session.getUpdatedAt()).isEqualTo(now);
        verify(sessionRepository).save(session);
    }

    @Test
    void activateUserActivatesUserInRepository() {
        UUID userId = UUID.randomUUID();

        authService.activateUser(userId);

        verify(userRepository).activeUser(userId);
    }

    @Test
    void createSessionForActiveUserActivatesUserAndIssuesTokens() {
        Instant now = clock.instant();
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        Instant accessExpiresAt = now.plus(Duration.ofMinutes(15));
        Instant expectedSessionExpiresAt = now.plus(sessionProperties.ttl());
        byte[] refreshHash = new byte[]{7, 8, 9};

        when(refreshTokenService.generate()).thenReturn("generated-refresh-token");
        when(refreshTokenService.hash("generated-refresh-token")).thenReturn(refreshHash);
        stubSessionIssuance(sessionId, accessExpiresAt);

        IssuedTokens tokens = authService.createSessionForActiveUser(userId);

        verify(userRepository).activeUser(userId);
        verify(sessionRepository).save(assertArg(saved -> {
            assertThat(saved.getUserId()).isEqualTo(userId);
            assertThat(saved.getRefreshTokenHash()).isEqualTo(Arrays.toString(refreshHash));
            assertThat(saved.getCreatedAt()).isEqualTo(now);
            assertThat(saved.getExpiresAt()).isEqualTo(expectedSessionExpiresAt);
        }));
        verify(jwtService).issueAccessToken(userId, sessionId, expectedSessionExpiresAt, now);

        assertThat(tokens.accessToken()).isEqualTo("access-jwt");
        assertThat(tokens.accessExpiresAt()).isEqualTo(accessExpiresAt);
        assertThat(tokens.refreshToken()).isEqualTo("generated-refresh-token");
        assertThat(tokens.sessionExpiresAt()).isEqualTo(expectedSessionExpiresAt);
        assertThat(tokens.issuedAt()).isEqualTo(now);
    }

}

