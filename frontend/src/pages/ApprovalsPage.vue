<script setup lang="ts">
import { ElMessage } from 'element-plus'
import { Check, Download, Loader2, RefreshCw, ShieldCheck, XCircle } from 'lucide-vue-next'
import { computed, onMounted, ref, watch } from 'vue'
import * as apiClient from '../api/client'
import { useMailboxAdminStore } from '../stores/mailboxAdminStore'
import { useMailStore } from '../stores/mailStore'
import type { SendApproval, SendApprovalAttachment, SendApprovalStatus } from '../types/mail'
import { approvalStatusLabel, approvalStatusTone } from '../views/notifications/notificationMeta'

/**
 * 发信审批独立入口。
 *
 * Agent 用「逐封审批」的 Key 请求发信时，Core 只落一条待审批请求，不直接投递。
 * 这个页面是这些请求的队列与历史：可以在这里批准、驳回、重试，也可以翻看已处理记录。
 * 通知抽屉里的「待审批发信」是同一份数据的快捷视图，两者共用 mailboxAdminStore。
 */

const adminStore = useMailboxAdminStore()
const mailStore = useMailStore()

const expandedId = ref<string | null>(null)
const detailLoadingId = ref<string | null>(null)
const actionId = ref<string | null>(null)
const actionKind = ref<'approve' | 'reject' | 'retry' | null>(null)
const rejectReasons = ref<Record<string, string>>({})
const downloadingId = ref<number | null>(null)

const statusOptions: Array<{ value: SendApprovalStatus | 'ALL'; label: string }> = [
  { value: 'PENDING', label: '待审批' },
  { value: 'APPROVED', label: '已批准' },
  { value: 'SUBMITTING', label: '正在提交' },
  { value: 'SUBMITTED', label: '已发送' },
  { value: 'FAILED', label: '发送失败' },
  { value: 'UNKNOWN', label: '结果未知' },
  { value: 'REJECTED', label: '已拒绝' },
  { value: 'CANCELLED', label: '已取消' },
  { value: 'ALL', label: '全部' }
]

const accounts = computed(() => mailStore.mailAccounts)
const mailboxSelection = computed({
  get: () => adminStore.approvalMailboxFilter ?? 0,
  set: (value: number) => {
    adminStore.approvalMailboxFilter = value || undefined
  }
})

const totalPages = computed(() =>
  Math.max(1, Math.ceil(adminStore.approvalTotal / adminStore.approvalPageSize)))

const filterLabel = computed(() =>
  statusOptions.find(option => option.value === adminStore.approvalStatusFilter)?.label ?? '全部')

const emptyText = computed(() => adminStore.approvalStatusFilter === 'PENDING'
  ? '没有待审批的发信请求'
  : `没有${filterLabel.value}的记录`)

const detailFor = (approval: SendApproval): SendApproval =>
  adminStore.approvalDetails[approval.id] || approval

const canRetry = (approval: SendApproval): boolean =>
  approval.status === 'FAILED' || approval.status === 'UNKNOWN'

const isPending = (approval: SendApproval): boolean => approval.status === 'PENDING'

const formatTime = (value?: string | null): string =>
  value ? new Date(value).toLocaleString() : '—'

const shortKey = (keyId?: string | null): string =>
  keyId ? `Key ${keyId.slice(0, 12)}` : ''

