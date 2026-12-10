package com.smartmail.agentkey.service;

import com.smartmail.agentkey.dto.AgentKeyBotView;
import com.smartmail.agentkey.dto.AgentKeyPermissionsView;
import com.smartmail.agentkey.dto.AgentKeyResponse;
import com.smartmail.agentkey.dto.AgentMailboxView;
import com.smartmail.agentkey.dto.IssueAgentKeyRequest;
import com.smartmail.agentkey.dto.IssuedAgentKeyResponse;
import com.smartmail.agentkey.entity.AgentApiKey;
import com.smartmail.agentkey.entity.AgentKeyBotBinding;
import com.smartmail.agentkey.mapper.AgentApiKeyMapper;
import com.smartmail.agentkey.mapper.AgentKeyBotBindingMapper;
import com.smartmail.bot.dto.BotSummary;
import com.smartmail.bot.service.BotCatalog;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.nativemail.NativeMailboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Issues, lists and independently revokes mailbox-scoped Agent Keys. A Key binds one
 * mailbox internal ID and one permission combination. Raw Key material is shown once
 * and only its SHA-256 hash is persisted.
 */
@Service
public class AgentKeyService implements AgentKeyVerifier {

    private static final String RAW_PREFIX = "smk_";
    private static final int RAW_BYTES = 32;
    private static final int PREFIX_LENGTH = 16;

    private final AgentApiKeyMapper keyMapper;
    private final MailboxDirectory mailboxDirectory;
    private final NativeMailboxRepository nativeMailboxes;
    private final AgentKeyBotBindingMapper bindingMapper;
    private final BotCatalog botCatalog;
    private final SecureRandom random = new SecureRandom();

    public AgentKeyService(AgentApiKeyMapper keyMapper, MailboxDirectory mailboxDirectory,
                           NativeMailboxRepository nativeMailboxes,
                           AgentKeyBotBindingMapper bindingMapper, BotCatalog botCatalog) {
        this.keyMapper = keyMapper;
        this.mailboxDirectory = mailboxDirectory;
        this.nativeMailboxes = nativeMailboxes;
        this.bindingMapper = bindingMapper;
        this.botCatalog = botCatalog;
    }

    @Transactional
    public IssuedAgentKeyResponse issue(Long userId, MailboxRef mailbox, IssueAgentKeyRequest request) {
        MailboxIdentity identity = requireOwnedMailbox(userId, mailbox);
        nativeMailboxes.requireWritableIfNative(mailbox.id());
        BotSummary bot = requestedBot(request.botId());
        String raw = generateRawKey();
        SendPolicy sendPolicy = SendPolicy.parse(request.sendPolicy());
        LocalDateTime now = LocalDateTime.now();

        AgentApiKey key = new AgentApiKey();
        key.setUserId(userId);
        key.setMailboxType(mailbox.type());
        key.setMailboxId(mailbox.id());
        key.setName(request.name().trim());
        key.setKeyPrefix(raw.substring(0, PREFIX_LENGTH));
        key.setKeyHash(hash(raw));
        key.setReadAllowed(request.readAllowedOrDefault());
        key.setSendPolicy(sendPolicy.name());
        key.setStatus("ACTIVE");
        key.setCreatedAt(now);
        keyMapper.insert(key);

        if (bot != null) {
            AgentKeyBotBinding binding = new AgentKeyBotBinding();
            binding.setKeyId(key.getId());
            binding.setBotId(bot.id());
            binding.setBoundAt(now);
            bindingMapper.insert(binding);
        }

        return new IssuedAgentKeyResponse(raw, toResponse(key, identity, botView(bot)));
    }

    public List<AgentKeyResponse> list(Long userId, MailboxRef mailbox) {
        MailboxIdentity identity = requireOwnedMailbox(userId, mailbox);
        List<AgentApiKey> keys = keyMapper.listByMailbox(userId, mailbox.type(), mailbox.id());
        Map<Long, AgentKeyBotView> bots = botViewsFor(keys.stream().map(AgentApiKey::getId).toList());
        return keys.stream()
                .map(key -> toResponse(key, identity, bots.get(key.getId())))
                .toList();
    }

