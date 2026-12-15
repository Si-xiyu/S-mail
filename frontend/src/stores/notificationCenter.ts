import { ElMessage } from 'element-plus'
import { defineStore } from 'pinia'
import { computed, ref, watch } from 'vue'
import * as apiClient from '../api/client'
import {
  listNotificationEvents,
  markNotificationEvent,
  type NotificationEvent,
  type NotificationEventUpdate
} from '../api/notifications'
import type { SendApproval, SendApprovalAttachment } from '../types/mail'
import {
  DEFAULT_NOTIFICATION_CATEGORY,
  approvalStatusForCategory,
  categoryById,
  type NotificationCategoryId
} from '../views/notifications/notificationMeta'
import { useMailboxAdminStore } from './mailboxAdminStore'

/** 最近一次打开的工作台路径，深链与抽屉收起都靠它回到原空间。 */
export const LAST_WORKSPACE_KEY = 'smartmail:last-workspace'

export const PAGE_SIZE = 20
const MAX_FOCUS_PAGES = 20

export interface OpenNotificationsOptions {
  /** 跳转定位：展开并滚动到这条通知（审批或事件的 id）。 */
  focusId?: string | null
  /** 指定分类；不传时保留当前分类。 */
  category?: NotificationCategoryId
}

const errorMessage = (error: unknown, fallback: string): string =>
  error instanceof Error && error.message ? error.message : fallback

/**
 * 通知抽屉的数据与展开状态。
 *
 * 抽屉关闭后不清空：再次打开直接复用上一次的列表与展开项；
 * 分类切换、手动刷新和跳转定位才会重建列表。
 * 所有异步写入都带请求序号，迟到的响应不能覆盖切换后的分类或决策结果。
 */
