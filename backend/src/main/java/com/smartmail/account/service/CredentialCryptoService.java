package com.smartmail.account.service;

import com.smartmail.common.security.ApiKeyCryptoService;
import org.springframework.stereotype.Service;

/**
 * Credential boundary for mail provider secrets (OAuth tokens, app passwords, SMTP keys).
 */
@Service
public class CredentialCryptoService {

    private final ApiKeyCryptoService cryptoService;

    public CredentialCryptoService(ApiKeyCryptoService cryptoService) {
        this.cryptoService = cryptoService;
    }

    public String encrypt(String plaintext) {
        return cryptoService.encrypt(plaintext);
    }

    public String decrypt(String stored) {
        return cryptoService.decrypt(stored);
    }

    public String mask(String plaintext) {
        return cryptoService.mask(plaintext);
    }
}
