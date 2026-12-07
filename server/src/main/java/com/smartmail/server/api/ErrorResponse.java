package com.smartmail.server.api;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.LinkedHashMap;
import java.util.Map;

public final class ErrorResponse {
    private final String code;
    private final String message;
    private final Map<String, Object> details;

    public ErrorResponse(String code, String message, Map<String, Object> details) {
        this.code = code;
        this.message = message;
        this.details = details == null ? Map.of() : new LinkedHashMap<>(details);
    }

    public static ErrorResponse of(ApiException ex) {
        return new ErrorResponse(ex.code(), ex.getMessage(), ex.details());
    }

    public String getCode() { return code; }
    public String getMessage() { return message; }

    @JsonIgnore
    public Map<String, Object> getDetails() { return details; }

    @JsonAnyGetter
    public Map<String, Object> anyDetails() { return details; }
}
