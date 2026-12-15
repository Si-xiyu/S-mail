package com.smartmail.provider;

import org.springframework.stereotype.Component;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 按账号的有界互斥，覆盖原生邮箱「占用附件 → 远端提交 → 本地落地」全流程。
 *
 * <p>固定数量的条纹锁避免随账号数无限增长；不同账号哈希到同一锁时只会短暂串行，
 * 不影响正确性。单 Core 内同一账号的原生发信因此不会在 findReusable 与本地落地之间
 * 交错，同一未绑定意图可安全恢复，已绑定后的独立请求会创建新意图。</p>
 */
@Component
public class NativeSendMutex {

    private static final int STRIPES = 64;

    private final ReentrantLock[] locks = new ReentrantLock[STRIPES];

    public NativeSendMutex() {
        for (int index = 0; index < STRIPES; index++) {
            locks[index] = new ReentrantLock();
        }
    }

    public <T> T withAccount(long accountId, Supplier<T> action) {
        ReentrantLock lock = lockFor(accountId);
        lock.lock();
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }

    private ReentrantLock lockFor(long accountId) {
        return locks[Math.floorMod(Long.hashCode(accountId), STRIPES)];
    }
}
