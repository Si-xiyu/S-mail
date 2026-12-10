<script setup lang="ts">
import { AlertTriangle, BellOff, Download, Inbox, Loader2, Paperclip, ShieldCheck } from 'lucide-vue-next'
import { computed, ref, watch } from 'vue'
import type { SendApproval, SendApprovalAttachment } from '../../types/mail'
import type { NotificationEvent, NotificationEventUpdate } from '../../api/notifications'
import {
  approvalStatusLabel,
  approvalStatusTone,
  eventStateLabels,
  eventSummary,
  eventTitle,
  formatDateTime,
  shortKeyId,
  type NotificationCategoryMeta
} from './notificationMeta'

const props = defineProps<{
  category: NotificationCategoryMeta
  approval: SendApproval | null
  event: NotificationEvent | null
  eventBusy: boolean
  detailLoaded: boolean
  loading: boolean
  error: string | null
  action: 'approve' | 'reject' | 'retry' | null
  actionError: string | null
  actionNotice: string | null
  downloadingAttachmentId: number | null
  /** 抽屉内展开时使用：去掉固定宽度与独立滚动，交给外层单列列表。 */
  inline?: boolean
}>()

const emit = defineEmits<{
  approve: []
  reject: [reason: string]
  retry: []
  reload: []
  download: [attachment: SendApprovalAttachment]
  'mark-event': [state: NotificationEventUpdate]
}>()

const rejectReason = ref('')
const busy = computed(() => props.action !== null)

watch(() => props.approval?.id, () => {
  rejectReason.value = ''
})

const bodyText = computed(() => props.approval?.contentText || '')
const attachments = computed(() => props.approval?.attachments || [])
const recipients = computed(() => props.approval?.to || [])
const cc = computed(() => props.approval?.cc || [])
const bcc = computed(() => props.approval?.bcc || [])

const isPending = computed(() => props.approval?.status === 'PENDING')
const canRetry = computed(() =>
  props.approval?.status === 'FAILED' || props.approval?.status === 'UNKNOWN')
const isDecided = computed(() =>
  Boolean(props.approval) && !isPending.value && !canRetry.value)

const submitReject = () => {
  if (busy.value) return
  emit('reject', rejectReason.value.trim())
}