const fileSizeLabel = (size: number): string => {
  if (!Number.isFinite(size) || size <= 0) return '—'
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${Math.max(1, Math.round(size / 1024))} KB`
  return `${(size / (1024 * 1024)).toFixed(1)} MB`
}

const load = async (status: SendApprovalStatus | 'ALL' = adminStore.approvalStatusFilter, page = 1) => {
  try {
    await adminStore.loadApprovals(status, page, adminStore.approvalPageSize)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '无法读取发信审批')
  }
}

const changeStatus = () => {
  void load(adminStore.approvalStatusFilter, 1)
}

const changeMailbox = () => {
  void load(adminStore.approvalStatusFilter, 1)
}

const changePage = (page: number) => {
  void load(adminStore.approvalStatusFilter, page)
}

watch(() => adminStore.lastApprovalDecision, decision => {
  if (!decision) return
  const matchesMailbox = adminStore.approvalMailboxFilter === undefined
    || adminStore.approvalMailboxFilter === decision.accountId
  if (!matchesMailbox) return
  const status = adminStore.approvalStatusFilter
  const matchesStatus = status === 'ALL' || status === decision.status
  const missingFromCurrentResults = matchesStatus && !adminStore.approvals.some(row => row.id === decision.id)
  if (missingFromCurrentResults || (adminStore.approvals.length === 0 && adminStore.approvalTotal > 0)) {
    void load(status, Math.min(adminStore.approvalPage, totalPages.value))
  }
})

const toggleDetail = async (approval: SendApproval) => {
  if (expandedId.value === approval.id) {
    expandedId.value = null
    return
  }
  expandedId.value = approval.id
  if (adminStore.approvalDetails[approval.id]) return
  detailLoadingId.value = approval.id
  try {
    await adminStore.loadApprovalDetail(approval.id)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '无法读取审批详情')
  } finally {
    detailLoadingId.value = null
  }
}

const runAction = async (
  approval: SendApproval,
  kind: 'approve' | 'reject' | 'retry',
  call: () => Promise<SendApproval>
) => {
  if (actionId.value) return
  actionId.value = approval.id
  actionKind.value = kind
  try {
    await call()
    if (kind === 'approve') ElMessage.success('已批准，服务端开始发送')
    else if (kind === 'reject') ElMessage.success('已驳回，邮件不会发出')
    else ElMessage.success('已重新提交')
    if (kind === 'reject') rejectReasons.value = { ...rejectReasons.value, [approval.id]: '' }
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '审批操作失败')
  } finally {
    actionId.value = null
    actionKind.value = null
  }
}

const approve = (approval: SendApproval) =>
  runAction(approval, 'approve', () => adminStore.approve(approval.id))

const retry = (approval: SendApproval) =>
  runAction(approval, 'retry', () => adminStore.retry(approval.id))

const reject = (approval: SendApproval) =>
  runAction(approval, 'reject', () => adminStore.reject(approval.id, {
    reason: (rejectReasons.value[approval.id] || '').trim() || undefined
  }))

const download = async (approval: SendApproval, attachment: SendApprovalAttachment) => {
  downloadingId.value = attachment.id
  try {
    await apiClient.downloadApprovalAttachment(approval.id, attachment.id, attachment.fileName)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '附件下载失败')
  } finally {
    downloadingId.value = null
  }
}

onMounted(async () => {
  if (mailStore.mailAccounts.length === 0) {
    await mailStore.reloadMailAccounts().catch(() => {
      // 邮箱筛选留空不影响按状态查看审批。
    })
  }
  await load(adminStore.approvalStatusFilter, 1)
})
</script>

<template>
  <section class="approvals-page" aria-label="发信审批">
    <header class="page-head">
      <div class="head-copy">
        <h1>
          <ShieldCheck :size="18" :stroke-width="1.5" aria-hidden="true" />
          发信审批
        </h1>
        <p>
          Agent 通过「逐封审批」的 Key 请求发送的邮件会先停在这里。
          批准后由服务端按该 Key 的权限发送，驳回不会发出。
        </p>
      </div>
      <div class="head-actions">
        <span v-if="adminStore.pendingApprovalCount > 0" class="pending-chip">
          {{ adminStore.pendingApprovalCount }} 项待审批
        </span>
        <button
          type="button"
          class="secondary-btn"
          :disabled="adminStore.approvalsLoading"
          @click="load(adminStore.approvalStatusFilter, adminStore.approvalPage)"
        >
          <RefreshCw :size="14" :stroke-width="1.5" :class="{ spin: adminStore.approvalsLoading }" />
          {{ adminStore.approvalsLoading ? '读取中…' : '刷新' }}
        </button>
      </div>
    </header>

    <div class="toolbar">
      <label>
        <span>状态</span>
        <select v-model="adminStore.approvalStatusFilter" aria-label="按状态筛选" @change="changeStatus">
          <option v-for="option in statusOptions" :key="option.value" :value="option.value">
            {{ option.label }}
          </option>
        </select>
      </label>
      <label>
        <span>邮箱</span>
        <select v-model="mailboxSelection" aria-label="按邮箱筛选" @change="changeMailbox">
          <option :value="0">全部邮箱</option>
          <option v-for="account in accounts" :key="account.id" :value="account.id">
            {{ account.email }}
          </option>
        </select>
      </label>
      <span class="toolbar-count">
        {{ filterLabel }} · 共 {{ adminStore.approvalTotal }} 条
      </span>
    </div>

    <p v-if="adminStore.approvalsError" class="error-text" role="alert">{{ adminStore.approvalsError }}</p>

    <div v-else-if="adminStore.approvalsLoading && adminStore.approvals.length === 0" class="state" role="status">
      <Loader2 :size="18" :stroke-width="1.5" class="spin" aria-hidden="true" />
      正在读取发信审批…
    </div>

    <div v-else-if="adminStore.approvals.length === 0" class="state" role="status">
      {{ emptyText }}
    </div>

    <ul v-else class="approval-list">
      <li v-for="approval in adminStore.approvals" :key="approval.id" class="approval-card">
        <div class="approval-head">
          <div class="approval-title">
            <span class="status-chip" :class="`tone-${approvalStatusTone(approval.status)}`">
              {{ approvalStatusLabel(approval.status) }}
            </span>
            <strong>{{ approval.subject || '（无主题）' }}</strong>
            <span v-if="approval.attempts > 0" class="attempts">已尝试 {{ approval.attempts }} 次</span>
          </div>
          <button type="button" class="link-btn" @click="toggleDetail(approval)">
            {{ expandedId === approval.id ? '收起' : '查看详情' }}
          </button>
        </div>

        <div class="approval-meta">
          <span>发件邮箱：{{ approval.accountEmail }}</span>
          <span>收件人：{{ approval.to.join('、') || '—' }}</span>
          <span v-if="approval.apiKeyId">{{ shortKey(approval.apiKeyId) }}</span>
          <span>请求时间：{{ formatTime(approval.requestedAt) }}</span>
          <span v-if="approval.attachmentCount">附件：{{ approval.attachmentCount }} 个</span>
          <span v-if="approval.decidedAt">处理时间：{{ formatTime(approval.decidedAt) }}</span>
        </div>

        <div v-if="expandedId === approval.id" class="approval-detail">
          <p v-if="detailLoadingId === approval.id" class="hint">正在读取正文与附件…</p>
          <template v-else>
            <p v-if="(detailFor(approval).cc || []).length">抄送：{{ (detailFor(approval).cc || []).join('、') }}</p>
            <p v-if="(detailFor(approval).bcc || []).length">密送：{{ (detailFor(approval).bcc || []).join('、') }}</p>
            <pre class="mail-body">{{ detailFor(approval).contentText || '（正文为空）' }}</pre>
            <div v-if="(detailFor(approval).attachments || []).length" class="attachment-list">
              <span>附件：</span>
              <button
                v-for="attachment in detailFor(approval).attachments"
                :key="attachment.id"
                type="button"
                class="attachment-link"
                :disabled="downloadingId === attachment.id"
                @click="download(approval, attachment)"
              >
                <Download :size="12" :stroke-width="1.5" aria-hidden="true" />
                {{ attachment.fileName }}（{{ fileSizeLabel(attachment.fileSize) }}）
              </button>
            </div>
            <p v-if="approval.executionStatus" class="execution-line">
              执行状态：{{ approval.executionStatus }}
              <span v-if="approval.executionError" class="error-text">{{ approval.executionError }}</span>
            </p>
          </template>
        </div>

        <p v-if="approval.rejectionReason" class="reason-line">拒绝原因：{{ approval.rejectionReason }}</p>
        <p v-if="approval.cancelReason" class="reason-line">取消原因：{{ approval.cancelReason }}</p>

        <div v-if="isPending(approval)" class="approval-actions">
          <button
            type="button"
            class="primary-btn"
            :disabled="actionId !== null"
            @click="approve(approval)"
          >
            <Check :size="14" :stroke-width="1.5" />
            {{ actionId === approval.id && actionKind === 'approve' ? '批准中…' : '批准并发送' }}
          </button>
          <input
            v-model="rejectReasons[approval.id]"
            class="reject-input"
            maxlength="200"
            :placeholder="'驳回原因（可选）'"
            :aria-label="`驳回 ${approval.subject || '这封邮件'} 的原因`"
            :disabled="actionId !== null"
          />
          <button
            type="button"
            class="danger-btn"
            :disabled="actionId !== null"
            @click="reject(approval)"
          >
            <XCircle :size="14" :stroke-width="1.5" />
            {{ actionId === approval.id && actionKind === 'reject' ? '驳回中…' : '驳回' }}
          </button>
        </div>

        <div v-else-if="canRetry(approval)" class="approval-actions">
          <button
            type="button"
            class="secondary-btn"
            :disabled="actionId !== null"
            @click="retry(approval)"
          >
            <RefreshCw :size="14" :stroke-width="1.5" />
            {{ actionId === approval.id && actionKind === 'retry' ? '重新提交中…' : '重新提交' }}
          </button>
          <span class="hint">仅对发送失败或结果未知的请求开放。</span>
        </div>
      </li>
    </ul>

    <div v-if="adminStore.approvalTotal > adminStore.approvalPageSize" class="pagination-row">
      <span>第 {{ adminStore.approvalPage }} / {{ totalPages }} 页 · 共 {{ adminStore.approvalTotal }} 条</span>
      <div class="pagination-actions">
        <button type="button" :disabled="adminStore.approvalPage <= 1" @click="changePage(adminStore.approvalPage - 1)">上一页</button>
        <button type="button" :disabled="adminStore.approvalPage >= totalPages" @click="changePage(adminStore.approvalPage + 1)">下一页</button>
      </div>
    </div>
  </section>
</template>

<style scoped>
.approvals-page {
  flex: 1;
  min-width: 0;
  height: 100%;
  overflow-y: auto;
  padding: 20px 24px 32px;
  background: var(--bg-app);
}

.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}

.head-copy h1 {
  display: flex;
  align-items: center;
  gap: 7px;
  margin: 0 0 4px;
  font-size: 17px;
  font-weight: 600;
  color: var(--text-primary);
}

.head-copy p {
  margin: 0;
  max-width: 620px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--text-secondary);
}

.head-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.pending-chip {
  padding: 3px 9px;
  border-radius: 999px;
  background: var(--danger-soft);
  color: var(--danger);
  font-size: 11px;
  font-weight: 600;
}

.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--bg-surface);
  margin-bottom: 14px;
}

.toolbar label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--text-secondary);
}

.toolbar select {
  min-height: 30px;
  padding: 2px 8px;
  border: 1px solid var(--border-strong);
  border-radius: 6px;
  background: var(--bg-surface);
  color: var(--text-primary);
  font: inherit;
}

.toolbar-count {
  margin-left: auto;
  font-size: 11px;
  color: var(--text-tertiary);
}

.state {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 48px 0;
  color: var(--text-secondary);
  font-size: 13px;
}

.approval-list {
  display: grid;
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.approval-card {
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--bg-surface);
  padding: 12px 14px;
}

.approval-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.approval-title {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex-wrap: wrap;
}

.approval-title strong {
  font-size: 13px;
  font-weight: 600;
  color: var(--text-primary);
}

.status-chip {
  padding: 2px 7px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  white-space: nowrap;
}

.tone-pending { background: var(--warning-soft); color: var(--warning-strong); }
.tone-success { background: var(--success-soft); color: var(--success-strong); }
.tone-danger { background: var(--danger-soft); color: var(--danger); }
.tone-info { background: var(--bg-hover); color: var(--text-secondary); }

.attempts {
  font-size: 11px;
  color: var(--text-tertiary);
}

.approval-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  margin-top: 6px;
  font-size: 11px;
  color: var(--text-tertiary);
}

.approval-detail {
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px dashed var(--border);
  font-size: 12px;
  color: var(--text-secondary);
}

.approval-detail p {
  margin: 0 0 6px;
}

.mail-body {
  margin: 8px 0;
  padding: 10px;
  max-height: 260px;
  overflow: auto;
  border-radius: 8px;
  background: var(--bg-hover);
  font-family: var(--font-mono);
  font-size: 11.5px;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--text-primary);
}

.attachment-list {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
}

.attachment-link {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: 1px solid var(--border);
  border-radius: 6px;
  background: transparent;
  color: var(--text-secondary);
  font-size: 11px;
  padding: 3px 8px;
  cursor: pointer;
}

.attachment-link:hover { background: var(--bg-hover); color: var(--text-primary); }

.execution-line {
  font-size: 11px;
  color: var(--text-tertiary);
}

.reason-line {
  margin: 6px 0 0;
  font-size: 11px;
  color: var(--danger);
}

.approval-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 10px;
  padding-top: 10px;
  border-top: 1px solid var(--border);
}

.reject-input {
  flex: 1;
  min-width: 180px;
  min-height: 32px;
  padding: 4px 9px;
  border: 1px solid var(--border-strong);
  border-radius: 6px;
  background: var(--bg-surface);
  color: var(--text-primary);
  font: inherit;
  font-size: 12px;
}

.primary-btn,
.secondary-btn,
.danger-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 32px;
  padding: 0 12px;
  border-radius: 8px;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.primary-btn { border: 0; background: var(--text-primary); color: var(--bg-surface); }
.secondary-btn { border: 1px solid var(--border-strong); background: var(--bg-surface); color: var(--text-secondary); }
.danger-btn { border: 1px solid var(--danger); background: var(--danger-soft); color: var(--danger); }

.primary-btn:disabled,
.secondary-btn:disabled,
.danger-btn:disabled {
  opacity: .55;
  cursor: not-allowed;
}

.link-btn {
  border: 0;
  background: transparent;
  color: var(--text-secondary);
  font-size: 12px;
  cursor: pointer;
  padding: 2px 4px;
}

.link-btn:hover { color: var(--text-primary); }

.hint {
  font-size: 11px;
  color: var(--text-tertiary);
}

.error-text { color: var(--danger); font-size: 12px; }

.pagination-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 14px;
  font-size: 11px;
  color: var(--text-tertiary);
}

.pagination-actions {
  display: flex;
  gap: 6px;
}

.pagination-actions button {
  border: 1px solid var(--border-strong);
  border-radius: 6px;
  background: var(--bg-surface);
  color: var(--text-secondary);
  font-size: 11px;
  padding: 4px 10px;
  cursor: pointer;
}

.pagination-actions button:disabled { opacity: .5; cursor: not-allowed; }

.spin { animation: spin 1s linear infinite; }

@keyframes spin {
  to { transform: rotate(360deg); }
}
</style>
