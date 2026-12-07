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
 */
export const useMailboxAdminStore = defineStore('mailboxAdmin', () => {
  const apiKeysByAccount = ref<Record<number, MailApiKey[]>>({})
  const keysLoading = ref(false)
  const keysError = ref<string | null>(null)

  const approvals = ref<SendApproval[]>([])
  const approvalsLoading = ref(false)
  const approvalsError = ref<string | null>(null)
  const approvalStatusFilter = ref<SendApprovalStatus | 'ALL'>('PENDING')
  const decidingApprovalId = ref<number | null>(null)
  const lastIssuedKey = ref<IssueMailApiKeyResponse | null>(null)

  const nativeMailboxes = ref<NativeMailbox[]>([])
  const nativeLoading = ref(false)
  const nativeError = ref<string | null>(null)
  const creatingNative = ref(false)
  const lastDeleteResult = ref<NativeMailboxDeleteResult | null>(null)

  const pendingApprovals = computed(() => approvals.value.filter(item => item.status === 'PENDING'))
  const pendingApprovalCount = computed(() => pendingApprovals.value.length)

  const keysForAccount = (accountId: number): MailApiKey[] => apiKeysByAccount.value[accountId] || []

  const loadApiKeys = async (accountId: number): Promise<MailApiKey[]> => {
    keysLoading.value = true
    keysError.value = null
    try {
      const keys = await apiClient.listMailboxApiKeys(accountId)
      apiKeysByAccount.value = { ...apiKeysByAccount.value, [accountId]: keys }
      return keys
    } catch (error) {
      keysError.value = error instanceof Error ? error.message : '无法读取 API Key'
      throw error
    } finally {
      keysLoading.value = false
    }
  }

  const issueApiKey = async (
    accountId: number,
    payload: IssueMailApiKeyPayload
  ): Promise<IssueMailApiKeyResponse> => {
    const result = await apiClient.issueMailboxApiKey(accountId, payload)
    const current = apiKeysByAccount.value[accountId] || []
    apiKeysByAccount.value = { ...apiKeysByAccount.value, [accountId]: [result.key, ...current] }
    lastIssuedKey.value = result
    return result
  }

  const revokeApiKey = async (accountId: number, keyId: number): Promise<void> => {
    await apiClient.revokeMailboxApiKey(accountId, keyId)
    const current = apiKeysByAccount.value[accountId] || []
    apiKeysByAccount.value = {
      ...apiKeysByAccount.value,
      [accountId]: current.map(key => key.id === keyId
        ? { ...key, status: 'REVOKED', revokedAt: new Date().toISOString() }
        : key)
    }
  }

  const loadApprovals = async (
    status: SendApprovalStatus | 'ALL' = approvalStatusFilter.value
  ): Promise<SendApproval[]> => {
    approvalsLoading.value = true
    approvalsError.value = null
    approvalStatusFilter.value = status
    try {
      const list = await apiClient.listSendApprovals({ status })
      approvals.value = list
      return list
    } catch (error) {
      approvalsError.value = error instanceof Error ? error.message : '无法读取发信审批'
      throw error
    } finally {
      approvalsLoading.value = false
    }
  }

  const replaceApproval = (updated: SendApproval): void => {
    const index = approvals.value.findIndex(item => item.id === updated.id)
    if (index >= 0) approvals.value.splice(index, 1, updated)
    else approvals.value.unshift(updated)
  }

  const approve = async (approvalId: number): Promise<SendApproval> => {
    decidingApprovalId.value = approvalId
    try {
      const updated = await apiClient.approveSendApproval(approvalId)
      replaceApproval(updated)
      return updated
    } finally {
      decidingApprovalId.value = null
    }
  }

  const reject = async (
    approvalId: number,
    payload: DecideSendApprovalPayload = {}
  ): Promise<SendApproval> => {
    decidingApprovalId.value = approvalId
    try {
      const updated = await apiClient.rejectSendApproval(approvalId, payload)
      replaceApproval(updated)
      return updated
    } finally {
      decidingApprovalId.value = null
    }
  }

  const clearLastIssuedKey = (): void => {
    lastIssuedKey.value = null
  }

  const loadNativeMailboxes = async (): Promise<NativeMailbox[]> => {
    nativeLoading.value = true
    nativeError.value = null
    try {
      nativeMailboxes.value = await apiClient.listNativeMailboxes()
      return nativeMailboxes.value
    } catch (error) {
      nativeError.value = error instanceof Error ? error.message : '无法读取原生邮箱'
      throw error
    } finally {
      nativeLoading.value = false
    }
  }

  const createNativeMailbox = async (payload: CreateNativeMailboxPayload): Promise<NativeMailbox> => {
    creatingNative.value = true
    try {
      const mailbox = await apiClient.createNativeMailbox(payload)
      nativeMailboxes.value = [mailbox, ...nativeMailboxes.value.filter(item => item.id !== mailbox.id)]
      lastDeleteResult.value = null
      return mailbox
    } finally {
      creatingNative.value = false
    }
  }

  const deleteNativeMailbox = async (
    mailboxId: number | string,
    confirmAddress: string
  ): Promise<NativeMailboxDeleteResult> => {
    const result = await apiClient.deleteNativeMailbox(mailboxId, confirmAddress)
    nativeMailboxes.value = nativeMailboxes.value.filter(item => item.id !== mailboxId)
    lastDeleteResult.value = result
    return result
  }

  const clearDeleteResult = (): void => {
    lastDeleteResult.value = null
  }

  const reset = (): void => {
    apiKeysByAccount.value = {}
    approvals.value = []
    lastIssuedKey.value = null
    keysError.value = null
    approvalsError.value = null
    nativeMailboxes.value = []
    nativeError.value = null
    lastDeleteResult.value = null
  }

  return {
    apiKeysByAccount,
    keysForAccount,
    keysLoading,
    keysError,
    lastIssuedKey,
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
    approvalsLoading,
    approvalsError,
    approvalStatusFilter,
    pendingApprovals,
    pendingApprovalCount,
    decidingApprovalId,
    loadApprovals,
    approve,
    reject,
    reset
  }
})
