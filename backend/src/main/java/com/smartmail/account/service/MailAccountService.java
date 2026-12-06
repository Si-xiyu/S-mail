package com.smartmail.account.service;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.smartmail.account.dto.DisconnectAccountResponse;
import com.smartmail.account.dto.MailAccountResponse;
import com.smartmail.account.dto.ProviderDescriptorResponse;
import com.smartmail.account.dto.ProvisionSmartMailAccountRequest;
import com.smartmail.account.dto.SyncAccountResponse;
import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.ai.mapper.MailAiResultMapper;
import com.smartmail.analysis.mapper.AiAnalysisTaskMapper;
import com.smartmail.category.entity.MailCategoryAssignment;
import com.smartmail.category.mapper.MailCategoryAssignmentMapper;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.security.UserContext;
import com.smartmail.common.util.JsonUtil;
import com.smartmail.mail.entity.MailRecipient;
import com.smartmail.mail.mapper.MailMessageMapper;
import com.smartmail.mail.mapper.MailRecipientMapper;
import com.smartmail.mailbox.entity.MailboxItem;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.provider.MailProvider;
import com.smartmail.provider.MailProviderRegistry;
import com.smartmail.provider.MailProviderType;
import com.smartmail.provider.ProviderCapabilities;
import com.smartmail.provider.model.AccountRef;
import com.smartmail.provider.model.SyncCursor;
import com.smartmail.provider.model.SyncResult;
import com.smartmail.user.entity.SysUser;
import com.smartmail.user.mapper.SysUserMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class MailAccountService {

    private static final Pattern PREFIX_PATTERN =
            Pattern.compile("^[a-z0-9](?:[a-z0-9._-]{0,62}[a-z0-9])?$");

    private final MailAccountMapper mailAccountMapper;
    private final SysUserMapper userMapper;
    private final MailboxItemMapper mailboxMapper;
    private final MailMessageMapper mailMapper;
    private final MailRecipientMapper recipientMapper;
    private final MailAiResultMapper aiResultMapper;
    private final AiAnalysisTaskMapper analysisTaskMapper;
    private final MailCategoryAssignmentMapper assignmentMapper;
    private final CredentialCryptoService credentialCryptoService;
    private final MailProviderRegistry providerRegistry;
    private final String mailDomain;
    private final boolean selfProvisionEnabled;
    private final String inviteCode;
    private final int maxAccountsPerUser;

    @Autowired
    public MailAccountService(
            MailAccountMapper mailAccountMapper,
            SysUserMapper userMapper,
            MailboxItemMapper mailboxMapper,
            MailMessageMapper mailMapper,
            MailRecipientMapper recipientMapper,
            MailAiResultMapper aiResultMapper,
            AiAnalysisTaskMapper analysisTaskMapper,
            MailCategoryAssignmentMapper assignmentMapper,
            CredentialCryptoService credentialCryptoService,
            MailProviderRegistry providerRegistry,
            @Value("${smartmail.mail.domain:smartmail.local}") String mailDomain,
            @Value("${smartmail.mail.self-provision-enabled:true}") boolean selfProvisionEnabled,
            @Value("${smartmail.mail.invite-code:}") String inviteCode,
            @Value("${smartmail.mail.max-accounts-per-user:10}") int maxAccountsPerUser
    ) {
        this.mailAccountMapper = mailAccountMapper;
        this.userMapper = userMapper;
        this.mailboxMapper = mailboxMapper;
        this.mailMapper = mailMapper;
        this.recipientMapper = recipientMapper;
        this.aiResultMapper = aiResultMapper;
        this.analysisTaskMapper = analysisTaskMapper;
        this.assignmentMapper = assignmentMapper;
        this.credentialCryptoService = credentialCryptoService;
        this.providerRegistry = providerRegistry;
        this.mailDomain = normalizeDomain(mailDomain);
        this.selfProvisionEnabled = selfProvisionEnabled;
        this.inviteCode = inviteCode == null ? "" : inviteCode.trim();
        this.maxAccountsPerUser = Math.max(maxAccountsPerUser, 1);
    }

    public List<MailAccountResponse> listForCurrentUser() {
        Long userId = UserContext.requireUserId();
        SysUser user = requireUser(userId);
        Long defaultAccountId = user.getDefaultAccountId();
        return mailAccountMapper.listByUser(userId).stream()
                .map(account -> toResponse(account, Objects.equals(account.getId(), defaultAccountId)))
                .toList();
    }

    public List<ProviderDescriptorResponse> listProviderDescriptors() {
        return providerRegistry.listAll().stream()
                .map(provider -> new ProviderDescriptorResponse(
                        provider.getProviderType().name(),
                        provider.getCapabilities(),
                        provider.getProviderType() == MailProviderType.SMARTMAIL ? mailDomain : null
                ))
                .toList();
    }

    @Transactional
    public MailAccountResponse provisionSmartMailAccount(ProvisionSmartMailAccountRequest request) {
        Long userId = UserContext.requireUserId();
        if (!selfProvisionEnabled) {
            throw new BusinessException(403, "当前实例已关闭自有域名邮箱自助开通");
        }
        if (!inviteCode.isBlank()) {
            String supplied = request.inviteCode() == null ? "" : request.inviteCode().trim();
            if (!inviteCode.equals(supplied)) {
                throw new BusinessException(403, "开通邀请码无效");
            }
        }
        String rawPrefix = request.prefix() == null ? "" : request.prefix().trim().toLowerCase(Locale.ROOT);
        if (rawPrefix.contains("@")) {
            rawPrefix = rawPrefix.substring(0, rawPrefix.indexOf('@'));
        }
        if (rawPrefix.length() < 2 || !PREFIX_PATTERN.matcher(rawPrefix).matches()) {
            throw new BusinessException(400, "邮箱前缀格式不正确（仅允许 2-64 位字母、数字、点、下划线或短横线）");
        }
        long activeCount = mailAccountMapper.countActiveByUser(userId);
        if (activeCount >= maxAccountsPerUser) {
            throw new BusinessException(400, "单个用户最多绑定 " + maxAccountsPerUser + " 个活跃邮箱账户");
        }

        String fullEmail = rawPrefix + "@" + mailDomain;
        if (mailAccountMapper.countSmartMailByEmail(fullEmail) > 0) {
            throw new BusinessException(400, "该自有邮箱地址已被占用: " + fullEmail);
        }

        String displayName = request.displayName() != null && !request.displayName().isBlank()
                ? request.displayName().trim()
                : rawPrefix;
        MailAccount created = insertSmartMailAccount(userId, fullEmail, displayName, false);
        SysUser user = requireUser(userId);
        boolean isDefault = Objects.equals(user.getDefaultAccountId(), created.getId());
        return toResponse(created, isDefault);
    }

    @Transactional
    public MailAccount createSeedAccount(Long userId, String emailAddress, String displayName, boolean makeDefault) {
        return insertSmartMailAccount(userId, emailAddress.trim().toLowerCase(Locale.ROOT), displayName, makeDefault);
    }

    @Transactional
    public MailAccountResponse setDefaultAccount(Long accountId) {
        Long userId = UserContext.requireUserId();
        MailAccount account = requireOwnedAccount(userId, accountId);
        if (!"ACTIVE".equals(account.getStatus())) {
            throw new BusinessException(400, "已断开连接的邮箱不能设为默认发件账户");
        }
        userMapper.updateDefaultAccountId(userId, accountId, LocalDateTime.now());
        return toResponse(account, true);
    }

    @Transactional
    public DisconnectAccountResponse disconnectAccount(Long accountId, boolean purgeData) {
        Long userId = UserContext.requireUserId();
        MailAccount account = requireOwnedAccount(userId, accountId);
        SysUser user = requireUser(userId);
        LocalDateTime now = LocalDateTime.now();

        account.setCredentialsEncrypted(credentialCryptoService.encrypt(null));
        account.setSyncCursor(null);
        account.setStatus("DISCONNECTED");
        account.setSyncStatus("IDLE");
        account.setLastError(null);
        account.setUpdatedAt(now);
        mailAccountMapper.updateById(account);

        Long newDefaultId = user.getDefaultAccountId();
        if (Objects.equals(user.getDefaultAccountId(), accountId)) {
            newDefaultId = mailAccountMapper.listActiveByUser(userId).stream()
                    .map(MailAccount::getId)
                    .filter(id -> !Objects.equals(id, accountId))
                    .findFirst()
                    .orElse(null);
            userMapper.updateDefaultAccountId(userId, newDefaultId, now);
        }

        long purgedItems = 0;
        if (purgeData) {
            List<MailboxItem> accountItems = mailboxMapper.listAllByUserAndAccount(userId, accountId);
            List<Long> itemIds = accountItems.stream().map(MailboxItem::getId).distinct().toList();
            List<Long> mailIds = accountItems.stream().map(MailboxItem::getMailId).distinct().toList();

            analysisTaskMapper.deleteByUserAndAccount(userId, accountId);
            if (!itemIds.isEmpty()) {
                analysisTaskMapper.deleteByUserAndItemIds(userId, itemIds);
            }
            aiResultMapper.deleteByUserAndAccount(userId, accountId);
            if (!mailIds.isEmpty()) {
                aiResultMapper.deleteByUserAndMailIds(userId, mailIds);
            }
            purgedItems = mailboxMapper.deleteByUserAndAccount(userId, accountId);

            for (Long mailId : mailIds) {
                if (assignmentMapper != null && mailboxMapper.findVisibleByUserAndMail(userId, mailId) == null) {
                    assignmentMapper.delete(new QueryWrapper<MailCategoryAssignment>()
                            .eq("user_id", userId)
                            .eq("mail_id", mailId));
                }
                if (mailboxMapper.countByMailId(mailId) == 0) {
                    recipientMapper.delete(new QueryWrapper<MailRecipient>().eq("mail_id", mailId));
                    mailMapper.deleteById(mailId);
                }
            }
            mailAccountMapper.deleteById(accountId);
        }

        return new DisconnectAccountResponse(
                accountId,
                purgeData ? "PURGED" : "DISCONNECTED",
                purgeData,
                purgedItems,
                newDefaultId
        );
    }

    @Transactional
    public SyncAccountResponse syncAccount(Long accountId) {
        Long userId = UserContext.requireUserId();
        MailAccount account = requireOwnedAccount(userId, accountId);
        if (!"ACTIVE".equals(account.getStatus())) {
            throw new BusinessException(400, "邮箱已断开连接，请先重新授权或启用后再同步");
        }
        MailProvider provider = providerRegistry.getRequired(account.getProviderType());
        SyncResult result = provider.sync(toAccountRef(account), new SyncCursor(account.getSyncCursor()));
        LocalDateTime now = result.syncedAt() != null ? result.syncedAt() : LocalDateTime.now();
        account.setSyncCursor(result.nextCursor());
        account.setSyncStatus(result.status());
        account.setLastSyncedAt(now);
        account.setLastError(null);
        account.setUpdatedAt(now);
        mailAccountMapper.updateById(account);
        return new SyncAccountResponse(
                account.getId(),
                account.getStatus(),
                account.getSyncStatus(),
                result.fetchedCount(),
                result.message(),
                now
        );
    }

    public MailAccount resolveSendingAccount(Long userId, Long requestedAccountId) {
        if (requestedAccountId != null) {
            MailAccount requested = requireOwnedAccount(userId, requestedAccountId);
            if (!"ACTIVE".equals(requested.getStatus())) {
                throw new BusinessException(400, "所选发件邮箱已断开连接，无法发送邮件");
            }
            return requested;
        }
        SysUser user = requireUser(userId);
        if (user.getDefaultAccountId() != null) {
            MailAccount def = mailAccountMapper.findByIdAndUser(user.getDefaultAccountId(), userId);
            if (def != null && "ACTIVE".equals(def.getStatus())) {
                return def;
            }
        }
        return mailAccountMapper.listActiveByUser(userId).stream()
                .findFirst()
                .orElseThrow(() -> new BusinessException(400, "当前没有可用的发件邮箱，请先在设置中开通或绑定邮箱账户"));
    }

    public MailAccount requireOwnedAccount(Long userId, Long accountId) {
        MailAccount account = mailAccountMapper.findByIdAndUser(accountId, userId);
        if (account == null) {
            throw new BusinessException(404, "邮箱账户不存在或无权访问");
        }
        return account;
    }

    public AccountRef toAccountRef(MailAccount account) {
        return new AccountRef(
                account.getId(),
                account.getUserId(),
                MailProviderType.fromString(account.getProviderType()),
                account.getProviderAccountId(),
                account.getEmailAddress(),
                account.getDisplayName()
        );
    }

    public String getMailDomain() {
        return mailDomain;
    }

    public boolean isSelfProvisionEnabled() {
        return selfProvisionEnabled;
    }

    private MailAccount insertSmartMailAccount(Long userId, String emailAddress, String displayName, boolean makeDefault) {
        SysUser user = requireUser(userId);
        LocalDateTime now = LocalDateTime.now();
        ProviderCapabilities capabilities = providerRegistry.getRequired(MailProviderType.SMARTMAIL).getCapabilities();

        MailAccount account = new MailAccount();
        account.setUserId(userId);
        account.setProviderType(MailProviderType.SMARTMAIL.name());
        account.setProviderAccountId("sm_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        account.setEmailAddress(emailAddress);
        account.setDisplayName(displayName);
        account.setStatus("ACTIVE");
        account.setSyncStatus("IDLE");
        account.setCapabilitiesJson(JsonUtil.toJson(capabilities));
        account.setCreatedAt(now);
        account.setUpdatedAt(now);
        mailAccountMapper.insert(account);

        if (makeDefault || user.getDefaultAccountId() == null) {
            userMapper.updateDefaultAccountId(userId, account.getId(), now);
        }
        return account;
    }

    private MailAccountResponse toResponse(MailAccount account, boolean isDefault) {
        ProviderCapabilities capabilities = providerRegistry.getRequired(account.getProviderType()).getCapabilities();
        long unreadCount = mailboxMapper.countUnreadByAccount(account.getUserId(), account.getId());
        return new MailAccountResponse(
                account.getId(),
                account.getProviderType(),
                account.getProviderAccountId(),
                account.getEmailAddress(),
                account.getDisplayName(),
                account.getStatus(),
                account.getSyncStatus(),
                account.getLastSyncedAt(),
                account.getLastError(),
                isDefault,
                unreadCount,
                capabilities,
                account.getCreatedAt()
        );
    }

    private SysUser requireUser(Long userId) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BusinessException(404, "用户不存在");
        }
        return user;
    }

    private static String normalizeDomain(String domain) {
        String value = domain == null || domain.isBlank() ? "smartmail.local" : domain.trim().toLowerCase(Locale.ROOT);
        return value.startsWith("@") ? value.substring(1) : value;
    }
}
