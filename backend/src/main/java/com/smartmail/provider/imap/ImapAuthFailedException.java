package com.smartmail.provider.imap;

public class ImapAuthFailedException extends RuntimeException {
    public ImapAuthFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
