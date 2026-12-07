"""Hybrid RAG query understanding, email chunking, and BM25 + Vector RRF ranker."""

from __future__ import annotations

import math
import re
from collections import Counter
from dataclasses import dataclass
from datetime import date, timedelta
from typing import Any

from app.llm.provider import LlmProvider

LATIN_TOKEN_RE = re.compile(r"[a-z0-9_@.-]+")
EMAIL_RE = re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")
FROM_CUE_RE = re.compile(r"(?:来自|发件人(?:为|是)?|from)\s*([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}|[A-Za-z0-9_.-]{2,32})", re.I)

STOP_PHRASES = (
    "帮我找一下", "帮我找", "帮我查一下", "帮我查", "搜索一下", "查找一下", "查一下",
    "搜索", "查找", "检索", "请问", "告诉我", "汇总", "总结", "看看", "有哪些", "有没有",
    "最近7天", "近7天", "最近30天", "近30天", "今天", "昨天", "本周", "本月", "最近",
    "收件箱", "已发送", "发件箱", "垃圾邮件", "垃圾箱", "归档",
    "qq邮箱", "qq", "本地邮箱", "smartmail", "关于", "的邮件", "邮件", "一下", "什么",
    "find", "search", "show me", "recent", "emails", "email", "mail", "mails", "about",
    "from", "in", "today", "yesterday", "this week", "inbox", "sent", "archive", "trash", "junk",
)


@dataclass
class SearchIntent:
    cleaned_query: str
    account_id: int | None = None
    folder: str | None = None
    sender: str | None = None
    date_from: str | None = None
    date_to: str | None = None

    def has_filters(self) -> bool:
        return any(
            val is not None
            for val in (self.account_id, self.folder, self.sender, self.date_from, self.date_to)
        )


def parse_search_intent(
    message: str,
    *,
    accounts: list[dict[str, Any]] | None = None,
    context: dict[str, Any] | None = None,
    today: date | None = None,
) -> SearchIntent:
    ctx = context or {}
    text = (message or "").strip()
    lower = text.lower()
    ref_day = today or date.today()

    # 1. Account resolution
    account_id: int | None = None
    explicit_acc = ctx.get("accountId") or ctx.get("account_id")
    if explicit_acc is not None and str(explicit_acc).strip().isdigit():
        account_id = int(str(explicit_acc).strip())
    elif accounts:
        for acc in accounts:
            email = str(acc.get("emailAddress") or "").strip().lower()
            name = str(acc.get("displayName") or "").strip().lower()
            if email and email in lower:
                account_id = _safe_int(acc.get("accountId"))
                break
            if name and len(name) >= 2 and name in lower:
                account_id = _safe_int(acc.get("accountId"))
                break
        if account_id is None:
            if "qq邮箱" in lower or re.search(r"(?<![a-z0-9])qq(?![a-z0-9])", lower):
                for acc in accounts:
                    email = str(acc.get("emailAddress") or "").lower()
                    if email.endswith("@qq.com") or acc.get("providerType") == "IMAP_SMTP":
                        account_id = _safe_int(acc.get("accountId"))
                        break
            elif "本地邮箱" in lower or "smartmail" in lower:
                for acc in accounts:
                    if acc.get("providerType") == "SMARTMAIL":
                        account_id = _safe_int(acc.get("accountId"))
                        break

    # 2. Folder resolution
    folder: str | None = ctx.get("folder")
    if not folder:
        if any(w in lower for w in ("已发送", "发件箱", "sent")):
            folder = "SENT"
        elif any(w in lower for w in ("垃圾邮件", "junk", "spam")):
            folder = "JUNK"
        elif any(w in lower for w in ("归档", "archive")):
            folder = "ARCHIVE"
        elif any(w in lower for w in ("垃圾箱", "废纸篓", "trash")):
            folder = "TRASH"
        elif any(w in lower for w in ("收件箱", "inbox")):
            folder = "INBOX"

    # 3. Sender extraction
    sender: str | None = ctx.get("sender")
    if not sender:
        email_match = EMAIL_RE.search(text)
        if email_match:
            matched_email = email_match.group(0).lower()
            own_emails = {str(a.get("emailAddress") or "").lower() for a in (accounts or [])}
            if matched_email not in own_emails:
                sender = matched_email
        if not sender:
            cue = FROM_CUE_RE.search(text)
            if cue:
                candidate = cue.group(1).strip()
                if candidate.lower() not in ("qq", "inbox", "sent", "smartmail", "me"):
                    sender = candidate

    # 4. Date range resolution
    date_from = ctx.get("dateFrom")
    date_to = ctx.get("dateTo")
    if not date_from and not date_to:
        if "昨天" in lower or "yesterday" in lower:
            yest = (ref_day - timedelta(days=1)).isoformat()
            date_from, date_to = yest, yest
        elif "今天" in lower or "today" in lower:
            t_str = ref_day.isoformat()
            date_from, date_to = t_str, t_str
        elif any(w in lower for w in ("最近7天", "近7天", "本周", "this week", "recent 7")):
            date_from = (ref_day - timedelta(days=6)).isoformat()
            date_to = ref_day.isoformat()
        elif any(w in lower for w in ("最近30天", "近30天", "本月", "this month")):
            date_from = (ref_day - timedelta(days=29)).isoformat()
            date_to = ref_day.isoformat()

    # 5. Cleaned keyword extraction
    cleaned = lower
    if sender:
        cleaned = cleaned.replace(sender.lower(), " ")
    for phrase in STOP_PHRASES:
        cleaned = cleaned.replace(phrase, " ")
    cleaned = re.sub(r"[？?！!。，,：:“”\"'（）()【】\[\]]+", " ", cleaned)
    tokens = [tok for tok in cleaned.split() if len(tok) >= 1]
    cleaned_query = " ".join(tokens).strip()
    if not cleaned_query and not any(
        val is not None for val in (account_id, folder, sender, date_from, date_to)
    ):
        cleaned_query = text

    return SearchIntent(
        cleaned_query=cleaned_query,
        account_id=account_id,
        folder=folder,
        sender=sender,
        date_from=date_from,
        date_to=date_to,
    )


