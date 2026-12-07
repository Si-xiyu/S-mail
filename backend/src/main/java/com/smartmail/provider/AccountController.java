package com.smartmail.provider;

import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.ApiResponse;
import com.smartmail.common.security.TokenBlacklistService;
import com.smartmail.common.security.TokenService;
import com.smartmail.common.security.UserContext;
import com.smartmail.user.mapper.SysUserMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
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

    @PostMapping
    ApiResponse<Map<String, Long>> connect(@Valid @RequestBody Credentials credentials) {
        return ApiResponse.ok(Map.of("id", service.connect(credentials.provider(), credentials.email(), credentials.secret())));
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
                                  HttpServletRequest request) {
        var session = request.getSession(false);
        if (session == null) throw expired();
        OAuthAttempt attempt;
        synchronized (session) {
            if (!(session.getAttribute("gmail-oauth") instanceof OAuthAttempt pending)
                    || !pending.state().equals(state) || System.currentTimeMillis() - pending.at() > 600_000) {
                throw expired();
            }
            session.removeAttribute("gmail-oauth");
            attempt = pending;
        }
        requireActiveAttempt(attempt);
        String result = "failed";
        if (code != null) {
            try {
                var connected = gmail.exchange(code, attempt.verifier());
                requireActiveAttempt(attempt);
                accounts.bind(attempt.user(), "GMAIL", connected.email(), connected.refreshToken());
                result = "connected";
            } catch (RuntimeException ignored) { }
        }
        return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create("/mail?gmail=" + result)).build();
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

    record Credentials(@Pattern(regexp = "QQ|PROJECT") @NotBlank String provider,
                       @NotBlank @Email @Size(max = 128) String email,
                       @NotBlank @Size(max = 512) String secret) {
        @Override public String toString() { return "Credentials[" + provider + ", " + email + "]"; }
    }

    record OAuthAttempt(long user, String token, String state, String verifier, long at) {
        @Override public String toString() { return "OAuthAttempt[user=" + user + "]"; }
    }
}
