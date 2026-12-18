package ru.volunteerproject.authservice.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import ru.volunteerproject.authservice.component.RegistrationWaitRegistry;
import jakarta.transaction.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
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
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

@Service
public class AuthService {
    private static final Logger LOGGER = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository userRepository;
    private final SessionRepository sessionRepository;
    private final OutboxRepository outboxRepository;
    private final RegistrationWaitRegistry registrationWaitRegistry;
    private final RefreshTokenService refreshTokenService;
    private final JwtService jwtService;
    private final Clock clock;
    private final SessionProperties sessionProperties;
    private final ObjectMapper objectMapper;
    private final PasswordEncoder passwordEncoder;
    private final KafkaProperties kafkaProperties;

    public AuthService(
            UserRepository userRepository,
            SessionRepository sessionRepository,
            OutboxRepository outboxRepository,
            RegistrationWaitRegistry registrationWaitRegistry,
            RefreshTokenService refreshTokenService,
            JwtService jwtService,
            Clock clock,
            SessionProperties sessionProperties,
            ObjectMapper objectMapper,
            PasswordEncoder passwordEncoder,
            KafkaProperties kafkaProperties) {
        this.userRepository = userRepository;
        this.sessionRepository = sessionRepository;
        this.refreshTokenService = refreshTokenService;
        this.registrationWaitRegistry = registrationWaitRegistry;
        this.jwtService = jwtService;
        this.clock = clock;
        this.sessionProperties = sessionProperties;
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
        this.passwordEncoder = passwordEncoder;
        this.kafkaProperties = kafkaProperties;
    }

    @Transactional
    public CompletableFuture<IssuedTokens> startRegistration(String email, String password) {
        User user = createUser(email, password);
        CompletableFuture<IssuedTokens> future = registrationWaitRegistry.registerWait(user.getId());

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        future.cancel(false);
                    }
                }
            });
        }
        return future;
    }

    @Transactional
    public User createUser(String email, String password){
        Instant now = clock.instant();
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new EmailAlreadyExistsException();
        }
        String passwordHash = passwordEncoder.encode(password);
        User user;
        try {
            // Flush immediately so a concurrent duplicate-email insert fails here instead of at commit time.
            user = userRepository.saveAndFlush(new User(normalizedEmail, passwordHash));
        } catch (DataIntegrityViolationException e) {
            // Other User columns are internally controlled, so integrity errors here indicate a duplicate email.
            throw new EmailAlreadyExistsException();
        }

        UUID messageId = UUID.randomUUID();
        CreateProfile command = new CreateProfile(
                messageId,
                user.getId(),
                kafkaProperties.replyPartition()
        );

        String payload;
        try {
            payload = objectMapper.writeValueAsString(command);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(
                    "Не удалось сериализовать CreateProfile", e
            );
        }

        outboxRepository.save(new Outbox(
                messageId,
                user.getId(),
                "CreateProfile",
                kafkaProperties.createProfileTopic(),
                payload,
                now
        ));
        return  user;
    }

    @Transactional
    public void activateUser(UUID userId) {
        if (userRepository.activeUser(userId) == 0) {
            LOGGER.warn("auth_operation_skipped operation=activateUser reason=user_not_found userId={}", userId);
        }
    }

    @Transactional
    public Optional<IssuedTokens> createSessionForActiveUser(UUID userId) {
        // Return Optional.empty() instead of null so callers must handle a missing user explicitly
        // without NPEs, and Kafka consumers can avoid retrying unknown-user poison events.
        if (userRepository.activeUser(userId) == 0) {
            LOGGER.warn("auth_operation_skipped operation=createSessionForActiveUser reason=user_not_found userId={}", userId);
            return Optional.empty();
        }
        return Optional.of(createSession(userId, clock.instant()));
    }

    @Transactional
    public IssuedTokens login(String email, String password){
        Instant now = clock.instant();
        String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
        User user = userRepository.findByEmail(normalizedEmail);

        if (user == null || !passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new InvalidCredentialsException();
        }
        if (!"active".equals(user.getStatus())) {
            throw new AccountNotActiveException();
        }
        return createSession(user.getId(), now);
    }

    private IssuedTokens createSession(UUID userId, Instant now) {
        String refreshToken = refreshTokenService.generate();
        String refreshTokenHash = Arrays.toString(refreshTokenService.hash(refreshToken));

        Session session = sessionRepository.save(new Session(
                userId,
                refreshTokenHash,
                now,
                now.plus(sessionProperties.ttl())
        ));

        Jwt accessToken = jwtService.issueAccessToken(session.getUserId(),
                session.getId(),
                session.getExpiresAt(),
                now);

        LOGGER.info("auth_operation_succeeded operation=createSession");
        return new IssuedTokens(
                accessToken.getTokenValue(),
                accessToken.getExpiresAt(),
                refreshToken,
                session.getExpiresAt(),
                now
        );
    }

    @Transactional
    public void logout(String refreshToken){
        LOGGER.info("auth_operation_started operation=logout");
        Instant now = clock.instant();
        Session session = getActiveSession(refreshToken, now, "logout");
        session.revoke(now);
        sessionRepository.save(session);
        LOGGER.info("auth_operation_succeeded operation=logout");
    }

    @Transactional
    public IssuedTokens refreshJwt(String refreshToken){
        LOGGER.info("auth_operation_started operation=refresh");
        Instant now = clock.instant();
        Session session = getActiveSession(refreshToken, now, "refresh");

        String newRefreshToken = refreshTokenService.generate();
        String newRefreshTokenHash = Arrays.toString(refreshTokenService.hash(newRefreshToken));
        session.rotateRefreshToken(newRefreshTokenHash, now, now.plus(sessionProperties.ttl()));

        sessionRepository.save(session);

        Jwt accessToken = jwtService.issueAccessToken(session.getUserId(),
                session.getId(),
                session.getExpiresAt(),
                now);

        LOGGER.info("auth_operation_succeeded operation=refresh");
        return new IssuedTokens(
                accessToken.getTokenValue(),
                accessToken.getExpiresAt(),
                newRefreshToken,
                session.getExpiresAt(),
                now
        );
    }

    private Session getActiveSession(String refreshToken, Instant now, String operation) {
        if (refreshToken == null || refreshToken.isBlank()) {
            LOGGER.warn("auth_operation_rejected operation={} reason=missing", operation);
            throw new InvalidRefreshTokenException();
        }

        String refreshTokenHash = Arrays.toString(refreshTokenService.hash(refreshToken));
        Session session = sessionRepository
                .findForUpdateByRefreshTokenHash(refreshTokenHash)
                .orElse(null);

        if (session == null) {
            LOGGER.warn("auth_operation_rejected operation={} reason=not_found", operation);
            throw new InvalidRefreshTokenException();
        }

        if (!session.isActiveAt(now)) {
            LOGGER.warn("auth_operation_rejected operation={} reason=expired_or_revoked", operation);
            throw new InvalidRefreshTokenException();
        }
        return session;
    }

}
