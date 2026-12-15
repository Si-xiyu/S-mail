package com.smartmail.nativemail;

import com.smartmail.common.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 原生邮箱状态守卫。A03.3 读取 API、A04.2 审批执行和 Provider 发信都应在入口调用，
 * 保证删除开始后旧 Key／旧审批不会再读到或发出邮件（fail closed）。
 */
@Component
public class NativeMailboxGuard {
    private final NativeMailboxRepository repository;

    NativeMailboxGuard(NativeMailboxRepository repository) {
        this.repository = repository;
    }

    public boolean isNative(long accountId) {
        return repository.findById(accountId).isPresent();
    }

    public Optional<NativeMailboxRepository.Row> find(long accountId) {
        return repository.findById(accountId);
    }

    /** 非原生邮箱直接放行；原生邮箱要求 ACTIVE。 */
    public NativeMailboxRepository.Row requireReadable(long accountId) {
        return require(accountId, "读取");
    }

    public NativeMailboxRepository.Row requireSendable(long accountId) {
        return require(accountId, "发送");
    }

    /** Provider 同步／删除时使用；返回原生邮箱行，非原生返回空。 */
    public Optional<NativeMailboxRepository.Row> requireActiveIfNative(long accountId) {
        Optional<NativeMailboxRepository.Row> row = repository.findById(accountId);
        if (row.isEmpty()) return Optional.empty();
        var nativeRow = row.get();
        if (nativeRow.deleted()) {
            throw new BusinessException(410, "原生邮箱已永久删除");
        }
        if ("PENDING".equals(nativeRow.status())) {
            throw new BusinessException(409, "原生邮箱正在创建中，暂不可操作");
        }
        if (!nativeRow.active()) {
            throw new BusinessException(409, "原生邮箱正在删除，暂不可操作");
        }
        return Optional.of(nativeRow);
    }

    private NativeMailboxRepository.Row require(long accountId, String action) {
        var nativeRow = repository.findById(accountId).orElse(null);
        if (nativeRow == null) return null;
        if (nativeRow.deleted()) {
            throw new BusinessException(410, "原生邮箱已永久删除，无法" + action);
        }
        if ("PENDING".equals(nativeRow.status())) {
            throw new BusinessException(409, "原生邮箱正在创建中，无法" + action);
        }
        if (!nativeRow.active()) {
            throw new BusinessException(409, "原生邮箱正在删除，无法" + action);
        }
        return nativeRow;
    }
}