def tokenize_text(text: str) -> list[str]:
    """Tokenize mixed English/numbers and CJK unigrams+bigrams."""
    if not text:
        return []
    lower = text.lower()
    tokens: list[str] = []
    pos = 0
    n = len(lower)
    while pos < n:
        ch = lower[pos]
        if _is_cjk(ch):
            end = pos + 1
            while end < n and _is_cjk(lower[end]):
                end += 1
            run = lower[pos:end]
            for idx, c in enumerate(run):
                tokens.append(c)
                if idx + 1 < len(run):
                    tokens.append(run[idx : idx + 2])
            pos = end
        elif ch.isalnum() or ch in "@._-":
            m = LATIN_TOKEN_RE.match(lower, pos)
            if m:
                tok = m.group(0).strip(".-")
                if tok:
                    tokens.append(tok)
                pos = m.end()
            else:
                pos += 1
        else:
            pos += 1
    return tokens


def chunk_email(
    record: dict[str, Any],
    *,
    chunk_size: int = 300,
    overlap: int = 60,
) -> list[dict[str, Any]]:
    body = str(
        record.get("contentExcerpt")
        or record.get("snippet")
        or record.get("preview")
        or ""
    ).strip()
    subject = str(record.get("subject") or "").strip()
    sender = str(record.get("senderEmail") or "").strip()

    base = {
        "mailItemId": record.get("mailItemId") or record.get("itemId"),
        "mailId": record.get("mailId"),
        "accountId": record.get("accountId"),
        "accountEmail": record.get("accountEmail"),
        "providerType": record.get("providerType"),
        "folder": record.get("folder"),
        "senderEmail": sender,
        "subject": subject,
        "title": subject,
        "receivedAt": record.get("receivedAt"),
        "source": record.get("source", "BACKEND"),
    }
    if not body or len(body) <= chunk_size:
        return [{**base, "chunkText": body or subject, "textForRank": f"{subject} {sender} {body}".strip()}]

    step = max(40, chunk_size - overlap)
    chunks: list[dict[str, Any]] = []
    start = 0
    while start < len(body):
        piece = body[start : start + chunk_size].strip()
        if piece:
            chunks.append(
                {
                    **base,
                    "chunkText": piece,
                    "textForRank": f"{subject} {sender} {piece}".strip(),
                }
            )
        if start + chunk_size >= len(body):
            break
        start += step
    return chunks