const fileSizeLabel = (size: number): string => {
  if (!Number.isFinite(size) || size <= 0) return '—'
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${Math.max(1, Math.round(size / 1024))} KB`
  return `${(size / (1024 * 1024)).toFixed(1)} MB`
}
</script>

<template>
  <section
    class="notification-detail-pane"
    :class="{ inline: props.inline }"
    :aria-label="`${category.label}详情`"
  >
    <div v-if="category.source === 'unavailable'" class="detail-empty" role="status">
      <BellOff :size="28" :stroke-width="1.25" aria-hidden="true" />
      <h2>数据源尚未接入</h2>
      <p>
        {{ category.label }}还没有可用的数据来源，因此这里没有详情可显示，
        也没有可执行的操作。接入后，对应的重新授权、续期或排查入口会出现在这里。
      </p>
    </div>

    <template v-else-if="event">
      <header class="detail-head">
        <h2>{{ eventTitle(event) }}</h2>
        <p class="detail-subtitle">{{ eventSummary(event) }} · {{ formatDateTime(event.occurredAt) }}</p>
      </header>
      <div class="detail-scroll">
        <section class="action-card" aria-label="通知状态">
          <p>{{ eventStateLabels[event.state] }}</p>
          <p v-if="actionError" class="error-text" role="alert">{{ actionError }}</p>
          <div v-if="event.state !== 'HANDLED'" class="action-buttons">
            <button v-if="event.state === 'UNREAD'" type="button" class="secondary-btn"
                    :disabled="eventBusy" @click="emit('mark-event', 'READ')">标为已读</button>
            <button type="button" class="primary-btn"
                    :disabled="eventBusy" @click="emit('mark-event', 'HANDLED')">标为已处理</button>
          </div>
        </section>
      </div>
    </template>

    <div v-else-if="!approval && loading" class="detail-empty" role="status">
      <Loader2 :size="24" :stroke-width="1.5" class="spin" aria-hidden="true" />
      <p>正在读取审批详情…</p>
    </div>

    <div v-else-if="!approval" class="detail-empty" role="status">
      <Inbox :size="28" :stroke-width="1.25" aria-hidden="true" />
      <h2>选择一条通知</h2>
      <p>从中间列表选择一条通知，查看详情和可用操作。</p>
    </div>

    <template v-else>
      <header class="detail-head">
        <div class="detail-title-row">
          <span class="status-chip" :class="`tone-${approvalStatusTone(approval.status)}`">
            {{ approvalStatusLabel(approval.status) }}
          </span>
          <span v-if="approval.attempts > 0" class="attempts">已尝试 {{ approval.attempts }} 次</span>
        </div>
        <h2>{{ approval.subject || '（无主题）' }}</h2>
        <p class="detail-subtitle">
          发信审批 · {{ approval.accountEmail }}
          <span v-if="approval.apiKeyId"> · Key {{ shortKeyId(approval.apiKeyId) }}</span>
        </p>
      </header>

      <div class="detail-scroll">
        <div v-if="loading && !detailLoaded" class="inline-state" role="status">
          <Loader2 :size="16" :stroke-width="1.5" class="spin" aria-hidden="true" />
          正在读取正文与附件…
        </div>

        <div v-else-if="error" class="inline-state error-state" role="alert">
          <AlertTriangle :size="16" :stroke-width="1.5" aria-hidden="true" />
          <span>{{ error }}</span>
          <button type="button" class="link-btn" @click="emit('reload')">重试</button>
        </div>

        <template v-else-if="detailLoaded">
          <section class="meta-card" aria-label="审批信息">
            <dl>
              <div>
                <dt>发件邮箱</dt>
                <dd class="mono">{{ approval.accountEmail }}</dd>
              </div>
              <div>
                <dt>请求 Key</dt>
                <dd class="mono" :title="approval.apiKeyId || ''">{{ shortKeyId(approval.apiKeyId) }}</dd>
              </div>
              <div>
                <dt>收件人</dt>
                <dd>{{ recipients.join('、') || '—' }}</dd>
              </div>
              <div v-if="cc.length">
                <dt>抄送</dt>
                <dd>{{ cc.join('、') }}</dd>
              </div>
              <div v-if="bcc.length">
                <dt>密送</dt>
                <dd>{{ bcc.join('、') }}</dd>
              </div>
              <div>
                <dt>请求时间</dt>
                <dd>{{ formatDateTime(approval.requestedAt) }}</dd>
              </div>
              <div v-if="approval.decidedAt">
                <dt>处理时间</dt>
                <dd>{{ formatDateTime(approval.decidedAt) }}</dd>
              </div>
              <div v-if="approval.resultMailId">
                <dt>结果邮件</dt>
                <dd class="mono">#{{ approval.resultMailId }}</dd>
              </div>
            </dl>
          </section>

          <section class="body-card" aria-label="邮件正文">
            <h3>正文</h3>
            <pre class="mail-body">{{ bodyText || '（正文为空）' }}</pre>
          </section>

          <section v-if="attachments.length" class="attachment-card" aria-label="附件">
            <h3>
              <Paperclip :size="13" :stroke-width="1.5" aria-hidden="true" />
              附件 {{ attachments.length }} 个
            </h3>
            <ul class="attachment-list">
              <li v-for="attachment in attachments" :key="attachment.id">
                <button
                  type="button"
                  class="attachment-link"
                  :disabled="downloadingAttachmentId === attachment.id"
                  @click="emit('download', attachment)"
                >
                  <Download :size="12" :stroke-width="1.5" aria-hidden="true" />
                  <span>{{ attachment.fileName }}</span>
                  <span class="attachment-size">{{ fileSizeLabel(attachment.fileSize) }}</span>
                  <span v-if="downloadingAttachmentId === attachment.id" class="attachment-size">下载中…</span>
                </button>
              </li>
            </ul>
          </section>

          <section v-if="approval.executionStatus || approval.executionError" class="result-card" aria-label="执行结果">
            <h3>执行结果</h3>
            <p v-if="approval.executionStatus">
              状态：<span class="mono">{{ approval.executionStatus }}</span>
            </p>
            <p v-if="approval.executionError" class="error-text">{{ approval.executionError }}</p>
          </section>

          <p v-if="approval.rejectionReason" class="reason-line">
            驳回原因：{{ approval.rejectionReason }}
          </p>
          <p v-if="approval.cancelReason" class="reason-line">
            取消原因：{{ approval.cancelReason }}
          </p>

          <p v-if="actionNotice" class="action-line success-text" role="status">{{ actionNotice }}</p>
          <p v-if="actionError" class="action-line error-text" role="alert">{{ actionError }}</p>

          <section v-if="isPending" class="action-card" aria-label="审批操作">
            <h3>处理这封发信请求</h3>
            <p class="action-hint">批准后由服务端按该 Key 的权限执行发送；驳回不会发出邮件。</p>
            <div class="action-buttons">
              <button
                type="button"
                class="primary-btn"
                :disabled="busy"
                @click="emit('approve')"
              >{{ action === 'approve' ? '批准中…' : '批准并发送' }}</button>
            </div>
            <div class="reject-row">
              <input
                v-model="rejectReason"
                class="reject-input"
                maxlength="200"
                placeholder="驳回原因（可选）"
                aria-label="驳回原因"
                :disabled="busy"
              />
              <button
                type="button"
                class="danger-btn"
                :disabled="busy"
                @click="submitReject"
              >{{ action === 'reject' ? '驳回中…' : '驳回' }}</button>
            </div>
          </section>

          <section v-else-if="canRetry" class="action-card" aria-label="重试操作">
            <h3>发送结果需要确认</h3>
            <p class="action-hint">仅对确认未发送或结果未知的请求开放重新提交。</p>
            <button
              type="button"
              class="primary-btn"
              :disabled="busy"
              @click="emit('retry')"
            >{{ action === 'retry' ? '重新提交中…' : '重新提交' }}</button>
          </section>

          <section v-else-if="isDecided" class="action-card decided-card" aria-label="处理结果">
            <ShieldCheck :size="15" :stroke-width="1.5" aria-hidden="true" />
            <span>该发信审批已处理，无需继续操作。</span>
          </section>
        </template>
      </div>
    </template>
  </section>
</template>

<style scoped>
.notification-detail-pane {
  width: var(--detail-width);
  flex: 0 0 var(--detail-width);
  min-width: 360px;
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--bg-surface);
  overflow: hidden;
}

/* 抽屉内展开：单列随内容增高，滚动交给抽屉列表。 */
.notification-detail-pane.inline {
  width: auto;
  flex: 0 0 auto;
  min-width: 0;
  height: auto;
  background: transparent;
  overflow: visible;
}

.inline .detail-head {
  padding: 12px 0 8px;
  border-bottom: 0;
  background: transparent;
}

.inline .detail-scroll {
  flex: 0 0 auto;
  min-height: 0;
  padding: 0 0 4px;
  overflow: visible;
}

.detail-empty {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 9px;
  padding: 32px;
  color: var(--text-tertiary);
  text-align: center;
}

.detail-empty h2 {
  margin: 0;
  color: var(--text-secondary);
  font-size: 14px;
  font-weight: 600;
}

.detail-empty p {
  max-width: 340px;
  font-size: 12px;
  line-height: 1.7;
}

.spin {
  animation: spin 1s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

.detail-head {
  padding: 16px 18px 12px;
  border-bottom: 1px solid var(--border);
  background: var(--bg-surface);
}

.detail-title-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.status-chip {
  padding: 1px 7px;
  border-radius: var(--radius-xs);
  font-size: 10px;
  line-height: 16px;
}

.status-chip.tone-pending {
  background: var(--warning-soft);
  color: var(--warning-strong);
}

.status-chip.tone-success {
  background: var(--success-soft);
  color: var(--success-strong);
}

.status-chip.tone-danger {
  background: var(--danger-soft);
  color: var(--danger);
}

.status-chip.tone-info {
  background: var(--bg-hover);
  color: var(--text-secondary);
}

.attempts {
  color: var(--text-tertiary);
  font-size: 11px;
}

.detail-head h2 {
  margin: 8px 0 4px;
  font-size: 16px;
  line-height: 1.4;
  font-weight: 600;
  color: var(--text-primary);
  overflow-wrap: anywhere;
}

.detail-subtitle {
  color: var(--text-secondary);
  font-size: 11px;
  overflow-wrap: anywhere;
}

.detail-scroll {
  flex: 1;
  min-height: 0;
  padding: 14px 18px 18px;
  overflow: auto;
}

.inline-state {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border-radius: var(--radius-md);
  background: var(--bg-hover);
  color: var(--text-secondary);
  font-size: 12px;
}

.inline-state.error-state {
  background: var(--danger-soft);
  color: var(--danger);
}

.link-btn {
  margin-left: auto;
  border: 0;
  background: transparent;
  color: inherit;
  font-size: 12px;
  text-decoration: underline;
  cursor: pointer;
}

.meta-card,
.body-card,
.attachment-card,
.result-card,
.action-card {
  border: 1px solid var(--border);
  border-radius: var(--radius-md);
  background: var(--bg-panel);
  padding: 12px;
}

.meta-card + .body-card,
.body-card + .attachment-card,
.attachment-card + .result-card,
.result-card + .action-card,
.body-card + .action-card,
.attachment-card + .action-card,
.result-card + .attachment-card {
  margin-top: 10px;
}

.meta-card dl {
  display: grid;
  gap: 7px;
  margin: 0;
}

.meta-card dl > div {
  display: grid;
  grid-template-columns: 78px minmax(0, 1fr);
  gap: 10px;
}

.meta-card dt {
  color: var(--text-tertiary);
  font-size: 11px;
}

.meta-card dd {
  margin: 0;
  color: var(--text-primary);
  font-size: 12px;
  overflow-wrap: anywhere;
}

.body-card h3,
.attachment-card h3,
.result-card h3,
.action-card h3 {
  display: flex;
  align-items: center;
  gap: 5px;
  margin: 0 0 8px;
  color: var(--text-secondary);
  font-size: 11px;
  font-weight: 600;
}

.mail-body {
  max-height: 280px;
  margin: 0;
  padding: 10px;
  overflow: auto;
  border: 1px solid var(--border);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
  color: var(--text-primary);
  font-family: var(--font-ui);
  font-size: 12px;
  line-height: 1.65;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.attachment-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.attachment-link {
  display: flex;
  align-items: center;
  gap: 7px;
  width: 100%;
  padding: 7px 9px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
  color: var(--text-secondary);
  font-size: 11px;
  text-align: left;
  cursor: pointer;
}

.attachment-link:hover:not(:disabled) {
  background: var(--bg-hover);
  color: var(--text-primary);
}

.attachment-link:disabled {
  opacity: 0.6;
  cursor: progress;
}

.attachment-size {
  margin-left: auto;
  color: var(--text-tertiary);
  white-space: nowrap;
}

.result-card p {
  margin: 0;
  color: var(--text-secondary);
  font-size: 12px;
}

.reason-line {
  margin-top: 10px;
  color: var(--danger);
  font-size: 12px;
}

.action-line {
  margin-top: 10px;
  font-size: 12px;
}

.error-text {
  color: var(--danger);
}

.success-text {
  color: var(--success-strong);
}

.action-card {
  margin-top: 12px;
}

.action-hint {
  margin: 0 0 10px;
  color: var(--text-tertiary);
  font-size: 11px;
  line-height: 1.6;
}

.action-buttons {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}

.primary-btn,
.secondary-btn,
.danger-btn {
  min-height: 32px;
  padding: 0 12px;
  border-radius: var(--radius-sm);
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.primary-btn {
  border: 0;
  background: var(--accent);
  color: var(--accent-contrast);
}

.danger-btn {
  border: 1px solid var(--danger);
  background: var(--danger-soft);
  color: var(--danger);
}

.secondary-btn {
  border: 1px solid var(--border-strong);
  background: var(--bg-surface);
  color: var(--text-primary);
}

.primary-btn:disabled,
.secondary-btn:disabled,
.danger-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.reject-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
}

.reject-input {
  flex: 1;
  min-width: 0;
  min-height: 32px;
  padding: 0 9px;
  border: 1px solid var(--border-strong);
  border-radius: var(--radius-sm);
  background: var(--bg-surface);
  color: var(--text-primary);
  font-size: 12px;
}

.decided-card {
  display: flex;
  align-items: center;
  gap: 7px;
  color: var(--text-secondary);
  font-size: 12px;
}
</style>
