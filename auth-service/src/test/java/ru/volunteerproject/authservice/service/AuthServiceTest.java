package ru.volunteerproject.authservice.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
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

import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant ACCESS_EXPIRES_AT = NOW.plus(Duration.ofMinutes(15));
    private static final String EMAIL = "example@example.com";
    private static final String RAW_EMAIL = "  Example@Example.Com ";
    private static final String PASSWORD = "password";
    private static final String PASSWORD_HASH = "hashed-password";
    private static final byte[] OLD_HASH = new byte[]{1, 2, 3};
    private static final byte[] NEW_HASH = new byte[]{4, 5, 6};
    private static final String OLD_HASH_STRING = Arrays.toString(OLD_HASH);
    private static final String NEW_HASH_STRING = Arrays.toString(NEW_HASH);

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

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final SessionProperties sessionProperties = new SessionProperties(Duration.ofDays(7));
    private final Instant sessionExpiresAt = NOW.plus(sessionProperties.ttl());
    private final KafkaProperties kafkaProperties =
            new KafkaProperties("profile-create-requests", "profile-created-replies", "auth-service", 2);
    private final ObjectMapper objectMapper = new ObjectMapper();

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(
                userRepository, sessionRepository, outboxRepository,
                registrationWaitRegistry, refreshTokenService, jwtService,
                clock, sessionProperties, objectMapper, passwordEncoder, kafkaProperties
        );
    }

    @Nested
    class CreateUser {

        @Test
        void savesNormalizedUserAndOutboxMessage() {
            UUID expectedUserId = UUID.randomUUID();
            when(passwordEncoder.encode(PASSWORD)).thenReturn(PASSWORD_HASH);
            stubUserSave(expectedUserId);

            User savedUser = authService.createUser(RAW_EMAIL, PASSWORD);

            verify(userRepository).existsByEmail(EMAIL);
            verify(userRepository).saveAndFlush(savedUser);
            assertThat(savedUser.getId()).isEqualTo(expectedUserId);
            assertThat(savedUser.getEmail()).isEqualTo(EMAIL);
            assertThat(savedUser.getPasswordHash()).isEqualTo(PASSWORD_HASH);
            assertThat(savedUser.getStatus()).isEqualTo("pending_profile");

            verify(outboxRepository).save(assertArg(outbox -> {
                assertThat(outbox.getId()).isNotNull();
                assertThat(outbox.getUserId()).isEqualTo(expectedUserId);
                assertThat(outbox.getTopic()).isEqualTo(kafkaProperties.createProfileTopic());
                assertThat(outbox.getMessageType()).isEqualTo("CreateProfile");
                assertThat(outbox.getStatus()).isEqualTo("pending");
                assertThat(outbox.getCreatedAt()).isEqualTo(NOW);
                assertThat(outbox.getNextAttemptAt()).isEqualTo(NOW);
                assertThat(readCreateProfile(outbox.getPayload()))
                        .isEqualTo(new CreateProfile(outbox.getId(), expectedUserId, kafkaProperties.replyPartition()));
            }));
        }

        @Test
        void throwsWhenEmailAlreadyExists() {
            when(userRepository.existsByEmail(EMAIL)).thenReturn(true);

            assertThatThrownBy(() -> authService.createUser(RAW_EMAIL, PASSWORD))
                    .isInstanceOf(EmailAlreadyExistsException.class);

            verify(userRepository, never()).saveAndFlush(any());
            verifyNoInteractions(passwordEncoder, outboxRepository);
        }

        @Test
        void throwsEmailAlreadyExistsWhenSaveAndFlushViolatesUniqueConstraint() {
            when(passwordEncoder.encode(PASSWORD)).thenReturn(PASSWORD_HASH);
            when(userRepository.saveAndFlush(any(User.class)))
                    .thenThrow(new DataIntegrityViolationException("duplicate key"));

            assertThatThrownBy(() -> authService.createUser(RAW_EMAIL, PASSWORD))
                    .isInstanceOf(EmailAlreadyExistsException.class);

            verifyNoInteractions(outboxRepository);
        }

        @Test
        void throwsIllegalStateExceptionWhenPayloadSerializationFails() throws JsonProcessingException {
            ObjectMapper failingMapper = mock(ObjectMapper.class);
            JsonProcessingException serializationError = mock(JsonProcessingException.class);
            when(failingMapper.writeValueAsString(any())).thenThrow(serializationError);

            AuthService serviceWithFailingMapper = new AuthService(
                    userRepository, sessionRepository, outboxRepository,
                    registrationWaitRegistry, refreshTokenService, jwtService,
                    clock, sessionProperties, failingMapper, passwordEncoder, kafkaProperties
            );

            when(passwordEncoder.encode(PASSWORD)).thenReturn(PASSWORD_HASH);
            stubUserSave(UUID.randomUUID());

            assertThatThrownBy(() -> serviceWithFailingMapper.createUser(EMAIL, PASSWORD))
                    .isInstanceOf(IllegalStateException.class)
                    .hasCause(serializationError);

            verifyNoInteractions(outboxRepository);
        }
    }

    @Nested
    class StartRegistration {

        @Test
        void createsUserAndRegistersPendingWait() {
            UUID userId = UUID.randomUUID();
            CompletableFuture<IssuedTokens> expectedFuture = new CompletableFuture<>();

            when(passwordEncoder.encode(PASSWORD)).thenReturn(PASSWORD_HASH);
            stubUserSave(userId);
            when(registrationWaitRegistry.registerWait(userId)).thenReturn(expectedFuture);

            CompletableFuture<IssuedTokens> result = authService.startRegistration(RAW_EMAIL, PASSWORD);

            assertThat(result).isSameAs(expectedFuture);
            assertThat(result).isNotDone();
            verify(userRepository).existsByEmail(EMAIL);
            verify(userRepository).saveAndFlush(any(User.class));
            verify(outboxRepository).save(any(Outbox.class));
            verify(registrationWaitRegistry).registerWait(userId);
        }

        @Test
        void doesNotRegisterWaitWhenEmailExists() {
            when(userRepository.existsByEmail(EMAIL)).thenReturn(true);

            assertThatThrownBy(() -> authService.startRegistration(RAW_EMAIL, PASSWORD))
                    .isInstanceOf(EmailAlreadyExistsException.class);

            verify(userRepository, never()).saveAndFlush(any());
            verifyNoInteractions(passwordEncoder, outboxRepository, registrationWaitRegistry);
        }

        @Test
        void cancelsRegisteredWaitWhenTransactionRollsBack() {
            UUID userId = UUID.randomUUID();
            CompletableFuture<IssuedTokens> expectedFuture = new CompletableFuture<>();

            when(passwordEncoder.encode(PASSWORD)).thenReturn(PASSWORD_HASH);
            stubUserSave(userId);
            when(registrationWaitRegistry.registerWait(userId)).thenReturn(expectedFuture);

            TransactionSynchronizationManager.initSynchronization();
            try {
                CompletableFuture<IssuedTokens> result = authService.startRegistration(RAW_EMAIL, PASSWORD);
                for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                    sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
                }

                assertThat(result).isCancelled();
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }

        @Test
        void keepsRegisteredWaitPendingWhenTransactionCommits() {
            UUID userId = UUID.randomUUID();
            CompletableFuture<IssuedTokens> expectedFuture = new CompletableFuture<>();

            when(passwordEncoder.encode(PASSWORD)).thenReturn(PASSWORD_HASH);
            stubUserSave(userId);
            when(registrationWaitRegistry.registerWait(userId)).thenReturn(expectedFuture);

            TransactionSynchronizationManager.initSynchronization();
            try {
                CompletableFuture<IssuedTokens> result = authService.startRegistration(RAW_EMAIL, PASSWORD);
                for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                    sync.afterCompletion(TransactionSynchronization.STATUS_COMMITTED);
                }

                assertThat(result).isNotDone();
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }
    }

    @Nested
    class Login {

        @Test
        void createsSessionForActiveUser() {
            UUID userId = UUID.randomUUID();
            UUID sessionId = UUID.randomUUID();
            User user = user(userId, "active");

            when(userRepository.findByEmail(EMAIL)).thenReturn(user);
            when(passwordEncoder.matches(PASSWORD, PASSWORD_HASH)).thenReturn(true);
            when(refreshTokenService.generate()).thenReturn("refresh-token");
            when(refreshTokenService.hash("refresh-token")).thenReturn(NEW_HASH);
            stubSessionIssuance(sessionId, ACCESS_EXPIRES_AT);

            IssuedTokens tokens = authService.login(RAW_EMAIL, PASSWORD);

            assertThat(tokens).isEqualTo(new IssuedTokens(
                    "access-jwt", ACCESS_EXPIRES_AT, "refresh-token", sessionExpiresAt, NOW
            ));
            verify(sessionRepository).save(assertArg(saved -> {
                assertThat(saved.getUserId()).isEqualTo(userId);
                assertThat(saved.getRefreshTokenHash()).isEqualTo(NEW_HASH_STRING);
                assertThat(saved.getCreatedAt()).isEqualTo(NOW);
                assertThat(saved.getExpiresAt()).isEqualTo(sessionExpiresAt);
            }));
            verify(jwtService).issueAccessToken(userId, sessionId, sessionExpiresAt, NOW);
        }

        @Test
        void throwsInvalidCredentialsWhenUserNotFound() {
            assertThatThrownBy(() -> authService.login(RAW_EMAIL, PASSWORD))
                    .isInstanceOf(InvalidCredentialsException.class);

            verify(userRepository).findByEmail(EMAIL);
            verifyNoInteractions(passwordEncoder, sessionRepository, refreshTokenService, jwtService);
        }

        @Test
        void throwsInvalidCredentialsWhenPasswordDoesNotMatch() {
            User user = user(UUID.randomUUID(), "active");
            when(userRepository.findByEmail(EMAIL)).thenReturn(user);
            when(passwordEncoder.matches("wrong-password", PASSWORD_HASH)).thenReturn(false);

            assertThatThrownBy(() -> authService.login(EMAIL, "wrong-password"))
                    .isInstanceOf(InvalidCredentialsException.class);

            verifyNoInteractions(sessionRepository, refreshTokenService, jwtService);
        }

        @ParameterizedTest
        @ValueSource(strings = {"pending_profile", "registration_failed"})
        void throwsAccountNotActiveWhenAccountIsNotActive(String status) {
            User user = user(UUID.randomUUID(), status);
            when(userRepository.findByEmail(EMAIL)).thenReturn(user);
            when(passwordEncoder.matches(PASSWORD, PASSWORD_HASH)).thenReturn(true);

            assertThatThrownBy(() -> authService.login(EMAIL, PASSWORD))
                    .isInstanceOf(AccountNotActiveException.class);

            verifyNoInteractions(sessionRepository, refreshTokenService, jwtService);
        }
    }

    @Nested
    class RefreshJwt {

        @Test
        void rotatesTokenAndIssuesNewAccessToken() {
            UUID userId = UUID.randomUUID();
            UUID sessionId = UUID.randomUUID();
            Session session = activeSession(userId, OLD_HASH_STRING);

            stubSessionLookup("old-refresh-token", Optional.of(session));
            when(refreshTokenService.generate()).thenReturn("new-refresh-token");
            when(refreshTokenService.hash("new-refresh-token")).thenReturn(NEW_HASH);
            stubSessionIssuance(sessionId, ACCESS_EXPIRES_AT);

            IssuedTokens tokens = authService.refreshJwt("old-refresh-token");

            assertThat(tokens).isEqualTo(new IssuedTokens(
                    "access-jwt", ACCESS_EXPIRES_AT, "new-refresh-token", sessionExpiresAt, NOW
            ));
            assertThat(session.getRefreshTokenHash()).isEqualTo(NEW_HASH_STRING);
            assertThat(session.getRefreshedAt()).isEqualTo(NOW);
            assertThat(session.getUpdatedAt()).isEqualTo(NOW);
            assertThat(session.getExpiresAt()).isEqualTo(sessionExpiresAt);
            verify(sessionRepository).save(session);
            verify(jwtService).issueAccessToken(userId, sessionId, sessionExpiresAt, NOW);
        }

        @Test
        void propagatesCappedSessionExpirationWhenNearMaxLifetime() {
            UUID userId = UUID.randomUUID();
            UUID sessionId = UUID.randomUUID();
            Instant createdAt = NOW.minus(Duration.ofDays(25));
            Instant cappedExpiresAt = createdAt.plus(Duration.ofDays(28));
            Session session = new Session(userId, OLD_HASH_STRING, createdAt, cappedExpiresAt);

            stubSessionLookup("old-refresh-token", Optional.of(session));
            when(refreshTokenService.generate()).thenReturn("new-refresh-token");
            when(refreshTokenService.hash("new-refresh-token")).thenReturn(NEW_HASH);
            stubSessionIssuance(sessionId, ACCESS_EXPIRES_AT);

            IssuedTokens tokens = authService.refreshJwt("old-refresh-token");

            assertThat(session.getExpiresAt()).isEqualTo(cappedExpiresAt);
            assertThat(tokens.sessionExpiresAt()).isEqualTo(cappedExpiresAt);
            verify(jwtService).issueAccessToken(userId, sessionId, cappedExpiresAt, NOW);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        void throwsWhenTokenIsNullOrBlank(String invalidToken) {
            assertThatThrownBy(() -> authService.refreshJwt(invalidToken))
                    .isInstanceOf(InvalidRefreshTokenException.class);

            verifyNoInteractions(refreshTokenService, sessionRepository, jwtService);
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("ru.volunteerproject.authservice.service.AuthServiceTest#invalidSessions")
        void throwsWhenSessionIsInvalid(String caseName, Optional<Session> session) {
            stubSessionLookup("invalid-token", session);

            assertThatThrownBy(() -> authService.refreshJwt("invalid-token"))
                    .isInstanceOf(InvalidRefreshTokenException.class);

            verify(sessionRepository, never()).save(any());
            verifyNoInteractions(jwtService);
        }
    }

    @Nested
    class Logout {

        @Test
        void revokesActiveSessionAndPersistsIt() {
            Session session = activeSession(UUID.randomUUID(), OLD_HASH_STRING);
            stubSessionLookup("active-token", Optional.of(session));

            authService.logout("active-token");

            assertThat(session.getRevokedAt()).isEqualTo(NOW);
            assertThat(session.getUpdatedAt()).isEqualTo(NOW);
            verify(sessionRepository).save(session);
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        void throwsWhenTokenIsNullOrBlank(String invalidToken) {
            assertThatThrownBy(() -> authService.logout(invalidToken))
                    .isInstanceOf(InvalidRefreshTokenException.class);

            verifyNoInteractions(refreshTokenService, sessionRepository);
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("ru.volunteerproject.authservice.service.AuthServiceTest#invalidSessions")
        void throwsWhenSessionIsInvalid(String caseName, Optional<Session> session) {
            stubSessionLookup("invalid-token", session);

            assertThatThrownBy(() -> authService.logout("invalid-token"))
                    .isInstanceOf(InvalidRefreshTokenException.class);

            verify(sessionRepository, never()).save(any());
        }
    }

    @Nested
    class Activation {

        @Test
        void activateUserActivatesUserInRepository() {
            UUID userId = UUID.randomUUID();

            authService.activateUser(userId);

            verify(userRepository).activeUser(userId);
        }

        @Test
        void createSessionForActiveUserActivatesUserAndIssuesTokens() {
            UUID userId = UUID.randomUUID();
            UUID sessionId = UUID.randomUUID();

            when(userRepository.activeUser(userId)).thenReturn(1);
            when(refreshTokenService.generate()).thenReturn("generated-refresh-token");
            when(refreshTokenService.hash("generated-refresh-token")).thenReturn(NEW_HASH);
            stubSessionIssuance(sessionId, ACCESS_EXPIRES_AT);

            Optional<IssuedTokens> tokens = authService.createSessionForActiveUser(userId);

            verify(userRepository).activeUser(userId);
            verify(sessionRepository).save(assertArg(saved -> {
                assertThat(saved.getUserId()).isEqualTo(userId);
                assertThat(saved.getRefreshTokenHash()).isEqualTo(NEW_HASH_STRING);
                assertThat(saved.getCreatedAt()).isEqualTo(NOW);
                assertThat(saved.getExpiresAt()).isEqualTo(sessionExpiresAt);
            }));
            verify(jwtService).issueAccessToken(userId, sessionId, sessionExpiresAt, NOW);
            assertThat(tokens).contains(new IssuedTokens(
                    "access-jwt", ACCESS_EXPIRES_AT, "generated-refresh-token", sessionExpiresAt, NOW
            ));
        }

        @Test
        void createSessionForActiveUserReturnsEmptyWhenUserNotFound() {
            UUID userId = UUID.randomUUID();
            when(userRepository.activeUser(userId)).thenReturn(0);

            Optional<IssuedTokens> tokens = authService.createSessionForActiveUser(userId);

            assertThat(tokens).isEmpty();
            verifyNoInteractions(sessionRepository, refreshTokenService, jwtService);
        }
    }

    private User user(UUID id, String status) {
        User user = new User(EMAIL, PASSWORD_HASH);
        user.setStatus(status);
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private void stubUserSave(UUID id) {
        when(userRepository.saveAndFlush(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            ReflectionTestUtils.setField(u, "id", id);
            return u;
        });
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
                .issuedAt(NOW)
                .expiresAt(accessExpiresAt)
                .build();
        when(jwtService.issueAccessToken(any(), eq(sessionId), any(), eq(NOW)))
                .thenReturn(jwt);
    }

    private void stubSessionLookup(String rawToken, Optional<Session> session) {
        when(refreshTokenService.hash(rawToken)).thenReturn(OLD_HASH);
        when(sessionRepository.findForUpdateByRefreshTokenHash(OLD_HASH_STRING)).thenReturn(session);
    }

    private CreateProfile readCreateProfile(String payload) {
        try {
            return objectMapper.readValue(payload, CreateProfile.class);
        } catch (JsonProcessingException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Session activeSession(UUID userId, String refreshTokenHash) {
        return new Session(
                userId,
                refreshTokenHash,
                NOW.minus(Duration.ofDays(1)),
                NOW.plus(Duration.ofDays(6))
        );
    }

    private static Session expiredSession(String refreshTokenHash, Instant expiresAt) {
        return new Session(
                UUID.randomUUID(),
                refreshTokenHash,
                NOW.minus(Duration.ofDays(7)),
                expiresAt
        );
    }

    private static Session revokedSession(String refreshTokenHash) {
        Session session = activeSession(UUID.randomUUID(), refreshTokenHash);
        session.revoke(NOW.minus(Duration.ofHours(1)));
        return session;
    }

    static Stream<Arguments> invalidSessions() {
        return Stream.of(
                Arguments.of("session not found", Optional.empty()),
                Arguments.of("session expired at boundary", Optional.of(expiredSession(OLD_HASH_STRING, NOW))),
                Arguments.of("session expired in the past", Optional.of(expiredSession(OLD_HASH_STRING, NOW.minusSeconds(1)))),
                Arguments.of("session revoked", Optional.of(revokedSession(OLD_HASH_STRING)))
        );
    }
}