    @Transactional
    public void revoke(Long userId, MailboxRef mailbox, Long keyId, String reason) {
        requireOwnedMailbox(userId, mailbox);
        AgentApiKey key = keyMapper.selectById(keyId);
        if (key == null
                || !userId.equals(key.getUserId())
                || !mailbox.type().equals(key.getMailboxType())
                || !mailbox.id().equals(key.getMailboxId())) {
            throw new BusinessException(404, "Key 不存在或不属于该邮箱");
        }
        // Conditional update preserves a concurrent revokeAll reason/timestamp and
        // makes repeated revokes idempotent.
        keyMapper.revokeOne(
                key.getId(),
                userId,
                mailbox.type(),
                mailbox.id(),
                LocalDateTime.now(),
                reason == null || reason.isBlank() ? "owner revoked" : reason.trim()
        );
    }

    @Transactional
    public int revokeAllForOwner(Long userId, MailboxRef mailbox, String reason) {
        requireOwnedMailbox(userId, mailbox);
        return revokeAllForMailbox(mailbox, reason);
    }

    /**
     * Integration entry used by native mailbox deletion or operators. It deliberately
     * does not require a session owner because the caller has already authenticated
     * through the internal token.
     */
    @Transactional
    public int revokeAllForMailbox(MailboxRef mailbox, String reason) {
        return keyMapper.revokeAll(
                mailbox.type(),
                mailbox.id(),
                LocalDateTime.now(),
                reason == null || reason.isBlank() ? "mailbox revoked" : reason.trim()
        );
    }

    @Override
    public AgentKeyVerification verify(String rawKey) {
        if (rawKey == null || rawKey.isBlank() || !rawKey.startsWith(RAW_PREFIX)) {
            return AgentKeyVerification.invalid("INVALID_KEY_FORMAT", null);
        }
        AgentApiKey key = keyMapper.findByHash(hash(rawKey));
        if (key == null) {
            return AgentKeyVerification.invalid("KEY_NOT_FOUND", null);
        }
        return verifyKey(key);
    }

    /** A04 审批执行前按内部 Key ID 重查，不依赖原始 Key。 */
    public AgentKeyVerification verifyById(Long keyId) {
        if (keyId == null) {
            return AgentKeyVerification.invalid("KEY_NOT_FOUND", null);
        }
        AgentApiKey key = keyMapper.selectById(keyId);
        if (key == null) {
            return AgentKeyVerification.invalid("KEY_NOT_FOUND", null);
        }
        return verifyKey(key);
    }

    private AgentKeyVerification verifyKey(AgentApiKey key) {
        MailboxIdentity identity = mailboxDirectory.find(MailboxRef.of(key.getMailboxType(), key.getMailboxId()))
                .orElse(null);
        AgentKeyContext context = toContext(key, identity);
        if (!"ACTIVE".equals(key.getStatus())) {
            return AgentKeyVerification.invalid("KEY_REVOKED", context);
        }
        if (identity == null) {
            return AgentKeyVerification.invalid("MAILBOX_NOT_FOUND", context);
        }
        if (!key.getUserId().equals(identity.ownerUserId())) {
            return AgentKeyVerification.invalid("MAILBOX_OWNER_MISMATCH", context);
        }
        return AgentKeyVerification.valid(context);
    }

    @Transactional
    public void touch(Long keyId) {
        // Only the timestamp column is written so a concurrent revoke cannot be
        // overwritten by a stale entity update.
        keyMapper.touch(keyId, LocalDateTime.now());
    }

