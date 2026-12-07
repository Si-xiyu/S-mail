package com.smartmail.search.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Stateless BM25 ranker supporting both Latin tokens and CJK unigrams/bigrams.
 */
public final class MailSearchRanker {

    private static final double K1 = 1.5;
    private static final double B = 0.75;

    private MailSearchRanker() {
    }

    public record SearchCandidate(
            Long id,
            String subject,
            String senderEmail,
            String categoriesText,
            String contentText,
            LocalDateTime receivedAt
    ) {
    }

    public record RankedScore(
            Long id,
            double score,
            List<String> matchedTerms,
            String snippet
    ) {
    }

    public static List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String lower = text.toLowerCase(Locale.ROOT);
        List<String> tokens = new ArrayList<>();
        StringBuilder latin = new StringBuilder();
        StringBuilder cjkRun = new StringBuilder();

        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if (isCjk(ch)) {
                flushLatin(latin, tokens);
                cjkRun.append(ch);
            } else if (Character.isLetterOrDigit(ch) || ch == '@' || ch == '.' || ch == '_' || ch == '-') {
                flushCjk(cjkRun, tokens);
                latin.append(ch);
            } else {
                flushLatin(latin, tokens);
                flushCjk(cjkRun, tokens);
            }
        }
        flushLatin(latin, tokens);
        flushCjk(cjkRun, tokens);
        return tokens;
    }

    public static Map<Long, RankedScore> scoreCandidates(
            String query,
            List<SearchCandidate> candidates,
            int snippetLength
    ) {
        Map<Long, RankedScore> scores = new HashMap<>();
        if (candidates == null || candidates.isEmpty()) {
            return scores;
        }
        List<String> queryTerms = new ArrayList<>(new LinkedHashSet<>(tokenize(query)));
        if (queryTerms.isEmpty()) {
            for (SearchCandidate c : candidates) {
                scores.put(c.id(), new RankedScore(c.id(), 1.0, List.of(),
                        extractBestSnippet(c.contentText(), List.of(), snippetLength)));
            }
            return scores;
        }

        int n = candidates.size();
        List<DocProfile> profiles = new ArrayList<>(n);
        double totalWeightedLen = 0.0;
        Map<String, Integer> docFreq = new HashMap<>();

        for (SearchCandidate c : candidates) {
            Map<String, Double> tfMap = new HashMap<>();
            double len = 0.0;
            len += accumulateField(tokenize(c.subject()), 3.0, tfMap);
            len += accumulateField(tokenize(c.senderEmail()), 2.0, tfMap);
            len += accumulateField(tokenize(c.categoriesText()), 1.5, tfMap);
            len += accumulateField(tokenize(c.contentText()), 1.0, tfMap);
            totalWeightedLen += Math.max(1.0, len);
            profiles.add(new DocProfile(c, tfMap, Math.max(1.0, len)));
            for (String qt : queryTerms) {
                if (tfMap.containsKey(qt)) {
                    docFreq.merge(qt, 1, Integer::sum);
                }
            }
        }

        double avgdl = Math.max(1.0, totalWeightedLen / n);
        for (DocProfile p : profiles) {
            double totalScore = 0.0;
            Set<String> matched = new LinkedHashSet<>();
            for (String qt : queryTerms) {
                double tf = p.tf().getOrDefault(qt, 0.0);
                if (tf <= 0.0) {
                    continue;
                }
                matched.add(qt);
                int df = docFreq.getOrDefault(qt, 0);
                double idf = Math.log(1.0 + (n - df + 0.5) / (df + 0.5));
                double denom = tf + K1 * (1.0 - B + B * (p.docLen() / avgdl));
                totalScore += idf * ((tf * (K1 + 1.0)) / Math.max(0.0001, denom));
            }
            if (totalScore == 0.0 && query != null && !query.isBlank()) {
                String qLower = query.trim().toLowerCase(Locale.ROOT);
                if (containsIgnoreCase(p.candidate().subject(), qLower)
                        || containsIgnoreCase(p.candidate().senderEmail(), qLower)
                        || containsIgnoreCase(p.candidate().contentText(), qLower)) {
                    totalScore = 0.25;
                    matched.add(qLower);
                }
            }
            List<String> matchedList = List.copyOf(matched);
            String snip = extractBestSnippet(p.candidate().contentText(), matchedList, snippetLength);
            scores.put(p.candidate().id(), new RankedScore(p.candidate().id(), totalScore, matchedList, snip));
        }
        return scores;
    }

    public static String extractBestSnippet(String contentText, List<String> matchedTerms, int maxLen) {
        if (contentText == null || contentText.isBlank()) {
            return "";
        }
        String normalized = contentText.replaceAll("\\s+", " ").trim();
        if (normalized.length() <= maxLen) {
            return normalized;
        }
        String lower = normalized.toLowerCase(Locale.ROOT);
        int hitIdx = -1;
        if (matchedTerms != null) {
            for (String term : matchedTerms) {
                if (term == null || term.isBlank()) continue;
                int idx = lower.indexOf(term.toLowerCase(Locale.ROOT));
                if (idx >= 0 && (hitIdx < 0 || idx < hitIdx)) {
                    hitIdx = idx;
                }
            }
        }
        if (hitIdx < 0) {
            return normalized.substring(0, maxLen) + "...";
        }
        int start = Math.max(0, hitIdx - Math.min(50, maxLen / 3));
        int end = Math.min(normalized.length(), start + maxLen);
        if (end == normalized.length()) {
            start = Math.max(0, end - maxLen);
        }
        String piece = normalized.substring(start, end);
        if (start > 0) piece = "..." + piece;
        if (end < normalized.length()) piece = piece + "...";
        return piece;
    }

    private static double accumulateField(List<String> tokens, double weight, Map<String, Double> tfMap) {
        for (String tok : tokens) {
            tfMap.merge(tok, weight, Double::sum);
        }
        return tokens.size() * weight;
    }

    private static void flushLatin(StringBuilder sb, List<String> out) {
        if (sb.length() > 0) {
            String token = sb.toString();
            // strip leading/trailing dots or hyphens from email/word boundaries
            int start = 0;
            int end = token.length();
            while (start < end && (token.charAt(start) == '.' || token.charAt(start) == '-')) start++;
            while (end > start && (token.charAt(end - 1) == '.' || token.charAt(end - 1) == '-')) end--;
            if (end > start) {
                out.add(token.substring(start, end));
            }
            sb.setLength(0);
        }
    }

    private static void flushCjk(StringBuilder sb, List<String> out) {
        int len = sb.length();
        if (len == 0) return;
        for (int i = 0; i < len; i++) {
            out.add(String.valueOf(sb.charAt(i)));
            if (i + 1 < len) {
                out.add(sb.substring(i, i + 2));
            }
        }
        sb.setLength(0);
    }

    private static boolean isCjk(char ch) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(ch);
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A
                || block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS;
    }

    private static boolean containsIgnoreCase(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
    }

    private record DocProfile(SearchCandidate candidate, Map<String, Double> tf, double docLen) {
    }
}
