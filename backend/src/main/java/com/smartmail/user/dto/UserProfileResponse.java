package com.smartmail.user.dto;

public record UserProfileResponse(
        Long id,
        String email,
        String username,
        String status,
        UserSettingResponse settings,
        Long defaultAccountId,
        String mailDomain,
        boolean selfProvisionEnabled
) {
    public UserProfileResponse(
            Long id,
            String email,
            String username,
            String status,
            UserSettingResponse settings
    ) {
        this(id, email, username, status, settings, null, "smartmail.local", true);
    }
}
