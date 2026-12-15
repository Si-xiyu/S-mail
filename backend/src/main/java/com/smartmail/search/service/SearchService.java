package com.smartmail.search.service;

import com.smartmail.common.response.PageResponse;
import com.smartmail.common.security.UserContext;
import com.smartmail.mailbox.mapper.MailboxItemMapper;
import com.smartmail.search.dto.SearchResultResponse;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class SearchService {

    private final MailboxItemMapper mailboxItemMapper;

    public SearchService(MailboxItemMapper mailboxItemMapper) {
        this.mailboxItemMapper = mailboxItemMapper;
    }

    public PageResponse<SearchResultResponse> search(
            String keyword, String folder, Long categoryId, Boolean starred, long page, long pageSize) {
        return search(keyword, folder, categoryId, starred, null, null, null, null, page, pageSize);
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
        return search(keyword, folder, categoryId, starred, sender, read, dateFrom, dateTo, page, pageSize, null);
    }

    public PageResponse<SearchResultResponse> search(
            String keyword, String folder, Long categoryId, Boolean starred, String sender,
            Boolean read, LocalDate dateFrom, LocalDate dateTo, long page, long pageSize, Long accountId) {
        Long userId = UserContext.requireUserId();
        String trimmedKeyword = keyword == null ? "" : keyword.trim();
        String normalizedFolder = normalizeFolder(folder);
        long safePage = Math.max(page, 1);
        long safeSize = Math.min(Math.max(pageSize, 1), 50);
        long offset = (safePage - 1) * safeSize;

        boolean useLegacyQuery = accountId == null && sender == null && read == null && dateFrom == null && dateTo == null
                && !trimmedKeyword.isEmpty();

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
            rows = mailboxItemMapper.searchAdvanced(
                    userId, likeKeyword, normalizedFolder, categoryId, starred, likeSender, read, fromDt, toDt, accountId, safeSize, offset);
            total = mailboxItemMapper.countAdvanced(
                    userId, likeKeyword, normalizedFolder, categoryId, starred, likeSender, read, fromDt, toDt, accountId);
        }

        List<SearchResultResponse> records = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            records.add(new SearchResultResponse(
                    toLong(column(row, "ID")),
                    toLong(column(row, "MAIL_ID")),
                    (String) column(row, "SENDER_EMAIL"),
                    (String) column(row, "SUBJECT"),
                    snippet((String) column(row, "CONTENT_TEXT"), trimmedKeyword),
                    (String) column(row, "FOLDER"),
                    toBoolean(column(row, "READ_FLAG")),
                    toBoolean(column(row, "STAR_FLAG")),
                    (String) column(row, "PRIORITY"),
                    toBoolean(column(row, "HAS_ATTACHMENT")),
                    toLocalDateTime(column(row, "RECEIVED_AT")),
                    toLong(column(row, "ACCOUNT_ID")),
                    (String) column(row, "ACCOUNT_EMAIL")
            ));
        }
        return new PageResponse<>(records, total, safePage, safeSize);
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
        // SQLite 的 TEXT 时间列经 JdbcTemplate 读取时是 String，按 ISO/空格两种格式兜底解析。
        if (val instanceof CharSequence text) {
            String normalized = text.toString().trim().replace(' ', 'T');
            try {
                return LocalDateTime.parse(normalized);
            } catch (java.time.format.DateTimeParseException ignored) {
                return null;
            }
        }
        return null;
    }
}
