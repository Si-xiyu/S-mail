<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { computed, onMounted, ref } from 'vue'
import * as apiClient from '../api/client'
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

/**
 * 通知空间。
 *
 * 目前只有发信审批有真实接口，因此所有数据都来自 api/client.ts 的审批封装：
 * 列表用 listSendApprovals，详情用 getSendApproval，操作用 approve/reject/retry。
 * 其余分类显式显示「数据源尚未接入」，不生成任何占位条目。
 */
const activeCategoryId = ref<NotificationCategoryId>(DEFAULT_NOTIFICATION_CATEGORY)
const activeCategory = computed(() => categoryById(activeCategoryId.value))

const approvals = ref<SendApproval[]>([])
const total = ref(0)
const page = ref(1)
const pageSize = ref(20)
const listLoading = ref(false)
const listError = ref<string | null>(null)

const pendingCount = ref(0)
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
    if (requestId === pendingCountRequestSeq) pendingCount.value = result.total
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
  const status = approvalStatusForCategory(activeCategoryId.value)
  if (!status) return
  const requestId = ++listRequestSeq
  listLoading.value = true
  listError.value = null
  try {
    const result = await apiClient.listSendApprovals({
      status,
      page: targetPage,
      pageSize: pageSize.value
    })
    if (requestId !== listRequestSeq) return
    approvals.value = result.records
    total.value = result.total
    page.value = result.page
    pageSize.value = result.pageSize || pageSize.value
    if (status === 'PENDING') pendingCount.value = result.total

    const stillListed = selectedId.value
      && result.records.some(item => item.id === selectedId.value)
    if (stillListed) return
    const first = result.records[0]
    if (first) await selectApproval(first.id)
    else resetDetail()
  } catch (error) {
    if (requestId !== listRequestSeq) return
    listError.value = errorMessage(error, '无法读取发信审批')
    approvals.value = []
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
  total.value = 0
  page.value = 1
  resetDetail()
  if (approvalStatusForCategory(id)) void loadList(1)
}

const refresh = () => {
  if (!approvalStatusForCategory(activeCategoryId.value)) return
  void loadList(page.value)
  if (activeCategoryId.value !== 'pending') void loadPendingCount()
}

const goToPage = (target: number) => {
  const next = Math.min(Math.max(1, target), totalPages.value)
  if (next === page.value) return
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
    pendingCount.value = Math.max(0, pendingCount.value - 1)
  } else if (!wasPending && updated.status === 'PENDING') {
    pendingCount.value += 1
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
      :total="total"
      :page="page"
      :page-size="pageSize"
      :loading="listLoading"
      :error="listError"
      :selected-id="selectedId"
      @select="selectApproval"
      @refresh="refresh"
      @previous-page="goToPage(page - 1)"
      @next-page="goToPage(page + 1)"
    />

    <NotificationDetail
      :category="activeCategory"
      :approval="selectedApproval"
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
