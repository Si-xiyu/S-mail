<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, onMounted, ref } from 'vue'
import * as apiClient from '../api/client'
import { listNotificationEvents, markNotificationEvent, type NotificationEvent, type NotificationEventUpdate } from '../api/notifications'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
import type { SendApproval, SendApprovalAttachment } from '../types/mail'
import NotificationDetail from '../views/notifications/NotificationDetail.vue'
import NotificationList from '../views/notifications/NotificationList.vue'
import NotificationsSidebar from '../views/notifications/NotificationsSidebar.vue'
import {
  DEFAULT_NOTIFICATION_CATEGORY,
  NOTIFICATION_CATEGORIES,
  approvalStatusForCategory,
  categoryById,
  type NotificationCategoryId
} from '../views/notifications/notificationMeta'

const activeCategoryId = ref<NotificationCategoryId>(DEFAULT_NOTIFICATION_CATEGORY)
const activeCategory = computed(() => categoryById(activeCategoryId.value))
const adminStore = useMailboxAdminStore()
// 角标与 AppRail 共用 store 计数，处理后立即同步，避免切走后仍显示旧待审批数。
const pendingCount = computed(() => adminStore.pendingApprovalCount)

const approvals = ref<SendApproval[]>([])
const events = ref<NotificationEvent[]>([])
const updatingEventId = ref<string | null>(null)
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const listLoading = ref(false)
const listError = ref<string | null>(null)

const setPendingCount = (count: number) => adminStore.setPendingApprovalCount(count)
const selectedId = ref<string | null>(null)
const detail = ref<SendApproval | null>(null)
const detailLoading = ref(false)
const detailError = ref<string | null>(null)

const activeAction = ref<'approve' | 'reject' | 'retry' | null>(null)
const actionError = ref<string | null>(null)
const actionNotice = ref<string | null>(null)
const downloadingAttachmentId = ref<number | null>(null)

let listRequestSeq = 0
let detailRequestSeq = 0
let pendingCountRequestSeq = 0

const selectedApproval = computed<SendApproval | null>(() => {
  if (detail.value && detail.value.id === selectedId.value) return detail.value
  return approvals.value.find(item => item.id === selectedId.value) ?? null
})

const selectedEvent = computed(() => events.value.find(item => item.id === selectedId.value) ?? null)
const detailLoaded = computed(() =>
  Boolean(detail.value && detail.value.id === selectedId.value))

const totalPages = computed(() => Math.max(1, Math.ceil(total.value / Math.max(1, pageSize.value))))

const errorMessage = (error: unknown, fallback: string): string =>
  error instanceof Error && error.message ? error.message : fallback

const resetDetail = () => {
  selectedId.value = null
  detail.value = null
  detailError.value = null
  detailLoading.value = false
  actionError.value = null
  actionNotice.value = null
  detailRequestSeq += 1
}

const loadPendingCount = async () => {
  const requestId = ++pendingCountRequestSeq
  try {
    const result = await apiClient.listSendApprovals({ status: 'PENDING', page: 1, pageSize: 1 })
    if (requestId === pendingCountRequestSeq) setPendingCount(result.total)
  } catch {
    // 待审批角标不是阻断项；列表与详情仍可独立重试。
  }
}

const selectApproval = async (id: string, force = false) => {
  if (!force && selectedId.value === id && detail.value?.id === id) return
  selectedId.value = id
  if (detail.value?.id !== id) detail.value = null
  actionError.value = null
  actionNotice.value = null
  const requestId = ++detailRequestSeq
  detailLoading.value = true
  detailError.value = null
  try {
    const loaded = await apiClient.getSendApproval(id)
    if (requestId !== detailRequestSeq) return
    detail.value = loaded
  } catch (error) {
    if (requestId !== detailRequestSeq) return
    detailError.value = errorMessage(error, '无法读取审批详情')
  } finally {
    if (requestId === detailRequestSeq) detailLoading.value = false
  }
}

const loadList = async (targetPage: number) => {
  const category = activeCategoryId.value
  const status = approvalStatusForCategory(category)
  if (categoryById(category).source === 'unavailable') return
  const requestId = ++listRequestSeq
  listLoading.value = true
  listError.value = null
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
    const lastPage = Math.max(1, Math.ceil(combinedTotal / Math.max(1, size)))
    if (targetPage > lastPage && combinedTotal > 0) {
      await loadList(lastPage)
      return
    }
    approvals.value = approvalRecords
    events.value = eventRecords
    total.value = combinedTotal
    page.value = targetPage
    pageSize.value = size
    if (status === 'PENDING' && approvalsTotal !== null) setPendingCount(approvalsTotal)

    const stillListed = selectedId.value
      && (approvalRecords.some(item => item.id === selectedId.value)
        || eventRecords.some(item => item.id === selectedId.value))
    if (stillListed) return
    const first = approvalRecords[0]
    if (first) await selectApproval(first.id)
    else if (eventRecords[0]) selectNotification(eventRecords[0].id)
    else resetDetail()
  } catch (error) {
    if (requestId !== listRequestSeq) return
    listError.value = errorMessage(error, '无法读取通知')
    approvals.value = []
    events.value = []
    total.value = 0
  } finally {
    if (requestId === listRequestSeq) listLoading.value = false
  }
}