export const useNotificationCenterStore = defineStore('notificationCenter', () => {
  const adminStore = useMailboxAdminStore()

  const isOpen = ref(false)
  const activeCategoryId = ref<NotificationCategoryId>(DEFAULT_NOTIFICATION_CATEGORY)
  const approvals = ref<SendApproval[]>([])
  const events = ref<NotificationEvent[]>([])
  const total = ref(0)
  const page = ref(0)
  const pageSize = ref(PAGE_SIZE)
  const loaded = ref(false)
  const listLoading = ref(false)
  const loadingMore = ref(false)
  const listError = ref<string | null>(null)
  const endReached = ref(false)

  const expandedId = ref<string | null>(null)
  const highlightId = ref<string | null>(null)
  const detail = ref<SendApproval | null>(null)
  const detailLoading = ref(false)
  const detailError = ref<string | null>(null)

  const activeAction = ref<'approve' | 'reject' | 'retry' | null>(null)
  const actionError = ref<string | null>(null)
  const actionNotice = ref<string | null>(null)
  const updatingEventId = ref<string | null>(null)
  const downloadingAttachmentId = ref<number | null>(null)

  let listRequestSeq = 0
  let detailRequestSeq = 0
  let pendingCountRequestSeq = 0

  const activeCategory = computed(() => categoryById(activeCategoryId.value))
  const pendingCount = computed(() => adminStore.pendingApprovalCount)
  const itemCount = computed(() => approvals.value.length + events.value.length)
  const hasMore = computed(() => !endReached.value && itemCount.value < total.value)

  const selectedApproval = computed<SendApproval | null>(() => {
    if (detail.value && detail.value.id === expandedId.value) return detail.value
    return approvals.value.find(item => item.id === expandedId.value) ?? null
  })

  const selectedEvent = computed(() =>
    events.value.find(item => item.id === expandedId.value) ?? null)

  const detailLoaded = computed(() =>
    Boolean(detail.value && detail.value.id === expandedId.value))

  const hasItem = (id: string): boolean =>
    approvals.value.some(item => item.id === id) || events.value.some(item => item.id === id)

  const mergeApprovals = (existing: SendApproval[], incoming: SendApproval[]): SendApproval[] => {
    const seen = new Set(existing.map(item => item.id))
    return [...existing, ...incoming.filter(item => {
      if (seen.has(item.id)) return false
      seen.add(item.id)
      return true
    })]
  }

  const mergeEvents = (existing: NotificationEvent[], incoming: NotificationEvent[]): NotificationEvent[] => {
    const seen = new Set(existing.map(item => item.id))
    return [...existing, ...incoming.filter(item => {
      if (seen.has(item.id)) return false
      seen.add(item.id)
      return true
    })]
  }

  const loadPendingCount = async (): Promise<void> => {
    const requestId = ++pendingCountRequestSeq
    try {
      const result = await apiClient.listSendApprovals({ status: 'PENDING', page: 1, pageSize: 1 })
      if (requestId === pendingCountRequestSeq) adminStore.setPendingApprovalCount(result.total)
    } catch {
      // 角标不是阻断项；列表与详情仍可独立重试。
    }
  }

  const collapse = (): void => {
    expandedId.value = null
    detail.value = null
    detailError.value = null
    detailLoading.value = false
    actionError.value = null
    actionNotice.value = null
    detailRequestSeq += 1
  }

  const loadApprovalDetail = async (id: string, force = false): Promise<void> => {
    if (!force && detail.value?.id === id) return
    const requestId = ++detailRequestSeq
    detailLoading.value = true
    detailError.value = null
    if (detail.value?.id !== id) detail.value = null
    try {
      const loadedApproval = await apiClient.getSendApproval(id)
      if (requestId !== detailRequestSeq) return
      detail.value = loadedApproval
    } catch (error) {
      if (requestId !== detailRequestSeq) return
      detailError.value = errorMessage(error, '无法读取审批详情')
    } finally {
      if (requestId === detailRequestSeq) detailLoading.value = false
    }
  }

  const updateEvent = async (state: NotificationEventUpdate): Promise<void> => {
    const event = selectedEvent.value
    if (!event || updatingEventId.value || listLoading.value) return
    const eventId = event.id
    updatingEventId.value = eventId
    actionError.value = null
    try {
      const updated = await markNotificationEvent(eventId, state)
      const index = events.value.findIndex(item => item.id === updated.id)
      if (index >= 0) events.value.splice(index, 1, updated)
    } catch (error) {
      // 已读/已处理失败不阻断展开，只在展开区提示。
      if (expandedId.value === eventId) actionError.value = errorMessage(error, '无法更新通知状态')
    } finally {
      updatingEventId.value = null
    }
  }

  const expand = (id: string): void => {
    if (expandedId.value === id) {
      collapse()
      return
    }
    collapse()
    expandedId.value = id
    const event = events.value.find(item => item.id === id)
    if (event) {
      if (event.state === 'UNREAD') void updateEvent('READ')
      return
    }
    if (approvals.value.some(item => item.id === id)) void loadApprovalDetail(id)
  }

  const loadPage = async (targetPage: number, append: boolean): Promise<void> => {
    const category = activeCategoryId.value
    const categoryMeta = categoryById(category)
    if (categoryMeta.source === 'unavailable') {
      listRequestSeq += 1
      approvals.value = []
      events.value = []
      total.value = 0
      page.value = 0
      loaded.value = true
      endReached.value = true
      listLoading.value = false
      loadingMore.value = false
      listError.value = null
      return
    }

    const status = approvalStatusForCategory(category)
    const requestId = ++listRequestSeq
    listError.value = null
    if (append) loadingMore.value = true
    else listLoading.value = true
    try {
      let approvalsTotal: number | null = null
      let approvalRecords: SendApproval[] = []
      let approvalFailure: string | null = null
      let size = pageSize.value
      if (status) {
        try {
          const result = await apiClient.listSendApprovals({
            status,
            page: targetPage,
            pageSize: size
          })
          if (requestId !== listRequestSeq) return
          approvalsTotal = result.total
          approvalRecords = result.records
          size = result.pageSize || size
        } catch (error) {
          if (requestId !== listRequestSeq) return
          approvalFailure = `发信审批：${errorMessage(error, '无法读取')}`
        }
      }

      const offset = (targetPage - 1) * size
      const eventCategory = category === 'all' || category === 'connection-failure' || category === 'security-access'
        ? category
        : null
      let eventRecords: NotificationEvent[] = []
      let eventsTotal = 0
      let eventFailure: string | null = null
      if (eventCategory) {
        // 审批源失败时无法得知审批占用的行数，按通知事件自身分页继续展示。
        const eventOffset = approvalsTotal === null ? offset : Math.max(0, offset - approvalsTotal)
        const remaining = approvalsTotal === null ? size : Math.max(1, size - approvalRecords.length)
        try {
          const eventPage = await listNotificationEvents(eventCategory, eventOffset, remaining)
          if (requestId !== listRequestSeq) return
          eventRecords = eventPage.records.slice(0, remaining)
          eventsTotal = eventPage.total
        } catch (error) {
          if (requestId !== listRequestSeq) return
          eventFailure = `通知事件：${errorMessage(error, '无法读取')}`
        }
      }

      const failures = [approvalFailure, eventFailure].filter((message): message is string => Boolean(message))
      listError.value = failures.length ? failures.join('；') : null
      const combinedTotal = (approvalsTotal ?? 0) + eventsTotal
      const nextApprovals = append ? mergeApprovals(approvals.value, approvalRecords) : approvalRecords
      const nextEvents = append ? mergeEvents(events.value, eventRecords) : eventRecords
      const added = nextApprovals.length + nextEvents.length - itemCount.value
      approvals.value = nextApprovals
      events.value = nextEvents
      total.value = combinedTotal
      page.value = targetPage
      pageSize.value = size
      loaded.value = true
      // 去重后没有新增，或已覆盖全部记录时停止继续加载。
      endReached.value = added <= 0
        || nextApprovals.length + nextEvents.length >= combinedTotal
      if (status === 'PENDING' && approvalsTotal !== null) {
        adminStore.setPendingApprovalCount(approvalsTotal)
      }
    } catch (error) {
      if (requestId !== listRequestSeq) return
      listError.value = errorMessage(error, '无法读取通知')
      if (!append) {
        approvals.value = []
        events.value = []
        total.value = 0
        loaded.value = true
        endReached.value = true
      }
    } finally {
      if (requestId === listRequestSeq) {
        listLoading.value = false
        loadingMore.value = false
      }
    }
  }

  const loadFirstPage = async (): Promise<void> => {
    listRequestSeq += 1
    approvals.value = []
    events.value = []
    total.value = 0
    page.value = 0
    loaded.value = false
    endReached.value = false
    listLoading.value = false
    loadingMore.value = false
    listError.value = null
    collapse()
    await loadPage(1, false)
  }

  const ensureLoaded = async (): Promise<void> => {
    if (loaded.value) return
    await loadFirstPage()
  }

  const selectCategory = async (id: NotificationCategoryId): Promise<void> => {
    if (id === activeCategoryId.value && loaded.value) return
    activeCategoryId.value = id
    await loadFirstPage()
  }

  const refresh = async (): Promise<void> => {
    await loadFirstPage()
    if (activeCategoryId.value !== 'pending') void loadPendingCount()
  }

  const loadMore = async (): Promise<void> => {
    if (!hasMore.value || listLoading.value || loadingMore.value) return
    await loadPage(page.value + 1, true)
  }

  const clearHighlight = (): void => {
    highlightId.value = null
  }

  const focusOn = async (id: string): Promise<boolean> => {
    if (!hasItem(id)) {
      const shouldReload = activeCategoryId.value !== 'all' || !loaded.value
      if (shouldReload) {
        // 无法按 id 判断来源分类，统一到「全部」里按页查找。
        await selectCategory('all')
      } else {
        await loadFirstPage()
      }
    }

    let found = hasItem(id)
    let guard = 0
    while (!found && hasMore.value && guard < MAX_FOCUS_PAGES) {
      await loadMore()
      found = hasItem(id)
      guard += 1
    }
    if (!found) return false

    expandedId.value = null
    expand(id)
    highlightId.value = id
    return true
  }

  const open = (options: OpenNotificationsOptions = {}): void => {
    isOpen.value = true
    void loadPendingCount()
    if (options.focusId) {
      void focusOn(options.focusId)
      return
    }
    if (options.category) {
      void selectCategory(options.category)
      return
    }
    void ensureLoaded()
  }

  const close = (): void => {
    isOpen.value = false
  }

  const toggle = (): void => {
    if (isOpen.value) close()
    else open()
  }

  watch(() => adminStore.lastApprovalDecision, (updated) => {
    if (!updated) return
    pendingCountRequestSeq += 1
    if (listLoading.value || loadingMore.value) {
      listRequestSeq += 1
      listLoading.value = false
      loadingMore.value = false
      if (isOpen.value) void refresh()
      else loaded.value = false
    }
    const index = approvals.value.findIndex(item => item.id === updated.id)
    if (index >= 0) {
      // 决策后就地更新（含状态说明），下次刷新或切分类时再按筛选条件移除。
      approvals.value.splice(index, 1, updated)
    }
    if (expandedId.value === updated.id) {
      detailRequestSeq += 1
      detail.value = updated
      detailError.value = null
      detailLoading.value = false
    }
  }, { flush: 'sync' })

  const decisionNotice = (kind: 'approve' | 'reject' | 'retry', updated: SendApproval): string => {
    if (kind === 'approve') {
      if (updated.status === 'SUBMITTED') return '已批准并发送。'
      if (updated.status === 'FAILED' || updated.status === 'UNKNOWN') {
        return '已批准，但发送结果失败或未知，请查看执行结果。'
      }
      return '已批准，等待服务端提交。'
    }
    if (kind === 'reject') {
      return updated.status === 'REJECTED' ? '已驳回该发信请求。' : '已处理该发信请求。'
    }
    if (updated.status === 'SUBMITTED') return '已重新提交并发送。'
    if (updated.status === 'FAILED' || updated.status === 'UNKNOWN') {
      return '重新提交未成功，请查看执行结果。'
    }
    return '已重新提交，等待服务端处理。'
  }

  const decide = async (kind: 'approve' | 'reject' | 'retry', reason = ''): Promise<void> => {
    const current = selectedApproval.value
    if (!current || activeAction.value) return
    const approvalId = current.id
    activeAction.value = kind
    actionError.value = null
    actionNotice.value = null
    // 决策期间不让迟到的列表/详情响应覆盖本次结果。
    listRequestSeq += 1
    detailRequestSeq += 1
    detailLoading.value = false
    // 被作废的加载不会再走 finally，这里手动收起加载态。
    listLoading.value = false
    loadingMore.value = false
    try {
      let updated: SendApproval
      if (kind === 'approve') {
        updated = await adminStore.approve(approvalId, current.status)
      } else if (kind === 'reject') {
        const trimmed = reason.trim()
        updated = await adminStore.reject(approvalId, trimmed ? { reason: trimmed } : {}, current.status)
      } else {
        updated = await adminStore.retry(approvalId, current.status)
      }

      if (expandedId.value === approvalId) {
        detail.value = updated
        detailError.value = null
        detailLoading.value = false
        actionNotice.value = decisionNotice(kind, updated)
      }
      ElMessage.success(actionNotice.value || '已处理该通知')
    } catch (error) {
      const message = errorMessage(error, kind === 'approve'
        ? '批准发信失败'
        : kind === 'reject' ? '驳回发信失败' : '重新提交审批失败')
      if (expandedId.value === approvalId) actionError.value = message
      ElMessage.error(message)
    } finally {
      activeAction.value = null
    }
  }

  const reloadDetail = (): void => {
    if (expandedId.value) void loadApprovalDetail(expandedId.value, true)
  }

  const downloadAttachment = async (attachment: SendApprovalAttachment): Promise<void> => {
    const current = selectedApproval.value
    if (!current || downloadingAttachmentId.value !== null) return
    downloadingAttachmentId.value = attachment.id
    try {
      await apiClient.downloadApprovalAttachment(current.id, attachment.id, attachment.fileName)
    } catch (error) {
      ElMessage.error(errorMessage(error, '附件下载失败'))
    } finally {
      downloadingAttachmentId.value = null
    }
  }

  const reset = (): void => {
    isOpen.value = false
    listRequestSeq += 1
    activeCategoryId.value = DEFAULT_NOTIFICATION_CATEGORY
    approvals.value = []
    events.value = []
    total.value = 0
    page.value = 0
    pageSize.value = PAGE_SIZE
    loaded.value = false
    listLoading.value = false
    loadingMore.value = false
    listError.value = null
    endReached.value = false
    highlightId.value = null
    updatingEventId.value = null
    downloadingAttachmentId.value = null
    activeAction.value = null
    pendingCountRequestSeq += 1
    collapse()
  }

  return {
    isOpen,
    activeCategoryId,
    activeCategory,
    pendingCount,
    approvals,
    events,
    total,
    page,
    pageSize,
    loaded,
    listLoading,
    loadingMore,
    listError,
    endReached,
    itemCount,
    hasMore,
    expandedId,
    highlightId,
    detail,
    detailLoading,
    detailError,
    selectedApproval,
    selectedEvent,
    detailLoaded,
    activeAction,
    actionError,
    actionNotice,
    updatingEventId,
    downloadingAttachmentId,
    open,
    close,
    toggle,
    ensureLoaded,
    selectCategory,
    refresh,
    loadMore,
    loadPendingCount,
    expand,
    collapse,
    loadApprovalDetail,
    updateEvent,
    decide,
    reloadDetail,
    downloadAttachment,
    clearHighlight,
    reset
  }
})
