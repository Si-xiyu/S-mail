import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import * as apiClient from '../api/client'
import type {
  CreateNativeMailboxPayload,
  DecideSendApprovalPayload,
  IssueMailApiKeyPayload,
  IssueMailApiKeyResponse,
  MailApiKey,
  NativeMailbox,
  NativeMailboxDeleteResult,
  SendApproval,
  SendApprovalStatus
} from '../types/mail'

/**
 * 邮箱级权限的共享状态：API Key 与发信审批。
 *
 * 账号列表仍由 mailStore 维护；本 store 只负责按邮箱 ID 缓存 Key 和审批，
 * 让账号入口、Key 管理、审批页面和原生邮箱页面看到同一份数据。
 *
 * 所有异步写入都带会话版本和请求序号：登出、换用户、切换筛选或删除邮箱后，
 * 迟到的旧响应不能把上一会话或已失效的数据写回界面。
 */
export const useMailboxAdminStore = defineStore('mailboxAdmin', () => {
  const apiKeysByAccount = ref<Record<number, MailApiKey[]>>({})
  const keysLoading = ref(false)
  const keysError = ref<string | null>(null)

  const approvals = ref<SendApproval[]>([])
  const approvalDetails = ref<Record<string, SendApproval>>({})
  const approvalTotal = ref(0)
  const approvalPage = ref(1)
  const approvalPageSize = ref(20)
  const approvalsLoading = ref(false)
  const approvalsError = ref<string | null>(null)
  const approvalStatusFilter = ref<SendApprovalStatus | 'ALL'>('PENDING')
  const approvalMailboxFilter = ref<number | undefined>(undefined)
  const decidingApprovalIds = ref<string[]>([])
  const lastIssuedKey = ref<IssueMailApiKeyResponse | null>(null)

  const nativeMailboxes = ref<NativeMailbox[]>([])
  const nativeLoading = ref(false)
  const nativeError = ref<string | null>(null)
  const creatingNative = ref(false)
  const lastDeleteResult = ref<NativeMailboxDeleteResult | null>(null)
  const revokingKeyIds = ref<number[]>([])

  const pendingApprovals = computed(() => approvals.value.filter(item => item.status === 'PENDING'))
  const pendingApprovalCount = ref(0)

  let sessionVersion = 0
  let approvalsRequestSeq = 0
  let nativeRequestSeq = 0
  let approvalMutationSeq = 0
  const keyRequestSeq: Record<number, number> = {}

  const keysForAccount = (accountId: number): MailApiKey[] => apiKeysByAccount.value[accountId] || []

  const currentSession = (version: number): boolean => version === sessionVersion

  const loadApiKeys = async (accountId: number): Promise<MailApiKey[]> => {
    const version = sessionVersion
    const requestId = (keyRequestSeq[accountId] || 0) + 1
    keyRequestSeq[accountId] = requestId
    keysLoading.value = true
    keysError.value = null
    try {
      const keys = await apiClient.listMailboxApiKeys(accountId)
      if (!currentSession(version) || keyRequestSeq[accountId] !== requestId) {
        return keysForAccount(accountId)
      }
      apiKeysByAccount.value = { ...apiKeysByAccount.value, [accountId]: keys }
      return keys
    } catch (error) {
      if (currentSession(version) && keyRequestSeq[accountId] === requestId) {
        keysError.value = error instanceof Error ? error.message : '无法读取 API Key'
      }
      throw error
    } finally {
      if (currentSession(version) && keyRequestSeq[accountId] === requestId) {
        keysLoading.value = false
      }
    }
  }

  const issueApiKey = async (
    accountId: number,
    payload: IssueMailApiKeyPayload
  ): Promise<IssueMailApiKeyResponse> => {
    const version = sessionVersion
    const requestId = (keyRequestSeq[accountId] || 0) + 1
    keyRequestSeq[accountId] = requestId
    const result = await apiClient.issueMailboxApiKey(accountId, payload)
    if (!currentSession(version) || keyRequestSeq[accountId] !== requestId) return result
    const current = apiKeysByAccount.value[accountId] || []
    apiKeysByAccount.value = { ...apiKeysByAccount.value, [accountId]: [result.key, ...current] }
    lastIssuedKey.value = result
    return result
  }

  const revokeApiKey = async (accountId: number, keyId: number): Promise<void> => {
    if (revokingKeyIds.value.includes(keyId)) return
    const version = sessionVersion
    const requestId = (keyRequestSeq[accountId] || 0) + 1
    keyRequestSeq[accountId] = requestId
    revokingKeyIds.value = [...revokingKeyIds.value, keyId]
    try {
      await apiClient.revokeMailboxApiKey(accountId, keyId)
      if (!currentSession(version) || keyRequestSeq[accountId] !== requestId) return
      const current = apiKeysByAccount.value[accountId] || []
      apiKeysByAccount.value = {
        ...apiKeysByAccount.value,
        [accountId]: current.map(key => key.id === keyId
          ? { ...key, status: 'REVOKED', revokedAt: new Date().toISOString() }
          : key)
      }
    } finally {
      revokingKeyIds.value = revokingKeyIds.value.filter(id => id !== keyId)
    }
  }

  const loadApprovals = async (
    status: SendApprovalStatus | 'ALL' = approvalStatusFilter.value,
    page: number = 1,
    pageSize: number = approvalPageSize.value
  ): Promise<SendApproval[]> => {
    const version = sessionVersion
    const requestId = ++approvalsRequestSeq
    const mutationAtStart = approvalMutationSeq
    approvalsLoading.value = true
    approvalsError.value = null
    approvalStatusFilter.value = status
    try {
      const result = await apiClient.listSendApprovals({
        status,
        accountId: approvalMailboxFilter.value,
        page,
        pageSize
      })
      if (!currentSession(version)
        || requestId !== approvalsRequestSeq
        || mutationAtStart !== approvalMutationSeq) {
        return result.records
      }
      approvals.value = result.records
      approvalTotal.value = result.total
      approvalPage.value = result.page
      approvalPageSize.value = result.pageSize
      if (status === 'PENDING') pendingApprovalCount.value = result.total
      return result.records
    } catch (error) {
      if (currentSession(version) && requestId === approvalsRequestSeq) {
        approvalsError.value = error instanceof Error ? error.message : '无法读取发信审批'
      }
      throw error
    } finally {
      if (currentSession(version) && requestId === approvalsRequestSeq) {
        approvalsLoading.value = false
      }
    }
  }

  const loadApprovalDetail = async (approvalId: string, force: boolean = false): Promise<SendApproval> => {
    const version = sessionVersion
    if (!force && approvalDetails.value[approvalId]) return approvalDetails.value[approvalId]
    const detail = await apiClient.getSendApproval(approvalId)
    if (!currentSession(version)) return detail
    approvalDetails.value = { ...approvalDetails.value, [approvalId]: detail }
    return detail
  }

  const rememberApprovalDetail = (detail: SendApproval): void => {
    approvalDetails.value = { ...approvalDetails.value, [detail.id]: detail }
  }

  const replaceApproval = (updated: SendApproval): void => {
    const index = approvals.value.findIndex(item => item.id === updated.id)
    const previous = index >= 0 ? approvals.value[index] : null
    const matchesFilter = approvalStatusFilter.value === 'ALL' || updated.status === approvalStatusFilter.value
    if (matchesFilter) {
      if (index >= 0) approvals.value.splice(index, 1, updated)
      else approvals.value.unshift(updated)
    } else if (index >= 0) {
      approvals.value.splice(index, 1)
      approvalTotal.value = Math.max(0, approvalTotal.value - 1)
    }
    if (previous?.status === 'PENDING' && updated.status !== 'PENDING') {
      pendingApprovalCount.value = Math.max(0, pendingApprovalCount.value - 1)
    } else if (previous?.status !== 'PENDING' && updated.status === 'PENDING') {
      pendingApprovalCount.value += 1
    }
  }

  const decide = async (
    approvalId: string,
    action: () => Promise<SendApproval>
  ): Promise<SendApproval> => {
    if (decidingApprovalIds.value.includes(approvalId)) {
      throw new Error('该审批正在处理中')
    }
    const version = sessionVersion
    decidingApprovalIds.value = [...decidingApprovalIds.value, approvalId]
    approvalMutationSeq += 1
    try {
      const updated = await action()
      if (!currentSession(version)) return updated
      replaceApproval(updated)
      rememberApprovalDetail(updated)
      return updated
    } finally {
      decidingApprovalIds.value = decidingApprovalIds.value.filter(id => id !== approvalId)
    }
  }

  const approve = (approvalId: string): Promise<SendApproval> =>
    decide(approvalId, () => apiClient.approveSendApproval(approvalId))

  const reject = (
    approvalId: string,
    payload: DecideSendApprovalPayload = {}
  ): Promise<SendApproval> =>
    decide(approvalId, () => apiClient.rejectSendApproval(approvalId, payload))

  const clearLastIssuedKey = (): void => {
    lastIssuedKey.value = null
  }

  const loadNativeMailboxes = async (): Promise<NativeMailbox[]> => {
    const version = sessionVersion
    const requestId = ++nativeRequestSeq
    nativeLoading.value = true
    nativeError.value = null
    try {
      const list = await apiClient.listNativeMailboxes()
      if (!currentSession(version) || requestId !== nativeRequestSeq) return list
      nativeMailboxes.value = list
      return list
    } catch (error) {
      if (currentSession(version) && requestId === nativeRequestSeq) {
        nativeError.value = error instanceof Error ? error.message : '无法读取原生邮箱'
      }
      throw error
    } finally {
      if (currentSession(version) && requestId === nativeRequestSeq) {
        nativeLoading.value = false
      }
    }
  }

  const createNativeMailbox = async (payload: CreateNativeMailboxPayload): Promise<NativeMailbox> => {
    const version = sessionVersion
    nativeRequestSeq += 1
    creatingNative.value = true
    try {
      const mailbox = await apiClient.createNativeMailbox(payload)
      if (!currentSession(version)) return mailbox
      nativeMailboxes.value = [mailbox, ...nativeMailboxes.value.filter(item => item.id !== mailbox.id)]
      lastDeleteResult.value = null
      return mailbox
    } finally {
      creatingNative.value = false
    }
  }

  const invalidateAccountState = (accountId: number): void => {
    const nextKeys = { ...apiKeysByAccount.value }
    delete nextKeys[accountId]
    apiKeysByAccount.value = nextKeys
    keyRequestSeq[accountId] = (keyRequestSeq[accountId] || 0) + 1
    const removed = approvals.value.filter(item => item.accountId === accountId)
    approvals.value = approvals.value.filter(item => item.accountId !== accountId)
    approvalTotal.value = Math.max(0, approvalTotal.value - removed.length)
    for (const item of removed) delete approvalDetails.value[item.id]
    const pendingRemoved = removed.filter(item => item.status === 'PENDING').length
    pendingApprovalCount.value = Math.max(0, pendingApprovalCount.value - pendingRemoved)
  }

  const deleteNativeMailbox = async (
    mailboxId: number | string,
    confirmAddress: string
  ): Promise<NativeMailboxDeleteResult> => {
    const version = sessionVersion
    nativeRequestSeq += 1
    const result = await apiClient.deleteNativeMailbox(mailboxId, confirmAddress)
    if (!currentSession(version)) return result
    const deleted = nativeMailboxes.value.find(item => item.id === mailboxId)
    nativeMailboxes.value = nativeMailboxes.value.filter(item => item.id !== mailboxId)
    if (deleted) invalidateAccountState(deleted.accountId)
    lastDeleteResult.value = result
    return result
  }

  const clearDeleteResult = (): void => {
    lastDeleteResult.value = null
  }

  const reset = (): void => {
    sessionVersion += 1
    approvalsRequestSeq += 1
    nativeRequestSeq += 1
    for (const accountId of Object.keys(keyRequestSeq)) {
      keyRequestSeq[Number(accountId)] = (keyRequestSeq[Number(accountId)] || 0) + 1
    }
    apiKeysByAccount.value = {}
    approvals.value = []
    approvalDetails.value = {}
    approvalTotal.value = 0
    approvalPage.value = 1
    approvalStatusFilter.value = 'PENDING'
    approvalMailboxFilter.value = undefined
    decidingApprovalIds.value = []
    revokingKeyIds.value = []
    pendingApprovalCount.value = 0
    lastIssuedKey.value = null
    keysError.value = null
    approvalsError.value = null
    nativeMailboxes.value = []
    nativeError.value = null
    lastDeleteResult.value = null
    creatingNative.value = false
  }

  return {
    apiKeysByAccount,
    keysForAccount,
    keysLoading,
    keysError,
    lastIssuedKey,
    revokingKeyIds,
    loadApiKeys,
    issueApiKey,
    revokeApiKey,
    clearLastIssuedKey,
    nativeMailboxes,
    nativeLoading,
    nativeError,
    creatingNative,
    lastDeleteResult,
    loadNativeMailboxes,
    createNativeMailbox,
    deleteNativeMailbox,
    clearDeleteResult,
    approvals,
    approvalDetails,
    approvalTotal,
    approvalPage,
    approvalPageSize,
    approvalsLoading,
    approvalsError,
    approvalStatusFilter,
    approvalMailboxFilter,
    pendingApprovals,
    pendingApprovalCount,
    decidingApprovalIds,
    loadApprovals,
    loadApprovalDetail,
    approve,
    reject,
    reset
  }
})