const selectCategory = (id: NotificationCategoryId) => {
  if (id === activeCategoryId.value) return
  activeCategoryId.value = id
  listRequestSeq += 1
  listLoading.value = false
  listError.value = null
  approvals.value = []
  events.value = []
  total.value = 0
  page.value = 1
  resetDetail()
  void loadList(1)
}

const refresh = () => {
  if (updatingEventId.value) return
  void loadList(page.value)
  if (activeCategoryId.value !== 'pending') void loadPendingCount()
}

const selectNotification = (id: string) => {
  if (!events.value.some(item => item.id === id)) {
    void selectApproval(id)
    return
  }
  resetDetail()
  selectedId.value = id
}

const updateEvent = async (state: NotificationEventUpdate) => {
  const event = selectedEvent.value
  if (!event || updatingEventId.value || listLoading.value) return
  updatingEventId.value = event.id
  actionError.value = null
  try {
    const updated = await markNotificationEvent(event.id, state)
    const index = events.value.findIndex(item => item.id === updated.id)
    if (index >= 0) events.value.splice(index, 1, updated)
  } catch (error) {
    if (selectedId.value === event.id) actionError.value = errorMessage(error, '无法更新通知状态')
  } finally {
    updatingEventId.value = null
  }
}

const goToPage = (target: number) => {
  const next = Math.min(Math.max(1, target), totalPages.value)
  if (next === page.value || updatingEventId.value) return
  void loadList(next)
}

const applyUpdatedApproval = (updated: SendApproval, wasPending: boolean) => {
  const index = approvals.value.findIndex(item => item.id === updated.id)
  const stillMatches = activeCategoryId.value === 'all' || updated.status === 'PENDING'
  if (index >= 0) {
    if (stillMatches) approvals.value.splice(index, 1, updated)
    else {
      approvals.value.splice(index, 1)
      total.value = Math.max(0, total.value - 1)
    }
  }
  if (wasPending && updated.status !== 'PENDING') {
    setPendingCount(pendingCount.value - 1)
  } else if (!wasPending && updated.status === 'PENDING') {
    setPendingCount(pendingCount.value + 1)
  }
}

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

const decide = async (kind: 'approve' | 'reject' | 'retry', reason = '') => {
  const current = selectedApproval.value
  if (!current || activeAction.value) return
  const approvalId = current.id
  const wasPending = current.status === 'PENDING'
  activeAction.value = kind
  actionError.value = null
  actionNotice.value = null
  // 决策期间不让迟到的列表/详情响应覆盖本次结果。
  listRequestSeq += 1
  detailRequestSeq += 1
  try {
    let updated: SendApproval
    if (kind === 'approve') {
      updated = await apiClient.approveSendApproval(approvalId)
    } else if (kind === 'reject') {
      const trimmed = reason.trim()
      updated = await apiClient.rejectSendApproval(approvalId, trimmed ? { reason: trimmed } : {})
    } else {
      updated = await apiClient.retrySendApproval(approvalId)
    }

    applyUpdatedApproval(updated, wasPending)
    if (selectedId.value === approvalId) {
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
    if (selectedId.value === approvalId) actionError.value = message
    ElMessage.error(message)
  } finally {
    activeAction.value = null
  }
}

const reloadDetail = () => {
  if (selectedId.value) void selectApproval(selectedId.value, true)
}

const handleDownload = async (attachment: SendApprovalAttachment) => {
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

onMounted(() => {
  void loadPendingCount()
  void loadList(1)
})
</script>

<template>
  <section class="notifications-page" aria-label="通知">
    <NotificationsSidebar
      :active-id="activeCategoryId"
      :pending-count="pendingCount"
      :categories="NOTIFICATION_CATEGORIES"
      @select="selectCategory"
    />

    <NotificationList
      :category="activeCategory"
      :approvals="approvals"
      :events="events"
      :total="total"
      :page="page"
      :page-size="pageSize"
      :loading="listLoading"
      :error="listError"
      :selected-id="selectedId"
      @select="selectNotification"
      @refresh="refresh"
      @previous-page="goToPage(page - 1)"
      @next-page="goToPage(page + 1)"
    />

    <NotificationDetail
      :category="activeCategory"
      :approval="selectedApproval"
      :event="selectedEvent"
      :event-busy="listLoading || updatingEventId !== null"
      :detail-loaded="detailLoaded"
      :loading="detailLoading"
      :error="detailError"
      :action="activeAction"
      :action-error="actionError"
      :action-notice="actionNotice"
      :downloading-attachment-id="downloadingAttachmentId"
      @approve="decide('approve')"
      @reject="reason => decide('reject', reason)"
      @retry="decide('retry')"
      @reload="reloadDetail"
      @download="handleDownload"
      @mark-event="updateEvent"
    />
  </section>
</template>

<style scoped>
.notifications-page {
  flex: 1;
  min-width: 0;
  height: 100%;
  display: flex;
  background: var(--bg-app);
  overflow: hidden;
}
</style>
