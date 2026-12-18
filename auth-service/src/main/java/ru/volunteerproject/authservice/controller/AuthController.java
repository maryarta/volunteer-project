package ru.volunteerproject.authservice.controller;


import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.async.DeferredResult;
import ru.volunteerproject.authservice.data.AuthTokenResponse;
import ru.volunteerproject.authservice.data.IssuedTokens;
import ru.volunteerproject.authservice.data.LoginRequest;
import ru.volunteerproject.authservice.error.RegistrationPendingException;
import ru.volunteerproject.authservice.service.AuthService;
import ru.volunteerproject.authservice.service.RefreshCookieService;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

@RestController
@RequestMapping("/api/v1")
public class AuthController {

    private final AuthService authService;
    private final RefreshCookieService refreshCookieService;

    public AuthController(AuthService authService, RefreshCookieService refreshCookieService) {
        this.authService = authService;
        this.refreshCookieService = refreshCookieService;
    }

    @PostMapping("/auth/register")
    DeferredResult<ResponseEntity<AuthTokenResponse>> register(@Valid @RequestBody LoginRequest request) {
        var deferred = new DeferredResult<ResponseEntity<AuthTokenResponse>>(30_000L);
        CompletableFuture<IssuedTokens> future = authService.startRegistration(request.email(), request.password());

        future.whenComplete((tokens, ex) -> {
            if (ex == null) {
                deferred.setResult(buildAuthResponse(HttpStatus.CREATED, tokens));
                return;
            }
            Throwable cause = (ex instanceof CompletionException && ex.getCause() != null)
                    ? ex.getCause()
                    : ex;
            if (cause instanceof CancellationException) {
                return;
            }
            deferred.setErrorResult(cause);
        });

        deferred.onError(ex -> future.cancel(false));
        deferred.onCompletion(() -> {
            if (!future.isDone()) {
                future.cancel(false);
            }
        });
        deferred.onTimeout(() -> {
            future.cancel(false);
            deferred.setErrorResult(new RegistrationPendingException());
        });
        return deferred;
    }

    public ResponseEntity<AuthTokenResponse> buildAuthResponse(
            HttpStatus status,
            IssuedTokens tokens
    ) {
        ResponseCookie cookie = refreshCookieService.buildRefreshCookie(
                tokens.refreshToken(),
                tokens.issuedAt(),
                tokens.sessionExpiresAt()
        );

        return ResponseEntity.status(status)
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .cacheControl(CacheControl.noStore())
                .body(tokens.toBody());
    }

    @PostMapping("/auth/login")
    ResponseEntity<AuthTokenResponse> login(@Valid @RequestBody LoginRequest loginRequest){
        IssuedTokens tokens = authService.login(loginRequest.email(), loginRequest.password());
        return buildAuthResponse(HttpStatus.OK, tokens);
    }

    @PostMapping("/auth/logout")
    ResponseEntity<Void> logout(
            @CookieValue(name = "${security.cookie.name:refreshToken}", required = false) String refreshToken
    ) {
        authService.logout(refreshToken);
        ResponseCookie clearCookie = refreshCookieService.buildClearCookie();

        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, clearCookie.toString())
                .cacheControl(CacheControl.noStore())
                .build();
    }

    @PostMapping ("/auth/refresh")
    ResponseEntity<AuthTokenResponse> refreshJwt(@CookieValue(name = "${security.cookie.name:refreshToken}", required = false) String refreshToken){
        IssuedTokens issuedTokens = authService.refreshJwt(refreshToken);
        return buildAuthResponse(HttpStatus.OK, issuedTokens);
    }
}
