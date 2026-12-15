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
  const lastApprovalDecision = ref<SendApproval | null>(null)

  let sessionVersion = 0
  let approvalsRequestSeq = 0
  let nativeRequestSeq = 0
  let approvalMutationSeq = 0
  const keyRequestSeq: Record<number, number> = {}
  const keyMutationSeq: Record<number, number> = {}
  const detailRequestSeq: Record<string, number> = {}
  const deletedAccountIds = new Set<number>()

  const keysForAccount = (accountId: number): MailApiKey[] => apiKeysByAccount.value[accountId] || []

  const currentSession = (version: number): boolean => version === sessionVersion

  const loadApiKeys = async (accountId: number): Promise<MailApiKey[]> => {
    const version = sessionVersion
    const requestId = (keyRequestSeq[accountId] || 0) + 1
    const mutation = keyMutationSeq[accountId] || 0
    keyRequestSeq[accountId] = requestId
    keysLoading.value = true
    keysError.value = null
    try {
      const keys = await apiClient.listMailboxApiKeys(accountId)
      if (!currentSession(version)
        || keyRequestSeq[accountId] !== requestId
        || (keyMutationSeq[accountId] || 0) !== mutation) {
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
    keyMutationSeq[accountId] = (keyMutationSeq[accountId] || 0) + 1
    keyRequestSeq[accountId] = (keyRequestSeq[accountId] || 0) + 1
    try {
      const result = await apiClient.issueMailboxApiKey(accountId, payload)
      if (!currentSession(version) || deletedAccountIds.has(accountId)) return result
      if (result.key.accountId !== accountId) {
        throw new Error('服务端返回的 Key 不属于当前邮箱，已拒绝展示')
      }
      // 响应完成后再次推进，使签发期间启动的列表请求失效；明文只受会话版本约束。
      keyMutationSeq[accountId] = (keyMutationSeq[accountId] || 0) + 1
      const current = apiKeysByAccount.value[accountId] || []
      apiKeysByAccount.value = {
        ...apiKeysByAccount.value,
        [accountId]: [result.key, ...current.filter(key => key.id !== result.key.id)]
      }
      lastIssuedKey.value = result
      return result
    } finally {
      keysLoading.value = false
    }
  }

  const revokeApiKey = async (accountId: number, keyId: number): Promise<void> => {
    if (revokingKeyIds.value.includes(keyId)) return
    const version = sessionVersion
    keyMutationSeq[accountId] = (keyMutationSeq[accountId] || 0) + 1
    keyRequestSeq[accountId] = (keyRequestSeq[accountId] || 0) + 1
    revokingKeyIds.value = [...revokingKeyIds.value, keyId]
    try {
      await apiClient.revokeMailboxApiKey(accountId, keyId)
      if (!currentSession(version)) return
      keyMutationSeq[accountId] = (keyMutationSeq[accountId] || 0) + 1
      const current = apiKeysByAccount.value[accountId] || []
      apiKeysByAccount.value = {
        ...apiKeysByAccount.value,
        [accountId]: current.map(key => key.id === keyId
          ? { ...key, status: 'REVOKED', revokedAt: new Date().toISOString() }
          : key)
      }
    } finally {
      revokingKeyIds.value = revokingKeyIds.value.filter(id => id !== keyId)
      keysLoading.value = false
    }
  }

  /**
   * 通知空间与 AppRail 共用待审批角标；通知空间直接处理审批后用它同步计数，
   * 不覆盖审批列表的筛选条件和分页状态。
   */
  const setPendingApprovalCount = (count: number): void => {
    pendingApprovalCount.value = Math.max(0, Math.trunc(count))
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
      if (status === 'PENDING' && approvalMailboxFilter.value === undefined) {
        pendingApprovalCount.value = result.total
      }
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
    const requestId = (detailRequestSeq[approvalId] || 0) + 1
    detailRequestSeq[approvalId] = requestId
    const detail = await apiClient.getSendApproval(approvalId)
    if (!currentSession(version) || detailRequestSeq[approvalId] !== requestId) {
      return detail
    }
    approvalDetails.value = { ...approvalDetails.value, [approvalId]: detail }
    return detail
  }

  const rememberApprovalDetail = (detail: SendApproval): void => {
    approvalDetails.value = { ...approvalDetails.value, [detail.id]: detail }
  }

  const replaceApproval = (updated: SendApproval): void => {
    const index = approvals.value.findIndex(item => item.id === updated.id)
    if (index < 0) return
    const matchesFilter = (approvalStatusFilter.value === 'ALL' || updated.status === approvalStatusFilter.value)
      && (approvalMailboxFilter.value === undefined || approvalMailboxFilter.value === updated.accountId)
    if (matchesFilter) {
      approvals.value.splice(index, 1, updated)
    } else {
      approvals.value.splice(index, 1)
      approvalTotal.value = Math.max(0, approvalTotal.value - 1)
    }
  }

  const decide = async (
    approvalId: string,
    action: () => Promise<SendApproval>,
    previousStatus?: SendApprovalStatus
  ): Promise<SendApproval> => {
    if (decidingApprovalIds.value.includes(approvalId)) {
      throw new Error('该审批正在处理中')
    }
    const version = sessionVersion
    const before = approvals.value.find(item => item.id === approvalId)
      || approvalDetails.value[approvalId]
    const wasPending = (previousStatus ?? before?.status) === 'PENDING'
    decidingApprovalIds.value = [...decidingApprovalIds.value, approvalId]
    approvalMutationSeq += 1
    detailRequestSeq[approvalId] = (detailRequestSeq[approvalId] || 0) + 1
    try {
      const updated = await action()
      if (!currentSession(version) || deletedAccountIds.has(updated.accountId)) return updated
      replaceApproval(updated)
      if (wasPending && updated.status !== 'PENDING') {
        pendingApprovalCount.value = Math.max(0, pendingApprovalCount.value - 1)
      } else if (!wasPending && updated.status === 'PENDING') {
        pendingApprovalCount.value += 1
      }
      rememberApprovalDetail(updated)
      lastApprovalDecision.value = updated
      return updated
    } finally {
      decidingApprovalIds.value = decidingApprovalIds.value.filter(id => id !== approvalId)
      approvalMutationSeq += 1
    }
  }

  const approve = (approvalId: string, previousStatus?: SendApprovalStatus): Promise<SendApproval> =>
    decide(approvalId, () => apiClient.approveSendApproval(approvalId), previousStatus)

  const reject = (
    approvalId: string,
    payload: DecideSendApprovalPayload = {},
    previousStatus?: SendApprovalStatus
  ): Promise<SendApproval> =>
    decide(approvalId, () => apiClient.rejectSendApproval(approvalId, payload), previousStatus)

  const retry = (approvalId: string, previousStatus?: SendApprovalStatus): Promise<SendApproval> =>
    decide(approvalId, () => apiClient.retrySendApproval(approvalId), previousStatus)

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
      nativeRequestSeq += 1
      nativeMailboxes.value = [mailbox, ...nativeMailboxes.value.filter(item => item.id !== mailbox.id)]
      lastDeleteResult.value = null
      return mailbox
    } finally {
      creatingNative.value = false
      nativeLoading.value = false
    }
  }

  const invalidateAccountState = (accountId: number): void => {
    deletedAccountIds.add(accountId)
    const nextKeys = { ...apiKeysByAccount.value }
    delete nextKeys[accountId]
    apiKeysByAccount.value = nextKeys
    keyRequestSeq[accountId] = (keyRequestSeq[accountId] || 0) + 1
    keyMutationSeq[accountId] = (keyMutationSeq[accountId] || 0) + 1
    approvalsRequestSeq += 1
    approvalMutationSeq += 1
    const removed = approvals.value.filter(item => item.accountId === accountId)
    approvals.value = approvals.value.filter(item => item.accountId !== accountId)
    approvalTotal.value = Math.max(0, approvalTotal.value - removed.length)
    const nextDetails = { ...approvalDetails.value }
    for (const [id, detail] of Object.entries(nextDetails)) {
      if (detail.accountId === accountId) {
        delete nextDetails[id]
        delete detailRequestSeq[id]
      }
    }
    approvalDetails.value = nextDetails
    const pendingRemoved = removed.filter(item => item.status === 'PENDING').length
    pendingApprovalCount.value = Math.max(0, pendingApprovalCount.value - pendingRemoved)
    if (approvalMailboxFilter.value === accountId) approvalMailboxFilter.value = undefined
  }

  const deleteNativeMailbox = async (
    mailboxId: number | string,
    confirmAddress: string
  ): Promise<NativeMailboxDeleteResult> => {
    const version = sessionVersion
    nativeRequestSeq += 1
    try {
      const result = await apiClient.deleteNativeMailbox(mailboxId, confirmAddress)
      if (!currentSession(version)) return result
      nativeRequestSeq += 1
      const deleted = nativeMailboxes.value.find(item => item.id === mailboxId)
      nativeMailboxes.value = nativeMailboxes.value.filter(item => item.id !== mailboxId)
      if (deleted) invalidateAccountState(deleted.accountId)
      lastDeleteResult.value = result
      return result
    } finally {
      nativeLoading.value = false
    }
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
      keyMutationSeq[Number(accountId)] = (keyMutationSeq[Number(accountId)] || 0) + 1
    }
    for (const id of Object.keys(detailRequestSeq)) detailRequestSeq[id] += 1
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
    lastApprovalDecision.value = null
    lastIssuedKey.value = null
    keysError.value = null
    approvalsError.value = null
    nativeMailboxes.value = []
    nativeError.value = null
    lastDeleteResult.value = null
    creatingNative.value = false
    deletedAccountIds.clear()
    keysLoading.value = false
    approvalsLoading.value = false
    nativeLoading.value = false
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
    lastApprovalDecision,
    setPendingApprovalCount,
    decidingApprovalIds,
    loadApprovals,
    loadApprovalDetail,
    approve,
    reject,
    retry,
    reset
  }
})