class HybridRetriever:
    """Fuses BM25 lexical ranking with vector similarity using Reciprocal Rank Fusion."""

    def rank(
        self,
        query: str,
        records: list[dict[str, Any]],
        *,
        plugin_config: Any | None = None,
        llm_provider: LlmProvider | None = None,
        top_k: int = 5,
    ) -> tuple[list[dict[str, Any]], str]:
        if not records:
            return [], "HYBRID_RRF_LOCAL"

        chunks: list[dict[str, Any]] = []
        for rec in records:
            chunks.extend(chunk_email(rec))

        if not (query or "").strip():
            deduped = self._dedupe_preserve_order(chunks, retrieval_mode="METADATA_FILTER", top_k=top_k)
            return deduped, "METADATA_FILTER"

        bm25_scores, matched_map = self._bm25_score_chunks(query, chunks)
        vec_scores, mode = self._vector_score_chunks(query, chunks, plugin_config, llm_provider)

        bm25_order = sorted(range(len(chunks)), key=lambda i: bm25_scores[i], reverse=True)
        vec_order = sorted(range(len(chunks)), key=lambda i: vec_scores[i], reverse=True)
        bm25_ranks = {idx: r + 1 for r, idx in enumerate(bm25_order)}
        vec_ranks = {idx: r + 1 for r, idx in enumerate(vec_order)}

        fused_chunks: list[tuple[float, dict[str, Any], list[str]]] = []
        for idx, ch in enumerate(chunks):
            rrf = (1.0 / (60.0 + bm25_ranks[idx])) + (1.0 / (60.0 + vec_ranks[idx]))
            # Tie-break gently with normalized signal strength so true hits beat zero-match tail
            signal_bonus = 0.01 * (bm25_scores[idx] + vec_scores[idx])
            fused_chunks.append((rrf + signal_bonus, ch, matched_map.get(idx, [])))

        fused_chunks.sort(key=lambda pair: pair[0], reverse=True)

        seen_items: set[Any] = set()
        results: list[dict[str, Any]] = []
        for fused_score, ch, matched_terms in fused_chunks:
            key = ch.get("mailItemId") or (ch.get("subject"), ch.get("senderEmail"))
            if key in seen_items:
                continue
            seen_items.add(key)
            results.append(
                {
                    "mailItemId": ch.get("mailItemId"),
                    "mailId": ch.get("mailId"),
                    "accountId": ch.get("accountId"),
                    "accountEmail": ch.get("accountEmail"),
                    "providerType": ch.get("providerType"),
                    "folder": ch.get("folder"),
                    "senderEmail": ch.get("senderEmail"),
                    "title": ch.get("subject") or "",
                    "subject": ch.get("subject") or "",
                    "snippet": ch.get("chunkText") or "",
                    "receivedAt": ch.get("receivedAt"),
                    "score": round(fused_score * 30.0, 4),
                    "matchedTerms": matched_terms,
                    "retrievalMode": mode,
                    "source": ch.get("source") or "BACKEND",
                }
            )
            if len(results) >= top_k:
                break

        return results, mode

    def _bm25_score_chunks(
        self, query: str, chunks: list[dict[str, Any]]
    ) -> tuple[list[float], dict[int, list[str]]]:
        q_terms = list(dict.fromkeys(tokenize_text(query)))
        if not q_terms:
            return [0.0] * len(chunks), {}

        k1 = 1.5
        b = 0.75
        doc_tfs: list[Counter[str]] = []
        df: Counter[str] = Counter()
        total_len = 0
        for ch in chunks:
            toks = tokenize_text(str(ch.get("textForRank") or ""))
            subj_toks = tokenize_text(str(ch.get("subject") or ""))
            counts = Counter(toks)
            for st in subj_toks:
                counts[st] += 1.5
            doc_tfs.append(counts)
            total_len += max(1, len(toks))
            for term in q_terms:
                if counts.get(term, 0) > 0:
                    df[term] += 1

        n = len(chunks)
        avgdl = max(1.0, total_len / max(1, n))
        scores: list[float] = []
        matched_map: dict[int, list[str]] = {}
        for idx, counts in enumerate(doc_tfs):
            dl = max(1.0, float(sum(counts.values())))
            s = 0.0
            matched: list[str] = []
            for term in q_terms:
                tf = counts.get(term, 0.0)
                if tf <= 0:
                    continue
                matched.append(term)
                idf = math.log(1.0 + (n - df[term] + 0.5) / (df[term] + 0.5))
                s += idf * ((tf * (k1 + 1.0)) / (tf + k1 * (1.0 - b + b * (dl / avgdl))))
            scores.append(s)
            matched_map[idx] = matched
        return scores, matched_map

    def _vector_score_chunks(
        self,
        query: str,
        chunks: list[dict[str, Any]],
        plugin_config: Any | None,
        llm_provider: LlmProvider | None,
    ) -> tuple[list[float], str]:
        if llm_provider is not None and plugin_config is not None:
            texts = [query] + [str(ch.get("textForRank") or "")[:1200] for ch in chunks]
            embeddings = llm_provider.embed_texts(texts, plugin_config)
            if embeddings and len(embeddings) == len(texts):
                q_vec = embeddings[0]
                sims = [_cosine_dense(q_vec, doc_vec) for doc_vec in embeddings[1:]]
                return sims, "HYBRID_RRF_EMBEDDING"

        # Deterministic local sparse n-gram TF-IDF cosine similarity (no external API required)
        docs = [tokenize_text(str(ch.get("textForRank") or "")) + _char_ngrams(str(ch.get("textForRank") or "")) for ch in chunks]
        q_feats = tokenize_text(query) + _char_ngrams(query)
        q_counts = Counter(q_feats)
        if not q_counts:
            return [0.0] * len(chunks), "HYBRID_RRF_LOCAL"

        n = len(docs)
        df: Counter[str] = Counter()
        for feats in docs:
            for term in set(feats):
                df[term] += 1

        q_weights = {t: c * (math.log(1.0 + n / (1.0 + df.get(t, 0)))) for t, c in q_counts.items()}
        q_norm = math.sqrt(sum(v * v for v in q_weights.values())) or 1.0
        sims: list[float] = []
        for feats in docs:
            d_counts = Counter(feats)
            dot = 0.0
            d_sq = 0.0
            for t, c in d_counts.items():
                w = c * (math.log(1.0 + n / (1.0 + df.get(t, 0))))
                d_sq += w * w
                if t in q_weights:
                    dot += w * q_weights[t]
            d_norm = math.sqrt(d_sq) or 1.0
            sims.append(dot / (q_norm * d_norm))
        return sims, "HYBRID_RRF_LOCAL"

    def _dedupe_preserve_order(
        self, chunks: list[dict[str, Any]], *, retrieval_mode: str, top_k: int
    ) -> list[dict[str, Any]]:
        seen: set[Any] = set()
        results: list[dict[str, Any]] = []
        for ch in chunks:
            key = ch.get("mailItemId") or (ch.get("subject"), ch.get("senderEmail"))
            if key in seen:
                continue
            seen.add(key)
            results.append(
                {
                    "mailItemId": ch.get("mailItemId"),
                    "mailId": ch.get("mailId"),
                    "accountId": ch.get("accountId"),
                    "accountEmail": ch.get("accountEmail"),
                    "providerType": ch.get("providerType"),
                    "folder": ch.get("folder"),
                    "senderEmail": ch.get("senderEmail"),
                    "title": ch.get("subject") or "",
                    "subject": ch.get("subject") or "",
                    "snippet": ch.get("chunkText") or "",
                    "receivedAt": ch.get("receivedAt"),
                    "score": 1.0,
                    "matchedTerms": [],
                    "retrievalMode": retrieval_mode,
                    "source": ch.get("source") or "BACKEND",
                }
            )
            if len(results) >= top_k:
                break
        return results


def _char_ngrams(text: str) -> list[str]:
    compact = re.sub(r"\s+", "", (text or "").lower())
    if len(compact) < 2:
        return []
    grams = [f"2g:{compact[i:i+2]}" for i in range(len(compact) - 1)]
    if len(compact) >= 3:
        grams.extend(f"3g:{compact[i:i+3]}" for i in range(len(compact) - 2))
    return grams


def _cosine_dense(a: list[float], b: list[float]) -> float:
    if not a or not b or len(a) != len(b):
        return 0.0
    dot = sum(x * y for x, y in zip(a, b))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(y * y for y in b))
    if na == 0.0 or nb == 0.0:
        return 0.0
    return dot / (na * nb)


def _is_cjk(ch: str) -> bool:
    code = ord(ch)
    return 0x4E00 <= code <= 0x9FFF or 0x3400 <= code <= 0x4DBF


def _safe_int(val: Any) -> int | None:
    try:
        return int(val) if val is not None else None
    except (TypeError, ValueError):
        return None
