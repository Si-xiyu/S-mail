package com.smartmail.search.service;

import com.smartmail.account.entity.MailAccount;
import com.smartmail.account.mapper.MailAccountMapper;
import com.smartmail.common.exception.BusinessException;
import com.smartmail.common.response.PageResponse;
import com.smartmail.common.security.UserContext;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.search.dto.SearchResultResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class SearchService {

    private final MailboxItemMapper mailboxItemMapper;
    private final MailAccountMapper mailAccountMapper;

    public SearchService(MailboxItemMapper mailboxItemMapper) {
        this(mailboxItemMapper, null);
    }

    @Autowired
    public SearchService(MailboxItemMapper mailboxItemMapper, MailAccountMapper mailAccountMapper) {
        this.mailboxItemMapper = mailboxItemMapper;
        this.mailAccountMapper = mailAccountMapper;
    }

    public PageResponse<SearchResultResponse> search(
            String keyword, String folder, Long categoryId, Boolean starred, long page, long pageSize) {
        return search(keyword, folder, categoryId, starred, null, null, null, null, null, page, pageSize);
    }

    public PageResponse<SearchResultResponse> search(
            String keyword,
            String folder,
            Long categoryId,
            Boolean starred,
            String sender,
            Boolean read,
            LocalDate dateFrom,
            LocalDate dateTo,
            long page,
            long pageSize) {
        return search(keyword, folder, categoryId, starred, sender, read, dateFrom, dateTo, null, page, pageSize);
    }

    public PageResponse<SearchResultResponse> search(
            String keyword,
            String folder,
            Long categoryId,
            Boolean starred,
            String sender,
            Boolean read,
            LocalDate dateFrom,
            LocalDate dateTo,
            Long accountId,
            long page,
            long pageSize) {
        Long userId = UserContext.requireUserId();
        if (accountId != null && mailAccountMapper != null
                && mailAccountMapper.findByIdAndUser(accountId, userId) == null) {
            throw new BusinessException(404, "邮箱账户不存在或无权访问");
        }
        String trimmedKeyword = keyword == null ? "" : keyword.trim();
        String normalizedFolder = normalizeFolder(folder);
        long safePage = Math.max(page, 1);
        long safeSize = Math.min(Math.max(pageSize, 1), 50);
        long offset = (safePage - 1) * safeSize;

        boolean useLegacyQuery = accountId == null && sender == null && read == null
                && dateFrom == null && dateTo == null && !trimmedKeyword.isEmpty();

        List<Map<String, Object>> rows;
        long total;
        if (useLegacyQuery) {
            String likeKeyword = "%" + trimmedKeyword + "%";
            rows = mailboxItemMapper.searchByKeyword(
                    userId, likeKeyword, normalizedFolder, categoryId, starred, safeSize, offset);
            total = mailboxItemMapper.countByKeyword(userId, likeKeyword,
                    normalizedFolder, categoryId, starred);
        } else {
            String likeKeyword = trimmedKeyword.isEmpty() ? null : "%" + trimmedKeyword + "%";
            String likeSender = sender == null || sender.isBlank() ? null : "%" + sender.trim() + "%";
            LocalDateTime fromDt = dateFrom == null ? null : dateFrom.atStartOfDay();
            LocalDateTime toDt = dateTo == null ? null : dateTo.plusDays(1).atStartOfDay();
            if (accountId != null) {
                rows = mailboxItemMapper.searchAdvancedByAccount(
                        userId, accountId, likeKeyword, normalizedFolder, categoryId, starred, likeSender, read, fromDt, toDt, safeSize, offset);
                total = mailboxItemMapper.countAdvancedByAccount(
                        userId, accountId, likeKeyword, normalizedFolder, categoryId, starred, likeSender, read, fromDt, toDt);
            } else {
                rows = mailboxItemMapper.searchAdvanced(
                        userId, likeKeyword, normalizedFolder, categoryId, starred, likeSender, read, fromDt, toDt, safeSize, offset);
                total = mailboxItemMapper.countAdvanced(
                        userId, likeKeyword, normalizedFolder, categoryId, starred, likeSender, read, fromDt, toDt);
            }
        }

        Map<Long, MailAccount> accountMap = loadAccountMap(userId);
        List<MailSearchRanker.SearchCandidate> candidates = new ArrayList<>();
        List<SearchResultResponse> records = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Long rowId = toLong(column(row, "ID"));
            String subject = (String) column(row, "SUBJECT");
            String senderEmail = (String) column(row, "SENDER_EMAIL");
            String contentText = (String) column(row, "CONTENT_TEXT");
            LocalDateTime receivedAt = toLocalDateTime(column(row, "RECEIVED_AT"));
            candidates.add(new MailSearchRanker.SearchCandidate(rowId, subject, senderEmail, null, contentText, receivedAt));
        }

        Map<Long, MailSearchRanker.RankedScore> bm25Scores = !trimmedKeyword.isEmpty() && rows.size() > 1
                ? MailSearchRanker.scoreCandidates(trimmedKeyword, candidates, 140)
                : Map.of();

        for (Map<String, Object> row : rows) {
            Long rowId = toLong(column(row, "ID"));
            Long rowAccountId = toLong(column(row, "ACCOUNT_ID"));
            MailAccount acc = rowAccountId != null ? accountMap.get(rowAccountId) : null;
            String accountEmail = acc != null ? acc.getEmailAddress() : null;
            String providerType = acc != null ? acc.getProviderType() : (String) column(row, "PROVIDER_TYPE");
            MailSearchRanker.RankedScore ranked = bm25Scores.get(rowId);
            String bestSnippet = ranked != null && !ranked.snippet().isBlank()
                    ? ranked.snippet()
                    : snippet((String) column(row, "CONTENT_TEXT"), trimmedKeyword);
            records.add(new SearchResultResponse(
                    rowId,
                    toLong(column(row, "MAIL_ID")),
                    (String) column(row, "SENDER_EMAIL"),
                    (String) column(row, "SUBJECT"),
                    bestSnippet,
                    (String) column(row, "FOLDER"),
                    toBoolean(column(row, "READ_FLAG")),
                    toBoolean(column(row, "STAR_FLAG")),
                    (String) column(row, "PRIORITY"),
                    toBoolean(column(row, "HAS_ATTACHMENT")),
                    toLocalDateTime(column(row, "RECEIVED_AT")),
                    rowAccountId,
                    accountEmail,
                    providerType
            ));
        }
        if (!bm25Scores.isEmpty()) {
            records.sort(Comparator.comparingDouble((SearchResultResponse r) -> {
                        MailSearchRanker.RankedScore s = bm25Scores.get(r.itemId());
                        return s != null ? s.score() : 0.0;
                    }).reversed()
                    .thenComparing(SearchResultResponse::receivedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        }
        return new PageResponse<>(records, total, safePage, safeSize);
    }

    private Map<Long, MailAccount> loadAccountMap(Long userId) {
        if (mailAccountMapper == null) {
            return Map.of();
        }
        List<MailAccount> accounts = mailAccountMapper.listByUser(userId);
        if (accounts == null || accounts.isEmpty()) {
            return Map.of();
        }
        Map<Long, MailAccount> map = new HashMap<>();
        for (MailAccount account : accounts) {
            map.put(account.getId(), account);
        }
        return map;
    }

    private String normalizeFolder(String folder) {
        return folder == null || folder.isBlank() ? null : folder.trim().toUpperCase(Locale.ROOT);
    }

    private String snippet(String body, String keyword) {
        if (body == null) return "";
        if (keyword == null || keyword.isBlank()) {
            return body.length() > 100 ? body.substring(0, 100) + "..." : body;
        }
        int idx = body.toLowerCase().indexOf(keyword.toLowerCase());
        if (idx < 0) {
            return body.length() > 100 ? body.substring(0, 100) + "..." : body;
        }
        int start = Math.max(0, idx - 40);
        int end = Math.min(body.length(), idx + keyword.length() + 40);
        String snip = body.substring(start, end);
        if (start > 0) snip = "..." + snip;
        if (end < body.length()) snip = snip + "...";
        return snip;
    }

    private Long toLong(Object val) {
        if (val == null) return null;
        if (val instanceof Long) return (Long) val;
        return ((Number) val).longValue();
    }

    private Object column(Map<String, Object> row, String name) {
        if (row.containsKey(name)) {
            return row.get(name);
        }
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private Boolean toBoolean(Object val) {
        if (val == null) return false;
        if (val instanceof Boolean) return (Boolean) val;
        return ((Number) val).intValue() != 0;
    }

    private LocalDateTime toLocalDateTime(Object val) {
        if (val == null) return null;
        if (val instanceof LocalDateTime) return (LocalDateTime) val;
        if (val instanceof java.sql.Timestamp) return ((java.sql.Timestamp) val).toLocalDateTime();
        return null;
    }
}