    public String prefixOf(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            return null;
        }
        // Never echo a short/malformed candidate in full into audit or logs.
        if (!rawKey.startsWith(RAW_PREFIX) || rawKey.length() < PREFIX_LENGTH) {
            return "invalid";
        }
        return rawKey.substring(0, PREFIX_LENGTH);
    }

    public AgentKeyResponse describe(AgentKeyContext context) {
        return describe(context, context.active());
    }

    /**
     * Approval-facing view. Invalid verification states must not advertise derived
     * send/read capabilities even when the stored permission columns are permissive.
     */
    public AgentKeyResponse describe(AgentKeyContext context, boolean valid) {
        boolean allowed = valid && context.active();
        return new AgentKeyResponse(
                context.keyId(),
                context.keyPrefix(),
                context.name(),
                new AgentMailboxView(
                        context.mailbox().type(),
                        context.mailbox().id(),
                        context.mailboxAddress(),
                        context.mailboxProvider()
                ),
                new AgentKeyPermissionsView(
                        allowed && context.readAllowed(),
                        context.sendPolicy().name(),
                        allowed && context.canSendDirectly(),
                        allowed && context.requiresApproval()
                ),
                context.status(),
                context.createdAt(),
                context.lastUsedAt(),
                context.revokedAt(),
                context.revokedReason(),
                botViewFor(context.keyId())
        );
    }

    private MailboxIdentity requireOwnedMailbox(Long userId, MailboxRef mailbox) {
        return mailboxDirectory.findOwned(userId, mailbox)
                .orElseThrow(() -> new BusinessException(404, "邮箱不存在或无权管理"));
    }

    private String generateRawKey() {
        byte[] bytes = new byte[RAW_BYTES];
        random.nextBytes(bytes);
        return RAW_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String hash(String rawKey) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawKey.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private AgentKeyResponse toResponse(AgentApiKey key, MailboxIdentity identity, AgentKeyBotView bot) {
        SendPolicy policy = SendPolicy.parse(key.getSendPolicy());
        boolean active = "ACTIVE".equals(key.getStatus());
        return new AgentKeyResponse(
                key.getId(),
                key.getKeyPrefix(),
                key.getName(),
                new AgentMailboxView(
                        key.getMailboxType(),
                        key.getMailboxId(),
                        identity == null ? null : identity.address(),
                        identity == null ? null : identity.provider()
                ),
                new AgentKeyPermissionsView(
                        Boolean.TRUE.equals(key.getReadAllowed()),
                        policy.name().toUpperCase(Locale.ROOT),
                        active && policy.canSendDirectly(),
                        active && policy.requiresApproval()
                ),
                key.getStatus(),
                key.getCreatedAt(),
                key.getLastUsedAt(),
                key.getRevokedAt(),
                key.getRevokedReason(),
                bot
        );
    }

    private BotSummary requestedBot(String rawBotId) {
        if (rawBotId == null || rawBotId.isBlank()) {
            return null;
        }
        return botCatalog.require(rawBotId.trim());
    }

    private AgentKeyBotView botViewFor(Long keyId) {
        if (keyId == null) {
            return null;
        }
        AgentKeyBotBinding binding = bindingMapper.findByKeyId(keyId);
        return binding == null ? null : botView(botCatalog.find(binding.getBotId()).orElse(null));
    }

    private Map<Long, AgentKeyBotView> botViewsFor(List<Long> keyIds) {
        if (keyIds == null || keyIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, AgentKeyBotView> views = new HashMap<>();
        for (AgentKeyBotBinding binding : bindingMapper.listByKeyIds(keyIds)) {
            BotSummary bot = botCatalog.find(binding.getBotId()).orElse(null);
            if (bot != null) {
                views.put(binding.getKeyId(), botView(bot));
            }
        }
        return views;
    }

    private AgentKeyBotView botView(BotSummary bot) {
        return bot == null ? null : new AgentKeyBotView(bot.id(), bot.name());
    }

    private AgentKeyContext toContext(AgentApiKey key, MailboxIdentity identity) {
        return new AgentKeyContext(
                key.getId(),
                key.getUserId(),
                key.getName(),
                key.getKeyPrefix(),
                MailboxRef.of(key.getMailboxType(), key.getMailboxId()),
                identity == null ? null : identity.address(),
                identity == null ? null : identity.provider(),
                Boolean.TRUE.equals(key.getReadAllowed()),
                SendPolicy.parse(key.getSendPolicy()),
                key.getStatus(),
                key.getCreatedAt(),
                key.getLastUsedAt(),
                key.getRevokedAt(),
                key.getRevokedReason()
        );
    }
}
