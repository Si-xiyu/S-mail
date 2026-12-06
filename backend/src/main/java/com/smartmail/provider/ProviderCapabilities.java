package com.smartmail.provider;

public record ProviderCapabilities(
        boolean available,
        String phaseHint,
        String displayName,
        String description,
        boolean supportsOAuth,
        boolean supportsImapSmtp,
        boolean supportsSelfProvision,
        boolean supportsIncrementalSync,
        boolean supportsThreads,
        boolean supportsLabels,
        boolean supportsFolders,
        boolean supportsSend
) {
}
