package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.security.TokenBlacklistService;
import com.smartmail.common.security.TokenService;
import com.smartmail.common.security.UserContext;
import com.smartmail.user.mapper.SysUserMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/mail-accounts")
class AccountController {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AccountController.class);
    private final ProviderMailService service;
    private final AccountRepository accounts;
    private final GmailProvider gmail;
    private final TokenService tokens;
    private final TokenBlacklistService revokedTokens;
    private final SysUserMapper users;
    private final SecureRandom random = new SecureRandom();

    AccountController(ProviderMailService service, AccountRepository accounts, GmailProvider gmail,
                      TokenService tokens, TokenBlacklistService revokedTokens, SysUserMapper users) {
        this.tokens = tokens;
        this.revokedTokens = revokedTokens;
        this.users = users;
        this.service = service;
        this.accounts = accounts;
        this.gmail = gmail;
    }

    @GetMapping
    ApiResponse<List<Map<String, Object>>> list() { return ApiResponse.ok(service.accounts()); }

    @PostMapping("/test")
    ApiResponse<ProviderConnectionTest> test(@Valid @RequestBody AccountCredentials credentials) {
        return ApiResponse.ok(service.testConnection(credentials));
    }

    @PostMapping
    ApiResponse<Map<String, Long>> connect(@Valid @RequestBody AccountCredentials credentials) {
        return ApiResponse.ok(Map.of("id", service.connect(credentials)));
    }

    @DeleteMapping("/{id}")
    ApiResponse<Void> disconnect(@PathVariable long id) {
        service.disconnect(id);
        return ApiResponse.ok();
    }

    @PostMapping("/{id}/sync")
    ApiResponse<Map<String, Integer>> sync(@PathVariable long id) {
        return ApiResponse.ok(Map.of("imported", service.sync(id)));
    }

    @PostMapping("/gmail/authorize")
    ApiResponse<Map<String, String>> authorize(HttpServletRequest request) throws Exception {
        long user = UserContext.requireUserId();
        byte[] stateBytes = new byte[32];
        byte[] verifierBytes = new byte[32];
        random.nextBytes(stateBytes);
        random.nextBytes(verifierBytes);
        var encoder = Base64.getUrlEncoder().withoutPadding();
        String state = encoder.encodeToString(stateBytes);
        String verifier = encoder.encodeToString(verifierBytes);
        String challenge = encoder.encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(verifier.getBytes(StandardCharsets.US_ASCII)));
        String url = gmail.authorization(state, challenge);
        String token = request.getHeader("Authorization").substring("Bearer ".length());
        var session = request.getSession(true);
        synchronized (session) {
            request.changeSessionId();
            session.setAttribute("gmail-oauth", new OAuthAttempt(user, token, state, verifier, System.currentTimeMillis()));
        }
        return ApiResponse.ok(Map.of("url", url));
    }

    @GetMapping("/gmail/callback")
    ResponseEntity<Void> callback(@RequestParam(required = false) String state, @RequestParam(required = false) String code,
                                  @RequestParam(required = false) String error,
                                  HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null) return gmailResult("failed");
        OAuthAttempt attempt;
        synchronized (session) {
            if (!(session.getAttribute("gmail-oauth") instanceof OAuthAttempt pending)
                    || !pending.state().equals(state) || System.currentTimeMillis() - pending.at() > 600_000) {
                return gmailResult("failed");
            }
            session.removeAttribute("gmail-oauth");
            attempt = pending;
        }
        if (error != null || code == null || code.isBlank()) return gmailResult("failed");
        try {
            requireActiveAttempt(attempt);
            var connected = gmail.exchange(code, attempt.verifier());
            requireActiveAttempt(attempt);
            accounts.bind(attempt.user(), "GMAIL", connected.email(), connected.refreshToken());
            return gmailResult("connected");
        } catch (RuntimeException ex) {
            // HTTP client exception messages can contain the OAuth response body.
            log.warn("Gmail OAuth callback failed ({})", ex.getClass().getSimpleName());
            return gmailResult("failed");
        }
    }

    private ResponseEntity<Void> gmailResult(String result) {
        return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create("/mail?gmail=" + result))
                .cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer").build();
    }

    private void requireActiveAttempt(OAuthAttempt attempt) {
        if (revokedTokens.isRevoked(attempt.token()) || tokens.verify(attempt.token()) != attempt.user()) {
            throw expired();
        }
        var user = users.selectById(attempt.user());
        if (user == null || !"ACTIVE".equals(user.getStatus())) throw expired();
    }

    private BusinessException expired() {
        return new BusinessException(400, "Gmail 授权流程已过期，请重新开始");
    }

    record OAuthAttempt(long user, String token, String state, String verifier, long at) {
        @Override public String toString() { return "OAuthAttempt[user=" + user + "]"; }
    }
}
