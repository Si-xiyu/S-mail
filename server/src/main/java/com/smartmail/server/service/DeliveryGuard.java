package com.smartmail.server.service;

import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Tracks in-process delivery attempts so permanent deletion can wait until an already claimed
 * submission has finished before returning success. This closes the window where a worker reads
 * the raw message before deletion and sends it after deletion completes.
 */
@Component
public class DeliveryGuard {
    private final ConcurrentHashMap<String, AtomicInteger> active = new ConcurrentHashMap<>();

    public void begin(String mailboxId) {
        active.computeIfAbsent(mailboxId, key -> new AtomicInteger()).incrementAndGet();
    }

    public void end(String mailboxId) {
        active.computeIfPresent(mailboxId, (key, count) -> count.decrementAndGet() <= 0 ? null : count);
    }

    public boolean awaitIdle(String mailboxId, long timeoutMs) {
        long deadline = System.currentTimeMillis() + Math.max(0, timeoutMs);
        while (System.currentTimeMillis() <= deadline) {
            AtomicInteger count = active.get(mailboxId);
            if (count == null || count.get() <= 0) return true;
            try {
                Thread.sleep(50);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return active.get(mailboxId) == null || active.get(mailboxId).get() <= 0;
    }
}
